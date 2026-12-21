package com.quietpanel.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import com.quietpanel.app.data.HourlySlot
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Canvas hourly temperature trend curve and precipitation probability bars.
 * Zero extra dependencies, hardware-accelerated, adapts cleanly to OLED/LCD accent palettes.
 */
class WeatherSparklineView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var slots: List<HourlySlot> = emptyList()
    private var accentColor: Int = Color.parseColor("#EAB354")
    private var rainColor: Int = Color.parseColor("#74B9FF")
    private var nightMode: Boolean = false

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePath = Path()
    private val areaPath = Path()

    fun setData(data: List<HourlySlot>, accent: Int, isNight: Boolean) {
        slots = data
        accentColor = accent
        nightMode = isNight
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (slots.size < 2) return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val density = resources.displayMetrics.density
        val padX = 12f * density
        val topPad = 8f * density
        val bottomPad = 4f * density
        val chartW = max(1f, w - padX * 2f)
        val chartH = max(1f, h - topPad - bottomPad)

        var minT = Double.MAX_VALUE
        var maxT = -Double.MAX_VALUE
        for (s in slots) {
            if (s.tempC < minT) minT = s.tempC
            if (s.tempC > maxT) maxT = s.tempC
        }
        val span = max(2.0, maxT - minT)
        val count = slots.size
        val stepX = chartW / (count - 1)

        // Subtle precipitation bars at bottom
        val barW = max(4f * density, stepX * 0.24f)
        barPaint.color = Color.argb(if (nightMode) 65 else 90, Color.red(rainColor), Color.green(rainColor), Color.blue(rainColor))
        for (i in 0 until count) {
            val p = slots[i].precipProb.coerceIn(0, 100)
            if (p >= 15) {
                val cx = padX + i * stepX
                val bh = (chartH * 0.65f) * (p / 100f)
                canvas.drawRoundRect(
                    cx - barW * 0.5f,
                    h - bottomPad - bh,
                    cx + barW * 0.5f,
                    h - bottomPad,
                    barW * 0.35f,
                    barW * 0.35f,
                    barPaint
                )
            }
        }

        // Smooth cubic curve for temperature
        linePath.reset()
        areaPath.reset()
        val ptsX = FloatArray(count)
        val ptsY = FloatArray(count)
        for (i in 0 until count) {
            ptsX[i] = padX + i * stepX
            val norm = ((slots[i].tempC - minT) / span).toFloat()
            ptsY[i] = topPad + (1f - norm) * (chartH * 0.78f)
        }

        linePath.moveTo(ptsX[0], ptsY[0])
        areaPath.moveTo(ptsX[0], h - bottomPad)
        areaPath.lineTo(ptsX[0], ptsY[0])
        for (i in 1 until count) {
            val prevX = ptsX[i - 1]
            val prevY = ptsY[i - 1]
            val curX = ptsX[i]
            val curY = ptsY[i]
            val midX = (prevX + curX) * 0.5f
            linePath.cubicTo(midX, prevY, midX, curY, curX, curY)
            areaPath.cubicTo(midX, prevY, midX, curY, curX, curY)
        }
        areaPath.lineTo(ptsX[count - 1], h - bottomPad)
        areaPath.close()

        val areaAlphaTop = if (nightMode) 36 else 56
        fillPaint.shader = LinearGradient(
            0f,
            topPad,
            0f,
            h - bottomPad,
            Color.argb(areaAlphaTop, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(areaPath, fillPaint)

        linePaint.strokeWidth = 2.0f * density
        linePaint.color = accentColor
        linePaint.alpha = if (nightMode) 170 else 235
        canvas.drawPath(linePath, linePaint)

        // Subtle dots
        dotPaint.color = accentColor
        for (i in 0 until count) {
            val r = if (i == 0) 3.2f * density else 2.0f * density
            dotPaint.alpha = if (i == 0) 255 else if (nightMode) 140 else 190
            canvas.drawCircle(ptsX[i], ptsY[i], r, dotPaint)
        }
    }
}
