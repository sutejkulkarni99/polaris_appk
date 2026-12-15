package com.quietpanel.gesturelab

import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Signal generation and small DSP helpers. Must match server/analyze.py (chirp, click, timing). */
object Dsp {
    const val FS = 48000

    class ChirpSpec(val f0: Int, val f1: Int, val lenMs: Int = 10, val periodMs: Int = 25, val startS: Double = 0.8)

    fun hann(n: Int, i: Int): Double = 0.5 - 0.5 * cos(2.0 * PI * i / (n - 1))

    /** Linear chirp with Hann window (same as make_chirp in analyze.py). */
    fun chirp(f0: Double, f1: Double, n: Int): DoubleArray {
        val out = DoubleArray(n)
        val dur = n.toDouble() / FS
        val k = (f1 - f0) / dur
        for (i in 0 until n) {
            val t = i.toDouble() / FS
            out[i] = sin(2.0 * PI * (f0 * t + 0.5 * k * t * t)) * hann(n, i)
        }
        return out
    }

    fun clickTemplate(): DoubleArray = chirp(2000.0, 8000.0, FS * 3 / 1000)

    private fun addClick(s: DoubleArray, atS: Double) {
        val c = clickTemplate()
        val a = (atS * FS).toInt()
        for (i in c.indices) if (a + i < s.size) s[a + i] += 0.5 * c[i]
    }

    private fun fade(s: DoubleArray, startIdx: Int, endIdx: Int, fadeS: Double) {
        val f = (fadeS * FS).toInt()
        for (i in startIdx until endIdx) {
            val a = i - startIdx
            val b = endIdx - 1 - i
            var g = 1.0
            if (a < f) g = a.toDouble() / f
            if (b < f) g = min(g, b.toDouble() / f)
            s[i] *= g
        }
    }

    /** One gesture run: tones + repeating chirp, faded in/out, sync click at 0.5 s. */
    fun sessionSignal(durS: Double, tones: IntArray, chirpSpec: ChirpSpec?, gain: Double): ShortArray {
        val n = (durS * FS).toInt()
        val s = DoubleArray(n)
        if (tones.isNotEmpty()) {
            val a = 0.6 / tones.size
            for (f in tones) {
                val w = 2.0 * PI * f / FS
                for (i in 0 until n) s[i] += a * cos(w * i)
            }
        }
        if (chirpSpec != null) {
            val cn = FS * chirpSpec.lenMs / 1000
            val per = FS * chirpSpec.periodMs / 1000
            val c = chirp(chirpSpec.f0.toDouble(), chirpSpec.f1.toDouble(), cn)
            var a = (chirpSpec.startS * FS).toInt()
            while (a + cn < n) {
                for (i in 0 until cn) s[a + i] += 0.4 * c[i]
                a += per
            }
        }
        for (i in 0 until n) s[i] *= gain
        fade(s, 0, n, 0.3)
        addClick(s, 0.5)
        return toPcm(s)
    }

    /** Probe sweep: click at 0.3 s, then steps of stepS seconds from f0 to f1. */
    fun sweepSignal(freqs: IntArray, stepS: Double, gain: Double): ShortArray {
        val startS = 0.6
        val n = ((startS + freqs.size * stepS + 0.3) * FS).toInt()
        val s = DoubleArray(n)
        val sn = (stepS * FS).toInt()
        for ((k, f) in freqs.withIndex()) {
            val a = (startS * FS).toInt() + k * sn
            val w = 2.0 * PI * f / FS
            for (i in 0 until sn) s[a + i] = gain * 0.8 * cos(w * (a + i))
            fade(s, a, a + sn, 0.02)
        }
        addClick(s, 0.3)
        return toPcm(s)
    }

    fun toPcm(s: DoubleArray): ShortArray {
        val out = ShortArray(s.size)
        for (i in s.indices) {
            val v = (s[i] * 32767.0).toInt()
            out[i] = max(-32768, min(32767, v)).toShort()
        }
        return out
    }

