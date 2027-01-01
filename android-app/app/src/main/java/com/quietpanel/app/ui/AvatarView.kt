package com.quietpanel.app.ui

import android.content.Context
import android.graphics.Canvas
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View

/**
 * The small voice figure (AvatarArt) in the lower right corner: it comes while somebody talks with Polaris and ducks away afterwards.
 * Touches go through to the screen below. Draws about 30 pictures per second, and none at all while hidden.
 */
class AvatarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val art = AvatarArt()
    private val walk = CornerWalk()
    private var on = false
    private var wanted = false
    private var still = false
    private var fade = 0f
    private var dim = 1f
    private var part = CornerWalk.sizeOf("m")
    private var floorUp = 0f
    private var floorNow = 0f
    private var lastMs = 0L
    private var nextPose: AvatarArt.Pose? = null
    private val goNext = Runnable { nextPose?.let { take(it) }; nextPose = null }
    private val goHome = Runnable { hide() }

    /** false = the user chose "off" */
    val isOn: Boolean get() = on
    /** true while the figure is on the screen and not leaving */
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
        if (!on) { wanted = false; fade = 0f; removeCallbacks(goNext); removeCallbacks(goHome); visibility = GONE }
        invalidate()
    }

    /** s, m, l or xl */
    fun setSize(key: String) { part = CornerWalk.sizeOf(key); invalidate() }

    /** How far above the lower edge the figure stands (upright phones: on top of the voice card). */
    fun setFloor(up: Float) { floorUp = up.coerceAtLeast(0f) }

    /** Small still picture for the settings. */
    fun setPicture(kind: AvatarArt.Kind) {
        still = true; on = true; visibility = VISIBLE
        art.kind = kind; art.pose = AvatarArt.Pose.HAPPY; art.snap()
        invalidate()
    }

    private fun take(pose: AvatarArt.Pose) {
        art.pose = pose
        walk.mode = when (pose) {
            AvatarArt.Pose.LISTEN, AvatarArt.Pose.HUH, AvatarArt.Pose.CURIOUS -> CornerWalk.Mode.LISTEN
            AvatarArt.Pose.THINK -> CornerWalk.Mode.THINK
            AvatarArt.Pose.SPEAK, AvatarArt.Pose.ALERT -> CornerWalk.Mode.SPEAK
            AvatarArt.Pose.PEEK -> CornerWalk.Mode.PEEK
            AvatarArt.Pose.SLEEP -> CornerWalk.Mode.SLEEP
            else -> CornerWalk.Mode.STAND
        }
        if (pose == AvatarArt.Pose.HELLO || pose == AvatarArt.Pose.HAPPY || pose == AvatarArt.Pose.EXCITED) walk.jump()
    }

    /** Takes a pose. With ms > 0 the figure changes to [then] after that time. */
    fun show(pose: AvatarArt.Pose, ms: Long = 0L, then: AvatarArt.Pose? = null) {
        if (!on) return
        removeCallbacks(goNext); removeCallbacks(goHome)
        take(pose)
        nextPose = then
        if (ms > 0L && then != null) postDelayed(goNext, ms)
        if (!wanted) {
            if (fade <= 0f) { art.snap(); lastMs = 0L; floorNow = floorUp }
            wanted = true
        }
        if (visibility != VISIBLE) visibility = VISIBLE
        invalidate()
    }

    /** Looks out of the corner for a moment and leaves again. */
    fun visit(ms: Long) {
        if (!on || wanted) return
        show(AvatarArt.Pose.PEEK)
        postDelayed(goHome, ms)
    }

    /** Ducks behind the lower edge. */
    fun hide() {
        removeCallbacks(goHome)
        if (!wanted) return
        wanted = false
        removeCallbacks(goNext)
        walk.mode = CornerWalk.Mode.GONE
        invalidate()
    }

    fun setMic(level: Float) { art.mic = level }

    fun setNight(night: Boolean) { dim = if (night) 0.5f else 1f }

    override fun onDraw(canvas: Canvas) {
        if (!on || width <= 0 || height <= 0) return
        val w = width.toFloat(); val h = height.toFloat()
        if (still) { art.drawFit(canvas, w, h); return }
        val now = SystemClock.uptimeMillis()
        val dt = if (lastMs == 0L) 0.016f else ((now - lastMs) / 1000f).coerceIn(0.001f, 0.05f)
        lastMs = now
        fade = (fade + (if (wanted) dt else -dt * .55f) / 0.28f).coerceIn(0f, 1f)
        if (!wanted && (fade <= 0f || walk.isBelow)) { fade = 0f; lastMs = 0L; post { if (!wanted) visibility = GONE }; return }
        // wide panel: part of the height. Upright phone: the width decides, otherwise it would be huge.
        val high = part * (if (w >= h) h else minOf(h, w * 1.25f))
        walk.room(high / 620f * 215f / w)
        walk.step(dt); art.step(dt)
        floorNow += (floorUp - floorNow) * minOf(1f, dt * 7f)
        val a = (255 * fade * dim).toInt()
        if (a < 255) canvas.saveLayerAlpha(0f, 0f, w, h, a) else canvas.save()
        art.drawCorner(canvas, w, h - floorNow, w * walk.x, high, walk.duck, walk.lean, walk.hop)
        canvas.restore()
        postInvalidateDelayed(33L)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(goNext); removeCallbacks(goHome)
        super.onDetachedFromWindow()
    }
}
