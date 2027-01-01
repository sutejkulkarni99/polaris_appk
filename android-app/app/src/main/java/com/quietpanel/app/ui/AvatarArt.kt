package com.quietpanel.app.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * The four voice figures (own designs): Pip, old radio, astronaut, Blossom.
 * Pure drawing, no view code and no picture files. Every pose value glides to its target, so all states blend.
 * Drawing space: origin = middle of the body, about 620 units high.
 */
class AvatarArt {
    enum class Kind(val key: String, val label: String, val light: Int, val glow: Int, val eyeIn: Int, val eyeOut: Int) {
        PIP("pip", "Pip", 0xFF9DF3F6.toInt(), 0xFF5FDFE8.toInt(), 0xFFD9FDFD.toInt(), 0xFF7DEAF0.toInt()),
        RADIO("radio", "Radio", 0xFFFFD48A.toInt(), 0xFFFFAB4A.toInt(), 0xFFFFF6DE.toInt(), 0xFFFFC468.toInt()),
        ASTRO("astro", "Astronaut", 0xFFFFE9A8.toInt(), 0xFFA9B6FF.toInt(), 0xFFFFFDF2.toInt(), 0xFFFFE9A8.toInt()),
        BLOOM("bloom", "Blossom", 0xFFFFC4DA.toInt(), 0xFFFF9FC4.toInt(), 0xFFFFF0F6.toInt(), 0xFFFFB1CD.toInt());

        companion object {
            /** null = no figure ("off" or unknown) */
            fun of(key: String): Kind? = values().firstOrNull { it.key == key }
        }
    }

    enum class Pose { IDLE, HELLO, LISTEN, THINK, SPEAK, HUH, ALERT, SLEEP, PEEK, HAPPY, CURIOUS, EXCITED, PLAYFUL }

    var kind: Kind = Kind.PIP
        set(v) { if (field != v) { field = v; cache.clear() } }
    var pose: Pose = Pose.IDLE
        set(v) { field = v; goal = POSES.getValue(v) }
    /** microphone level 0..1, used while listening */
    var mic: Float = 0f

    private var goal = POSES.getValue(Pose.IDLE)
    private val cur = goal.copyOf()
    private var t = 0f
    private var lvl = 0f
    private var blink = 1f
    private var nextBlink = 2.4f

    fun step(dt: Float) {
        t += dt
        val k = 1f - 0.0016f.pow(dt)
        for (i in cur.indices) cur[i] += (goal[i] - cur[i]) * k
        val want = when (pose) { Pose.LISTEN -> mic.coerceIn(0f, 1f); Pose.SPEAK -> talk(t); else -> 0f }
        lvl += (want - lvl) * (1f - 0.000001f.pow(dt))
        nextBlink -= dt
        blink = if (nextBlink < .14f && nextBlink > 0f) max(.15f, abs(nextBlink - .07f) / .07f) else 1f
        if (nextBlink < 0f) nextBlink = 2f + Math.random().toFloat() * 3.5f
    }

    /** Jump into the pose without moving (small still pictures in the settings). */
    fun snap(level: Float = 0f) { goal.copyInto(cur); lvl = level; blink = 1f }

    private fun talk(x: Float): Float =
        (.45f + .34f * sin(x * 6.3f) + .26f * sin(x * 11.1f + 1f) + .2f * sin(x * 2.9f + 2f)).coerceIn(0f, 1f) * (.35f + .65f * max(0f, sin(x * 1.7f + .6f)))

    /** Lower right corner: [x] = middle in pixels, [floor] = where the feet stand, [high] = height of the figure in pixels.
     *  [duck] 0 = stands, 1 = fully below the floor. Everything below the floor is cut off. */
    fun drawCorner(canvas: Canvas, w: Float, floor: Float, x: Float, high: Float, duck: Float, lean: Float, hop: Float) {
        val k = high / 620f
        canvas.save()
        canvas.clipRect(0f, 0f, w, floor)
        paintAt(canvas, x, floor + (-262f + duck * 560f) * k - hop * high * .14f, k, lean)
        canvas.restore()
    }

    /** one small picture, centred */
    fun drawFit(canvas: Canvas, w: Float, h: Float) = paintAt(canvas, w / 2f, h * .55f, min(w, h) / 790f)

    private fun paintAt(canvas: Canvas, x: Float, y: Float, k: Float, lean: Float = 0f) {
        c = canvas; alpha = 1f
        c.save(); c.translate(x, y); c.scale(k, k)
        val bob = sin(t * 1.7f) * 9f * cur[BOB] + if (pose == Pose.EXCITED) -abs(sin(t * 6f)) * 34f else 0f
        c.save(); c.translate(0f, 322f); c.scale(1f, .16f); halo(0f, 0f, 170f, kind.glow, (.34f - .06f * sin(t * 1.7f) * cur[BOB]) * (.35f + .65f * cur[GLOW])); c.restore()
        c.translate(0f, bob)
        val br = 1f + .012f * sin(t * (if (cur[Z] > .5f) 1.1f else 1.9f)) * (1f + cur[Z])
        c.scale(2f - br, br * cur[SQ])
        effects(false)
        c.rotate(cur[TILT] + lean)
        halo(0f, -30f, 340f, ring(kind.glow), .08f + .3f * cur[GLOW])
        val fl = if (pose == Pose.LISTEN) lvl * 7f else 0f
        val w1 = sin(t * 1.5f) * 3f
        val sp = if (pose == Pose.SPEAK) sin(t * 3.1f) * 12f else 0f
        val wv = if (pose == Pose.HELLO || pose == Pose.EXCITED || pose == Pose.PLAYFUL) sin(t * 9f) * 13f else 0f
        val left = w1 + sp; val right = -w1 + wv - sp * .7f
        val sleep = pose == Pose.SLEEP; val think = pose == Pose.THINK
        when (kind) {
            Kind.PIP -> {
                ear(-1, cur[EL] - fl + sin(t * 1.3f) * 2f); ear(1, cur[ER] - fl + sin(t * 1.3f + 1f) * 2f)
                val turned = abs(cur[TURN]) >= .1f; val far = if (cur[TURN] <= 0f) -1 else 1
                disk(far, 0f); if (!turned) disk(-far, 0f)
                body(); joint(-1, cur[EL]); joint(1, cur[ER]); face()
                if (turned) disk(-far, 1f)
                arm(-1, cur[LX], cur[LY], cur[LA], left); arm(1, cur[RX], cur[RY], cur[RA], right)
            }
            Kind.RADIO -> {
                radio(fl); val q = if (sleep) .55f else 1f; val ay = if (sleep) 90f else 62f
                cable(-1, -216f, ay, cur[LA] * q, left); cable(1, 216f, ay, if (think) 158f else cur[RA] * q, right)
            }
            Kind.ASTRO -> {
                astro(); val ay = if (sleep) 110f else 74f
                puff(-1, -112f, ay, cur[LA], left); puff(1, 112f, ay, if (think) 152f else cur[RA], right)
            }
            Kind.BLOOM -> {
                bloom()
                leaf(-50f, 68f, if (sleep) 18f else cur[LA] + left, 104f, 20f)
                leaf(50f, 68f, if (sleep) -18f else -((if (think) 138f else cur[RA]) + right), 104f, 20f)
            }
        }
        c.rotate(-cur[TILT] - lean)
        effects(true)
        c.restore()
    }

