package indian.socialnetwork.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

class IndianAssistantActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var commandInput: EditText
    private var recognizer: SpeechRecognizer? = null
    private var torchOn = false
    private var pendingContact: String? = null
    private lateinit var hindiPackButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildAccessibleUi()
        if (applyPageToggle(intent)) return
        if (intent.getBooleanExtra(EXTRA_AUTO_VOICE, false)) {
            intent.removeExtra(EXTRA_AUTO_VOICE)
            startVoiceCommand()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (applyPageToggle(intent)) return
        if (intent.getBooleanExtra(EXTRA_AUTO_VOICE, false)) {
            intent.removeExtra(EXTRA_AUTO_VOICE)
            startVoiceCommand()
        }
    }

    private fun buildAccessibleUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 32, 28, 28)
            contentDescription = "Indian Assistant"
        }
        val title = TextView(this).apply {
            text = "Indian Assistant"
            textSize = 26f
            gravity = Gravity.CENTER_VERTICAL
            contentDescription = "Indian Assistant"
        }
        commandInput = EditText(this).apply {
            hint = "कमांड लिखें या बोलें"
            textSize = 18f
            contentDescription = "कमांड लिखें"
        }
        status = TextView(this).apply {
            text = if (isAssistantEnabled()) {
                "Assistant चालू है। माइक्रोफ़ोन दबाकर बोलें।"
            } else {
                "Assistant बंद है। पहले Assistant चालू करें।"
            }
            textSize = 16f
            setPadding(0, 20, 0, 20)
            contentDescription = text
        }
        root.addView(title, matchWrap())
        root.addView(commandInput, matchWrap())
        root.addView(actionButton("कमांड चलाएँ") {
            pauseWakeWordForCommand()
            runCommand(commandInput.text.toString())
            resumeWakeWordAfterCommand()
        })
        root.addView(actionButton("Assistant चालू करें") { setAssistantEnabled(true) })
        root.addView(actionButton("Assistant बंद करें") { setAssistantEnabled(false) })
        root.addView(actionButton("बोलकर कमांड दें") { startVoiceCommand() })
        root.addView(actionButton("Voice Language हिंदी / English बदलें") { toggleVoiceLanguage() })
        root.addView(actionButton("कमांड लिस्ट — क्या बोलें?") { showCommandList() })
        hindiPackButton = actionButton("हिंदी Offline Voice Pack डाउनलोड करें") { downloadHindiPack() }
        hindiPackButton.visibility = android.view.View.GONE
        root.addView(hindiPackButton)
        root.addView(actionButton("फ़्लोटिंग बटन चालू / बंद") { toggleFloatingButton() })
        root.addView(actionButton("Wake Word चालू / बंद — Hey Leeza") { toggleWakeWordListening() })
        root.addView(actionButton("Indian Voice Keyboard सेट करें") {
            safeStart(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        })
        root.addView(actionButton("Indian Voice Keyboard चुनें") {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
        })
        root.addView(actionButton("Default Assistant सेटिंग्स") {
            safeStart(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        })
        root.addView(actionButton("Background Battery Settings") {
            safeStart(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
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

    private fun selectedVoiceLanguage(): String =
        getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_VOICE_LANGUAGE, "hi-IN") ?: "hi-IN"

    private fun toggleVoiceLanguage() {
        val next = if (selectedVoiceLanguage() == "hi-IN") "en-IN" else "hi-IN"
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_VOICE_LANGUAGE, next).apply()
        showStatus(if (next == "hi-IN") "Hindi voice commands चुनी गईं। Hinglish भी बोलकर देखें।" else "English voice commands selected.")
    }

    private fun recognizerIntent(language: String) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, language)
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
    }

    private fun hindiRecognizerIntent() = recognizerIntent("hi-IN")

    private fun startVoiceCommand() {
        if (!isAssistantEnabled()) {
            showStatus("Assistant बंद है। पहले इसे चालू करें।")
            return
        }
        pauseWakeWordForCommand()
        hindiPackButton.visibility = android.view.View.GONE
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_AUDIO)
            return
        }
        if (Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            showStatus("इस फ़ोन में offline voice recognition engine उपलब्ध नहीं है। कोई online recognition शुरू नहीं किया जाएगा।")
            hindiPackButton.isEnabled = false
            resumeWakeWordAfterCommand()
            return
        }
        try {
            recognizer?.destroy()
            recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this).also { speech ->
                speech.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) = showStatus(
                        if (selectedVoiceLanguage() == "hi-IN") "सुन रहा हूँ... हिंदी या Hinglish में कमांड बोलें।"
                        else "Listening... speak your command in English."
                    )
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = showStatus("आपकी आवाज़ समझ रहा हूँ...")
                    override fun onError(error: Int) {
                        destroyRecognizer()
                        resumeWakeWordAfterCommand()
                        if ((error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                            error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED) &&
                            selectedVoiceLanguage() == "hi-IN") {
                            showStatus("हिंदी Offline Voice Pack इस फ़ोन में उपलब्ध नहीं है। अब डाउनलोड का विकल्प दिखाया गया है।")
                            hindiPackButton.visibility = android.view.View.VISIBLE
                            hindiPackButton.isEnabled = true
                        } else if (error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                            error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED) {
                            showStatus("English offline voice model इस फ़ोन में उपलब्ध नहीं है। Voice Language बदलकर Hindi चुनें।")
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
                            resumeWakeWordAfterCommand()
                        } else {
                            showStatus("कोई कमांड नहीं मिली।")
                            resumeWakeWordAfterCommand()
                        }
                    }
                    override fun onPartialResults(partialResults: Bundle?) = Unit
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
                speech.startListening(recognizerIntent(selectedVoiceLanguage()))
            }
        } catch (_: Exception) {
            destroyRecognizer()
            resumeWakeWordAfterCommand()
            showStatus("Offline voice recognition शुरू नहीं हो सका। कृपया दोबारा कोशिश करें।")
            hindiPackButton.visibility = android.view.View.GONE
        }
    }

    fun showCommandList() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 12, 24, 12)
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        fun addSection(title: String) {
            val heading = TextView(this).apply {
                text = title
                textSize = 20f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(0, 26, 0, 12)
                if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
                contentDescription = "शीर्षक: $title"
            }
            content.addView(heading, matchWrap())
        }
        fun addCommand(command: String, action: String) {
            val item = TextView(this).apply {
                text = "कमांड: $command\nकाम: $action"
                textSize = 17f
                setLineSpacing(5f, 1.08f)
                setPadding(12, 12, 12, 16)
                contentDescription = "कमांड $command। काम $action"
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
                isFocusable = true
            }
            content.addView(item, matchWrap())
        }

        addSection("फ़ोन चलाने की कमांड")
        addCommand("वापस जाओ / पीछे जाओ / बैक", "पिछली स्क्रीन पर जाएँ")
        addCommand("होम पर जाओ / Home", "फ़ोन की Home स्क्रीन खोलें")
        addCommand("टॉर्च चालू करो / टॉर्च बंद करो / टॉर्च", "फ़्लैशलाइट चालू, बंद या toggle करें")
        addCommand("कैमरा खोलो / फोटो लो / फोटो खींचो", "कैमरा खोलें; फोटो लेने के लिए कैमरे का shutter दबाना पड़ सकता है")
        addCommand("वीडियो रिकॉर्ड करो", "वीडियो कैमरा खोलें")
        addCommand("कॉल [नाम] / [नाम] को कॉल करो", "संपर्क खोजकर Dialer खोलें; कॉल आप खुद confirm करें")
        addCommand("खोलो [ऐप का नाम] / ओपन [ऐप का नाम]", "फ़ोन में मौजूद ऐप खोलें")
        addCommand("सेटिंग्स खोलो", "फ़ोन की Settings खोलें")
        addCommand("open [website] / वेबसाइट खोलो [नाम]", "वेबसाइट खोलें, उदाहरण: open youtube.com")

        addSection("फ़ोन की Settings")
        addCommand("open Wi-Fi / Wi-Fi खोलो", "Wi-Fi Settings खोलें")
        addCommand("open Bluetooth / Bluetooth खोलो", "Bluetooth Settings खोलें")
        addCommand("open display / brightness", "Display और brightness Settings खोलें")
        addCommand("open sound / volume", "Sound और volume Settings खोलें")
        addCommand("open battery", "Battery Settings खोलें")
        addCommand("open location", "Location Settings खोलें")
        addCommand("open accessibility", "Accessibility Settings खोलें")
        addCommand("open notifications", "App Notifications Settings खोलें")
        addCommand("open mobile data", "Mobile data से जुड़ी Settings खोलें")
        addCommand("open internet", "Internet और network Settings खोलें")
        addCommand("open airplane mode / flight mode", "Airplane mode Settings खोलें")
        addCommand("open hotspot", "Hotspot से जुड़ी Wireless Settings खोलें")
        addCommand("open apps", "Installed apps की Settings खोलें")
        addCommand("open security", "Security Settings खोलें")
        addCommand("open language", "फ़ोन की भाषा Settings खोलें")
        addCommand("open storage / open date and time / about phone", "संबंधित फ़ोन Settings खोलें")

        addSection("समय और फ़ोन की जानकारी")
        addCommand("time / time batao / samay batao / समय बताओ", "अभी का समय बोलकर सुनें")
        addCommand("battery / battery batao / बैटरी बताओ", "बैटरी प्रतिशत और charging स्थिति सुनें")
        addCommand("storage / storage batao / स्टोरेज बताओ", "कुल और खाली internal storage सुनें")

        addSection("स्क्रीन और Accessibility")
        addCommand("screen lock / screen lock karo / स्क्रीन लॉक करो", "फ़ोन की स्क्रीन लॉक करें")
        addCommand("screen read / स्क्रीन पढ़ो / स्क्रीन पर क्या है", "मौजूदा स्क्रीन का उपलब्ध टेक्स्ट सुनें")
        addCommand("screenshot / screenshot lo / स्क्रीनशॉट लो", "स्क्रीनशॉट लें")
        addCommand("copy / कॉपी करो", "Focused text कॉपी करने की कोशिश करें")
        addCommand("paste / पेस्ट करो", "Clipboard का टेक्स्ट Focused field में पेस्ट करें")
        addCommand("फोटो दिखाओ / Gallery खोलो", "Gallery या image picker खोलें")

        addSection("Internet और रोज़मर्रा के काम")
        addCommand("search [शब्द] / सर्च [शब्द] / इंटरनेट पर खोजो [शब्द]", "Internet search खोलें; इसके लिए Internet चाहिए")
        addCommand("translate [वाक्य] / अनुवाद [वाक्य]", "Google Translate में अनुवाद खोलें; इसके लिए Internet चाहिए")
        addCommand("alarm 7:30 / अलार्म 7:30", "अलार्म की पुष्टि वाली Clock स्क्रीन खोलें")
        addCommand("remind me [बात] / याद दिलाओ [बात]", "Reminder बनाने के लिए Calendar स्क्रीन खोलें")
        addCommand("navigate [जगह] / रास्ता बताओ [जगह]", "Maps में रास्ता खोलें; इसके लिए Internet और Location लग सकते हैं")
        addCommand("WhatsApp [संदेश]", "WhatsApp में संदेश तैयार करें; भेजने से पहले आप जाँचकर भेजें")
        addCommand("emergency / इमरजेंसी / आपातकाल", "112 Dialer खोलें; कॉल आप खुद करें")

        addSection("Assistant, Wake Word और Keyboard")
        addCommand("Hey Leesha / Leesha / Hey Leeza / Leeza", "Wake Word चालू होने पर Assistant जगाएँ")
        addCommand("wake word on / wake word चालू / हमेशा सुनो", "Wake Word listening चालू करें")
        addCommand("privacy mode / wake word off / सुनना बंद करो / Leesha बंद", "Wake Word listening बंद करें")
        addCommand("help mode / मदद / सहायता / कमांड बताओ", "यह पूरी कमांड सूची खोलें")
        addCommand("Voice Language / भाषा बदलो", "Assistant की Hindi और English voice language बदलें")
        addCommand("Voice Keyboard / Indian Voice Keyboard", "Keyboard सेटिंग खोलें; फिर उसे Enable और Select करना होगा")
        addCommand("Keyboard पर Hindi / English", "Voice Keyboard के भाषा बटन से typing language बदलें")

        addSection("ज़रूरी बातें")
        addCommand("Wake Word", "इसे पहले Assistant के Wake Word बटन से चालू करें। केवल Leesha या Hey Leesha जैसे wake words Assistant जगाते हैं; time या battery जैसे शब्द अपने-आप नहीं जगाते")
        addCommand("बिना Wake Word कमांड", "Floating button या supported Power shortcut से Assistant खोलें")
        addCommand("Offline इस्तेमाल", "समय, बैटरी, स्टोरेज और कुछ device commands offline चल सकते हैं। Search, Translate, Maps और WhatsApp जैसे काम Internet या संबंधित ऐप माँग सकते हैं")
        addCommand("Permissions", "Microphone, Camera और Accessibility जैसी अनुमतियाँ Android में आपसे माँगी जा सकती हैं। Screen read, lock, screenshot और copy/paste के लिए Accessibility सेवा चालू करनी होगी")
        addCommand("Voice Keyboard", "Indian Voice Keyboard को Android Settings में Enable और Select करें। Password fields में voice typing बंद रहती है")
        addCommand("Offline voice model", "Hindi/English offline recognition आपके फ़ोन के on-device speech engine और डाउनलोड किए गए language model पर निर्भर है")
        addCommand("Power button shortcut", "यह तभी काम करेगा जब Indian Assistant Default Digital Assistant हो और आपका फ़ोन उस shortcut को support करे")

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
            if (Build.VERSION.SDK_INT >= 28) {
                accessibilityPaneTitle = "Indian Assistant की पूरी कमांड सूची"
            }
            addView(content)
        }
        AlertDialog.Builder(this)
            .setTitle("कमांड लिस्ट — TalkBack से पढ़ें")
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
        recognizer?.destroy()
        recognizer = null
    }

    private fun runCommand(raw: String) {
        if (!isAssistantEnabled()) {
            showStatus("Assistant बंद है। पहले इसे चालू करें।")
            return
        }
        val command = raw.trim().lowercase(Locale.ROOT)
            .replace(Regex("[।,!?.]"), "")
            .replace(Regex("\\s+"), " ")
        if (command.isBlank()) {
            showStatus("पहले कमांड बोलें या लिखें।")
            return
        }
        if (listOf("wake word off", "wake word बंद", "wake word band", "privacy mode",
            "प्राइवेसी मोड", "माइक्रोफोन बंद", "माइक बंद", "listening बंद", "listening band",
            "सुनना बंद करो", "सुनना बंद", "leesha बंद", "leeza बंद", "लीजा बंद", "लीशा बंद")
            .any { command.contains(it) }) {
            stopWakeWordListening()
            showStatus("Privacy Mode चालू है। Wake word सुनना बंद कर दिया गया है।")
            return
        }
        if (listOf("wake word on", "wake word चालू", "wake word chalu", "wake word start",
            "wake word शुरू", "हे लीजा चालू", "लीजा चालू", "लीशा चालू",
            "always listen", "hamesha suno", "हमेशा सुनो")
            .any { command.contains(it) }) {
            startWakeWordService()
            return
        }
        if (command in listOf("help", "help mode", "मदद", "मदद करो", "सहायता", "कमांड बताओ")) {
            IndianAssistantExtraCommands.handle(this, "help mode")
            return
        }
        if (IndianAssistantExtraCommands.handle(this, command)) return

        val torchWords = listOf("टॉर्च", "फ्लैशलाइट", "फ्लैश लाइट", "torch", "flashlight")
        val saysTorch = torchWords.any { command.contains(it) }
        val saysOff = listOf("बंद", "ऑफ", "off", "band", "stop").any { command.contains(it) }
        val saysOn = listOf("चालू", "ऑन", "on", "chalu", "जला", "जलाओ").any { command.contains(it) }

        when {
            listOf("वापस", "पीछे जाओ", "बैक", "go back", "back").any { command.contains(it) } -> {
                showStatus("Assistant बंद कर रहा हूँ।")
                finish()
            }
            listOf("होम", "home", "घर").any { command.contains(it) } &&
                listOf("जाओ", "खोलो", "स्क्रीन", "जा", "home").any { command.contains(it) } -> {
                safeStart(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            saysTorch && saysOff -> setTorch(false)
            saysTorch && saysOn -> setTorch(true)
            saysTorch -> setTorch(!torchOn)
            (command.contains("कैमरा") || command.contains("camera")) &&
                listOf("खोल", "ओपन", "open", "चालू", "खोलो").any { command.contains(it) } ->
                safeStart(Intent(MediaStore.ACTION_IMAGE_CAPTURE))
            (command.contains("फोटो") || command.contains("photo") || command.contains("picture")) &&
                listOf("लो", "खींच", "ले", "लें", "खोल", "take", "click").any { command.contains(it) } -> {
                safeStart(Intent(MediaStore.ACTION_IMAGE_CAPTURE))
            }
            (command.contains("वीडियो") || command.contains("video")) &&
                listOf("रिकॉर्ड", "बनाओ", "शुरू", "record", "start", "खोल").any { command.contains(it) } ->
                safeStart(Intent(MediaStore.ACTION_VIDEO_CAPTURE))
            command.startsWith("call ") || command.startsWith("कॉल ") ||
                command.endsWith(" को कॉल लगाओ") || command.endsWith(" को कॉल करो") ||
                command.endsWith(" को फोन करो") || command.endsWith(" को फोन लगाओ") -> {
                val target = command.removePrefix("call ").removePrefix("कॉल ")
                    .removeSuffix(" को कॉल लगाओ").removeSuffix(" को कॉल करो")
                    .removeSuffix(" को फोन करो").removeSuffix(" को फोन लगाओ").trim()
                dialTarget(target)
            }
            command in listOf("settings", "setting", "सेटिंग", "सेटिंग्स", "फोन की सेटिंग खोलो", "सेटिंग खोलो") ->
                safeStart(Intent(Settings.ACTION_SETTINGS))
            else -> {
                val target = command
                    .removePrefix("मुझे ")
                    .removePrefix("मेरे लिए ")
                    .removePrefix("ऐप ")
                    .removePrefix("app ")
                    .removePrefix("खोलो ")
                    .removePrefix("खोल दो ")
                    .removePrefix("ओपन ")
                    .removePrefix("open ")
                    .removePrefix("launch ")
                    .removeSuffix(" खोलो")
                    .removeSuffix(" खोल दो")
                    .removeSuffix(" ओपन करो")
                    .removeSuffix(" open karo")
                    .removeSuffix(" खोलकर दिखाओ")
                    .trim()
                if (target.isBlank()) showStatus("कौन-सा ऐप या पेज खोलना है?")
                else openTarget(target)
            }
        }
    }

    private fun setTorch(enabled: Boolean) {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQUEST_CAMERA)
            showStatus("टॉर्च के लिए Camera permission दें, फिर कमांड दोबारा बोलें।")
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
        val matches = mutableListOf<String>()
        contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, null
        )?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numberIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext()) {
                val contactName = cursor.getString(nameIndex)
                val number = cursor.getString(numberIndex)
                if (contactName != null && number != null &&
                    contactName.contains(name, ignoreCase = true) && number !in matches) matches.add(number)
            }
        }
        when (matches.size) {
            0 -> showStatus("इस नाम का कोई contact नहीं मिला।")
            1 -> safeStart(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(matches[0])}")))
            else -> showStatus("इस नाम के कई contacts मिले। कृपया पूरा नाम बोलें।")
        }
    }

    private fun openTarget(target: String) {
        val settings = mapOf(
            "wifi" to Settings.ACTION_WIFI_SETTINGS,
            "wi-fi" to Settings.ACTION_WIFI_SETTINGS,
            "वाईफाई" to Settings.ACTION_WIFI_SETTINGS,
            "वाई फाई" to Settings.ACTION_WIFI_SETTINGS,
            "bluetooth" to Settings.ACTION_BLUETOOTH_SETTINGS,
            "ब्लूटूथ" to Settings.ACTION_BLUETOOTH_SETTINGS,
            "display" to Settings.ACTION_DISPLAY_SETTINGS,
            "डिस्प्ले" to Settings.ACTION_DISPLAY_SETTINGS,
            "brightness" to Settings.ACTION_DISPLAY_SETTINGS,
            "sound" to Settings.ACTION_SOUND_SETTINGS,
            "आवाज" to Settings.ACTION_SOUND_SETTINGS,
            "साउंड" to Settings.ACTION_SOUND_SETTINGS,
            "volume" to Settings.ACTION_SOUND_SETTINGS,
            "battery" to Settings.ACTION_BATTERY_SAVER_SETTINGS,
            "बैटरी" to Settings.ACTION_BATTERY_SAVER_SETTINGS,
            "location" to Settings.ACTION_LOCATION_SOURCE_SETTINGS,
            "लोकेशन" to Settings.ACTION_LOCATION_SOURCE_SETTINGS,
            "accessibility" to Settings.ACTION_ACCESSIBILITY_SETTINGS,
            "एक्सेसिबिलिटी" to Settings.ACTION_ACCESSIBILITY_SETTINGS,
            "notifications" to Settings.ACTION_APP_NOTIFICATION_SETTINGS,
            "date and time" to Settings.ACTION_DATE_SETTINGS,
            "about phone" to Settings.ACTION_DEVICE_INFO_SETTINGS,
            "storage" to Settings.ACTION_INTERNAL_STORAGE_SETTINGS,
            "developer options" to Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS,
            "assistant" to Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS,
            "mobile data" to Settings.ACTION_DATA_ROAMING_SETTINGS,
            "मोबाइल डेटा" to Settings.ACTION_DATA_ROAMING_SETTINGS,
            "internet" to Settings.ACTION_WIRELESS_SETTINGS,
            "इंटरनेट" to Settings.ACTION_WIRELESS_SETTINGS,
            "airplane mode" to Settings.ACTION_AIRPLANE_MODE_SETTINGS,
            "flight mode" to Settings.ACTION_AIRPLANE_MODE_SETTINGS,
            "एयरप्लेन मोड" to Settings.ACTION_AIRPLANE_MODE_SETTINGS,
            "hotspot" to Settings.ACTION_WIRELESS_SETTINGS,
            "हॉटस्पॉट" to Settings.ACTION_WIRELESS_SETTINGS,
            "apps" to Settings.ACTION_APPLICATION_SETTINGS,
            "ऐप्स" to Settings.ACTION_APPLICATION_SETTINGS,
            "security" to Settings.ACTION_SECURITY_SETTINGS,
            "सिक्योरिटी" to Settings.ACTION_SECURITY_SETTINGS,
            "language" to Settings.ACTION_LOCALE_SETTINGS,
            "भाषा" to Settings.ACTION_LOCALE_SETTINGS
        )
        settings[target]?.let { safeStart(Intent(it)); return }
        if (target.startsWith("http://") || target.startsWith("https://") ||
            target.matches(Regex("^[a-z0-9.-]+\\.(com|org|net|in|io)(/.*)?$"))) {
            val url = if (target.startsWith("http")) target else "https://$target"
            safeStart(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            return
        }
        if (target == "indian" || target == "indian app") {
            val launch = packageManager.getLaunchIntentForPackage(packageName)
            if (launch != null) { safeStart(launch); return }
        }
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(launcher, 0)
        val match = apps.firstOrNull {
            it.loadLabel(packageManager).toString().equals(target, true)
        } ?: apps.firstOrNull { it.loadLabel(packageManager).toString().contains(target, true) }
        val launch = match?.activityInfo?.packageName?.let(packageManager::getLaunchIntentForPackage)
        if (launch != null) safeStart(launch) else showStatus("मैंने सुना: $target। यह ऐप या कमांड नहीं मिली। कमांड लिस्ट देखें।")
    }

    private fun safeStart(intent: Intent) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            showStatus("कमांड पूरी की जा रही है।")
        } catch (_: Exception) {
            showStatus("यह काम इस फ़ोन पर उपलब्ध नहीं है।")
        }
    }

    private fun pauseWakeWordForCommand() {
        sendBroadcast(Intent(IndianWakeWordService.ACTION_PAUSE).setPackage(packageName))
    }

    private fun resumeWakeWordAfterCommand() {
        val enabled = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_WAKE_WORD, false)
        if (!enabled || !isAssistantEnabled()) return
        Handler(Looper.getMainLooper()).postDelayed({
            sendBroadcast(Intent(IndianWakeWordService.ACTION_RESUME).setPackage(packageName))
        }, 1200)
    }

    private fun toggleWakeWordListening() {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        if (prefs.getBoolean(KEY_WAKE_WORD, false)) {
            stopWakeWordListening()
            showStatus("Wake word listening बंद कर दिया गया।")
        } else startWakeWordService()
    }

    private fun startWakeWordService() {
        if (getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_WAKE_WORD, false)) {
            sendBroadcast(Intent(IndianWakeWordService.ACTION_RESUME).setPackage(packageName))
            showStatus("Wake word पहले से चालू है।")
            return
        }
        if (!isAssistantEnabled()) {
            showStatus("पहले Indian Assistant चालू करें।")
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_WAKE_AUDIO)
            return
        }
        if (Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            showStatus("इस फोन में offline wake word engine उपलब्ध नहीं है। Wake word शुरू नहीं किया गया।")
            return
        }
        try {
            val service = Intent(this, IndianWakeWordService::class.java)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(service) else startService(service)
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_WAKE_WORD, true).apply()
            showStatus("Wake word चालू है। Hey Leesha या Hey Leeza बोलें।")
        } catch (_: Exception) {
            showStatus("Wake word service शुरू नहीं हो सकी। Microphone permission और battery restrictions जाँचें।")
        }
    }

    private fun stopWakeWordListening() {
        stopService(Intent(this, IndianWakeWordService::class.java))
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_WAKE_WORD, false).apply()
    }

    private fun toggleFloatingButton() {
        if (!isAssistantEnabled()) {
            showStatus("फ़्लोटिंग बटन के लिए पहले Assistant चालू करें।")
            return
        }
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val enabled = prefs.getBoolean(KEY_FLOATING, false)
        if (enabled) {
            stopService(Intent(this, IndianAssistantFloatingService::class.java))
            prefs.edit().putBoolean(KEY_FLOATING, false).apply()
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
            stopWakeWordListening()
            prefs.edit().putBoolean(KEY_FLOATING, false).apply()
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
        try {
            val serviceIntent = Intent(this, IndianAssistantFloatingService::class.java)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(serviceIntent)
            else startService(serviceIntent)
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(KEY_FLOATING, true).apply()
            showStatus("Indian Assistant और floating button चालू हैं।")
        } catch (_: Exception) {
            showStatus("Assistant चालू है, लेकिन floating button शुरू नहीं हो सका।")
        }
    }

    private fun showStatus(message: String) {
        status.text = message
        status.contentDescription = message
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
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
            REQUEST_AUDIO -> if (granted) startVoiceCommand() else showStatus("Microphone permission नहीं मिली।")
            REQUEST_WAKE_AUDIO -> if (granted) startWakeWordService() else showStatus("Wake word के लिए Microphone permission नहीं मिली।")
            REQUEST_CAMERA -> if (granted) showStatus("अब torch command दोबारा बोलें।") else showStatus("Camera permission नहीं मिली।")
            REQUEST_CONTACTS -> {
                val name = pendingContact
                pendingContact = null
                if (granted && name != null) findContactAndDial(name)
                else showStatus("Contacts permission नहीं मिली।")
            }
        }
    }

    override fun onDestroy() {
        destroyRecognizer()
        resumeWakeWordAfterCommand()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_AUTO_VOICE = "indian.assistant.AUTO_VOICE"
        const val EXTRA_SET_ENABLED = "indian.assistant.SET_ENABLED"
        private const val PREFS = "indian_assistant"
        private const val KEY_ASSISTANT_ENABLED = "assistant_enabled"
        private const val KEY_FLOATING = "floating_enabled"
        private const val KEY_WAKE_WORD = "wake_word_enabled"
        private const val KEY_VOICE_LANGUAGE = "voice_language"
        private const val KEY_HINDI_PACK_READY = "hindi_offline_pack_ready"
        private const val REQUEST_AUDIO = 7101
        private const val REQUEST_CAMERA = 7102
        private const val REQUEST_CONTACTS = 7103
        private const val REQUEST_OVERLAY = 7104
        private const val REQUEST_WAKE_AUDIO = 7105
    }
}