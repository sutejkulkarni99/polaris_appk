package com.quietpanel.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

/** A tiny panel with the clock and the figure in its corner: shows how big the chosen size is. */
class SizePreview(context: Context) : View(context) {
    private val art = AvatarArt()
    private var shown = false
    private var part = .34f
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()

    fun set(kind: AvatarArt.Kind?, size: Float) {
        shown = kind != null
        if (kind != null) { art.kind = kind; art.pose = AvatarArt.Pose.HAPPY; art.snap() }
        part = size
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        box.set(1f, 1f, w - 1f, h - 1f)
        ink.style = Paint.Style.FILL; ink.color = Color.BLACK; canvas.drawRoundRect(box, h * .08f, h * .08f, ink)
        ink.style = Paint.Style.STROKE; ink.strokeWidth = h * .012f; ink.color = 0xFF3A3F48.toInt(); canvas.drawRoundRect(box, h * .08f, h * .08f, ink)
        ink.style = Paint.Style.FILL; ink.color = 0xFF9AA0AA.toInt(); ink.textSize = h * .26f; canvas.drawText("10:42", w * .08f, h * .55f, ink)
        if (!shown) return
        val high = h * part
        art.drawCorner(canvas, w, h * .985f, w * (1f - high / 620f * 215f / w).coerceAtMost(.9f), high, 0f, 0f, 0f)
    }
}