    // ------------------------------------------------ pen
    private lateinit var c: Canvas
    private val p = Path()
    private val box = RectF()
    private val turnM = Matrix()
    private val inkFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val inkLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val inkText = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
    private val cache = HashMap<Int, Shader>()
    private var alpha = 1f

    private fun Paint.tint(color: Int) { shader = null; this.color = color; this.alpha = (Color.alpha(color) * this@AvatarArt.alpha.coerceIn(0f, 1f)).toInt() }
    private fun fill(color: Int) { inkFill.tint(color); c.drawPath(p, inkFill) }
    private fun fill(s: Shader) { inkFill.color = Color.BLACK; inkFill.alpha = (255 * alpha.coerceIn(0f, 1f)).toInt(); inkFill.shader = s; c.drawPath(p, inkFill); inkFill.shader = null }
    private fun line(color: Int, width: Float) { inkLine.tint(color); inkLine.strokeWidth = width; c.drawPath(p, inkLine) }
    private fun oval(x: Float, y: Float, rx: Float, ry: Float, deg: Float = 0f) {
        p.rewind(); box.set(x - rx, y - ry, x + rx, y + ry); p.addOval(box, Path.Direction.CW)
        if (deg != 0f) { turnM.setRotate(deg, x, y); p.transform(turnM) }
    }
    private fun round(x: Float, y: Float, w: Float, h: Float, r: Float) { p.rewind(); box.set(x, y, x + w, y + h); p.addRoundRect(box, r, r, Path.Direction.CW) }
    private fun seg(x0: Float, y0: Float, x1: Float, y1: Float) { p.rewind(); p.moveTo(x0, y0); p.lineTo(x1, y1) }
    private fun bow(x0: Float, y0: Float, qx: Float, qy: Float, x1: Float, y1: Float) { p.rewind(); p.moveTo(x0, y0); p.quadTo(qx, qy, x1, y1) }
    /** first two numbers = start, then six numbers for each curve */
    private fun curves(close: Boolean, vararg a: Float) {
        p.rewind(); p.moveTo(a[0], a[1]); var i = 2
        while (i < a.size) { p.cubicTo(a[i], a[i + 1], a[i + 2], a[i + 3], a[i + 4], a[i + 5]); i += 6 }
        if (close) p.close()
    }
    private inline fun at(x: Float, y: Float, deg: Float, draw: () -> Unit) { c.save(); c.translate(x, y); c.rotate(deg); draw(); c.restore() }
    private inline fun faded(a: Float, draw: () -> Unit) { val b = alpha; alpha = a; draw(); alpha = b }
    private fun lin(x0: Float, y0: Float, x1: Float, y1: Float, cs: IntArray, st: FloatArray? = null): Shader = LinearGradient(x0, y0, x1, y1, cs, st, Shader.TileMode.CLAMP)
    private fun rad(x: Float, y: Float, r: Float, cs: IntArray, st: FloatArray? = null): Shader = RadialGradient(x, y, r, cs, st, Shader.TileMode.CLAMP)
    /** gradients that never change are made once */
    private inline fun keep(id: Int, make: () -> Shader): Shader = cache.getOrPut(id) { make() }
    /** soft light: cheap replacement for a blurred shadow */
    private fun halo(x: Float, y: Float, r: Float, color: Int, a: Float) {
        if (a < .01f) return
        val s = keep(color) { rad(0f, 0f, 100f, intArrayOf(color, color and 0x66FFFFFF, color and 0x00FFFFFF), floatArrayOf(0f, .45f, 1f)) }
        c.save(); c.translate(x, y); c.scale(r / 100f, r / 100f); oval(0f, 0f, 100f, 100f); faded(a) { fill(s) }; c.restore()
    }
    private fun mix(a: Int, b: Int, k: Float): Int {
        fun m(x: Int, y: Int) = (x + (y - x) * k).toInt().coerceIn(0, 255)
        return Color.rgb(m(Color.red(a), Color.red(b)), m(Color.green(a), Color.green(b)), m(Color.blue(a), Color.blue(b)))
    }
    /** light colours turn red in the alert pose (in steps, so that the gradient cache stays small) */
    private fun ring(color: Int): Int { val k = (cur[RED] * 6f).toInt() / 6f; return if (k <= 0f) color else mix(color, RED_LIGHT, k) }
    private val alarm: Boolean get() = cur[RED] > .5f
    private fun hex(v: Long): Int = v.toInt()
    private fun cosD(d: Float) = cos(d * PI.toFloat() / 180f)
    private fun sinD(d: Float) = sin(d * PI.toFloat() / 180f)

