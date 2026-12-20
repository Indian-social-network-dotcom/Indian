package indian.socialnetwork.app

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.annotation.Keep
import androidx.core.app.NotificationCompat
import com.onesignal.notifications.INotificationReceivedEvent
import com.onesignal.notifications.INotificationServiceExtension

/**
 * Routes message notifications to the exact conversation and keeps the
 * native full-screen entry point for incoming calls.
 */
@Keep
class IncomingCallNotificationServiceExtension : INotificationServiceExtension {
    override fun onNotificationReceived(event: INotificationReceivedEvent) {
        val notification = event.notification
        val data = notification.additionalData ?: return
        val context = event.context

        when (data.optString("type")) {
            "message" -> {
                val messageId = data.optString("messageId").takeIf { it.isNotBlank() } ?: return
                val launchIntent = Intent(context, MainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    this.data = Uri.parse("indian://message/$messageId")
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                    putExtra(MainActivity.EXTRA_NOTIFICATION_MESSAGE_ID, messageId)
                }
                val contentPendingIntent = PendingIntent.getActivity(
                    context,
                    messageId.hashCode(),
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                notification.setExtender { builder ->
                    builder
                        .setContentIntent(contentPendingIntent)
                        .setAutoCancel(true)
                }
            }

            "call" -> {
                val callId = data.optString("callId").takeIf { it.isNotBlank() } ?: return
                val launchIntent = Intent(context, MainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    this.data = Uri.parse("indian://incoming-call/$callId")
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                    putExtra(MainActivity.EXTRA_INCOMING_CALL_ID, callId)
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
                        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                        .setFullScreenIntent(fullScreenPendingIntent, true)
                        .setContentIntent(fullScreenPendingIntent)
                        .setAutoCancel(true)
                }
            }
        }
    }
}
