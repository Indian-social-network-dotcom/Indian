package indian.socialnetwork.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.Keep
import androidx.core.app.NotificationCompat
import com.onesignal.notifications.INotificationReceivedEvent
import com.onesignal.notifications.INotificationServiceExtension

@Keep
class IndianNotificationServiceExtension : INotificationServiceExtension {
    override fun onNotificationReceived(event: INotificationReceivedEvent) {
        val notification = event.notification
        val data = notification.additionalData ?: return
        if (data.optString("type") != "call") return

        val callId = data.optString("callId").takeIf { it.isNotBlank() } ?: return
        val context: Context = event.context
        IncomingCallNotificationChannel.create(context)

        val callUrl = Uri.parse(INDIAN_SITE_URL).buildUpon()
            .appendQueryParameter("indianCallId", callId)
            .build()
            .toString()

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_NOTIFICATION_URL, callUrl)
        }

        val fullScreenPendingIntent = PendingIntent.getActivity(
            context,
            callId.hashCode(),
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        notification.setExtender { builder ->
            builder
                .setChannelId(IncomingCallNotificationChannel.CHANNEL_ID)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setFullScreenIntent(fullScreenPendingIntent, true)
        }
    }

    companion object {
        private const val INDIAN_SITE_URL = "https://indian-social-network-dotcom.github.io/Indian/"
    }
}
