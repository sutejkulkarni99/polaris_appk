package com.quietpanel.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.view.MotionEvent
import android.view.View
import com.quietpanel.app.data.LampState
import com.quietpanel.app.data.LightColorPreset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

class ColorWheelView(context: Context) : View(context) {

    var onColorChanged: ((hue: Int, sat: Int, isFinal: Boolean) -> Unit)? = null

    private var currentHue: Float = 0f
    private var currentSat: Float = 0f

    private var cx: Float = 0f
    private var cy: Float = 0f
    private var radius: Float = 0f

    private val wheelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val satPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpF(1.5f)
        color = Color.argb(80, 255, 255, 255)
    }
    private val markerOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpF(3f)
        color = Color.argb(200, 0, 0, 0)
    }
    private val markerInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpF(2f)
        color = Color.WHITE
    }
    private val markerFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private fun dpF(v: Float): Float = v * resources.displayMetrics.density

    fun setColor(hue: Int, sat: Int) {
        currentHue = ((hue % 360) + 360) % 360f
        currentSat = sat.coerceIn(0, 100) / 100f
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxSize = dpF(220f).roundToInt()
        val wMode = MeasureSpec.getMode(widthMeasureSpec)
        val wSize = MeasureSpec.getSize(widthMeasureSpec)
        val hMode = MeasureSpec.getMode(heightMeasureSpec)
        val hSize = MeasureSpec.getSize(heightMeasureSpec)

        var size = maxSize
        if (wMode != MeasureSpec.UNSPECIFIED && wSize > 0) {
            size = min(size, wSize)
        }
        if (hMode != MeasureSpec.UNSPECIFIED && hSize > 0) {
            size = min(size, hSize)
        }
        setMeasuredDimension(size, size)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cx = w / 2f
        cy = h / 2f
        val pad = dpF(10f)
        radius = (min(w, h) / 2f - pad).coerceAtLeast(1f)

        val sweepColors = IntArray(7) { i ->
            val hue = (i * 60f) % 360f
            Color.HSVToColor(floatArrayOf(hue, 1f, 1f))
        }
        wheelPaint.shader = SweepGradient(cx, cy, sweepColors, null)
        satPaint.shader = RadialGradient(
            cx,
            cy,
            radius,
            Color.WHITE,
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (radius <= 1f) return

        canvas.drawCircle(cx, cy, radius, wheelPaint)
        canvas.drawCircle(cx, cy, radius, satPaint)
        canvas.drawCircle(cx, cy, radius, borderPaint)

        val angleRad = currentHue * (PI / 180.0)
        val dist = currentSat * radius
        val mx = cx + (cos(angleRad) * dist).toFloat()
        val my = cy + (sin(angleRad) * dist).toFloat()
        val markerR = dpF(9f)

        markerFillPaint.color = Color.HSVToColor(floatArrayOf(currentHue, currentSat, 1f))
        canvas.drawCircle(mx, my, markerR, markerFillPaint)
        canvas.drawCircle(mx, my, markerR + dpF(0.5f), markerOuterPaint)
        canvas.drawCircle(mx, my, markerR, markerInnerPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || radius <= 1f) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                updateFromPoint(event.x, event.y, isFinal = false)
                return true
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                updateFromPoint(event.x, event.y, isFinal = true)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromPoint(x: Float, y: Float, isFinal: Boolean) {
        val dx = x - cx
        val dy = y - cy
        val dist = hypot(dx, dy).coerceAtMost(radius)
        val sat = (dist / radius).coerceIn(0f, 1f)
        var deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
        if (deg < 0f) deg += 360f
        currentHue = deg % 360f
        currentSat = sat
        invalidate()

        val hueInt = currentHue.roundToInt() % 360
        val satInt = (currentSat * 100f).roundToInt().coerceIn(0, 100)
        onColorChanged?.invoke(hueInt, satInt, isFinal)
    }
}

internal fun blendArgb(c1: Int, c2: Int, t: Float): Int {
    val f = t.coerceIn(0f, 1f)
    val a = (Color.alpha(c1) + (Color.alpha(c2) - Color.alpha(c1)) * f).roundToInt()
    val r = (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * f).roundToInt()
    val g = (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * f).roundToInt()
    val b = (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * f).roundToInt()
    return Color.argb(a, r, g, b)
}

internal fun kelvinToColorInt(k: Int): Int {
    val warm = Color.parseColor("#FFA757")
    val neutral = Color.parseColor("#FFE4CE")
    val cool = Color.parseColor("#DCE6FF")
    val clamped = k.coerceIn(2200, 6500)
    return if (clamped <= 4000) {
        val t = (clamped - 2200f) / (4000f - 2200f)
        blendArgb(warm, neutral, t)
    } else {
        val t = (clamped - 4000f) / (6500f - 4000f)
        blendArgb(neutral, cool, t)
    }
}

internal fun lampSwatchColor(mode: String, colorTempK: Int?, hue: Int?, sat: Int?): Int {
    return if (mode == "color" && hue != null && sat != null && sat >= 15) {
        Color.HSVToColor(floatArrayOf(((hue % 360) + 360) % 360f, sat.coerceIn(0, 100) / 100f, 1f))
    } else if (mode == "color" && sat != null && sat < 15) {
        Color.parseColor("#F5F5F0")
    } else {
        kelvinToColorInt(colorTempK ?: 2700)
    }
}

internal fun nearestColorName(hue: Int, sat: Int, presets: List<LightColorPreset>): String {
    if (sat < 15) return "White"
    if (presets.isNotEmpty()) {
        val best = presets.minByOrNull { p ->
            val diff = abs(((hue % 360) + 360) % 360 - ((p.hue % 360) + 360) % 360)
            min(diff, 360 - diff)
        }
        if (best != null) return best.name
    }
    val h = ((hue % 360) + 360) % 360
    return when {
        h < 20 || h >= 340 -> "Red"
        h < 45 -> "Orange"
        h < 70 -> "Yellow"
        h < 160 -> "Green"
        h < 200 -> "Cyan"
        h < 260 -> "Blue"
        h < 300 -> "Purple"
        else -> "Pink"
    }
}

internal fun lampStatusSubtitle(
    lamp: LampState,
    colors: List<LightColorPreset>,
    offLabel: String
): String {
    if (!lamp.online) {
        return lamp.message.ifBlank { offLabel }
    }
    if (!lamp.isOn) {
        return offLabel
    }
    val bri = lamp.brightness
    val detail = if (lamp.mode == "color" && lamp.hue != null && lamp.sat != null) {
        nearestColorName(lamp.hue, lamp.sat, colors)
    } else if (lamp.colorTempK != null) {
        "${lamp.colorTempK} K"
    } else {
        ""
    }
    return when {
        bri != null && detail.isNotBlank() -> "$bri % · $detail"
        bri != null -> "$bri %"
        detail.isNotBlank() -> detail
        else -> ""
    }
}
