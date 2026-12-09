package indian.voice.navigator

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray

class MainActivity : Activity() {
    private lateinit var destinationInput: EditText
    private lateinit var savedList: LinearLayout
    private lateinit var statusText: TextView

    private val preferences by lazy {
        getSharedPreferences("voice_navigator", MODE_PRIVATE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildAccessibleScreen()
        renderSavedDestinations()
    }

    private fun buildAccessibleScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }

        val title = TextView(this).apply {
            text = "Indian Voice Navigator"
            textSize = 26f
            contentDescription = "Indian Voice Navigator"
        }
        root.addView(title, matchWidth())

        val intro = TextView(this).apply {
            text = "दृष्टिबाधित लोगों के लिए आवाज़ से रास्ता बताने वाला सहायक"
            textSize = 18f
            setPadding(0, dp(12), 0, dp(20))
        }
        root.addView(intro, matchWidth())

        val destinationLabel = TextView(this).apply {
            text = "मंज़िल का नाम या पता लिखें"
            textSize = 18f
        }
        root.addView(destinationLabel, matchWidth())

        destinationInput = EditText(this).apply {
            hint = "जैसे: रेलवे स्टेशन"
            singleLine = true
            textSize = 18f
            contentDescription = "मंज़िल का नाम या पता"
        }
        root.addView(destinationInput, matchWidth())

        val saveButton = Button(this).apply {
            text = "मंज़िल का नाम सेव करें"
            setOnClickListener { saveDestinationName() }
        }
        root.addView(saveButton, matchWidth())

        statusText = TextView(this).apply {
            text = "अभी यह शुरुआती ढाँचा है। GPS Route और Voice Navigation अगले चरणों में जोड़े जाएँगे।"
            textSize = 16f
            setPadding(0, dp(16), 0, dp(20))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        root.addView(statusText, matchWidth())

        val savedTitle = TextView(this).apply {
            text = "मेरी सेव की गई मंज़िलें"
            textSize = 20f
            setPadding(0, dp(8), 0, dp(8))
        }
        root.addView(savedTitle, matchWidth())

        savedList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(savedList, matchWidth())

        val startButton = Button(this).apply {
            text = "Start Journey"
            setOnClickListener {
                announce("Navigation अभी तैयार किया जा रहा है। अभी यात्रा शुरू नहीं हुई है।")
            }
        }
        root.addView(startButton, matchWidth())

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(root)
        }
        setContentView(scroll)
    }

    private fun saveDestinationName() {
        val name = destinationInput.text.toString().trim()
        if (name.isEmpty()) {
            destinationInput.error = "पहले मंज़िल का नाम लिखें"
            destinationInput.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED)
            return
        }

        val destinations = readDestinations()
        if (destinations.none { it.equals(name, ignoreCase = true) }) {
            destinations.add(name)
            writeDestinations(destinations)
        }

        destinationInput.text.clear()
        renderSavedDestinations()
        announce("मंज़िल का नाम इस फोन में सेव हो गया है। अभी इसका GPS रास्ता सेव नहीं हुआ है।")
    }

    private fun renderSavedDestinations() {
        savedList.removeAllViews()
        val destinations = readDestinations()
        if (destinations.isEmpty()) {
            savedList.addView(TextView(this).apply {
                text = "अभी कोई मंज़िल सेव नहीं है।"
                textSize = 16f
            })
            return
        }

        destinations.forEach { destination ->
            val item = Button(this).apply {
                text = destination
                contentDescription = "$destination. चुनने के लिए डबल टैप करें। हटाने के लिए देर तक दबाएँ।"
                setOnClickListener {
                    destinationInput.setText(destination)
                    destinationInput.setSelection(destinationInput.text.length)
                    announce("$destination चुना गया।")
                }
                setOnLongClickListener {
                    val updated = readDestinations().filterNot { it == destination }
                    writeDestinations(updated)
                    renderSavedDestinations()
                    announce("$destination हटाया गया।")
                    true
                }
            }
            savedList.addView(item, matchWidth())
        }
    }

    private fun readDestinations(): MutableList<String> {
        val json = preferences.getString("saved_destination_names", "[]") ?: "[]"
        return try {
            val array = JSONArray(json)
            MutableList(array.length()) { index -> array.optString(index) }
                .filter { it.isNotBlank() }
                .toMutableList()
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    private fun writeDestinations(destinations: List<String>) {
        val array = JSONArray()
        destinations.forEach { destination -> array.put(destination) }
        preferences.edit().putString("saved_destination_names", array.toString()).apply()
    }

    private fun announce(message: String) {
        statusText.text = message
        statusText.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_ANNOUNCEMENT)
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun matchWidth() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    )

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