    private fun brows(dx: Float, x0: Float, y0: Float, half: Float, lift: Float, color: Int, width: Float, degL: Float, degR: Float, lidDrop: Float) {
        for (d in SIDES) {
            val a = if (d < 0) cur[BL] else cur[BR]
            if (a < .03f) continue
            faded(a) { at(d * dx + x0, y0 + if (d < 0) cur[BT] * lidDrop * cur[LID] else 0f, d * cur[BT] * if (d < 0) degL else degR) { bow(-half, 3f, 0f, lift, half, 3f); line(color, width) } }
        }
    }
    private fun lightEye(x: Float, y: Float, open: Float, lid: Float) {
        val cv = cur[CV]; val o = if (cv > 0f && open < .12f) open else open * blink; val col = ring(kind.light)
        halo(x, y, 74f, ring(kind.glow), .5f)
        if (o < .14f) { bow(x - 25f, y + cv * 9f, x, y - cv * 24f, x + 25f, y + cv * 9f); line(col, 9f); return }
        c.save()
        if (lid > .05f) { val ly = y - 37f * o + 37f * o * .62f * lid; c.clipRect(x - 60f, ly, x + 60f, ly + 120f) }
        c.translate(x, y)
        val a = if (alarm) 0xFFFFD5CB.toInt() else kind.eyeIn; val b = ring(kind.eyeOut)
        val s = keep(b xor 0x1234567) { rad(0f, -4f, 40f, intArrayOf(a, b)) }
        oval(0f, 0f, 27f, 39f * o); fill(s)
        c.restore()
    }

    // ------------------------------------------------ 1 Pip
    private fun ear(sd: Int, ang: Float) = at(sd * 124f, -212f, sd * (30f + ang)) {
        c.scale(1.1f, 1.16f)
        round(-7f, -30f, 14f, 24f, 1f); fill(STEEL); line(STEEL_D, 3f)
        halo(0f, -84f, 92f, ring(kind.glow), .2f + .35f * cur[GLOW])
        curves(true, -26f, -34f, -34f, -62f, -30f, -104f, -20f, -132f, -14f, -152f, 14f, -152f, 20f, -132f, 30f, -104f, 34f, -62f, 26f, -34f, 22f, -22f, -22f, -22f, -26f, -34f)
        fill(lin(0f, -150f, 0f, -22f, intArrayOf(ring(hex(0xFF8FF1F5)), ring(hex(0xFFA9EEF2)), hex(0xFFE6EDF1), hex(0xFFF3F5F7)), floatArrayOf(0f, .5f, .78f, 1f))); line(LINE, 4f)
    }
    private fun joint(sd: Int, ang: Float) = at(sd * 128f, -206f, sd * (33f + ang * .35f)) {
        oval(0f, 0f, 31f, 18f); fill(keep(1) { lin(-30f, 0f, 30f, 0f, intArrayOf(hex(0xFFAEBCC9), hex(0xFFD5DEE6), hex(0xFF7F92A6)), floatArrayOf(0f, .45f, 1f)) }); line(STEEL_D, 3f)
        oval(0f, -7f, 15f, 8f); fill(STEEL); line(STEEL_D, 3f)
    }
    private fun disk(sd: Int, near: Float) {
        val f = near * abs(cur[TURN]); val rx = 25f + 15f * f
        at(sd * (212f - 34f * f), -72f, 0f) {
            oval(0f, 0f, rx, 66f); fill(keep(2) { lin(-32f, 0f, 32f, 0f, intArrayOf(hex(0xFFC7D2DC), hex(0xFFEEF2F5), hex(0xFF93A5B6))) }); line(LINE, 4f)
            halo(0f, 0f, 60f, ring(kind.glow), .2f + .25f * cur[GLOW])
            oval(-sd * f, 0f, rx * .62f, 45f); line(ring(hex(0xFF8EEEF3)), 6f)
            oval(0f, 0f, rx * .42f, 34f); fill(hex(0xE6C8D6E0))
        }
    }
    private fun arm(sd: Int, x: Float, y: Float, a: Float, wig: Float) = at(x, y, -sd * (a + wig)) {
        c.scale(1.1f, 1.06f)
        for (f in FINGERS) at(f[0], f[1], f[2]) { oval(0f, 7f, 11.5f, 24f); fill(hex(0xFF8496A9)); line(STEEL_D, 3f); oval(-3f, 0f, 2.6f, 9f); fill(hex(0x47FFFFFF)) }
        curves(true, 0f, -18f, 24f, -18f, 32f, 26f, 36f, 70f, 40f, 108f, 24f, 132f, 0f, 132f, -24f, 132f, -40f, 108f, -36f, 70f, -32f, 26f, -24f, -18f, 0f, -18f)
        fill(keep(3) { lin(-34f, 0f, 34f, 0f, intArrayOf(Color.WHITE, hex(0xFFEEF1F5), hex(0xFFBCC8D4)), floatArrayOf(0f, .55f, 1f)) }); line(LINE, 4f)
        bow(-35f, 84f, 0f, 102f, 35f, 84f); line(hex(0xFFB3C0CC), 2f)
    }
    private fun egg() = curves(true, 0f, -258f, 118f, -258f, 207f, -176f, 207f, -38f, 207f, 128f, 126f, 259f, 0f, 259f, -126f, 259f, -207f, 128f, -207f, -38f, -207f, -176f, -118f, -258f, 0f, -258f)
    private fun body() {
        val s = cur[TURN] * 26f
        egg(); fill(keep(4) { rad(-25f, -70f, 330f, intArrayOf(Color.WHITE, hex(0xFFF1F3F6), hex(0xFFD3DBE3), hex(0xFFB4C2CF)), floatArrayOf(.08f, .5f, .8f, 1f)) })
        c.save(); c.clipPath(p)
        box.set(-220f, 110f, 220f, 270f); inkFill.color = Color.BLACK; inkFill.shader = if (alarm) keep(5) { lin(0f, 158f, 0f, 264f, intArrayOf(hex(0x00FF9A86), hex(0x80FF9A86))) } else keep(6) { lin(0f, 158f, 0f, 264f, intArrayOf(hex(0x0078E2EA), hex(0x9984DEE8))) }
        c.drawRect(box, inkFill); inkFill.shader = null
        for (d in SIDES) { bow(d * 82f + s, -262f, d * 70f + s, -230f, d * 66f + s, -196f); line(hex(0xFFB6C2CE), 2.5f) }
        curves(false, -214f + s, 150f, -120f + s, 186f, -122f + s, 92f, -58f + s, 90f, -40f + s, 89f, 40f + s, 89f, 58f + s, 90f, 122f + s, 92f, 120f + s, 186f, 214f + s, 150f); line(hex(0xFF8C9DB0), 3.5f)
        halo(s, 95f, 60f, ring(kind.glow), .5f); seg(-34f + s, 95f, 34f + s, 95f); line(ring(hex(0xFFB9FAFA)), 9f)
        for (d in SIDES) { oval(d * 190f + s * .9f, 62f, 10f - d * cur[TURN] * 5f, 33f, d * 8f); fill(hex(0xFF8A9DB0)); line(STEEL_D, 3f) }
        c.restore()
        egg(); line(LINE, 5f)
    }
    private fun visor(w: Float, h: Float) = curves(true, 0f, -h, w * .62f, -h, w * .97f, -h * .82f, w, -h * .1f, w * 1.02f, h * .62f, w * .72f, h, 0f, h, -w * .72f, h, -w * 1.02f, h * .62f, -w, -h * .1f, -w * .97f, -h * .82f, -w * .62f, -h, 0f, -h)
    private fun face() = at(cur[TURN] * 40f, -75f, 0f) {
        visor(174f, 122f); fill(hex(0xFFF6F8FA)); line(hex(0xFFC0CBD6), 3f)
        visor(164f, 112f); fill(keep(7) { rad(-20f, -35f, 195f, intArrayOf(hex(0xFF4B6278), hex(0xFF2A4054), hex(0xFF16283A)), floatArrayOf(0f, .45f, 1f)) }); line(hex(0xFF0F1D2B), 4f)
        c.save(); visor(159f, 108f); c.clipPath(p)
        oval(-84f, -74f, 62f, 20f, -24f); fill(hex(0x1AFFFFFF))
        val k = cur[TURN] * 10f; val lx = cur[LOOK] + k; val ly = cur[LOOKY]
        for (d in SIDES) halo(d * 122f + k, 38f, 30f, hex(0xFF49C3CC), cur[BLUSH] * .75f)
        lightEye(-80f + lx, -1f + ly, cur[OL], cur[LID]); lightEye(80f + lx, -1f + ly, cur[OR], 0f)
        brows(80f, lx, -54f + ly, 22f, -5f, ring(kind.light), 7f, -8f, -14f, 16f)
        mouth(lx, 40f + ly * .3f, 30f * cur[MW], cur[SM] * 15f, 26f, ring(kind.light), 0, 7.5f)
        if (cur[TONGUE] > .05f) { oval(14f + k, 40f + 9f * cur[TONGUE], 10f, 13f * cur[TONGUE], -11f); fill(hex(0xFF5FB9C6)) }
        var y = -106f; while (y < 108f) { seg(-160f, y, 160f, y); line(hex(0x1A0A1824), 2f); y += 7f }
        c.restore()
    }
    private fun mouth(x: Float, y: Float, w: Float, sm: Float, size: Float, color: Int, edge: Int, width: Float) {
        val mo = cur[MO] * (if (pose == Pose.SPEAK) .15f + 1.1f * lvl else 1f) * size
        if (mo < 3.5f) { bow(x - w, y - sm * .38f, x, y + sm * 1.32f, x + w, y - sm * .38f); line(if (edge != 0) edge else color, width); return }
        p.rewind(); p.moveTo(x - w, y - sm * .35f); p.quadTo(x, y - sm * .35f + if (cur[MW] < .4f) -mo else 3f, x + w, y - sm * .35f)
        p.quadTo(x + w * .8f, y + mo, x, y + mo); p.quadTo(x - w * .8f, y + mo, x - w, y - sm * .35f); p.close()
        fill(color); if (edge != 0) line(edge, 4f)
    }