    /** Goertzel power of channel ch (0/1) of interleaved stereo data in [from, to) frames. */
    fun goertzel(data: ShortArray, channels: Int, ch: Int, from: Int, to: Int, f: Double): Double {
        val w = 2.0 * PI * f / FS
        val coeff = 2.0 * cos(w)
        var s1 = 0.0
        var s2 = 0.0
        val n = to - from
        for (i in from until to) {
            val x = data[i * channels + ch] / 32768.0 * hann(n, i - from)
            val s0 = x + coeff * s1 - s2
            s2 = s1; s1 = s0
        }
        return s1 * s1 + s2 * s2 - coeff * s1 * s2
    }

    fun snrDb(data: ShortArray, channels: Int, ch: Int, from: Int, to: Int, f: Double): Double {
        val p = goertzel(data, channels, ch, from, to, f)
        var noise = 0.0
        val offs = doubleArrayOf(-600.0, -400.0, 400.0, 600.0)
        for (o in offs) noise += goertzel(data, channels, ch, from, to, f + o)
        noise /= offs.size
        return 10.0 * log10((p + 1e-12) / (noise + 1e-12))
    }

    /** Finds the sync click in channel 0 near expectedFrame; returns frame index of the click start (or -1). */
    fun findClick(data: ShortArray, channels: Int, expectedFrame: Int, searchMs: Int = 400): Int {
        val tpl = clickTemplate()
        val frames = data.size / channels
        val lo = max(0, expectedFrame - FS / 50)
        val hi = min(frames - tpl.size, expectedFrame + FS * searchMs / 1000)
        var best = -1.0
        var bestK = -1
        var k = lo
        while (k < hi) {
            var acc = 0.0
            for (i in tpl.indices) acc += data[(k + i) * channels] * tpl[i]
            val v = abs(acc)
            if (v > best) { best = v; bestK = k }
            k += 1
        }
        return bestK
    }

    /** sum|L-R| / sum(|L|+|R|): 0 = identical channels (mono duplicated). */
    fun stereoIndependence(data: ShortArray, channels: Int): Double {
        if (channels < 2) return 0.0
        var d = 0.0
        var s = 0.0
        var i = 0
        while (i + 1 < data.size) {
            val l = data[i].toDouble(); val r = data[i + 1].toDouble()
            d += abs(l - r); s += abs(l) + abs(r)
            i += 2
        }
        return d / (s + 1.0)
    }

    fun rms(data: ShortArray, channels: Int, ch: Int): Double {
        var s = 0.0
        var n = 0
        var i = ch
        while (i < data.size) { val v = data[i] / 32768.0; s += v * v; n++; i += channels }
        return if (n > 0) kotlin.math.sqrt(s / n) else 0.0
    }

    /** 16-bit PCM WAV bytes. */
    fun wav(data: ShortArray, channels: Int, fs: Int = FS): ByteArray {
        val bytes = data.size * 2
        val out = ByteArrayOutputStream(44 + bytes)
        fun i32(v: Int) { out.write(v and 0xff); out.write((v shr 8) and 0xff); out.write((v shr 16) and 0xff); out.write((v shr 24) and 0xff) }
        fun i16(v: Int) { out.write(v and 0xff); out.write((v shr 8) and 0xff) }
        out.write("RIFF".toByteArray()); i32(36 + bytes); out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray()); i32(16); i16(1); i16(channels); i32(fs); i32(fs * channels * 2); i16(channels * 2); i16(16)
        out.write("data".toByteArray()); i32(bytes)
        val buf = ByteArray(bytes)
        var j = 0
        for (v in data) { val x = v.toInt(); buf[j++] = (x and 0xff).toByte(); buf[j++] = ((x shr 8) and 0xff).toByte() }
        out.write(buf)
        return out.toByteArray()
    }
}
