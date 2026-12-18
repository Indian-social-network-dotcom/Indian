package indian.socialnetwork.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebSettings
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.onesignal.OneSignal
import org.json.JSONTokener
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var webView: WebView
    private var pendingWebPermissionRequest: PermissionRequest? = null
    private var pendingAndroidPermissions: Array<String> = emptyArray()
    private var pendingGeolocationCallback: GeolocationPermissions.Callback? = null
    private var pendingGeolocationOrigin: String? = null
    private val authSyncHandler = Handler(Looper.getMainLooper())
    private var lastOneSignalUid: String? = null
    private var voiceTypingRecognizer: SpeechRecognizer? = null
    private var voiceTypingActive = false
    private var pendingVoiceTypingLanguage = "hi-IN"

    private val oneSignalIdentitySync = object : Runnable {
        override fun run() {
            if (!::webView.isInitialized || isFinishing || isDestroyed) return

            webView.evaluateJavascript(
                "(typeof window.firebaseCurrentUid === 'string' ? window.firebaseCurrentUid : null)"
            ) { result ->
                val uid = try {
                    JSONTokener(result ?: "null").nextValue() as? String
                } catch (_: Exception) {
                    null
                }

                // null means the website auth module has not initialized yet.
                // An empty string means the website has confirmed the user is signed out.
                if (uid != null && uid != lastOneSignalUid) {
                    if (uid.isNotEmpty()) {
                        OneSignal.login("indian_firebase_$uid")
                        lastOneSignalUid = uid
                    } else {
                        if (lastOneSignalUid != null) OneSignal.logout()
                        lastOneSignalUid = null
                    }
                }

                if (!isFinishing && !isDestroyed) {
                    authSyncHandler.postDelayed(this, 1500)
                }
            }
        }
    }

    companion object {
        private const val REQUEST_WEB_MEDIA_PERMISSIONS = 4101
        private const val REQUEST_STARTUP_MEDIA_PERMISSIONS = 4103
        private const val REQUEST_WEB_GEOLOCATION_PERMISSION = 4104
        private const val REQUEST_NATIVE_VOICE_PERMISSION = 4105
        private const val INDIAN_HOST = "indian-social-network-dotcom.github.io"
        @Volatile private var pendingNotificationUrl: String? = null
        private var activeInstance: MainActivity? = null

        fun handleNotificationClick(url: String) {
            pendingNotificationUrl = url
            activeInstance?.let { activity ->
                activity.runOnUiThread { activity.consumePendingNotificationUrl() }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        activeInstance = this

        webView = WebView(this)
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest
            ): Boolean {
                val target = request.url
                val currentPage = view?.url?.let(Uri::parse)
                val trustedPage = request.isForMainFrame &&
                    currentPage?.let { it.scheme == "https" && it.host == INDIAN_HOST } == true

                if (target.scheme == "indianvoice") {
                    if (!trustedPage) return true
                    when (target.host) {
                        "start" -> startNativeVoiceTyping(target.getQueryParameter("lang") ?: "hi-IN")
                        "stop" -> stopNativeVoiceTyping()
                    }
                    return true
                }

                if (target.scheme != "indianassistant") return false
                if (!trustedPage) return true

                when (target.host) {
                    "sync" -> syncAssistantStateToPage()
                    "enable" -> launchAssistantPageAction(true)
                    "disable" -> launchAssistantPageAction(false)
                    "open" -> launchAssistantPageAction(null)
                }
                return true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                syncAssistantStateToPage()
                installNativeVoiceTypingBridge()
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    val origin: Uri = request.origin
                    if (origin.scheme != "https" || origin.host != INDIAN_HOST) {
                        request.deny()
                        return@runOnUiThread
                    }

                    val androidPermissions = mutableListOf<String>()
                    if (PermissionRequest.RESOURCE_VIDEO_CAPTURE in request.resources &&
                        checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
                    ) {
                        androidPermissions.add(Manifest.permission.CAMERA)
                    }
                    if (PermissionRequest.RESOURCE_AUDIO_CAPTURE in request.resources &&
                        checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
                    ) {
                        androidPermissions.add(Manifest.permission.RECORD_AUDIO)
                    }

                    if (androidPermissions.isEmpty()) {
                        val allowedResources = allowedWebResources(request)
                        if (allowedResources.isNotEmpty()) {
                            request.grant(allowedResources)
                        } else {
                            request.deny()
                        }
                    } else {
                        pendingWebPermissionRequest?.deny()
                        pendingWebPermissionRequest = request
                        pendingAndroidPermissions = androidPermissions.toTypedArray()
                        requestPermissions(
                            pendingAndroidPermissions,
                            REQUEST_WEB_MEDIA_PERMISSIONS
                        )
                    }
                }
            }

            override fun onPermissionRequestCanceled(request: PermissionRequest) {
                if (pendingWebPermissionRequest == request) {
                    pendingWebPermissionRequest = null
                    pendingAndroidPermissions = emptyArray()
                }
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String,
                callback: GeolocationPermissions.Callback
            ) {
                runOnUiThread {
                    val originUri = Uri.parse(origin)
                    if (originUri.scheme != "https" || originUri.host != INDIAN_HOST) {
                        callback.invoke(origin, false, false)
                        return@runOnUiThread
                    }

                    if (hasLocationPermission()) {
                        callback.invoke(origin, true, true)
                        return@runOnUiThread
                    }

                    pendingGeolocationCallback?.invoke(
                        pendingGeolocationOrigin ?: origin,
                        false,
                        false
                    )
                    pendingGeolocationCallback = callback
                    pendingGeolocationOrigin = origin
                    requestPermissions(
                        arrayOf(
                            Manifest.permission.ACCESS_COARSE_LOCATION,
                            Manifest.permission.ACCESS_FINE_LOCATION
                        ),
                        REQUEST_WEB_GEOLOCATION_PERMISSION
                    )
                }
            }
        }

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            setGeolocationEnabled(true)
            mediaPlaybackRequiresUserGesture = true
            userAgentString = "${WebSettings.getDefaultUserAgent(this@MainActivity)} IndianAndroidApp"
        }

        setContentView(webView)

        val notificationUrl = pendingNotificationUrl
        pendingNotificationUrl = null
        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState)
            if (notificationUrl != null && isTrustedNotificationUrl(notificationUrl)) webView.loadUrl(notificationUrl)
        } else {
            webView.loadUrl(
                notificationUrl?.takeIf { isTrustedNotificationUrl(it) }
                    ?: "https://indian-social-network-dotcom.github.io/Indian/"
            )
        }

        requestStartupMediaPermissionsIfNeeded()
        authSyncHandler.post(oneSignalIdentitySync)
    }

    private fun launchAssistantPageAction(enabled: Boolean?) {
        val launch = Intent(this, IndianAssistantActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (enabled != null) {
                putExtra(IndianAssistantActivity.EXTRA_SET_ENABLED, enabled)
            }
        }
        try {
            startActivity(launch)
        } catch (_: Exception) {
            // Keep the website usable if this app version does not include the assistant yet.
        }
    }

    private fun syncAssistantStateToPage() {
        if (!::webView.isInitialized || isFinishing || isDestroyed) return
        val currentPage = webView.url?.let(Uri::parse) ?: return
        if (currentPage.scheme != "https" || currentPage.host != INDIAN_HOST) return
        val prefs = getSharedPreferences("indian_assistant", MODE_PRIVATE)
        val enabled = prefs.getBoolean("assistant_enabled", false)
        val floating = prefs.getBoolean("floating_enabled", false)
        webView.evaluateJavascript(
            "if (typeof window.indianAssistantNativeState === 'function') " +
                "window.indianAssistantNativeState($enabled, $floating);",
            null
        )
    }

    override fun onResume() {
        super.onResume()
        syncAssistantStateToPage()
        consumePendingNotificationUrl()
    }

    private fun isTrustedNotificationUrl(url: String): Boolean {
        val uri = Uri.parse(url)
        return uri.scheme == "https" && uri.host == INDIAN_HOST &&
            (uri.path == "/Indian" || uri.path == "/Indian/")
    }

    private fun consumePendingNotificationUrl() {
        val target = pendingNotificationUrl ?: return
        if (!isTrustedNotificationUrl(target)) {
            pendingNotificationUrl = null
            return
        }
        pendingNotificationUrl = null
        if (::webView.isInitialized && !isFinishing && !isDestroyed) webView.loadUrl(target)
    }

    private fun hasLocationPermission(): Boolean {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestStartupMediaPermissionsIfNeeded() {
        val missingPermissions = arrayOf(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO
        ).filter { permission ->
            checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED
        }.toTypedArray()

        if (missingPermissions.isNotEmpty()) {
            requestPermissions(
                missingPermissions,
                REQUEST_STARTUP_MEDIA_PERMISSIONS
            )
        } else {
            requestNotificationPermissionIfNeeded()
        }
    }

    private fun allowedWebResources(request: PermissionRequest): Array<String> {
        return request.resources.filter { resource ->
            when (resource) {
                PermissionRequest.RESOURCE_VIDEO_CAPTURE ->
                    checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                PermissionRequest.RESOURCE_AUDIO_CAPTURE ->
                    checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                else -> false
            }
        }.toTypedArray()
    }

    private fun requestNotificationPermissionIfNeeded() {
        // Use OneSignal's own permission flow so its subscription state stays in sync
        // with Android's POST_NOTIFICATIONS permission.
        CoroutineScope(Dispatchers.Main).launch {
            try {
                OneSignal.Notifications.requestPermission(false)
            } catch (error: Exception) {
                android.util.Log.w("IndianNotifications", "OneSignal permission request could not start", error)
            }
        }
    }

    private fun installNativeVoiceTypingBridge() {
        if (!::webView.isInitialized || isFinishing || isDestroyed) return
        val currentPage = webView.url?.let(Uri::parse) ?: return
        if (currentPage.scheme != "https" || currentPage.host != INDIAN_HOST) return
        val script = """
            (function(){
              if (window.__indianNativeVoiceBridgeInstalled) return;
              window.__indianNativeVoiceBridgeInstalled = true;
              window.__indianNativeVoiceTypingResult = function(text, error, message) {
                var field = document.body.classList.contains('indian-chat-group')
                  ? document.getElementById('indianUnifiedGroupText')
                  : document.getElementById('messageText');
                var button = document.getElementById('indianChatVoiceTypingButton');
                var status = document.getElementById('messageDraftStatus');
                if (message && status) status.textContent = message;
                if (message && message.indexOf('Voice typing stopped') >= 0) {
                  window.__indianNativeVoiceTypingActive = false;
                }
                if (error) {
                  window.__indianNativeVoiceTypingActive = false;
                  if (status) status.textContent = error;
                }
                if (text && field) {
                  var start = typeof field.selectionStart === 'number' ? field.selectionStart : field.value.length;
                  var end = typeof field.selectionEnd === 'number' ? field.selectionEnd : field.value.length;
                  var prefix = field.value.slice(0, start);
                  var suffix = field.value.slice(end);
                  var spacer = prefix && !/\s$/.test(prefix) ? ' ' : '';
                  field.value = prefix + spacer + text + suffix;
                  var position = (prefix + spacer + text).length;
                  try { field.setSelectionRange(position, position); } catch (e) {}
                  field.dispatchEvent(new Event('input', {bubbles:true}));
                  field.focus();
                  if (typeof window.indianUpdateChatSendVisibility === 'function') window.indianUpdateChatSendVisibility();
                }
                if (!window.__indianNativeVoiceTypingActive || error) {
                  window.__indianNativeVoiceTypingActive = false;
                  if (button) {
                    button.textContent = '🎙';
                    button.setAttribute('aria-pressed', 'false');
                    button.setAttribute('aria-label', 'Start voice typing');
                  }
                }
              };
              window.indianStartChatVoiceTyping = function() {
                var button = document.getElementById('indianChatVoiceTypingButton');
                var status = document.getElementById('messageDraftStatus');
                var language = document.getElementById('indianChatVoiceTypingLanguage');
                var field = document.body.classList.contains('indian-chat-group')
                  ? document.getElementById('indianUnifiedGroupText')
                  : document.getElementById('messageText');
                if (!field) return;
                if (window.__indianNativeVoiceTypingActive) {
                  window.__indianNativeVoiceTypingActive = false;
                  if (button) { button.textContent = '🎙'; button.setAttribute('aria-pressed', 'false'); }
                  if (status) status.textContent = 'Voice typing stopped.';
                  window.location.href = 'indianvoice://stop';
                  return;
                }
                var lang = language && language.value ? language.value : 'hi-IN';
                window.__indianNativeVoiceTypingActive = true;
                if (button) { button.textContent = '■'; button.setAttribute('aria-pressed', 'true'); button.setAttribute('aria-label', 'Stop voice typing'); }
                if (status) status.textContent = 'Microphone starting. Please speak after the phone begins listening.';
                window.location.href = 'indianvoice://start?lang=' + encodeURIComponent(lang);
              };
              document.addEventListener('click', function(event) {
                var target = event.target;
                var button = target && target.closest ? target.closest('#indianChatVoiceTypingButton') : null;
                if (!button) return;
                event.preventDefault();
                event.stopImmediatePropagation();
                window.indianStartChatVoiceTyping();
              }, true);
            })();
        """.trimIndent()
        webView.evaluateJavascript(script, null)
    }

    private fun startNativeVoiceTyping(language: String) {
        pendingVoiceTypingLanguage = when (language) {
            "en-IN", "ur-IN" -> language
            else -> "hi-IN"
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_NATIVE_VOICE_PERMISSION)
            return
        }
        startNativeVoiceTypingWithPermission()
    }

    private fun startNativeVoiceTypingWithPermission() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            voiceTypingActive = false
            notifyNativeVoiceTyping("", "This phone does not have a speech recognition service available.", "")
            return
        }
        try {
            releaseVoiceTypingRecognizer()
            voiceTypingActive = true
            val recognizer = SpeechRecognizer.createSpeechRecognizer(this)
            voiceTypingRecognizer = recognizer
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    notifyNativeVoiceTyping("", "", "Listening. Speak now.")
                }
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() {
                    notifyNativeVoiceTyping("", "", "Recognizing your speech...")
                }
                override fun onError(error: Int) {
                    if (!voiceTypingActive) {
                        releaseVoiceTypingRecognizer()
                        return
                    }
                    voiceTypingActive = false
                    val message = when (error) {
                        SpeechRecognizer.ERROR_NETWORK,
                        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition needs an internet connection. Check your connection and try again."
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech was recognized. Tap the microphone and speak clearly."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is missing. Allow microphone access in Android App Settings."
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognition is busy. Wait a moment and try again."
                        SpeechRecognizer.ERROR_AUDIO -> "There was a microphone audio problem. Check the microphone and try again."
                        else -> "Voice typing could not recognize speech. Please try again. Error: $error"
                    }
                    notifyNativeVoiceTyping("", message, "")
                    releaseVoiceTypingRecognizer()
                }
                override fun onResults(results: Bundle?) {
                    if (!voiceTypingActive) {
                        releaseVoiceTypingRecognizer()
                        return
                    }
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull().orEmpty()
                    if (spoken.isNotBlank()) {
                        notifyNativeVoiceTyping(spoken, "", "Voice text added.")
                    } else {
                        notifyNativeVoiceTyping("", "No speech was recognized. Tap the microphone and try again.", "")
                    }
                    voiceTypingActive = false
                    notifyNativeVoiceTyping("", "", "Voice typing stopped. Tap the microphone to speak again.")
                    releaseVoiceTypingRecognizer()
                }
                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, pendingVoiceTypingLanguage)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, pendingVoiceTypingLanguage)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            recognizer.startListening(intent)
        } catch (error: Exception) {
            voiceTypingActive = false
            notifyNativeVoiceTyping("", "Voice typing could not start. Check microphone permission and speech services.", "")
            releaseVoiceTypingRecognizer()
        }
    }

    private fun stopNativeVoiceTyping() {
        voiceTypingActive = false
        try {
            voiceTypingRecognizer?.stopListening()
        } catch (_: Exception) {
            releaseVoiceTypingRecognizer()
        }
        notifyNativeVoiceTyping("", "", "Voice typing stopped.")
    }

    private fun notifyNativeVoiceTyping(text: String, error: String, message: String) {
        if (!::webView.isInitialized || isFinishing || isDestroyed) return
        val script = "window.indianNativeVoiceTypingResult && window.indianNativeVoiceTypingResult(" +
            JSONObject.quote(text) + "," + JSONObject.quote(error) + "," + JSONObject.quote(message) + ");"
        webView.post { webView.evaluateJavascript(script, null) }
    }

    private fun releaseVoiceTypingRecognizer() {
        try { voiceTypingRecognizer?.cancel() } catch (_: Exception) { }
        try { voiceTypingRecognizer?.destroy() } catch (_: Exception) { }
        voiceTypingRecognizer = null
    }

    @Deprecated("Deprecated in Android 6.0; kept for compatibility with the app's Activity base class")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)

        if (requestCode == REQUEST_NATIVE_VOICE_PERMISSION) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startNativeVoiceTypingWithPermission()
            } else {
                voiceTypingActive = false
                notifyNativeVoiceTyping("", "Microphone permission was denied. Allow Microphone permission in Android App Settings.", "")
            }
            return
        }

        if (requestCode == REQUEST_WEB_GEOLOCATION_PERMISSION) {
            val callback = pendingGeolocationCallback
            val origin = pendingGeolocationOrigin
            pendingGeolocationCallback = null
            pendingGeolocationOrigin = null
            if (callback != null && origin != null) {
                val allowed = hasLocationPermission()
                callback.invoke(origin, allowed, allowed)
            }
            return
        }

        if (requestCode == REQUEST_STARTUP_MEDIA_PERMISSIONS) {
            requestNotificationPermissionIfNeeded()
            return
        }

        if (requestCode == REQUEST_WEB_MEDIA_PERMISSIONS) {
            val request = pendingWebPermissionRequest
            val requestedAndroidPermissions = pendingAndroidPermissions
            pendingWebPermissionRequest = null
            pendingAndroidPermissions = emptyArray()

            if (request == null) return

            val allGranted = requestedAndroidPermissions.isNotEmpty() &&
                requestedAndroidPermissions.all {
                    checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
                }

            if (!allGranted) {
                request.deny()
                return
            }

            val allowedResources = allowedWebResources(request)

            if (allowedResources.isNotEmpty()) {
                request.grant(allowedResources)
            } else {
                request.deny()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        webView.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        authSyncHandler.removeCallbacks(oneSignalIdentitySync)
        voiceTypingActive = false
        releaseVoiceTypingRecognizer()
        pendingWebPermissionRequest?.deny()
        pendingWebPermissionRequest = null
        pendingGeolocationCallback?.let { callback ->
            pendingGeolocationOrigin?.let { origin -> callback.invoke(origin, false, false) }
        }
        pendingGeolocationCallback = null
        pendingGeolocationOrigin = null
        if (activeInstance === this) activeInstance = null
        if (::webView.isInitialized) {
            webView.destroy()
        }
        super.onDestroy()
    }
}
