package indian.socialnetwork.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

class IndianWakeWordService : Service() {
    private var recognizer: SpeechRecognizer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var stopping = false
    private var paused = false
    private var wakeLock: PowerManager.WakeLock? = null
    private val controlReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_STOP -> {
                    stopping = true
                    getSharedPreferences("indian_assistant", MODE_PRIVATE).edit()
                        .putBoolean("wake_word_enabled", false).apply()
                    stopSelf()
                }
                ACTION_PAUSE -> pauseRecognition()
                ACTION_RESUME -> {
                    if (paused) {
                        paused = false
                        startRecognition()
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Indian:WakeWord").apply {
                setReferenceCounted(false)
                acquire()
            }
        createChannel()
        val filter = IntentFilter().apply {
            addAction(ACTION_PAUSE)
            addAction(ACTION_RESUME)
            addAction(ACTION_STOP)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(controlReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(controlReceiver, filter)
        }
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else startForeground(NOTIFICATION_ID, notification)
        startRecognition()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Indian Assistant wake word", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val open = Intent(this, IndianAssistantActivity::class.java).apply {
            putExtra(IndianAssistantActivity.EXTRA_AUTO_VOICE, true)
        }
        val pending = PendingIntent.getActivity(this, 2, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID) else Notification.Builder(this)
        val stopIntent = Intent(ACTION_STOP).setPackage(packageName)
        val stopPending = PendingIntent.getBroadcast(
            this, 3, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return builder.setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Indian Assistant सुन रहा है")
            .setContentText("Wake word ON है। रोकने के लिए Stop listening दबाएँ।")
            .setContentIntent(pending)
            .addAction(android.R.drawable.ic_media_pause, "Stop listening", stopPending)
            .setOngoing(true).build()
    }

    private fun startRecognition() {
        if (stopping || paused) return
        if (Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            getSharedPreferences("indian_assistant", MODE_PRIVATE).edit()
                .putBoolean("wake_word_enabled", false).apply()
            stopSelf()
            return
        }
        try {
            recognizer?.destroy()
            recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this).also { engine ->
                engine.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: android.os.Bundle?) = Unit
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = Unit
                    override fun onError(error: Int) {
                        if (error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                            error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED) {
                            stopping = true
                            getSharedPreferences("indian_assistant", MODE_PRIVATE).edit()
                                .putBoolean("wake_word_enabled", false).apply()
                            stopSelf()
                        } else restartSoon()
                    }
                    override fun onResults(results: android.os.Bundle?) {
                        val words = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.lowercase(Locale.ROOT).orEmpty()
                            .replace(Regex("[^a-z0-9\\s\\u0900-\\u097f]"), " ")
                            .replace(Regex("\\s+"), " ").trim()
                        val wake = listOf(
                            "hey leesha", "leesha", "hey leeza", "leeza",
                            "hey lisa", "lisa", "hey liza", "liza",
                            "हे लीशा", "लीशा", "हे लीजा", "लीजा",
                            "हे लीसा", "लीसा", "हे लीज़ा", "लीज़ा"
                        )
                        if (wake.any { words.contains(it) }) {
                            pauseRecognition()
                            val launch = Intent(this@IndianWakeWordService, IndianAssistantActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                putExtra(IndianAssistantActivity.EXTRA_AUTO_VOICE, true)
                            }
                            try { startActivity(launch) } catch (_: Exception) { }
                        } else restartSoon()
                    }
                    override fun onPartialResults(partialResults: android.os.Bundle?) = Unit
                    override fun onEvent(eventType: Int, params: android.os.Bundle?) = Unit
                })
                val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "hi-IN")
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                }
                engine.startListening(request)
            }
        } catch (_: Exception) { restartSoon() }
    }

    private fun pauseRecognition() {
        paused = true
        recognizer?.cancel()
        recognizer?.destroy()
        recognizer = null
    }

    private fun restartSoon() {
        recognizer?.destroy()
        recognizer = null
        if (!stopping) handler.postDelayed({ startRecognition() }, 700)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY
    override fun onDestroy() {
        stopping = true
        try { unregisterReceiver(controlReceiver) } catch (_: Exception) { }
        handler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        recognizer = null
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) { }
        wakeLock = null
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_STOP = "indian.assistant.STOP_WAKE_WORD"
        const val ACTION_PAUSE = "indian.assistant.PAUSE_WAKE_WORD"
        const val ACTION_RESUME = "indian.assistant.RESUME_WAKE_WORD"
        private const val CHANNEL_ID = "indian_assistant_wake_word"
        private const val NOTIFICATION_ID = 7302
    }
}