    // ------------------------------------------------ 2 old radio
    private fun cable(sd: Int, x: Float, y: Float, a: Float, wig: Float) {
        val q = a + wig; val x0 = x * .96f; val hx = x0 + sd * sinD(q) * 128f; val hy = y + cosD(q) * 128f
        bow(x0, y, (x + hx) / 2f + sd * 34f * cosD(q), (y + hy) / 2f + 30f * abs(sinD(q)) + 8f, hx, hy); line(WOOD_D, 17f); line(hex(0xFFC98F5C), 10f)
        at(hx, hy, -sd * q) { oval(0f, 12f, 22f, 26f); fill(CREAM); line(WOOD_D, 4f); oval(-sd * 20f, 2f, 9f, 15f, sd * 40f); fill(CREAM); line(WOOD_D, 4f) }
    }
    private fun radio(fl: Float) {
        val s = cur[TURN] * 20f; val lean = cur[EL] * -.6f + cur[ER] * .6f - fl * .6f; val busy = cur[ORBIT] > .4f
        for (d in SIDES) {
            p.rewind(); p.moveTo(d * 92f - 15f, 168f); p.lineTo(d * 112f - 11f, 246f); p.lineTo(d * 112f + 11f, 246f); p.lineTo(d * 92f + 15f, 168f); p.close(); fill(hex(0xFF6B4430)); line(WOOD, 4f)
            round(d * 114f - 36f + s * .5f, 238f, 72f, 24f, 12f); fill(hex(0xFF3C2B25)); line(WOOD, 4f)
        }
        at(118f, -168f, 24f + cur[ER] * .9f - lean * .4f) {
            seg(0f, 0f, 0f, -62f); line(hex(0xFFB9A98C), 10f); seg(0f, -62f, 0f, -124f); line(hex(0xFFE4D8BD), 6f)
            halo(0f, -142f, 62f + 26f * lvl, ring(kind.glow), .35f + .4f * cur[GLOW])
            at(0f, -142f, t * 14f) {
                p.rewind(); for (i in 0 until 16) { val a = i * 22.5f - 90f; val q = if (i % 2 != 0) 8.3f else if (i % 4 != 0) 17.6f else 32f; if (i == 0) p.moveTo(cosD(a) * q, sinD(a) * q) else p.lineTo(cosD(a) * q, sinD(a) * q) }; p.close(); fill(ring(hex(0xFFFFE9B0)))
            }
        }
        for (d in SIDES) at(d * (214f - 20f * max(0f, d * cur[TURN])), -6f, 0f) {
            round(-17f, -42f, 34f, 84f, 12f); fill(hex(0xFFD9B98A)); line(WOOD, 4f)
            for (i in -3..3) { val k = i * 11f + (if (busy) (t * 26f) % 11f else 0f); if (abs(k) < 36f) { seg(-14f, k, 14f, k); line(hex(0x733C251A), 3f) } }
        }
        round(-205f, -182f, 410f, 362f, 74f); fill(keep(11) { lin(0f, -180f, 0f, 180f, intArrayOf(hex(0xFFB87A4C), hex(0xFF9A6140), hex(0xFF6F4330))) })
        c.save(); c.clipPath(p)
        for (i in 0 until 9) { curves(false, -210f, -168f + i * 44f, -80f, -182f + i * 44f, 60f, -150f + i * 44f, 210f, -170f + i * 44f); line(hex(0x333C2216), 3f) }
        oval(-60f, -176f, 170f, 26f, -3f); fill(hex(0x33FFECCD)); c.restore()
        round(-205f, -182f, 410f, 362f, 74f); line(WOOD, 6f)
        round(-168f + s, -148f, 336f, 294f, 46f); fill(CREAM); line(TAN, 4f)
        at(s * 1.5f, -62f, 0f) {
            round(-146f, -66f, 292f, 132f, 40f); fill(keep(12) { lin(0f, -66f, 0f, 66f, intArrayOf(hex(0xFF3A2A22), hex(0xFF241813))) }); line(hex(0xFF5A3D2C), 5f)
            c.save(); round(-143f, -63f, 286f, 126f, 38f); c.clipPath(p)
            for (i in -9..9) { seg(i * 15f, 50f, i * 15f, if (i % 3 != 0) 42f else 33f); line(hex(0x57FFD68C), 3f) }
            val k = sin(t * (if (busy) 2.6f else .4f)) * (if (busy) 124f else 34f); seg(k, 62f, k, 24f); line(if (alarm) hex(0xFFFF8A70) else hex(0xFFFF9D5C), 4f)
            faded(cur[BLUSH] * .5f) { for (d in SIDES) { oval(d * 112f, 18f, 17f, 10f); fill(hex(0xFFFF9D6A)) } }
            val ex = cur[LOOK] + s * .4f; lightEye(-62f + ex, -10f + cur[LOOKY], cur[OL], cur[LID]); lightEye(62f + ex, -10f + cur[LOOKY], cur[OR], 0f)
            brows(62f, ex, -54f, 20f, -3f, ring(kind.light), 7f, -6f, -14f, 0f)
            oval(-70f, -50f, 64f, 16f, -11f); fill(hex(0x17FFFFFF)); c.restore()
        }
        val on = if (pose == Pose.SPEAK) lvl else cur[MO] * .5f
        for (i in -5..5) {
            val w = 1f - abs(i) / 8f; val k = 13f + if (on > .03f) 78f * on * w * (.55f + .45f * sin(t * 10f + i * 1.3f)) else 0f
            val cy = 80f + cur[SM] * 24f * (1f - (i / 5f) * (i / 5f)) - cur[SM] * 12f; val x = i * 22f + s * 1.2f
            seg(x, cy - 12f, x, cy + 12f); line(TAN, 12f); seg(x, cy - k * .6f, x, cy + k * .6f); line(if (on > .05f) ring(hex(0xFFFFC56E)) else hex(0xFF4B3022), 7f)
        }
    }

