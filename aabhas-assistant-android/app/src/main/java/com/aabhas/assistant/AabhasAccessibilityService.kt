package com.aabhas.assistant

import android.accessibilityservice.AccessibilityService
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.icu.text.Transliterator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AabhasAccessibilityService : AccessibilityService(), TextToSpeech.OnInitListener {
    companion object {
        @Volatile private var activeService: AabhasAccessibilityService? = null

        fun setMasterEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences("aabhas_settings", Context.MODE_PRIVATE)
                .edit().putBoolean("master_enabled", enabled).apply()
            activeService?.applyMasterEnabled(enabled)
        }
    }

    private var windowManager: WindowManager? = null
    private var floatingButton: TextView? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var textToSpeech: TextToSpeech? = null
    private val handler = Handler(Looper.getMainLooper())
    private var assistantEnabled = false
    private var commandsPaused = false
    private var dictationMode = false
    private var torchOn = false
    private var torchCameraId: String? = null
    private var isSpeaking = false
    private var toneGenerator: ToneGenerator? = null
    private var floatingParams: WindowManager.LayoutParams? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        textToSpeech = TextToSpeech(this, this)
        activeService = this
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val masterEnabled = getSharedPreferences("aabhas_settings", MODE_PRIVATE)
            .getBoolean("master_enabled", false)
        if (masterEnabled) addFloatingButton()
        if (SpeechRecognizer.isRecognitionAvailable(this)) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
            speechRecognizer?.setRecognitionListener(recognitionListener)
        } else {
            speak("इस फोन में Speech Recognition उपलब्ध नहीं है।")
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            textToSpeech?.language = Locale("hi", "IN")
            textToSpeech?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) { isSpeaking = true }
                override fun onDone(utteranceId: String?) {
                    handler.post {
                        isSpeaking = false
                        if (assistantEnabled && !isSpeaking) listenAgain(350)
                    }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    handler.post {
                        isSpeaking = false
                        if (assistantEnabled) listenAgain(500)
                    }
                }
            })
        }
    }

    private fun addFloatingButton() {
        if (floatingButton != null) return
        if (!getSharedPreferences("aabhas_settings", MODE_PRIVATE).getBoolean("master_enabled", false)) return
        val prefs = getSharedPreferences("aabhas_settings", MODE_PRIVATE)
        val button = TextView(this).apply {
            text = "A"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF2457C5.toInt())
                setStroke(2, 0xFFFFFFFF.toInt())
            }
            contentDescription = "Aabhas Assistant. दबाकर चालू या बंद करें। लंबे समय तक दबाकर खिसकाएँ।"
            isFocusable = true
            isClickable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            setOnClickListener { toggleAssistant() }
        }
        val params = WindowManager.LayoutParams(
            dp(58), dp(58),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt("floating_x", dp(12))
            y = prefs.getInt("floating_y", dp(90))
        }
        floatingParams = params
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var downTime = 0L
        var moved = false
        button.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    downTime = SystemClock.uptimeMillis()
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val elapsed = SystemClock.uptimeMillis() - downTime
                    val distance = kotlin.math.hypot(
                        (event.rawX - downX).toDouble(),
                        (event.rawY - downY).toDouble()
                    )
                    if (elapsed >= ViewConfiguration.getLongPressTimeout() &&
                        distance > ViewConfiguration.get(this).scaledTouchSlop) {
                        moved = true
                        params.x = (startX + event.rawX - downX).toInt().coerceAtLeast(0)
                        params.y = (startY + event.rawY - downY).toInt().coerceAtLeast(0)
                        try { windowManager?.updateViewLayout(view, params) } catch (_: Exception) { }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val elapsed = SystemClock.uptimeMillis() - downTime
                    val distance = kotlin.math.hypot(
                        (event.rawX - downX).toDouble(),
                        (event.rawY - downY).toDouble()
                    )
                    if (moved || (elapsed >= ViewConfiguration.getLongPressTimeout() &&
                        distance > ViewConfiguration.get(this).scaledTouchSlop)) {
                        prefs.edit().putInt("floating_x", params.x).putInt("floating_y", params.y).apply()
                    } else {
                        view.performClick()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }
        try {
            windowManager?.addView(button, params)
            floatingButton = button
        } catch (_: Exception) {
            speak("Floating Button स्क्रीन पर नहीं दिख पाया।")
        }
    }

    private fun applyMasterEnabled(enabled: Boolean) {
        if (enabled) {
            addFloatingButton()
            speak("Aabhas Assistant सुविधा चालू है। Floating A बटन दबाकर सुनना शुरू करें।")
        } else {
            assistantEnabled = false
            dictationMode = false
            commandsPaused = false
            speechRecognizer?.cancel()
            handler.removeCallbacksAndMessages(null)
            if (torchOn) {
                try {
                    torchCameraId?.let { (getSystemService(CAMERA_SERVICE) as CameraManager).setTorchMode(it, false) }
                } catch (_: Exception) { }
                torchOn = false
            }
            removeFloatingButton()
            speak("Aabhas Assistant की सभी सुविधाएँ बंद हैं। TalkBack चालू रहेगा।")
        }
    }

    private fun removeFloatingButton() {
        try {
            floatingButton?.let { windowManager?.removeView(it) }
        } catch (_: Exception) { }
        floatingButton = null
    }

    private fun toggleAssistant() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            speak("Microphone अनुमति नहीं मिली है। Aabhas ऐप खोलकर Microphone अनुमति दें।")
            try {
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) { }
            return
        }
        assistantEnabled = !assistantEnabled
        if (assistantEnabled) {
            commandsPaused = true
            dictationMode = false
            updateButton("A", "Aabhas सुन रहा है। Start बोलकर कमांड शुरू करें।")
            speak("Started Aabhas Assistant. Start boliye.")
            listenAgain(250)
        } else {
            dictationMode = false
            commandsPaused = false
            speechRecognizer?.cancel()
            updateButton("A", "Aabhas बंद है। चालू करने के लिए दबाएँ।")
            speak("Aabhas Assistant बंद है।")
        }
    }

    private fun updateButton(label: String, description: String) {
        floatingButton?.text = label
        floatingButton?.contentDescription = description
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private val recognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onError(error: Int) {
            if (assistantEnabled && !isSpeaking) listenAgain(700)
        }

        override fun onResults(results: Bundle?) {
            val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull().orEmpty().trim()
            if (phrase.isNotBlank()) processPhrase(phrase)
            if (assistantEnabled) listenAgain(350)
        }

        override fun onPartialResults(partialResults: Bundle?) {}
    }

    private fun listenAgain(delay: Long) {
        handler.postDelayed({
            if (!assistantEnabled || isSpeaking) return@postDelayed
            try {
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "hi-IN")
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                }
                speechRecognizer?.startListening(intent)
            } catch (_: Exception) {
                handler.postDelayed({ if (assistantEnabled) listenAgain(1000) }, 1000)
            }
        }, delay)
    }

    private fun processPhrase(original: String) {
        val phrase = original.lowercase(Locale.ROOT).trim()
        if (commandsPaused) {
            if (phrase == "start" || phrase == "शुरू" || phrase == "स्टार्ट") {
                playTick()
                commandsPaused = false
                speak("Aabhas Assistant start.")
            }
            return
        }
        if (phrase == "stop" || phrase == "रुको" || phrase == "स्टॉप") {
            playTick()
            dictationMode = false
            commandsPaused = true
            speak("Stop. कमांड रोक दी गई हैं। फिर से शुरू करने के लिए Start बोलें।")
            return
        }
        if (phrase == "start" || phrase == "शुरू" || phrase == "स्टार्ट") {
            playTick()
            commandsPaused = false
            speak("Aabhas Assistant start.")
            return
        }
        if (dictationMode) {
            typeIntoFocusedField(toRomanHindi(original))
            return
        }
        if (!isKnownCommand(phrase)) return
        playTick()
        when {
            phrase == "type" || phrase == "टाइप" || phrase == "टाइपिंग" -> { dictationMode = true; speak("अब बोलकर लिखें। Stop बोलने पर टाइपिंग रुकेगी।") }
            phrase == "command" || phrase == "commands" || phrase == "कमांड" || phrase == "कमांड लिस्ट" -> speak("कमांड हैं: Start, Stop, Type, Next, Previous, Click, Select, Back, Home, Recent, Notification, Open, Torch, Battery, Time और Date।")
            phrase == "next" || phrase == "अगला" || phrase == "आगे" -> moveAccessibilityFocus(true)
            phrase == "previous" || phrase == "prev" || phrase == "पीछे" || phrase == "पिछला" -> moveAccessibilityFocus(false)
            phrase == "click" || phrase == "क्लिक" -> clickFocusedNode()
            phrase == "select" || phrase == "सेलेक्ट" || phrase == "long press" || phrase == "लॉन्ग प्रेस" || phrase == "लंबा प्रेस" -> longPressFocusedNode()
            phrase == "back" || phrase == "वापस" -> performGlobalAction(GLOBAL_ACTION_BACK)
            phrase == "home" || phrase == "होम" -> performGlobalAction(GLOBAL_ACTION_HOME)
            phrase == "recent" || phrase == "recents" || phrase == "रिसेंट" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            phrase == "notification" || phrase == "notifications" || phrase == "नोटिफिकेशन" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            phrase == "torch" || phrase == "टॉर्च" || phrase == "flashlight" -> toggleTorch()
            phrase == "battery" || phrase == "बैटरी" -> announceBattery()
            phrase == "time" || phrase == "समय" -> speak("अभी समय है " + SimpleDateFormat("h:mm a", Locale("hi", "IN")).format(Date()))
            phrase == "date" || phrase == "तारीख" || phrase == "दिनांक" -> speak("आज की तारीख है " + SimpleDateFormat("d MMMM yyyy", Locale("hi", "IN")).format(Date()))
            phrase.startsWith("open ") || phrase.startsWith("खोलो ") || phrase.startsWith("ओपन ") -> openApplication(phrase.substringAfter(' ').trim())
        }
    }

    private fun isKnownCommand(phrase: String): Boolean {
        val allowed = setOf("type", "टाइप", "टाइपिंग", "command", "commands", "कमांड", "कमांड लिस्ट", "next", "अगला", "आगे", "previous", "prev", "पीछे", "पिछला", "click", "क्लिक", "select", "सेलेक्ट", "long press", "लॉन्ग प्रेस", "लंबा प्रेस", "back", "वापस", "home", "होम", "recent", "recents", "रिसेंट", "notification", "notifications", "नोटिफिकेशन", "torch", "टॉर्च", "flashlight", "battery", "बैटरी", "time", "समय", "date", "तारीख", "दिनांक")
        return phrase in allowed || phrase.startsWith("open ") || phrase.startsWith("खोलो ") || phrase.startsWith("ओपन ")
    }

    private fun playTick() {
        try {
            if (toneGenerator == null) toneGenerator = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 45)
            toneGenerator?.startTone(ToneGenerator.TONE_PROP_BEEP, 65)
        } catch (_: Exception) { }
    }
    private fun focusedNode(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        return root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
            ?: root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
    }

    private fun clickFocusedNode() {
        val node = focusedNode()
        if (node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) {
            speak("क्लिक किया।")
        } else {
            speak("इस आइटम पर क्लिक नहीं हो पाया।")
        }
    }

    private fun longPressFocusedNode() {
        val node = focusedNode()
        if (node?.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK) == true) {
            speak("लॉन्ग प्रेस किया।")
        } else {
            speak("इस आइटम पर लॉन्ग प्रेस नहीं हो पाया।")
        }
    }

    private fun moveAccessibilityFocus(forward: Boolean) {
        val root = rootInActiveWindow
        if (root == null) {
            speak("स्क्रीन का आइटम नहीं मिला।")
            return
        }
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        collectFocusableNodes(root, nodes)
        val current = focusedNode()
        val index = nodes.indexOfFirst { it == current }
        val targetIndex = if (forward) {
            if (index < 0) 0 else index + 1
        } else {
            if (index < 0) nodes.lastIndex else index - 1
        }
        if (targetIndex !in nodes.indices) {
            speak(if (forward) "आखिरी आइटम है।" else "पहला आइटम है।")
            return
        }
        val target = nodes[targetIndex]
        target.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        val label = target.text?.toString()?.takeIf { it.isNotBlank() }
            ?: target.contentDescription?.toString()?.takeIf { it.isNotBlank() }
        if (label != null) speak(label)
    }

    private fun collectFocusableNodes(node: AccessibilityNodeInfo, output: MutableList<AccessibilityNodeInfo>) {
        if (node.isVisibleToUser && (node.isFocusable || node.isClickable || node.isEditable)) {
            output.add(node)
        }
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { collectFocusableNodes(it, output) }
        }
    }

    private fun toRomanHindi(text: String): String {
        return try {
            Transliterator.getInstance("Devanagari-Latin; Latin-ASCII").transliterate(text)
                .replace("’", "'")
                .trim()
        } catch (_: Exception) {
            text
        }
    }

    private fun typeIntoFocusedField(spokenText: String) {
        val node = focusedNode()
        if (node == null || !node.isEditable) {
            speak("पहले किसी लिखने वाले बॉक्स पर क्लिक करें।")
            return
        }
        val previous = node.text?.toString().orEmpty()
        val combined = if (previous.isBlank()) spokenText else "$previous $spokenText"
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, combined)
        }
        if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            speak("लिख दिया।")
        } else {
            speak("यहाँ लिखना संभव नहीं हुआ।")
        }
    }

    private fun openApplication(name: String) {
        val target = name.removePrefix("the ").trim()
        openKnownApplication(target)
    }

    private fun openKnownApplication(name: String) {
        val aliases = mapOf(
            "whatsapp" to "com.whatsapp",
            "व्हाट्सएप" to "com.whatsapp",
            "youtube" to "com.google.android.youtube",
            "यूट्यूब" to "com.google.android.youtube",
            "gemini" to "com.google.android.apps.bard",
            "जेमिनी" to "com.google.android.apps.bard",
            "chatgpt" to "com.openai.chatgpt",
            "चैटजीपीटी" to "com.openai.chatgpt",
            "google" to "com.google.android.googlequicksearchbox",
            "गूगल" to "com.google.android.googlequicksearchbox",
            "play store" to "com.android.vending",
            "प्ले स्टोर" to "com.android.vending"
        )
        val normalized = name.trim()
        val packageName = aliases.entries.firstOrNull {
            normalized == it.key || normalized.contains(it.key)
        }?.value
        val intent = packageName?.let { packageManager.getLaunchIntentForPackage(it) }
            ?: findAppIntentByLabel(normalized)
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                startActivity(intent)
                speak("$normalized खोल रहा हूँ।")
            } catch (_: Exception) {
                speak("ऐप नहीं खुल पाया।")
            }
        } else {
            speak("$normalized नाम का ऐप नहीं मिला।")
        }
    }

    private fun findAppIntentByLabel(query: String): Intent? {
        val apps = packageManager.getInstalledApplications(PackageManager.GET_META_DATA)
        val match = apps.firstOrNull {
            packageManager.getApplicationLabel(it).toString().contains(query, ignoreCase = true)
        } ?: return null
        return packageManager.getLaunchIntentForPackage(match.packageName)
    }

    private fun toggleTorch() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            speak("Torch चलाने के लिए Camera अनुमति चाहिए। Aabhas ऐप की अनुमति स्क्रीन खोलें।")
            try {
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) { }
            return
        }
        try {
            val manager = getSystemService(CAMERA_SERVICE) as CameraManager
            if (torchCameraId == null) {
                torchCameraId = manager.cameraIdList.firstOrNull { id ->
                    manager.getCameraCharacteristics(id)
                        .get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                }
            }
            val id = torchCameraId ?: run {
                speak("इस फोन में Torch उपलब्ध नहीं है।")
                return
            }
            torchOn = !torchOn
            manager.setTorchMode(id, torchOn)
            speak(if (torchOn) "Torch चालू।" else "Torch बंद।")
        } catch (_: Exception) {
            torchOn = false
            speak("Torch नहीं बदल पाया।")
        }
    }

    private fun announceBattery() {
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra("level", -1) ?: -1
        val scale = battery?.getIntExtra("scale", 100) ?: 100
        if (level >= 0 && scale > 0) speak("बैटरी " + (level * 100 / scale) + " प्रतिशत है।")
        else speak("बैटरी की जानकारी नहीं मिली।")
    }

    private fun speak(message: String) {
        speechRecognizer?.cancel()
        isSpeaking = true
        val id = "aabhas_voice_" + SystemClock.uptimeMillis()
        val result = textToSpeech?.speak(message, TextToSpeech.QUEUE_FLUSH, null, id)
        if (result == null || result == TextToSpeech.ERROR) {
            isSpeaking = false
            if (assistantEnabled) listenAgain(500)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // TalkBack remains the primary screen reader. Aabhas only handles explicit voice commands.
    }

    override fun onInterrupt() {
        speechRecognizer?.cancel()
    }

    override fun onDestroy() {
        assistantEnabled = false
        handler.removeCallbacksAndMessages(null)
        speechRecognizer?.destroy()
        textToSpeech?.shutdown()
        toneGenerator?.release()
        toneGenerator = null
        try {
            floatingButton?.let { windowManager?.removeView(it) }
        } catch (_: Exception) {
        }
        floatingButton = null
        if (activeService === this) activeService = null
        super.onDestroy()
    }
}
