package indian.voice.navigator

import android.Manifest
import android.app.*
import android.content.Intent
import android.content.pm.PackageManager
import android.location.*
import android.os.*
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.*

class NavigationService : Service(), LocationListener, TextToSpeech.OnInitListener {
    private lateinit var locationManager: LocationManager
    private lateinit var tts: TextToSpeech
    private val worker = Executors.newSingleThreadExecutor()

    @Volatile private var route: PedestrianRouteData? = null
    private var cumulativeDistances: List<Double> = emptyList()
    private var progressIndex = 0
    private var progressMeters = 0.0
    private var maneuverIndex = 0
    private var announcedStage = 0
    private var firstFixHandled = false
    private var offRouteCount = 0
    private var lastPoorGpsAnnouncementMs = 0L
    private var lastGuidanceAnnouncementMs = 0L
    private var lastGuidanceProgressMeters = 0.0
    private data class RouteMatch(val segmentIndex: Int, val progressMeters: Double, val distanceMeters: Double)
    private var rerouting = false
    @Volatile private var ready = false
    private val pendingSpeech = ArrayDeque<String>()

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        tts = TextToSpeech(this, this)
        tts.setAudioAttributes(AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build())
        createNotificationChannel()
    }

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) { ready = false; return }
        var result = tts.setLanguage(Locale("hi", "IN"))
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) result = tts.setLanguage(Locale.getDefault())
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) result = tts.setLanguage(Locale.US)
        ready = result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED
        if (ready) {
            tts.setSpeechRate(0.95f)
            synchronized(pendingSpeech) {
                while (pendingSpeech.isNotEmpty()) speakNow(pendingSpeech.removeFirst())
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            say("यात्रा रोक दी गई है।")
            stopNavigation()
            return START_NOT_STICKY
        }
        val rawRoute = intent?.getStringExtra(EXTRA_ROUTE) ?: return START_NOT_STICKY
        try {
            val loadedRoute = PedestrianRouteData.fromJson(rawRoute)
            route = loadedRoute
            cumulativeDistances = buildCumulativeDistances(loadedRoute.points)
            progressIndex = 0
            progressMeters = 0.0
            maneuverIndex = 0
            announcedStage = 0
            firstFixHandled = false
            offRouteCount = 0
            lastPoorGpsAnnouncementMs = 0L
            lastGuidanceAnnouncementMs = 0L
            lastGuidanceProgressMeters = 0.0
            startForeground(NOTIFICATION_ID, notification())
            say("पैदल नेविगेशन शुरू हो गया है। सफेद छड़ी या गाइड डॉग का उपयोग जारी रखें। सड़क पार करने से पहले ट्रैफिक स्वयं जाँचें।")
            requestLocationUpdates()
        } catch (_: Exception) {
            say("नेविगेशन शुरू नहीं हो सका।")
            stopNavigation()
        }
        return START_STICKY
    }

    private fun requestLocationUpdates() {
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) { say("लोकेशन की अनुमति उपलब्ध नहीं है।"); stopNavigation(); return }
        try {
            val provider = if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) LocationManager.GPS_PROVIDER else LocationManager.NETWORK_PROVIDER
            if (!locationManager.isProviderEnabled(provider)) { say("फोन की लोकेशन बंद है।"); stopNavigation(); return }
            locationManager.requestLocationUpdates(provider, 1500L, 1f, this, Looper.getMainLooper())
        } catch (_: Exception) {
            say("GPS शुरू नहीं हो सका।")
            stopNavigation()
        }
    }

    override fun onLocationChanged(location: Location) {
        val currentRoute = route ?: return
        if (location.accuracy > 50f) {
            val now = SystemClock.elapsedRealtime()
            if (!firstFixHandled && now - lastPoorGpsAnnouncementMs >= 15000L) {
                lastPoorGpsAnnouncementMs = now
                say("GPS की सटीकता कम है। खुले स्थान पर GPS का इंतज़ार करें।")
            }
            return
        }

        val match = nearestRoutePoint(currentRoute.points, cumulativeDistances, location.latitude, location.longitude, location.accuracy)
        if (match.distanceMeters > maxOf(45.0, location.accuracy.toDouble())) {
            offRouteCount++
        } else {
            offRouteCount = 0
            if (match.progressMeters >= progressMeters - 5.0) {
                progressIndex = maxOf(progressIndex, match.segmentIndex)
                progressMeters = maxOf(progressMeters, match.progressMeters)
            }
        }

        if (offRouteCount >= 4 && !rerouting) {
            rerouting = true
            say("आप तय रास्ते से दूर हो सकते हैं। सुरक्षित जगह पर रुकें। नया रास्ता खोजा जा रहा है।")
            worker.execute {
                try {
                    val freshRoute = PedestrianRouteData.fetch(location.latitude, location.longitude, currentRoute.destinationLatitude, currentRoute.destinationLongitude)
                    route = freshRoute
                    cumulativeDistances = buildCumulativeDistances(freshRoute.points)
                    progressIndex = 0
                    progressMeters = 0.0
                    maneuverIndex = 0
                    announcedStage = 0
                    firstFixHandled = false
                    offRouteCount = 0
                    lastGuidanceAnnouncementMs = 0L
                    lastGuidanceProgressMeters = 0.0
                    say("नया रास्ता मिल गया है। सुरक्षित जगह पर रुककर निर्देश सुनें।")
                } catch (_: Exception) {
                    say("नया रास्ता नहीं मिल सका। सुरक्षित जगह पर रुकें और सहायता लें।")
                } finally {
                    rerouting = false
                }
            }
            return
        }

        val totalRouteMeters = cumulativeDistances.lastOrNull() ?: 0.0
        val remainingRouteMeters = (totalRouteMeters - progressMeters).coerceAtLeast(0.0)
        val destinationDistance = PedestrianRouteData.distance(
            RoutePoint(location.latitude, location.longitude),
            RoutePoint(currentRoute.destinationLatitude, currentRoute.destinationLongitude)
        )

        if (destinationDistance <= 20.0 && remainingRouteMeters <= 25.0) {
            say("आप मंजिल पर पहुँच गए हैं। आसपास की स्थिति स्वयं जाँचें।")
            stopNavigation()
            return
        }

        if (!firstFixHandled) {
            firstFixHandled = true
            val firstInstruction = currentRoute.maneuvers.firstOrNull()?.instruction ?: "सुरक्षित तरीके से रास्ते पर आगे बढ़ें।"
            maneuverIndex = if (currentRoute.maneuvers.size > 1) 1 else currentRoute.maneuvers.size
            announcedStage = 0
            lastGuidanceAnnouncementMs = SystemClock.elapsedRealtime()
            lastGuidanceProgressMeters = progressMeters
            val next = currentRoute.maneuvers.getOrNull(maneuverIndex)
            if (next != null) {
                val targetIndex = next.beginIndex.coerceIn(0, cumulativeDistances.lastIndex)
                val distanceToNext = (cumulativeDistances[targetIndex] - progressMeters).coerceAtLeast(0.0)
                say("रास्ता शुरू। " + firstInstruction + " अगला निर्देश: " + next.instruction + "। यह मोड़ लगभग " + distanceToNext.roundToInt() + " मीटर बाद है।")
            } else {
                say("रास्ता शुरू। " + firstInstruction + " मंजिल तक लगभग " + remainingRouteMeters.roundToInt() + " मीटर बाकी हैं।")
            }
            return
        }

        val nextManeuver = currentRoute.maneuvers.getOrNull(maneuverIndex)
        if (nextManeuver != null) {
            val targetIndex = nextManeuver.beginIndex.coerceIn(0, currentRoute.points.lastIndex)
            val targetMeters = cumulativeDistances.getOrElse(targetIndex) { totalRouteMeters }
            val remaining = (targetMeters - progressMeters).coerceAtLeast(0.0)
            val stage = when {
                remaining <= 8.0 -> 3
                remaining <= 30.0 -> 2
                remaining <= 100.0 -> 1
                else -> 0
            }
            if (stage == 0 && offRouteCount == 0) {
                maybeAnnounceStraightGuidance(
                    "लोकेशन अपडेट। अगले मोड़ तक लगभग ${remaining.roundToInt()} मीटर बाकी हैं। सीधे चलते रहें।"
                )
            }
            if (stage > announcedStage) {
                when (stage) {
                    1 -> say("लगभग " + remaining.roundToInt() + " मीटर बाद " + nextManeuver.instruction)
                    2 -> say("अब लगभग " + remaining.roundToInt() + " मीटर बाकी हैं। " + nextManeuver.instruction)
                    3 -> {
                        say("अब मुड़ें। " + nextManeuver.instruction)
                        maneuverIndex++
                        announcedStage = 0
                        lastGuidanceAnnouncementMs = SystemClock.elapsedRealtime()
                        lastGuidanceProgressMeters = progressMeters
                    }
                }
                if (stage < 3) announcedStage = stage
            }
        } else {
            val stage = when {
                remainingRouteMeters <= 8.0 -> 3
                remainingRouteMeters <= 30.0 -> 2
                remainingRouteMeters <= 100.0 -> 1
                else -> 0
            }
            if (stage == 0 && offRouteCount == 0) {
                maybeAnnounceStraightGuidance(
                    "लोकेशन अपडेट। मंजिल तक लगभग ${remainingRouteMeters.roundToInt()} मीटर बाकी हैं। सीधे चलते रहें।"
                )
            }
            if (stage > announcedStage) {
                when (stage) {
                    1 -> say("मंजिल तक लगभग " + remainingRouteMeters.roundToInt() + " मीटर बाकी हैं।")
                    2 -> say("मंजिल तक अब लगभग " + remainingRouteMeters.roundToInt() + " मीटर बाकी हैं।")
                    3 -> say("मंजिल बहुत पास है। आसपास की स्थिति जाँचकर आगे बढ़ें।")
                }
                announcedStage = stage
            }
        }
    }

    private fun maybeAnnounceStraightGuidance(message: String) {
        val now = SystemClock.elapsedRealtime()
        val movedEnough = progressMeters - lastGuidanceProgressMeters >= 20.0
        val timeElapsed = now - lastGuidanceAnnouncementMs >= 25000L
        if (movedEnough || timeElapsed) {
            say(message)
            lastGuidanceAnnouncementMs = now
            lastGuidanceProgressMeters = progressMeters
        }
    }

    private fun buildCumulativeDistances(points: List<RoutePoint>): List<Double> {
        if (points.isEmpty()) return emptyList()
        val result = ArrayList<Double>(points.size)
        var total = 0.0
        result.add(total)
        for (i in 1 until points.size) {
            total += PedestrianRouteData.distance(points[i - 1], points[i])
            result.add(total)
        }
        return result
    }

    private fun nearestRoutePoint(
        points: List<RoutePoint>,
        cumulative: List<Double>,
        latitude: Double,
        longitude: Double,
        accuracy: Float
    ): RouteMatch {
        if (points.size < 2 || cumulative.size < 2) return RouteMatch(0, 0.0, Double.MAX_VALUE)
        val lowerMeters = (progressMeters - 15.0).coerceAtLeast(0.0)
        val forwardWindow = maxOf(40.0, minOf(70.0, accuracy.toDouble() * 1.2))
        val upperMeters = progressMeters + forwardWindow
        var start = progressIndex.coerceIn(0, points.lastIndex - 1)
        while (start > 0 && cumulative[start] > lowerMeters) start--
        var end = progressIndex.coerceIn(0, points.lastIndex - 1)
        while (end < points.lastIndex - 1 && cumulative[end + 1] < upperMeters) end++
        end = maxOf(end, minOf(points.lastIndex - 1, progressIndex + 1))

        val latitudeScale = 111320.0
        val longitudeScale = 111320.0 * cos(Math.toRadians(latitude))
        var bestIndex = start
        var bestProgress = progressMeters
        var bestDistance = Double.MAX_VALUE

        for (index in start..end) {
            val a = points[index]
            val b = points[index + 1]
            val ax = (a.longitude - longitude) * longitudeScale
            val ay = (a.latitude - latitude) * latitudeScale
            val bx = (b.longitude - longitude) * longitudeScale
            val by = (b.latitude - latitude) * latitudeScale
            val dx = bx - ax
            val dy = by - ay
            val lengthSquared = dx * dx + dy * dy
            val fraction = if (lengthSquared <= 0.0001) 0.0 else ((-(ax * dx + ay * dy)) / lengthSquared).coerceIn(0.0, 1.0)
            val projectedX = ax + fraction * dx
            val projectedY = ay + fraction * dy
            val distance = sqrt(projectedX * projectedX + projectedY * projectedY)
            if (distance < bestDistance) {
                bestDistance = distance
                bestIndex = index
                bestProgress = cumulative[index] + fraction * (cumulative[index + 1] - cumulative[index])
            }
        }
        return RouteMatch(bestIndex, bestProgress, bestDistance)
    }

    private fun say(message: String) {
        // Keep navigation speech owned by this foreground service. It must continue
        // when MainActivity is visible, hidden, or the screen is locked.
        synchronized(pendingSpeech) {
            if (ready && ::tts.isInitialized) {
                tts.speak(message, TextToSpeech.QUEUE_FLUSH, null, "blind-assistant-nav-" + System.nanoTime())
            } else {
                pendingSpeech.clear()
                pendingSpeech.addLast(message)
            }
        }
    }

    private fun speakNow(message: String) {
        if (::tts.isInitialized && ready) tts.speak(message, TextToSpeech.QUEUE_ADD, null, "blind-assistant-" + System.nanoTime())
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, "पैदल नेविगेशन", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }

    private fun notification(): Notification {
        val openIntent = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stopIntent = PendingIntent.getService(this, 2, Intent(this, NavigationService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_directions)
            .setContentTitle("Blind Assistant")
            .setContentText("पैदल नेविगेशन चालू है")
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "यात्रा रोकें", stopIntent)
            .build()
    }

    private fun stopNavigation() {
        try { locationManager.removeUpdates(this) } catch (_: Exception) {}
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}
    @Deprecated("Deprecated")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onDestroy() {
        try { locationManager.removeUpdates(this) } catch (_: Exception) {}
        if (::tts.isInitialized) { tts.stop(); tts.shutdown() }
        worker.shutdownNow()
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        @Volatile var activityVisible = false
        const val EXTRA_ROUTE = "route_json"
        const val ACTION_STOP = "indian.voice.navigator.STOP_NAVIGATION"
        const val ACTION_SPEAK = "indian.voice.navigator.SPEAK"
        const val EXTRA_SPEECH = "speech_text"
        private const val CHANNEL = "blind_assistant_nav"
        private const val NOTIFICATION_ID = 7801
    }
}