    // ------------------------------------------------ 3 astronaut
    private fun star4(x: Float, y: Float, r: Float, sq: Float) {
        p.rewind(); p.moveTo(x, y - r * sq)
        for (i in 1..8) { val a = i * 45f - 90f; val q = if (i % 2 != 0) r * .36f else r; p.quadTo(x + cosD(a - 22.5f) * r * .34f, y + sinD(a - 22.5f) * r * .34f * sq, x + cosD(a) * q, y + sinD(a) * q * sq) }
        p.close()
    }
    private fun puff(sd: Int, x: Float, y: Float, a: Float, wig: Float) = at(x, y, -sd * (a + wig)) {
        oval(-sd * 24f, 112f, 12f, 20f, sd * 46f); fill(NAVY); line(VIOLET, 4f); round(-29f, 84f, 58f, 64f, 28f); fill(NAVY); line(VIOLET, 4f)
        round(-33f, -22f, 66f, 112f, 31f); fill(keep(21) { lin(-34f, 0f, 34f, 0f, intArrayOf(Color.WHITE, hex(0xFFECEEF8), hex(0xFFB3B9D6)), floatArrayOf(0f, .6f, 1f)) }); line(VIOLET, 4f)
        round(-34f, 62f, 68f, 20f, 9f); fill(CORAL); line(VIOLET, 4f)
    }
    private fun astro() {
        val s = cur[TURN] * 24f
        round(-142f - s * .5f, 26f, 284f, 170f, 46f); fill(keep(22) { lin(-150f, 0f, 150f, 0f, intArrayOf(hex(0xFF7F88B8), hex(0xFFA9B0D6), hex(0xFF666E9F))) }); line(hex(0xFF4B527F), 5f)
        for (d in SIDES) at(d * 56f, 186f, d * -5f + sin(t * 1.4f + d) * 5f) { round(-37f, -14f, 74f, 70f, 26f); fill(SUIT); line(VIOLET, 4f); round(-42f, 40f, 84f, 36f, 17f); fill(NAVY); line(VIOLET, 4f) }
        round(-116f, 26f, 232f, 194f, 82f); fill(keep(23) { rad(-15f, 90f, 165f, intArrayOf(Color.WHITE, SUIT, hex(0xFFBCC2DE)), floatArrayOf(.1f, .6f, 1f)) }); line(VIOLET, 5f)
        round(-50f + s, 126f, 100f, 52f, 20f); fill(NAVY); halo(-20f + s, 152f, 36f, ring(kind.glow), .5f); star4(-20f + s, 152f, 18f, 1f); fill(ring(kind.light))
        for (n in 0..1) faded(.55f + .45f * sin(t * 2f + n * 2f)) { oval(12f + n * 20f + s, 152f, 7f, 7f); fill(if (alarm) hex(0xFFFF7A66) else if (n == 0) CORAL else hex(0xFF8FE3C8)) }
        oval(0f, 72f, 112f, 24f); fill(CORAL); line(VIOLET, 5f)
        for (d in SIDES) { oval(d * (186f - 10f * abs(cur[TURN])), -82f, 20f, 42f); fill(CORAL); line(VIOLET, 5f) }
        at(0f, -262f, (cur[ER] - cur[EL]) * .4f) {
            round(-9f, -14f, 18f, 28f, 6f); fill(hex(0xFF8A92BD)); line(VIOLET, 5f); halo(0f, -24f, 44f + 30f * lvl, ring(kind.glow), .4f + .4f * cur[GLOW])
            oval(0f, -24f, 15f + 5f * lvl, 15f + 5f * lvl); fill(ring(kind.light)); line(VIOLET, 4f)
        }
        oval(0f, -82f, 184f, 184f); fill(keep(24) { rad(-30f, -115f, 225f, intArrayOf(Color.WHITE, SUIT, hex(0xFFB9BFDD)), floatArrayOf(.08f, .7f, 1f)) }); line(VIOLET, 5f)
        at(s, -78f, 0f) {
            oval(0f, 0f, 152f, 142f); fill(keep(25) { rad(-15f, -25f, 172f, intArrayOf(hex(0xFF3F4A9A), hex(0xFF232A66), hex(0xFF10143A)), floatArrayOf(0f, .55f, 1f)) }); line(hex(0xFF454D80), 6f)
            c.save(); c.clipPath(p)
            for (i in 0 until 26) {
                val x = ((i * 73) % 290) - 145f; val y = ((i * 109) % 270) - 135f
                if (abs(y - 4f) < 44f && abs(x) < 112f) continue
                faded(.3f + .6f * abs(sin(t * (.6f + i % 5 * .25f) + i))) { val r = 1.6f + i % 3; oval(x + cur[TURN] * 6f, y, r, r); fill(if (i % 4 != 0) hex(0xFFCFD6FF) else kind.light) }
            }
            val lx = cur[LOOK]
            faded(cur[BLUSH] * .42f) { for (d in SIDES) { oval(d * 98f + lx, 42f, 20f, 11f); fill(hex(0xFFFF9BB4)) } }
            for (d in SIDES) {
                val o = if (d < 0) cur[OL] else cur[OR]; val ex = d * 62f + lx + s * .3f; val ey = -6f + cur[LOOKY]; val cv = cur[CV]
                halo(ex, ey, 66f + 10f * lvl, ring(kind.glow), .5f)
                if (o < .14f) { bow(ex - 26f, ey + cv * 9f, ex, ey - cv * 24f, ex + 26f, ey + cv * 9f); line(ring(kind.light), 9f) }
                else { star4(ex, ey, 44f + 5f * lvl, o * blink * if (d < 0) 1f - .45f * cur[LID] else 1f); fill(ring(kind.light)); oval(ex, ey, 11f, 11f * min(1f, o * blink)); fill(kind.eyeIn) }
            }
            brows(62f, lx, -66f, 20f, -5f, ring(kind.light), 6f, -8f, -14f, 8f)
            val mw = 46f * cur[MW]; val sm = cur[SM] * 18f; val open = cur[MO] * (if (pose == Pose.SPEAK) .15f + 1.1f * lvl else 1f)
            if (open * 34f > 4f) mouth(lx, 58f, mw * .8f, sm, 34f, ring(kind.light), 0, 6f)
            else {
                p.rewind(); for (i in -3..3) { val k = i / 3f; val y = 58f + sm * (.9f - 1.5f * k * k); if (i == -3) p.moveTo(k * mw + lx, y) else p.lineTo(k * mw + lx, y) }; faded(.7f) { line(ring(kind.light), 2.5f) }
                for (i in -3..3) { val k = i / 3f; val r = if (i % 3 == 0) 5.5f else 3.6f; oval(k * mw + lx, 58f + sm * (.9f - 1.5f * k * k), r, r); fill(ring(kind.light)) }
            }
            box.set(-126f, -126f, 126f, 126f); p.rewind(); p.addArc(box, 204f, 34.5f); p.addArc(box, 246.5f, 4.6f); line(hex(0x52FFFFFF), 13f)
            c.restore()
        }
    }

