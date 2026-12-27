package com.aabhas.assistant

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private val permissionRequest = 410

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(28, 32, 28, 32)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val title = TextView(this).apply {
            text = "Aabhas Assistant"
            textSize = 28f
            gravity = Gravity.CENTER
            contentDescription = "Aabhas Assistant"
        }
        val info = TextView(this).apply {
            text = "पहले Microphone और Camera की अनुमति दें। फिर Accessibility Service चालू करें। Floating Button स्क्रीन पर दिखाई देगा।"
            textSize = 18f
            setPadding(0, 24, 0, 24)
        }
        val permissionButton = Button(this).apply {
            text = "अनुमतियाँ दें"
            setOnClickListener { requestNeededPermissions() }
        }
        val accessibilityButton = Button(this).apply {
            text = "Accessibility चालू करें"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        val help = TextView(this).apply {
            text = "सेवा चालू करने के बाद किसी भी ऐप में Aabhas के छोटे Floating Button को दबाकर आवाज़ से कमांड दें।"
            textSize = 16f
            setPadding(0, 20, 0, 0)
        }

        layout.addView(title)
        layout.addView(info)
        layout.addView(permissionButton)
        layout.addView(accessibilityButton)
        layout.addView(help)
        setContentView(layout)
    }

    private fun requestNeededPermissions() {
        val needed = arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isEmpty()) {
            Toast.makeText(this, "अनुमतियाँ पहले से दी गई हैं।", Toast.LENGTH_LONG).show()
        } else {
            requestPermissions(needed.toTypedArray(), permissionRequest)
        }
    }
}
