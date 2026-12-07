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
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

class OverlayService : Service(), SensorEventListener {
    private lateinit var wm: WindowManager
    private lateinit var sensors: SensorManager
    private val handler = Handler(Looper.getMainLooper())
    private val views = linkedMapOf<String, View>()
    private val layouts = linkedMapOf<String, WindowManager.LayoutParams>()
    private val prefs by lazy { getSharedPreferences("gyropad", MODE_PRIVATE) }

    private var editing = false
    private var serviceDestroyed = false
    private var gyroOn = false
    private var sizeDp = 54
    private var opacity = 60
    private var sensitivity = 100
    private var lastGyro = 0L
    private var screenW = 0
    private var screenH = 0
    private var saved = Settings(54, 60, 100, emptyMap())
    private var editPanel: View? = null

    private data class Settings(
        val size: Int,
        val opacity: Int,
        val sensitivity: Int,
        val positions: Map<String, Pair<Int, Int>>
    )

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        sensors = getSystemService(SENSOR_SERVICE) as SensorManager
        screenW = resources.displayMetrics.widthPixels
        screenH = resources.displayMetrics.heightPixels
        sizeDp = prefs.getInt("size", 54).coerceIn(36, 100)
        opacity = prefs.getInt("opacity", 60).coerceIn(10, 100)
        sensitivity = prefs.getInt("sensitivity", 100).coerceIn(25, 300)
        buildControls()
        saved = snapshot()
        sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let {
            sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    private fun snapshot(): Settings = Settings(
        sizeDp, opacity, sensitivity,
        layouts.mapValues { it.value.x to it.value.y }
    )

    private fun persist() {
        val e = prefs.edit()
            .putInt("size", sizeDp)
            .putInt("opacity", opacity)
            .putInt("sensitivity", sensitivity)
        layouts.forEach { (key, p) ->
            e.putInt("${key}_x", p.x).putInt("${key}_y", p.y)
        }
        e.apply()
        saved = snapshot()
        Toast.makeText(this, "Settings saved", Toast.LENGTH_SHORT).show()
    }

    private fun restore(s: Settings) {
        sizeDp = s.size
        opacity = s.opacity
        sensitivity = s.sensitivity
        s.positions.forEach { (key, xy) ->
            layouts[key]?.let { p ->
                p.x = xy.first
                p.y = xy.second
                views[key]?.let { v -> try { wm.updateViewLayout(v, p) } catch (_: Exception) {} }
            }
        }
        resizeControls()
        refreshBackgrounds()
    }

    private fun controlBg(): GradientDrawable = GradientDrawable().apply {
        setColor(Color.argb((opacity * 2.35f).toInt().coerceIn(20, 235), 25, 27, 31))
        cornerRadius = dp(50).toFloat()
    }

    private fun panelBg(): GradientDrawable = GradientDrawable().apply {
        setColor(Color.argb(245, 24, 26, 30))
        cornerRadius = dp(14).toFloat()
    }

    private fun label(text: String, textSize: Float = 13f): TextView =
        TextView(this).apply {
            this.text = text
            this.textSize = textSize
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = controlBg()
        }

    private fun add(key: String, view: View, x: Int, y: Int, width: Int, height: Int) {
        val p = WindowManager.LayoutParams(
            width, height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = prefs.getInt("${key}_x", x)
            this.y = prefs.getInt("${key}_y", y)
        }
        views[key] = view
        layouts[key] = p
        wm.addView(view, p)
    }

    private fun installDrag(key: String, view: View) {
        var downX = 0f
        var downY = 0f
        var originX = 0
        var originY = 0
        view.setOnTouchListener { v, event ->
            if (!editing) return@setOnTouchListener false
            val p = layouts[key] ?: return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    originX = p.x
                    originY = p.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    p.x = (originX + (event.rawX - downX).toInt()).coerceIn(0, (screenW - v.width).coerceAtLeast(0))
                    p.y = (originY + (event.rawY - downY).toInt()).coerceIn(0, (screenH - v.height).coerceAtLeast(0))
                    try { wm.updateViewLayout(v, p) } catch (_: Exception) {}
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> true
                else -> true
            }
        }
    }