    // ------------------------------------------------ 4 Blossom
    private fun petal(w: Float, l: Float) {
        p.rewind(); p.moveTo(0f, 0f); p.cubicTo(-w * .95f, -l * .3f, -w * .8f, -l * 1.02f, -w * .16f, -l * .98f); p.quadTo(0f, -l * .86f, w * .16f, -l * .98f); p.cubicTo(w * .8f, -l * 1.02f, w * .95f, -l * .3f, 0f, 0f); p.close()
    }
    private fun leaf(x: Float, y: Float, deg: Float, l: Float, w: Float) = at(x, y, deg) {
        curves(true, 0f, -4f, -w * 1.2f, l * .3f, -w, l * .8f, 0f, l, w, l * .8f, w * 1.2f, l * .3f, 0f, -4f)
        fill(keep(31 + w.toInt()) { lin(-w, 0f, w, 0f, intArrayOf(hex(0xFFA9E2B4), hex(0xFF68BB84))) }); line(GREEN, 4f); seg(0f, 8f, 0f, l * .8f); line(hex(0x994A8F65), 2.5f)
    }
    private fun crown(n: Int, inner: Int, outer: Int, len: Float, wide: Float, off: Float, s: Float, hy: Float, op: Float) {
        val z = cur[Z]; val sh = lin(0f, 0f, 0f, -len, intArrayOf(ring(inner), ring(outer)))
        for (i in 0 until n) at(s * .3f, hy, i * 360f / n + off + sin(t * .9f + i) * 1.1f) {
            c.translate(0f, -78f * (1f - .28f * z)); petal(wide * (1f - .18f * z), len * .82f * op); fill(sh); line(hex(0xFFC9608F), 3f)
        }
    }
    private fun bloom() {
        val s = cur[TURN] * 16f; val z = cur[Z]; val hy = -84f; val op = 1f + .16f * lvl * (if (pose == Pose.LISTEN) 1f else .35f) - .1f * z
        for (i in 0 until 3) {
            val a = (t * .07f + i * .37f) % 1f
            faded(sin(a * PI.toFloat()) * .8f * (1f - .5f * z)) { at(-250f + i * 210f + 50f * sin(t * .8f + i * 2f), -250f + 560f * a, t * 40f + i * 57f) { petal(15f, 26f); fill(ring(kind.light)) } }
        }
        for (d in SIDES) { round(d * 36f - 9f, 186f, 18f, 46f, 8f); fill(hex(0xFFFFE3D8)); line(MAUVE, 4f); oval(d * 38f + s * .3f, 236f, 24f, 14f); fill(hex(0xFFFF8FB5)); line(MAUVE, 4f) }
        p.rewind(); p.moveTo(-42f, 22f); p.cubicTo(-56f, 90f, -112f, 120f, -122f, 186f)
        for (i in 0 until 5) { val a = -122f + i * 48.8f; p.quadTo(a + 24.4f, 222f, a + 48.8f, 186f) }
        p.cubicTo(112f, 120f, 56f, 90f, 42f, 22f); p.close(); fill(keep(30) { lin(0f, 20f, 0f, 210f, intArrayOf(hex(0xFFEADCFF), hex(0xFFB692F0))) }); line(hex(0xFF7A5BB0), 5f)
        for (d in -1..1) { bow(d * 16f, 84f, d * 36f, 120f, d * 50f, 172f); line(hex(0x8CFFFFFF), 4f) }
        for (d in -2..2) leaf(d * 17f, 34f, -d * 24f, 38f, 10f)
        crown(13, hex(0xFFEF86AE), kind.eyeOut, 150f, 62f, 0f, s, hy, op); crown(9, hex(0xFFFFABC9), hex(0xFFFFDBE7), 132f, 72f, 20f, s, hy, op)
        oval(s * .4f, hy, 128f, 118f); fill(keep(33) { rad(-17f, hy - 22f, 145f, intArrayOf(hex(0xFFFFFAF6), hex(0xFFFFECE4), hex(0xFFFFD2CB)), floatArrayOf(.05f, .7f, 1f)) }); line(hex(0xFFC98A90), 4.5f)
        leaf(s - 3f, hy - 112f, 152f - cur[EL] * .7f, 50f, 15f); leaf(s + 3f, hy - 112f, -152f - cur[ER] * .7f, 50f, 15f); oval(s, hy - 112f, 10f, 10f); fill(hex(0xFFFFE08A)); line(hex(0xFFC99A3C), 3f)
        val x0 = s * 1.5f + cur[LOOK]; val y0 = hy + 4f + cur[LOOKY]; val cv = cur[CV]
        faded(.25f + cur[BLUSH] * .5f) { for (d in SIDES) { oval(d * 86f + s, hy + 40f, 21f, 12f); fill(hex(0xFFFF9FB8)) } }
        for (d in SIDES) {
            var o = if (d < 0) cur[OL] else cur[OR]; val x = d * 50f + x0
            if (o < .14f) {
                bow(x - 24f, y0 + cv * 7f, x, y0 - cv * 20f, x + 24f, y0 + cv * 7f); line(INK, 7f)
                for (j in 0..1) { seg(x + d * (22f - j * 9f), y0 + cv * (5f - j * 6f), x + d * (33f - j * 8f), y0 + cv * (5f - j * 6f) - if (cv > 0f) 9f else -9f); line(INK, 5f) }
                continue
            }
            o *= blink * if (d < 0) 1f - .4f * cur[LID] else 1f
            at(x, y0, 0f) {
                oval(0f, 0f, 24f, 34f * o); fill(keep(if (alarm) 34 else 35) { lin(0f, -34f, 0f, 34f, intArrayOf(hex(0xFF43244A), if (alarm) hex(0xFFD9534A) else hex(0xFFA7529A))) })
                if (o > .4f) { oval(-7f, -12f * o, 8.5f, 10f * o); fill(Color.WHITE); oval(8f, 11f * o, 4.5f, 5f * o); fill(Color.WHITE) }
                bow(-d * 21f, -22f * o, d * 2f, -46f * o, d * 26f, -10f * o); line(INK, 6f)
                for (j in 0..2) { seg(d * (26f - j * 6f), (-11f - j * 9f) * o, d * (39f - j * 7f), (-17f - j * 11f) * o); line(INK, 5f) }
            }
        }
        brows(48f, x0, y0 - 58f, 15f, -5f, hex(0xFFB06A86), 5f, -8f, -15f, 6f)
        mouth(x0, hy + 50f, 20f * max(.45f, cur[MW]), cur[SM] * 11f, 24f, hex(0xFFD8527C), INK, 5.5f)
        if (cur[TONGUE] > .05f) { oval(8f + x0, hy + 50f + 8f * cur[TONGUE], 7f, 9f * cur[TONGUE], -11f); fill(hex(0xFFFF8FAE)) }
    }

