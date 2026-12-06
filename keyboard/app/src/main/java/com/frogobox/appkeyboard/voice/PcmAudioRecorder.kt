package com.frogobox.appkeyboard.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Lightweight 16 kHz 16-bit mono PCM audio recorder producing RIFF WAV bytes suitable for
 * Gemma 4 multimodal audio input and on-device Whisper/Akshar ASR endpoints.
 *
 * Uses [MediaRecorder.AudioSource.VOICE_RECOGNITION] with optional hardware [NoiseSuppressor],
 * [AutomaticGainControl], and [AcousticEchoCanceler] for better background noise tolerance.
 */
class PcmAudioRecorder {

    @Volatile
    private var isRecording = false
    private var audioRecord: AudioRecord? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var gainControl: AutomaticGainControl? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var captureJob: Job? = null
    private val pcmBuffer = ByteArrayOutputStream(65_536)
    private val pendingSegmentBuffer = ByteArrayOutputStream(65_536)
    private var realtimeStreamingMode = false
    private var startTimeMs = 0L

    @SuppressLint("MissingPermission")
    fun start(
        scope: CoroutineScope,
        onAmplitude: (Float) -> Unit,
        onElapsedSeconds: (Int) -> Unit,
        onMaxDurationReached: () -> Unit,
        onError: (String) -> Unit,
        onRealtimeSegmentReady: ((ByteArray) -> Unit)? = null
    ): Boolean {
        stopAndDiscard()

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            onError("Microphone audio format not supported on this device.")
            return false
        }

