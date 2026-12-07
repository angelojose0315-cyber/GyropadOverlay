
package com.gyropad.overlay

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class OverlayService : Service(), SensorEventListener {

    private lateinit var wm: WindowManager
    private lateinit var sensors: SensorManager

    private val handler = Handler(Looper.getMainLooper())
    private val views = mutableListOf<View>()

    private var gyroOn = false
    private var sensitivity = 1.0f
    private var deadzone = 0.08f
    private var invertX = false
    private var invertY = false
    private var lastGyro = 0L

    private var screenW = 0
    private var screenH = 0

    override fun onCreate() {
        super.onCreate()

        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        sensors = getSystemService(SENSOR_SERVICE) as SensorManager

        val display = resources.displayMetrics
        screenW = display.widthPixels
        screenH = display.heightPixels

        buildController()

        sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let {
            sensors.registerListener(
                this,
                it,
                SensorManager.SENSOR_DELAY_GAME
            )
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun panelBackground(): GradientDrawable =
        GradientDrawable().apply {
            setColor(Color.argb(105, 18, 18, 18))
            setStroke(dp(2), Color.rgb(220, 45, 55))
            cornerRadius = dp(14).toFloat()
        }

    private fun buttonBackground(): GradientDrawable =
        GradientDrawable().apply {
            setColor(Color.argb(155, 25, 25, 25))
            setStroke(dp(2), Color.rgb(220, 45, 55))
            cornerRadius = dp(50).toFloat()
        }

    private fun addWindow(
        view: View,
        x: Int,
        y: Int,
        width: Int,
        height: Int
    ) {
        val params = WindowManager.LayoutParams(
            width,
            height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
        }

        wm.addView(view, params)
        views.add(view)
    }

    private fun makeLabel(
        label: String,
        size: Float = 13f,
        circular: Boolean = false
    ): TextView {
        return TextView(this).apply {
            text = label
            textSize = size
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = buttonBackground()
            elevation = dp(5).toFloat()
            if (circular) {
                background = buttonBackground()
            }
        }
    }

    private fun addButton(
        label: String,
        x: Int,
        y: Int,
        size: Int = 54
    ) {
        val view = makeLabel(label, 13f, true)
        val width = dp(size)
        val height = dp(size)

        view.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.alpha = 0.65f
                    true
                }

                MotionEvent.ACTION_UP -> {
                    v.alpha = 1f

                    val location = IntArray(2)
                    v.getLocationOnScreen(location)

                    val tapX = location[0] + v.width / 2f
                    val tapY = location[1] + v.height / 2f

                    removeWindow(v)

                    handler.postDelayed({
                        GyropadAccessibilityService.instance
                            ?.tap(tapX, tapY)

                        restoreWindow(v, x, y, width, height)
                    }, 80)

                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    v.alpha = 1f
                    true
                }

                else -> true
            }
        }

        addWindow(view, x, y, width, height)
    }

    private fun addSwipePad(
        label: String,
        x: Int,
        y: Int,
        width: Int,
        height: Int
    ) {
        val view = makeLabel(label, 14f).apply {
            background = panelBackground()
        }

        var startX = 0f
        var startY = 0f

        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startY = event.rawY
                    view.alpha = 0.7f
                    true
                }

                MotionEvent.ACTION_UP -> {
                    view.alpha = 1f

                    GyropadAccessibilityService.instance?.swipe(
                        startX,
                        startY,
                        event.rawX,
                        event.rawY,
                        140
                    )
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    view.alpha = 1f
                    true
                }

                else -> true
            }
        }

        addWindow(view, x, y, dp(width), dp(height))
    }

    private fun addJoystick(
        label: String,
        x: Int,
        y: Int
    ) {
        val size = dp(112)
        val view = makeLabel(label, 12f, true).apply {
            background = panelBackground()
        }

        var startX = 0f
        var startY = 0f

        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startY = event.rawY
                    view.alpha = 0.7f
                    true
                }

                MotionEvent.ACTION_UP -> {
                    view.alpha = 1f

                    GyropadAccessibilityService.instance?.swipe(
                        startX,
                        startY,
                        event.rawX,
                        event.rawY,
                        180
                    )
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    view.alpha = 1f
                    true
                }

                else -> true
            }
        }

        addWindow(view, x, y, size, size)
    }

    private fun removeWindow(view: View) {
        try {
            wm.removeView(view)
            views.remove(view)
        } catch (_: Exception) {
        }
    }

    private fun restoreWindow(
        view: View,
        x: Int,
        y: Int,
        width: Int,
        height: Int
    ) {
        try {
            addWindow(view, x, y, width, height)
        } catch (_: Exception) {
        }
    }

    private fun buildController() {
        val w = screenW
        val h = screenH

        // LEFT SHOULDER BUTTONS
        addButton("LT", dp(16), dp(12), 58)
        addButton("LB", dp(84), dp(12), 58)

        // RIGHT SHOULDER BUTTONS
        addButton("RT", w - dp(142), dp(12), 58)
        addButton("RB", w - dp(74), dp(12), 58)

        // CENTER MENU
        addButton("SELECT", w / 2 - dp(95), dp(14), 76)
        addButton("START", w / 2 + dp(19), dp(14), 76)

        // LEFT DIRECTION PAD
        addButton("↑", dp(105), h - dp(175), 52)
        addButton("←", dp(48), h - dp(118), 52)
        addButton("→", dp(162), h - dp(118), 52)
        addButton("↓", dp(105), h - dp(61), 52)

        // LEFT ANALOG TOUCH AREA
        addJoystick(
            "L-STICK",
            dp(225),
            h - dp(145)
        )

        // RIGHT FACE BUTTONS
        val rightX = w - dp(170)
        val rightY = h - dp(185)

        addButton("Y", rightX + dp(55), rightY, 52)
        addButton("X", rightX, rightY + dp(55), 52)
        addButton("B", rightX + dp(110), rightY + dp(55), 52)
        addButton("A", rightX + dp(55), rightY + dp(110), 52)

        // RIGHT ANALOG / AIM TOUCH AREA
        addSwipePad(
            "AIM / SWIPE",
            w - dp(340),
            h / 2 - dp(65),
            190,
            130
        )

        // RIGHT STICK CLICK
        addButton("R3", w - dp(90), h / 2 + dp(90), 52)

        // GYRO SWITCH
        val gyro = makeLabel("GYRO: OFF", 11f)
        gyro.setOnClickListener {
            gyroOn = !gyroOn
            gyro.text = if (gyroOn) "GYRO: ON" else "GYRO: OFF"
            gyro.alpha = if (gyroOn) 1f else 0.7f
        }
        addWindow(gyro, w / 2 - dp(48), dp(78), dp(96), dp(38))

        // HIDE BUTTON
        val hide = makeLabel("HIDE", 11f)
        hide.setOnClickListener {
            stopSelf()
        }
        addWindow(hide, w - dp(76), dp(78), dp(62), dp(38))

        // SMALL TITLE
        val title = TextView(this).apply {
            text = "GYROPAD"
            textSize = 11f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = panelBackground()
        }
        addWindow(title, dp(16), dp(82), dp(82), dp(34))
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!gyroOn || event.sensor.type != Sensor.TYPE_GYROSCOPE) {
            return
        }

        val now = System.currentTimeMillis()
        if (now - lastGyro < 80) return
        lastGyro = now

        var dx = event.values[1] * sensitivity
        var dy = event.values[0] * sensitivity

        if (abs(dx) < deadzone) dx = 0f
        if (abs(dy) < deadzone) dy = 0f

        if (invertX) dx = -dx
        if (invertY) dy = -dy

        if (dx == 0f && dy == 0f) return

        val centerX = screenW * 0.78f
        val centerY = screenH * 0.52f

        val endX = centerX + dx * 65f
        val endY = centerY + dy * 65f

        GyropadAccessibilityService.instance?.swipe(
            centerX,
            centerY,
            endX.coerceIn(0f, screenW.toFloat()),
            endY.coerceIn(0f, screenH.toFloat()),
            70
        )
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        sensors.unregisterListener(this)

        views.toList().forEach {
            try {
                wm.removeView(it)
            } catch (_: Exception) {
            }
        }

        views.clear()
        super.onDestroy()
    }
}
