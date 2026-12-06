package com.frogobox.appkeyboard.speech

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.frogobox.appkeyboard.util.AiTextTransformer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Reliable Android [TextToSpeech] playback wrapper with sentence-boundary chunking,
 * automatic script/language matching, adjustable speech rate, and reactive playback state.
 */
@Singleton
class TtsPlaybackEngine @Inject constructor(
    @ApplicationContext private val context: Context
) {

    enum class TtsState {
        UNINITIALIZED,
        INITIALIZING,
        READY,
        SPEAKING,
        ERROR
    }

    private data class PendingSpeakRequest(
        val text: String,
        val rate: Float
    )

    private val _stateFlow = MutableStateFlow(TtsState.UNINITIALIZED)
    val stateFlow: StateFlow<TtsState> = _stateFlow.asStateFlow()

    private val _statusMessageFlow = MutableStateFlow("Speech engine idle")
    val statusMessageFlow: StateFlow<String> = _statusMessageFlow.asStateFlow()

    private val _errorFlow = MutableStateFlow<String?>(null)
    val errorFlow: StateFlow<String?> = _errorFlow.asStateFlow()

    private val _activeChunkFlow = MutableStateFlow(0)
    val activeChunkFlow: StateFlow<Int> = _activeChunkFlow.asStateFlow()

    private val _totalChunksFlow = MutableStateFlow(0)
    val totalChunksFlow: StateFlow<Int> = _totalChunksFlow.asStateFlow()

    private var tts: TextToSpeech? = null
    private var pendingRequest: PendingSpeakRequest? = null
    private var activeBatchPrefix: String = ""
    private var currentBatchLastIndex: Int = 0

    @Synchronized
    fun ensureInitialized() {
        val current = _stateFlow.value
        if (tts != null && (current == TtsState.READY || current == TtsState.SPEAKING || current == TtsState.INITIALIZING)) {
            return
        }
        _errorFlow.value = null
        _stateFlow.value = TtsState.INITIALIZING
        _statusMessageFlow.value = "Starting speech engine..."
        try {
            tts = TextToSpeech(context.applicationContext) { status ->
                onEngineInit(status)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to construct TextToSpeech: ${e.message}", e)
            _stateFlow.value = TtsState.ERROR
            _errorFlow.value = e.message ?: "Text-to-Speech unavailable on this device."
            _statusMessageFlow.value = "Speech unavailable"
            tts = null
            pendingRequest = null
        }
    }

    @Synchronized
    private fun onEngineInit(status: Int) {
        val engine = tts
        if (status != TextToSpeech.SUCCESS || engine == null) {
            Log.w(TAG, "TextToSpeech init failed with status=$status")
            _stateFlow.value = TtsState.ERROR
            _errorFlow.value = "Speech engine failed to initialize (code $status)."
            _statusMessageFlow.value = "Speech init failed"
            pendingRequest = null
            return
        }

        runCatching {
            engine.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
        }

        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                val parsedIdx = parseChunkIndex(utteranceId)
                if (parsedIdx >= 0) {
                    _activeChunkFlow.value = parsedIdx + 1
                }
                _stateFlow.value = TtsState.SPEAKING
                _statusMessageFlow.value = if (_totalChunksFlow.value > 1) {
                    "Speaking (${_activeChunkFlow.value}/${_totalChunksFlow.value})..."
                } else {
                    "Speaking..."
                }
            }

            override fun onDone(utteranceId: String?) {
                val parsedIdx = parseChunkIndex(utteranceId)
                val belongsToCurrent = utteranceId != null && utteranceId.startsWith(activeBatchPrefix)
                if (belongsToCurrent && parsedIdx >= currentBatchLastIndex) {
                    _stateFlow.value = TtsState.READY
                    _statusMessageFlow.value = "Finished speaking"
                    _activeChunkFlow.value = 0
                    _totalChunksFlow.value = 0
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                onUtteranceError(utteranceId, -1)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                onUtteranceError(utteranceId, errorCode)
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                if (utteranceId != null && utteranceId.startsWith(activeBatchPrefix)) {
                    _stateFlow.value = TtsState.READY
                    _statusMessageFlow.value = "Playback stopped"
                    _activeChunkFlow.value = 0
                    _totalChunksFlow.value = 0
                }
            }
        })

        _errorFlow.value = null
        _stateFlow.value = TtsState.READY
        _statusMessageFlow.value = "Speech engine ready"

        val pending = pendingRequest
        pendingRequest = null
        if (pending != null) {
            speakInternal(pending.text, pending.rate)
        }
    }

    private fun onUtteranceError(utteranceId: String?, errorCode: Int) {
        if (utteranceId == null || utteranceId.startsWith(activeBatchPrefix)) {
            _stateFlow.value = TtsState.READY
            _errorFlow.value = "Speech playback interrupted (code $errorCode)."
            _statusMessageFlow.value = "Speech playback error"
            _activeChunkFlow.value = 0
            _totalChunksFlow.value = 0
        }
    }

    @Synchronized
    fun speak(text: String, speechRate: Float = 1.0f) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return

        _errorFlow.value = null
        val currentState = _stateFlow.value
        if (tts == null || currentState == TtsState.UNINITIALIZED || currentState == TtsState.ERROR) {
            pendingRequest = PendingSpeakRequest(cleaned, speechRate)
            ensureInitialized()
            return
        }
        if (currentState == TtsState.INITIALIZING) {
            pendingRequest = PendingSpeakRequest(cleaned, speechRate)
            _statusMessageFlow.value = "Preparing speech engine..."
            return
        }
        speakInternal(cleaned, speechRate)
    }

    @Synchronized
    private fun speakInternal(text: String, speechRate: Float) {
        val engine = tts ?: return
        val clampedRate = speechRate.coerceIn(0.6f, 1.5f)
        val locale = detectLocaleForText(text)
        val langResult = runCatching { engine.setLanguage(locale) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            runCatching { engine.setLanguage(Locale.getDefault()) }
        }
        engine.setSpeechRate(clampedRate)

        val maxInputLen = runCatching { TextToSpeech.getMaxSpeechInputLength() }
            .getOrDefault(3500)
            .coerceIn(500, 3800)
        val chunks = splitIntoSpeakableChunks(text, maxChunkLength = maxInputLen)
        if (chunks.isEmpty()) return

        activeBatchPrefix = "${UUID.randomUUID()}_"
        currentBatchLastIndex = chunks.lastIndex
        _activeChunkFlow.value = 1
        _totalChunksFlow.value = chunks.size
        _stateFlow.value = TtsState.SPEAKING
        _statusMessageFlow.value = if (chunks.size > 1) "Speaking (1/${chunks.size})..." else "Speaking..."

        chunks.forEachIndexed { index, chunk ->
            val queueMode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val utteranceId = "$activeBatchPrefix$index"
            val params = Bundle().apply {
                putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
            }
            val code = engine.speak(chunk, queueMode, params, utteranceId)
            Log.d(TAG, "Enqueued TTS chunk $index/${chunks.size} locale=$locale rate=$clampedRate status=$code")
            if (code == TextToSpeech.ERROR) {
                _stateFlow.value = TtsState.ERROR
                _errorFlow.value = "Unable to queue speech audio on this device."
                _statusMessageFlow.value = "Speech error"
                return
            }
        }
    }

    @Synchronized
    fun stop() {
        pendingRequest = null
        activeBatchPrefix = ""
        runCatching { tts?.stop() }
        if (_stateFlow.value == TtsState.SPEAKING) {
            _stateFlow.value = TtsState.READY
            _statusMessageFlow.value = "Playback stopped"
            _activeChunkFlow.value = 0
            _totalChunksFlow.value = 0
        }
    }

    @Synchronized
    fun shutdown() {
        pendingRequest = null
        activeBatchPrefix = ""
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        _stateFlow.value = TtsState.UNINITIALIZED
        _statusMessageFlow.value = "Speech engine stopped"
        _activeChunkFlow.value = 0
        _totalChunksFlow.value = 0
    }

    private fun parseChunkIndex(utteranceId: String?): Int {
        if (utteranceId.isNullOrBlank() || !utteranceId.startsWith(activeBatchPrefix)) return -1
        return utteranceId.removePrefix(activeBatchPrefix).toIntOrNull() ?: -1
    }

    companion object {
        private const val TAG = "TtsPlaybackEngine"

        /**
         * Splits long text cleanly into sentence/clause-aligned chunks under [maxChunkLength]
         * so [TextToSpeech.getMaxSpeechInputLength] is never exceeded.
         */
        fun splitIntoSpeakableChunks(
            text: String,
            maxChunkLength: Int = 3200
        ): List<String> {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return emptyList()
            val safeLimit = maxChunkLength.coerceAtLeast(100)
            if (trimmed.length <= safeLimit) return listOf(trimmed)

            val chunks = mutableListOf<String>()
            var remaining = trimmed
            while (remaining.length > safeLimit) {
                val window = remaining.substring(0, safeLimit)
                val splitAt = listOf(
                    window.lastIndexOf(". "),
                    window.lastIndexOf("! "),
                    window.lastIndexOf("? "),
                    window.lastIndexOf('\n')
                ).maxOrNull()?.takeIf { it > safeLimit / 3 }
                    ?: window.lastIndexOf(' ').takeIf { it > safeLimit / 3 }
                    ?: safeLimit

                val pieceEnd = if (splitAt < safeLimit && window[splitAt] in charArrayOf('.', '!', '?')) {
                    splitAt + 1
                } else {
                    splitAt
                }
                val chunk = remaining.substring(0, pieceEnd).trim()
                if (chunk.isNotEmpty()) {
                    chunks.add(chunk)
                }
                remaining = remaining.substring(pieceEnd).trim()
            }
            if (remaining.isNotEmpty()) {
                chunks.add(remaining)
            }
            return chunks
        }

        /**
         * Selects an appropriate [Locale] for the script or language markers in [text].
         */
        fun detectLocaleForText(text: String): Locale {
            var devanagari = 0
            var hangul = 0
            var kana = 0
            var cjk = 0
            var arabic = 0
            var cyrillic = 0

            for (ch in text) {
                val code = ch.code
                when {
                    code in 0x0900..0x097F -> devanagari++
                    code in 0xAC00..0xD7AF || code in 0x1100..0x11FF -> hangul++
                    code in 0x3040..0x30FF -> kana++
                    code in 0x4E00..0x9FFF -> cjk++
                    code in 0x0600..0x06FF -> arabic++
                    code in 0x0400..0x04FF -> cyrillic++
                }
            }

            return when {
                devanagari >= 3 -> Locale.forLanguageTag("hi-IN")
                hangul >= 2 -> Locale.KOREA
                kana >= 2 -> Locale.JAPAN
                cjk >= 2 -> Locale.SIMPLIFIED_CHINESE
                arabic >= 3 -> Locale.forLanguageTag("ar")
                cyrillic >= 3 -> Locale.forLanguageTag("ru-RU")
                AiTextTransformer.looksIndonesian(text) -> Locale.forLanguageTag("id-ID")
                else -> Locale.US
            }
        }
    }
}

