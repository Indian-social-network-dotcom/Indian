package indian.socialnetwork.app

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

class IndianOfflineRecognitionService : RecognitionService() {
    private var recognizer: SpeechRecognizer? = null
    private var activeCallback: Callback? = null

    override fun onStartListening(recognizerIntent: Intent, listener: Callback) {
        releaseRecognizer()
        activeCallback = listener
        if (Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            listener.error(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
            activeCallback = null
            return
        }
        try {
            val engine = SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
            recognizer = engine
            engine.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    activeCallback?.readyForSpeech(params ?: Bundle())
                }
                override fun onBeginningOfSpeech() { activeCallback?.beginningOfSpeech() }
                override fun onRmsChanged(rmsdB: Float) { activeCallback?.rmsChanged(rmsdB) }
                override fun onBufferReceived(buffer: ByteArray?) {
                    if (buffer != null) activeCallback?.bufferReceived(buffer)
                }
                override fun onEndOfSpeech() { activeCallback?.endOfSpeech() }
                override fun onError(error: Int) {
                    activeCallback?.error(error)
                    activeCallback = null
                    releaseRecognizer()
                }
                override fun onResults(results: Bundle?) {
                    activeCallback?.results(results ?: Bundle())
                    activeCallback = null
                    releaseRecognizer()
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    if (partialResults != null) activeCallback?.partialResults(partialResults)
                }
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            val request = Intent(recognizerIntent).apply {
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            engine.startListening(request)
        } catch (_: Exception) {
            listener.error(SpeechRecognizer.ERROR_CLIENT)
            activeCallback = null
            releaseRecognizer()
        }
    }

    override fun onStopListening(listener: Callback) {
        try {
            recognizer?.stopListening()
        } catch (_: Exception) {
            listener.error(SpeechRecognizer.ERROR_CLIENT)
            activeCallback = null
            releaseRecognizer()
        }
    }

    override fun onCancel(listener: Callback) {
        activeCallback = null
        try { recognizer?.cancel() } catch (_: Exception) { }
        releaseRecognizer()
    }

    private fun releaseRecognizer() {
        recognizer?.destroy()
        recognizer = null
    }

    override fun onDestroy() {
        activeCallback = null
        releaseRecognizer()
        super.onDestroy()
    }
}
