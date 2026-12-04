package indian.socialnetwork.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.MediaStore
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.widget.Toast
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale

object IndianAssistantExtraCommands {
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private fun speak(context: Context, message: String) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        if (tts == null) {
            tts = TextToSpeech(context.applicationContext) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) {
                    val result = tts?.setLanguage(Locale("hi", "IN")) ?: TextToSpeech.LANG_MISSING_DATA
                    if (result < TextToSpeech.LANG_AVAILABLE) tts?.language = Locale.getDefault()
                    speakChunks(message)
                }
            }
        } else if (ttsReady) {
            speakChunks(message)
        }
    }

    private fun speakChunks(message: String) {
        val chunks = message.chunked(3000)
        chunks.forEachIndexed { index, chunk ->
            tts?.speak(
                chunk,
                if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD,
                null,
                "indian-assistant-status-$index"
            )
        }
    }

    fun handle(activity: Activity, command: String): Boolean {
        val c = command.lowercase(Locale.ROOT).trim()
        val accessibility = IndianAssistantAccessibilityService.current()
        when {
            c in listOf("help", "help mode", "मदद", "मदद करो", "सहायता", "कमांड बताओ") -> {
                speak(activity, "मैं Indian Assistant हूँ। आप समय, बैटरी, स्क्रीन लॉक, स्क्रीन पढ़ने, फोटो, सर्च, अलार्म और दूसरी कमांड बोल सकते हैं। पूरी कमांड लिस्ट खोल रहा हूँ।")
                (activity as? IndianAssistantActivity)?.showCommandList()
                return true
            }
            c == "time" || c.contains("time batao") || c.contains("समय बताओ") ||
                c.contains("टाइम बताओ") || c.contains("अभी कितने बजे") || c == "समय" || c == "टाइम" ||
                c == "what time is it" -> {
                val now = DateFormat.getTimeInstance(DateFormat.SHORT, Locale("hi", "IN")).format(Date())
                speak(activity, "अभी समय है $now")
                return true
            }
            (c.contains("battery") || c.contains("बैटरी")) &&
                !c.contains("setting") && !c.contains("सेटिंग") && !c.startsWith("open ") -> {
                val manager = activity.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
                val level = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
                val battery = activity.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val plugged = battery?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) ?: 0
                val charging = plugged != 0
                speak(activity, "फोन की बैटरी $level प्रतिशत है। " + if (charging) "फोन चार्जिंग पर लगा है।" else "फोन चार्जिंग पर नहीं है।")
                return true
            }
            listOf("storage", "स्टोरेज", "स्टोरेज बताओ", "storage batao", "फोन में जगह कितनी है").contains(c) -> {
                val stat = StatFs(activity.filesDir.absolutePath)
                val free = stat.availableBytes / (1024L * 1024L * 1024L)
                val total = stat.totalBytes / (1024L * 1024L * 1024L)
                speak(activity, "फोन में कुल लगभग $total जीबी जगह है और $free जीबी खाली है।")
                return true
            }
            c.contains("screen lock") || c.contains("स्क्रीन लॉक") || c.contains("फोन लॉक") -> {
                if (accessibility?.lockScreen() == true) return true
                speak(activity, "स्क्रीन लॉक करने के लिए Indian Assistant Accessibility Service चालू करें।")
                activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                return true
            }
            c.contains("screen read") || c.contains("read screen") || c.contains("स्क्रीन पढ़") || c.contains("पढ़कर सुनाओ") -> {
                val text = accessibility?.readCurrentScreen().orEmpty()
                if (text.isBlank()) {
                    speak(activity, "स्क्रीन पढ़ने के लिए Accessibility Service चालू करें और फिर दोबारा बोलें।")
                    activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                } else speak(activity, text)
                return true
            }
            c.contains("screenshot") || c.contains("स्क्रीनशॉट") -> {
                if (accessibility?.takeScreenshot() == true) {
                    speak(activity, "स्क्रीनशॉट लिया जा रहा है।")
                    activity.finish()
                }
                else {
                    speak(activity, "स्क्रीनशॉट के लिए Accessibility Service चालू करें।")
                    activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
                return true
            }
            listOf("photos", "photo search", "फोटो खोजो", "फोटो दिखाओ", "मेरी फोटो खोलो", "gallery", "गैलरी खोलो").contains(c) -> {
                val intent = Intent(Intent.ACTION_VIEW).setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*")
                try { activity.startActivity(intent) } catch (_: Exception) {
                    activity.startActivity(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"))
                }
                return true
            }
            listOf("copy", "कॉपी", "कॉपी करो", "copy karo").contains(c) -> {
                if (accessibility?.copyFocusedText() == true) speak(activity, "टेक्स्ट कॉपी हो गया।")
                else speak(activity, "कॉपी करने के लिए टेक्स्ट चुनें और Accessibility Service चालू करें।")
                return true
            }
            listOf("paste", "पेस्ट", "पेस्ट करो", "paste karo").contains(c) -> {
                if (accessibility?.pasteClipboardText() == true) speak(activity, "टेक्स्ट पेस्ट हो गया।")
                else speak(activity, "यहाँ पेस्ट नहीं किया जा सका।")
                return true
            }
            c.startsWith("translate ") || c.startsWith("अनुवाद ") || c.startsWith("translate this ") -> {
                val query = c.removePrefix("translate this ").removePrefix("translate ").removePrefix("अनुवाद ").trim()
                if (query.isBlank()) speak(activity, "किस शब्द या वाक्य का अनुवाद करना है?")
                else activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(
                    "https://translate.google.com/?sl=auto&tl=hi&text=" + Uri.encode(query) + "&op=translate"
                )))
                return true
            }
            c.startsWith("search ") || c.startsWith("सर्च ") || c.startsWith("खोजो ") || c.startsWith("इंटरनेट पर ") -> {
                val query = c.removePrefix("search ").removePrefix("सर्च ").removePrefix("खोजो ").removePrefix("इंटरनेट पर ").trim()
                if (query.isBlank()) speak(activity, "क्या खोजना है?")
                else activity.startActivity(Intent(Intent.ACTION_WEB_SEARCH).putExtra(android.app.SearchManager.QUERY, query))
                return true
            }
            c.startsWith("alarm ") || c.startsWith("set alarm ") || c.startsWith("अलार्म ") -> {
                val match = Regex("(\\d{1,2})(?::(\\d{2}))?").find(c)
                if (match == null) speak(activity, "अलार्म का समय बताइए, जैसे अलार्म 7:30")
                else {
                    val hour = match.groupValues[1].toIntOrNull() ?: 7
                    val minute = match.groupValues[2].toIntOrNull() ?: 0
                    activity.startActivity(Intent(AlarmClock.ACTION_SET_ALARM)
                        .putExtra(AlarmClock.EXTRA_HOUR, hour)
                        .putExtra(AlarmClock.EXTRA_MINUTES, minute)
                        .putExtra(AlarmClock.EXTRA_MESSAGE, "Indian Assistant"))
                }
                return true
            }
            c.startsWith("remind me ") || c.startsWith("reminder ") ||
                c.startsWith("याद दिलाओ ") || c.startsWith("मुझे याद दिलाना ") -> {
                val title = c.removePrefix("remind me ").removePrefix("reminder ")
                    .removePrefix("याद दिलाओ ").removePrefix("मुझे याद दिलाना ").trim()
                if (title.isBlank()) speak(activity, "किस बात की याद दिलानी है?")
                else activity.startActivity(Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
                    .putExtra(CalendarContract.Events.TITLE, title)
                    .putExtra(CalendarContract.Events.DESCRIPTION, "Indian Assistant reminder"))
                return true
            }
            c.startsWith("navigate ") || c.startsWith("रास्ता बताओ ") || c.startsWith("नेविगेशन ") -> {
                val place = c.removePrefix("navigate to ").removePrefix("navigate ").removePrefix("रास्ता बताओ ").removePrefix("नेविगेशन ").trim()
                if (place.isBlank()) speak(activity, "कहाँ जाना है?")
                else activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q:" + Uri.encode(place))))
                return true
            }
            c.startsWith("whatsapp ") || c.startsWith("व्हाट्सऐप ") -> {
                val message = c.removePrefix("whatsapp ").removePrefix("व्हाट्सऐप ").trim()
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    setPackage("com.whatsapp")
                    putExtra(Intent.EXTRA_TEXT, message)
                }
                try { activity.startActivity(intent) } catch (_: Exception) {
                    speak(activity, "WhatsApp उपलब्ध नहीं है।")
                }
                return true
            }
            listOf("emergency", "इमरजेंसी", "आपातकाल", "emergency help").contains(c) -> {
                speak(activity, "इमरजेंसी कॉल के लिए डायलर खोल रहा हूँ। नंबर जाँचकर खुद कॉल करें।")
                activity.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:112")))
                return true
            }
            else -> return false
        }
    }
}
