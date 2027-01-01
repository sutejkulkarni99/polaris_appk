package com.quietpanel.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View

/**
 * Shows the voice figure (AvatarArt) over the panel while somebody talks with Polaris, and fades it out afterwards.
 * Touches go through to the screen below. Draws about 30 pictures per second, and none at all while hidden.
 */
class AvatarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val art = AvatarArt()
    private val shade = Paint()
    private var on = false
    private var wanted = false
    private var still = false
    private var fade = 0f
    private var dim = 1f
    private var lastMs = 0L
    private var nextPose: AvatarArt.Pose? = null
    private val goNext = Runnable { nextPose?.let { art.pose = it }; nextPose = null }

    /** false = the user chose "off" */
    val isOn: Boolean get() = on
    /** true while the figure is on the screen and not fading out */
    val isShowing: Boolean get() = on && wanted

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE
    }

    /** key: pip, radio, astro, bloom or off */
    fun setAvatar(key: String) {
        val kind = AvatarArt.Kind.of(key)
        on = kind != null
        if (kind != null) art.kind = kind
        if (!on) { wanted = false; fade = 0f; removeCallbacks(goNext); visibility = GONE }
        invalidate()
    }

    /** Small still picture for the settings. */
    fun setPicture(kind: AvatarArt.Kind) {
        still = true; on = true; visibility = VISIBLE
        art.kind = kind; art.pose = AvatarArt.Pose.HAPPY; art.snap()
        invalidate()
    }

    /** Takes a pose. With ms > 0 the figure changes to [then] after that time. */
    fun show(pose: AvatarArt.Pose, ms: Long = 0L, then: AvatarArt.Pose? = null) {
        if (!on) return
        removeCallbacks(goNext)
        art.pose = pose
        nextPose = then
        if (ms > 0L && then != null) postDelayed(goNext, ms)
        if (!wanted) {
            if (fade <= 0f) { art.snap(); lastMs = 0L }
            wanted = true
        }
        if (visibility != VISIBLE) visibility = VISIBLE
        invalidate()
    }

    fun hide() {
        if (!wanted) return
        wanted = false
        removeCallbacks(goNext)
        invalidate()
    }

    fun setMic(level: Float) { art.mic = level }

    fun setNight(night: Boolean) { dim = if (night) 0.5f else 1f }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val dark = Color.argb(242, 0, 0, 0)
        shade.shader = if (w >= h) LinearGradient(w * .36f, 0f, w * .6f, 0f, Color.TRANSPARENT, dark, Shader.TileMode.CLAMP)
        else LinearGradient(0f, h * .62f, 0f, h * .8f, dark, Color.TRANSPARENT, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        if (!on || width <= 0 || height <= 0) return
        if (still) { art.drawFit(canvas, width.toFloat(), height.toFloat()); return }
        val now = SystemClock.uptimeMillis()
        val dt = if (lastMs == 0L) 0.016f else ((now - lastMs) / 1000f).coerceIn(0.001f, 0.05f)
        lastMs = now
        fade = (fade + (if (wanted) dt else -dt) / 0.28f).coerceIn(0f, 1f)
        if (!wanted && fade <= 0f) { lastMs = 0L; post { if (!wanted) visibility = GONE }; return }
        art.step(dt)
        shade.alpha = (255 * fade).toInt()
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), shade)
        val a = (255 * fade * dim).toInt()
        if (a < 255) canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), a) else canvas.save()
        art.draw(canvas, width.toFloat(), height.toFloat())
        canvas.restore()
        postInvalidateDelayed(33L)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(goNext)
        super.onDetachedFromWindow()
    }
}