    // ------------------------------------------------ sound waves, thinking ring, z z z
    private fun effects(front: Boolean) {
        val col = ring(kind.light)
        if (!front && cur[WAVE] > .02f) for (i in 0 until 4) {
            val a = (t * .55f + i / 4f) % 1f
            faded(cur[WAVE] * (1f - a) * (.35f + .65f * lvl)) { oval(-290f - 170f * (1f - a), -60f, 10f + 24f * (1f - a), 26f + 74f * (1f - a) * (.5f + .5f * lvl)); line(col, 6f - 3f * a) }
        }
        if (!front && cur[BARS] > .02f) faded(cur[BARS] * .9f) {
            for (i in 0 until 11) { val a = 10f + 70f * lvl * abs(sin(i * 1.7f + t * 9f)) * (1f - abs(i - 5) / 7f); seg(-470f + i * 17f, -60f - a, -470f + i * 17f, -60f + a); line(col, 8f) }
        }
        if (cur[ORBIT] > .02f) at(0f, -235f, -9f) {
            box.set(-250f, -62f, 250f, 62f); p.rewind(); p.addArc(box, if (front) 0f else 180f, 180f); faded(cur[ORBIT] * .8f) { line(kind.glow, 4f) }
            for (n in 0..2) {
                val q = ((t * .32f + ORBITS[n]) % 1f) * 2f * PI.toFloat(); if ((sin(q) > 0f) != front) continue
                val x = cos(q) * 250f; val y = sin(q) * 62f; val r = ORBIT_R[n]
                halo(x, y, r * 2.4f, kind.glow, .6f * cur[ORBIT]); faded(cur[ORBIT]) { oval(x, y, r, r); fill(if (n == 0) kind.eyeIn else kind.glow) }
            }
        }
        if (front && cur[Z] > .02f) for (i in 0 until 3) {
            val a = (t * .22f + i / 3f) % 1f
            faded(cur[Z] * sin(a * PI.toFloat())) { inkText.tint(hex(0xFF8FB6C8)); inkText.textSize = 34f + 44f * a; c.drawText("z", 190f + 90f * a + 14f * sin(t + i), -210f - 170f * a, inkText) }
        }
    }

