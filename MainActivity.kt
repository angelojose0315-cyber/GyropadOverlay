package com.gyropad.overlay

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 28, 24, 24) }
        root.addView(TextView(this).apply { text = "Gyropad Overlay · prototype"; textSize = 23f })
        root.addView(TextView(this).apply {
            text = "Companion overlay for GeForce NOW. This prototype maps overlay touches to screen gestures; it cannot create a real Xbox gamepad or patch the official app's Gamepad API."
            textSize = 15f; setPadding(0, 16, 0, 18)
        })
        root.addView(Button(this).apply { text = "1 · Allow display over other apps"; setOnClickListener { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) } })
        root.addView(Button(this).apply { text = "2 · Enable Gyropad Accessibility"; setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } })
        root.addView(Button(this).apply { text = "3 · Start overlay"; setOnClickListener {
            if (Settings.canDrawOverlays(this@MainActivity)) startService(Intent(this@MainActivity, OverlayService::class.java))
        } })
        root.addView(Button(this).apply { text = "Stop overlay"; setOnClickListener { stopService(Intent(this@MainActivity, OverlayService::class.java)) } })
        root.addView(TextView(this).apply {
            text = "Use only after enabling both Android permissions. Test in a non-competitive game first. The default touch mapping is a starting point and may need calibration for your device and GeForce NOW layout."
            textSize = 13f; setPadding(0, 18, 0, 0)
        })
        setContentView(root)
    }
}
