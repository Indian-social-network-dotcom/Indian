package indian.voice.navigator

import android.app.Activity
import android.Manifest
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.Handler
import android.os.Build
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.widget.Toast
import android.speech.tts.TextToSpeech
import android.media.AudioAttributes
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.io.IOException
import java.net.HttpURLConnection
import java.net.UnknownHostException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : Activity(), TextToSpeech.OnInitListener {
    private enum class Page { HOME, RESULTS, SAVED }

    private lateinit var root: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var destinationInput: EditText
    private lateinit var content: LinearLayout
    private lateinit var tts: TextToSpeech
    private lateinit var searchExecutor: ExecutorService

    private var page = Page.HOME
    private var selectedPlace: SavedPlace? = null
    private var searchResults: List<SavedPlace> = emptyList()
    private var ttsReady = false
    private val pendingSpeech = ArrayDeque<String>()
    private var pendingCurrentLocation = false
    private var currentLocation: Location? = null
    private var pendingJourneyDestination: SavedPlace? = null
    private var journeyLocationListener: LocationListener? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var journeyTimeout: Runnable? = null

    private val navigationSpeechReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val message = intent?.getStringExtra(NavigationService.EXTRA_SPEECH) ?: return
            speak(message)
        }
    }

    private val preferences by lazy {
        getSharedPreferences("voice_navigator", MODE_PRIVATE)
    }

    private class PlaceSearchHttpException(val code: Int) : IOException("HTTP $code")

    private data class SavedPlace(
        val name: String,
        val address: String,
        val latitude: Double,
        val longitude: Double
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this, this)
        tts.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        searchExecutor = Executors.newSingleThreadExecutor()
        showHome()
        speak("Blind Assistant खुल गया है। मंज़िल का नाम या पता लिखें।")
    }

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        var result = tts.setLanguage(Locale("hi", "IN"))
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            result = tts.setLanguage(Locale.getDefault())
        }
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            result = tts.setLanguage(Locale.US)
        }
        ttsReady = result != TextToSpeech.LANG_MISSING_DATA &&
            result != TextToSpeech.LANG_NOT_SUPPORTED
        if (ttsReady) {
            tts.setSpeechRate(0.95f)
            synchronized(pendingSpeech) {
                while (pendingSpeech.isNotEmpty()) {
                    val message = pendingSpeech.removeFirst()
                    tts.speak(message, TextToSpeech.QUEUE_ADD, null, "navigator-" + System.nanoTime())
                }
            }
            speak("Blind Assistant खुल गया है। Type Your Location में मंज़िल का नाम लिखें और Next दबाएँ।")
        }
    }

    private fun showHome() {
        page = Page.HOME
        val screen = newScreen("Blind Assistant")
        destinationInput = EditText(this).apply {
            hint = "Type Your Location"
            contentDescription = "Type Your Location. मंज़िल का नाम या पता लिखें।"
            textSize = 19f
            setSingleLine(true)
        }
        screen.addView(destinationInput, matchWidth())

        screen.addView(actionButton("Next. जगह खोजें") {
            val query = destinationInput.text.toString().trim()
            if (query.isBlank()) {
                destinationInput.error = "पहले जगह का नाम लिखें"
                speak("पहले मंज़िल का नाम लिखें।")
                destinationInput.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED)
            } else {
                searchPlaces(query)
            }
        })

        screen.addView(actionButton("Save Your Current Location. अभी की जगह सेव करें") {
            getCurrentLocationForSaving()
        })

        screen.addView(actionButton("Your Saved Locations. पहले से सेव जगहें") {
            showSavedLocations()
        })
        setScreen(screen)
    }


    // Distinguish an unavailable internet connection from a place-search service failure.
    private fun internetUnavailableMessage(): String? {
        val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = manager.activeNetwork
            ?: return "फोन में अभी Wi-Fi या Mobile Data का नेटवर्क कनेक्शन नहीं है।"
        val capabilities = manager.getNetworkCapabilities(network)
            ?: return "फोन का नेटवर्क कनेक्शन उपलब्ध नहीं है। Wi-Fi या Mobile Data जाँचें।"
        if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            return "Wi-Fi या Mobile Data जुड़ा है, लेकिन इंटरनेट सुविधा उपलब्ध नहीं है।"
        }
        if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
            return "फोन का नेटवर्क जुड़ा है, लेकिन Android अभी इंटरनेट की उपलब्धता की पुष्टि नहीं कर पाया।"
        }
        return null
    }


    private fun getCurrentLocationForSaving() {
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            pendingCurrentLocation = true
            requestPermissions(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                4101
            )
            return
        }
        val manager = getSystemService(LOCATION_SERVICE) as LocationManager
        val providers = manager.getProviders(true).filter {
            it == LocationManager.GPS_PROVIDER || it == LocationManager.NETWORK_PROVIDER
        }
        if (providers.isEmpty()) {
            announce("फोन की Location सुविधा बंद है। कृपया Location चालू करके फिर कोशिश करें।")
            return
        }
        announce("आपकी अभी की जगह पता की जा रही है। फोन को कुछ समय दें।")
        var best: Location? = null
        try {
            for (provider in providers) {
                val last = manager.getLastKnownLocation(provider)
                if (last != null && (best == null || last.accuracy < best!!.accuracy)) best = last
            }
        } catch (_: SecurityException) {
            announce("लोकेशन की अनुमति नहीं मिली।")
            return
        }
        if (best != null && best!!.accuracy <= 100f) {
            reverseGeocodeAndShow(best!!)
            return
        }
        var received = false
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (received) return
                received = true
                try { manager.removeUpdates(this) } catch (_: Exception) {}
                reverseGeocodeAndShow(location)
            }
            @Deprecated("Deprecated by Android")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }
        try {
            for (provider in providers) manager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
        } catch (_: SecurityException) {
            announce("फोन की लोकेशन पढ़ने की अनुमति नहीं मिली।")
        } catch (_: Exception) {
            announce("अभी GPS लोकेशन नहीं मिल सकी। खुले स्थान पर जाकर फिर कोशिश करें।")
        }
    }

    private fun reverseGeocodeAndShow(location: Location) {
        currentLocation = location
        searchExecutor.execute {
            var address = ""
            try {
                if (Geocoder.isPresent()) {
                    @Suppress("DEPRECATION")
                    val results = Geocoder(this, Locale.getDefault()).getFromLocation(
                        location.latitude, location.longitude, 1
                    )
                    address = results?.firstOrNull()?.getAddressLine(0).orEmpty()
                }
            } catch (_: Exception) {}
            if (address.isBlank()) {
                address = "Latitude ${location.latitude}, Longitude ${location.longitude}"
            }
            val resolvedAddress = address
            runOnUiThread {
                destinationInput.setText(resolvedAddress)
                val place = SavedPlace("Your Current Location", resolvedAddress, location.latitude, location.longitude)
                selectedPlace = place
                showCurrentLocationConfirmation(place, location.accuracy)
            }
        }
    }

    private fun showCurrentLocationConfirmation(place: SavedPlace, accuracy: Float) {
        page = Page.RESULTS
        val screen = newScreen("Your Location")
        screen.addView(textView("आपकी वर्तमान लोकेशन: ${place.address}"))
        screen.addView(textView("GPS की अनुमानित सटीकता: ${accuracy.toInt()} मीटर।"))
        screen.addView(actionButton("Save. इस लोकेशन को सेव करें") { savePlace(place) })
        screen.addView(actionButton("दोबारा लोकेशन पता करें") { getCurrentLocationForSaving() })
        screen.addView(actionButton("वापस जाएँ") { showHome() })
        setScreen(screen)
        speak("आपकी वर्तमान लोकेशन मिली है। ${place.address}। GPS की अनुमानित सटीकता ${accuracy.toInt()} मीटर है। सेव करने से पहले पता सुनकर पुष्टि करें।")
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 4101) {
            pendingCurrentLocation = false
            if (grantResults.any { it == PackageManager.PERMISSION_GRANTED }) {
                getCurrentLocationForSaving()
            } else {
                announce("वर्तमान लोकेशन सेव करने के लिए Location की अनुमति जरूरी है।")
            }
        }
        if (requestCode == 4102) {
            val destination = pendingJourneyDestination
            if (grantResults.any { it == PackageManager.PERMISSION_GRANTED } && destination != null) {
                startPedestrianJourney(destination)
            } else {
                pendingJourneyDestination = null
                announce("पैदल नेविगेशन के लिए Location की अनुमति जरूरी है।")
            }
        }
    }

    private fun searchPlaces(query: String) {
        val connectivityMessage = internetUnavailableMessage()
        if (connectivityMessage != null) {
            announce(connectivityMessage)
            return
        }
        statusText.text = "जगह खोजी जा रही है। कृपया इंतज़ार करें।"
        speak("$query खोजा जा रहा है।")

        // Photon uses OpenStreetMap place data and supports fuzzy text matching.
        // Always show candidates; never silently select or save a result.
        searchExecutor.execute {
            var connection: HttpURLConnection? = null
            try {
                val encodedQuery = URLEncoder.encode(query, "UTF-8")
                val endpoint = URL("https://photon.komoot.io/api/?q=$encodedQuery&limit=10&lang=en")
                connection = (endpoint.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 12000
                    readTimeout = 15000
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "IndianVoiceNavigator/0.1 (Android accessibility navigation app)")
                }
                val responseCode = connection.responseCode
                if (responseCode !in 200..299) {
                    throw PlaceSearchHttpException(responseCode)
                }
                val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val features = JSONObject(body).optJSONArray("features") ?: JSONArray()
                val places = buildList {
                    for (index in 0 until features.length()) {
                        val feature = features.optJSONObject(index) ?: continue
                        val properties = feature.optJSONObject("properties") ?: continue
                        val geometry = feature.optJSONObject("geometry") ?: continue
                        val coordinates = geometry.optJSONArray("coordinates") ?: continue
                        if (coordinates.length() < 2) continue
                        val longitude = coordinates.optDouble(0, Double.NaN)
                        val latitude = coordinates.optDouble(1, Double.NaN)
                        if (!latitude.isFinite() || !longitude.isFinite()) continue

                        val name = properties.optString("name").takeIf { it.isNotBlank() }
                            ?: properties.optString("street").takeIf { it.isNotBlank() }
                            ?: properties.optString("city").takeIf { it.isNotBlank() }
                            ?: query
                        val addressParts = listOf(
                            properties.optString("housenumber"),
                            properties.optString("street"),
                            properties.optString("locality"),
                            properties.optString("district"),
                            properties.optString("city"),
                            properties.optString("county"),
                            properties.optString("state"),
                            properties.optString("postcode"),
                            properties.optString("country")
                        ).filter { it.isNotBlank() }.distinct()
                        val address = if (addressParts.isNotEmpty()) addressParts.joinToString(", ") else name
                        add(SavedPlace(name, address, latitude, longitude))
                    }
                }.distinctBy {
                    "${"%.5f".format(Locale.US, it.latitude)},${"%.5f".format(Locale.US, it.longitude)}"
                }

                runOnUiThread {
                    if (places.isEmpty()) {
                        announce("इस नाम से कोई संभावित जगह नहीं मिली। नाम की स्पेलिंग बदलकर, पास का इलाका या पूरा पता लिखकर फिर कोशिश करें।")
                    } else {
                        searchResults = places
                        showSearchResults(query, places)
                    }
                }
            } catch (error: Exception) {
                val message = when (error) {
                    is UnknownHostException -> "फोन में इंटरनेट उपलब्ध है, लेकिन जगह खोज सर्वर का पता नहीं मिल रहा। कुछ देर बाद फिर कोशिश करें।"
                    is SocketTimeoutException -> "जगह खोज सर्वर से जवाब आने में बहुत समय लग रहा है। यह सर्वर या नेटवर्क की देरी हो सकती है। थोड़ी देर बाद फिर कोशिश करें।"
                    is SSLException -> "जगह खोज सर्वर से सुरक्षित कनेक्शन नहीं बन पाया। यह सर्वर की सुरक्षा कनेक्शन समस्या है।"
                    is PlaceSearchHttpException -> when (error.code) {
                        429 -> "जगह खोज सर्वर ने कुछ समय के लिए अनुरोध सीमित कर दिए हैं। थोड़ी देर बाद फिर कोशिश करें।"
                        in 500..599 -> "जगह खोज सर्वर अभी ठीक से काम नहीं कर रहा। आपका इंटरनेट चालू हो सकता है। थोड़ी देर बाद फिर कोशिश करें।"
                        else -> "जगह खोज सर्वर ने अनुरोध स्वीकार नहीं किया। त्रुटि कोड ${error.code}।"
                    }
                    is IOException -> "इंटरनेट से जुड़ी तकनीकी समस्या के कारण जगह खोज पूरी नहीं हुई। कनेक्शन चालू है या नहीं, और फिर कुछ देर बाद कोशिश करें।"
                    else -> "जगह खोजते समय तकनीकी समस्या हुई। कृपया दोबारा कोशिश करें।"
                }
                runOnUiThread { announce(message) }
            } finally {
                connection?.disconnect()
            }
        }
    }

    private fun showSearchResults(query: String, places: List<SavedPlace>) {
        page = Page.RESULTS
        val screen = newScreen("मिली हुई जगह की पुष्टि करें")
        screen.addView(textView("आपने लिखा: $query"))
        screen.addView(textView("नीचे मिली जगहें आवाज़ में भी बताई जाएँगी। सही जगह चुनें।"))
        places.forEachIndexed { index, place ->
            screen.addView(actionButton("विकल्प ${index + 1}: ${place.name}. ${place.address}") {
                selectedPlace = place
                showPlaceConfirmation(place)
            })
        }
        screen.addView(actionButton("वापस जाएँ") { showHome() })
        setScreen(screen)
        speakPlaces(places)
    }

    private fun speakPlaces(places: List<SavedPlace>) {
        val message = buildString {
            append("कुल ${places.size} जगहें मिली हैं। ")
            places.forEachIndexed { index, place ->
                append("विकल्प ${index + 1}: ${place.name}, ${place.address}. ")
            }
            append("सही जगह चुनने के लिए उसके विकल्प पर डबल टैप करें।")
        }
        speak(message)
    }

    private fun showPlaceConfirmation(place: SavedPlace) {
        page = Page.RESULTS
        val screen = newScreen("जगह की पुष्टि")
        screen.addView(textView("चुनी गई जगह: ${place.name}"))
        screen.addView(textView("पूरा पता: ${place.address}"))
        screen.addView(textView("क्या यही आपकी मंज़िल है? पहले आवाज़ में पता सुनें, फिर सेव करें या यात्रा शुरू करें।"))
        screen.addView(actionButton("जगह का पता दोबारा सुनें") {
            speak("क्या आप ${place.name}, ${place.address} वाली जगह पर जाना चाहते हैं?")
        })
        screen.addView(actionButton("Save Location. जगह सेव करें") {
            savePlace(place)
        })
        screen.addView(actionButton("Start Journey. पैदल यात्रा शुरू करें") {
            startPedestrianJourney(place)
        })
        screen.addView(actionButton("दूसरी जगह चुनें") { showSearchResults(destinationInput.text.toString(), searchResults) })
        screen.addView(actionButton("वापस जाएँ") { showHome() })
        setScreen(screen)
        speak("क्या आप ${place.name}, ${place.address} वाली जगह पर जाना चाहते हैं? जगह सेव करने या यात्रा शुरू करने से पहले पते की पुष्टि करें।")
    }

    private fun startPedestrianJourney(place: SavedPlace) {
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            pendingJourneyDestination = place
            requestPermissions(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                4102
            )
            return
        }
        val manager = getSystemService(LOCATION_SERVICE) as LocationManager
        val provider = when {
            manager.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> {
                announce("फोन की Location बंद है। इसे चालू करके फिर यात्रा शुरू करें।")
                return
            }
        }
        pendingJourneyDestination = place
        journeyLocationListener?.let { try { manager.removeUpdates(it) } catch (_: Exception) {} }
        journeyTimeout?.let { mainHandler.removeCallbacks(it) }
        announce("यात्रा शुरू करने से पहले आपकी वर्तमान GPS लोकेशन ली जा रही है।")
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                manager.removeUpdates(this)
                journeyLocationListener = null
                journeyTimeout?.let { mainHandler.removeCallbacks(it) }
                journeyTimeout = null
                val destination = pendingJourneyDestination ?: return
                pendingJourneyDestination = null
                if (location.accuracy > 60f) {
                    announce("GPS की सटीकता अभी कम है। खुले स्थान पर जाकर फिर कोशिश करें।")
                    return
                }
                requestPedestrianRoute(location, destination)
            }
            @Deprecated("Deprecated")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }
        journeyLocationListener = listener
        journeyTimeout = Runnable {
            try { manager.removeUpdates(listener) } catch (_: Exception) {}
            journeyLocationListener = null
            pendingJourneyDestination = null
            announce("20 सेकंड में GPS लोकेशन नहीं मिली। खुले स्थान पर जाकर दोबारा कोशिश करें।")
        }
        mainHandler.postDelayed(journeyTimeout!!, 20000L)
        try {
            manager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
        } catch (_: Exception) {
            journeyTimeout?.let { mainHandler.removeCallbacks(it) }
            journeyTimeout = null
            journeyLocationListener = null
            announce("GPS लोकेशन नहीं मिल सकी।")
        }
    }

    private fun requestPedestrianRoute(origin: Location, destination: SavedPlace) {
        announce("Blind Assistant आपके लिए पैदल रास्ता खोज रहा है।")
        searchExecutor.execute {
            try {
                val route = PedestrianRouteData.fetch(
                    origin.latitude, origin.longitude,
                    destination.latitude, destination.longitude
                )
                runOnUiThread { showPedestrianRouteReady(destination, route) }
            } catch (error: Exception) {
                val reason = error.message ?: "रूट सर्वर से जवाब नहीं मिला"
                runOnUiThread {
                    announce("पैदल रास्ता नहीं मिल सका। $reason। अभी यात्रा शुरू न करें।")
                }
            }
        }
    }

    private fun showPedestrianRouteReady(destination: SavedPlace, route: PedestrianRouteData) {
        page = Page.RESULTS
        val screen = newScreen("पैदल रास्ता तैयार")
        val distance = route.points.zipWithNext().sumOf { (a, b) -> PedestrianRouteData.distance(a, b) }
        screen.addView(textView("मंजिल: ${destination.name}. ${destination.address}"))
        screen.addView(textView("पैदल रास्ते की अनुमानित दूरी: ${distance.toInt()} मीटर।"))
        screen.addView(textView("Blind निर्देश उपलब्ध हैं, लेकिन GPS और OpenStreetMap डेटा में गलती हो सकती है। यह ऐप सड़क, गड्ढे या ट्रैफिक की सुरक्षा की गारंटी नहीं देता।"))
        screen.addView(actionButton("Confirm and Start. पुष्टि करके यात्रा शुरू करें") {
            val serviceIntent = Intent(this, NavigationService::class.java)
                .putExtra(NavigationService.EXTRA_ROUTE, route.toJson())
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(serviceIntent)
                else startService(serviceIntent)
                statusText.text = "नेविगेशन सेवा शुरू की गई है। निर्देशों की आवाज़ की प्रतीक्षा करें।"
            } catch (_: Exception) {
                announce("नेविगेशन सेवा शुरू नहीं हो सकी।")
            }
        })
        screen.addView(actionButton("रद्द करें") { showPlaceConfirmation(destination) })
        setScreen(screen)
        speak("पैदल रास्ता तैयार है। अनुमानित दूरी ${distance.toInt()} मीटर है। शुरू करने से पहले सुरक्षा चेतावनी सुनें।")
    }

    private fun savePlace(place: SavedPlace) {
        val saved = readPlaces().toMutableList()
        val exists = saved.any {
            kotlin.math.abs(it.latitude - place.latitude) < 0.00001 &&
                kotlin.math.abs(it.longitude - place.longitude) < 0.00001
        }
        if (!exists) {
            saved.add(place)
            writePlaces(saved)
            announce("${place.name}, ${place.address} आपकी सेव की गई जगहों में जोड़ दी गई है।")
        } else {
            announce("यह जगह पहले से सेव है।")
        }
    }

    private fun showSavedLocations() {
        page = Page.SAVED
        val screen = newScreen("Your Saved Locations")
        screen.addView(actionButton("Back. वापस जाएँ") { showHome() })
        val places = readPlaces()
        if (places.isEmpty()) {
            screen.addView(textView("अभी कोई जगह सेव नहीं है।"))
            speak("आपकी सेव की गई जगहों की सूची खाली है।")
        } else {
            screen.addView(textView("आपकी सेव की गई जगहें। किसी जगह को चुनने के लिए डबल टैप करें। हटाने के लिए देर तक दबाएँ।"))
            places.forEach { place ->
                val item = actionButton("${place.name}. ${place.address}") {
                    selectedPlace = place
                    showPlaceConfirmation(place)
                }
                item.setOnLongClickListener {
                    writePlaces(readPlaces().filterNot { it.latitude == place.latitude && it.longitude == place.longitude })
                    showSavedLocations()
                    speak("${place.name} सेव की गई जगहों से हटा दी गई है।")
                    true
                }
                screen.addView(item)
            }
        }
        setScreen(screen)
        if (places.isNotEmpty()) {
            speak("आपकी सेव की गई जगहें। " + places.mapIndexed { i, p -> "नंबर ${i + 1}: ${p.name}, ${p.address}." }.joinToString(" "))
        }
    }

    private fun readPlaces(): List<SavedPlace> {
        val raw = preferences.getString("saved_destination_names", "[]") ?: "[]"
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val value = array.opt(i)
                    if (value is JSONObject) {
                        add(SavedPlace(
                            value.optString("name"),
                            value.optString("address"),
                            value.optDouble("latitude", Double.NaN),
                            value.optDouble("longitude", Double.NaN)
                        ))
                    } else if (value is String && value.isNotBlank()) {
                        // Keep older name-only saves visible; they need a fresh map search before navigation.
                        add(SavedPlace(value, "पता दोबारा खोजने की जरूरत है", Double.NaN, Double.NaN))
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writePlaces(places: List<SavedPlace>) {
        val array = JSONArray()
        places.forEach { place ->
            array.put(JSONObject().apply {
                put("name", place.name)
                put("address", place.address)
                put("latitude", if (place.latitude.isFinite()) place.latitude else JSONObject.NULL)
                put("longitude", if (place.longitude.isFinite()) place.longitude else JSONObject.NULL)
            })
        }
        preferences.edit().putString("saved_destination_names", array.toString()).apply()
    }

    private fun newScreen(heading: String): LinearLayout {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(24))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        root.addView(textView(heading, 25f))
        statusText = textView("", 16f)
        statusText.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        root.addView(statusText, matchWidth())
        return root
    }

    private fun textView(value: String, size: Float = 18f) = TextView(this).apply {
        text = value
        textSize = size
        setPadding(0, dp(10), 0, dp(10))
    }

    private fun actionButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        contentDescription = label
        textSize = 17f
        setOnClickListener {
            speak(label)
            action()
        }
    }

    private fun setScreen(screen: LinearLayout) {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(screen)
        }
        setContentView(scroll)
    }

    private fun announce(message: String) {
        statusText.text = message
        statusText.announceForAccessibility(message)
        speak(message)
    }

    private fun speak(message: String) {
        synchronized(pendingSpeech) {
            if (ttsReady) {
                tts.speak(message, TextToSpeech.QUEUE_ADD, null, "navigator-" + System.nanoTime())
            } else {
                if (pendingSpeech.size >= 20) pendingSpeech.removeFirst()
                pendingSpeech.addLast(message)
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        when (page) {
            Page.HOME -> super.onBackPressed()
            Page.SAVED, Page.RESULTS -> showHome()
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = android.content.IntentFilter(NavigationService.ACTION_SPEAK)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(navigationSpeechReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(navigationSpeechReceiver, filter)
        }
        NavigationService.activityVisible = true
    }

    override fun onStop() {
        NavigationService.activityVisible = false
        try { unregisterReceiver(navigationSpeechReceiver) } catch (_: Exception) {}
        super.onStop()
    }

    override fun onDestroy() {
        if (::searchExecutor.isInitialized) searchExecutor.shutdownNow()
        if (::tts.isInitialized) {
            tts.stop()
            tts.shutdown()
        }
        super.onDestroy()
    }

    private fun matchWidth() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    )

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}