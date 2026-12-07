package indian.socialnetwork.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView

class IndianAssistantFloatingService : Service() {
    private var windowManager: WindowManager? = null
    private var floatingView: TextView? = null
    private var visibilityReceiverRegistered = false
    private val appVisibilityReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val visible = intent?.getBooleanExtra(EXTRA_APP_FOREGROUND, false) == true
            getSharedPreferences("indian_assistant", MODE_PRIVATE).edit()
                .putBoolean(KEY_APP_FOREGROUND, visible).apply()
            if (visible) ensureFloatingButton() else hideFloatingButton()
        }
    }
    private val healthHandler = Handler(Looper.getMainLooper())
    private val floatingHealthCheck = object : Runnable {
        override fun run() {
            val prefs = getSharedPreferences("indian_assistant", MODE_PRIVATE)
            if (prefs.getBoolean("assistant_enabled", false) &&
                prefs.getBoolean("floating_enabled", false)) {
                if (prefs.getBoolean(KEY_APP_FOREGROUND, false) &&
                    (Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this@IndianAssistantFloatingService))) {
                    ensureFloatingButton()
                } else {
                    hideFloatingButton()
                }
                healthHandler.postDelayed(this, 5000L)
            } else {
                hideFloatingButton()
                stopSelf()
            }
        }
    }

    private fun ensureFloatingButton() {
        val prefs = getSharedPreferences("indian_assistant", MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_APP_FOREGROUND, false)) {
            hideFloatingButton()
            return
        }
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) return
        if (floatingView?.isAttachedToWindow == true &&
            floatingView?.visibility == android.view.View.VISIBLE) return
        floatingView?.let { old -> try { windowManager?.removeView(old) } catch (_: Exception) {} }
        floatingView = null
        if (windowManager == null) windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val button = TextView(this).apply {
            text = "आ"
            textSize = 24f
            gravity = Gravity.CENTER
            contentDescription = "Indian Assistant खोलें और बोलें"
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xFF2457A6.toInt())
            setPadding(18, 12, 18, 12)
            setOnClickListener {
                val launch = Intent(this@IndianAssistantFloatingService, IndianAssistantActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra(IndianAssistantActivity.EXTRA_POPUP, true)
                    putExtra(IndianAssistantActivity.EXTRA_AUTO_VOICE, true)
                }
                startActivity(launch)
            }
        }
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            x = 20
            y = 120
        }
        try {
            windowManager?.addView(button, params)
            floatingView = button
        } catch (_: Exception) {
            floatingView = null
        }
    }

    private fun hideFloatingButton() {
        floatingView?.let { view ->
            try { windowManager?.removeView(view) } catch (_: Exception) {}
        }
        floatingView = null
    }

    override fun onCreate() {
        super.onCreate()
        val prefs = getSharedPreferences("indian_assistant", MODE_PRIVATE)
        if (!prefs.getBoolean("assistant_enabled", false) ||
            !prefs.getBoolean("floating_enabled", false)) {
            stopSelf()
            return
        }
        val visibilityFilter = IntentFilter(ACTION_APP_VISIBILITY_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(appVisibilityReceiver, visibilityFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(appVisibilityReceiver, visibilityFilter)
        }
        visibilityReceiverRegistered = true
        startAssistantForegroundNotification()
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        if (getSharedPreferences("indian_assistant", MODE_PRIVATE)
                .getBoolean(KEY_APP_FOREGROUND, false)) {
            ensureFloatingButton()
        } else {
            hideFloatingButton()
        }
        healthHandler.postDelayed(floatingHealthCheck, 5000L)
    }

    // The overlay is intentionally visible only while Indian's MainActivity is foreground.
    override fun onTaskRemoved(rootIntent: Intent?) {
        getSharedPreferences("indian_assistant", MODE_PRIVATE).edit()
            .putBoolean(KEY_APP_FOREGROUND, false).apply()
        hideFloatingButton()
        super.onTaskRemoved(rootIntent)
    }

    // Keep the floating shortcut alive if Android reclaims the app process.
    // Android can recreate this foreground service with a null restart intent.
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = getSharedPreferences("indian_assistant", MODE_PRIVATE)
        if (!prefs.getBoolean("assistant_enabled", false) ||
            !prefs.getBoolean("floating_enabled", false)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.hasExtra(EXTRA_APP_FOREGROUND) == true) {
            getSharedPreferences("indian_assistant", MODE_PRIVATE).edit()
                .putBoolean(KEY_APP_FOREGROUND, intent.getBooleanExtra(EXTRA_APP_FOREGROUND, false))
                .apply()
        }
        if (getSharedPreferences("indian_assistant", MODE_PRIVATE)
                .getBoolean(KEY_APP_FOREGROUND, false)) {
            ensureFloatingButton()
        } else {
            hideFloatingButton()
        }
        healthHandler.removeCallbacks(floatingHealthCheck)
        healthHandler.postDelayed(floatingHealthCheck, 5000L)
        return START_STICKY
    }

    private fun startAssistantForegroundNotification() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Indian Assistant",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        val openAssistant = Intent(this, IndianAssistantActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAssistant,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notification = builder
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Indian Assistant")
            .setContentText("Floating Assistant button is active.")
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onDestroy() {
        healthHandler.removeCallbacks(floatingHealthCheck)
        if (visibilityReceiverRegistered) {
            try { unregisterReceiver(appVisibilityReceiver) } catch (_: Exception) {}
            visibilityReceiverRegistered = false
        }
        floatingView?.let { view ->
            try { windowManager?.removeView(view) } catch (_: Exception) { }
        }
        floatingView = null
        windowManager = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val EXTRA_APP_FOREGROUND = "indian.assistant.APP_FOREGROUND"
        const val ACTION_APP_VISIBILITY_CHANGED = "indian.assistant.APP_VISIBILITY_CHANGED"
        private const val KEY_APP_FOREGROUND = "app_foreground"
        private const val CHANNEL_ID = "indian_assistant_floating"
        private const val NOTIFICATION_ID = 7301
    }
}
