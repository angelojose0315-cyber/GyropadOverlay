package com.gyropad.overlay

import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

class OverlayService : Service(), SensorEventListener {
    private lateinit var wm: WindowManager
    private lateinit var root: LinearLayout
    private lateinit var sensorManager: SensorManager
    private var gyroOn = false
    private var invertX = false
    private var invertY = false
    private var sensitivity = 1.0f
    private var deadzone = 0.08f
    private var lastX = 0f
    private var lastY = 0f
    private var lastAt = 0L

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        buildOverlay()
        sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.also { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    private fun buildOverlay() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(8, 8, 8, 8)
            setBackgroundColor(0x55000000)
        }
        val header = TextView(this).apply { text = "GYROPAD  ⋮"; setTextColor(-1); textSize = 12f; setPadding(8, 6, 8, 6) }
        root.addView(header)
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        listOf("A", "B", "X", "Y").forEach { label -> row1.addView(control(label)) }
        root.addView(row1)
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        listOf("LB", "LT", "RT", "RB").forEach { label -> row2.addView(control(label)) }
        root.addView(row2)
        val row3 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        listOf("SELECT", "START", "L3", "R3").forEach { label -> row3.addView(control(label)) }
        root.addView(row3)
        val row4 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        listOf("↑", "←", "↓", "→").forEach { label -> row4.addView(control(label)) }
        root.addView(row4)
        val aim = TextView(this).apply {
            text = "AIM PAD · swipe here"; setTextColor(-1); textSize = 11f; gravity = Gravity.CENTER
            setBackgroundColor(0x6655AAFF); setPadding(12, 22, 12, 22)
            var sx = 0f; var sy = 0f
            setOnTouchListener { _, e ->
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; true }
                    MotionEvent.ACTION_UP -> {
                        val service = GyropadAccessibilityService.instance
                        service?.swipe(sx, sy, e.rawX, e.rawY, 130)
                        true
                    }
                    else -> true
                }
            }
        }
        root.addView(aim)
        root.addView(Button(this).apply { text = "GYRO: OFF / ON"; setOnClickListener { gyroOn = !gyroOn; text = if (gyroOn) "GYRO: ON" else "GYRO: OFF" } })
        root.addView(Button(this).apply { text = "Hide overlay"; setOnClickListener { stopSelf() } })
        val type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        val p = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL; x = 8; y = 0 }
        wm.addView(root, p)
        header.setOnTouchListener(object : View.OnTouchListener {
            var startX = 0f; var startY = 0f; var origX = 0; var origY = 0
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { startX=e.rawX; startY=e.rawY; origX=p.x; origY=p.y; return true }
                    MotionEvent.ACTION_MOVE -> { p.x=origX+(startX-e.rawX).toInt(); p.y=origY+(e.rawY-startY).toInt(); wm.updateViewLayout(root,p); return true }
                }; return true
            }
        })
    }

    private fun control(label: String): Button = Button(this).apply {
        text = label; textSize = 9f; minWidth = 0; minimumWidth = 0; setPadding(2, 0, 2, 0)
        setOnClickListener {
            // A tap is injected at the overlay button's screen coordinate after the overlay is briefly removed.
            val xy = IntArray(2); getLocationOnScreen(xy)
            val x = xy[0] + width / 2f; val y = xy[1] + height / 2f
            try { wm.removeView(root) } catch (_: Exception) {}
            root.postDelayed({ GyropadAccessibilityService.instance?.tap(x, y); try { wm.addView(root, (root.layoutParams as WindowManager.LayoutParams)) } catch (_: Exception) {} }, 70)
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!gyroOn || event.sensor.type != Sensor.TYPE_GYROSCOPE) return
        val now = System.currentTimeMillis()
        if (lastAt != 0L && now - lastAt > 35) {
            var dx = event.values[1] * sensitivity
            var dy = event.values[0] * sensitivity
            if (abs(dx) < deadzone) dx = 0f
            if (abs(dy) < deadzone) dy = 0f
            if (invertX) dx = -dx
            if (invertY) dy = -dy
            val w = resources.displayMetrics.widthPixels.toFloat(); val h = resources.displayMetrics.heightPixels.toFloat()
            val svc = GyropadAccessibilityService.instance
            if (dx != 0f || dy != 0f) svc?.swipe(w * 0.72f, h * 0.55f, w * (0.72f + dx * 0.008f), h * (0.55f + dy * 0.008f), 55)
        }
        lastAt = now; lastX = event.values[1]; lastY = event.values[0]
    }
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onDestroy() { sensorManager.unregisterListener(this); if (::root.isInitialized) try { wm.removeView(root) } catch (_: Exception) {}; super.onDestroy() }
}
