package indian.socialnetwork.app

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.service.voice.VoiceInteractionService
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView

class IndianVoiceInteractionService : VoiceInteractionService() {
    private var windowManager: WindowManager? = null
    private var floatingView: TextView? = null
    private var receiverRegistered = false

    private val floatingButtonReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            syncFloatingButton()
        }
    }

    override fun onReady() {
        super.onReady()
        registerFloatingButtonReceiver()
        syncFloatingButton()
    }

    override fun onShutdown() {
        removeFloatingButton()
        unregisterFloatingButtonReceiver()
        super.onShutdown()
    }

    override fun onDestroy() {
        removeFloatingButton()
        unregisterFloatingButtonReceiver()
        super.onDestroy()
    }

    private fun registerFloatingButtonReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter(ACTION_REFRESH_FLOATING_BUTTON)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(floatingButtonReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(floatingButtonReceiver, filter)
        }
        receiverRegistered = true
    }

    private fun unregisterFloatingButtonReceiver() {
        if (!receiverRegistered) return
        try {
            unregisterReceiver(floatingButtonReceiver)
        } catch (_: Exception) {
        }
        receiverRegistered = false
    }

    private fun syncFloatingButton() {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val shouldShow = prefs.getBoolean(KEY_ASSISTANT_ENABLED, false) &&
            prefs.getBoolean(KEY_FLOATING, false) &&
            Settings.canDrawOverlays(this)

        if (shouldShow) showFloatingButton() else removeFloatingButton()
    }

    private fun showFloatingButton() {
        if (floatingView != null) return

        val manager = getSystemService(WINDOW_SERVICE) as WindowManager
        val button = TextView(this).apply {
            text = "आ"
            textSize = 24f
            gravity = Gravity.CENTER
            contentDescription = "Indian Assistant खोलें और बोलें"
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xFF2457A6.toInt())
            setPadding(18, 12, 18, 12)
            setOnClickListener {
                val launch = Intent(this@IndianVoiceInteractionService, IndianAssistantActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra(IndianAssistantActivity.EXTRA_AUTO_VOICE, true)
                }
                try {
                    startActivity(launch)
                } catch (_: Exception) {
                }
            }
        }

        val overlayType = if (Build.VERSION.SDK_INT >= 26) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            x = 20
            y = 120
        }

        try {
            manager.addView(button, params)
            windowManager = manager
            floatingView = button
        } catch (_: Exception) {
            floatingView = null
            windowManager = null
        }
    }

    private fun removeFloatingButton() {
        floatingView?.let { view ->
            try {
                windowManager?.removeView(view)
            } catch (_: Exception) {
            }
        }
        floatingView = null
        windowManager = null
    }

    companion object {
        const val ACTION_REFRESH_FLOATING_BUTTON =
            "indian.socialnetwork.app.REFRESH_ASSISTANT_FLOATING_BUTTON"
        private const val PREFS = "indian_assistant"
        private const val KEY_ASSISTANT_ENABLED = "assistant_enabled"
        private const val KEY_FLOATING = "floating_enabled"
    }
}
