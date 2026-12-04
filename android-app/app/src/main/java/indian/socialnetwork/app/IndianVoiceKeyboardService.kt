package indian.socialnetwork.app

import android.inputmethodservice.InputMethodService
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.View
import android.view.inputmethod.InputConnection
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

class IndianVoiceKeyboardService : InputMethodService() {
    private var recognizer: SpeechRecognizer? = null
    private var status: TextView? = null
    private var recognitionLanguage = "hi-IN"

    override fun onCreateInputView(): View {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(4, 4, 4, 4) }
        status = TextView(this).apply {
            text = "Indian Voice Keyboard"
            contentDescription = "Indian Voice Keyboard की स्थिति"
            textSize = 16f
        }
        root.addView(status)
        root.addView(row(listOf("q","w","e","r","t","y","u","i","o","p")))
        root.addView(row(listOf("a","s","d","f","g","h","j","k","l")))
        root.addView(row(listOf("z","x","c","v","b","n","m")))
        root.addView(row(listOf("बोलें", "भाषा", "स्पेस", "मिटाएँ", "Enter")))
        return root
    }

    private fun updateStatus(message: String) {
        status?.text = message
        status?.announceForAccessibility(message)
    }

    private fun row(keys: List<String>): LinearLayout {
        val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        keys.forEach { key ->
            val button = Button(this).apply {
                text = key
                contentDescription = when (key) {
                    "बोलें" -> "आवाज़ से टाइप करें"
                    "भाषा" -> "हिंदी और English voice typing की भाषा बदलें"
                    "स्पेस" -> "स्पेस"
                    "मिटाएँ" -> "पिछला अक्षर मिटाएँ"
                    "Enter" -> "नई लाइन"
                    else -> key
                }
                isAllCaps = false
                setOnClickListener { onKey(key) }
            }
            line.addView(button, LinearLayout.LayoutParams(0, 52, 1f))
        }
        return line
    }

    private fun onKey(key: String) {
        when (key) {
            "बोलें" -> startVoiceTyping()
            "भाषा" -> {
                recognitionLanguage = if (recognitionLanguage == "hi-IN") "en-IN" else "hi-IN"
                updateStatus(if (recognitionLanguage == "hi-IN") "हिंदी voice typing चुनी गई।" else "English voice typing selected.")
            }
            "स्पेस" -> currentInputConnection?.commitText(" ", 1)
            "मिटाएँ" -> currentInputConnection?.deleteSurroundingText(1, 0)
            "Enter" -> currentInputConnection?.commitText("\n", 1)
            else -> currentInputConnection?.commitText(key, 1)
        }
    }

    private fun startVoiceTyping() {
        val editorType = currentInputEditorInfo?.inputType ?: 0
        val variation = editorType and InputType.TYPE_MASK_VARIATION
        val isPasswordField = variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
            variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        if (isPasswordField) {
            updateStatus("सुरक्षा के लिए Password वाले box में Voice Typing बंद है।")
            return
        }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            updateStatus("पहले Indian Assistant खोलकर बोलकर कमांड दें और Microphone permission चालू करें।")
            return
        }
        if (Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            updateStatus("इस फोन में offline voice typing उपलब्ध नहीं है।")
            return
        }
        try {
            recognizer?.destroy()
            recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this).also { engine ->
                engine.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) { updateStatus("बोलिए, मैं टाइप कर रहा हूँ।") }
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = Unit
                    override fun onError(error: Int) {
                        updateStatus(if (error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                            error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED) {
                            if (recognitionLanguage == "hi-IN")
                                "Hindi offline voice pack उपलब्ध नहीं है। Indian Assistant खोलकर Hindi Voice Pack डाउनलोड करें।"
                            else "English offline voice model उपलब्ध नहीं है। भाषा बदलकर Hindi चुनें।"
                        } else "आवाज़ नहीं समझ आई। दोबारा बोलें।")
                        releaseRecognizer()
                    }
                    override fun onResults(results: Bundle?) {
                        val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                        releaseRecognizer()
                        insertSpokenText(spoken)
                    }
                    override fun onPartialResults(partialResults: Bundle?) = Unit
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
                val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, recognitionLanguage)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, recognitionLanguage)
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                }
                engine.startListening(request)
            }
        } catch (_: Exception) { updateStatus("Voice typing शुरू नहीं हो सकी।"); releaseRecognizer() }
    }

    private fun insertSpokenText(raw: String) {
        val connection: InputConnection = currentInputConnection ?: return
        val text = raw.trim()
        val normalized = text.lowercase(Locale.ROOT).trim().removeSuffix(".")
        val replaceSentence = normalized in listOf("rewrite sentence", "वाक्य दोबारा लिखो", "वाक्य बदलो")
        when (normalized) {
            in listOf(
                "delete previous word", "delete last word", "remove last word", "last word delete",
                "पिछला शब्द मिटाओ", "पिछला शब्द हटाओ", "पिछला शब्द डिलीट करो", "आखिरी शब्द हटाओ"
            ) -> {
                val before = connection.getTextBeforeCursor(100, 0)?.toString().orEmpty()
                val count = before.reversed().takeWhile { it.isWhitespace() }.length +
                    before.reversed().dropWhile { it.isWhitespace() }.takeWhile { !it.isWhitespace() }.length
                connection.deleteSurroundingText(count.coerceAtLeast(1), 0)
            }
            in listOf(
                "delete previous sentence", "delete last sentence",
                "वाक्य मिटाओ", "पिछला वाक्य मिटाओ", "पिछला वाक्य हटाओ",
                "rewrite sentence", "वाक्य दोबारा लिखो", "वाक्य बदलो"
            ) -> {
                val before = connection.getTextBeforeCursor(500, 0)?.toString().orEmpty()
                val boundary = maxOf(before.lastIndexOf('.'), before.lastIndexOf('।'), before.lastIndexOf('\n'))
                connection.deleteSurroundingText(before.length - boundary - 1, 0)
            }
            in listOf("comma", "कॉमा", "अल्पविराम") -> connection.commitText(", ", 1)
            in listOf("full stop", "period", "पूर्ण विराम", "फुल स्टॉप") -> connection.commitText("। ", 1)
            in listOf("new line", "नई लाइन", "अगली लाइन") -> connection.commitText("\n", 1)
            in listOf("space", "स्पेस") -> connection.commitText(" ", 1)
            else -> connection.commitText(text, 1)
        }
        updateStatus(if (text.isBlank()) "कुछ सुनाई नहीं दिया।" else "टाइप हो गया।")
        if (replaceSentence) {
            updateStatus("अब नया वाक्य बोलें।")
            startVoiceTyping()
        }
    }

    private fun releaseRecognizer() { recognizer?.destroy(); recognizer = null }
    override fun onFinishInput() { releaseRecognizer(); super.onFinishInput() }
    override fun onDestroy() { releaseRecognizer(); super.onDestroy() }
}
