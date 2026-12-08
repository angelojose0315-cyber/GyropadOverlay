package com.gyropad.overlay

import android.app.Service
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.hypot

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
    private var sensitivity = 100
    private var aimSensitivity = 100
    private var lastGyro = 0L
    private var screenW = 0
    private var screenH = 0
    private var selectedKey = "a"
    private var editPanel: View? = null
    private var sizeSeek: SeekBar? = null
    private var alphaSeek: SeekBar? = null
    private var sizeValue: TextView? = null
    private var alphaValue: TextView? = null
    private var aimSensitivitySeek: SeekBar? = null
    private var aimSensitivityValue: TextView? = null

    // Only overlay windows covering the injected gesture are made non-touchable.
    // This avoids updating every control window, which caused visible flicker.
    private var gestureInProgress = false
    private val originalOverlayFlags = mutableMapOf<String, Int>()

    private data class Style(val sizeDp: Int, val opacity: Int)
    private data class Snapshot(
        val styles: Map<String, Style>,
        val positions: Map<String, Pair<Int, Int>>,
        val sensitivity: Int,
        val aimSensitivity: Int
    )

    private val styles = linkedMapOf<String, Style>()
    private var saved = Snapshot(emptyMap(), emptyMap(), 100, 100)

    private val controlNames = linkedMapOf(
        "lt" to "LT", "lb" to "LB", "rt" to "RT", "rb" to "RB",
        "select" to "SELECT", "start" to "START",
        "up" to "D-pad Up", "down" to "D-pad Down",
        "left" to "D-pad Left", "right" to "D-pad Right",
        "lstick" to "Left joystick", "aim" to "Aim / Swipe",
        "y" to "Y", "x" to "X", "b" to "B", "a" to "A", "r3" to "R3",
        "gyro" to "Gyro button", "edit" to "Edit button"
    )

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun defaultStyle(key: String) = when (key) {
        "aim" -> Style(180, 45)
        "edit" -> Style(76, 65)
        "gyro" -> Style(90, 65)
        "select", "start" -> Style(72, 60)
        "lstick" -> Style(112, 55)
        else -> Style(54, 60)
    }

    private fun style(key: String) = styles.getOrPut(key) {
        Style(
            prefs.getInt("${key}_size", defaultStyle(key).sizeDp).coerceIn(28, 2000),
            prefs.getInt("${key}_opacity", defaultStyle(key).opacity).coerceIn(5, 100)
        )
    }

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        sensors = getSystemService(SENSOR_SERVICE) as SensorManager
        screenW = resources.displayMetrics.widthPixels
        screenH = resources.displayMetrics.heightPixels
        sensitivity = prefs.getInt("sensitivity", 100).coerceIn(25, 300)
        aimSensitivity = prefs.getInt("aim_sensitivity", 100).coerceIn(25, 300)
        buildControls()
        saved = snapshot()
        sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let {
            sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    private fun snapshot() = Snapshot(
        styles.toMap(),
        layouts.mapValues { it.value.x to it.value.y },
        sensitivity,
        aimSensitivity
    )

    private fun persist() {
        val e = prefs.edit()
            .putInt("sensitivity", sensitivity)
            .putInt("aim_sensitivity", aimSensitivity)
        styles.forEach { (key, s) ->
            e.putInt("${key}_size", s.sizeDp)
            e.putInt("${key}_opacity", s.opacity)
        }
        layouts.forEach { (key, p) ->
            e.putInt("${key}_x", p.x).putInt("${key}_y", p.y)
        }
        e.apply()
        saved = snapshot()
        Toast.makeText(this, "Layout saved", Toast.LENGTH_SHORT).show()
    }

    private fun restore(s: Snapshot) {
        styles.clear()
        styles.putAll(s.styles)
        sensitivity = s.sensitivity
        aimSensitivity = s.aimSensitivity
        s.positions.forEach { (key, xy) ->
            layouts[key]?.let { p ->
                p.x = xy.first
                p.y = xy.second
                views[key]?.let { v ->
                    try { wm.updateViewLayout(v, p) } catch (_: Exception) {}
                }
            }
        }
        styles.keys.toList().forEach { updateControlStyle(it) }
        updateEditorSliders()
    }

    private fun backgroundFor(key: String): GradientDrawable {
        val alpha = (style(key).opacity * 2.35f).toInt().coerceIn(12, 235)
        return GradientDrawable().apply {
            setColor(Color.argb(alpha, 25, 27, 31))
            cornerRadius = dp(if (key == "aim") 16 else 60).toFloat()
        }
    }

    private fun label(key: String, text: String, textSize: Float = 13f): TextView =
        TextView(this).apply {
            this.text = text
            this.textSize = textSize
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = backgroundFor(key)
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
        updateControlStyle(key)
    }

    /**
     * When enabled=false, only windows intersecting the gesture bounds become
     * non-touchable. Their original flags are restored after Accessibility
     * reports completion or cancellation.
     */
    private fun setOverlayTouchPassthrough(
        enabled: Boolean,
        x1: Float = 0f,
        y1: Float = 0f,
        x2: Float = x1,
        y2: Float = y1
    ) {
        if (enabled) {
            // Restore every window changed for the current injected gesture.
            originalOverlayFlags.toMap().forEach { (key, originalFlags) ->
                val view = views[key]
                val params = layouts[key]
                if (view != null && params != null) {
                    params.flags = originalFlags
                    try {
                        wm.updateViewLayout(view, params)
                    } catch (_: Exception) {
                        // The window may have been detached during shutdown.
                    }
                }
            }
            originalOverlayFlags.clear()
            return
        }

        val gestureLeft = minOf(x1, x2)
        val gestureRight = maxOf(x1, x2)
        val gestureTop = minOf(y1, y2)
        val gestureBottom = maxOf(y1, y2)

        layouts.forEach { (key, params) ->
            val view = views[key] ?: return@forEach
            if (key in originalOverlayFlags) return@forEach

            // Overlay windows use TOP|START gravity. Use the laid-out view
            // dimensions, falling back to the configured window dimensions.
            val width = if (view.width > 0) view.width else params.width.coerceAtLeast(0)
            val height = if (view.height > 0) view.height else params.height.coerceAtLeast(0)
            val left = params.x.toFloat()
            val top = params.y.toFloat()
            val right = left + width
            val bottom = top + height

            val intersects =
                gestureLeft <= right &&
                gestureRight >= left &&
                gestureTop <= bottom &&
                gestureBottom >= top

            if (intersects) {
                originalOverlayFlags[key] = params.flags
                params.flags = params.flags or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                try {
                    wm.updateViewLayout(view, params)
                } catch (_: Exception) {
                    // A view may already have been detached.
                }
            }
        }
    }

    private fun finishInjectedGesture(success: Boolean) {
        handler.post {
            if (serviceDestroyed) return@post
            setOverlayTouchPassthrough(true)
            gestureInProgress = false
            if (!success) {
                Toast.makeText(
                    this,
                    "Android cancelled the simulated gesture",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun dispatchTapThrough(x: Float, y: Float) {
        if (gestureInProgress || serviceDestroyed) return

        val accessibility = GyropadAccessibilityService.instance
        if (accessibility == null) {
            Toast.makeText(
                this,
                "Accessibility service is not connected!",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        gestureInProgress = true
        setOverlayTouchPassthrough(
            enabled = false,
            x1 = x,
            y1 = y,
            x2 = x,
            y2 = y
        )

        val accepted = try {
            accessibility.tap(x, y) { completed ->
                finishInjectedGesture(completed)
            }
        } catch (_: Exception) {
            false
        }

        if (!accepted) {
            finishInjectedGesture(false)
            Toast.makeText(
                this,
                "Android rejected the tap gesture",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun dispatchSwipeThrough(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long
    ) {
        if (gestureInProgress || serviceDestroyed) return

        val accessibility = GyropadAccessibilityService.instance ?: return
        gestureInProgress = true
        setOverlayTouchPassthrough(
            enabled = false,
            x1 = x1,
            y1 = y1,
            x2 = x2,
            y2 = y2
        )

        val accepted = try {
            accessibility.swipe(
                x1, y1, x2, y2, durationMs
            ) { completed ->
                finishInjectedGesture(completed)
            }
        } catch (_: Exception) {
            false
        }

        if (!accepted) finishInjectedGesture(false)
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
                    p.x = (originX + (event.rawX - downX).toInt())
                        .coerceIn(0, (screenW - v.width).coerceAtLeast(0))
                    p.y = (originY + (event.rawY - downY).toInt())
                        .coerceIn(0, (screenH - v.height).coerceAtLeast(0))
                    try { wm.updateViewLayout(v, p) } catch (_: Exception) {}
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> true
                else -> true
            }
        }
    }

    private fun addButton(key: String, text: String, x: Int, y: Int) {
        val v = label(key, text)

        v.setOnClickListener {
            if (editing || gestureInProgress) return@setOnClickListener

            when (key) {
                "edit" -> openEditMode()
                "gyro" -> {
                    gyroOn = !gyroOn
                    v.text = if (gyroOn) "GYRO: ON" else "GYRO: OFF"
                    Toast.makeText(
                        this,
                        if (gyroOn) "Gyro enabled" else "Gyro disabled",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                else -> {
                    val xy = IntArray(2)
                    v.getLocationOnScreen(xy)
                    val tx = xy[0] + v.width / 2f
                    val ty = xy[1] + v.height / 2f
                    dispatchTapThrough(tx, ty)
                }
            }
        }

        installDrag(key, v)

        val d = dp(style(key).sizeDp)
            .coerceAtMost(minOf(screenW, screenH).coerceAtLeast(1))
        add(key, v, x, y, d, d)
    }

    private inner class JoystickView : View(this) {
        private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(100, 210, 215, 225)
            style = Paint.Style.FILL
        }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(180, 235, 238, 245)
            style = Paint.Style.STROKE
            strokeWidth = dp(2).toFloat()
        }
        private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(220, 65, 145, 230)
            style = Paint.Style.FILL
        }
        private var knobX = 0f
        private var knobY = 0f
        private var dragging = false
        private var downX = 0f
        private var downY = 0f
        private var originX = 0
        private var originY = 0

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val radius = minOf(width, height) * 0.43f
            canvas.drawCircle(cx, cy, radius, basePaint)
            canvas.drawCircle(cx, cy, radius, ringPaint)
            val kx = if (dragging) knobX else cx
            val ky = if (dragging) knobY else cy
            canvas.drawCircle(kx, ky, radius * 0.43f, knobPaint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val p = layouts["lstick"] ?: return false
            if (editing) {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX
                        downY = event.rawY
                        originX = p.x
                        originY = p.y
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        p.x = (originX + (event.rawX - downX).toInt())
                            .coerceIn(0, (screenW - width).coerceAtLeast(0))
                        p.y = (originY + (event.rawY - downY).toInt())
                            .coerceIn(0, (screenH - height).coerceAtLeast(0))
                        try { wm.updateViewLayout(this, p) } catch (_: Exception) {}
                        return true
                    }
                    else -> return true
                }
            }

            val cx = width / 2f
            val cy = height / 2f
            val maxR = minOf(width, height) * 0.34f

            when (event.action) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    dragging = true
                    var dx = event.x - cx
                    var dy = event.y - cy
                    val dist = hypot(dx, dy)
                    if (dist > maxR) {
                        dx = dx / dist * maxR
                        dy = dy / dist * maxR
                    }
                    knobX = cx + dx
                    knobY = cy + dy
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging && maxR > 0f) {
                        val dx = knobX - cx
                        val dy = knobY - cy
                        val nx = dx / maxR
                        val ny = dy / maxR
                        val startX = p.x + cx
                        val startY = p.y + cy
                        val endX = (startX + nx * dp(95))
                            .coerceIn(0f, screenW.toFloat())
                        val endY = (startY + ny * dp(95))
                            .coerceIn(0f, screenH.toFloat())
                        if (abs(nx) > 0.12f || abs(ny) > 0.12f) {
                            dispatchSwipeThrough(startX, startY, endX, endY, 180)
                        }
                    }
                    dragging = false
                    knobX = cx
                    knobY = cy
                    invalidate()
                    return true
                }
            }
            return true
        }
    }

    private fun addJoystick() {
        val v = JoystickView()
        val d = dp(style("lstick").sizeDp)
            .coerceAtMost(minOf(screenW, screenH).coerceAtLeast(1))
        add("lstick", v, dp(225), screenH - dp(155), d, d)
    }

    private fun addAimPad() {
        val key = "aim"
        val v = label(key, "AIM / SWIPE", 12f)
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
                        p.x = (dragOriginX + (e.rawX - dragDownX).toInt())
                            .coerceIn(0, (screenW - v.width).coerceAtLeast(0))
                        p.y = (dragOriginY + (e.rawY - dragDownY).toInt())
                            .coerceIn(0, (screenH - v.height).coerceAtLeast(0))
                        try { wm.updateViewLayout(v, p) } catch (_: Exception) {}
                        true
                    }
                    else -> true
                }
            } else {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        sx = e.rawX
                        sy = e.rawY
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        val factor = aimSensitivity / 100f
                        val endX = (sx + (e.rawX - sx) * factor)
                            .coerceIn(0f, screenW.toFloat())
                        val endY = (sy + (e.rawY - sy) * factor)
                            .coerceIn(0f, screenH.toFloat())
                        dispatchSwipeThrough(sx, sy, endX, endY, 130)
                        true
                    }
                    else -> true
                }
            }
        }

        val s = style(key)
        add(
            key, v,
            screenW - dp(220), screenH / 2 - dp(60),
            dp(s.sizeDp).coerceAtMost(screenW.coerceAtLeast(1)),
            dp((s.sizeDp * 0.66f).toInt()).coerceAtMost(screenH.coerceAtLeast(1))
        )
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
        addJoystick()
        val rx = screenW - dp(170)
        val ry = screenH - dp(185)
        addButton("y", "Y", rx + dp(55), ry)
        addButton("x", "X", rx, ry + dp(55))
        addButton("b", "B", rx + dp(110), ry + dp(55))
        addButton("a", "A", rx + dp(55), ry + dp(110))
        addButton("r3", "R3", screenW - dp(90), screenH / 2 + dp(90))
        addAimPad()
        addButton("edit", "EDIT", screenW / 2 - dp(38), dp(72))
        addButton("gyro", "GYRO: OFF", screenW / 2 - dp(45), dp(118))
    }

    private fun openEditMode() {
        editing = true
        showEditPanel()
        Toast.makeText(
            this,
            "Select a control, then drag it or adjust its settings",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun closeEditMode() {
        editing = false
        removeEditPanel()
    }

    private fun showEditPanel() {
        if (editPanel != null) return

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.argb(248, 24, 26, 30))
                cornerRadius = dp(14).toFloat()
            }
        }

        val heading = TextView(this).apply {
            text = "CUSTOMIZE EACH CONTROL"
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
        }
        panel.addView(heading)

        val scroll = HorizontalScrollView(this)
        val choices = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        controlNames.forEach { (key, name) ->
            choices.addView(
                panelButton(name) {
                    selectedKey = key
                    updateEditorSliders()
                },
                LinearLayout.LayoutParams(dp(104), dp(42))
            )
        }
        scroll.addView(choices)
        panel.addView(scroll)

        val selected = TextView(this).apply {
            tag = "selected_label"
            setTextColor(Color.WHITE)
            textSize = 12f
            text = "Selected: ${controlNames[selectedKey]}"
        }
        panel.addView(selected)

        sizeValue = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
        }
        panel.addView(sizeValue)

        sizeSeek = SeekBar(this).apply {
            max = 1972 // 28dp through 2000dp
            setOnSeekBarChangeListener(sliderListener { value ->
                val old = style(selectedKey)
                styles[selectedKey] = old.copy(sizeDp = value + 28)
                updateControlStyle(selectedKey)
                updateEditorSliders()
            })
        }
        panel.addView(sizeSeek)

        alphaValue = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
        }
        panel.addView(alphaValue)

        alphaSeek = SeekBar(this).apply {
            max = 95
            setOnSeekBarChangeListener(sliderListener { value ->
                val old = style(selectedKey)
                styles[selectedKey] = old.copy(opacity = value + 5)
                updateControlStyle(selectedKey)
                updateEditorSliders()
            })
        }
        panel.addView(alphaSeek)

        aimSensitivityValue = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
        }
        panel.addView(aimSensitivityValue)

        aimSensitivitySeek = SeekBar(this).apply {
            max = 275
            setOnSeekBarChangeListener(sliderListener { value ->
                aimSensitivity = value + 25
                updateEditorSliders()
            })
        }
        panel.addView(aimSensitivitySeek)

        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        buttons.addView(
            panelButton("SAVE") { persist(); closeEditMode() },
            LinearLayout.LayoutParams(0, dp(44), 1f)
        )
        buttons.addView(
            panelButton("CANCEL") { restore(saved); closeEditMode() },
            LinearLayout.LayoutParams(0, dp(44), 1f)
        )
        panel.addView(buttons)

        editPanel = panel
        val p = WindowManager.LayoutParams(
            dp(310), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }
        wm.addView(panel, p)
        updateEditorSliders()
    }

    private fun sliderListener(changed: (Int) -> Unit) =
        object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(
                bar: SeekBar?,
                progress: Int,
                fromUser: Boolean
            ) {
                if (fromUser) changed(progress)
            }
            override fun onStartTrackingTouch(bar: SeekBar?) {}
            override fun onStopTrackingTouch(bar: SeekBar?) {}
        }

    private fun updateEditorSliders() {
        val s = style(selectedKey)
        sizeValue?.text = "Size: ${s.sizeDp} dp"
        alphaValue?.text = "Transparency: ${s.opacity}%"

        sizeSeek?.let {
            val targetProgress = (s.sizeDp - 28).coerceIn(0, 1972)
            if (it.progress != targetProgress) it.progress = targetProgress
        }
        alphaSeek?.let {
            if (it.progress != s.opacity - 5) it.progress = s.opacity - 5
        }

        aimSensitivityValue?.text = "AIM swipe sensitivity: ${aimSensitivity}%"
        aimSensitivitySeek?.let {
            if (it.progress != aimSensitivity - 25) {
                it.progress = aimSensitivity - 25
            }
        }

        (editPanel as? LinearLayout)?.let { root ->
            findSelectedLabel(root)?.text =
                "Selected: ${controlNames[selectedKey]}"
        }
    }

    private fun findSelectedLabel(root: LinearLayout): TextView? {
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            if (child is TextView && child.tag == "selected_label") return child
        }
        return null
    }

    private fun updateControlStyle(key: String) {
        val view = views[key] ?: return
        val s = style(key)
        val p = layouts[key] ?: return
        val width = dp(s.sizeDp).coerceAtMost(screenW.coerceAtLeast(1))
        val requestedHeight =
            if (key == "aim") dp((s.sizeDp * 0.66f).toInt()) else dp(s.sizeDp)
        val height = requestedHeight.coerceAtMost(screenH.coerceAtLeast(1))
        p.width = width
        p.height = height
        if (view !is JoystickView) view.background = backgroundFor(key)
        try { wm.updateViewLayout(view, p) } catch (_: Exception) {}
        view.invalidate()
    }

    private fun panelButton(text: String, action: () -> Unit): TextView =
        TextView(this).apply {
            this.text = text
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            textSize = 11f
            setPadding(dp(5), 0, dp(5), 0)
            background = GradientDrawable().apply {
                setColor(Color.argb(180, 65, 70, 80))
                cornerRadius = dp(8).toFloat()
            }
            setOnClickListener { action() }
        }

    private fun removeEditPanel() {
        editPanel?.let {
            try { wm.removeView(it) } catch (_: Exception) {}
        }
        editPanel = null
        sizeSeek = null
        alphaSeek = null
        sizeValue = null
        alphaValue = null
        aimSensitivitySeek = null
        aimSensitivityValue = null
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
            dispatchSwipeThrough(
                cx,
                cy,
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
        handler.removeCallbacksAndMessages(null)
        sensors.unregisterListener(this)
        originalOverlayFlags.clear()
        removeEditPanel()
        views.values.toList().forEach {
            try { wm.removeView(it) } catch (_: Exception) {}
        }
        views.clear()
        layouts.clear()
        super.onDestroy()
    }
}
