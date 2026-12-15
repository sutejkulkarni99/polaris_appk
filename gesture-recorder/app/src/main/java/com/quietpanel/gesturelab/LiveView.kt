package com.quietpanel.gesturelab

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.log10
import kotlin.math.max

/** Live plot: run timeline with cue + gesture window, mic levels (L/R, dB), proximity and light. */
class LiveView(context: Context) : View(context) {
    private val n = 400                       // 8 s at 50 Hz
    private val lvlL = FloatArray(n) { -90f }
    private val lvlR = FloatArray(n) { -90f }
    private val prox = FloatArray(n) { Float.NaN }
    private val light = FloatArray(n) { Float.NaN }
    private var head = 0
    @Volatile var runT = -1f                  // seconds since playback start, -1 = idle
    var durS = 8f
    var g0 = 3.5f
    var g1 = 5.0f
    var cue0 = 1.0f
    var proxMax = 5f

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dens = resources.displayMetrics.density

    @Synchronized fun push(l: Float, r: Float, px: Float, lx: Float) {
        lvlL[head] = (20 * log10(max(l, 1e-5f)))
        lvlR[head] = (20 * log10(max(r, 1e-5f)))
        prox[head] = px; light[head] = lx
        head = (head + 1) % n
    }

    @Synchronized override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        c.drawColor(Color.parseColor("#0D1117"))
        val pad = 8 * dens
        // timeline
        val tlTop = pad; val tlH = 26 * dens
        p.style = Paint.Style.FILL
        p.color = Color.parseColor("#161B22"); c.drawRoundRect(RectF(pad, tlTop, w - pad, tlTop + tlH), 6 * dens, 6 * dens, p)
        fun tx(t: Float) = pad + (w - 2 * pad) * (t / durS)
        p.color = Color.parseColor("#33E9C46A"); c.drawRect(tx(cue0), tlTop, tx(g0), tlTop + tlH, p)
        p.color = Color.parseColor("#662A9D8F"); c.drawRect(tx(g0), tlTop, tx(g1), tlTop + tlH, p)
        if (runT >= 0) {
            p.color = Color.WHITE; c.drawRect(tx(runT) - 1.5f * dens, tlTop - 3 * dens, tx(runT) + 1.5f * dens, tlTop + tlH + 3 * dens, p)
        }
        // plot area
        val top = tlTop + tlH + 10 * dens
        val ph = h - top - pad
        val levH = ph * 0.62f
        val senH = ph - levH - 6 * dens
        p.color = Color.parseColor("#11161F"); c.drawRect(pad, top, w - pad, top + levH, p); c.drawRect(pad, top + levH + 6 * dens, w - pad, h - pad, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 1.6f * dens
        fun yLev(db: Float) = top + levH * (1f - ((db + 90f) / 90f).coerceIn(0f, 1f))
        fun series(arr: FloatArray, col: Int, y: (Float) -> Float) {
            p.color = col
            var px = -1f; var py = -1f
            for (k in 0 until n) {
                val v = arr[(head + k) % n]
                val x = pad + (w - 2 * pad) * k / (n - 1)
                if (v.isNaN()) { px = -1f; continue }
                val yy = y(v)
                if (px >= 0) c.drawLine(px, py, x, yy, p)
                px = x; py = yy
            }
        }
        series(lvlL, Color.parseColor("#2A9D8F"), ::yLev)
        series(lvlR, Color.parseColor("#E76F51"), ::yLev)
        val sTop = top + levH + 6 * dens
        series(prox, Color.parseColor("#E9C46A")) { v -> sTop + senH * (0.1f + 0.8f * (v / max(proxMax, 0.1f)).coerceIn(0f, 1f)) }
        var lmax = 1f
        for (v in light) if (!v.isNaN() && v > lmax) lmax = v
        series(light, Color.parseColor("#8D99AE")) { v -> sTop + senH * (1f - 0.9f * (v / lmax).coerceIn(0f, 1f)) }
        p.style = Paint.Style.FILL; p.textSize = 11 * dens
        p.color = Color.parseColor("#2A9D8F"); c.drawText("mic 1 (L) dB", pad + 6 * dens, top + 14 * dens, p)
        p.color = Color.parseColor("#E76F51"); c.drawText("mic 2 (R) dB", pad + 100 * dens, top + 14 * dens, p)
        p.color = Color.parseColor("#E9C46A"); c.drawText("proximity", pad + 6 * dens, sTop + 14 * dens, p)
        p.color = Color.parseColor("#8D99AE"); c.drawText("light", pad + 90 * dens, sTop + 14 * dens, p)
    }
}
