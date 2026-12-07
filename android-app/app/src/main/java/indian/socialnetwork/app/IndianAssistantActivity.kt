package indian.socialnetwork.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.service.voice.VoiceInteractionService
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.provider.AlarmClock
import android.speech.tts.TextToSpeech
import android.view.WindowManager
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import org.json.JSONObject

class IndianAssistantActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var commandInput: EditText
    private var recognizer: SpeechRecognizer? = null
    private var torchOn = false
    private var pendingTorchState: Boolean? = null
    private var pendingContact: String? = null
    private var pendingWhatsApp: Pair<String, String>? = null
    private lateinit var hindiPackButton: Button
    private var textToSpeech: TextToSpeech? = null
    private var popupMode = false
    private var lastCommandWasHindi = true
    private val micTimeoutHandler = Handler(Looper.getMainLooper())
    private var speechStarted = false
    private var stopMicIfSilent = false
    private var pendingAutoVoiceTimeout = false
    private val micStartTimeout = Runnable {
        if (stopMicIfSilent && !speechStarted && !isFinishing) {
            destroyRecognizer()
            showStatus("2 सेकंड में बोलना शुरू नहीं हुआ, इसलिए माइक्रोफ़ोन बंद कर दिया गया।", speak = false)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        popupMode = intent.getBooleanExtra(EXTRA_POPUP, false)
        initTextToSpeech()
        if (popupMode) buildPopupUi() else buildAccessibleUi()
        if (popupMode) applyPopupWindow()
        if (applyPageToggle(intent)) return
        if (intent.getBooleanExtra(EXTRA_AUTO_VOICE, false)) {
            intent.removeExtra(EXTRA_AUTO_VOICE)
            startVoiceCommand(requireSpeechStartWithinTwoSeconds = true)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val wasPopup = popupMode
        popupMode = intent.getBooleanExtra(EXTRA_POPUP, false)
        if (wasPopup != popupMode) {
            if (popupMode) {
                buildPopupUi()
                applyPopupWindow()
            } else {
                buildAccessibleUi()
                window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                window.setBackgroundDrawable(ColorDrawable(Color.WHITE))
                window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            }
        }
        if (applyPageToggle(intent)) return
        if (intent.getBooleanExtra(EXTRA_AUTO_VOICE, false)) {
            intent.removeExtra(EXTRA_AUTO_VOICE)
            startVoiceCommand(requireSpeechStartWithinTwoSeconds = true)
        }
    }

    private fun initTextToSpeech() {
        textToSpeech = TextToSpeech(this) { result ->
            if (result == TextToSpeech.SUCCESS) {
                val language = textToSpeech?.setLanguage(Locale.forLanguageTag("hi-IN"))
                if (language == TextToSpeech.LANG_MISSING_DATA || language == TextToSpeech.LANG_NOT_SUPPORTED) {
                    textToSpeech?.setLanguage(Locale.US)
                }
            }
        }
    }

    private fun buildPopupUi() {
        // Keep the previous app visible behind this small translucent popup.
        commandInput = EditText(this).apply { visibility = android.view.View.GONE }
        hindiPackButton = Button(this).apply { visibility = android.view.View.GONE }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 20, 24, 16)
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = 28f
                setStroke(2, 0xFF2457A6.toInt())
            }
        }
        val title = TextView(this).apply {
            text = "Indian Assistant"
            textSize = 21f
            gravity = Gravity.CENTER
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        status = TextView(this).apply {
            text = "कमांड सुनने के लिए तैयार हूँ।"
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(0, 18, 0, 18)
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        root.addView(title, matchWrap())
        root.addView(status, matchWrap())
        // Tapping the popup body expands the assistant; OK remains a separate close action.
        root.isClickable = true
        root.setOnClickListener { expandToFullScreen() }
        // The popup has only one control, at the bottom: OK.
        root.addView(actionButton("OK") { finish() })
        setContentView(root)
    }

    private fun applyPopupWindow() {
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        val attributes = window.attributes
        attributes.dimAmount = 0.16f
        window.attributes = attributes
        val width = (resources.displayMetrics.widthPixels * 0.92f).toInt()
        window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
        window.setGravity(Gravity.CENTER)
    }

    private fun expandToFullScreen() {
        val launch = Intent(this, IndianAssistantActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(EXTRA_POPUP, false)
        }
        startActivity(launch)
    }

    private fun buildAccessibleUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 32, 28, 28)
            setBackgroundColor(0xFFF3F6FC.toInt())
        }
        val title = TextView(this).apply {
            text = "Indian Assistant"
            textSize = 28f
            setTextColor(0xFF173B70.toInt())
            gravity = Gravity.CENTER_VERTICAL
            contentDescription = "Indian Assistant. आपका स्मार्ट वॉइस सहायक।"
            if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        val commandLabel = TextView(this).apply {
            text = "कमांड इनपुट"
            textSize = 16f
            if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        commandInput = EditText(this).apply {
            hint = "कमांड लिखें या बोलें"
            textSize = 18f
            contentDescription = "कमांड इनपुट। यहाँ कमांड लिखें या बोलें।"
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        commandLabel.id = android.view.View.generateViewId()
        commandInput.setLabelFor(commandLabel.id)
        status = TextView(this).apply {
            text = if (isAssistantEnabled()) {
                "Assistant चालू है। माइक्रोफ़ोन दबाकर बोलें।"
            } else {
                "Assistant बंद है। पहले Assistant चालू करें।"
            }
            textSize = 16f
            setPadding(0, 20, 0, 20)
            contentDescription = text
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        root.addView(title, matchWrap())
        val welcome = TextView(this).apply {
            text = "हिंदी • Hinglish • English\nबोलकर या लिखकर फोन चलाएँ।"
            textSize = 17f
            setTextColor(0xFF334155.toInt())
            setPadding(0, 0, 0, 22)
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        root.addView(welcome, matchWrap())
        root.addView(commandLabel, matchWrap())
        root.addView(commandInput, matchWrap())
        root.addView(actionButton("कमांड चलाएँ") {
            runCommand(commandInput.text.toString())
        })
        root.addView(actionButton("Assistant चालू करें") {
            setAssistantEnabled(true)
            startVoiceCommand(requireSpeechStartWithinTwoSeconds = true)
        })
        root.addView(actionButton("Assistant बंद करें") { setAssistantEnabled(false) })
        root.addView(actionButton("बोलकर कमांड दें — हिंदी / Hinglish") {
            startVoiceCommand(requireSpeechStartWithinTwoSeconds = true)
        })
        root.addView(actionButton("Speak English Command — English में बोलें") {
            startVoiceCommand("en-IN", false, requireSpeechStartWithinTwoSeconds = true)
        })
        root.addView(actionButton("कमांड लिस्ट — क्या बोलें?") { showCommandList() })
        root.addView(actionButton("अपनी Voice Commands बनाएं / बदलें") { showCustomCommandEditor() })
        hindiPackButton = actionButton("हिंदी Offline Voice Pack डाउनलोड करें") { downloadHindiPack() }
        hindiPackButton.visibility = android.view.View.GONE
        root.addView(hindiPackButton)
        root.addView(actionButton("फ़्लोटिंग बटन चालू / बंद") { toggleFloatingButton() })
        root.addView(actionButton("Default Assistant सेटिंग्स") {
            openDefaultAssistantSettings()
        })
        root.addView(actionButton("Default Assistant में Indian कैसे चुनें?") {
            showDefaultAssistantGuide()
        })
        root.addView(status, matchWrap())
        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
    }

    private fun matchWrap() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { bottomMargin = 18 }

    private fun actionButton(label: String, action: () -> Unit) =
        Button(this).apply {
            text = label
            textSize = 17f
            contentDescription = label
            setOnClickListener { action() }
            layoutParams = matchWrap()
        }

    private fun hindiRecognizerIntent(languageCode: String = "hi-IN") = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        // Android 14+ can detect whether the user is speaking Hindi or Indian English.
        // Older versions retain Hindi recognition as the compatible fallback.
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageCode)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageCode)
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
        if (Build.VERSION.SDK_INT >= 34) {
            putExtra("android.speech.extra.ENABLE_LANGUAGE_DETECTION", true)
            putStringArrayListExtra(
                "android.speech.extra.LANGUAGE_DETECTION_ALLOWED_LANGUAGES",
                arrayListOf("hi-IN", "en-IN")
            )
            // Allow Android to switch between Hindi and English during mixed-language speech.
            putExtra("android.speech.extra.ENABLE_LANGUAGE_SWITCH", "balanced")
            putStringArrayListExtra(
                "android.speech.extra.LANGUAGE_SWITCH_ALLOWED_LANGUAGES",
                arrayListOf("hi-IN", "en-IN")
            )
        }
    }

    private fun startVoiceCommand(
        languageCode: String = "hi-IN",
        retryEnglish: Boolean = true,
        requireSpeechStartWithinTwoSeconds: Boolean = false
    ) {
        stopMicIfSilent = requireSpeechStartWithinTwoSeconds
        speechStarted = false
        micTimeoutHandler.removeCallbacks(micStartTimeout)
        if (!isAssistantEnabled()) {
            showStatus("Assistant बंद है। पहले इसे चालू करें।")
            return
        }
        hindiPackButton.visibility = android.view.View.GONE
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingAutoVoiceTimeout = requireSpeechStartWithinTwoSeconds
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_AUDIO)
            return
        }
        if (Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            showStatus("इस फ़ोन में offline voice recognition engine उपलब्ध नहीं है। कोई online recognition शुरू नहीं किया जाएगा।")
            hindiPackButton.isEnabled = false
            return
        }
        try {
            recognizer?.destroy()
            recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this).also { speech ->
                speech.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        showStatus("सुन रहा हूँ... हिंदी, Hinglish या English में कमांड बोलें।", speak = false)
                        if (stopMicIfSilent) micTimeoutHandler.postDelayed(micStartTimeout, 2000L)
                    }
                    override fun onBeginningOfSpeech() {
                        speechStarted = true
                        micTimeoutHandler.removeCallbacks(micStartTimeout)
                    }
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = showStatus("आपकी आवाज़ समझ रहा हूँ...", speak = false)
                    override fun onError(error: Int) {
                        destroyRecognizer()
                        if (retryEnglish && languageCode == "hi-IN") {
                            showStatus("हिंदी में आवाज़ साफ़ नहीं मिली। अब English में कमांड बोलें।", speak = false)
                            startVoiceCommand("en-IN", false, requireSpeechStartWithinTwoSeconds)
                            return
                        }
                        if (error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                            error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED) {
                            if (languageCode == "hi-IN") {
                                showStatus("हिंदी Offline Voice Pack इस फ़ोन में उपलब्ध नहीं है। Full Assistant में डाउनलोड का विकल्प मिलेगा।")
                                hindiPackButton.visibility = android.view.View.VISIBLE
                                hindiPackButton.isEnabled = true
                            } else {
                                showStatus("English Offline Voice Recognition इस फ़ोन में उपलब्ध नहीं है।")
                            }
                        } else {
                            showStatus("आवाज़ पहचानने में समस्या हुई। कोड $error। दोबारा कोशिश करें।")
                        }
                    }
                    override fun onResults(results: Bundle?) {
                        val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull().orEmpty()
                        destroyRecognizer()
                        if (spoken.isNotBlank()) {
                            hindiPackButton.visibility = android.view.View.GONE
                            commandInput.setText(spoken)
                            runCommand(spoken)
                        } else if (retryEnglish && languageCode == "hi-IN") {
                            showStatus("अब English में कमांड बोलें।", speak = false)
                            startVoiceCommand("en-IN", false, requireSpeechStartWithinTwoSeconds)
                        } else showStatus("कोई कमांड नहीं मिली।")
                    }
                    override fun onPartialResults(partialResults: Bundle?) = Unit
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
                speech.startListening(hindiRecognizerIntent(languageCode))
            }
        } catch (_: Exception) {
            destroyRecognizer()
            showStatus("Offline voice recognition शुरू नहीं हो सका। कृपया दोबारा कोशिश करें।")
            hindiPackButton.visibility = android.view.View.GONE
        }
    }

    private fun showCommandList() {
        val savedCustomCommands = readCustomCommands()
        val customItems = savedCustomCommands.keys().asSequence()
            .sortedByDescending { it.length }
            .map { alias -> "आपकी Custom Command: $alias। चलने वाला command: ${savedCustomCommands.optString(alias)}" }
            .toList()
        val items = customCommandOptions().map { (label, command) ->
            "$label। बोलें: $command"
        } + customItems + listOf(
            "Call [नाम] या [नाम] को Call करो। उदाहरण: Call Rahul। Contact का नाम English या Hindi लिपि में बोलें।",
            "[नाम] को Call करो या [नाम] को फोन लगाओ।",
            "Send WhatsApp message to [नाम] saying [मैसेज]। उदाहरण: Send WhatsApp message to Rahul saying Hello।",
            "[नाम] को WhatsApp पर message [मैसेज] भेजो।",
            "Send Indian message to [नाम] saying [मैसेज]।",
            "Indian पर [नाम] को message [मैसेज] भेजो।",
            "Open [ऐप का नाम] / Launch [ऐप का नाम]। केवल Command List में मौजूद installed apps चलेंगे।",
            "[ऐप का नाम] खोलो या [ऐप का नाम] खोलें।",
            "Open [website]। उदाहरण: youtube.com।",
            "Set an alarm for [समय]। उदाहरण: Set an alarm for 6 AM।",
            "हिंदी, Hinglish और English में कमांड बोलें। छोटी spelling गलती की अनुमति है, लेकिन सही कमांड से सबसे नज़दीकी और अधिक specific match चुना जाएगा।"
        )
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 12, 36, 12)
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        val intro = TextView(this).apply {
            text = "Assistant पहले पूरी Command List में exact अक्षर मिलाएगा। Exact match न मिलने पर ही छोटी spelling गलती जाँचेगा। एक से अधिक match होने पर अधिक specific और लंबी कमांड को प्राथमिकता मिलेगी। Unknown command पर कोई ऐप नहीं खोला जाएगा।"
            textSize = 16f
            setPadding(0, 8, 0, 20)
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        content.addView(intro, matchWrap())
        items.forEachIndexed { index, item ->
            val row = TextView(this).apply {
                text = (index + 1).toString() + ". " + item
                textSize = 17f
                setPadding(0, 14, 0, 14)
                isFocusable = true
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
                contentDescription = "कमांड " + (index + 1) + ": " + item
            }
            content.addView(row, matchWrap())
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }
        AlertDialog.Builder(this)
            .setTitle("कमांड लिस्ट — क्या बोलें?")
            .setView(scroll)
            .setPositiveButton("बंद करें", null)
            .show()
    }
    private fun downloadHindiPack() {
        if (Build.VERSION.SDK_INT < 33) {
            showStatus("इस Android version में ऐप के अंदर से voice pack डाउनलोड करने की सुविधा उपलब्ध नहीं है।")
            return
        }
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            showStatus("इस फ़ोन में on-device speech engine ही उपलब्ध नहीं है। Hindi pack डाउनलोड नहीं किया जा सकता।")
            return
        }
        try {
            recognizer?.destroy()
            recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this).also { speech ->
                hindiPackButton.isEnabled = false
                showStatus("Hindi Offline Voice Pack की उपलब्धता जाँच रहा हूँ...")
                if (Build.VERSION.SDK_INT >= 34) {
                    speech.triggerModelDownload(hindiRecognizerIntent(), mainExecutor,
                        object : android.speech.ModelDownloadListener {
                            override fun onProgress(completedPercent: Int) {
                                showStatus("Hindi Voice Pack डाउनलोड हो रहा है: $completedPercent प्रतिशत")
                            }
                            override fun onSuccess() {
                                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                                    .putBoolean(KEY_HINDI_PACK_READY, true).apply()
                                hindiPackButton.isEnabled = true
                                showStatus("Hindi Offline Voice Pack तैयार है। अब बोलकर कमांड दें।")
                                destroyRecognizer()
                            }
                            override fun onScheduled() {
                                hindiPackButton.isEnabled = true
                                showStatus("Hindi Voice Pack डाउनलोड के लिए schedule हो गया है। Internet चालू रखें; तैयार होने पर दोबारा कोशिश करें।")
                                destroyRecognizer()
                            }
                            override fun onError(error: Int) {
                                hindiPackButton.isEnabled = true
                                showStatus("Hindi Voice Pack डाउनलोड नहीं हो सका। कोड $error। Internet या फोन के speech engine की उपलब्धता जाँचें।")
                                destroyRecognizer()
                            }
                        })
                } else {
                    speech.triggerModelDownload(hindiRecognizerIntent())
                    hindiPackButton.isEnabled = true
                    showStatus("Hindi Voice Pack डाउनलोड का अनुरोध भेज दिया गया है। डाउनलोड पूरा होने के बाद Assistant दोबारा खोलें।")
                    destroyRecognizer()
                }
            }
        } catch (_: Exception) {
            destroyRecognizer()
            hindiPackButton.isEnabled = true
            showStatus("इस फ़ोन का speech engine Hindi Voice Pack डाउनलोड करने की सुविधा नहीं देता।")
        }
    }

    private fun destroyRecognizer() {
        micTimeoutHandler.removeCallbacks(micStartTimeout)
        stopMicIfSilent = false
        recognizer?.destroy()
        recognizer = null
    }

    private fun runCommand(raw: String, allowCustomCommands: Boolean = true) {
        if (!isAssistantEnabled()) {
            showStatus("Assistant बंद है। पहले इसे चालू करें।")
            return
        }
        var command = normalizeCommand(raw)
            .removePrefix("please ").removePrefix("zara ")
            .removeSuffix(" please").removeSuffix(" zara")
        if (command.isBlank()) {
            showStatus("पहले कमांड बोलें या लिखें।")
            return
        }
        // Detect Hindi/Hinglish for spoken replies without changing the transcript script.
        lastCommandWasHindi = raw.any { it in '\u0900'..'\u097F' } ||
            listOf("khol", "batao", "karo", "aaj", "kal", "din", "tarikh", "baje",
                "chalu", "band", "awaaz", "awaz", "kitne", "kitni", "hai",
                "par", "ko", "bhejo", "badhao", "kam", "meri", "mera").any { command.contains(it) }
        if (allowCustomCommands) {
            val customCommands = readCustomCommands()
            val aliases = customCommands.keys().asSequence()
                .sortedByDescending { it.length }
                .toList()
            // Exact custom aliases always win. Only then try a small spelling
            // correction, preferring the longer alias when several are close.
            val selectedAlias = aliases.firstOrNull { normalizeCommand(it) == command }
                ?: aliases.firstOrNull { alias -> customAliasMatches(command, alias) }
            val customTarget = selectedAlias?.let { customCommands.optString(it) }
            if (!customTarget.isNullOrBlank()) {
                if (customTarget.startsWith("action:")) {
                    runCommand(customTarget.removePrefix("action:"), allowCustomCommands = false)
                } else {
                    // Legacy custom targets must pass the same master-command validation.
                    runCommand(customTarget, allowCustomCommands = false)
                }
                return
            }
        }

        val matchedCommand = resolveMasterCommand(command)
        if (matchedCommand == null) {
            showStatus("यह कमांड लिस्ट में नहीं है या आवाज़ साफ़ नहीं मिली। कृपया कमांड लिस्ट में दिया गया वाक्य बोलें।")
            return
        }
        command = matchedCommand

        if (handleWhatsAppCommand(command)) return
        if (handleIndianChatCommand(command)) return
        if (handleIndianSectionCommand(command)) return
        if (handleDeviceControlCommand(command)) return
        if (handleInformationCommand(command)) return
        val wordsForTorch = command.split(Regex("\\s+"))
        val mentionsTorch = wordsForTorch.any { it.contains("torch") || it.contains("flashlight") || it.contains("light") || it.contains("टॉर्च") || it.contains("लाइट") }
        if (mentionsTorch && wordsForTorch.any { isSmallWordMatch(it, "off") || isSmallWordMatch(it, "band") || isSmallWordMatch(it, "बंद") }) {
            setTorch(false)
            return
        }
        if (mentionsTorch && wordsForTorch.any { isSmallWordMatch(it, "on") || isSmallWordMatch(it, "chalu") || isSmallWordMatch(it, "चालू") || isSmallWordMatch(it, "jalao") }) {
            setTorch(true)
            return
        }
        val homeCommands = listOf(
            "go home", "go to home", "home", "home page", "homepage",
            "home screen", "open home", "open home page", "home page open",
            "होम", "होम पर जाओ", "होम स्क्रीन", "होम पेज", "होम पेज खोलो",
            "ghar jao", "home par jao"
        )
        if (fuzzyPhraseMatch(command, listOf("go back", "back", "वापस जाओ", "पीछे जाओ", "wapas jao"), 0.78)) {
            val back = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(EXTRA_GO_BACK, true)
            }
            safeStart(back)
            showStatus("पिछले पेज पर जा रहा हूँ।")
            if (popupMode) window.decorView.postDelayed({ if (!isFinishing) finish() }, 500)
            return
        }
        if (fuzzyPhraseMatch(command, homeCommands, 0.78)) {
            if (command.contains("home screen") || command.contains("घर जाओ") || command == "होम स्क्रीन") {
                safeStart(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } else {
                openIndianSection("home")
            }
            return
        }
        if (fuzzyPhraseMatch(command, listOf("stop video", "stop recording", "video band karo", "recording band karo", "वीडियो बंद करो", "रिकॉर्डिंग बंद करो"), 0.80)) {
            sendBroadcast(Intent(IndianCameraCaptureActivity.ACTION_STOP_VIDEO).setPackage(packageName))
            showStatus("वीडियो रिकॉर्डिंग बंद करने का आदेश भेज दिया है।")
            return
        }
        if (fuzzyPhraseMatch(command, listOf("take photo", "take a photo", "take picture", "photo lo", "photo kheecho", "फोटो लो", "फोटो खींचो", "तस्वीर लो"), 0.78)) {
            openCameraCapture(video = false)
            return
        }
        if (fuzzyPhraseMatch(command, listOf("record video", "start video", "video banao", "video record karo", "वीडियो रिकॉर्ड करो", "वीडियो बनाओ"), 0.78)) {
            openCameraCapture(video = true)
            return
        }
        val fuzzyTarget = extractFuzzyOpenTarget(command)
        if (!fuzzyTarget.isNullOrBlank()) {
            openTarget(fuzzyTarget)
            return
        }

        val torchOnCommands = listOf(
            "torch on", "turn on torch", "turn torch on", "flashlight on",
            "flash light on", "turn on flashlight", "light on", "light on karo",
            "torch chalu karo", "torch chalu", "torch jalao", "torch jala do",
            "flashlight chalu karo", "flashlight jalao", "light jalao", "light on karo",
            "टॉर्च ऑन", "टॉर्च चालू", "टॉर्च चालू करो", "टॉर्च जला दो",
            "टॉर्च जलाओ", "लाइट ऑन", "लाइट चालू", "लाइट चालू करो", "लाइट जला दो",
            "रोशनी चालू करो", "रोशनी जलाओ"
        )
        val torchOffCommands = listOf(
            "torch off", "turn off torch", "turn torch off", "flashlight off",
            "flash light off", "turn off flashlight", "light off", "light off karo",
            "torch band karo", "torch band", "flashlight band karo", "light band karo",
            "टॉर्च ऑफ", "टॉर्च बंद", "टॉर्च बंद करो", "लाइट ऑफ", "लाइट बंद",
            "लाइट बंद करो", "रोशनी बंद करो"
        )
        when {
            command in listOf("go back", "back", "वापस जाओ", "पीछे जाओ", "बैक करो", "wapas jao") -> {
                showStatus("Assistant बंद कर रहा हूँ।")
                finish()
            }
            command in homeCommands -> {
                if (command.contains("home screen") || command.contains("ghar jao") ||
                    command.contains("घर जाओ") || command == "होम स्क्रीन") {
                    safeStart(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } else {
                    openIndianSection("home")
                }
            }
            command in torchOffCommands || command.contains("torch off") ||
                command.contains("flashlight off") || command.contains("flash light off") ||
                command.contains("टॉर्च बंद") || command.contains("लाइट बंद") ||
                command.contains("रोशनी बंद") -> setTorch(false)
            command in torchOnCommands || command.contains("torch on") ||
                command.contains("flashlight on") || command.contains("flash light on") ||
                command.contains("टॉर्च चालू") || command.contains("टॉर्च जलाओ") ||
                command.contains("लाइट चालू") || command.contains("रोशनी चालू") ||
                command.contains("torch") || command.contains("flashlight") ||
                command.contains("flash light") || command.contains("टॉर्च") ||
                command.contains("torch toggle") -> setTorch(true)
            command.contains("stop video") || command.contains("stop recording") ||
                command.contains("video band karo") || command.contains("recording band karo") ||
                command.contains("वीडियो बंद करो") || command.contains("रिकॉर्डिंग बंद करो") -> {
                sendBroadcast(Intent(IndianCameraCaptureActivity.ACTION_STOP_VIDEO).setPackage(packageName))
                showStatus("वीडियो रिकॉर्डिंग बंद करने का आदेश भेज दिया है।")
            }
            command.contains("take picture") || command.contains("take photo") ||
                command.contains("take a photo") || command.contains("click photo") ||
                command.contains("click a photo") || command.contains("capture photo") ||
                command.contains("photo click") || command.contains("photo lo") ||
                command.contains("photo kheecho") || command.contains("photo khicho") ||
                command.contains("photo khinch") || command.contains("tasveer lo") ||
                command.contains("tasveer kheecho") || command.contains("फोटो लो") ||
                command.contains("फोटो खींचो") || command.contains("फोटो क्लिक") ||
                command.contains("फोटो खींच") || command.contains("तस्वीर लो") ||
                command.contains("तस्वीर खींचो") ->
                openCameraCapture(video = false)
            command.contains("record video") || command.contains("start video") ||
                command.contains("video banao") || command.contains("video record karo") ||
                command.contains("video shuru karo") || command.contains("वीडियो रिकॉर्ड") ||
                command.contains("वीडियो बनाओ") || command.contains("वीडियो चालू करो") ||
                command.contains("वीडियो शुरू करो") ->
                openCameraCapture(video = true)
            command.startsWith("call ") || command.startsWith("कॉल ") ||
                command.startsWith("phone ") || command.startsWith("फोन ") ||
                command.endsWith(" को कॉल लगाओ") || command.endsWith(" को कॉल करो") ||
                command.endsWith(" ko call karo") || command.endsWith(" ko phone karo") -> {
                val target = command.removePrefix("call ").removePrefix("कॉल ")
                    .removePrefix("phone ").removePrefix("फोन ")
                    .removeSuffix(" को कॉल लगाओ").removeSuffix(" को कॉल करो")
                    .removeSuffix(" ko call karo").removeSuffix(" ko phone karo").trim()
                dialTarget(target)
            }
            command.startsWith("open ") || command.startsWith("open the ") ||
                command.startsWith("launch ") || command.startsWith("start ") ||
                command.startsWith("khol do ") || command.startsWith("kholna ") ||
                command.startsWith("chalao ") || command.startsWith("ओपन ") ||
                command.startsWith("खोलो ") || command.startsWith("खोल दो ") ||
                command.startsWith("चलाओ ") ||
                command.endsWith(" खोलो") || command.endsWith(" खोल दो") ||
                command.endsWith(" खोले") || command.endsWith(" खोलें") ||
                command.endsWith(" kholo") || command.endsWith(" khol do") ||
                command.endsWith(" khole") || command.endsWith(" chalao") ||
                command.endsWith(" चलाओ") || command.endsWith(" चला दो") ||
                command.endsWith(" open") || command.endsWith(" खोलना") ||
                command.endsWith(" kholna") -> {
                val target = command.removePrefix("open the ").removePrefix("open ")
                    .removePrefix("launch ").removePrefix("start ")
                    .removePrefix("khol do ").removePrefix("kholna ")
                    .removePrefix("chalao ").removePrefix("ओपन ")
                    .removePrefix("खोलो ").removePrefix("खोल दो ")
                    .removePrefix("चलाओ ")
                    .removeSuffix(" खोलो").removeSuffix(" खोल दो")
                    .removeSuffix(" खोले").removeSuffix(" खोलें")
                    .removeSuffix(" kholo").removeSuffix(" khol do")
                    .removeSuffix(" khole").removeSuffix(" chalao")
                    .removeSuffix(" चलाओ").removeSuffix(" चला दो")
                    .removeSuffix(" open").removeSuffix(" खोलना").removeSuffix(" kholna").trim()
                openTarget(target)
            }
            command in listOf("settings", "setting", "सेटिंग", "सेटिंग्स", "settings kholo", "open settings") ->
                safeStart(Intent(Settings.ACTION_SETTINGS))
            else -> {
                // Do not interpret an unrecognized sentence as an app name.
                // This used to let a sentence containing "Indian" launch Indian itself.
                if (command.split(Regex("\\s+")).size <= 3) openTarget(command)
                else showStatus("कमांड समझ नहीं आई। कृपया कमांड दोबारा साफ़ बोलें।")
            }
        }
    }

    /**
     * Resolve spoken text only against commands exposed in the command list.
     * Fuzzy matching is limited to small transcription errors; arbitrary text
     * is never treated as an app name or Settings action.
     */
    private fun resolveMasterCommand(spoken: String): String? {
        val input = normalizeCommand(spoken)
            .removePrefix("please ").removePrefix("zara ")
            .removeSuffix(" please").removeSuffix(" zara")
        if (input.isBlank()) return null

        // Variable arguments are allowed only in the explicit command templates.
        val variablePatterns = listOf(
            Regex("^(?:call|phone)\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(.+?)\\s+ko\\s+(?:call|phone)\\s+(?:karo|lagao)$", RegexOption.IGNORE_CASE),
            Regex("^(?:कॉल|फोन)\\s+(.+)$"),
            Regex("^(.+?)\\s+को\\s+कॉल\\s+(?:करो|लगाओ)$"),
            Regex("^open (?:chat|conversation) (?:with )?(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(.+?) (?:ki|ka) chat kholo$", RegexOption.IGNORE_CASE),
            Regex("^इंडियन पर (.+?) की चैट खोलो$"),
            Regex("^इंडियन में (.+?) की चैट खोलो$"),
            Regex("^send whatsapp message to (.+?) saying (.+)$", RegexOption.IGNORE_CASE),
            Regex("^whatsapp message to (.+?) saying (.+)$", RegexOption.IGNORE_CASE),
            Regex("^send (?:an? )?indian (?:app )?message to (.+?) saying (.+)$", RegexOption.IGNORE_CASE),
            Regex("^indian (?:app )?message to (.+?) saying (.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:indian|इंडियन)(?: app)? par (.+?) ko (?:message|मैसेज) (.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:indian|इंडियन)(?: app)? पर (.+?) को (?:मैसेज|संदेश) (.+)$", RegexOption.IGNORE_CASE),
            Regex("^(.+?) ko whatsapp par (?:message|msg) (.+)$", RegexOption.IGNORE_CASE),
            Regex("^whatsapp par (.+?) ko (?:message|msg) (.+)$", RegexOption.IGNORE_CASE),
            Regex("^(.+?) ko whatsapp par (?:message )?(?:bhejo|bhej do|likho|send karo) (.+)$", RegexOption.IGNORE_CASE),
            Regex("^(.+?) ko whatsapp par (?:message|msg) (.+)$", RegexOption.IGNORE_CASE),
            Regex("^whatsapp par (?:message|msg) (?:bhejo )?(.+)$", RegexOption.IGNORE_CASE),
            Regex("^whatsapp message share (.+)$", RegexOption.IGNORE_CASE),
            Regex("^share whatsapp message (.+)$", RegexOption.IGNORE_CASE),
            Regex("^(.+?) को व्हाट्सएप पर (?:मैसेज|संदेश) (.+)$"),
            Regex("^व्हाट्सएप पर (.+?) को (?:मैसेज|संदेश) (.+)$"),
            Regex("^set an alarm for (.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:सुबह|शाम|रात)\\s+\\d{1,2}(?::\\d{2})?\\s+(?:बजे\\s+)?अलार्म\\s+लगाओ$")
        )
        // App names are variable input, not fixed commands. Keep the complete
        // open request so it reaches openTarget() instead of being rejected by
        // the master-command whitelist. Specific chat/message patterns above
        // retain priority; Indian section names are handled by their own router.
        val genericOpenPatterns = listOf(
            Regex("^(?:open|launch|start)\\s+(?:the\\s+)?(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:khol do|kholna|chalao|ओपन|खोलो|खोल दो|चलाओ)\\s+(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(.+?)\\s+(?:kholo|khol|kholna|khol do|खोलो|खोलें|खोल दो|खोलना|चलाओ|चला दो)$", RegexOption.IGNORE_CASE)
        )
        if (genericOpenPatterns.any { it.matchEntire(input) != null }) return input
        if (variablePatterns.any { it.matchEntire(input) != null }) return input

        // The website command is deliberately a placeholder in the command list.
        val website = Regex("^(?:open )?([a-z0-9-]+(?:\\.[a-z0-9-]+)+(?:/[^ ]*)?)$", RegexOption.IGNORE_CASE)
        if (website.matches(input)) return input

        val candidates = linkedMapOf<String, String>()
        fun add(canonical: String, vararg aliases: String) {
            (listOf(canonical) + aliases).forEach { alias ->
                val normalized = normalizeCommand(alias)
                if (normalized.isNotBlank()) candidates.putIfAbsent(normalized, canonical)
            }
        }

        // Reserve section phrases before installed-app aliases so "open messages"
        // can never be mistaken for the phone's SMS app.
        add("help section", "help", "open help", "open help section", "help section", "help kholo", "हेल्प खोलो", "मदद खोलो", "indian help kholo")
        add("messages section", "messages", "message", "open messages", "open message", "open messages section",
            "messages section", "messages kholo", "मैसेज खोलो", "संदेश खोलो", "चैट खोलो")
        add("games section", "games", "game", "open games", "open games section", "games section", "games kholo", "गेम खोलो", "खेल खोलो")
        add("notifications section", "notifications", "notification", "open notifications", "open notification section", "open notifications section",
            "notifications section", "notifications kholo", "नोटिफिकेशन खोलो")
        add("profile section", "profile", "open profile", "open profile section", "profile section", "profile kholo", "प्रोफाइल खोलो")
        add("home page", "home", "home page", "open home", "open home page", "होम", "होम पेज खोलो")
        add("live zone", "live", "live zone", "open live zone", "live zone kholo", "लाइव जोन खोलो")

        customCommandOptions().forEach { (label, canonical) ->
            val labelCommand = label.removeSuffix(" खोलना").removeSuffix(" खोलें").trim()
            add(canonical, label, "$labelCommand खोलो", "$labelCommand खोलें")
            if (canonical.startsWith("open ")) {
                val target = canonical.removePrefix("open ")
                add(canonical, target, "open the $target", "launch the $target", "launch $target", "start $target",
                    "$target kholo", "$target khol do", "$target kholna",
                    "$target खोलो", "$target खोलें", "$target खोल दो", "$target खोलना",
                    "$target chalao", "$target chala do", "$target चला दो",
                    "खोल दो $target", "चला दो $target", "chala do $target", "ओपन $target")
            }
        }

        // Explicit Hindi, Hinglish and English variants for built-in actions.
        add("home page", "open home page", "home kholo", "होम पेज खोलो", "इंडियन का होम खोलो")
        add("help section", "open help", "open help section", "help kholo", "हेल्प खोलो", "मदद खोलो")
        add("messages section", "open messages", "open messages section", "messages kholo", "मैसेज खोलो", "संदेश खोलो")
        add("games section", "open games", "open games section", "games kholo", "गेम खोलो", "खेल खोलो")
        add("notifications section", "open notifications", "open notification section", "notifications kholo", "नोटिफिकेशन खोलो")
        add("profile section", "open profile", "open profile section", "profile kholo", "प्रोफाइल खोलो")
        add("live zone", "open live zone", "live zone kholo", "लाइव जोन खोलो")
        add("open indian app", "open indian", "indian app", "indian kholo",
            "indian app kholo", "इंडियन ऐप खोलो", "इंडियन खोलो")
        add("home screen", "phone home screen", "open home screen", "फोन की होम स्क्रीन खोलो", "होम स्क्रीन खोलो")
        add("back", "go back", "वापस जाओ", "पीछे जाओ", "बैक करो", "wapas jao")
        add("open chat", "open chat with", "chat kholo", "इंडियन पर चैट खोलो")
        add("rotation on", "auto rotate on", "screen rotation on", "rotation chalu karo", "auto rotate chalu karo", "ऑटो रोटेशन चालू करो", "स्क्रीन घुमाना चालू करो")
        add("rotation off", "auto rotate off", "screen rotation off", "rotation band karo", "auto rotate band karo", "ऑटो रोटेशन बंद करो", "स्क्रीन घुमाना बंद करो")
        add("media mute", "mute media", "media mute karo", "आवाज म्यूट करो", "आवाज़ म्यूट करो", "मीडिया म्यूट करो")
        add("media unmute", "unmute media", "media unmute karo", "आवाज अनम्यूट करो", "आवाज़ अनम्यूट करो", "मीडिया अनम्यूट करो")
        add("silent on", "silent mode on", "phone silent karo", "silent mode chalu karo", "साइलेंट मोड चालू करो", "फोन साइलेंट करो")
        add("silent off", "silent mode off", "phone silent band karo", "silent mode band karo", "साइलेंट मोड बंद करो", "फोन की आवाज चालू करो")
        add("dnd on", "do not disturb on", "dnd chalu karo", "डू नॉट डिस्टर्ब चालू करो", "परेशान न करें चालू करो")
        add("dnd off", "do not disturb off", "dnd band karo", "डू नॉट डिस्टर्ब बंद करो", "परेशान न करें बंद करो")
        add("torch on", "turn on torch", "turn torch on", "flashlight on", "light on", "light on karo",
            "light jalao", "torch chalu karo", "torch jalao", "torch jala do", "torch toggle",
            "टॉर्च चालू करो", "टॉर्च जला दो", "लाइट जलाओ", "लाइट चालू करो", "रोशनी चालू करो")
        add("torch off", "turn off torch", "turn torch off", "flashlight off", "light off",
            "light band karo", "torch band karo", "टॉर्च बंद करो", "लाइट बंद करो", "रोशनी बंद करो")
        add("take photo", "take a photo", "take picture", "photo lo", "photo kheecho", "फोटो खींचो", "तस्वीर लो")
        add("record video", "start video", "video banao", "video record karo", "वीडियो रिकॉर्ड करो")
        add("stop video", "stop recording", "video band karo", "वीडियो बंद करो", "रिकॉर्डिंग बंद करो")
        add("open settings", "settings", "setting", "settings kholo", "setting kholo", "सेटिंग खोलो", "सेटिंग्स खोलो", "फोन की सेटिंग खोलो")
        add("open sound settings", "sound settings kholo", "sound setting open", "आवाज की सेटिंग खोलो", "ध्वनि सेटिंग खोलो")
        add("open display settings", "display settings kholo", "डिस्प्ले सेटिंग खोलो")
        add("open wifi settings", "wifi settings kholo", "wi-fi settings kholo", "वाईफाई सेटिंग खोलो", "वाई-फाई सेटिंग्स खोलो")
        add("open hotspot settings", "hotspot settings kholo", "mobile hotspot settings kholo", "हॉटस्पॉट सेटिंग खोलो")
        add("open bluetooth settings", "bluetooth settings kholo", "ब्लूटूथ सेटिंग खोलो")
        add("open battery settings", "battery settings kholo", "बैटरी सेटिंग खोलो")
        add("open location settings", "location settings kholo", "लोकेशन सेटिंग खोलो")
        add("open accessibility settings", "accessibility settings kholo", "एक्सेसिबिलिटी सेटिंग खोलो")
        add("open notification settings", "notification settings kholo", "notifications settings kholo", "नोटिफिकेशन सेटिंग खोलो")
        add("open about phone", "about phone", "about phone kholo", "फोन की जानकारी खोलो")
        add("कल कौन सा दिन होगा", "what day is tomorrow", "what is tomorrow's date")
        add("परसों कौन सा दिन होगा", "what day is the day after tomorrow")
        add("open default assistant settings", "default assistant settings kholo", "डिफॉल्ट असिस्टेंट सेटिंग खोलो")
        add("open camera", "camera kholo", "कैमरा खोलो")
        add("open video", "video camera kholo", "वीडियो कैमरा खोलो")
        add("volume up", "increase media volume", "media volume up", "आवाज बढ़ाओ", "आवाज़ बढ़ाओ")
        add("volume down", "decrease media volume", "media volume down", "आवाज कम करो", "आवाज़ कम करो")
        add("आज कौन सा दिन है", "what day is it today", "what day today")
        add("आज की तारीख बताओ", "what is today's date", "today's date")
        add("अभी कितने बजे हैं", "tell me the time", "what time is it")
        add("internet connected hai ya nahi", "is internet connected", "check my internet connection")
        add("मेरे फोन की बैटरी कितनी है", "what is my battery level", "how much battery is left")

        val exact = candidates[input]
        if (exact != null) return exact

        val inputCompact = input.filter { it.isLetterOrDigit() }
        if (inputCompact.length < 5) return null
        val ranked = candidates.entries.mapNotNull { entry ->
            val candidate = entry.key
            val compact = candidate.filter { it.isLetterOrDigit() }
            if (compact.length < 5) return@mapNotNull null
            val longest = maxOf(inputCompact.length, compact.length)
            val allowedErrors = maxOf(1, (longest * 0.14).toInt())
            if (kotlin.math.abs(inputCompact.length - compact.length) > allowedErrors) return@mapNotNull null
            val score = 1.0 - editDistance(inputCompact, compact).toDouble() / longest
            if (score >= 0.86) Triple(entry.value, score, candidate) else null
        }.sortedWith(
            compareByDescending<Triple<String, Double, String>> { it.second }
                .thenByDescending { it.third.filter { ch -> ch.isLetterOrDigit() }.length }
        )
        if (ranked.isEmpty()) return null
        val best = ranked.first()
        val second = ranked.drop(1).firstOrNull { it.first != best.first }
        if (second != null && best.second - second.second < 0.045) {
            val bestLength = best.third.count { it.isLetterOrDigit() }
            val secondLength = second.third.count { it.isLetterOrDigit() }
            // If similarity is effectively tied, prefer the longer, more
            // specific command. Equal-length competing commands stay ambiguous.
            if (bestLength <= secondLength) return null
        }
        return best.first
    }

    private fun fuzzyPhraseMatch(command: String, variants: List<String>, threshold: Double): Boolean {
        val words = command.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (variants.any { variant ->
                val wanted = variant.split(Regex("\\s+")).filter { it.isNotBlank() }
                if (wanted.size == 1) words.any { it == wanted[0] || isSmallWordMatch(it, wanted[0]) }
                else isCloseMatch(command, variant, threshold)
            }) return true
        for (variant in variants) {
            val wanted = variant.split(Regex("\\s+")).filter { it.isNotBlank() }
            if (wanted.size == 1 && words.any { isSmallWordMatch(it, wanted[0]) }) return true
            val minWindow = maxOf(1, wanted.size - 1)
            val maxWindow = minOf(words.size, wanted.size + 1)
            for (windowSize in minWindow..maxWindow) {
                for (start in 0..(words.size - windowSize)) {
                    val sample = words.subList(start, start + windowSize).joinToString(" ")
                    if (isCloseMatch(sample, variant, threshold)) return true
                }
            }
        }
        return false
    }

    private fun isSmallWordMatch(first: String, second: String): Boolean {
        val a = first.filter { it.isLetterOrDigit() }
        val b = second.filter { it.isLetterOrDigit() }
        if (a == b) return true
        if (minOf(a.length, b.length) < 2 || maxOf(a.length, b.length) > 8) return false
        return editDistance(a, b) <= 1
    }

    private fun extractFuzzyOpenTarget(command: String): String? {
        val cleaned = command.trim()
        // Multi-word prefixes must be removed as a whole; dropping only "khol"
        // from "khol do YouTube" would incorrectly leave "do YouTube".
        listOf("khol do", "खोल दो", "chala do", "चला दो").firstOrNull { cleaned.startsWith("$it ") }?.let { prefix ->
            return cleaned.removePrefix("$prefix ").trim().takeIf { it.isNotBlank() }
        }
        val words = cleaned.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size < 2) return null
        val first = words.first()
        if (listOf("open", "launch", "start", "khol", "kholo", "kholna", "khol do", "chalao", "ओपन", "खोलो", "खोल दो", "खोलें", "खोलना", "चलाओ")
                .any { first == it || isCloseMatch(first, it, 0.48) }) {
            val targetWords = if (first == "open" && words.getOrNull(1) == "the") {
                words.drop(2)
            } else {
                words.drop(1)
            }
            return targetWords.joinToString(" ").takeIf { it.isNotBlank() }
        }
        val last = words.last()
        if (listOf("open", "kholo", "khol", "kholna", "khol do", "chalao", "खोलो", "खोलें", "खोल दो", "खोलना", "चलाओ", "चला दो")
                .any { last == it || isCloseMatch(last, it, 0.68) }) {
            return words.dropLast(1).joinToString(" ").takeIf { it.isNotBlank() }
        }
        if (words.size >= 3) {
            val lastTwo = words.takeLast(2).joinToString(" ")
            if (listOf("khol do", "खोल दो", "chala do", "चला दो", "open it").any { isCloseMatch(lastTwo, it, 0.72) }) {
                return words.dropLast(2).joinToString(" ").takeIf { it.isNotBlank() }
            }
        }
        return null
    }

    private fun customCommandsPreferenceKey(): String {
        val userId = getSharedPreferences(PREFS, MODE_PRIVATE)
            .getString("assistant_user_uid", "guest").orEmpty().ifBlank { "guest" }
        return "${KEY_CUSTOM_COMMANDS}_$userId"
    }

    private fun readCustomCommands(): JSONObject {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val merged = JSONObject()
        val savedValues = listOf(
            prefs.getString("${KEY_CUSTOM_COMMANDS}_guest", "{}"),
            prefs.getString(customCommandsPreferenceKey(), "{}")
        )
        savedValues.forEach { saved ->
            try {
                val source = JSONObject(saved ?: "{}")
                val keys = source.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    merged.put(key, source.optString(key))
                }
            } catch (_: Exception) {
            }
        }
        return merged
    }

    private fun saveCustomCommands(commands: JSONObject) {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val currentKey = customCommandsPreferenceKey()
        val editor = prefs.edit().putString(currentKey, commands.toString())
        if (currentKey != "${KEY_CUSTOM_COMMANDS}_guest") {
            editor.remove("${KEY_CUSTOM_COMMANDS}_guest")
        }
        editor.apply()
    }

    private fun customCommandOptions(): List<Pair<String, String>> {
        val builtInOptions = listOf(
        "Indian का Home खोलना" to "home page",
        "Indian का Help खोलना" to "help section",
        "Indian के Messages खोलना" to "messages section",
        "Indian के Games खोलना" to "games section",
        "Indian के Notifications खोलना" to "notifications section",
        "Indian का Profile खोलना" to "profile section",
        "Indian का Live Zone खोलना" to "live zone",
        "फोन की Home Screen खोलना" to "home screen",
        "वापस जाना" to "back",
        "Auto Rotation चालू करना" to "rotation on",
        "Auto Rotation बंद करना" to "rotation off",
        "Media आवाज Mute करना" to "media mute",
        "Media आवाज Unmute करना" to "media unmute",
        "Silent Mode चालू करना" to "silent on",
        "Silent Mode बंद करना" to "silent off",
        "Do Not Disturb चालू करना" to "dnd on",
        "Do Not Disturb बंद करना" to "dnd off",
        "टॉर्च चालू करना" to "torch on",
        "टॉर्च बंद करना" to "torch off",
        "फोटो खींचना" to "take photo",
        "वीडियो रिकॉर्ड करना" to "record video",
        "वीडियो रिकॉर्डिंग रोकना" to "stop video",
        "फोन की Settings खोलना" to "open settings",
        "Sound Settings खोलना" to "open sound settings",
        "Display Settings खोलना" to "open display settings",
        "Wi-Fi Settings खोलना" to "open wifi settings",
        "Wireless / Hotspot Settings खोलना" to "open hotspot settings",
        "Mobile Data Settings खोलना" to "open mobile data settings",
        "Airplane Mode Settings खोलना" to "open airplane mode settings",
        "Bluetooth Settings खोलना" to "open bluetooth settings",
        "Battery Settings खोलना" to "open battery settings",
        "Location Settings खोलना" to "open location settings",
        "Accessibility Settings खोलना" to "open accessibility settings",
        "Notification Settings खोलना" to "open notification settings",
        "Date और Time Settings खोलना" to "open date and time settings",
        "फोन की जानकारी खोलना" to "about phone",
        "Storage Settings खोलना" to "open storage settings",
        "Developer Options खोलना" to "open developer options",
        "WhatsApp खोलना" to "open whatsapp",
        "YouTube खोलना" to "open youtube",
        "Chrome Browser खोलना" to "open chrome",
        "Instagram खोलना" to "open instagram",
        "Facebook खोलना" to "open facebook",
        "Gmail खोलना" to "open gmail",
        "Google Maps खोलना" to "open google maps",
        "Play Store खोलना" to "open play store",
        "Google Photos खोलना" to "open photos",
        "फोन Dialer खोलना" to "open phone",
        "Contacts खोलना" to "open contacts",
        "SMS Messages ऐप खोलना" to "open sms messages",
        "Camera ऐप खोलना" to "open camera",
        "Video Camera खोलना" to "open video",
        "आज का दिन बताना" to "आज कौन सा दिन है",
        "आज की तारीख बताना" to "आज की तारीख बताओ",
        "अभी का समय बताना" to "अभी कितने बजे हैं",
        "कल का दिन बताना" to "कल कौन सा दिन होगा",
        "परसों का दिन बताना" to "परसों कौन सा दिन होगा",
        "बैटरी कितनी बची है बताना" to "मेरे फोन की बैटरी कितनी है",
        "Internet कनेक्शन चेक करना" to "internet connected hai ya nahi",
        "Media Volume बढ़ाना" to "volume up",
        "Media Volume कम करना" to "volume down",
        "सुबह 6 बजे का Alarm लगाना" to "सुबह 6 बजे अलार्म लगाओ",
        "सुबह 7 बजे का Alarm लगाना" to "सुबह 7 बजे अलार्म लगाओ",
        "शाम 7 बजे का Alarm लगाना" to "शाम 7 बजे अलार्म लगाओ",
        "SIM / Mobile Network Settings खोलना" to "open mobile network settings",
        "Network Settings खोलना" to "open network settings",
        "VPN Settings खोलना" to "open vpn settings",
        "Data Roaming Settings खोलना" to "open data roaming settings",
        "Apps Settings खोलना" to "open app settings",
        "Privacy Settings खोलना" to "open privacy settings",
        "Security Settings खोलना" to "open security settings",
        "Language Settings खोलना" to "open language settings",
        "Keyboard Settings खोलना" to "open keyboard settings",
        "Accounts Settings खोलना" to "open account settings",
        "Default Assistant Settings खोलना" to "open default assistant settings"
        )

        // Add every launcher-visible app installed on this phone, not just a
        // short hard-coded list. The selected app is stored as a normal open command.
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val installedApps = packageManager.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
            // Never add Indian itself as a generic installed-app shortcut.
            .filter { it.activityInfo.packageName != packageName }
            .mapNotNull { resolveInfo ->
                val label = resolveInfo.loadLabel(packageManager)?.toString()?.trim().orEmpty()
                label.takeIf { it.isNotBlank() }?.let { appName ->
                    "ऐप खोलें: $appName" to "open $appName"
                }
            }
            .sortedBy { it.first.lowercase(Locale.ROOT) }

        return (builtInOptions + installedApps).distinctBy { normalizeCommand(it.second) }
    }

    private fun showCustomCommandEditor() {
        val options = customCommandOptions()
        if (options.isEmpty()) {
            showStatus("कमांड की लिस्ट अभी उपलब्ध नहीं है।", speak = false)
            return
        }

        // Use a real scrollable list of large buttons instead of AlertDialog.setItems.
        // This is easier to navigate with TalkBack and clearly exposes every option.
        val listLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 8, 24, 8)
        }
        val heading = TextView(this).apply {
            text = "कुल ${options.size} कमांड उपलब्ध हैं। जिस काम के लिए अपना शब्द बनाना है, उस पर क्लिक करें।"
            textSize = 16f
            setPadding(0, 8, 0, 18)
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        listLayout.addView(heading, matchWrap())
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(listLayout)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("अपनी Custom Command चुनें")
            .setView(scroll)
            .setNeutralButton("मेरी सेव की गई Commands") { _, _ -> showSavedCustomCommands() }
            .setNegativeButton("बंद करें", null)
            .create()

        options.forEachIndexed { index, item ->
            val row = Button(this).apply {
                text = "${index + 1}. ${item.first}"
                textSize = 16f
                contentDescription = "कमांड चुनें: ${item.first}"
                isAllCaps = false
                setOnClickListener {
                    dialog.dismiss()
                    showCustomCommandAliasEditor(item.first, item.second)
                }
                layoutParams = matchWrap()
            }
            listLayout.addView(row)
        }
        dialog.show()
    }

    private fun showCustomCommandAliasEditor(commandLabel: String, actionCommand: String) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 12, 32, 4)
        }
        val selected = TextView(this).apply {
            text = "चुनी गई कमांड: $commandLabel"
            textSize = 17f
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        val aliasInput = EditText(this).apply {
            hint = "अपना शब्द या एक अक्षर लिखें"
            contentDescription = "इस कमांड को चलाने के लिए अपना शब्द या अक्षर लिखें"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        layout.addView(selected, matchWrap())
        layout.addView(aliasInput, matchWrap())
        val dialog = AlertDialog.Builder(this)
            .setTitle("अपना Custom शब्द लिखें")
            .setMessage("उदाहरण: आपने टॉर्च चालू करना चुना है। यहाँ 'लाइट' लिखें। फिर 'लाइट' बोलने पर टॉर्च चालू होगी।")
            .setView(layout)
            .setPositiveButton("Save करें", null)
            .setNegativeButton("वापस", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val alias = normalizeCommand(aliasInput.text.toString())
                if (alias.isBlank()) {
                    showStatus("पहले अपना शब्द या अक्षर लिखें।", speak = false)
                    return@setOnClickListener
                }
                val commands = readCustomCommands()
                val duplicateAlias = commands.keys().asSequence().firstOrNull { savedAlias ->
                    normalizeCommand(savedAlias) == alias
                }
                if (duplicateAlias != null) {
                    showStatus(
                        "यह शब्द या अक्षर '$duplicateAlias' पहले से एक Custom Command में लगा है। कृपया दूसरा शब्द या अक्षर लिखें। यह कमांड सेव नहीं हुई है।",
                        speak = false
                    )
                    aliasInput.requestFocus()
                    aliasInput.selectAll()
                    return@setOnClickListener
                }
                commands.put(alias, "action:$actionCommand")
                saveCustomCommands(commands)
                showStatus("आपका Custom Command सेव हो गया है। अब '$alias' बोलकर '$commandLabel' चला सकते हैं।")
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun showSavedCustomCommands() {
        val commands = readCustomCommands()
        if (commands.length() == 0) {
            showStatus("अभी कोई Custom Command सेव नहीं है।", speak = false)
            return
        }
        val aliases = mutableListOf<String>()
        val targets = mutableListOf<String>()
        val iterator = commands.keys()
        while (iterator.hasNext()) {
            val key = iterator.next()
            aliases.add(key)
            val value = commands.optString(key)
            targets.add(if (value.startsWith("action:")) {
                customCommandOptions().firstOrNull { it.second == value.removePrefix("action:") }?.first
                    ?: value.removePrefix("action:")
            } else "ऐप खोलें: $value")
        }
        AlertDialog.Builder(this)
            .setTitle("सेव की गई Custom Commands")
            .setItems(aliases.mapIndexed { i, key -> "$key — ${targets[i]} (हटाने के लिए चुनें)" }.toTypedArray()) { _, which ->
                AlertDialog.Builder(this)
                    .setMessage("क्या आप '${aliases[which]}' कमांड हटाना चाहते हैं?")
                    .setPositiveButton("हटाएँ") { _, _ ->
                        commands.remove(aliases[which])
                        saveCustomCommands(commands)
                        showStatus("Custom Command हटा दी गई है।")
                    }
                    .setNegativeButton("रहने दें", null)
                    .show()
            }
            .setNegativeButton("बंद करें", null)
            .show()
    }

    private fun handleIndianSectionCommand(command: String): Boolean {
        var text = normalizeCommand(command)
        text = text.replace(
            Regex("^(?:open|launch|start|ओपन|खोलो|खोलें)\\s+"),
            ""
        ).replace(
            Regex("^(?:indian app|indian|इंडियन ऐप|इंडियन)(?:\\s+(?:ka|ke|ki|mein|me|par|का|के|की|में|पर))?\\s*"),
            ""
        ).replace(
            Regex("(?:\\bsection\\b|\\btab\\b|\\bpage\\b|सेक्शन|टैब|पेज)"),
            " "
        ).replace(Regex("\\s+"), " ").trim()
        text = text.replace(
            Regex("\\s+(?:khol do|kholna|kholo|khol|open|खोलो|खोलें|खोल दो|खोलना)$"),
            ""
        ).trim()

        // A section opens only for a complete section command, never merely
        // because an unrelated sentence contains "message", "help", etc.
        val section = when (text) {
            "help", "help section", "help kholo", "open help", "open help section",
            "हेल्प", "हेल्प खोलो", "मदद", "मदद खोलो", "सहायता खोलो" -> "help"
            "messages", "message", "messages kholo", "message kholo", "open messages",
            "open message", "मैसेज", "मैसेज खोलो", "संदेश", "संदेश खोलो", "चैट खोलो" -> "messages"
            "games", "game", "games kholo", "game kholo", "open games", "गेम", "गेम खोलो",
            "खेल खोलो" -> "games"
            "notifications", "notification", "notifications kholo", "open notifications",
            "नोटिफिकेशन", "नोटिफिकेशन खोलो", "सूचनाएँ खोलो" -> "notifications"
            "profile", "profile kholo", "open profile", "प्रोफाइल", "प्रोफाइल खोलो",
            "प्रोफ़ाइल खोलो" -> "profile"
            "home", "home page", "homepage", "home kholo", "open home", "open home page",
            "होम", "होम पेज", "होम पेज खोलो" -> "home"
            "live", "live zone", "live zone kholo", "open live zone", "लाइव", "लाइव जोन खोलो" -> "live"
            else -> null
        } ?: return false
        openIndianSection(section)
        return true
    }

    private fun openIndianSection(section: String) {
        val launch = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(EXTRA_OPEN_SECTION, section)
        }
        safeStart(launch)
    }

    private fun handleIndianChatCommand(raw: String): Boolean {
        val openOnlyPatterns = listOf(
            Regex("^(?:indian(?: app)? )?(?:open|start|show) (?:chat|conversation) (?:with )?(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:open|start|show) (?:my )?chat with (.+)$", RegexOption.IGNORE_CASE),
            Regex("^(.+?) (?:ki|ka) chat kholo$", RegexOption.IGNORE_CASE),
            Regex("^(.+?) से चैट खोलो$"),
            Regex("^इंडियन पर (.+?) की चैट खोलो$"),
            Regex("^इंडियन में (.+?) की चैट खोलो$")
        )
        val openOnly = openOnlyPatterns.firstNotNullOfOrNull { it.matchEntire(raw.trim()) }
        if (openOnly != null) {
            val name = openOnly.groupValues[1].trim()
            if (name.isBlank()) {
                showStatus("Chat खोलने के लिए व्यक्ति का नाम बोलें।")
                return true
            }
            val launch = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(EXTRA_OPEN_SECTION, "messages")
                putExtra(EXTRA_CHAT_NAME, name)
            }
            safeStart(launch)
            return true
        }

        val patterns = listOf(
            Regex("^(?:indian|इंडियन)(?: app)? par (.+?) ko (?:message|मैसेज) (.+)$", RegexOption.IGNORE_CASE),
            Regex("^(?:indian|इंडियन)(?: app)? पर (.+?) को (?:मैसेज|संदेश) (.+)$", RegexOption.IGNORE_CASE),
            Regex("^indian (?:chat|message) (.+?) (?:saying|message) (.+)$", RegexOption.IGNORE_CASE),
            Regex("^send (?:an? )?indian (?:app )?message to (.+?) saying (.+)$", RegexOption.IGNORE_CASE),
            Regex("^indian (?:app )?message to (.+?) saying (.+)$", RegexOption.IGNORE_CASE),
            Regex("^open (?:chat|conversation) (?:with )?(.+)$", RegexOption.IGNORE_CASE),
            Regex("^(.+?) (?:ki|ka) chat kholo$", RegexOption.IGNORE_CASE),
            Regex("^इंडियन पर (.+?) की चैट खोलो$"),
            Regex("^इंडियन में (.+?) की चैट खोलो$")
        )
        val match = patterns.firstNotNullOfOrNull { it.matchEntire(raw.trim()) } ?: return false
        val name = match.groupValues[1].trim()
        val message = match.groupValues[2].trim()
        if (name.isBlank() || message.isBlank()) {
            showStatus("Indian पर मैसेज भेजने के लिए नाम और मैसेज दोनों बोलें।")
            return true
        }
        val launch = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(EXTRA_OPEN_SECTION, "messages")
            putExtra(EXTRA_CHAT_NAME, name)
            putExtra(EXTRA_CHAT_MESSAGE, message)
        }
        safeStart(launch)
        return true
    }

    private fun handleInformationCommand(command: String): Boolean {
        val lower = command.lowercase(Locale.ROOT)
        if (lower.startsWith("open ") || lower.startsWith("launch ") ||
            lower.startsWith("खोलो ") || lower.startsWith("ओपन ") ||
            lower.contains("settings") || lower.contains("setting") ||
            lower.contains("सेटिंग")) return false
        val locale = if (lastCommandWasHindi) Locale("hi", "IN") else Locale("en", "IN")
        val today = Calendar.getInstance()
        val dayWords = listOf("what day", "which day", "day today", "aaj kaun sa din",
            "aaj konsa din", "aaj ka din", "aaj kaun sa day", "kaunsa din",
            "din batao", "din kya hai", "दिन बताओ", "कौन सा दिन", "कौन-सा दिन", "आज कौन")
        val dateWords = listOf("today date", "todays date", "today's date", "what is the date", "what date",
            "date today", "aaj ki tarikh", "aaj ka tarikh", "aaj ki date", "tarikh batao",
            "date batao", "आज की तारीख", "आज का तारीख", "तारीख बताओ", "आज की डेट")
        val tomorrowWords = listOf("tomorrow", "kal ka din", "kal ki date", "kal ki tarikh",
            "कल कौन", "कल की तारीख", "कल का दिन", "कल कौन सा दिन")
        val afterTomorrowWords = listOf("day after tomorrow", "parso", "परसों", "परसों का दिन")
        val yesterdayWords = listOf("yesterday", "day before yesterday", "बीता हुआ कल")
        val dateMatch = Regex("[0-9]{1,2}[/.-][0-9]{1,2}[/.-][0-9]{4}").find(lower)
        if (dateMatch != null && (lower.contains("day") || lower.contains("din") ||
            lower.contains("दिन") || lower.contains("date") || lower.contains("तारीख"))) {
            val parts = dateMatch.value.split(Regex("[/.-]"))
            val requested = try {
                Calendar.getInstance().apply {
                    isLenient = false
                    set(parts[2].toInt(), parts[1].toInt() - 1, parts[0].toInt(), 12, 0, 0)
                    set(Calendar.MILLISECOND, 0)
                }.time
            } catch (_: Exception) { null }
            if (requested != null) {
                val day = SimpleDateFormat("EEEE", locale).format(requested)
                val date = SimpleDateFormat("d MMMM yyyy", locale).format(requested)
                showStatus(if (lastCommandWasHindi) "$date को $day है।" else "$date is a $day.")
            } else showStatus("तारीख सही नहीं है। उदाहरण: 25/12/2026 का दिन बताओ।")
            return true
        }
        // Check the longer phrase first: "day after tomorrow" also contains "tomorrow".
        if (afterTomorrowWords.any { lower.contains(it) }) {
            today.add(Calendar.DAY_OF_YEAR, 2)
            val day = SimpleDateFormat("EEEE", locale).format(today.time)
            val date = SimpleDateFormat("d MMMM yyyy", locale).format(today.time)
            showStatus(if (lastCommandWasHindi) "परसों $day है, $date।" else "The day after tomorrow is $day, $date.")
            return true
        }
        if (tomorrowWords.any { lower.contains(it) }) {
            today.add(Calendar.DAY_OF_YEAR, 1)
            val day = SimpleDateFormat("EEEE", locale).format(today.time)
            val date = SimpleDateFormat("d MMMM yyyy", locale).format(today.time)
            showStatus(if (lastCommandWasHindi) "कल $day है, $date।" else "Tomorrow is $day, $date.")
            return true
        }
        if (dayWords.any { lower.contains(it) }) {
            val day = SimpleDateFormat("EEEE", locale).format(today.time)
            showStatus(if (lastCommandWasHindi) "आज $day है।" else "Today is $day.")
            return true
        }
        if (yesterdayWords.any { lower.contains(it) }) {
            today.add(Calendar.DAY_OF_YEAR, if (lower.contains("day before yesterday")) -2 else -1)
            val day = SimpleDateFormat("EEEE", locale).format(today.time)
            val date = SimpleDateFormat("d MMMM yyyy", locale).format(today.time)
            showStatus(if (lastCommandWasHindi) "बीता हुआ कल $day था, $date।" else "Yesterday was $day, $date.")
            return true
        }
        if (dateWords.any { lower.contains(it) }) {
            val date = SimpleDateFormat("d MMMM yyyy", locale).format(today.time)
            showStatus(if (lastCommandWasHindi) "आज की तारीख $date है।" else "Today's date is $date.")
            return true
        }
        if (lower.contains("time") || lower.contains("kitne baje") ||
            lower.contains("samay batao") || lower.contains("समय बताओ") ||
            lower.contains("कितने बजे") || lower == "समय" || lower == "टाइम") {
            val time = SimpleDateFormat("h:mm a", locale).format(Date())
            showStatus(if (lastCommandWasHindi) "अभी $time बजे हैं।" else "The time is $time.")
            return true
        }
        if (lower.contains("battery") || lower.contains("बैटरी")) {
            val battery = getSystemService(BATTERY_SERVICE) as BatteryManager
            val percent = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            showStatus(if (lastCommandWasHindi) "फोन की बैटरी $percent प्रतिशत है।" else "Your phone battery is $percent percent.")
            return true
        }
        if (lower.contains("internet") || lower.contains("इंटरनेट") ||
            lower.contains("wifi connected") || lower.contains("नेट चल")) {
            val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = cm.activeNetwork
            val capabilities = network?.let(cm::getNetworkCapabilities)
            val connected = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            showStatus(if (lastCommandWasHindi) {
                if (connected) "इंटरनेट चालू है।" else "इंटरनेट कनेक्ट नहीं है।"
            } else {
                if (connected) "Internet is connected." else "Internet is not connected."
            })
            return true
        }
        if (lower.contains("volume up") || lower.contains("increase volume") ||
            lower.contains("raise volume") || lower.contains("आवाज बढ़") ||
            lower.contains("आवाज़ बढ़") || lower.contains("volume badhao") ||
            lower.contains("awaaz badhao") || lower.contains("awaz badhao") ||
            lower.contains("आवाज तेज") || lower.contains("आवाज़ तेज") ||
            lower.contains("आवाज ऊंची") || lower.contains("आवाज़ ऊंची")) {
            (getSystemService(AUDIO_SERVICE) as AudioManager).adjustStreamVolume(
                AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI
            )
            showStatus(if (lastCommandWasHindi) "आवाज बढ़ा दी है।" else "Volume increased.")
            return true
        }
        if (lower.contains("volume down") || lower.contains("decrease volume") ||
            lower.contains("lower volume") || lower.contains("आवाज कम") ||
            lower.contains("आवाज़ कम") || lower.contains("volume kam") ||
            lower.contains("awaaz kam") || lower.contains("awaz kam") ||
            lower.contains("आवाज घट") || lower.contains("आवाज़ घट") ||
            lower.contains("आवाज धीमी") || lower.contains("आवाज़ धीमी")) {
            (getSystemService(AUDIO_SERVICE) as AudioManager).adjustStreamVolume(
                AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI
            )
            showStatus(if (lastCommandWasHindi) "आवाज कम कर दी है।" else "Volume decreased.")
            return true
        }
        if (lower.contains("alarm") || lower.contains("अलार्म")) {
            val timeMatch = Regex("(\\d{1,2})(?::(\\d{2}))?").find(lower)
            if (timeMatch != null) {
                var hour = timeMatch.groupValues[1].toIntOrNull() ?: 7
                val minute = timeMatch.groupValues[2].toIntOrNull() ?: 0
                val night = lower.contains("raat") || lower.contains("रात")
                val evening = Regex("(^|[^a-z])pm([^a-z]|$)").containsMatchIn(lower) ||
                    lower.contains("shaam") || lower.contains("शाम") || night
                val morning = Regex("(^|[^a-z])am([^a-z]|$)").containsMatchIn(lower) ||
                    lower.contains("subah") || lower.contains("सुबह")
                if (night && hour == 12) hour = 0
                else if (evening && hour in 1..11) hour += 12
                if (morning && hour == 12) hour = 0
                val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_HOUR, hour.coerceIn(0, 23))
                    putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
                    putExtra(AlarmClock.EXTRA_MESSAGE, "Indian Assistant")
                    putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                }
                safeStart(intent)
            } else showStatus("कृपया अलार्म का समय भी बताएं, जैसे सुबह 6 बजे।")
            return true
        }
        return false
    }

    private fun handleWhatsAppCommand(command: String): Boolean {
        val spoken = command.trim().replace(Regex("\\s+"), " ")
        val patterns = listOf(
            Regex("^whatsapp par (.+?) ko (?:message )?(?:bhejo|bhej do|likho|send karo) (.+)$", RegexOption.IGNORE_CASE),
            Regex("^whatsapp par (.+?) ko (?:message|msg) (.+)$", RegexOption.IGNORE_CASE),
            Regex("^whatsapp (.+?) ko (?:message )?(?:bhejo|bhej do|likho|send karo) (.+)$", RegexOption.IGNORE_CASE),
            Regex("^whatsapp (.+?) ko (?:message|msg) (.+)$", RegexOption.IGNORE_CASE),
            Regex("^(.+?) ko whatsapp par (?:message )?(?:bhejo|bhej do|likho|send karo) (.+)$", RegexOption.IGNORE_CASE),
            Regex("^(.+?) ko whatsapp par (?:message|msg) (.+)$", RegexOption.IGNORE_CASE),
            Regex("^(.+?) ko whatsapp (?:message )?(?:bhejo|bhej do|likho) (.+)$", RegexOption.IGNORE_CASE),
            Regex("^व्हाट्सएप पर (.+?) को मैसेज भेजो (.+)$"),
            Regex("^व्हाट्सऐप पर (.+?) को मैसेज भेजो (.+)$"),
            Regex("^(.+?) को व्हाट्सएप पर मैसेज भेजो (.+)$"),
            Regex("^व्हाट्सएप पर (.+?) को (?:मैसेज|संदेश) (.+)$"),
            Regex("^व्हाट्सऐप पर (.+?) को (?:मैसेज|संदेश) (.+)$"),
            Regex("^(.+?) को व्हाट्सएप पर (?:मैसेज|संदेश) (.+)$"),
            Regex("^(.+?) को व्हाट्सऐप पर मैसेज भेजो (.+)$"),
            Regex("^(.+?) को whatsapp पर message भेजो (.+)$", RegexOption.IGNORE_CASE),
            Regex("^(.+?) ko whatsapp पर मैसेज भेजो (.+)$", RegexOption.IGNORE_CASE),
            Regex("^send whatsapp message to (.+?) saying (.+)$", RegexOption.IGNORE_CASE),
            Regex("^send whatsapp message to (.+?) text (.+)$", RegexOption.IGNORE_CASE),
            Regex("^whatsapp message to (.+?) saying (.+)$", RegexOption.IGNORE_CASE)
        )
        for (pattern in patterns) {
            val match = pattern.matchEntire(spoken)
            if (match != null) {
                sendWhatsAppToContact(match.groupValues[1].trim(), match.groupValues[2].trim())
                return true
            }
        }

        // Also accept a message without a named contact and open WhatsApp's
        // recipient/share screen with the message text prefilled.
        val messageOnlyPatterns = listOf(
            Regex("^whatsapp par (?:message|msg) bhejo (.+)$", RegexOption.IGNORE_CASE),
            Regex("^whatsapp par (?:message|msg) (.+)$", RegexOption.IGNORE_CASE),
            Regex("^whatsapp (?:message|msg) bhejo (.+)$", RegexOption.IGNORE_CASE),
            Regex("^send whatsapp message (.+)$", RegexOption.IGNORE_CASE),
            Regex("^व्हाट्सएप पर (?:मैसेज|संदेश) भेजो (.+)$"),
            Regex("^व्हाट्सऐप पर (?:मैसेज|संदेश) भेजो (.+)$"),
            Regex("^व्हाट्सएप पर (?:मैसेज|संदेश) (.+)$"),
            Regex("^व्हाट्सऐप पर (?:मैसेज|संदेश) (.+)$")
        )
        val messageOnly = messageOnlyPatterns.firstNotNullOfOrNull { it.matchEntire(spoken) }
        if (messageOnly != null) {
            shareWhatsAppText(messageOnly.groupValues[1].trim())
            return true
        }

        val sharePrefixes = listOf(
            "whatsapp message share ", "share whatsapp message ",
            "व्हाट्सएप मैसेज शेयर ", "व्हाट्सऐप मैसेज शेयर "
        )
        val lowerSpoken = spoken.lowercase(Locale.ROOT)
        val prefix = sharePrefixes.firstOrNull { lowerSpoken.startsWith(it) }
        if (prefix != null) {
            shareWhatsAppText(spoken.substring(prefix.length).trim())
            return true
        }
        return false
    }

    private fun sendWhatsAppToContact(name: String, message: String) {
        if (name.isBlank() || message.isBlank()) {
            showStatus("Contact का नाम और message दोनों बोलें।")
            return
        }
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            pendingWhatsApp = name to message
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQUEST_CONTACTS)
            return
        }
        findContactAndOpenWhatsApp(name, message)
    }

    private fun findContactAndOpenWhatsApp(name: String, message: String) {
        val contacts = linkedMapOf<String, String>()
        contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, null
        )?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numberIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            if (nameIndex >= 0 && numberIndex >= 0) {
                while (cursor.moveToNext()) {
                    val contactName = cursor.getString(nameIndex)?.trim().orEmpty()
                    val number = cursor.getString(numberIndex)?.trim().orEmpty()
                    if (contactName.isNotBlank() && number.isNotBlank()) contacts.putIfAbsent(contactName, number)
                }
            }
        }
        val wanted = comparableContactName(name)
        val exactMatches = contacts.filter { comparableContactName(it.key) == wanted }.toList()
        val matches = if (exactMatches.isNotEmpty()) exactMatches else contacts.filter { (contactName, _) ->
            val candidate = comparableContactName(contactName)
            candidate.startsWith(wanted) || wanted.startsWith(candidate) ||
                isCloseContactName(candidate, wanted)
        }.toList()
        when (matches.size) {
            0 -> showStatus("इस नाम का WhatsApp contact नहीं मिला।")
            1 -> openWhatsAppChat(matches[0].second, message)
            else -> {
                val labels = matches.map { "${it.first}, ${it.second}" }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle("किसे WhatsApp message भेजना है?")
                    .setItems(labels) { _, which -> openWhatsAppChat(matches[which].second, message) }
                    .setNegativeButton("रद्द करें", null)
                    .show()
            }
        }
    }

    private fun startWhatsAppIntent(intent: Intent): Boolean {
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            if (popupMode) {
                window.decorView.postDelayed({ if (!isFinishing) finish() }, 1400)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun openWhatsAppHome(): Boolean {
        for (appPackage in listOf("com.whatsapp", "com.whatsapp.w4b")) {
            val launch = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(appPackage)
            if (startWhatsAppIntent(launch)) {
                showStatus("WhatsApp खोल रहा हूँ।")
                return true
            }
        }
        return startWhatsAppIntent(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/"))).also {
            if (it) showStatus("WhatsApp खोल रहा हूँ।")
        }
    }

    private fun openWhatsAppChat(rawNumber: String, message: String) {
        var digits = rawNumber.filter { it.isDigit() }.trimStart('0')
        if (digits.length == 10) digits = "91$digits"
        if (digits.length < 10) {
            showStatus("इस contact का mobile number सही नहीं लग रहा।")
            return
        }
        val url = Uri.parse("https://wa.me/$digits?text=${Uri.encode(message)}")
        for (appPackage in listOf("com.whatsapp", "com.whatsapp.w4b")) {
            if (startWhatsAppIntent(Intent(Intent.ACTION_VIEW, url).setPackage(appPackage))) {
                showStatus("WhatsApp में message तैयार है। भेजने से पहले message जाँचकर Send दबाएँ।")
                return
            }
        }
        if (startWhatsAppIntent(Intent(Intent.ACTION_VIEW, url))) {
            showStatus("WhatsApp या browser में message तैयार है। Send दबाने से पहले जाँच लें।")
        } else {
            showStatus("WhatsApp का message page नहीं खुल सका। WhatsApp इंस्टॉल और अपडेट करके देखें।")
        }
    }

    private fun shareWhatsAppText(message: String) {
        if (message.isBlank()) {
            showStatus("कौन-सा message भेजना है?")
            return
        }
        for (appPackage in listOf("com.whatsapp", "com.whatsapp.w4b")) {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, message)
                setPackage(appPackage)
            }
            if (startWhatsAppIntent(intent)) {
                showStatus("WhatsApp खुल गया है। संपर्क चुनें और Send दबाने से पहले message जाँच लें।")
                return
            }
        }
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, message)
        }
        if (startWhatsAppIntent(Intent.createChooser(shareIntent, "WhatsApp पर message भेजें"))) {
            showStatus("Share पेज खुल गया है। WhatsApp चुनें और message जाँचकर भेजें।")
        } else {
            showStatus("WhatsApp message भेजने का पेज नहीं खुल सका।")
        }
    }

    private fun openCameraCapture(video: Boolean) {
        val captureIntent = Intent(this, IndianCameraCaptureActivity::class.java).apply {
            putExtra(IndianCameraCaptureActivity.EXTRA_VIDEO_MODE, video)
        }
        safeStart(captureIntent)
    }

    private fun handleDeviceControlCommand(command: String): Boolean {
        when (command) {
            "rotation on" -> setAutoRotation(true)
            "rotation off" -> setAutoRotation(false)
            "media mute" -> setMediaMuted(true)
            "media unmute" -> setMediaMuted(false)
            "silent on" -> setSilentMode(true)
            "silent off" -> setSilentMode(false)
            "dnd on" -> setDoNotDisturb(true)
            "dnd off" -> setDoNotDisturb(false)
            else -> return false
        }
        return true
    }

    private fun setAutoRotation(enabled: Boolean) {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.System.canWrite(this)) {
            showStatus("Auto Rotation बदलने के लिए अनुमति चाहिए। Settings में Indian को अनुमति दें, फिर कमांड दोबारा बोलें।")
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
            } catch (_: Exception) {
                showStatus("Write Settings अनुमति की स्क्रीन नहीं खुल सकी।")
            }
            return
        }
        try {
            Settings.System.putInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, if (enabled) 1 else 0)
            showStatus(if (enabled) "Auto Rotation चालू कर दिया है।" else "Auto Rotation बंद कर दिया है।")
        } catch (_: Exception) {
            showStatus("Auto Rotation नहीं बदल सका। फोन की Settings से इसे बदलें।")
        }
    }

    private fun setMediaMuted(muted: Boolean) {
        try {
            val audio = getSystemService(AUDIO_SERVICE) as AudioManager
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                if (muted) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE,
                AudioManager.FLAG_SHOW_UI)
            showStatus(if (muted) "Media आवाज़ Mute कर दी है।" else "Media आवाज़ Unmute कर दी है।")
        } catch (_: Exception) {
            showStatus("Media आवाज़ Mute या Unmute नहीं हो सकी।")
        }
    }

    private fun setSilentMode(enabled: Boolean) {
        if (Build.VERSION.SDK_INT >= 23) {
            val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            if (!manager.isNotificationPolicyAccessGranted) {
                showStatus("Silent Mode बदलने के लिए DND access चाहिए। Settings में Indian को अनुमति दें, फिर कमांड दोबारा बोलें।")
                try { startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
                catch (_: Exception) { showStatus("DND access Settings स्क्रीन नहीं खुल सकी।") }
                return
            }
        }
        try {
            val audio = getSystemService(AUDIO_SERVICE) as AudioManager
            audio.ringerMode = if (enabled) AudioManager.RINGER_MODE_SILENT else AudioManager.RINGER_MODE_NORMAL
            showStatus(if (enabled) "फोन Silent Mode में है।" else "फोन Silent Mode से बाहर आ गया है।")
        } catch (_: Exception) {
            showStatus("Silent Mode नहीं बदल सका। फोन की Sound Settings जाँचें।")
        }
    }

    private fun setDoNotDisturb(enabled: Boolean) {
        if (Build.VERSION.SDK_INT < 23) {
            showStatus("इस Android version में DND नियंत्रण उपलब्ध नहीं है।")
            return
        }
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (!manager.isNotificationPolicyAccessGranted) {
            showStatus("DND के लिए अनुमति चाहिए। Settings में Indian को Do Not Disturb access दें, फिर कमांड दोबारा बोलें।")
            try { startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
            catch (_: Exception) { showStatus("DND access Settings स्क्रीन नहीं खुल सकी।") }
            return
        }
        try {
            manager.setInterruptionFilter(if (enabled) NotificationManager.INTERRUPTION_FILTER_NONE else NotificationManager.INTERRUPTION_FILTER_ALL)
            showStatus(if (enabled) "Do Not Disturb चालू कर दिया है।" else "Do Not Disturb बंद कर दिया है।")
        } catch (_: Exception) {
            showStatus("Do Not Disturb नहीं बदल सका। फोन की Settings जाँचें।")
        }
    }

    private fun setTorch(enabled: Boolean) {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            pendingTorchState = enabled
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQUEST_CAMERA)
            showStatus("टॉर्च के लिए Camera permission दें। अनुमति मिलते ही टॉर्च चालू या बंद होगी।")
            return
        }
        try {
            val manager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = manager.cameraIdList.firstOrNull { cameraId ->
                manager.getCameraCharacteristics(cameraId)
                    .get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: run { showStatus("इस फ़ोन में torch उपलब्ध नहीं है।"); return }
            manager.setTorchMode(id, enabled)
            torchOn = enabled
            showStatus(if (enabled) "टॉर्च चालू है।" else "टॉर्च बंद है।")
        } catch (_: Exception) {
            showStatus("टॉर्च नियंत्रित नहीं हो सकी।")
        }
    }

    private fun dialTarget(target: String) {
        if (target.isBlank()) { showStatus("किसे कॉल करना है?"); return }
        if (target.matches(Regex("^[+0-9()\\s-]{5,}$"))) {
            safeStart(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(target)}")))
            return
        }
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            pendingContact = target
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQUEST_CONTACTS)
            return
        }
        findContactAndDial(target)
    }

    private fun findContactAndDial(name: String) {
        val contacts = linkedMapOf<String, String>()
        contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, null
        )?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numberIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            if (nameIndex >= 0 && numberIndex >= 0) {
                while (cursor.moveToNext()) {
                    val contactName = cursor.getString(nameIndex)?.trim().orEmpty()
                    val number = cursor.getString(numberIndex)?.trim().orEmpty()
                    if (contactName.isNotBlank() && number.isNotBlank()) contacts.putIfAbsent(contactName, number)
                }
            }
        }
        val wanted = comparableContactName(name)
        val exactMatches = contacts.filter { comparableContactName(it.key) == wanted }.toList()
        val matches = if (exactMatches.isNotEmpty()) exactMatches else contacts.filter { (contactName, _) ->
            val candidate = comparableContactName(contactName)
            candidate.startsWith(wanted) || wanted.startsWith(candidate) ||
                isCloseContactName(candidate, wanted)
        }.toList()

        when (matches.size) {
            0 -> showStatus("इस नाम का contact नहीं मिला। नाम थोड़ा अलग बोलकर कोशिश करें।")
            1 -> safeStart(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(matches[0].second)}")))
            else -> {
                val labels = matches.map { "${it.first}, ${it.second}" }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle("कौन-सा contact?")
                    .setItems(labels) { _, which ->
                        val number = matches[which].second
                        safeStart(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(number)}")))
                    }
                    .setNegativeButton("रद्द करें", null)
                    .show()
            }
        }
    }

    private fun comparableContactName(value: String): String =
        transliterateHindiName(normalizeCommand(value)).filter { it.isLetterOrDigit() }

    // Convert Devanagari names to a phonetic Latin form so "राहुल" and "Rahul"
    // can match the same saved contact.
    private fun transliterateHindiName(value: String): String {
        val consonants = mapOf(
            'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "n",
            'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh", 'ञ' to "n",
            'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n",
            'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n",
            'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh", 'म' to "m",
            'य' to "y", 'र' to "r", 'ल' to "l", 'व' to "v", 'श' to "sh",
            'ष' to "sh", 'स' to "s", 'ह' to "h", 'ळ' to "l"
        )
        val vowels = mapOf(
            'अ' to "a", 'आ' to "a", 'इ' to "i", 'ई' to "i", 'उ' to "u",
            'ऊ' to "u", 'ऋ' to "ri", 'ए' to "e", 'ऐ' to "e", 'ओ' to "o", 'औ' to "o"
        )
        val matras = mapOf(
            'ा' to "a", 'ि' to "i", 'ी' to "i", 'ु' to "u", 'ू' to "u",
            'ृ' to "ri", 'े' to "e", 'ै' to "e", 'ो' to "o", 'ौ' to "o",
            'ं' to "n", 'ः' to "h"
        )
        val out = StringBuilder()
        var i = 0
        var trailingInherentA = false
        while (i < value.length) {
            val ch = value[i]
            if (consonants.containsKey(ch)) {
                out.append(consonants[ch])
                val next = value.getOrNull(i + 1)
                if (next != null && matras.containsKey(next)) {
                    out.append(matras[next])
                    i++
                    trailingInherentA = false
                } else if (next == '्') {
                    i++
                    trailingInherentA = false
                } else {
                    out.append('a')
                    trailingInherentA = true
                }
            } else if (vowels.containsKey(ch)) {
                out.append(vowels[ch])
                trailingInherentA = false
            } else if (matras.containsKey(ch)) {
                out.append(matras[ch])
                trailingInherentA = false
            } else if (ch == '़' || ch == '्') {
                trailingInherentA = false
            } else if (ch.isLetterOrDigit()) {
                out.append(ch.lowercaseChar())
                trailingInherentA = false
            }
            i++
        }
        if (trailingInherentA && out.isNotEmpty()) out.setLength(out.length - 1)
        return out.toString()
    }

    private fun isCloseContactName(first: String, second: String): Boolean {
        if (first.isBlank() || second.isBlank()) return false
        val longest = maxOf(first.length, second.length)
        if (longest < 4 || kotlin.math.abs(first.length - second.length) > 2) return false
        return 1.0 - editDistance(first, second).toDouble() / longest >= 0.78
    }

    private fun normalizeCommand(raw: String): String =
        raw.trim().lowercase(Locale.ROOT)
            .replace(Regex("[।,!?.]"), "")
            .replace(Regex("\\s+"), " ")

    private fun customAliasMatches(command: String, alias: String): Boolean {
        if (command == alias) return true
        // One-letter and short aliases must match exactly; fuzzy matching them
        // would make ordinary speech trigger the wrong custom action.
        if (alias.length < 4) return false
        val a = command.filter { it.isLetterOrDigit() }
        val b = alias.filter { it.isLetterOrDigit() }
        if (a.isBlank() || b.isBlank()) return false
        val longest = maxOf(a.length, b.length)
        if (kotlin.math.abs(a.length - b.length) > maxOf(1, (longest * 0.18).toInt())) return false
        return 1.0 - editDistance(a, b).toDouble() / longest >= 0.82
    }

    private fun editDistance(a: String, b: String): Int {
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var previous = IntArray(b.length + 1) { it }
        for (i in a.indices) {
            val current = IntArray(b.length + 1)
            current[0] = i + 1
            for (j in b.indices) {
                val cost = if (a[i] == b[j]) 0 else 1
                current[j + 1] = minOf(current[j] + 1, previous[j + 1] + 1, previous[j] + cost)
            }
            previous = current
        }
        return previous[b.length]
    }

    private fun isCloseMatch(first: String, second: String, threshold: Double = 0.72): Boolean {
        val a = first.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9\\u0900-\\u097f]"), "")
        val b = second.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9\\u0900-\\u097f]"), "")
        if (a.isBlank() || b.isBlank()) return false
        if (a == b || a.contains(b) || b.contains(a)) return true
        val longest = maxOf(a.length, b.length)
        if (longest < 4) return false
        return 1.0 - editDistance(a, b).toDouble() / longest >= threshold
    }

    private fun openTarget(target: String) {
        // Keep the app's real launcher label intact. Some apps legitimately
        // end with the word "App"; stripping it can turn their name into another app.
        val cleanTarget = normalizeCommand(target)
            .removePrefix("please ").removePrefix("zara ")
            .removeSuffix(" please").removeSuffix(" zara")
            .replace(Regex("[।,!?.]"), "")
            .replace(Regex("\\s+"), " ")
        val settings = mapOf(
            "hotspot" to Settings.ACTION_WIRELESS_SETTINGS,
            "hotspot setting" to Settings.ACTION_WIRELESS_SETTINGS,
            "hotspot settings" to Settings.ACTION_WIRELESS_SETTINGS,
            "wifi hotspot" to Settings.ACTION_WIRELESS_SETTINGS,
            "mobile hotspot" to Settings.ACTION_WIRELESS_SETTINGS,
            "portable hotspot" to Settings.ACTION_WIRELESS_SETTINGS,
            "tethering" to Settings.ACTION_WIRELESS_SETTINGS,
            "hotspot setting" to Settings.ACTION_WIRELESS_SETTINGS,
            "हॉटस्पॉट" to Settings.ACTION_WIRELESS_SETTINGS,
            "हॉटस्पॉट सेटिंग" to Settings.ACTION_WIRELESS_SETTINGS,
            "हॉटस्पॉट सेटिंग्स" to Settings.ACTION_WIRELESS_SETTINGS,
            "मोबाइल हॉटस्पॉट" to Settings.ACTION_WIRELESS_SETTINGS,
            "मोबाइल हॉटस्पॉट सेटिंग" to Settings.ACTION_WIRELESS_SETTINGS,
            "wifi" to Settings.ACTION_WIFI_SETTINGS,
            "wi-fi" to Settings.ACTION_WIFI_SETTINGS,
            "wifi setting" to Settings.ACTION_WIFI_SETTINGS,
            "wifi settings" to Settings.ACTION_WIFI_SETTINGS,
            "wi-fi settings" to Settings.ACTION_WIFI_SETTINGS,
            "network" to Settings.ACTION_WIRELESS_SETTINGS,
            "network settings" to Settings.ACTION_WIRELESS_SETTINGS,
            "mobile network" to Settings.ACTION_NETWORK_OPERATOR_SETTINGS,
            "mobile network settings" to Settings.ACTION_NETWORK_OPERATOR_SETTINGS,
            "sim" to Settings.ACTION_NETWORK_OPERATOR_SETTINGS,
            "sim settings" to Settings.ACTION_NETWORK_OPERATOR_SETTINGS,
            "mobile data" to Settings.ACTION_DATA_USAGE_SETTINGS,
            "mobile data settings" to Settings.ACTION_DATA_USAGE_SETTINGS,
            "data usage" to Settings.ACTION_DATA_USAGE_SETTINGS,
            "data usage settings" to Settings.ACTION_DATA_USAGE_SETTINGS,
            "airplane mode" to Settings.ACTION_AIRPLANE_MODE_SETTINGS,
            "airplane mode settings" to Settings.ACTION_AIRPLANE_MODE_SETTINGS,
            "flight mode" to Settings.ACTION_AIRPLANE_MODE_SETTINGS,
            "vpn" to Settings.ACTION_VPN_SETTINGS,
            "vpn settings" to Settings.ACTION_VPN_SETTINGS,
            "data roaming" to Settings.ACTION_DATA_ROAMING_SETTINGS,
            "data roaming settings" to Settings.ACTION_DATA_ROAMING_SETTINGS,
            "वाईफाई" to Settings.ACTION_WIFI_SETTINGS,
            "वाईफाई सेटिंग" to Settings.ACTION_WIFI_SETTINGS,
            "bluetooth" to Settings.ACTION_BLUETOOTH_SETTINGS,
            "bluetooth setting" to Settings.ACTION_BLUETOOTH_SETTINGS,
            "bluetooth settings" to Settings.ACTION_BLUETOOTH_SETTINGS,
            "ब्लूटूथ" to Settings.ACTION_BLUETOOTH_SETTINGS,
            "display" to Settings.ACTION_DISPLAY_SETTINGS,
            "display setting" to Settings.ACTION_DISPLAY_SETTINGS,
            "display settings" to Settings.ACTION_DISPLAY_SETTINGS,
            "brightness" to Settings.ACTION_DISPLAY_SETTINGS,
            "sound" to Settings.ACTION_SOUND_SETTINGS,
            "sound setting" to Settings.ACTION_SOUND_SETTINGS,
            "sound settings" to Settings.ACTION_SOUND_SETTINGS,
            "audio settings" to Settings.ACTION_SOUND_SETTINGS,
            "volume" to Settings.ACTION_SOUND_SETTINGS,
            "volume settings" to Settings.ACTION_SOUND_SETTINGS,
            "आवाज सेटिंग" to Settings.ACTION_SOUND_SETTINGS,
            "आवाज़ सेटिंग" to Settings.ACTION_SOUND_SETTINGS,
            "ध्वनि सेटिंग" to Settings.ACTION_SOUND_SETTINGS,
            "battery" to Settings.ACTION_BATTERY_SAVER_SETTINGS,
            "battery setting" to Settings.ACTION_BATTERY_SAVER_SETTINGS,
            "battery settings" to Settings.ACTION_BATTERY_SAVER_SETTINGS,
            "location" to Settings.ACTION_LOCATION_SOURCE_SETTINGS,
            "location settings" to Settings.ACTION_LOCATION_SOURCE_SETTINGS,
            "accessibility" to Settings.ACTION_ACCESSIBILITY_SETTINGS,
            "accessibility settings" to Settings.ACTION_ACCESSIBILITY_SETTINGS,
            "notifications" to Settings.ACTION_APP_NOTIFICATION_SETTINGS,
            "notification settings" to Settings.ACTION_APP_NOTIFICATION_SETTINGS,
            "app notifications" to Settings.ACTION_APP_NOTIFICATION_SETTINGS,
            "apps" to Settings.ACTION_APPLICATION_SETTINGS,
            "applications" to Settings.ACTION_APPLICATION_SETTINGS,
            "app settings" to Settings.ACTION_APPLICATION_SETTINGS,
            "privacy" to Settings.ACTION_PRIVACY_SETTINGS,
            "privacy settings" to Settings.ACTION_PRIVACY_SETTINGS,
            "security" to Settings.ACTION_SECURITY_SETTINGS,
            "security settings" to Settings.ACTION_SECURITY_SETTINGS,
            "language" to Settings.ACTION_LOCALE_SETTINGS,
            "language settings" to Settings.ACTION_LOCALE_SETTINGS,
            "keyboard" to Settings.ACTION_INPUT_METHOD_SETTINGS,
            "keyboard settings" to Settings.ACTION_INPUT_METHOD_SETTINGS,
            "accounts" to Settings.ACTION_SYNC_SETTINGS,
            "account settings" to Settings.ACTION_SYNC_SETTINGS,
            "date and time" to Settings.ACTION_DATE_SETTINGS,
            "date and time settings" to Settings.ACTION_DATE_SETTINGS,
            "about phone" to Settings.ACTION_DEVICE_INFO_SETTINGS,
            "storage" to Settings.ACTION_INTERNAL_STORAGE_SETTINGS,
            "developer options" to Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS,
            "assistant" to Settings.ACTION_VOICE_INPUT_SETTINGS,
            "default assistant" to Settings.ACTION_VOICE_INPUT_SETTINGS,
            "default assistant setting" to Settings.ACTION_VOICE_INPUT_SETTINGS,
            "default assistant settings" to Settings.ACTION_VOICE_INPUT_SETTINGS,
            "digital assistant" to Settings.ACTION_VOICE_INPUT_SETTINGS,
            "digital assistant settings" to Settings.ACTION_VOICE_INPUT_SETTINGS,
            "voice assistant" to Settings.ACTION_VOICE_INPUT_SETTINGS,
            "voice assistant settings" to Settings.ACTION_VOICE_INPUT_SETTINGS,
            "डिफॉल्ट असिस्टेंट" to Settings.ACTION_VOICE_INPUT_SETTINGS,
            "डिफॉल्ट असिस्टेंट सेटिंग" to Settings.ACTION_VOICE_INPUT_SETTINGS,
            "डिफॉल्ट असिस्टेंट सेटिंग्स" to Settings.ACTION_VOICE_INPUT_SETTINGS,
            "settings" to Settings.ACTION_SETTINGS,
            "setting" to Settings.ACTION_SETTINGS,
            "सेटिंग्स" to Settings.ACTION_SETTINGS,
            "सेटिंग" to Settings.ACTION_SETTINGS,
            "वाईफाई" to Settings.ACTION_WIFI_SETTINGS,
            "वाईफाई सेटिंग्स" to Settings.ACTION_WIFI_SETTINGS,
            "ब्लूटूथ" to Settings.ACTION_BLUETOOTH_SETTINGS,
            "ब्लूटूथ सेटिंग्स" to Settings.ACTION_BLUETOOTH_SETTINGS,
            "साउंड सेटिंग" to Settings.ACTION_SOUND_SETTINGS,
            "साउंड सेटिंग्स" to Settings.ACTION_SOUND_SETTINGS,
            "आवाज की सेटिंग" to Settings.ACTION_SOUND_SETTINGS,
            "आवाज़ की सेटिंग" to Settings.ACTION_SOUND_SETTINGS,
            "डिस्प्ले सेटिंग" to Settings.ACTION_DISPLAY_SETTINGS,
            "डिस्प्ले सेटिंग्स" to Settings.ACTION_DISPLAY_SETTINGS,
            "बैटरी सेटिंग" to Settings.ACTION_BATTERY_SAVER_SETTINGS,
            "लोकेशन सेटिंग" to Settings.ACTION_LOCATION_SOURCE_SETTINGS
        )
        val normalizedTarget = cleanTarget
            .removePrefix("open the ").removePrefix("open ").removePrefix("launch ")
            .removePrefix("start ").removePrefix("khol do ").removePrefix("kholna ")
            .removePrefix("chalao ").removePrefix("ओपन ").removePrefix("खोलो ")
            .removePrefix("खोल दो ").removePrefix("चलाओ ")
            .removeSuffix(" open").removeSuffix(" kholo").removeSuffix(" खोलो")
            .removeSuffix(" खोलें").removeSuffix(" खोल दो").trim()
        if (normalizedTarget in listOf("home", "home page", "homepage", "होम", "होम पेज")) {
            openIndianSection("home")
            return
        }
        if (normalizedTarget in listOf("home screen", "फोन की होम स्क्रीन", "होम स्क्रीन")) {
            safeStart(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        val exactSettingsAction = settings[normalizedTarget]
        val fuzzySettingsAction = if (exactSettingsAction == null) {
            val wantedSetting = normalizedTarget.replace(Regex("[^a-z0-9\\u0900-\\u097f]"), "")
            settings.entries.firstOrNull { entry ->
                val alias = entry.key.replace(Regex("[^a-z0-9\\u0900-\\u097f]"), "")
                val longest = maxOf(wantedSetting.length, alias.length)
                val shortest = minOf(wantedSetting.length, alias.length)
                longest >= 4 && shortest.toDouble() / longest >= 0.72 &&
                    1.0 - editDistance(wantedSetting, alias).toDouble() / longest >= 0.84
            }?.value
        } else null
        (exactSettingsAction ?: fuzzySettingsAction)?.let { action ->
            val fallbacks = if (action == Settings.ACTION_WIRELESS_SETTINGS) {
                listOf(Settings.ACTION_WIRELESS_SETTINGS, Settings.ACTION_WIFI_SETTINGS, Settings.ACTION_SETTINGS)
            } else {
                listOf(Settings.ACTION_SETTINGS)
            }
            openSettingsAction(action, fallbacks)
            return
        }

        // Resolve common spoken names directly. Speech recognition may return Hindi,
        // Roman Hindi, or English, so map equivalent names to the same Android action.
        when (cleanTarget) {
            "camera", "camra", "caimra", "कैमरा", "केमरा", "कैमरा ऐप", "camera app" -> {
                safeStart(Intent(MediaStore.ACTION_IMAGE_CAPTURE))
                return
            }
            "video camera", "वीडियो कैमरा", "वीडियो", "video" -> {
                safeStart(Intent(MediaStore.ACTION_VIDEO_CAPTURE))
                return
            }
        }

        val appAliases = mapOf(
            "youtube" to listOf("com.google.android.youtube"),
            "you tube" to listOf("com.google.android.youtube"),
            "यूट्यूब" to listOf("com.google.android.youtube"),
            "यू ट्यूब" to listOf("com.google.android.youtube"),
            "chrome" to listOf("com.android.chrome"),
            "chrome browser" to listOf("com.android.chrome"),
            "crom" to listOf("com.android.chrome"),
            "क्रोम" to listOf("com.android.chrome"),
            "whatsapp" to listOf("com.whatsapp"),
            "व्हाट्सएप" to listOf("com.whatsapp"),
            "व्हाट्स ऐप" to listOf("com.whatsapp"),
            "instagram" to listOf("com.instagram.android"),
            "इंस्टाग्राम" to listOf("com.instagram.android"),
            "facebook" to listOf("com.facebook.katana"),
            "फेसबुक" to listOf("com.facebook.katana"),
            "gmail" to listOf("com.google.android.gm"),
            "जीमेल" to listOf("com.google.android.gm"),
            "google maps" to listOf("com.google.android.apps.maps"),
            "maps" to listOf("com.google.android.apps.maps"),
            "मैप्स" to listOf("com.google.android.apps.maps"),
            "play store" to listOf("com.android.vending"),
            "प्ले स्टोर" to listOf("com.android.vending"),
            "photos" to listOf("com.google.android.apps.photos"),
            "google photos" to listOf("com.google.android.apps.photos"),
            "फोटो" to listOf("com.google.android.apps.photos"),
            "phone" to listOf("com.google.android.dialer", "com.android.dialer"),
            "फ़ोन" to listOf("com.google.android.dialer", "com.android.dialer"),
            "फोन" to listOf("com.google.android.dialer", "com.android.dialer"),
            "contacts" to listOf("com.google.android.contacts", "com.android.contacts"),
            "कॉन्टैक्ट्स" to listOf("com.google.android.contacts", "com.android.contacts"),
            "messages" to listOf("com.google.android.apps.messaging", "com.android.messaging"),
            "sms messages" to listOf("com.google.android.apps.messaging", "com.android.messaging"),
            "मैसेज" to listOf("com.google.android.apps.messaging", "com.android.messaging"),
            "मैसेजेस" to listOf("com.google.android.apps.messaging", "com.android.messaging"),
            "settings" to listOf("com.android.settings"),
            "सेटिंग" to listOf("com.android.settings"),
            "सेटिंग्स" to listOf("com.android.settings")
        )
        if (cleanTarget in listOf("whatsapp", "व्हाट्सएप", "व्हाट्स ऐप", "whats app")) {
            if (openWhatsAppHome()) return
        }
        val packageCandidates = appAliases[cleanTarget].orEmpty()
        val isYoutubeRequest = cleanTarget in listOf("youtube", "you tube", "यूट्यूब", "यू ट्यूब") ||
            isCloseMatch(cleanTarget, "youtube", 0.70) ||
            isCloseMatch(cleanTarget, "youtub", 0.70)
        if (isYoutubeRequest) {
            val launch = packageManager.getLaunchIntentForPackage("com.google.android.youtube")
            if (launch != null) {
                safeStart(launch)
                return
            }
        }
        for (appPackage in packageCandidates) {
            val launch = packageManager.getLaunchIntentForPackage(appPackage)
            if (launch != null) {
                safeStart(launch)
                return
            }
        }

        // If YouTube is not installed, still honor the spoken command by opening its website.
        if (isYoutubeRequest) {
            safeStart(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com")))
            return
        }

        if (cleanTarget.startsWith("http://") || cleanTarget.startsWith("https://") ||
            cleanTarget.matches(Regex("^[a-z0-9.-]+\\.(com|org|net|in|io)(/.*)?$"))) {
            val url = if (cleanTarget.startsWith("http")) cleanTarget else "https://$cleanTarget"
            safeStart(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            return
        }
        if (cleanTarget == "indian" || cleanTarget == "indian app") {
            val launch = packageManager.getLaunchIntentForPackage(packageName)
            if (launch != null) { safeStart(launch); return }
        }

        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        // Restore the working APK's matching order, but reject ambiguous names.
        // Indian is excluded from generic matching; it opens only by an explicit
        // "Indian" / "Indian app" request handled above.
        val apps = packageManager.queryIntentActivities(launcher, PackageManager.MATCH_ALL)
            .filter { it.activityInfo.packageName != packageName }
        fun comparable(value: String) = value.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9\\u0900-\\u097f]"), "")
        val wanted = comparable(normalizedTarget)
        val labeledApps = apps.mapNotNull { info ->
            val label = comparable(info.loadLabel(packageManager).toString())
            if (label.isBlank()) null else info to label
        }
        val exactMatches = labeledApps.filter { it.second == wanted }
        val partialMatches = if (wanted.length >= 3) labeledApps.filter { ( _, label) ->
            (label.contains(wanted) || wanted.contains(label)) &&
                minOf(label.length, wanted.length).toDouble() /
                maxOf(label.length, wanted.length) >= 0.65
        } else emptyList()
        val fuzzyMatches = if (wanted.length >= 4) labeledApps.mapNotNull { (info, label) ->
            val longest = maxOf(label.length, wanted.length)
            val shortest = minOf(label.length, wanted.length)
            if (longest < 4 || shortest.toDouble() / longest < 0.70) {
                null
            } else {
                val score = 1.0 - editDistance(label, wanted).toDouble() / longest
                if (score >= 0.76) Triple(info, label, score) else null
            }
        }.sortedByDescending { it.third } else emptyList()
        val match = when {
            wanted.isBlank() -> null
            exactMatches.isNotEmpty() -> exactMatches.singleOrNull()?.first
            partialMatches.isNotEmpty() -> partialMatches.singleOrNull()?.first
            fuzzyMatches.isNotEmpty() -> {
                val best = fuzzyMatches.first()
                val secondScore = fuzzyMatches.getOrNull(1)?.third
                if (secondScore == null || best.third - secondScore >= 0.05) best.first else null
            }
            else -> null
        }
        val launch = match?.activityInfo?.let { info ->
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(info.packageName, info.name)
        }
        if (launch != null) safeStart(launch)
        else if (lastCommandWasHindi) {
            showStatus("कमांड साफ़ समझ नहीं आई। अब वही कमांड English में बोलें।")
            window.decorView.postDelayed({
                if (!isFinishing && popupMode) startVoiceCommand("en-IN", false)
            }, 1800)
        } else {
            showStatus("मैंने सुना: $target। यह ऐप नहीं मिला। ऐप का नाम फिर से बोलें।")
        }
    }

    private fun openSettingsAction(action: String, fallbacks: List<String> = listOf(Settings.ACTION_SETTINGS)) {
        for (candidate in (listOf(action) + fallbacks).distinct()) {
            try {
                startActivity(Intent(candidate).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                showStatus("फोन की संबंधित Settings खोल रहा हूँ।")
                if (popupMode) window.decorView.postDelayed({ if (!isFinishing) finish() }, 1400)
                return
            } catch (_: Exception) {
            }
        }
        showStatus("इस फोन में यह Settings पेज उपलब्ध नहीं है।")
    }

    private fun safeStart(intent: Intent) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            showStatus("कमांड पूरी की जा रही है।")
            if (popupMode) window.decorView.postDelayed({ if (!isFinishing) finish() }, 1400)
        } catch (_: Exception) {
            showStatus("यह काम इस फ़ोन पर उपलब्ध नहीं है।")
        }
    }

    private fun toggleFloatingButton() {
        if (!isAssistantEnabled()) {
            showStatus("फ़्लोटिंग बटन के लिए पहले Assistant चालू करें।")
            return
        }
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val enabled = prefs.getBoolean(KEY_FLOATING, false)
        if (enabled) {
            prefs.edit().putBoolean(KEY_FLOATING, false).apply()
            stopService(Intent(this, IndianAssistantFloatingService::class.java))
            refreshVoiceAssistantFloatingButton()
            showStatus("फ़्लोटिंग बटन बंद कर दिया गया।")
        } else if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            showStatus("फ़्लोटिंग बटन के लिए Display over other apps permission चालू करें।")
            try {
                startActivityForResult(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")),
                    REQUEST_OVERLAY
                )
            } catch (_: Exception) {
                showStatus("Overlay permission settings नहीं खुल सकीं।")
            }
        } else {
            enableFloatingButtonService()
        }
    }

    private fun isAssistantEnabled(): Boolean {
        return getSharedPreferences(PREFS, MODE_PRIVATE)
            .getBoolean(KEY_ASSISTANT_ENABLED, false)
    }

    private fun setAssistantEnabled(enabled: Boolean) {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_ASSISTANT_ENABLED, enabled).apply()
        if (!enabled) {
            stopService(Intent(this, IndianAssistantFloatingService::class.java))
            prefs.edit().putBoolean(KEY_FLOATING, false).apply()
            refreshVoiceAssistantFloatingButton()
        }
        showStatus(if (enabled) "Indian Assistant चालू हो गया।" else "Indian Assistant बंद कर दिया गया।")
    }

    private fun applyPageToggle(incoming: Intent): Boolean {
        if (!incoming.hasExtra(EXTRA_SET_ENABLED)) return false
        val enabled = incoming.getBooleanExtra(EXTRA_SET_ENABLED, false)
        setAssistantEnabled(enabled)
        if (!enabled) {
            finish()
            return true
        }
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            showStatus("Assistant चालू है। Floating button दिखाने के लिए Display over other apps permission दें।")
            try {
                startActivityForResult(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")),
                    REQUEST_OVERLAY
                )
            } catch (_: Exception) {
                showStatus("Overlay permission settings नहीं खुल सकीं।")
            }
            return true
        }
        enableFloatingButtonService()
        finish()
        return true
    }

    private fun enableFloatingButtonService() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_FLOATING, true).apply()
        startFloatingForegroundService()

        if (!isIndianDefaultAssistant()) {
            showStatus("एक बार Indian को Default Assistant चुनें। Settings में Digital assistant app खोलें।")
            try {
                openDefaultAssistantSettings()
            } catch (_: Exception) {
                showStatus("Default Assistant Settings नहीं खुल सकीं।")
            }
            return
        }

        refreshVoiceAssistantFloatingButton()
        showStatus("Indian Assistant और floating button चालू हैं।")
    }

    private fun showDefaultAssistantGuide() {
        AlertDialog.Builder(this)
            .setTitle("Indian को Default Assistant बनाएँ")
            .setMessage(
                "1. नीचे Settings खोलें।\\n" +
                "2. Apps या Default apps चुनें।\\n" +
                "3. Digital assistant app / Assist app खोलें।\\n" +
                "4. सूची में Indian Assistant चुनें।\\n" +
                "5. वापस आकर Floating Button चालू करें।\\n\\n" +
                "फोन के Android version के अनुसार विकल्पों के नाम थोड़े अलग हो सकते हैं।"
            )
            .setPositiveButton("Settings खोलें") { _, _ -> openDefaultAssistantSettings() }
            .setNegativeButton("बंद करें", null)
            .show()
    }

    private fun startFloatingForegroundService() {
        val serviceIntent = Intent(this, IndianAssistantFloatingService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(serviceIntent)
            else startService(serviceIntent)
        } catch (_: Exception) {
            showStatus("Floating Assistant service शुरू नहीं हो सकी।")
        }
    }

    private fun openDefaultAssistantSettings() {
        try {
            startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            } catch (_: Exception) {
                showStatus("Default Assistant Settings नहीं खुल सकीं।")
            }
        }
    }

    private fun isIndianDefaultAssistant(): Boolean {
        val component = ComponentName(this, IndianVoiceInteractionService::class.java)
        return VoiceInteractionService.isActiveService(this, component)
    }

    private fun refreshVoiceAssistantFloatingButton() {
        sendBroadcast(
            Intent(IndianVoiceInteractionService.ACTION_REFRESH_FLOATING_BUTTON)
                .setPackage(packageName)
        )
    }

    private fun showStatus(message: String, speak: Boolean = true) {
        status.text = message
        status.contentDescription = message
        status.announceForAccessibility(message)
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        if (speak) {
            val locale = if (lastCommandWasHindi) Locale.forLanguageTag("hi-IN") else Locale.forLanguageTag("en-IN")
            textToSpeech?.let { speaker ->
                val languageResult = speaker.setLanguage(locale)
                if (languageResult == TextToSpeech.LANG_MISSING_DATA ||
                    languageResult == TextToSpeech.LANG_NOT_SUPPORTED) speaker.setLanguage(Locale.US)
                speaker.speak(message, TextToSpeech.QUEUE_FLUSH, null, "indian-assistant-response")
            }
        }
    }

    @Deprecated("Deprecated in Android 6.0; kept for overlay settings compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_OVERLAY) {
            if (Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)) {
                if (isAssistantEnabled()) {
                    enableFloatingButtonService()
                    if (intent.hasExtra(EXTRA_SET_ENABLED)) finish()
                }
            } else {
                showStatus("Overlay permission नहीं मिली। Assistant चालू है, लेकिन floating button नहीं दिखेगा।")
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        when (requestCode) {
            REQUEST_AUDIO -> if (granted) {
                val useShortStartWindow = pendingAutoVoiceTimeout
                pendingAutoVoiceTimeout = false
                startVoiceCommand(requireSpeechStartWithinTwoSeconds = useShortStartWindow)
            } else {
                pendingAutoVoiceTimeout = false
                showStatus("Microphone permission नहीं मिली।")
            }
            REQUEST_CAMERA -> {
                val requestedTorch = pendingTorchState
                pendingTorchState = null
                if (granted && requestedTorch != null) setTorch(requestedTorch)
                else if (!granted) showStatus("Camera permission नहीं मिली।")
            }
            REQUEST_CONTACTS -> {
                val whatsapp = pendingWhatsApp
                pendingWhatsApp = null
                val name = pendingContact
                pendingContact = null
                if (granted && whatsapp != null) findContactAndOpenWhatsApp(whatsapp.first, whatsapp.second)
                else if (granted && name != null) findContactAndDial(name)
                else showStatus("Contacts permission नहीं मिली।")
            }
        }
    }

    override fun onDestroy() {
        destroyRecognizer()
        textToSpeech?.stop()
        textToSpeech?.shutdown()
        textToSpeech = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_AUTO_VOICE = "indian.assistant.AUTO_VOICE"
        const val EXTRA_POPUP = "indian.assistant.POPUP"
        const val EXTRA_OPEN_SECTION = "indian.assistant.OPEN_SECTION"
        const val EXTRA_CHAT_NAME = "indian.assistant.CHAT_NAME"
        const val EXTRA_CHAT_MESSAGE = "indian.assistant.CHAT_MESSAGE"
        const val EXTRA_GO_BACK = "indian.assistant.GO_BACK"
        const val EXTRA_SET_ENABLED = "indian.assistant.SET_ENABLED"
        private const val PREFS = "indian_assistant"
        private const val KEY_ASSISTANT_ENABLED = "assistant_enabled"
        private const val KEY_FLOATING = "floating_enabled"
        private const val KEY_CUSTOM_COMMANDS = "custom_voice_commands"
        private const val KEY_HINDI_PACK_READY = "hindi_offline_pack_ready"
        private const val REQUEST_AUDIO = 7101
        private const val REQUEST_CAMERA = 7102
        private const val REQUEST_CONTACTS = 7103
        private const val REQUEST_OVERLAY = 7104
    }
}
