package com.aabhas.vision.audio

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

class VoiceAnnouncer(context: Context) {
    @Volatile private var ready = false
    @Volatile private var pendingText: String? = null
    private var tts: TextToSpeech? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (ready) {
                tts?.language = Locale("hi", "IN")
                pendingText?.let { message ->
                    tts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "sadre_tts")
                    pendingText = null
                }
            }
        }
    }

    fun speak(text: String) {
        if (ready) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "sadre_tts")
        } else {
            pendingText = text
        }
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        ready = false
    }
}
