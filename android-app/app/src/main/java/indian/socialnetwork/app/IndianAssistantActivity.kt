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
        val commands = """
            1. वापस जाओ — पिछली स्क्रीन पर जाएँ
            2. होम पर जाओ — फ़ोन की Home स्क्रीन खोलें
            3. टॉर्च चालू करो — फ़्लैशलाइट चालू करें
            4. टॉर्च बंद करो — फ़्लैशलाइट बंद करें
            5. टॉर्च — टॉर्च की स्थिति बदलें
            6. फोटो लो या फोटो खींचो — कैमरा खोलें
            7. वीडियो रिकॉर्ड करो — वीडियो कैमरा खोलें
            8. कॉल [नाम] — Contact का नंबर Dialer में खोलें
            9. [नाम] को कॉल करो — Contact का नंबर Dialer में खोलें
            10. खोलो [ऐप का नाम] — installed ऐप खोलें
            11. ओपन [ऐप का नाम] — installed ऐप खोलें
            12. सेटिंग्स — फ़ोन की Settings खोलें
            13. open Wi-Fi — Wi-Fi Settings खोलें
            14. open Bluetooth — Bluetooth Settings खोलें
            15. open display — Display Settings खोलें
            16. open sound — Sound Settings खोलें
            17. open battery — Battery Settings खोलें
            18. open location — Location Settings खोलें
            19. open accessibility — Accessibility Settings खोलें
            20. open notifications — App Notifications Settings खोलें
            21. open [website] — वेबसाइट खोलें, जैसे open youtube.com
            22. Hey Leesha / Leesha / Hey Leeza / Leeza — Assistant जगाएँ
            23. time / time batao / samay batao / समय — समय बोलकर सुनें
            24. battery / battery batao / बैटरी — बैटरी और charging status सुनें
            25. storage / storage batao / स्टोरेज — खाली storage सुनें
            26. screen lock / screen lock karo / स्क्रीन लॉक करो — स्क्रीन लॉक करें
            27. screen read / स्क्रीन पढ़ो / स्क्रीन पर क्या है — टेक्स्ट सुनें
            28. screenshot / screenshot lo / स्क्रीनशॉट लो — स्क्रीनशॉट लें
                (इन तीनों के लिए Accessibility अनुमति चाहिए)
            29. फोटो दिखाओ — Gallery खोलें
            30. search [शब्द] — Internet पर खोजें
            31. translate [वाक्य] — Google Translate खोलें
            32. alarm 7:30 — अलार्म सेट करने की स्क्रीन खोलें
            33. remind me [बात] — Reminder/Calendar स्क्रीन खोलें
            34. navigate [जगह] — Maps में रास्ता खोलें
            35. WhatsApp [संदेश] — संदेश तैयार करें; भेजने से पहले खुद जाँचें
            36. copy / paste — चुना हुआ टेक्स्ट कॉपी या पेस्ट करें
            37. emergency — 112 डायलर खोलें; कॉल आप खुद करें
            38. privacy mode / wake word off / सुनना बंद करो — Wake word सुनना बंद करें
            39. help mode — कमांड लिस्ट और सहायता सुनें
            40. Voice Language — Hindi / English बदलें
            41. Voice Keyboard — अलग keyboard में Hindi / English बोलकर टाइप करें

            ध्यान दें:
            • Wake word चालू करने के लिए Assistant में Wake Word बटन दबाएँ।
            • Wake word चालू रहने पर केवल Hey Leesha, Leesha, Hey Leeza या Leeza बोलने से Assistant खुलेगा।
            • केवल time या battery बोलने से Wake word नहीं जागेगा; पहले Floating button या supported Power shortcut दबाएँ।
            • Wake word बंद होने पर सीधी कमांड के लिए Floating या supported Power button shortcut इस्तेमाल करें।
            • Voice Keyboard सेटिंग में Indian Voice Keyboard को Enable और Select करना होगा।
            • Keyboard पर भाषा बटन से Hindi और English बदलें; Hinglish का परिणाम फोन के speech model पर निर्भर है।
            • Power button shortcut तभी चलेगा जब Android में Indian Assistant को Default Digital Assistant चुना जाए और फोन उसे support करे।
            • Screen lock, screenshot, copy/paste और screen reading के लिए Accessibility अनुमति अलग से देनी होगी।
            • WhatsApp संदेश अपने-आप नहीं भेजा जाएगा; भेजने से पहले आप जाँचेंगे।
            • ऐप का नाम फ़ोन में installed होना चाहिए। Hindi/English offline recognition फोन के speech engine पर निर्भर है।
        """.trimIndent()
        AlertDialog.Builder(this)
            .setTitle("कमांड लिस्ट — क्या बोलें?")
            .setMessage(commands)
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