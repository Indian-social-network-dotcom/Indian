package indian.socialnetwork.app

import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView

class IndianAssistantFloatingService : Service() {
    private var windowManager: WindowManager? = null
    private var floatingView: TextView? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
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
                    putExtra(IndianAssistantActivity.EXTRA_AUTO_VOICE, true)
                }
                startActivity(launch)
            }
        }
        val type = if (Build.VERSION.SDK_INT >= 26) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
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
        floatingView = button
        try {
            windowManager?.addView(button, params)
        } catch (_: Exception) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        floatingView?.let { view ->
            try { windowManager?.removeView(view) } catch (_: Exception) { }
        }
        floatingView = null
        windowManager = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
