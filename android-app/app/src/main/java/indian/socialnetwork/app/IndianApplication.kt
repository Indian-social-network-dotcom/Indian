package indian.socialnetwork.app

import android.app.Application
import android.net.Uri
import com.onesignal.OneSignal
import com.onesignal.notifications.INotificationClickEvent
import com.onesignal.notifications.INotificationClickListener

class IndianApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        OneSignal.initWithContext(this, ONESIGNAL_APP_ID)
        OneSignal.Notifications.addClickListener(object : INotificationClickListener {
            override fun onClick(event: INotificationClickEvent) {
                val data = event.notification.additionalData ?: return
                val type = data.optString("type")
                val base = Uri.parse(INDIAN_SITE_URL).buildUpon()
                val target = when (type) {
                    "call" -> data.optString("callId").takeIf { it.isNotBlank() }
                        ?.let { base.appendQueryParameter("indianCallId", it).build().toString() }
                    "message" -> data.optString("messageId").takeIf { it.isNotBlank() }
                        ?.let { base.appendQueryParameter("indianMessageId", it).build().toString() }
                    "help_request" -> data.optString("helpRequestId").takeIf { it.isNotBlank() }
                        ?.let { base.appendQueryParameter("indianHelpRequestId", it).fragment("help").build().toString() }
                    else -> null
                }
                if (target != null) MainActivity.handleNotificationClick(target)
            }
        })
        IncomingCallNotificationChannel.create(this)
    }

    companion object {
        private const val ONESIGNAL_APP_ID = "019d756d-8ff5-4c09-bcab-75ace208d8da"
        private const val INDIAN_SITE_URL = "https://indian-social-network-dotcom.github.io/Indian/"
    }
}
