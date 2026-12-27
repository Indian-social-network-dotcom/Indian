package com.aabhas.assistant

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private val permissionRequest = 410
    private val microphoneRequest = 411
    private val cameraRequest = 412
    private lateinit var root: LinearLayout
    private lateinit var permissionStatus: TextView
    private lateinit var masterSwitch: Switch
    private var permissionScreen = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showPermissionScreen()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            window.decorView.post { requestMicrophonePermission() }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::permissionStatus.isInitialized) refreshPermissionStatus()
        if (::masterSwitch.isInitialized) {
            masterSwitch.setOnCheckedChangeListener(null)
            masterSwitch.isChecked = getSharedPreferences("aabhas_settings", MODE_PRIVATE)
                .getBoolean("master_enabled", false)
            masterSwitch.setOnCheckedChangeListener { _, checked ->
                AabhasAccessibilityService.setMasterEnabled(this, checked)
                if (checked && !isAccessibilityEnabled()) {
                    Toast.makeText(this, "पहले Accessibility अनुमति चालू करें।", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun createBase(titleText: String): LinearLayout {
        val scroll = ScrollView(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(28, 28, 28, 28)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        scroll.addView(root)
        setContentView(scroll)
        addText(titleText, 27f, true)
        return root
    }

    private fun addText(value: String, size: Float = 17f, bold: Boolean = false): TextView {
        return TextView(this).apply {
            text = value
            textSize = size
            if (bold) setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 14, 0, 14)
            root.addView(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    private fun addButton(label: String, action: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 16f
            setOnClickListener { action() }
            root.addView(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    private fun showPermissionScreen() {
        permissionScreen = true
        createBase("Aabhas Assistant — अनुमतियाँ")
        addText(
            "Aabhas को चलाने से पहले नीचे दी गई अनुमतियों की स्थिति देखें। ऐप खुलते ही Microphone अनुमति माँगी जाती है। अनुमति नहीं देने पर आवाज़ से कमांड काम नहीं करेंगे।"
        )
        permissionStatus = addText("", 16f)
        addButton("Microphone अनुमति दें") { requestMicrophonePermission() }
        addButton("Camera अनुमति दें (Torch के लिए)") { requestCameraPermission() }
        addButton("Accessibility अनुमति चालू करें") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        addText(
            "Floating Button के लिए अलग सामान्य Overlay Permission नहीं है। Android की Accessibility अनुमति चालू करने पर ही Aabhas का Floating A बटन दिखेगा। नीचे उसी अनुमति की स्थिति भी बताई गई है।",
            15f
        )
        addButton("वापस — Aabhas मुख्य स्क्रीन") { showMainScreen() }
        refreshPermissionStatus()
    }

    private fun showMainScreen() {
        permissionScreen = false
        createBase("Aabhas Assistant")
        addText("पहले अनुमतियाँ पूरी करें। फिर नीचे के Toggle से Aabhas की सभी सुविधाएँ चालू या बंद करें।")
        masterSwitch = Switch(this).apply {
            text = "Aabhas Assistant चालू / बंद"
            textSize = 19f
            isChecked = getSharedPreferences("aabhas_settings", MODE_PRIVATE)
                .getBoolean("master_enabled", false)
            setOnCheckedChangeListener { _, checked ->
                AabhasAccessibilityService.setMasterEnabled(this@MainActivity, checked)
                if (checked && !isAccessibilityEnabled()) {
                    Toast.makeText(this@MainActivity, "Floating Button के लिए Accessibility अनुमति चालू करें।", Toast.LENGTH_LONG).show()
                }
            }
            root.addView(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        addText("Toggle OFF करने पर Aabhas का Floating Button हट जाएगा और आवाज़ सुनना बंद हो जाएगा। TalkBack बंद नहीं होगा।", 15f)
        addButton("अनुमति और सेटिंग खोलें") { showPermissionScreen() }
        addButton("ऐप बंद करें") { finish() }
    }

    private fun refreshPermissionStatus() {
        if (!::permissionStatus.isInitialized) return
        val mic = if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
            "Microphone: अनुमति मिली हुई है।" else "Microphone: अनुमति नहीं मिली है।"
        val camera = if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
            "Camera: अनुमति मिली हुई है।" else "Camera: अनुमति नहीं मिली है। (Torch के लिए)"
        val accessibility = if (isAccessibilityEnabled())
            "Accessibility: चालू है। Floating A बटन दिख सकता है।" else
            "Accessibility: बंद है। Floating A बटन दिखाने के लिए इसे चालू करें।"
        permissionStatus.text = "$mic\n$camera\n$accessibility"
    }

    private fun isAccessibilityEnabled(): Boolean {
        val expected = ComponentName(this, AabhasAccessibilityService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return TextUtils.SimpleStringSplitter(':').run {
            setString(enabled)
            any { it.equals(expected, ignoreCase = true) }
        }
    }

    private fun requestMicrophonePermission() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Microphone अनुमति पहले से मिली हुई है।", Toast.LENGTH_SHORT).show()
            refreshPermissionStatus()
        } else {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), microphoneRequest)
        }
    }

    private fun requestCameraPermission() {
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Camera अनुमति पहले से मिली हुई है।", Toast.LENGTH_SHORT).show()
            refreshPermissionStatus()
        } else {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), cameraRequest)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == microphoneRequest || requestCode == cameraRequest || requestCode == permissionRequest) {
            val granted = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
            if (!granted) {
                val message = if (requestCode == microphoneRequest)
                    "Microphone अनुमति नहीं मिली। आवाज़ से Aabhas कमांड नहीं सुन पाएगा।"
                else "Camera अनुमति नहीं मिली। Torch कमांड काम नहीं करेगा।"
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, "अनुमति मिल गई।", Toast.LENGTH_SHORT).show()
            }
            refreshPermissionStatus()
        }
    }

    @Deprecated("Back button returns from permissions to the main screen")
    override fun onBackPressed() {
        if (permissionScreen) showMainScreen() else super.onBackPressed()
    }
}
