package com.frogobox.appkeyboard.util

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import java.util.Locale

/**
 * Native SpeechRecognizer wrapper for on-keyboard voice typing dictation.
 * Streams recognized words directly into the IME input connection with lifecycle safety and amplitude callbacks.
 */
class VoiceTypingHelper(
    private val context: Context
) {

    enum class State {
        IDLE,
        INITIALIZING,
        LISTENING,
        PROCESSING,
        ERROR
    }

    var currentState: State = State.IDLE
        private set

    val isListening: Boolean
        get() = currentState == State.LISTENING

    private var speechRecognizer: SpeechRecognizer? = null

    var onTextReceived: ((text: String, isFinal: Boolean) -> Unit)? = null
    var onRmsChanged: ((amplitude: Float) -> Unit)? = null
    var onStateChanged: ((State) -> Unit)? = null
    var onErrorOccurred: ((errorMessage: String) -> Unit)? = null

    /**
     * Checks if the device supports speech recognition.
     */
    fun isAvailable(): Boolean {
        return SpeechRecognizer.isRecognitionAvailable(context)
    }

    /**
     * Checks if RECORD_AUDIO permission has been granted.
     */
    fun hasPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Starts voice recognition listening session.
     */
    fun startListening(): Boolean {
        if (!hasPermission()) {
            notifyError("Microphone permission (RECORD_AUDIO) is required.")
            return false
        }

        if (!isAvailable()) {
            notifyError("Speech Recognition service is not available on this device.")
            return false
        }

        try {
            try {
                speechRecognizer?.cancel()
            } catch (_: Exception) {}
            ensureRecognizer()

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.US.toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }

            updateState(State.INITIALIZING)
            speechRecognizer?.startListening(intent)
            return true
        } catch (e: Exception) {
            notifyError("Failed to start voice typing: ${e.localizedMessage}")
            return false
        }
    }

    /**
     * Signals the recognizer to finish capturing speech and finalize any pending transcription.
     */
    fun finishListening() {
        try {
            speechRecognizer?.stopListening()
        } catch (_: Exception) {
        }
        if (currentState == State.LISTENING || currentState == State.INITIALIZING) {
            updateState(State.PROCESSING)
        }
        onRmsChanged?.invoke(0f)
    }

    /**
     * Cancels and resets the active listening session immediately.
     */
    fun stopListening() {
        try {
            speechRecognizer?.cancel()
        } catch (_: Exception) {
        }
        updateState(State.IDLE)
        onRmsChanged?.invoke(0f)
    }

    /**
     * Releases the speech recognizer resources completely.
     * Must be called during onFinishInputView or onDestroy.
     */
    fun destroy() {
        stopListening()
        try {
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        }
        speechRecognizer = null
        updateState(State.IDLE)
    }

    private fun ensureRecognizer() {
        if (speechRecognizer == null) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
                setRecognitionListener(createListener())
            }
        }
    }

    private fun updateState(newState: State) {
        currentState = newState
        onStateChanged?.invoke(newState)
    }

    private fun notifyError(message: String) {
        updateState(State.ERROR)
        onErrorOccurred?.invoke(message)
    }

    private fun createListener(): RecognitionListener {
        return object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                updateState(State.LISTENING)
            }

            override fun onBeginningOfSpeech() {
                updateState(State.LISTENING)
            }

            override fun onRmsChanged(rmsdB: Float) {
                // Normalize rmsdB (-2dB to ~10dB) into 0.0f..1.0f range
                val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                onRmsChanged?.invoke(normalized)
            }

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                updateState(State.PROCESSING)
                onRmsChanged?.invoke(0f)
            }

            override fun onError(error: Int) {
                try {
                    speechRecognizer?.cancel()
                } catch (_: Exception) {}
                val errorMsg = when (error) {
                    SpeechRecognizer.ERROR_AUDIO -> "Audio recording error."
                    SpeechRecognizer.ERROR_CLIENT -> "Speech recognition client error."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required."
                    SpeechRecognizer.ERROR_NETWORK -> "Speech recognition network error."
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Voice network connection timed out."
                    SpeechRecognizer.ERROR_NO_MATCH -> "No speech detected."
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech service is busy."
                    SpeechRecognizer.ERROR_SERVER -> "Voice server error."
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Speech input timed out."
                    12 -> "Selected speech language is not supported."
                    13 -> "Offline voice recognition pack is unavailable."
                    else -> "Speech recognition error (code: $error)."
                }
                notifyError(errorMsg)
            }

            override fun onResults(results: Bundle?) {
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val recognizedText = matches?.firstOrNull().orEmpty()
                if (recognizedText.isNotBlank()) {
                    onTextReceived?.invoke(recognizedText, true)
                }
                updateState(State.IDLE)
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val partialText = matches?.firstOrNull().orEmpty()
                if (partialText.isNotBlank()) {
                    onTextReceived?.invoke(partialText, false)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        }
    }
}
