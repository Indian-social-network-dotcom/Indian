package indian.socialnetwork.app

import android.content.Intent
import android.os.Build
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

        override fun onPrepareShow(args: Bundle?, showFlags: Int) {
            super.onPrepareShow(args, showFlags)
            if (Build.VERSION.SDK_INT >= 26) setUiEnabled(false)
        }

        override fun onShow(args: Bundle?, showFlags: Int) {
            super.onShow(args, showFlags)
            val launch = Intent(appContext, IndianAssistantActivity::class.java).apply {
                putExtra(IndianAssistantActivity.EXTRA_POPUP, true)
                putExtra(IndianAssistantActivity.EXTRA_AUTO_VOICE, true)
            }
            try {
                if (Build.VERSION.SDK_INT >= 26) {
                    startAssistantActivity(launch)
                } else {
                    startVoiceActivity(launch)
                }
                hide()
            } catch (_: Exception) {
                hide()
            }
        }
    }
}
