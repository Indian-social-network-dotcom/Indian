package indian.socialnetwork.app

import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService

class IndianVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle): VoiceInteractionSession {
        return IndianVoiceInteractionSession(this)
    }

    private class IndianVoiceInteractionSession(context: android.content.Context) :
        VoiceInteractionSession(context) {
        private val appContext = context.applicationContext

        override fun onShow(args: Bundle?, showFlags: Int) {
            super.onShow(args, showFlags)
            val launch = Intent(appContext, IndianAssistantActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(IndianAssistantActivity.EXTRA_AUTO_VOICE, true)
            }
            try {
                appContext.startActivity(launch)
            } finally {
                hide()
            }
        }
    }
}
