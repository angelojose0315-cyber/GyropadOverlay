package com.gyropad.overlay

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private fun isGyropadAccessibilityEnabled(): Boolean {
        val expected = ComponentName(this, GyropadAccessibilityService::class.java)
            .flattenToString()
        val enabledServices = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        return splitter.any { it.equals(expected, ignoreCase = true) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 28, 24, 24)
        }

        root.addView(TextView(this).apply {
            text = "Gyropad Overlay · prototype"
            textSize = 23f
        })

        root.addView(TextView(this).apply {
            text = "Companion overlay for GeForce NOW. This prototype maps overlay touches to screen gestures; it cannot create a real Xbox gamepad or patch the official app's Gamepad API."
            textSize = 15f
            setPadding(0, 16, 0, 18)
        })

        root.addView(Button(this).apply {
            text = "1 · Allow display over other apps"
            setOnClickListener {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            }
        })

        root.addView(Button(this).apply {
            text = "2 · Enable Gyropad Accessibility"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        })

        root.addView(Button(this).apply {
            text = "3 · Start overlay"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    Toast.makeText(
                        this@MainActivity,
                        "Allow display over other apps first.",
                        Toast.LENGTH_LONG
                    ).show()
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                    )
                } else if (!isGyropadAccessibilityEnabled()) {
                    Toast.makeText(
                        this@MainActivity,
                        "Enable Gyropad Accessibility before starting the overlay.",
                        Toast.LENGTH_LONG
                    ).show()
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                } else {
                    startService(Intent(this@MainActivity, OverlayService::class.java))
                    Toast.makeText(
                        this@MainActivity,
                        "Gyropad overlay started.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        })

        root.addView(Button(this).apply {
            text = "Stop overlay"
            setOnClickListener {
                stopService(Intent(this@MainActivity, OverlayService::class.java))
            }
        })

        root.addView(TextView(this).apply {
            text = "Use only after enabling both Android permissions. Test in a non-competitive game first. The default touch mapping is a starting point and may need calibration for your device and GeForce NOW layout."
            textSize = 13f
            setPadding(0, 18, 0, 0)
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        setContentView(root)
    }
}
