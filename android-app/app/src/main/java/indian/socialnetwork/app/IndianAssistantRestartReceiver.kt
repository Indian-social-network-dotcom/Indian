package indian.socialnetwork.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings

/**
 * Restarts the user-enabled floating assistant after Android removes its task/service.
 * It never restarts the overlay after the user has switched the feature OFF.
 */
class IndianAssistantRestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val prefs = context.getSharedPreferences("indian_assistant", Context.MODE_PRIVATE)
        val enabled = prefs.getBoolean("assistant_enabled", false) &&
            prefs.getBoolean("floating_enabled", false)
        val overlayAllowed = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(context)
        if (!enabled || !overlayAllowed) return

        try {
            val serviceIntent = Intent(context, IndianAssistantFloatingService::class.java)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(serviceIntent)
            else context.startService(serviceIntent)
        } catch (_: Exception) {
            // Android/OEM background-start restrictions can still prevent recovery.
        }
    }
}