    private companion object {
        const val X = 0; const val Y = 1; const val S = 2; const val TILT = 3; const val TURN = 4; const val SQ = 5; const val EL = 6; const val ER = 7
        const val LX = 8; const val LY = 9; const val LA = 10; const val RX = 11; const val RY = 12; const val RA = 13
        const val OL = 14; const val OR = 15; const val CV = 16; const val LID = 17; const val LOOK = 18; const val LOOKY = 19; const val BL = 20; const val BR = 21; const val BT = 22
        const val SM = 23; const val MO = 24; const val MW = 25; const val TONGUE = 26; const val BLUSH = 27
        const val WAVE = 28; const val BARS = 29; const val ORBIT = 30; const val Z = 31; const val GLOW = 32; const val RED = 33; const val BOB = 34

        val SIDES = intArrayOf(-1, 1)
        val FINGERS = arrayOf(floatArrayOf(-21f, 126f, 13f), floatArrayOf(2f, 135f, 0f), floatArrayOf(24f, 123f, -16f))
        val ORBITS = floatArrayOf(0f, .5f, .3f)
        val ORBIT_R = floatArrayOf(15f, 11f, 6f)
        val RED_LIGHT = 0xFFFF9A86.toInt(); val LINE = 0xFF7A8CA1.toInt(); val STEEL = 0xFF8FA1B3.toInt(); val STEEL_D = 0xFF5F7288.toInt()
        val WOOD = 0xFF3C251A.toInt(); val WOOD_D = 0xFF4A2F22.toInt(); val CREAM = 0xFFF0DFC0.toInt(); val TAN = 0xFF8A6A48.toInt()
        val NAVY = 0xFF3D4785.toInt(); val VIOLET = 0xFF5B6290.toInt(); val CORAL = 0xFFFF9B7A.toInt(); val SUIT = 0xFFEEF0F9.toInt()
        val GREEN = 0xFF4A8F65.toInt(); val MAUVE = 0xFFA8688C.toInt(); val INK = 0xFF5A3358.toInt()

        val BASE = floatArrayOf(.73f, .545f, .8f, 0f, 0f, 1f, 0f, 0f, -236f, 42f, 14f, 236f, 42f, 14f, 1f, 1f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, .55f, 0f, 1f, 0f, .55f, 0f, 0f, 0f, 0f, .5f, 0f, 1f)
        fun pose(vararg v: Pair<Int, Float>): FloatArray = BASE.copyOf().also { a -> v.forEach { a[it.first] = it.second } }
        val POSES: Map<Pose, FloatArray> = mapOf(
            Pose.IDLE to pose(X to .82f, Y to .68f, S to .6f),
            Pose.HELLO to pose(RX to 240f, RY to 60f, RA to 142f, EL to -4f, ER to 4f, SM to .8f, GLOW to .7f),
            Pose.LISTEN to pose(TURN to -.75f, TILT to -6f, EL to -8f, ER to -12f, LA to 24f, RA to 10f, WAVE to 1f, GLOW to 1f, SM to .5f, LOOKY to -2f, LOOK to -4f),
            Pose.THINK to pose(TURN to -.35f, TILT to -5f, EL to 10f, ER to 4f, RX to 214f, RY to -40f, RA to 197f, ORBIT to 1f, OL to .62f, LID to 1f, BL to 1f, BR to 1f, BT to 1f, SM to -.15f, MW to .7f, LOOK to 7f, LOOKY to -9f, BLUSH to .15f, GLOW to .7f),
            Pose.SPEAK to pose(TURN to -.6f, TILT to 4f, LA to 84f, LX to -218f, LY to 92f, RA to -38f, RX to 226f, RY to 84f, BARS to 1f, MO to 1f, SM to .8f, BLUSH to .8f, EL to -3f, ER to 6f, GLOW to .85f),
            Pose.HUH to pose(TILT to 12f, TURN to -.2f, EL to 34f, ER to -12f, OR to .8f, BL to 1f, BR to 1f, BT to -.6f, SM to -.5f, MW to .6f, BLUSH to .1f, LA to 44f, RA to 44f, GLOW to .35f),
            Pose.ALERT to pose(TURN to -.3f, TILT to -2f, EL to -14f, ER to -14f, OL to 1.15f, OR to 1.15f, BL to 1f, BR to 1f, BT to -.3f, SM to -.3f, MO to .35f, MW to .5f, BLUSH to 0f, RED to 1f, LA to 40f, RA to 132f, RY to 52f, GLOW to .9f),
            Pose.SLEEP to pose(X to .81f, Y to .74f, S to .6f, TILT to -15f, TURN to -.5f, SQ to .9f, EL to -34f, ER to 30f, OL to 0f, OR to 0f, CV to -1f, SM to .3f, MW to .5f, BLUSH to .45f, LX to -186f, LY to 186f, LA to -56f, RX to 186f, RY to 196f, RA to -60f, Z to 1f, GLOW to .12f, BOB to .35f),
            Pose.PEEK to pose(LX to -150f, LY to -60f, LA to 150f, RX to 150f, RY to -60f, RA to 150f, SM to .75f, LOOK to -5f, LOOKY to -3f, BLUSH to .8f, GLOW to .55f),
            Pose.HAPPY to pose(OL to 0f, OR to 0f, SM to 1f, MO to .55f, BLUSH to 1f, LA to 30f, RA to 30f, EL to -6f, ER to 6f, GLOW to .9f),
            Pose.CURIOUS to pose(TILT to 9f, EL to -10f, ER to 14f, OL to 1.15f, OR to 1.15f, MO to .5f, MW to .28f, SM to .1f, LOOK to -4f, LOOKY to -3f),
            Pose.EXCITED to pose(EL to -14f, ER to 14f, SM to 1f, MO to .9f, MW to 1.1f, BLUSH to 1f, LA to 140f, RA to 140f, LX to -238f, LY to 60f, RX to 238f, RY to 60f, BL to 1f, BR to 1f, GLOW to 1f, BOB to 2f),
            Pose.PLAYFUL to pose(TILT to -8f, OL to 0f, SM to .9f, MO to .3f, TONGUE to 1f, BLUSH to .9f, RA to 138f, RX to 234f, RY to 64f)
        )
    }
}
