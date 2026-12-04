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
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.ViewGroup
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
            runCommand(commandInput.text.toString())
        })
        root.addView(actionButton("Assistant चालू करें") { setAssistantEnabled(true) })
        root.addView(actionButton("Assistant बंद करें") { setAssistantEnabled(false) })
        root.addView(actionButton("बोलकर कमांड दें") { startVoiceCommand() })
        root.addView(actionButton("कमांड लिस्ट — क्या बोलें?") { showCommandList() })
        hindiPackButton = actionButton("हिंदी Offline Voice Pack डाउनलोड करें") { downloadHindiPack() }
        hindiPackButton.visibility = android.view.View.GONE
        root.addView(hindiPackButton)
        root.addView(actionButton("फ़्लोटिंग बटन चालू / बंद") { toggleFloatingButton() })
        root.addView(actionButton("Default Assistant सेटिंग्स") {
            safeStart(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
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

    private fun hindiRecognizerIntent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "hi-IN")
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
    }

    private fun startVoiceCommand() {
        if (!isAssistantEnabled()) {
            showStatus("Assistant बंद है। पहले इसे चालू करें।")
            return
        }
        hindiPackButton.visibility = android.view.View.GONE
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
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
                    override fun onReadyForSpeech(params: Bundle?) = showStatus("सुन रहा हूँ... हिंदी में कमांड बोलें।")
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = showStatus("आपकी आवाज़ समझ रहा हूँ...")
                    override fun onError(error: Int) {
                        destroyRecognizer()
                        if (error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                            error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED) {
                            showStatus("हिंदी Offline Voice Pack इस फ़ोन में उपलब्ध नहीं है। अब डाउनलोड का विकल्प दिखाया गया है।")
                            hindiPackButton.visibility = android.view.View.VISIBLE
                            hindiPackButton.isEnabled = true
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
                        } else showStatus("कोई कमांड नहीं मिली।")
                    }
                    override fun onPartialResults(partialResults: Bundle?) = Unit
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
                speech.startListening(hindiRecognizerIntent())
            }
        } catch (_: Exception) {
            destroyRecognizer()
            showStatus("Offline voice recognition शुरू नहीं हो सका। कृपया दोबारा कोशिश करें।")
            hindiPackButton.visibility = android.view.View.GONE
        }
    }

    private fun showCommandList() {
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

            ध्यान दें:
            • Contact का नाम बोलने पर नंबर केवल Dialer में खुलेगा; कॉल अपने-आप नहीं लगेगी।
            • ऐप का नाम फ़ोन में installed होना चाहिए।
            • कमांड साफ़ और धीरे बोलें। Hindi recognition के लिए Hindi offline model उपलब्ध होना ज़रूरी है।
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
        if (command.isBlank()) {
            showStatus("पहले कमांड बोलें या लिखें।")
            return
        }
        when {
            command in listOf("go back", "back", "वापस जाओ", "पीछे जाओ", "बैक करो") -> {
                showStatus("Assistant बंद कर रहा हूँ।")
                finish()
            }
            command in listOf("go home", "go to home", "home screen", "होम पर जाओ", "होम स्क्रीन") -> {
                safeStart(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            command in listOf("torch on", "flashlight on", "टॉर्च ऑन", "टॉर्च चालू करो") -> setTorch(true)
            command in listOf("torch off", "flashlight off", "टॉर्च ऑफ", "टॉर्च बंद करो") -> setTorch(false)
            command in listOf("torch", "flashlight", "टॉर्च") -> setTorch(!torchOn)
            command.contains("take picture") || command.contains("take photo") ||
                command.contains("फोटो लो") || command.contains("फोटो खींचो") ->
                safeStart(Intent(MediaStore.ACTION_IMAGE_CAPTURE))
            command.contains("record video") || command.contains("वीडियो रिकॉर्ड") ||
                command.contains("वीडियो बनाओ") -> safeStart(Intent(MediaStore.ACTION_VIDEO_CAPTURE))
            command.startsWith("call ") || command.startsWith("कॉल ") ||
                command.endsWith(" को कॉल लगाओ") || command.endsWith(" को कॉल करो") -> {
                val target = command.removePrefix("call ").removePrefix("कॉल ")
                    .removeSuffix(" को कॉल लगाओ").removeSuffix(" को कॉल करो").trim()
                dialTarget(target)
            }
            command.startsWith("open ") || command.startsWith("launch ") ||
                command.startsWith("ओपन ") || command.startsWith("खोलो ") -> {
                val target = command.removePrefix("open ").removePrefix("launch ")
                    .removePrefix("ओपन ").removePrefix("खोलो ").trim()
                openTarget(target)
            }
            command in listOf("settings", "setting", "सेटिंग", "सेटिंग्स") ->
                safeStart(Intent(Settings.ACTION_SETTINGS))
            else -> openTarget(command)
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
        val cleanTarget = target.trim().lowercase(Locale.ROOT)
            .replace(Regex("[।,!?.]"), "")
            .replace(Regex("\\s+"), " ")
        val settings = mapOf(
            "wifi" to Settings.ACTION_WIFI_SETTINGS,
            "wi-fi" to Settings.ACTION_WIFI_SETTINGS,
            "bluetooth" to Settings.ACTION_BLUETOOTH_SETTINGS,
            "display" to Settings.ACTION_DISPLAY_SETTINGS,
            "brightness" to Settings.ACTION_DISPLAY_SETTINGS,
            "sound" to Settings.ACTION_SOUND_SETTINGS,
            "volume" to Settings.ACTION_SOUND_SETTINGS,
            "battery" to Settings.ACTION_BATTERY_SAVER_SETTINGS,
            "location" to Settings.ACTION_LOCATION_SOURCE_SETTINGS,
            "accessibility" to Settings.ACTION_ACCESSIBILITY_SETTINGS,
            "notifications" to Settings.ACTION_APP_NOTIFICATION_SETTINGS,
            "date and time" to Settings.ACTION_DATE_SETTINGS,
            "about phone" to Settings.ACTION_DEVICE_INFO_SETTINGS,
            "storage" to Settings.ACTION_INTERNAL_STORAGE_SETTINGS,
            "developer options" to Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS,
            "assistant" to Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS
        )
        settings[cleanTarget]?.let { safeStart(Intent(it)); return }

        // Resolve common spoken names directly; Hindi recognition may return either script.
        val appAliases = mapOf(
            "youtube" to listOf("com.google.android.youtube"),
            "you tube" to listOf("com.google.android.youtube"),
            "यूट्यूब" to listOf("com.google.android.youtube"),
            "यू ट्यूब" to listOf("com.google.android.youtube")
        )
        val packageCandidates = appAliases[cleanTarget].orEmpty()
        for (appPackage in packageCandidates) {
            val launch = packageManager.getLaunchIntentForPackage(appPackage)
            if (launch != null) {
                safeStart(launch)
                return
            }
        }

        // If YouTube is not installed, still honor the spoken command by opening its website.
        if (cleanTarget in listOf("youtube", "you tube", "यूट्यूब", "यू ट्यूब")) {
            safeStart(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com")))
            return
        }

        if (cleanTarget.startsWith("http://") || cleanTarget.startsWith("https://") ||
            cleanTarget.matches(Regex("^[a-z0-9.-]+\\\\.(com|org|net|in|io)(/.*)?$"))) {
            val url = if (cleanTarget.startsWith("http")) cleanTarget else "https://$cleanTarget"
            safeStart(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            return
        }
        if (cleanTarget == "indian" || cleanTarget == "indian app") {
            val launch = packageManager.getLaunchIntentForPackage(packageName)
            if (launch != null) { safeStart(launch); return }
        }

        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(launcher, 0)
        fun comparable(value: String) = value.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9\\\\u0900-\\\\u097f]"), "")
        val wanted = comparable(cleanTarget)
        val match = apps.firstOrNull {
            comparable(it.loadLabel(packageManager).toString()) == wanted
        } ?: apps.firstOrNull {
            val label = comparable(it.loadLabel(packageManager).toString())
            label.isNotBlank() && (label.contains(wanted) || wanted.contains(label))
        }
        val launch = match?.activityInfo?.packageName?.let(packageManager::getLaunchIntentForPackage)
        if (launch != null) safeStart(launch)
        else showStatus("मैंने सुना: $target। यह ऐप या कमांड नहीं मिली। कमांड लिस्ट देखें।")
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
        super.onDestroy()
    }

    companion object {
        const val EXTRA_AUTO_VOICE = "indian.assistant.AUTO_VOICE"
        const val EXTRA_SET_ENABLED = "indian.assistant.SET_ENABLED"
        private const val PREFS = "indian_assistant"
        private const val KEY_ASSISTANT_ENABLED = "assistant_enabled"
        private const val KEY_FLOATING = "floating_enabled"
        private const val KEY_HINDI_PACK_READY = "hindi_offline_pack_ready"
        private const val REQUEST_AUDIO = 7101
        private const val REQUEST_CAMERA = 7102
        private const val REQUEST_CONTACTS = 7103
        private const val REQUEST_OVERLAY = 7104
    }
}