        val bufferSize = (minBuf * 2).coerceAtLeast(8_192)
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
        } catch (e: SecurityException) {
            onError("Microphone permission required to record speech.")
            return false
        } catch (e: Exception) {
            onError("Unable to initialize microphone: ${e.message}")
            return false
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder.release() }
            onError("Microphone failed to initialize.")
            return false
        }

        val sessionId = recorder.audioSessionId
        attachAudioEffects(sessionId)

        synchronized(pcmBuffer) {
            pcmBuffer.reset()
            pendingSegmentBuffer.reset()
        }
        realtimeStreamingMode = onRealtimeSegmentReady != null
        audioRecord = recorder
        isRecording = true
        startTimeMs = System.currentTimeMillis()

        try {
            recorder.startRecording()
        } catch (e: Exception) {
            stopAndDiscard()
            onError("Microphone busy or unavailable: ${e.message}")
            return false
        }

        captureJob = scope.launch(Dispatchers.IO) {
            val chunk = ByteArray(bufferSize)
            var lastReportedSec = -1
            var hasSpeechInSegment = false
            var consecutiveSilentFrames = 0
            val frameBytes = (SAMPLE_RATE_HZ / 1000) * 30 * 2 // 960 bytes = 30ms
            try {
                while (isActive && isRecording) {
                    val read = recorder.read(chunk, 0, chunk.size)
                    if (read > 0) {
                        val totalBytes: Int
                        var readySegmentWav: ByteArray? = null

                        synchronized(pcmBuffer) {
                            pcmBuffer.write(chunk, 0, read)
                            totalBytes = pcmBuffer.size()

                            if (onRealtimeSegmentReady != null) {
                                pendingSegmentBuffer.write(chunk, 0, read)

                                // Analyze incoming audio in 30ms frames for speech activity & pauses
                                var off = 0
                                while (off < read) {
                                    val len = minOf(frameBytes, read - off)
                                    val fRms = computeFrameRms(chunk, off, len)
                                    if (fRms >= REALTIME_SPEECH_FRAME_RMS) {
                                        hasSpeechInSegment = true
                                        consecutiveSilentFrames = 0
                                    } else if (hasSpeechInSegment) {
                                        consecutiveSilentFrames++
                                    }
                                    off += frameBytes
                                }

                                val segSize = pendingSegmentBuffer.size()
                                if (!hasSpeechInSegment && segSize > REALTIME_MAX_SILENCE_BUFFER_BYTES) {
                                    // Keep only ~210ms pre-speech roll so leading silence never piles up
                                    val raw = pendingSegmentBuffer.toByteArray()
                                    val keep = REALTIME_PRE_ROLL_BYTES.coerceAtMost(raw.size)
                                    pendingSegmentBuffer.reset()
                                    pendingSegmentBuffer.write(raw, raw.size - keep, keep)
                                } else if (hasSpeechInSegment &&
                                    consecutiveSilentFrames >= REALTIME_PAUSE_FRAMES &&
                                    segSize >= REALTIME_MIN_PAUSE_EMIT_BYTES
                                ) {
                                    val segPcm = pendingSegmentBuffer.toByteArray()
                                    pendingSegmentBuffer.reset()
                                    hasSpeechInSegment = false
                                    consecutiveSilentFrames = 0
                                    val trimmed = trimSilenceOrEmpty(segPcm, SAMPLE_RATE_HZ, MIN_SPEECH_PEAK_RMS)
                                    if (trimmed.size >= MIN_VALID_PCM_BYTES) {
                                        readySegmentWav = wrapPcmAsWav(trimmed, SAMPLE_RATE_HZ, CHANNELS, BITS_PER_SAMPLE)
                                    }
                                } else if (segSize >= REALTIME_MAX_SEGMENT_PCM_BYTES) {
                                    // Hit safe ceiling (<58KB WAV) -> split cleanly at quietest window in last ~350ms
                                    val raw = pendingSegmentBuffer.toByteArray()
                                    val splitAt = findBestLowEnergySplitOffset(
                                        pcmBytes = raw,
                                        maxOffset = REALTIME_MAX_SEGMENT_PCM_BYTES.coerceAtMost(raw.size),
                                        searchBackBytes = 11_200
                                    )
                                    val emitPcm = raw.copyOfRange(0, splitAt)
                                    val carryStart = (splitAt - 1_920).coerceAtLeast(0) // tiny 60ms phonetic overlap guard
                                    val carryLen = ((raw.size - carryStart) / 2) * 2
                                    pendingSegmentBuffer.reset()
                                    if (carryLen > 0) {
                                        pendingSegmentBuffer.write(raw, carryStart, carryLen)
                                    }
                                    hasSpeechInSegment = carryLen > 0 && computePeakFrameRms(
                                        pendingSegmentBuffer.toByteArray()
                                    ) >= REALTIME_SPEECH_FRAME_RMS
                                    consecutiveSilentFrames = 0

                                    val trimmed = trimSilenceOrEmpty(emitPcm, SAMPLE_RATE_HZ, MIN_SPEECH_PEAK_RMS)
                                    if (trimmed.size >= MIN_VALID_PCM_BYTES) {
                                        readySegmentWav = wrapPcmAsWav(trimmed, SAMPLE_RATE_HZ, CHANNELS, BITS_PER_SAMPLE)
                                    }
                                }
                            }
                        }

                        readySegmentWav?.let { wavSlice ->
                            Log.d(TAG, "Emitting realtime ASR segment wavBytes=${wavSlice.size}")
                            onRealtimeSegmentReady?.invoke(wavSlice)
                        }

                        val rms = computeNormalizedRms(chunk, read)
                        onAmplitude(rms)

                        val elapsedSec = ((System.currentTimeMillis() - startTimeMs) / 1000L).toInt()
                        if (elapsedSec != lastReportedSec) {
                            lastReportedSec = elapsedSec
                            onElapsedSeconds(elapsedSec)
                        }

                        if (totalBytes >= MAX_PCM_BYTES) {
                            isRecording = false
                            onMaxDurationReached()
                            break
                        }
                    } else if (read < 0) {
                        Log.w(TAG, "AudioRecord.read returned error code $read")
                        break
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Capture loop interrupted: ${e.message}")
            }
        }
        return true
    }

    /**
     * Stops recording cleanly so buffered speech frames flush before wrapping into a
     * standard 16 kHz mono RIFF WAV payload. When started in realtime streaming mode,
     * returns only the un-emitted tail audio via [stopAndBuildRemainingWav].
     */
    fun stopAndBuildWav(): ByteArray {
        return stopInternal(onlyRemainingSegment = false)
    }

    /**
     * Stops recording cleanly and returns ONLY the remaining untranscribed tail PCM
     * wrapped as a RIFF WAV (empty if silence or too short).
     */
    fun stopAndBuildRemainingWav(): ByteArray {
        return stopInternal(onlyRemainingSegment = realtimeStreamingMode)
    }

    private fun stopInternal(onlyRemainingSegment: Boolean): ByteArray {
        isRecording = false
        audioRecord?.let { rec ->
            runCatching {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
            }
        }
        captureJob?.cancel()
        captureJob = null
        releaseRecorder()

        val pcmBytes = synchronized(pcmBuffer) {
            val bytes = if (onlyRemainingSegment) {
                pendingSegmentBuffer.toByteArray()
            } else {
                pcmBuffer.toByteArray()
            }
            pcmBuffer.reset()
            pendingSegmentBuffer.reset()
            bytes
        }
        realtimeStreamingMode = false
        if (pcmBytes.size < MIN_VALID_PCM_BYTES) {
            return ByteArray(0)
        }
        val peakRms = computePeakFrameRms(pcmBytes)
        val trimmedPcm = trimSilenceOrEmpty(pcmBytes, SAMPLE_RATE_HZ, MIN_SPEECH_PEAK_RMS)
        Log.d(
            TAG,
            "stopInternal(tail=$onlyRemainingSegment) rawBytes=${pcmBytes.size} trimmedBytes=${trimmedPcm.size} peakRms=${peakRms.toInt()}"
        )
        if (trimmedPcm.size < MIN_VALID_PCM_BYTES) {
            return ByteArray(0)
        }
        return wrapPcmAsWav(trimmedPcm, SAMPLE_RATE_HZ, CHANNELS, BITS_PER_SAMPLE)
    }

    fun stopAndDiscard() {
        isRecording = false
        realtimeStreamingMode = false
        captureJob?.cancel()
        captureJob = null
        releaseRecorder()
        synchronized(pcmBuffer) {
            pcmBuffer.reset()
            pendingSegmentBuffer.reset()
        }
    }

    private fun attachAudioEffects(sessionId: Int) {
        runCatching {
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
            }
        }
        // Intentionally avoid stacking hardware AutomaticGainControl onto VOICE_RECOGNITION:
        // on many devices AGC amplifies quiet room noise to high RMS and triggers LLM hallucinations.
        runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
            }
        }
    }

    private fun releaseRecorder() {
        runCatching { noiseSuppressor?.release() }
        noiseSuppressor = null
        runCatching { gainControl?.release() }
        gainControl = null
        runCatching { echoCanceler?.release() }
        echoCanceler = null
        audioRecord?.let { rec ->
            runCatching {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
            }
            runCatching { rec.release() }
        }
        audioRecord = null
    }

    companion object {
        private const val TAG = "PcmAudioRecorder"
        const val SAMPLE_RATE_HZ = 16_000
        const val CHANNELS = 1
        const val BITS_PER_SAMPLE = 16
        /** ~55s of 16kHz 16-bit mono PCM (~1.76 MB) staying safely under 2 MiB API limit. */
        const val MAX_PCM_BYTES = SAMPLE_RATE_HZ * 2 * 55
        /** Minimum 150ms of audio before sending to ASR. */
        const val MIN_VALID_PCM_BYTES = SAMPLE_RATE_HZ * 2 / 7
        /** Minimum peak 30ms-frame RMS (16-bit PCM scale 0..32767) required to treat capture as speech. */
        const val MIN_SPEECH_PEAK_RMS = 220.0
        /** Per-frame RMS threshold marking active speech during realtime streaming segmentation. */
        const val REALTIME_SPEECH_FRAME_RMS = 210.0
        /** Emit a realtime chunk after ~360ms (12 × 30ms) of silence following speech. */
        const val REALTIME_PAUSE_FRAMES = 12
        /** Minimum ~450ms of buffered audio before emitting on a short pause. */
        const val REALTIME_MIN_PAUSE_EMIT_BYTES = 14_400
        /** Maximum PCM bytes per realtime chunk (~1.68s, strictly below Ktor's 64KB multipart ceiling). */
        const val REALTIME_MAX_SEGMENT_PCM_BYTES = 54_000
        /** Pre-speech roll padding (~210ms) retained while waiting for the speaker to begin. */
        const val REALTIME_PRE_ROLL_BYTES = 6_720
        const val REALTIME_MAX_SILENCE_BUFFER_BYTES = 35_200

        /**
         * Finds the quietest 30ms pause boundary within the final [searchBackBytes] up to [maxOffset]
         * so realtime segments split cleanly between words rather than mid-syllable.
         */
        fun findBestLowEnergySplitOffset(
            pcmBytes: ByteArray,
            maxOffset: Int,
            searchBackBytes: Int = 11_200
        ): Int {
            val safeMax = (maxOffset.coerceAtMost(pcmBytes.size) / 2) * 2
            val frameBytes = 960 // 30ms
            if (safeMax <= frameBytes * 4) return safeMax
            val minSplit = (safeMax - searchBackBytes).coerceAtLeast(safeMax / 2)
            var bestSplit = safeMax
            var lowestRms = Double.MAX_VALUE
            var probe = minSplit
            while (probe + frameBytes <= safeMax) {
                val rms = computeFrameRms(pcmBytes, probe, frameBytes)
                if (rms < lowestRms) {
                    lowestRms = rms
                    bestSplit = probe + frameBytes / 2
                }
                probe += frameBytes / 2
            }
            return ((bestSplit / 2) * 2).coerceIn(MIN_VALID_PCM_BYTES, safeMax)
        }

        fun computeFrameRms(pcm16Le: ByteArray, offset: Int, length: Int): Double {
            val end = (offset + length).coerceAtMost(pcm16Le.size)
            val usable = end - offset
            val sampleCount = usable / 2
            if (sampleCount <= 0) return 0.0
            var sumSq = 0.0
            var i = offset
            while (i + 1 < end) {
                val lo = pcm16Le[i].toInt() and 0xFF
                val hi = pcm16Le[i + 1].toInt()
                val sample = (hi shl 8) or lo
                sumSq += sample.toDouble() * sample.toDouble()
                i += 2
            }
            return sqrt(sumSq / sampleCount)
        }

        fun computePeakFrameRms(pcm16Le: ByteArray, sampleRate: Int = SAMPLE_RATE_HZ): Double {
            val frameBytes = ((sampleRate / 1000) * 30 * 2).coerceAtLeast(320)
            var peak = 0.0
            var off = 0
            while (off < pcm16Le.size) {
                val len = minOf(frameBytes, pcm16Le.size - off)
                val rms = computeFrameRms(pcm16Le, off, len)
                if (rms > peak) peak = rms
                off += frameBytes
            }
            return peak
        }

        /**
         * Trims leading and trailing low-energy silence (preserving ~210ms padding around speech)
         * and returns an empty array when the recording contains no audible speech energy.
         */
        fun trimSilenceOrEmpty(
            pcmBytes: ByteArray,
            sampleRate: Int = SAMPLE_RATE_HZ,
            minPeakRms: Double = MIN_SPEECH_PEAK_RMS
        ): ByteArray {
            if (pcmBytes.size < MIN_VALID_PCM_BYTES) return ByteArray(0)
            val frameBytes = ((sampleRate / 1000) * 30 * 2).coerceAtLeast(320)
            val frameCount = (pcmBytes.size + frameBytes - 1) / frameBytes
            val energies = DoubleArray(frameCount)
            var peak = 0.0
            for (f in 0 until frameCount) {
                val off = f * frameBytes
                val len = minOf(frameBytes, pcmBytes.size - off)
                val rms = computeFrameRms(pcmBytes, off, len)
                energies[f] = rms
                if (rms > peak) peak = rms
            }
            if (peak < minPeakRms) {
                return ByteArray(0)
            }
            val sorted = energies.sortedArray()
            val noiseFloor = sorted[(frameCount * 0.15).toInt().coerceIn(0, frameCount - 1)]
            val activeThreshold = maxOf(minPeakRms * 0.75, minOf(noiseFloor * 1.65, peak * 0.35))

            var firstActive = -1
            var lastActive = -1
            for (f in 0 until frameCount) {
                if (energies[f] >= activeThreshold) {
                    if (firstActive == -1) firstActive = f
                    lastActive = f
                }
            }
            if (firstActive == -1) return ByteArray(0)

            val padFrames = 7 // ~210ms padding before/after speech so first/last phonemes stay intact
            val startByte = ((firstActive - padFrames).coerceAtLeast(0) * frameBytes)
            val endByte = (((lastActive + padFrames + 1).coerceAtMost(frameCount)) * frameBytes)
                .coerceAtMost(pcmBytes.size)
            val alignedLen = ((endByte - startByte) / 2) * 2
            if (alignedLen < MIN_VALID_PCM_BYTES) return ByteArray(0)
            return pcmBytes.copyOfRange(startByte, startByte + alignedLen)
        }

        fun computeNormalizedRms(pcm16Le: ByteArray, length: Int): Float {
            val rms = computeFrameRms(pcm16Le, 0, length)
            return ((rms / 9000.0).toFloat()).coerceIn(0f, 1f)
        }

        /**
         * Prepends a standard 44-byte RIFF/WAVE header onto little-endian PCM bytes.
         */
        fun wrapPcmAsWav(
            pcmBytes: ByteArray,
            sampleRate: Int = SAMPLE_RATE_HZ,
            channels: Int = CHANNELS,
            bitsPerSample: Int = BITS_PER_SAMPLE
        ): ByteArray {
            val byteRate = sampleRate * channels * (bitsPerSample / 8)
            val blockAlign = (channels * (bitsPerSample / 8)).toShort()
            val totalDataLen = pcmBytes.size + 36
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray(Charsets.US_ASCII))
                putInt(totalDataLen)
                put("WAVE".toByteArray(Charsets.US_ASCII))
                put("fmt ".toByteArray(Charsets.US_ASCII))
                putInt(16) // PCM chunk size
                putShort(1) // PCM audio format
                putShort(channels.toShort())
                putInt(sampleRate)
                putInt(byteRate)
                putShort(blockAlign)
                putShort(bitsPerSample.toShort())
                put("data".toByteArray(Charsets.US_ASCII))
                putInt(pcmBytes.size)
            }.array()

            val wav = ByteArray(44 + pcmBytes.size)
            System.arraycopy(header, 0, wav, 0, 44)
            System.arraycopy(pcmBytes, 0, wav, 44, pcmBytes.size)
            return wav
        }
    }
}
