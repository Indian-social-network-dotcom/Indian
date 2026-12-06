package indian.socialnetwork.app

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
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
    private val healthHandler = Handler(Looper.getMainLooper())
    private val floatingHealthCheck = object : Runnable {
        override fun run() {
            val prefs = getSharedPreferences("indian_assistant", MODE_PRIVATE)
            if (prefs.getBoolean("assistant_enabled", false) &&
                prefs.getBoolean("floating_enabled", false)) {
                if (Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this@IndianAssistantFloatingService)) {
                    ensureFloatingButton()
                }
                // Keep checking even if Android temporarily revokes/hides the overlay.
                healthHandler.postDelayed(this, 5000L)
            } else {
                stopSelf()
            }
        }
    }

    private fun ensureFloatingButton() {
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

    override fun onCreate() {
        super.onCreate()
        val prefs = getSharedPreferences("indian_assistant", MODE_PRIVATE)
        if (!prefs.getBoolean("assistant_enabled", false) ||
            !prefs.getBoolean("floating_enabled", false)) {
            stopSelf()
            return
        }
        startAssistantForegroundNotification()
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        ensureFloatingButton()
        healthHandler.postDelayed(floatingHealthCheck, 5000L)
    }

    // Re-arm the foreground service when the app task is swiped away.
    // The overlay service is separate from the app task; some Android builds
    // also destroy the service during task cleanup, so schedule a restart.
    override fun onTaskRemoved(rootIntent: Intent?) {
        ensureFloatingButton()
        scheduleServiceRestart()
        super.onTaskRemoved(rootIntent)
    }

    private fun scheduleServiceRestart() {
        val prefs = getSharedPreferences("indian_assistant", MODE_PRIVATE)
        if (!prefs.getBoolean("assistant_enabled", false) ||
            !prefs.getBoolean("floating_enabled", false) ||
            (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this))) return
        try {
            val restartIntent = Intent(applicationContext, IndianAssistantFloatingService::class.java)
            val pending = if (Build.VERSION.SDK_INT >= 26) {
                PendingIntent.getForegroundService(
                    this, 7302, restartIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            } else {
                PendingIntent.getService(
                    this, 7302, restartIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }
            val alarm = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarm.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                System.currentTimeMillis() + 2000L,
                pending
            )
        } catch (_: Exception) {
            // Android/OEM battery policies may still block background restarts.
        }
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
        ensureFloatingButton()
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
        floatingView?.let { view ->
            try { windowManager?.removeView(view) } catch (_: Exception) { }
        }
        floatingView = null
        windowManager = null
        // If Android stops the service cleanly while the feature is enabled,
        // make one more restart attempt. Disabling the feature prevents restart.
        scheduleServiceRestart()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "indian_assistant_floating"
        private const val NOTIFICATION_ID = 7301
    }
}
