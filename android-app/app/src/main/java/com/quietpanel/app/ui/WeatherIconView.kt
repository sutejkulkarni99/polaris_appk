package com.quietpanel.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Crisp hardware-accelerated vector weather icon drawn directly on Canvas,
 * scaling cleanly at any DPI from Tab S2 (264dpi) to OnePlus 6T (402dpi).
 */
class WeatherIconView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var weatherCode: Int = 0
    private var isDay: Boolean = true

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }
    private val rect = RectF()
    private val boltPath = Path()

    fun setWeather(code: Int, day: Boolean) {
        if (weatherCode == code && isDay == day) return
        weatherCode = code
        isDay = day
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = min(width, height).toFloat()
        if (size <= 0f) return
        val s = size / 64f
        canvas.save()
        canvas.translate((width - size) * 0.5f, (height - size) * 0.5f)
        canvas.scale(s, s)

        when {
            weatherCode == 0 -> if (isDay) drawSun(canvas, 32f, 32f, 12f) else drawMoon(canvas, 32f, 32f, 15f)
            weatherCode <= 2 -> {
                if (isDay) drawSun(canvas, 22f, 22f, 8f) else drawMoon(canvas, 22f, 21f, 10f)
                drawCloud(canvas, Color.parseColor("#D7DBE2"), 0f, 0f, 1f)
            }
            weatherCode == 3 -> {
                drawCloud(canvas, Color.parseColor("#7C828E"), 6f, -6f, 0.8f)
                drawCloud(canvas, Color.parseColor("#D7DBE2"), 0f, 0f, 1f)
            }
            weatherCode == 45 || weatherCode == 48 -> {
                drawCloud(canvas, Color.parseColor("#D7DBE2"), 0f, 0f, 1f)
                strokePaint.color = Color.parseColor("#7C828E")
                strokePaint.strokeWidth = 2.8f
                canvas.drawLine(12f, 53f, 52f, 53f, strokePaint)
                canvas.drawLine(20f, 59f, 44f, 59f, strokePaint)
            }
            (weatherCode in 51..67) || (weatherCode in 80..82) -> {
                drawCloud(canvas, Color.parseColor("#D7DBE2"), 0f, 0f, 1f)
                strokePaint.color = Color.parseColor("#74B9FF")
                strokePaint.strokeWidth = 2.8f
                canvas.drawLine(24f, 51f, 20f, 59f, strokePaint)
                canvas.drawLine(34f, 51f, 30f, 59f, strokePaint)
                canvas.drawLine(44f, 51f, 40f, 59f, strokePaint)
            }
            (weatherCode in 71..77) || weatherCode == 85 || weatherCode == 86 -> {
                drawCloud(canvas, Color.parseColor("#D7DBE2"), 0f, 0f, 1f)
                fillPaint.color = Color.parseColor("#F3F2EE")
                canvas.drawCircle(22f, 54f, 2.6f, fillPaint)
                canvas.drawCircle(32f, 58f, 2.6f, fillPaint)
                canvas.drawCircle(42f, 54f, 2.6f, fillPaint)
            }
            weatherCode >= 95 -> {
                drawCloud(canvas, Color.parseColor("#D7DBE2"), 0f, 0f, 1f)
                fillPaint.color = Color.parseColor("#EAB354")
                boltPath.reset()
                boltPath.moveTo(35f, 43f)
                boltPath.lineTo(26f, 55f)
                boltPath.lineTo(32f, 55f)
                boltPath.lineTo(28f, 63f)
                boltPath.lineTo(41f, 50f)
                boltPath.lineTo(35f, 50f)
                boltPath.close()
                canvas.drawPath(boltPath, fillPaint)
            }
            else -> drawCloud(canvas, Color.parseColor("#D7DBE2"), 0f, 0f, 1f)
        }

        canvas.restore()
    }

    private fun drawSun(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        strokePaint.color = Color.parseColor("#EAB354")
        strokePaint.strokeWidth = 2.6f
        for (i in 0 until 8) {
            val a = (i * Math.PI / 4.0)
            val x1 = cx + (cos(a) * (r + 4.5)).toFloat()
            val y1 = cy + (sin(a) * (r + 4.5)).toFloat()
            val x2 = cx + (cos(a) * (r + 8.0)).toFloat()
            val y2 = cy + (sin(a) * (r + 8.0)).toFloat()
            canvas.drawLine(x1, y1, x2, y2, strokePaint)
        }
        fillPaint.color = Color.parseColor("#F4C76A")
        canvas.drawCircle(cx, cy, r, fillPaint)
    }

    @Suppress("DEPRECATION")
    private fun drawMoon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val count = canvas.saveLayer(0f, 0f, 64f, 64f, null, Canvas.ALL_SAVE_FLAG)
        fillPaint.color = Color.parseColor("#CBD5E1")
        canvas.drawCircle(cx, cy, r, fillPaint)
        canvas.drawCircle(cx + r * 0.55f, cy - r * 0.45f, r * 0.82f, clearPaint)
        canvas.restoreToCount(count)
    }

    private fun drawCloud(canvas: Canvas, color: Int, tx: Float, ty: Float, scale: Float) {
        canvas.save()
        canvas.translate(tx, ty)
        canvas.scale(scale, scale)
        fillPaint.color = color
        canvas.drawCircle(24f, 36f, 10f, fillPaint)
        canvas.drawCircle(36f, 29f, 13f, fillPaint)
        canvas.drawCircle(47f, 37f, 9f, fillPaint)
        rect.set(14f, 36f, 56f, 46f)
        canvas.drawRoundRect(rect, 5f, 5f, fillPaint)
        canvas.restore()
    }
}
