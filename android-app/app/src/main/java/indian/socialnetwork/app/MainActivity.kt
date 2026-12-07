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
    private var pendingAssistantSection: String? = null
    private var pendingAssistantChatName: String? = null
    private var pendingAssistantChatMessage: String? = null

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
                if (uid != null) {
                    getSharedPreferences("indian_assistant", MODE_PRIVATE).edit()
                        .putString("assistant_user_uid", uid).apply()
                }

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
        private const val REQUEST_NOTIFICATION_PERMISSION = 4102
        private const val REQUEST_WEB_GEOLOCATION_PERMISSION = 4104
        private const val INDIAN_HOST = "indian-social-network-dotcom.github.io"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        webView = WebView(this)
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest
            ): Boolean {
                val target = request.url
                if (target.scheme != "indianassistant") return false

                val currentPage = view?.url?.let(Uri::parse)
                val trustedPage = request.isForMainFrame &&
                    currentPage?.let { it.scheme == "https" && it.host == INDIAN_HOST } == true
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
                applyPendingAssistantNavigation()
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

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState)
        } else {
            webView.loadUrl("https://indian-social-network-dotcom.github.io/Indian/")
        }

        requestNotificationPermissionIfNeeded()
        authSyncHandler.post(oneSignalIdentitySync)
        captureAssistantNavigation(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureAssistantNavigation(intent)
    }

    private fun captureAssistantNavigation(incoming: Intent?) {
        if (incoming?.getBooleanExtra(IndianAssistantActivity.EXTRA_GO_BACK, false) == true) {
            if (::webView.isInitialized) {
                if (webView.canGoBack()) webView.goBack()
                else webView.evaluateJavascript("window.history.back();", null)
            }
            return
        }
        if (incoming == null || !incoming.hasExtra(IndianAssistantActivity.EXTRA_OPEN_SECTION)) return
        pendingAssistantSection = incoming.getStringExtra(IndianAssistantActivity.EXTRA_OPEN_SECTION)
        pendingAssistantChatName = incoming.getStringExtra(IndianAssistantActivity.EXTRA_CHAT_NAME)
        pendingAssistantChatMessage = incoming.getStringExtra(IndianAssistantActivity.EXTRA_CHAT_MESSAGE)
        if (::webView.isInitialized && !webView.url.isNullOrBlank()) applyPendingAssistantNavigation()
    }

    private fun applyPendingAssistantNavigation() {
        val section = pendingAssistantSection ?: return
        if (!::webView.isInitialized || webView.url.isNullOrBlank()) return
        val currentUri = Uri.parse(webView.url)
        if (currentUri.host != INDIAN_HOST || currentUri.path.orEmpty().endsWith("/games.html")) {
            webView.loadUrl("https://indian-social-network-dotcom.github.io/Indian/")
            return
        }
        val chatName = pendingAssistantChatName
        val chatMessage = pendingAssistantChatMessage
        pendingAssistantSection = null
        pendingAssistantChatName = null
        pendingAssistantChatMessage = null

        if (chatName != null) {
            val nameJson = JSONObject.quote(chatName)
            val messageJson = JSONObject.quote(chatMessage ?: "")
            val script = """
                (function() {
                  if (typeof window.openMessages === 'function') window.openMessages();
                  var wanted = $nameJson;
                  var message = $messageJson;
                  function norm(v) {
                    var consonants = {
                      'क':'k','ख':'kh','ग':'g','घ':'gh','ङ':'n','च':'ch','छ':'chh','ज':'j','झ':'jh','ञ':'n',
                      'ट':'t','ठ':'th','ड':'d','ढ':'dh','ण':'n','त':'t','थ':'th','द':'d','ध':'dh','न':'n',
                      'प':'p','फ':'ph','ब':'b','भ':'bh','म':'m','य':'y','र':'r','ल':'l','व':'v',
                      'श':'sh','ष':'sh','स':'s','ह':'h','ळ':'l'
                    };
                    var vowels = {'अ':'a','आ':'a','इ':'i','ई':'i','उ':'u','ऊ':'u','ऋ':'ri','ए':'e','ऐ':'e','ओ':'o','औ':'o'};
                    var matras = {'ा':'a','ि':'i','ी':'i','ु':'u','ू':'u','ृ':'ri','े':'e','ै':'e','ो':'o','ौ':'o','ं':'n','ः':'h'};
                    var chars = Array.from(String(v || '').toLocaleLowerCase());
                    var out = '';
                    var trailingInherentA = false;
                    for (var i = 0; i < chars.length; i++) {
                      var ch = chars[i];
                      if (Object.prototype.hasOwnProperty.call(consonants, ch)) {
                        out += consonants[ch];
                        var next = chars[i + 1];
                        if (next && Object.prototype.hasOwnProperty.call(matras, next)) {
                          out += matras[next]; i++; trailingInherentA = false;
                        } else if (next === '्') {
                          i++; trailingInherentA = false;
                        } else {
                          out += 'a'; trailingInherentA = true;
                        }
                      } else if (Object.prototype.hasOwnProperty.call(vowels, ch)) {
                        out += vowels[ch]; trailingInherentA = false;
                      } else if (Object.prototype.hasOwnProperty.call(matras, ch)) {
                        out += matras[ch]; trailingInherentA = false;
                      } else if (ch === '़' || ch === '्') {
                        trailingInherentA = false;
                      } else if (/^[a-z0-9]$/.test(ch)) {
                        out += ch; trailingInherentA = false;
                      }
                    }
                    if (trailingInherentA && out.length) out = out.slice(0, -1);
                    return out.replace(/[^a-z0-9]/g, '');
                  }
                  function tryOpenChat(attempt) {
                    if (Array.isArray(window.indianFirebasePublicProfiles) &&
                        typeof window.addFirebasePeopleToIndian === 'function') {
                      window.addFirebasePeopleToIndian(window.indianFirebasePublicProfiles);
                    }
                    var people = (typeof peopleData !== 'undefined' && Array.isArray(peopleData))
                      ? peopleData.filter(function(p) { return !!p.firebaseUid; }) : [];
                    var key = norm(wanted);
                    function editDistance(a, b) {
                      var row = Array.from({length: b.length + 1}, function(_, i) { return i; });
                      for (var i = 0; i < a.length; i++) {
                        var next = [i + 1];
                        for (var j = 0; j < b.length; j++) {
                          next[j + 1] = Math.min(next[j] + 1, row[j + 1] + 1,
                            row[j] + (a[i] === b[j] ? 0 : 1));
                        }
                        row = next;
                      }
                      return row[b.length];
                    }
                    function closeName(a, b) {
                      if (!a || !b || Math.min(a.length, b.length) < 4 ||
                          Math.abs(a.length - b.length) > 2) return false;
                      return 1 - editDistance(a, b) / Math.max(a.length, b.length) >= 0.78;
                    }
                    var exact = people.filter(function(p) { return norm(p.name) === key; });
                    var matches = exact.length ? exact : people.filter(function(p) {
                      var n = norm(p.name);
                      return n && (n.indexOf(key) === 0 || key.indexOf(n) === 0 || closeName(n, key));
                    });
                    if (matches.length === 1 && typeof window.openConversation === 'function') {
                      window.openConversation(matches[0].id);
                      window.setTimeout(function() {
                        var box = document.getElementById('messageText');
                        if (box && message) {
                          box.value = message;
                          box.dispatchEvent(new Event('input', {bubbles:true}));
                          box.focus();
                        }
                      }, 350);
                      return;
                    }
                    if (matches.length > 1 || attempt >= 8) {
                      var search = document.getElementById('messageUserSearch');
                      if (search) {
                        search.value = wanted;
                        if (typeof window.searchRegisteredUsersForMessages === 'function') {
                          window.searchRegisteredUsersForMessages();
                        }
                      }
                      var results = document.getElementById('messageUserResults');
                      if (results && matches.length > 1) {
                        results.setAttribute('aria-live', 'polite');
                        results.insertAdjacentText('afterbegin', 'इस नाम से एक से अधिक संपर्क मिले। सही व्यक्ति चुनें। ');
                      }
                      if (results && matches.length === 0) {
                        results.textContent = 'Indian पर यह नाम नहीं मिला। नाम की spelling जाँचें।';
                      }
                      return;
                    }
                    window.setTimeout(function() { tryOpenChat(attempt + 1); }, 450);
                  }
                  tryOpenChat(0);
                })();
            """.trimIndent()
            webView.evaluateJavascript(script, null)
            return
        }

        val sectionJson = JSONObject.quote(section)
        val script = """
            (function() {
              var route = $sectionJson;
              var attempts = 0;
              var openers = {
                help: function() { if (typeof window.openHelp === 'function') { window.openHelp(); return true; } },
                messages: function() { if (typeof window.openMessages === 'function') { window.openMessages(); return true; } },
                games: function() { if (typeof window.openIndianGames === 'function') { window.openIndianGames(); return true; } },
                notifications: function() { if (typeof window.openNotifications === 'function') { window.openNotifications(); return true; } },
                profile: function() { if (typeof window.openProfile === 'function') { window.openProfile(); return true; } },
                live: function() { if (typeof window.openLiveZone === 'function') { window.openLiveZone(); return true; } },
                home: function() { if (typeof window.openIndianHome === 'function') { window.openIndianHome(); return true; } }
              };
              function tryOpen() {
                var opener = openers[route] || openers.home;
                if (opener && opener()) return;
                var button = document.querySelector('[data-route="' + route + '"]');
                if (button) { button.click(); return; }
                if (attempts++ < 15) {
                  window.setTimeout(tryOpen, 300);
                  return;
                }
                var announcer = document.getElementById('indianRouteAnnouncer');
                if (announcer) announcer.textContent = 'Indian section could not be opened. Please try again.';
              }
              tryOpen();
            })();
        """.trimIndent()
        webView.evaluateJavascript(script, null)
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
        setFloatingButtonAppVisibility(true)
        syncAssistantStateToPage()
    }

    override fun onPause() {
        setFloatingButtonAppVisibility(false)
        super.onPause()
    }

    private fun setFloatingButtonAppVisibility(visible: Boolean) {
        val prefs = getSharedPreferences("indian_assistant", MODE_PRIVATE)
        val enabled = prefs.getBoolean("assistant_enabled", false) &&
            prefs.getBoolean("floating_enabled", false)
        if (!enabled) return
        if (visible && Build.VERSION.SDK_INT >= 23 && !android.provider.Settings.canDrawOverlays(this)) return
        if (!visible) {
            sendBroadcast(
                Intent(IndianAssistantFloatingService.ACTION_APP_VISIBILITY_CHANGED)
                    .setPackage(packageName)
                    .putExtra(IndianAssistantFloatingService.EXTRA_APP_FOREGROUND, false)
            )
            return
        }
        val serviceIntent = Intent(this, IndianAssistantFloatingService::class.java).apply {
            putExtra(IndianAssistantFloatingService.EXTRA_APP_FOREGROUND, true)
        }
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(serviceIntent)
            else startService(serviceIntent)
        } catch (_: Exception) {
            // The foreground service may be unavailable under OEM background restrictions.
        }
    }

    private fun hasLocationPermission(): Boolean {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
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
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                REQUEST_NOTIFICATION_PERMISSION
            )
        }
    }

    @Deprecated("Deprecated in Android 6.0; kept for compatibility with the app's Activity base class")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)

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
        pendingWebPermissionRequest?.deny()
        pendingWebPermissionRequest = null
        pendingGeolocationCallback?.let { callback ->
            pendingGeolocationOrigin?.let { origin -> callback.invoke(origin, false, false) }
        }
        pendingGeolocationCallback = null
        pendingGeolocationOrigin = null
        if (::webView.isInitialized) {
            webView.destroy()
        }
        super.onDestroy()
    }
}
