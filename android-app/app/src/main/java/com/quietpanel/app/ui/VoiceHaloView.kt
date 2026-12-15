package com.quietpanel.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import androidx.core.content.ContextCompat
import com.quietpanel.app.R

class VoiceHaloView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class Mode { OFF, LISTENING, THINKING, RINGING }

    private val density = resources.displayMetrics.density
    private val cornerRadius = 18f * density
    private val inset = 1.5f * density
    private val accentColor = ContextCompat.getColor(context, R.color.accent)
    private val dangerColor = ContextCompat.getColor(context, R.color.danger)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        color = accentColor
    }

    private var mode: Mode = Mode.OFF
    private var currentAlpha: Float = 0f
    private var pulseAnimator: ValueAnimator? = null

    init {
        isClickable = false
        isFocusable = false
    }

    fun setMode(next: Mode) {
        if (mode == next) return
        mode = next
        pulseAnimator?.cancel()
        pulseAnimator = null

        when (next) {
            Mode.OFF -> {
                currentAlpha = 0f
                visibility = GONE
                invalidate()
            }
            Mode.LISTENING -> {
                paint.color = accentColor
                currentAlpha = 0.45f
                visibility = VISIBLE
                invalidate()
            }
            Mode.THINKING -> {
                paint.color = accentColor
                visibility = VISIBLE
                pulseAnimator = ValueAnimator.ofFloat(0.22f, 0.85f).apply {
                    duration = 1100L
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    interpolator = AccelerateDecelerateInterpolator()
                    addUpdateListener { anim ->
                        currentAlpha = anim.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
            Mode.RINGING -> {
                paint.color = dangerColor
                visibility = VISIBLE
                pulseAnimator = ValueAnimator.ofFloat(0.35f, 1.0f).apply {
                    duration = 650L
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    interpolator = AccelerateDecelerateInterpolator()
                    addUpdateListener { anim ->
                        currentAlpha = anim.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
        }
    }

    fun setLevel(lvl: Float) {
        if (mode != Mode.LISTENING) return
        currentAlpha = (0.45f + lvl * 0.55f).coerceIn(0.4f, 1f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (mode == Mode.OFF || width <= 0 || height <= 0) return
        paint.alpha = (currentAlpha * 255f).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(
            inset,
            inset,
            width - inset,
            height - inset,
            cornerRadius,
            cornerRadius,
            paint
        )
    }

    override fun onDetachedFromWindow() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        super.onDetachedFromWindow()
    }
}
