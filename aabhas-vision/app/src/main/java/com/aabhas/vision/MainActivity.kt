package com.aabhas.vision

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var statusText: TextView
    private lateinit var lastEventText: TextView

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
        addLine("Neckband shortcuts for TalkBack", 17f, bottom = 24)

        addLine("NECKBAND SHORTCUTS", 21f, bottom = 16, bold = true, heading = true)

        addLine("Volume Up / Media Next button", 19f, bottom = 8, bold = true, heading = true)
        addLine("Single press: Next accessible item", 17f)
        addLine("Double press: Back", 17f)
        addLine("Long press: Volume up", 17f, bottom = 20)

        addLine("Volume Down / Media Previous button", 19f, bottom = 8, bold = true, heading = true)
        addLine("Single press: Previous accessible item", 17f)
        addLine("Double press: Home", 17f)
        addLine("Long press: Volume down", 17f, bottom = 20)

        addLine("Middle Play/Pause button", 19f, bottom = 8, bold = true, heading = true)
        addLine("Single press: Activate focused item", 17f)
        addLine("Double press: Play or pause media", 17f)
        addLine("Long press: Select focused item", 17f, bottom = 24)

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

        val settingsButton = Button(this).apply {
            text = "Open Accessibility settings"
            contentDescription = "Open Android Accessibility settings to enable Aabhas Vision"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        content.addView(settingsButton)

        addLine(
            "Important: Enable Aabhas Vision in Android Accessibility settings. No extra switch inside this app is required.",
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
        val expected = ComponentName(this, NeckbandAccessibilityService::class.java)
            .flattenToString()
        val enabled = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    private fun refreshStatus() {
        if (!::statusText.isInitialized) return

        statusText.text = if (isAccessibilityServiceEnabled()) {
            "Service status: ON. Neckband shortcuts are enabled."
        } else {
            "Service status: OFF. Open Accessibility settings and enable Aabhas Vision."
        }

        val prefs = getSharedPreferences("aabhas_vision_diagnostics", MODE_PRIVATE)
        val lastEvent = prefs.getString("last_key_event", null)
        lastEventText.text = if (lastEvent.isNullOrBlank()) {
            "Neckband test: No button event received yet."
        } else {
            "Last neckband event: $lastEvent"
        }
    }
}
