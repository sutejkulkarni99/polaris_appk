package com.quietpanel.gesturelab

import android.content.Context
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Probe and labelled recording session. Runs on its own thread; talks to the UI through [Ui]. */
class Lab(
    private val ctx: Context, private val prefs: Prefs, private val net: Net,
    private val sensors: SensorRec, private val ui: Ui
) {
    interface Ui {
        fun instruction(big: String, small: String, color: Int)
        fun status(text: String)
        fun runClock(t: Float)                 // seconds since playback start, -1 idle
        fun level(l: Float, r: Float)
        fun waitForTap(label: String): Boolean // blocks the lab thread until tapped; false = stop
        fun finished()
    }

    companion object {
        const val RUN_S = 8.0
        const val CUE0 = 1.0
        const val G0 = 3.5
        const val G1 = 5.0
        const val PREROLL_MS = 200
        const val TAIL_MS = 300
        val LABELS = listOf("toward_notch", "toward_speaker", "reach", "nothing")
        val TEXT = mapOf(
            "toward_notch" to ("SWIPE TOWARD NOTCH" to "from the speaker end to the notch end, about 10–15 cm above the screen"),
            "toward_speaker" to ("SWIPE TOWARD SPEAKER" to "from the notch end to the speaker end, about 10–15 cm above the screen"),
            "reach" to ("REACH IN AND BACK" to "move your hand straight toward the screen and away, no sideways motion"),
            "nothing" to ("DO NOTHING" to "keep your hands away and still")
        )
        const val C_READY = 0xFFE9C46A.toInt()
        const val C_NOW = 0xFF2A9D8F.toInt()
        const val C_IDLE = 0xFF8D99AE.toInt()
        const val C_BAD = 0xFFF85149.toInt()
    }

    @Volatile var stopRequested = false
    @Volatile var paused = false
    private var audio = AudioIO()

    fun stop() { stopRequested = true; audio.cancelled = true }

    private fun clockLoop(startMs: Long, active: () -> Boolean) {
        Thread {
            while (active()) {
                val t = (SystemClock.elapsedRealtime() - startMs) / 1000f
                ui.runClock(t)
                Thread.sleep(30)
            }
            ui.runClock(-1f)
        }.start()
    }

    private fun meta(): JSONObject {
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        return JSONObject().put("device", prefs.deviceId).put("model", Build.MODEL).put("android", Build.VERSION.RELEASE)
            .put("sdk", Build.VERSION.SDK_INT).put("app_version", BuildConfigVersion.NAME)
            .put("battery_pct", bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1)
    }

    // ------------------------------------------------------------ probe
    fun probe(sessionId: String, hoverCount: () -> Int, resetHover: () -> Unit) {
        val out = meta()
        out.put("session", sessionId)
        out.put("sensors", sensors.sensorListJson())
        // hover test
        resetHover()
        ui.instruction("HOVER TEST", "hold one finger 1–2 cm ABOVE the screen and move it around for 5 s — do not touch", C_READY)
        Thread.sleep(5000)
        out.put("hover_events", hoverCount())
        net.log("probe: hover events = ${hoverCount()}")
        // sweep per source
        val freqs = IntArray(21) { 16000 + it * 250 }
        val stepS = 0.2
        val sweep = Dsp.sweepSignal(freqs, stepS, prefs.gain.toDouble())
        val srcJson = JSONObject()
        val files = LinkedHashMap<String, ByteArray>()
        var bestName = ""; var bestScore = -1e9
        val bestSnr = HashMap<String, DoubleArray>()
        for ((name, id) in AudioIO.SOURCES) {
            if (stopRequested) return
            ui.instruction("PROBE · $name", "frequency sweep 16–21 kHz — keep quiet and still (about 5 s)", C_IDLE)
            audio = AudioIO()
            val cap = audio.playRecord(sweep, id, PREROLL_MS, TAIL_MS, { l, r -> ui.level(l, r) }, {})
            val j = JSONObject().put("source_id", id)
            if (cap.error != null || cap.data.isEmpty()) {
                j.put("ok", false).put("error", cap.error ?: "no data"); srcJson.put(name, j)
                net.log("probe $name: ${cap.error}"); continue
            }
            val ch = cap.channels
            val clickExp = cap.playStartFrame + (0.3 * Dsp.FS).toInt()
            val clickAt = Dsp.findClick(cap.data, ch, clickExp)
            val latency = if (clickAt >= 0) clickAt - clickExp else (0.05 * Dsp.FS).toInt()
            val t0 = cap.playStartFrame + latency
            val arr = JSONArray()
            val snrMean = DoubleArray(freqs.size)
            for ((k, f) in freqs.withIndex()) {
                val a = t0 + ((0.6 + k * stepS) * Dsp.FS).toInt() + (0.06 * Dsp.FS).toInt()
                val b = a + (0.12 * Dsp.FS).toInt()
                if (b * ch > cap.data.size) break
                val sl = Dsp.snrDb(cap.data, ch, 0, a, b, f.toDouble())
                val sr = if (ch > 1) Dsp.snrDb(cap.data, ch, 1, a, b, f.toDouble()) else sl
                snrMean[k] = minOf(sl, sr)
                arr.put(JSONObject().put("f", f).put("snr_l", sl).put("snr_r", sr))
            }
            val indep = Dsp.stereoIndependence(cap.data, ch)
            val top = snrMean.filter { it.isFinite() }.sortedDescending().take(5)
            val top5 = if (top.isEmpty()) 0.0 else top.average()
            j.put("ok", true).put("channels", ch).put("latency_ms", latency * 1000.0 / Dsp.FS)
                .put("click_found", clickAt >= 0).put("stereo_indep", indep)
                .put("rms_l", Dsp.rms(cap.data, ch, 0)).put("rms_r", if (ch > 1) Dsp.rms(cap.data, ch, 1) else 0.0)
                .put("snr_top5", top5).put("sweep", arr).put("timestamp_source", cap.timestampSource)
            srcJson.put(name, j)
            files["sweep_$name.wav"] = Dsp.wav(cap.data, ch)
            bestSnr[name] = snrMean
            val score = top5 + (if (indep >= 0.05) 10.0 else 0.0)
            net.log("probe $name: ch=$ch indep=%.3f top5=%.1f dB latency=%.1f ms".format(indep, top5, latency * 1000.0 / Dsp.FS))
            if (score > bestScore) { bestScore = score; bestName = name }
        }
        out.put("sources", srcJson)
        if (bestName.isEmpty()) {
            ui.instruction("PROBE FAILED", "no audio source could record stereo 48 kHz", C_BAD)
        } else {
            // choose 5 tones 16.5–19.5 kHz, >= 300 Hz apart, by SNR on the chosen source
            val snr = bestSnr[bestName]!!
            val cand = freqs.indices.filter { freqs[it] in 16500..19500 }.sortedByDescending { snr[it] }
            val chosen = ArrayList<Int>()
            for (i in cand) {
                if (chosen.size >= 5) break
                if (chosen.all { kotlin.math.abs(it - freqs[i]) >= 300 }) chosen.add(freqs[i])
            }
            chosen.sort()
            // chirp: best 1.8 kHz window starting >= 400 Hz above the highest tone, ending <= 21 kHz
            var bestF0 = 18800; var bestM = -1e9
            var f0 = (chosen.lastOrNull() ?: 18400) + 400
            while (f0 + 1800 <= 21000) {
                val idx = freqs.indices.filter { freqs[it] >= f0 && freqs[it] <= f0 + 1800 }
                val m = if (idx.isEmpty()) -1e9 else idx.map { snr[it] }.average()
                if (m > bestM) { bestM = m; bestF0 = f0 }
                f0 += 250
            }
            if (f0 == (chosen.lastOrNull() ?: 18400) + 400 && bestM < -1e8) bestF0 = 19000
            prefs.source = bestName
            prefs.tones = chosen.joinToString(",")
            prefs.chirpF0 = bestF0; prefs.chirpF1 = minOf(21000, bestF0 + 1800)
            out.put("chosen_source", bestName).put("tones", JSONArray(chosen)).put("gain", prefs.gain.toDouble())
                .put("chirp", JSONObject().put("f0", prefs.chirpF0).put("f1", prefs.chirpF1).put("len_ms", 10).put("period_ms", 25))
            ui.instruction("PROBE DONE", "source $bestName · tones ${prefs.tones} Hz · chirp ${prefs.chirpF0}–${prefs.chirpF1} Hz", C_NOW)
        }
        files["probe.json"] = out.toString(1).toByteArray()
        net.upload(sessionId, "probe", "probe", net.zip(files)) { ok, msg -> net.log("probe upload: $msg"); ui.status(msg) }
    }

    // ------------------------------------------------------------ one recording
    private fun record(sessionId: String, runId: String, index: Int, label: String, kind: String, withTone: Boolean, durS: Double): Boolean {
        val tones = if (withTone) prefs.toneArray() else IntArray(0)
        val chirp = if (withTone) Dsp.ChirpSpec(prefs.chirpF0, prefs.chirpF1) else null
        val play = if (withTone) Dsp.sessionSignal(durS, tones, chirp, prefs.gain.toDouble()) else ShortArray((durS * Dsp.FS).toInt())
        sensors.beginRecording()
        audio = AudioIO()
        var startMs = 0L
        var active = true
        val cap = audio.playRecord(play, AudioIO.sourceId(prefs.source), PREROLL_MS, TAIL_MS,
            { l, r -> ui.level(l, r) },
            { startMs = SystemClock.elapsedRealtime(); clockLoop(startMs) { active } })
        active = false
        val csv = sensors.endRecording()
        if (cap.error != null || cap.data.isEmpty()) {
            net.log("run $runId failed: ${cap.error}"); ui.status("recording failed: ${cap.error}"); return false
        }
        val m = meta().put("session", sessionId).put("run_id", runId).put("index", index).put("label", label).put("kind", kind)
            .put("fs", Dsp.FS).put("channels", cap.channels).put("source", prefs.source).put("duration_s", durS)
            .put("cue_start", CUE0).put("gesture_start", G0).put("gesture_end", G1)
            .put("tones", JSONArray(tones.toList()))
            .put("click", JSONObject().put("f0", 2000).put("f1", 8000).put("ms", 3)).put("click_t", 0.5)
            .put("gain", prefs.gain.toDouble()).put("play_start_frame", cap.playStartFrame)
            .put("rec_start_ns", cap.recStartNs).put("timestamp_source", cap.timestampSource)
            .put("proximity_max", sensors.proxMax.toDouble())
        if (chirp != null) m.put("chirp", JSONObject().put("f0", chirp.f0).put("f1", chirp.f1).put("len_ms", chirp.lenMs)
            .put("period_ms", chirp.periodMs).put("start_s", chirp.startS))
        val zip = net.zip(linkedMapOf("meta.json" to m.toString(1).toByteArray(), "audio.wav" to Dsp.wav(cap.data, cap.channels),
            "sensors.csv" to csv.toByteArray()))
        net.upload(sessionId, runId, "run", zip) { ok, msg -> net.log(msg); ui.status(msg + if (!ok) " (saved, use Retry uploads)" else "") }
        return true
    }

    // ------------------------------------------------------------ session
    fun session(sessionId: String) {
        val reps = prefs.repeats
        net.log("session $sessionId start: repeats=$reps source=${prefs.source} tones=${prefs.tones} chirp=${prefs.chirpF0}-${prefs.chirpF1} gain=${prefs.gain}")
        // baselines
        ui.instruction("BASELINE 1/2", "silence: keep the room quiet and hands away (10 s)", C_IDLE)
        if (!record(sessionId, "b01_silent", 0, "baseline_silent", "baseline", false, 10.0) || stopRequested) { ui.finished(); return }
        ui.instruction("BASELINE 2/2", "tone, no hand: keep hands away (10 s)", C_IDLE)
        if (!record(sessionId, "b02_tone", 0, "baseline_tone", "baseline", true, 10.0) || stopRequested) { ui.finished(); return }
        val plan = ArrayList<String>()
        for (l in LABELS) repeat(reps) { plan.add(l) }
        plan.shuffle(java.util.Random(sessionId.hashCode().toLong()))
        val block = 40
        for ((i, label) in plan.withIndex()) {
            if (stopRequested) break
            if (i > 0 && i % block == 0) {
                ui.instruction("BREAK", "block ${i / block} of ${(plan.size + block - 1) / block} done — tap Continue when ready", C_IDLE)
                if (!ui.waitForTap("Continue")) break
            }
            while (paused && !stopRequested) Thread.sleep(200)
            val (big, small) = TEXT[label] ?: (label to "")
            ui.instruction("${i + 1}/${plan.size} · $big", "get ready… $small", C_READY)
            Thread.sleep(1200)
            val runId = "r%03d_%s".format(i + 1, label)
            // instruction changes are driven by the run clock in the UI (cue → NOW → hold)
            ui.instruction("${i + 1}/${plan.size} · $big", small, C_READY)
            if (!record(sessionId, runId, i + 1, label, "run", true, RUN_S)) {
                if (!ui.waitForTap("Retry run")) break
            }
            Thread.sleep(600)
        }
        ui.instruction(if (stopRequested) "STOPPED" else "SESSION DONE", "uploads continue in the background · open the report", C_NOW)
        net.log("session $sessionId finished (stopped=$stopRequested)")
        ui.finished()
    }

    fun newSessionId(): String = "s" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + "-" + prefs.deviceId

}

/** Version name without generated BuildConfig (buildConfig is off by default in AGP 8). */
object BuildConfigVersion { const val NAME = "0.1.0" }
