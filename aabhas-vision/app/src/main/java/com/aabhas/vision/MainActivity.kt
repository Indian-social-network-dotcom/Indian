package com.aabhas.vision

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.accessibilityservice.AccessibilityServiceInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var statusText: TextView
    private lateinit var lastEventText: TextView
    private lateinit var shortcutSwitch: Switch

    private val diagnostics by lazy {
        getSharedPreferences("aabhas_vision_diagnostics", MODE_PRIVATE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(28), dp(24), dp(32))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }

        fun addLine(
            value: String,
            size: Float,
            top: Int = 0,
            bottom: Int = 8,
            bold: Boolean = false,
            heading: Boolean = false
        ) {
            val line = TextView(this).apply {
                text = value
                textSize = size
                setPadding(0, dp(top), 0, dp(bottom))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                isFocusable = true
                isFocusableInTouchMode = false
                if (android.os.Build.VERSION.SDK_INT >= 28) {
                    isScreenReaderFocusable = true
                    setAccessibilityHeading(heading)
                }
                if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            content.addView(line)
        }

        addLine("Aabhas Vision", 30f, bottom = 8, bold = true, heading = true)
        addLine("Neckband Shortcut Controller for TalkBack", 17f, bottom = 24)

        addLine("YOUR THREE NECKBAND BUTTONS", 21f, bottom = 16, bold = true, heading = true)

        addLine("Top button: Volume Plus (+)", 19f, bottom = 8, bold = true, heading = true)
        addLine("Single press: Next accessible item", 17f)
        addLine("Double press: Back", 17f)
        addLine("Long press: Increase media volume", 17f, bottom = 20)

        addLine("Middle button: Play / Pause", 19f, bottom = 8, bold = true, heading = true)
        addLine("Single press: Activate focused item", 17f)
        addLine("Double press: Play or pause media", 17f)
        addLine("Long press: Select focused item", 17f, bottom = 20)

        addLine("Bottom button: Volume Minus (-)", 19f, bottom = 8, bold = true, heading = true)
        addLine("Single press: Previous accessible item", 17f)
        addLine("Double press: Home", 17f)
        addLine("Long press: Decrease media volume", 17f, bottom = 24)

        addLine("SHORTCUT CONTROL", 21f, bottom = 8, bold = true, heading = true)
        shortcutSwitch = Switch(this).apply {
            text = "Neckband shortcuts ON"
            textSize = 17f
            isChecked = diagnostics.getBoolean("shortcuts_enabled", true)
            setOnCheckedChangeListener { _, checked ->
                diagnostics.edit().putBoolean("shortcuts_enabled", checked).commit()
                text = if (checked) "Neckband shortcuts ON" else "Neckband shortcuts OFF"
                refreshStatus()
            }
        }
        content.addView(shortcutSwitch)

        addLine(
            "This switch controls shortcuts inside Aabhas Vision. Android Accessibility service must also be enabled separately below.",
            15f,
            top = 8,
            bottom = 20
        )

        addLine("DIAGNOSTICS", 21f, bottom = 8, bold = true, heading = true)

        statusText = TextView(this).apply {
            textSize = 17f
            setPadding(0, dp(12), 0, dp(12))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            isFocusable = true
            if (android.os.Build.VERSION.SDK_INT >= 28) isScreenReaderFocusable = true
        }
        content.addView(statusText)

        lastEventText = TextView(this).apply {
            textSize = 16f
            setPadding(0, dp(8), 0, dp(20))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            isFocusable = true
            if (android.os.Build.VERSION.SDK_INT >= 28) isScreenReaderFocusable = true
        }
        content.addView(lastEventText)

        val refreshButton = Button(this).apply {
            text = "Refresh status and button event"
            contentDescription = "Refresh Aabhas Vision service status and last neckband button event"
            setOnClickListener { refreshStatus() }
        }
        content.addView(refreshButton)

        val settingsButton = Button(this).apply {
            text = "Open Android Accessibility settings"
            contentDescription = "Open Android Accessibility settings to enable Aabhas Vision service"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        content.addView(settingsButton)

        addLine(
            "Important: The Android Accessibility service is not switched on by the switch above. Enable Aabhas Vision in Android Accessibility settings.",
            15f,
            top = 20,
            bottom = 8
        )

        setContentView(ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        })
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val expectedClass = NeckbandAccessibilityService::class.java.name
        val manager = getSystemService(ACCESSIBILITY_SERVICE) as AccessibilityManager
        val managerReportsEnabled = manager
            .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any {
                val info = it.resolveInfo?.serviceInfo
                info?.packageName == packageName && info?.name == expectedClass
            }

        if (managerReportsEnabled) return true

        val enabled = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        return enabled.split(':').any { flattened ->
            val component = ComponentName.unflattenFromString(flattened)
            component?.packageName == packageName && component?.className == expectedClass
        }
    }

    private fun hasOtherKeyFilteringService(): Boolean {
        val expectedClass = NeckbandAccessibilityService::class.java.name
        val manager = getSystemService(ACCESSIBILITY_SERVICE) as AccessibilityManager
        return manager
            .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { service ->
                val info = service.resolveInfo?.serviceInfo
                val isThisService = info?.packageName == packageName && info?.name == expectedClass
                !isThisService &&
                    (service.flags and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS) != 0
            }
    }

    private fun refreshStatus() {
        if (!::statusText.isInitialized) return

        val enabled = isAccessibilityServiceEnabled()
        val connection = diagnostics.getString("service_state", "not_connected")
        val shortcutsOn = diagnostics.getBoolean("shortcuts_enabled", true)
        val anotherKeyFilter = hasOtherKeyFilteringService()

        statusText.text = when {
            !enabled -> "Android Accessibility service: OFF. Enable Aabhas Vision in Android settings."
            connection == "connected" && anotherKeyFilter -> "Aabhas Vision is connected, but another enabled Accessibility service may already be filtering key events. Android allows only one key-filtering service at a time."
            connection == "connected" && shortcutsOn -> "Android Accessibility service: ON and connected. Neckband shortcuts: ON."
            connection == "connected" -> "Android Accessibility service: ON and connected. Neckband shortcuts: OFF in this app."
            else -> "Android reports the service enabled, but connection is not confirmed."
        }

        val lastEvent = diagnostics.getString("last_key_event", null)
        val count = diagnostics.getInt("key_event_count", 0)
        lastEventText.text = if (lastEvent.isNullOrBlank()) {
            "Last neckband event: No key event received by Aabhas Vision yet. Total events: $count."
        } else {
            "Last neckband event: $lastEvent. Total events: $count."
        }
    }
}
