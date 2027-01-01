package com.quietpanel.app.ui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

/**
 * Where the small voice figure is: it lives in the lower right corner, walks a few steps, ducks behind the lower edge
 * and looks out again somewhere else. Positions are parts of the panel width. No Android code, so it can be tested alone.
 */
class CornerWalk(private val rnd: () -> Float = { Math.random().toFloat() }) {
    enum class Mode { STAND, LISTEN, THINK, SPEAK, PEEK, SLEEP, GONE }

    var mode: Mode = Mode.GONE
        set(v) { if (field != v) { field = v; wait = if (v == Mode.PEEK) 1.6f else .6f } }
    var x = .9f; private set
    var duck = 1f; private set
    var lean = 0f; private set
    var hop = 0f; private set
    /** the corner, set by [room] */
    var from = .745f; private set
    var to = .945f; private set
    private var goalX = .9f
    private var wait = 1.5f
    private var hopT = 9f
    private var t = 0f
    val isBelow: Boolean get() = duck > .98f

    /** [half] = half of the figure's width as a part of the panel width */
    fun room(half: Float) {
        to = (1f - half).coerceIn(.55f, .945f)
        from = (to - .2f).coerceAtLeast(half)
        goalX = goalX.coerceIn(from, to); x = x.coerceIn(from, to)
    }

    fun jump() { hopT = 0f }

    fun step(dt: Float) {
        t += dt; wait -= dt; hopT += dt
        val span = to - from
        var down = 0f
        when (mode) {
            Mode.GONE -> down = 1.05f
            Mode.PEEK -> {
                down = .52f
                if (wait < 0f) { wait = 2.2f + rnd() * 2f; goalX = from + rnd() * span }
                // ducks, moves below the edge, comes up somewhere else
                if (abs(goalX - x) > .012f && duck < .95f && wait > 1.6f) down = 1.05f
            }
            Mode.LISTEN -> goalX = from + span * .28f
            Mode.THINK -> if (wait < 0f) { wait = 1.1f; goalX = if (goalX > from + span * .5f) from + span * .18f else from + span * .85f }
            Mode.SPEAK -> if (wait < 0f) { wait = 1.8f + rnd() * 1.6f; goalX = from + span * (.22f + rnd() * .4f) }
            Mode.STAND -> if (wait < 0f) { wait = 2.6f + rnd() * 1.6f; goalX = from + rnd() * span }
            Mode.SLEEP -> {}
        }
        var v = 0f
        if (mode != Mode.GONE && !(mode == Mode.PEEK && duck < .9f && down > 1f)) {
            val m = (if (mode == Mode.PEEK) .5f else .11f) * dt
            v = (goalX - x).coerceIn(-m, m); x += v
        }
        duck += (down - duck) * (1f - .004f.pow(dt))
        val walks = abs(v) > .0004f && duck < .3f
        lean += ((if (walks) (if (v > 0f) 5f else -5f) else 0f) - lean) * (1f - .01f.pow(dt))
        hop = if (walks) abs(sin(t * 9f)) * .35f else if (hopT < .5f) sin(hopT / .5f * PI.toFloat()) * .9f else hop * .8f
    }

    companion object {
        /** height of the figure as a part of the panel height */
        fun sizeOf(key: String): Float = when (key) { "s" -> .26f; "l" -> .42f; "xl" -> .66f; else -> .34f }
    }
}
