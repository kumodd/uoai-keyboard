package com.frogobox.appkeyboard.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat
import com.frogobox.appkeyboard.ai.UoaiApiException
import com.frogobox.appkeyboard.ai.UoaiAudioStatus
import com.frogobox.appkeyboard.ai.UoaiProviderClient
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Decoupled Stage-1 Speech Recognition (ASR) Coordinator.
 *
 * Engine priority:
 * 1. Gemma 4 native audio transcription via `com.uoai.provider` (`POST /v1/audio/transcriptions`),
 *    verified dynamically via `GET /v1/audio/status` & `GET /v1/audio/models`.
 * 2. Dedicated local/external ASR model hosted by `com.uoai.provider` (Whisper / Akshar / Shruti)
 *    when Gemma 4 audio is unavailable or unreliable.
 * 3. Platform default Android [SpeechRecognizer] fallback.
 *
 * Strictly independent from AI text enhancement (Stage 2) so either stage can be swapped cleanly.
 */
@Singleton
class VoiceAsrCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val uoaiProviderClient: UoaiProviderClient
) {

    enum class AsrEngineKind(val displayLabel: String) {
        GEMMA4_DIRECT("Gemma 4 Audio"),
        PROVIDER_DEDICATED_ASR("UOAI ASR"),
        PLATFORM_DEFAULT_ASR("Device ASR")
    }

    data class AsrSelection(
        val engineKind: AsrEngineKind,
        val modelId: String,
        val label: String,
        val fallbackDedicatedModelId: String? = null
    )

    data class AsrResult(
        val transcript: String,
        val engineKind: AsrEngineKind,
        val engineLabel: String,
        val language: String? = null
    )

    sealed interface CaptureState {
        data object Idle : CaptureState
        data class Preparing(val engineLabel: String) : CaptureState
        data class Listening(
            val engineKind: AsrEngineKind,
            val engineLabel: String,
            val amplitude: Float = 0f,
            val partialText: String = "",
            val elapsedSec: Int = 0
        ) : CaptureState
        data class Transcribing(val engineLabel: String) : CaptureState
        data class Completed(val result: AsrResult) : CaptureState
        data class Failed(val message: String, val suggestPlatformFallback: Boolean = false) : CaptureState
    }

    private val _stateFlow = MutableStateFlow<CaptureState>(CaptureState.Idle)
    val stateFlow: StateFlow<CaptureState> = _stateFlow.asStateFlow()

    private val pcmRecorder = PcmAudioRecorder()
    private var platformRecognizer: SpeechRecognizer? = null
    private var activeSelection: AsrSelection? = null
    private var activeScope: CoroutineScope? = null
    private var activeTargetLanguage: WrittenLanguage = WrittenLanguage.AUTO
    private var transcribeJob: Job? = null
    private var realtimeSegmentChannel: Channel<ByteArray>? = null
    private var realtimeConsumerJob: Job? = null
    private var accumulatedProviderTranscript: String = ""
    private var lastDetectedProviderLanguage: String? = null
    private var realtimeProviderError: Exception? = null
    private var accumulatedPlatformSegments = StringBuilder()
    private var latestPlatformPartial = ""
    private var gemmaAudioVerifiedUnreliable = false

    fun hasRecordPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun isPlatformAsrAvailable(): Boolean {
        return SpeechRecognizer.isRecognitionAvailable(context)
    }

    /**
     * Resolves the best available ASR backend dynamically.
     */
    suspend fun resolveBestEngine(forcePlatformFallback: Boolean = false): AsrSelection {
        if (!forcePlatformFallback) {
            val status = uoaiProviderClient.checkAudioStatus()
            val selected = selectEngineFromAudioStatus(status, gemmaAudioVerifiedUnreliable)
            if (selected != null) {
                return selected
            }
        }
        return AsrSelection(
            engineKind = AsrEngineKind.PLATFORM_DEFAULT_ASR,
            modelId = "platform",
            label = AsrEngineKind.PLATFORM_DEFAULT_ASR.displayLabel
        )
    }

    /**
     * Starts capturing speech using the preferred verified ASR engine with realtime streaming
     * partial transcription updates delivered via [stateFlow] and [onPartialTranscript].
     */
    fun startCapture(
        scope: CoroutineScope,
        forcePlatformFallback: Boolean = false,
        targetLanguage: WrittenLanguage = WrittenLanguage.AUTO,
        onPartialTranscript: ((String) -> Unit)? = null,
        onResult: (AsrResult) -> Unit,
        onError: (String, Boolean) -> Unit
    ) {
        cancelCapture()
        if (!hasRecordPermission()) {
            val msg = "Microphone permission is required for voice typing."
            _stateFlow.value = CaptureState.Failed(msg)
            onError(msg, false)
            return
        }

        activeScope = scope
        activeTargetLanguage = targetLanguage
        _stateFlow.value = CaptureState.Preparing("Checking speech engine...")

        transcribeJob = scope.launch {
            val selection = resolveBestEngine(forcePlatformFallback)
            activeSelection = selection
            Log.d(TAG, "Starting realtime voice capture with engine=${selection.engineKind} model=${selection.modelId} lang=${targetLanguage.id}")

            when (selection.engineKind) {
                AsrEngineKind.GEMMA4_DIRECT,
                AsrEngineKind.PROVIDER_DEDICATED_ASR -> {
                    startPcmRecordingForProvider(scope, selection, targetLanguage, onPartialTranscript, onResult, onError)
                }
                AsrEngineKind.PLATFORM_DEFAULT_ASR -> {
                    withContext(Dispatchers.Main) {
                        startPlatformSpeechRecognizer(selection, targetLanguage, onPartialTranscript, onResult, onError)
                    }
                }
            }
        }
    }

    private fun startPcmRecordingForProvider(
        scope: CoroutineScope,
        selection: AsrSelection,
        targetLanguage: WrittenLanguage,
        onPartialTranscript: ((String) -> Unit)?,
        onResult: (AsrResult) -> Unit,
        onError: (String, Boolean) -> Unit
    ) {
        accumulatedProviderTranscript = ""
        lastDetectedProviderLanguage = null
        realtimeProviderError = null

        val segmentChannel = Channel<ByteArray>(Channel.UNLIMITED)
        realtimeSegmentChannel = segmentChannel

        // Serial background consumer transcribes each ~0.5–1.68s WAV segment live while speaking
        realtimeConsumerJob = scope.launch(Dispatchers.IO) {
            var chunkIndex = 0
            for (segmentWav in segmentChannel) {
                chunkIndex++
                try {
                    val transcription = uoaiProviderClient.transcribeAudioWav(
                        wavBytes = segmentWav,
                        model = selection.modelId,
                        language = targetLanguage.asrLanguageHint,
                        prompt = null
                    )
                    if (!transcription.language.isNullOrBlank()) {
                        lastDetectedProviderLanguage = transcription.language
                    }
                    val cleanChunk = UoaiProviderClient.sanitizeTranscriptionText(transcription.text)
                    if (UoaiProviderClient.isReliableTranscription(cleanChunk)) {
                        val formattedChunk = WrittenLanguageEngine.postProcessForLanguage(cleanChunk, targetLanguage)
                        if (formattedChunk.isNotBlank()) {
                            accumulatedProviderTranscript = WrittenLanguageEngine.appendRealtimeSegment(
                                accumulatedProviderTranscript,
                                formattedChunk
                            )
                            val liveSnapshot = accumulatedProviderTranscript
                            Log.d(TAG, "Realtime chunk #$chunkIndex emitted totalLen=${liveSnapshot.length}")
                            withContext(Dispatchers.Main) {
                                val cur = _stateFlow.value
                                if (cur is CaptureState.Listening) {
                                    _stateFlow.value = cur.copy(partialText = liveSnapshot)
                                }
                                onPartialTranscript?.invoke(liveSnapshot)
                            }
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    Log.w(TAG, "Realtime chunk #$chunkIndex failed: ${e.message}")
                    if (realtimeProviderError == null) {
                        realtimeProviderError = e
                    }
                }
            }
        }

        val started = pcmRecorder.start(
            scope = scope,
            onAmplitude = { amp ->
                val cur = _stateFlow.value
                if (cur is CaptureState.Listening) {
                    _stateFlow.value = cur.copy(amplitude = amp)
                }
            },
            onElapsedSeconds = { sec ->
                val cur = _stateFlow.value
                if (cur is CaptureState.Listening) {
                    _stateFlow.value = cur.copy(elapsedSec = sec)
                }
            },
            onMaxDurationReached = {
                scope.launch(Dispatchers.Main) {
                    stopAndTranscribe(onResult, onError)
                }
            },
            onError = { err ->
                scope.launch(Dispatchers.Main) {
                    _stateFlow.value = CaptureState.Failed(err, suggestPlatformFallback = isPlatformAsrAvailable())
                    onError(err, isPlatformAsrAvailable())
                }
            },
            onRealtimeSegmentReady = { wavSlice ->
                segmentChannel.trySend(wavSlice)
            }
        )
        if (started) {
            _stateFlow.value = CaptureState.Listening(
                engineKind = selection.engineKind,
                engineLabel = selection.label,
                amplitude = 0f,
                partialText = "",
                elapsedSec = 0
            )
        } else {
            segmentChannel.close()
            realtimeConsumerJob?.cancel()
            realtimeConsumerJob = null
            realtimeSegmentChannel = null
        }
    }

    /**
     * Stops capturing, flushes only the remaining untranscribed tail into the realtime worker,
     * and delivers the complete final transcript.
     */
    fun stopAndTranscribe(
        onResult: (AsrResult) -> Unit,
        onError: (String, Boolean) -> Unit
    ) {
        val selection = activeSelection ?: return
        val targetLang = activeTargetLanguage
        when (selection.engineKind) {
            AsrEngineKind.GEMMA4_DIRECT,
            AsrEngineKind.PROVIDER_DEDICATED_ASR -> {
                val tailWav = pcmRecorder.stopAndBuildRemainingWav()
                val channel = realtimeSegmentChannel
                val consumer = realtimeConsumerJob

                if (tailWav.isNotEmpty() && channel != null) {
                    channel.trySend(tailWav)
                }
                channel?.close()

                val scope = activeScope ?: return
                if (tailWav.isEmpty() && accumulatedProviderTranscript.isBlank() && consumer?.isActive != true) {
                    val msg = "No speech detected. Tap the button and speak clearly."
                    _stateFlow.value = CaptureState.Failed(msg)
                    onError(msg, false)
                    return
                }

                _stateFlow.value = CaptureState.Transcribing("Finalizing (${selection.label})...")
                transcribeJob?.cancel()
                transcribeJob = scope.launch {
                    try {
                        // Await any in-flight realtime segment + tail segment cleanly
                        consumer?.join()
                        realtimeConsumerJob = null
                        realtimeSegmentChannel = null

                        val finalTranscript = WrittenLanguageEngine.postProcessForLanguage(
                            UoaiProviderClient.sanitizeTranscriptionText(accumulatedProviderTranscript),
                            targetLang
                        )

                        if (UoaiProviderClient.isReliableTranscription(finalTranscript)) {
                            val result = AsrResult(
                                transcript = finalTranscript,
                                engineKind = selection.engineKind,
                                engineLabel = selection.label,
                                language = lastDetectedProviderLanguage
                            )
                            _stateFlow.value = CaptureState.Completed(result)
                            onResult(result)
                            return@launch
                        }

                        // Dedicated ASR fallback if Gemma 4 returned empty/unreliable on tail WAV
                        if (selection.engineKind == AsrEngineKind.GEMMA4_DIRECT &&
                            !selection.fallbackDedicatedModelId.isNullOrBlank() &&
                            tailWav.isNotEmpty()
                        ) {
                            gemmaAudioVerifiedUnreliable = true
                            _stateFlow.value = CaptureState.Transcribing("Retrying with dedicated ASR...")
                            val retry = uoaiProviderClient.transcribeAudioWav(
                                wavBytes = tailWav,
                                model = selection.fallbackDedicatedModelId,
                                language = targetLang.asrLanguageHint
                            )
                            val retryText = WrittenLanguageEngine.postProcessForLanguage(
                                UoaiProviderClient.sanitizeTranscriptionText(retry.text),
                                targetLang
                            )
                            if (UoaiProviderClient.isReliableTranscription(retryText)) {
                                val res = AsrResult(
                                    transcript = retryText,
                                    engineKind = AsrEngineKind.PROVIDER_DEDICATED_ASR,
                                    engineLabel = "UOAI ASR (${retry.model})",
                                    language = retry.language
                                )
                                _stateFlow.value = CaptureState.Completed(res)
                                onResult(res)
                                return@launch
                            }
                        }

                        val err = realtimeProviderError
                        if (err is UoaiApiException) {
                            val msg = when (err.httpCode) {
                                403 -> "ASR permission disabled in UOAI Provider. Using Device ASR next."
                                503 -> "Audio model busy/unavailable. Using Device ASR next."
                                else -> err.message
                            }
                            val fallbackOk = isPlatformAsrAvailable()
                            _stateFlow.value = CaptureState.Failed(msg, suggestPlatformFallback = fallbackOk)
                            onError(msg, fallbackOk)
                            return@launch
                        }

                        val msg = "No clear speech detected. Tap again to speak."
                        _stateFlow.value = CaptureState.Failed(msg, suggestPlatformFallback = isPlatformAsrAvailable())
                        onError(msg, isPlatformAsrAvailable())
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (apiErr: UoaiApiException) {
                        Log.w(TAG, "Provider ASR failed (${apiErr.httpCode}/${apiErr.errorCode}): ${apiErr.message}")
                        val msg = when (apiErr.httpCode) {
                            403 -> "ASR permission disabled in UOAI Provider. Using Device ASR next."
                            503 -> "Audio model busy/unavailable. Using Device ASR next."
                            else -> apiErr.message
                        }
                        val fallbackOk = isPlatformAsrAvailable()
                        _stateFlow.value = CaptureState.Failed(msg, suggestPlatformFallback = fallbackOk)
                        onError(msg, fallbackOk)
                    } catch (e: Exception) {
                        Log.w(TAG, "Provider ASR error: ${e.message}")
                        val msg = e.message ?: "Voice transcription failed."
                        val fallbackOk = isPlatformAsrAvailable()
                        _stateFlow.value = CaptureState.Failed(msg, suggestPlatformFallback = fallbackOk)
                        onError(msg, fallbackOk)
                    }
                }
            }

            AsrEngineKind.PLATFORM_DEFAULT_ASR -> {
                _stateFlow.value = CaptureState.Transcribing("Finalizing speech...")
                runCatching { platformRecognizer?.stopListening() }
            }
        }
    }

    private fun startPlatformSpeechRecognizer(
        selection: AsrSelection,
        targetLanguage: WrittenLanguage,
        onPartialTranscript: ((String) -> Unit)?,
        onResult: (AsrResult) -> Unit,
        onError: (String, Boolean) -> Unit
    ) {
        if (!isPlatformAsrAvailable()) {
            val msg = "No on-device or platform speech recognizer available."
            _stateFlow.value = CaptureState.Failed(msg)
            onError(msg, false)
            return
        }

        accumulatedPlatformSegments.clear()
        latestPlatformPartial = ""

        runCatching { platformRecognizer?.destroy() }
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
        platformRecognizer = recognizer

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                _stateFlow.value = CaptureState.Listening(
                    engineKind = AsrEngineKind.PLATFORM_DEFAULT_ASR,
                    engineLabel = selection.label,
                    amplitude = 0f,
                    partialText = ""
                )
            }

            override fun onBeginningOfSpeech() = Unit

            override fun onRmsChanged(rmsdB: Float) {
                val cur = _stateFlow.value
                if (cur is CaptureState.Listening) {
                    val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                    _stateFlow.value = cur.copy(amplitude = norm)
                }
            }

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                _stateFlow.value = CaptureState.Transcribing("Finalizing speech...")
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val rawPartial = matches?.firstOrNull().orEmpty().trim()
                val partial = WrittenLanguageEngine.postProcessForLanguage(rawPartial, targetLanguage)
                if (partial.isNotEmpty()) {
                    latestPlatformPartial = partial
                    val combined = buildString {
                        if (accumulatedPlatformSegments.isNotEmpty()) {
                            append(accumulatedPlatformSegments)
                            append(' ')
                        }
                        append(partial)
                    }
                    val cur = _stateFlow.value
                    if (cur is CaptureState.Listening) {
                        _stateFlow.value = cur.copy(partialText = combined)
                    }
                    onPartialTranscript?.invoke(combined)
                }
            }

            override fun onResults(results: Bundle?) {
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val finalChunk = WrittenLanguageEngine.postProcessForLanguage(
                    matches?.firstOrNull().orEmpty().trim(),
                    targetLanguage
                )
                val chosen = finalChunk.ifBlank { latestPlatformPartial }
                if (chosen.isNotBlank()) {
                    if (accumulatedPlatformSegments.isNotEmpty()) accumulatedPlatformSegments.append(' ')
                    accumulatedPlatformSegments.append(chosen)
                }
                val transcript = WrittenLanguageEngine.postProcessForLanguage(
                    accumulatedPlatformSegments.toString().trim(),
                    targetLanguage
                )
                if (transcript.isNotBlank()) {
                    val result = AsrResult(
                        transcript = transcript,
                        engineKind = AsrEngineKind.PLATFORM_DEFAULT_ASR,
                        engineLabel = selection.label,
                        language = Locale.getDefault().toLanguageTag()
                    )
                    _stateFlow.value = CaptureState.Completed(result)
                    onResult(result)
                } else {
                    val msg = "No speech detected. Try speaking closer to the mic."
                    _stateFlow.value = CaptureState.Failed(msg)
                    onError(msg, false)
                }
            }

            override fun onError(error: Int) {
                if (latestPlatformPartial.isNotBlank() &&
                    (error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || error == SpeechRecognizer.ERROR_NO_MATCH)
                ) {
                    val result = AsrResult(
                        transcript = latestPlatformPartial,
                        engineKind = AsrEngineKind.PLATFORM_DEFAULT_ASR,
                        engineLabel = selection.label,
                        language = Locale.getDefault().toLanguageTag()
                    )
                    _stateFlow.value = CaptureState.Completed(result)
                    onResult(result)
                    return
                }
                val msg = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH -> "No speech detected. Try speaking again."
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Listening timed out."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required."
                    SpeechRecognizer.ERROR_AUDIO -> "Audio capture error."
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer busy. Try again."
                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Device speech recognition unavailable offline."
                    else -> "Speech recognition error (code $error)."
                }
                _stateFlow.value = CaptureState.Failed(msg)
                onError(msg, false)
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2_400L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1_800L)
        }

        try {
            recognizer.startListening(intent)
        } catch (e: Exception) {
            val msg = "Failed to start device speech recognizer: ${e.message}"
            _stateFlow.value = CaptureState.Failed(msg)
            onError(msg, false)
        }
    }

    fun cancelCapture() {
        transcribeJob?.cancel()
        transcribeJob = null
        realtimeSegmentChannel?.close()
        realtimeSegmentChannel = null
        realtimeConsumerJob?.cancel()
        realtimeConsumerJob = null
        accumulatedProviderTranscript = ""
        lastDetectedProviderLanguage = null
        realtimeProviderError = null
        pcmRecorder.stopAndDiscard()
        runCatching { platformRecognizer?.cancel() }
        runCatching { platformRecognizer?.destroy() }
        platformRecognizer = null
        activeSelection = null
        latestPlatformPartial = ""
        accumulatedPlatformSegments.clear()
        _stateFlow.value = CaptureState.Idle
    }

    companion object {
        private const val TAG = "VoiceAsrCoordinator"

        /**
         * Pure selection policy choosing Gemma 4 direct audio -> dedicated ASR -> null (fallback to platform).
         */
        fun selectEngineFromAudioStatus(
            status: UoaiAudioStatus?,
            gemmaVerifiedUnreliable: Boolean = false
        ): AsrSelection? {
            if (status == null) return null

            if (status.gemma4AudioReady && !gemmaVerifiedUnreliable) {
                val modelId = status.gemma4ModelId ?: UoaiProviderClient.DEFAULT_MODEL
                return AsrSelection(
                    engineKind = AsrEngineKind.GEMMA4_DIRECT,
                    modelId = modelId,
                    label = AsrEngineKind.GEMMA4_DIRECT.displayLabel,
                    fallbackDedicatedModelId = if (status.dedicatedAsrReady) status.dedicatedAsrModelId else null
                )
            }

            if (status.dedicatedAsrReady) {
                val modelId = status.dedicatedAsrModelId ?: UoaiProviderClient.DEFAULT_MODEL
                return AsrSelection(
                    engineKind = AsrEngineKind.PROVIDER_DEDICATED_ASR,
                    modelId = modelId,
                    label = "${AsrEngineKind.PROVIDER_DEDICATED_ASR.displayLabel} ($modelId)"
                )
            }

            return null
        }
    }
}
