package com.aabhas.vision

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var enableSwitch: Switch
    private var updatingSwitch = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(32), dp(24), dp(32))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }

        val title = TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 30f
            contentDescription = "Aabhas Vision"
        }
        content.addView(title)

        val subtitle = TextView(this).apply {
            text = "Neckband Shortcut Controller for TalkBack"
            textSize = 16f
            setPadding(0, dp(8), 0, dp(24))
        }
        content.addView(subtitle)

        val shortcuts = TextView(this).apply {
            textSize = 17f
            setLineSpacing(dp(5).toFloat(), 1.0f)
            text = """
                NECKBAND SHORTCUTS

                Volume Up
                Single press: Next accessible item
                Double press: Back
                Long press: Volume up

                Volume Down
                Single press: Previous accessible item
                Double press: Home
                Long press: Volume down

                Middle Play/Pause
                Single press: Activate focused item
                Double press: Play/Pause media
                Long press: Select focused item
            """.trimIndent()
            setPadding(0, 0, 0, dp(24))
        }
        content.addView(shortcuts)

        statusText = TextView(this).apply {
            textSize = 15f
            setPadding(0, dp(8), 0, dp(12))
        }
        content.addView(statusText)

        enableSwitch = Switch(this).apply {
            text = "Turn On Neckband Shortcuts"
            textSize = 18f
            contentDescription = "Turn Aabhas Vision neckband shortcuts on or off"
            setOnCheckedChangeListener { _, checked ->
                if (updatingSwitch) return@setOnCheckedChangeListener
                preferences().edit().putBoolean(KEY_ENABLED, checked).apply()
                if (checked && !isAccessibilityServiceEnabled()) {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
                refreshStatus()
            }
        }
        content.addView(enableSwitch)

        val help = TextView(this).apply {
            textSize = 14f
            text = "First enable Aabhas Vision in Android Accessibility settings. Then return here and turn shortcuts ON."
            setPadding(0, dp(20), 0, 0)
        }
        content.addView(help)

        setContentView(ScrollView(this).apply { addView(content) })
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun preferences() = getSharedPreferences(PREFS, Context.MODE_PRIVATE)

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
        if (!::enableSwitch.isInitialized) return
        val serviceEnabled = isAccessibilityServiceEnabled()
        val shortcutsEnabled = preferences().getBoolean(KEY_ENABLED, false)
        updatingSwitch = true
        enableSwitch.isChecked = shortcutsEnabled
        updatingSwitch = false

        statusText.text = when {
            !serviceEnabled -> "Status: Accessibility service is OFF. Enable Aabhas Vision in Accessibility settings."
            shortcutsEnabled -> "Status: ON. Neckband shortcuts are active."
            else -> "Status: OFF. Turn on the switch to use shortcuts."
        }
    }

    companion object {
        private const val PREFS = "aabhas_vision_settings"
        private const val KEY_ENABLED = "shortcuts_enabled"
    }
}
