package com.aabhas.vision.audio

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.speech.tts.TextToSpeech
import java.util.Locale

class VoiceAnnouncer(context: Context) {
    @Volatile private var ready = false
    @Volatile private var pendingText: String? = null
    private var tts: TextToSpeech? = null
    private val tick = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 35)
    @Volatile private var lastFocusAt = 0L
    @Volatile private var lastFocusLabel = ""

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

    /** Short confirmation sound for completed editing/record actions only. */
    fun playTick() {
        tick.startTone(ToneGenerator.TONE_PROP_ACK, 45)
    }

    /** Called when the app\'s own navigation cursor enters a new control. */
    fun onFocus(label: String) {
        val now = System.currentTimeMillis()
        if (label == lastFocusLabel && now - lastFocusAt < 180L) return
        lastFocusLabel = label
        lastFocusAt = now
        speak(label)
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        ready = false
        tick.release()
    }
}
