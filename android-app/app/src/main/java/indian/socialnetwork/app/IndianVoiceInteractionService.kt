package indian.socialnetwork.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.provider.Settings
import android.service.voice.VoiceInteractionService

/**
 * Handles the system Assistant entry point only.
 * The foreground service is the single owner of the floating overlay.
 */
class IndianVoiceInteractionService : VoiceInteractionService() {
    private var receiverRegistered = false

    private val floatingButtonReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            syncFloatingButtonService()
        }
    }

    override fun onReady() {
        super.onReady()
        registerFloatingButtonReceiver()
        syncFloatingButtonService()
    }

    override fun onShutdown() {
        unregisterFloatingButtonReceiver()
        super.onShutdown()
    }

    override fun onDestroy() {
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

    private fun syncFloatingButtonService() {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val enabled = prefs.getBoolean(KEY_ASSISTANT_ENABLED, false) &&
            prefs.getBoolean(KEY_FLOATING, false)
        val overlayAllowed = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)

        if (!enabled || !overlayAllowed) {
            stopService(Intent(this, IndianAssistantFloatingService::class.java))
            return
        }

        // Never create a second overlay here. Ask the one foreground service
        // that owns the button to start or refresh itself.
        try {
            val serviceIntent = Intent(this, IndianAssistantFloatingService::class.java)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(serviceIntent)
            else startService(serviceIntent)
        } catch (_: Exception) {
            // MainActivity / AssistantActivity also starts this service while visible.
        }
    }

    companion object {
        const val ACTION_REFRESH_FLOATING_BUTTON =
            "indian.socialnetwork.app.REFRESH_ASSISTANT_FLOATING_BUTTON"
        private const val PREFS = "indian_assistant"
        private const val KEY_ASSISTANT_ENABLED = "assistant_enabled"
        private const val KEY_FLOATING = "floating_enabled"
    }
}