    private fun addButton(key: String, text: String, x: Int, y: Int) {
        val v = label(text)
        val d = dp(sizeDp)
        v.setOnClickListener {
            if (editing) return@setOnClickListener
            val xy = IntArray(2)
            v.getLocationOnScreen(xy)
            val tx = xy[0] + v.width / 2f
            val ty = xy[1] + v.height / 2f
            try { wm.removeView(v) } catch (_: Exception) {}
            handler.postDelayed({
                GyropadAccessibilityService.instance?.tap(tx, ty)
                val p = layouts[key]
                if (p != null && !serviceDestroyed) try { wm.addView(v, p) } catch (_: Exception) {}
            }, 75)
        }
        installDrag(key, v)
        add(key, v, x, y, d, d)
    }

    private fun addAimPad() {
        val key = "aim"
        val v = label("AIM / SWIPE", 12f).apply {
            background = GradientDrawable().apply {
                setColor(Color.argb((opacity * 1.65f).toInt().coerceIn(15, 165), 25, 27, 31))
                cornerRadius = dp(16).toFloat()
            }
        }
        var sx = 0f
        var sy = 0f
        var dragDownX = 0f
        var dragDownY = 0f
        var dragOriginX = 0
        var dragOriginY = 0
        v.setOnTouchListener { _, e ->
            if (editing) {
                val p = layouts[key] ?: return@setOnTouchListener true
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        dragDownX = e.rawX
                        dragDownY = e.rawY
                        dragOriginX = p.x
                        dragOriginY = p.y
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        p.x = (dragOriginX + (e.rawX - dragDownX).toInt()).coerceIn(0, (screenW - v.width).coerceAtLeast(0))
                        p.y = (dragOriginY + (e.rawY - dragDownY).toInt()).coerceIn(0, (screenH - v.height).coerceAtLeast(0))
                        try { wm.updateViewLayout(v, p) } catch (_: Exception) {}
                        true
                    }
                    else -> true
                }
            } else {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; true }
                    MotionEvent.ACTION_UP -> {
                        GyropadAccessibilityService.instance?.swipe(sx, sy, e.rawX, e.rawY, 130)
                        true
                    }
                    else -> true
                }
            }
        }
        add(key, v, screenW - dp(310), screenH / 2 - dp(60), dp(180), dp(120))
    }

    private fun buildControls() {
        addButton("lt", "LT", dp(14), dp(12))
        addButton("lb", "LB", dp(82), dp(12))
        addButton("rt", "RT", screenW - dp(142), dp(12))
        addButton("rb", "RB", screenW - dp(74), dp(12))
        addButton("select", "SELECT", screenW / 2 - dp(92), dp(14))
        addButton("start", "START", screenW / 2 + dp(16), dp(14))

        addButton("up", "↑", dp(100), screenH - dp(180))
        addButton("left", "←", dp(44), screenH - dp(124))
        addButton("right", "→", dp(156), screenH - dp(124))
        addButton("down", "↓", dp(100), screenH - dp(68))
        addButton("lstick", "L", dp(225), screenH - dp(145))

        val rx = screenW - dp(170)
        val ry = screenH - dp(185)
        addButton("y", "Y", rx + dp(55), ry)
        addButton("x", "X", rx, ry + dp(55))
        addButton("b", "B", rx + dp(110), ry + dp(55))
        addButton("a", "A", rx + dp(55), ry + dp(110))
        addButton("r3", "R3", screenW - dp(90), screenH / 2 + dp(90))
        addAimPad()

        val edit = label("EDIT", 12f)
        edit.setOnClickListener { if (!editing) openEditMode() else closeEditMode() }
        add("edit", edit, screenW / 2 - dp(38), dp(72), dp(76), dp(38))

        val gyro = label("GYRO: OFF", 11f)
        gyro.setOnClickListener {
            if (!editing) {
                gyroOn = !gyroOn
                gyro.text = if (gyroOn) "GYRO: ON" else "GYRO: OFF"
                Toast.makeText(this, if (gyroOn) "Gyro enabled" else "Gyro disabled", Toast.LENGTH_SHORT).show()
            }
        }
        add("gyro", gyro, screenW / 2 - dp(45), dp(118), dp(90), dp(34))
    }

    private fun openEditMode() {
        editing = true
        views["edit"]?.let { (it as TextView).text = "CLOSE EDIT" }
        showEditPanel()
        Toast.makeText(this, "Drag controls to move them", Toast.LENGTH_SHORT).show()
    }

    private fun closeEditMode() {
        editing = false
        removeEditPanel()
        views["edit"]?.let { (it as TextView).text = "EDIT" }
        refreshBackgrounds()
    }

    private fun showEditPanel() {
        if (editPanel != null) return
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = panelBg()
        }
        val heading = TextView(this).apply {
            text = "GYROPAD CUSTOMIZE"
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
        }
        panel.addView(heading)
        addSlider(panel, "Button size", 36, 100, sizeDp) {
            sizeDp = it
            resizeControls()
        }
        addSlider(panel, "Transparency", 10, 100, opacity) {
            opacity = it
            refreshBackgrounds()
        }
        addSlider(panel, "Right-stick sensitivity", 25, 300, sensitivity) {
            sensitivity = it
        }
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(panelButton("SAVE") { persist(); closeEditMode() }, LinearLayout.LayoutParams(0, dp(42), 1f))
        buttons.addView(panelButton("CANCEL") { restore(saved); closeEditMode() }, LinearLayout.LayoutParams(0, dp(42), 1f))
        panel.addView(buttons)
        editPanel = panel
        val p = WindowManager.LayoutParams(
            dp(270), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }
        wm.addView(panel, p)
    }

    private fun addSlider(parent: LinearLayout, title: String, min: Int, max: Int, current: Int, changed: (Int) -> Unit) {
        val label = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            text = "$title: $current"
        }
        parent.addView(label)
        val seek = SeekBar(this).apply {
            this.max = max - min
            progress = current - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val value = min + progress
                    label.text = "$title: $value"
                    changed(value)
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }
        parent.addView(seek)
    }

    private fun panelButton(text: String, action: () -> Unit): TextView =
        TextView(this).apply {
            this.text = text
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            textSize = 12f
            setOnClickListener { action() }
        }

    private fun removeEditPanel() {
        editPanel?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        editPanel = null
    }

    private fun resizeControls() {
        views.forEach { (key, view) ->
            if (key == "aim" || key == "edit") return@forEach
            val p = layouts[key] ?: return@forEach
            val d = dp(sizeDp)
            p.width = d
            p.height = d
            try { wm.updateViewLayout(view, p) } catch (_: Exception) {}
        }
    }

    private fun refreshBackgrounds() {
        views.forEach { (key, view) ->
            if (key == "aim") {
                view.background = GradientDrawable().apply {
                    setColor(Color.argb((opacity * 1.65f).toInt().coerceIn(15, 165), 25, 27, 31))
                    cornerRadius = dp(16).toFloat()
                }
            } else if (key != "edit") {
                view.background = controlBg()
            }
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!gyroOn || event.sensor.type != Sensor.TYPE_GYROSCOPE) return
        val now = System.currentTimeMillis()
        if (now - lastGyro < 80) return
        lastGyro = now
        var dx = event.values[1]
        var dy = event.values[0]
        if (abs(dx) < 0.08f) dx = 0f
        if (abs(dy) < 0.08f) dy = 0f
        val factor = sensitivity / 100f
        val cx = screenW * 0.78f
        val cy = screenH * 0.52f
        if (dx != 0f || dy != 0f) {
            GyropadAccessibilityService.instance?.swipe(
                cx, cy,
                (cx + dx * 65f * factor).coerceIn(0f, screenW.toFloat()),
                (cy + dy * 65f * factor).coerceIn(0f, screenH.toFloat()),
                70
            )
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceDestroyed = true
        sensors.unregisterListener(this)
        removeEditPanel()
        views.values.toList().forEach { try { wm.removeView(it) } catch (_: Exception) {} }
        views.clear()
        layouts.clear()
        super.onDestroy()
    }
}
