package com.example.utils

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Feature 12: Voice-Based Complaint Input Helper (English & Kannada).
 * Wraps Android's on-device/system SpeechRecognizer cleanly with lifecycle safety,
 * service-availability checking, and deterministic error messages.
 * Transcribed text is returned strictly for citizen review/editing — never auto-submitted.
 */
class VoiceInputHelper(
    private val context: Context,
    private val onListeningStarted: () -> Unit,
    private val onPartialResult: (String) -> Unit,
    private val onFinalResult: (String) -> Unit,
    private val onError: (String) -> Unit
) {

    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening: Boolean = false

    fun isAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(context)

    fun isCurrentlyListening(): Boolean = isListening

    fun startListening(languageTag: String) {
        if (!isAvailable()) {
            onError(ERROR_SERVICE_UNAVAILABLE)
            return
        }
        stopListening()

        val recognizer = runCatching {
            SpeechRecognizer.createSpeechRecognizer(context)
        }.getOrNull()

        if (recognizer == null) {
            onError(ERROR_SERVICE_UNAVAILABLE)
            return
        }

        speechRecognizer = recognizer
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                isListening = true
                onListeningStarted()
            }

            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                isListening = false
            }

            override fun onError(error: Int) {
                isListening = false
                onError(mapSpeechErrorCode(error))
            }

            override fun onResults(results: Bundle?) {
                isListening = false
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val best = matches?.firstOrNull()?.trim().orEmpty()
                if (best.isNotEmpty()) {
                    onFinalResult(best)
                } else {
                    onError(mapSpeechErrorCode(SpeechRecognizer.ERROR_NO_MATCH))
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                if (partial.isNotEmpty()) {
                    onPartialResult(partial)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val intent = buildRecognizerIntent(languageTag)

        runCatching {
            recognizer.startListening(intent)
        }.onFailure {
            isListening = false
            onError(ERROR_SERVICE_UNAVAILABLE)
        }
    }

    fun hasFallbackActivity(): Boolean {
        val probeIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        return probeIntent.resolveActivity(context.packageManager) != null
    }

    fun buildRecognizerIntent(languageTag: String): Intent {
        return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
    }

    fun stopListening() {
        isListening = false
        runCatching { speechRecognizer?.stopListening() }
        runCatching { speechRecognizer?.cancel() }
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
    }

    fun destroy() {
        stopListening()
    }

    companion object {
        const val ERROR_SERVICE_UNAVAILABLE =
            "Speech recognition service is not available on this device. You can type your complaint directly."

        fun mapSpeechErrorCode(errorCode: Int): String = when (errorCode) {
            SpeechRecognizer.ERROR_AUDIO ->
                "Microphone audio error. Please check your microphone and try again."
            SpeechRecognizer.ERROR_CLIENT ->
                "Voice input was cancelled."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                "Microphone permission is required for voice input."
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                "Network is required for speech recognition in this language. Check your connection or type manually."
            SpeechRecognizer.ERROR_NO_MATCH ->
                "Could not understand speech clearly. Please speak again closer to the microphone."
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                "Speech recognizer is busy. Please wait a moment and try again."
            SpeechRecognizer.ERROR_SERVER ->
                "Speech recognition service encountered a server error. Please try again."
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                "No speech was detected. Tap the microphone and start speaking."
            else ->
                "Voice input failed (code $errorCode). Please try again or type manually."
        }

        fun mergeTranscript(existingText: String?, spokenText: String): String {
            val cleanSpoken = spokenText.trim()
            if (cleanSpoken.isEmpty()) return existingText.orEmpty()
            val cleanExisting = existingText?.trim().orEmpty()
            return if (cleanExisting.isEmpty()) cleanSpoken else "$cleanExisting $cleanSpoken"
        }
    }
}
