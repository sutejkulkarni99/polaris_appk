package com.quietpanel.app.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.sqrt

/**
 * On-device keyword spotting with Vosk (offline).
 * Hardened in v2.8.0:
 *  - Two steps since v4.4.0: a clear, separate "hey polaris" wakes at once. Everything less clear (quiet voice,
 *    name and question in one breath, TV in the background) goes to Polaris as a short clip and is checked there.
 *  - Adaptive PCM RMS energy gate (noise floor EMA + 1.2 s rolling peak)
 *  - Sensitivity profiles ("low" / "normal" / "high") with double-partial/final gate in strict mode
 *  - Post-TTS / post-session suppress guard + immediate recognizer reset on trigger
 */
class VoskEngine(
    private val context: Context,
    private val sensitivityProvider: () -> String,
    private val minConf: () -> Float,
    private val onWake: () -> Unit,
    private val onCommand: (String) -> Unit,
    private val onWakeDetail: (JSONObject, ByteArray?) -> Unit = { _, _ -> },
    private val shouldCaptureAudio: () -> Boolean = { false },
    /** unsure wake word: short clip for the check by Polaris */
    private val onWakeMaybe: (JSONObject, ByteArray) -> Unit = { _, _ -> },
    /** very likely the wake word, but the speaker is still talking */
    private val onWakeHint: () -> Unit = {}
) {
    private data class SensitivityProfile(
        val minRms: Double,
        val snrFactor: Double,
        val minWordConf: Double,
        val wakeCooldownMs: Long,
        /** word confidence from which Polaris is asked to check */
        val maybeConf: Double
    )

    /** The wake phrase somewhere in a sentence. Seconds count from the last reset of the recognizer. */
    private class MaybeWake(val phrase: String, val c0: Double, val c1: Double, val fromSec: Double, val toSec: Double, val words: Int)

    /** A maybe-call: wait until the speaker stops, so that "Hey Polaris, turn off the light" is complete. */
    private class Pending(val meta: JSONObject, val fromSample: Long, var top: Double, var quiet: Int)

    companion object {
        private const val ASSET_DIR = "vosk-model"
        private const val SAMPLE_RATE = 16000
        private const val CHUNK_SAMPLES = 640 // 40 ms at 16 kHz
        private const val PEAK_WINDOW_MS = 1200L
        private const val RING_SIZE = 32
        private const val PRE_SECONDS = 8 // kept in memory only
        private const val MAYBE_MIN_RMS = 140.0
        private const val MAYBE_MAX_SEC = 7
        private const val QUIET_CHUNKS = 16 // 0.64 s of silence = the speaker has finished
        private const val MAYBE_PAUSE_MS = 1500L

        // every word must be in the vocabulary of the model ("hallo" is not, it was ignored)
        private const val GRAMMAR_WAKE =
            """["hey polaris", "ok polaris", "okay polaris", "hello polaris", "hi polaris", "polaris", "hey paris", "hey harris", "hey clarice", "hey lars", "hey police", "solaris", "polar", "polish", "paris", "hilarious", "hey", "okay", "hello", "[unk]"]"""
        private const val GRAMMAR_RING =
            """["hey polaris", "ok polaris", "okay polaris", "hello polaris", "hi polaris", "stop", "cancel", "snooze", "polaris", "hey paris", "hey harris", "solaris", "polar", "paris", "hey", "okay", "[unk]"]"""

        private val WAKE_PHRASES = setOf("hey polaris", "ok polaris", "okay polaris", "hello polaris", "hi polaris")
        private val RING_COMMANDS = setOf("stop", "cancel", "snooze")
        private val WHITESPACE_RX = Regex("\\s+")

        private fun inAssets(ctx: Context): Boolean = try {
            ctx.assets.list(ASSET_DIR)?.isNotEmpty() == true
        } catch (_: Exception) {
            false
        }

        /** The model is no longer part of the app: it comes from Polaris (packages) or is still there from an older version. */
        private fun savedModel(ctx: Context): File? {
            val got = File(ctx.filesDir, "packages").listFiles()?.filter { it.name.startsWith("wake-") && File(it, ".ok").exists() }.orEmpty().sortedByDescending { it.name }
            return (got + File(ctx.filesDir, "vosk-model")).firstOrNull { File(it, "am/final.mdl").length() > 1_000_000L }
        }

        fun modelBundled(ctx: Context): Boolean = inAssets(ctx) || savedModel(ctx) != null
    }

    private val main = Handler(Looper.getMainLooper())
    private val loader = Executors.newSingleThreadExecutor()

    @Volatile private var model: Model? = null
    @Volatile private var loading = false
    @Volatile private var running = false
    @Volatile private var wantRunning = false
    @Volatile private var ringingMode = false
    @Volatile private var suppressWakeUntilMs = 0L
    @Volatile private var lastWakeTriggerMs = 0L
    @Volatile private var lastCommandTriggerMs = 0L
    @Volatile private var pendingReset = false
    private var lastMaybeMs = 0L
    @Volatile private var lastExtractC0 = 0.0
    @Volatile private var lastExtractC1 = 0.0
    @Volatile private var lastExtractFloor = 0.0
    private var lastNearMissReportMs = 0L

    private var audioThread: Thread? = null
    @Volatile private var activeRecord: AudioRecord? = null

    @Volatile var lastError: String? = null
        private set
    @Volatile var lastHeard: String = ""
        private set
    @Volatile var currentRms: Float = 0f
        private set

    val isRunning: Boolean get() = running
    val isReady: Boolean get() = model != null
    val status: String
        get() = when {
            lastError != null -> lastError ?: ""
            loading -> "loading model…"
            running -> "listening" + if (lastHeard.isNotBlank()) " · last: $lastHeard" else ""
            model != null -> "ready"
            else -> "off"
        }

    fun suppressWakeFor(durationMs: Long = 1200L) {
        val until = SystemClock.elapsedRealtime() + durationMs
        if (until > suppressWakeUntilMs) suppressWakeUntilMs = until
        pendingReset = true
    }

    fun reloadSensitivity() {
        pendingReset = true
    }

    fun setRinging(ringing: Boolean) {
        if (ringingMode == ringing) return
        ringingMode = ringing
        if (running) {
            stopCapture()
            if (wantRunning) start()
        }
    }

    /** Start listening (loads/unpacks the model the first time). Must be called on the main thread. */
    fun start() {
        wantRunning = true
        if (running) return
        val m = model
        if (m == null) {
            load()
            return
        }
        startCapture(m)
    }

    /** Release the microphone without blocking the UI thread. */
    fun stop() {
        wantRunning = false
        stopCapture()
    }

    fun shutdown() {
        wantRunning = false
        stopCapture()
        main.removeCallbacksAndMessages(null)
        loader.shutdownNow()
    }

    private fun stopCapture() {
        running = false
        currentRms = 0f
        val rec = activeRecord
        if (rec != null) {
            try {
                rec.stop()
            } catch (_: Exception) {
            }
        }
        val t = audioThread
        audioThread = null
        if (t != null && t != Thread.currentThread()) {
            t.interrupt()
        }
    }

    @SuppressLint("MissingPermission")
    private fun startCapture(m: Model) {
        if (running) return
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            lastError = "mic unavailable"
            return
        }
        val audioRecord = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                max(minBuf, SAMPLE_RATE * 2)
            )
        } catch (e: Exception) {
            lastError = "mic busy: ${e.message ?: e.javaClass.simpleName}"
            return
        }
        if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            try {
                audioRecord.release()
            } catch (_: Exception) {
            }
            lastError = "mic init failed"
            return
        }

        val grammar = if (ringingMode) GRAMMAR_RING else GRAMMAR_WAKE
        val rec = try {
            Recognizer(m, SAMPLE_RATE.toFloat(), grammar).apply {
                setWords(true)
            }
        } catch (e: Exception) {
            try {
                audioRecord.release()
            } catch (_: Exception) {
            }
            lastError = "recognizer: ${e.message ?: e.javaClass.simpleName}"
            return
        }

        lastError = null
        running = true
        pendingReset = false
        activeRecord = audioRecord

        val t = Thread({
            val chunk = ShortArray(CHUNK_SAMPLES)
            var noiseFloorRms = 180.0
            val ringTimes = LongArray(RING_SIZE)
            val ringRms = DoubleArray(RING_SIZE)
            var ringIdx = 0
            val pre = ShortArray(SAMPLE_RATE * PRE_SECONDS)
            var preIdx = 0
            var preFilled = false
            var totalSamples = 0L
            var pending: Pending? = null

            try {
                audioRecord.startRecording()
                while (running) {
                    val n = audioRecord.read(chunk, 0, chunk.size)
                    if (n <= 0) continue

                    for (i in 0 until n) {
                        pre[preIdx] = chunk[i]
                        preIdx++
                        if (preIdx >= pre.size) {
                            preIdx = 0
                            preFilled = true
                        }
                    }

                    val now = SystemClock.elapsedRealtime()
                    if (pendingReset) {
                        pendingReset = false
                        try {
                            rec.reset()
                        } catch (_: Exception) {
                        }
                    }

                    // Frame RMS calculation on raw 16-bit PCM chunk
                    var sumSq = 0.0
                    for (i in 0 until n) {
                        val s = chunk[i].toDouble()
                        sumSq += s * s
                    }
                    val rms = sqrt(sumSq / n)
                    currentRms = (rms / 3000.0).coerceIn(0.0, 1.0).toFloat()

                    // Adaptive ambient noise floor EMA (clamped 80..2500)
                    if (rms < noiseFloorRms * 1.8 || noiseFloorRms > 1200.0) {
                        noiseFloorRms = (noiseFloorRms * 0.96 + rms * 0.04).coerceIn(80.0, 2500.0)
                    }

                    // Rolling 1.2 s peak RMS window
                    ringTimes[ringIdx] = now
                    ringRms[ringIdx] = rms
                    ringIdx = (ringIdx + 1) % RING_SIZE
                    var peakRmsLast1200Ms = rms
                    for (k in 0 until RING_SIZE) {
                        val ts = ringTimes[k]
                        if (ts > 0L && now - ts <= PEAK_WINDOW_MS) {
                            if (ringRms[k] > peakRmsLast1200Ms) peakRmsLast1200Ms = ringRms[k]
                        }
                    }

                    totalSamples += n
                    val open = pending
                    if (open != null) {
                        if (rms > open.top) open.top = rms
                        open.quiet = if (rms < quietLimit(noiseFloorRms, open.top)) open.quiet + 1 else 0
                        if (open.quiet >= QUIET_CHUNKS || totalSamples - open.fromSample >= MAYBE_MAX_SEC * SAMPLE_RATE) {
                            pending = null
                            val sec = ((totalSamples - open.fromSample) / SAMPLE_RATE.toDouble()).coerceIn(1.0, PRE_SECONDS.toDouble())
                            val wav = snapshotWav(pre, preIdx, preFilled, sec)
                            try {
                                rec.reset()
                            } catch (_: Exception) {
                            }
                            main.post { onWakeMaybe(open.meta, wav) }
                        }
                        continue
                    }

                    val finalized = rec.acceptWaveForm(chunk, n)
                    if (finalized) {
                        val resJson = rec.result
                        if (ringingMode) {
                            val cmd = extractRingCommand(resJson)
                            if (cmd != null && now >= suppressWakeUntilMs && now - lastCommandTriggerMs >= 1000L) {
                                lastCommandTriggerMs = now
                                try {
                                    rec.reset()
                                } catch (_: Exception) {
                                }
                                main.post { onCommand(cmd) }
                                continue
                            }
                        }
                        val wakePhrase = extractExactWakePhrase(resJson)
                        if (wakePhrase != null && tryAcceptWake(now, peakRmsLast1200Ms, noiseFloorRms)) {
                            val meta = JSONObject()
                                .put("event", "wake")
                                .put("phrase", wakePhrase)
                                .put("conf", JSONArray().put(lastExtractC0).put(lastExtractC1))
                                .put("floor", lastExtractFloor)
                                .put("sensitivity", sensitivityProvider())
                                .put("peak_rms", peakRmsLast1200Ms)
                                .put("noise_rms", noiseFloorRms)
                                .put("ts", System.currentTimeMillis())
                            val wav = if (shouldCaptureAudio()) snapshotWav(pre, preIdx, preFilled, 2.0) else null
                            val metaCopy = JSONObject(meta.toString())
                            try {
                                rec.reset()
                            } catch (_: Exception) {
                            }
                            main.post { onWakeDetail(metaCopy, wav) }
                            main.post { onWake() }
                        } else {
                            val m = findMaybeWake(resJson)
                            val meta = if (m != null) checkMaybeWake(m, now, peakRmsLast1200Ms, noiseFloorRms) else null
                            if (m != null && meta != null) {
                                if (meta.optString("event") == "check") {
                                    var quiet = 0 // silence so far, newest piece first
                                    while (quiet < RING_SIZE && ringRms[(ringIdx - 1 - quiet + 2 * RING_SIZE) % RING_SIZE] < quietLimit(noiseFloorRms, peakRmsLast1200Ms)) quiet++
                                    // the recognizer closes a sentence about half a second after the last word
                                    val back = ((m.toSec - m.fromSec + 0.75) * SAMPLE_RATE).toLong()
                                    pending = Pending(meta, (totalSamples - back).coerceAtLeast(0L), peakRmsLast1200Ms, quiet)
                                    if (quiet < QUIET_CHUNKS && minOf(m.c0, m.c1) >= 0.85) main.post { onWakeHint() }
                                } else {
                                    val wav = if (shouldCaptureAudio()) snapshotWav(pre, preIdx, preFilled, 3.0) else null
                                    main.post { onWakeDetail(meta, wav) }
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                if (running) {
                    lastError = "error: ${e.message ?: e.javaClass.simpleName}"
                    running = false
                    main.postDelayed({
                        if (wantRunning && !running) {
                            lastError = null
                            start()
                        }
                    }, 3000L)
                }
            } finally {
                running = false
                currentRms = 0f
                if (activeRecord === audioRecord) activeRecord = null
                try {
                    audioRecord.stop()
                } catch (_: Exception) {
                }
                try {
                    audioRecord.release()
                } catch (_: Exception) {
                }
                try {
                    rec.close()
                } catch (_: Exception) {
                }
            }
        }, "vosk-wake-vad")
        audioThread = t
        t.start()
    }

    private fun profileFor(sensitivity: String): SensitivityProfile = when (sensitivity.trim().lowercase(Locale.US)) {
        "high" -> SensitivityProfile(
            minRms = 350.0,
            snrFactor = 1.6,
            minWordConf = 0.65,
            wakeCooldownMs = 1800L,
            maybeConf = 0.3
        )
        "normal" -> SensitivityProfile(
            minRms = 500.0,
            snrFactor = 2.0,
            minWordConf = 0.75,
            wakeCooldownMs = 2500L,
            maybeConf = 0.45
        )
        else -> SensitivityProfile(
            minRms = 700.0,
            snrFactor = 2.6,
            minWordConf = 0.85,
            wakeCooldownMs = 3500L,
            maybeConf = 0.6
        )
    }

    private fun tryAcceptWake(
        now: Long,
        peakRms: Double,
        noiseFloorRms: Double
    ): Boolean {
        val profile = profileFor(sensitivityProvider())
        if (now < suppressWakeUntilMs) return false
        if (now - lastWakeTriggerMs < profile.wakeCooldownMs) return false

        val gateRms = maxOf(profile.minRms, noiseFloorRms * profile.snrFactor)
        if (peakRms < gateRms) return false

        lastWakeTriggerMs = now
        return true
    }

    private fun findMaybeWake(json: String?): MaybeWake? {
        val arr = try { JSONObject(json.orEmpty()).optJSONArray("result") } catch (_: Exception) { null } ?: return null
        for (i in 0 until arr.length() - 1) {
            val a = arr.optJSONObject(i) ?: continue
            val b = arr.optJSONObject(i + 1) ?: continue
            val phrase = (a.optString("word", "") + " " + b.optString("word", "")).lowercase(Locale.US)
            if (phrase !in WAKE_PHRASES) continue
            val last = arr.optJSONObject(arr.length() - 1) ?: b
            return MaybeWake(phrase, a.optDouble("conf", 0.0), b.optDouble("conf", 0.0), a.optDouble("start", 0.0), last.optDouble("end", 0.0), arr.length())
        }
        return null
    }

    private fun quietLimit(noiseRms: Double, topRms: Double): Double = maxOf(noiseRms * 1.8, topRms * 0.2)

    /** Not clear enough to wake at once. event = "check" (ask Polaris) or "near_miss" (only report it); null = nothing. */
    private fun checkMaybeWake(m: MaybeWake, now: Long, peakRms: Double, noiseRms: Double): JSONObject? {
        if (ringingMode) return null
        val profile = profileFor(sensitivityProvider())
        val loud = peakRms >= maxOf(MAYBE_MIN_RMS, noiseRms * 1.5)
        val clear = minOf(m.c0, m.c1) >= profile.maybeConf
        val free = now >= suppressWakeUntilMs && now - lastWakeTriggerMs >= MAYBE_PAUSE_MS && now - lastMaybeMs >= MAYBE_PAUSE_MS
        val meta = JSONObject()
            .put("event", "near_miss")
            .put("phrase", m.phrase)
            .put("conf", JSONArray().put(m.c0).put(m.c1))
            .put("floor", profile.maybeConf)
            .put("sensitivity", sensitivityProvider())
            .put("peak_rms", peakRms)
            .put("noise_rms", noiseRms)
            .put("words", m.words)
            .put("ts", System.currentTimeMillis())
        if (!free) return null
        if (loud && clear) {
            lastMaybeMs = now
            return meta.put("event", "check")
        }
        if (now - lastNearMissReportMs < 10_000L) return null
        lastNearMissReportMs = now
        return meta.put("outcome", "near_miss").put("reason", if (!loud) "quiet" else "unsure")
    }

    /** the last [seconds] of sound as a WAV file */
    private fun snapshotWav(pre: ShortArray, idx: Int, filled: Boolean, seconds: Double): ByteArray {
        val count = minOf(if (filled) pre.size else idx, (seconds * SAMPLE_RATE).toInt())
        val dataSize = count * 2
        val totalSize = 44 + dataSize
        val out = ByteArray(totalSize)

        fun putStr(pos: Int, s: String) {
            for (i in s.indices) out[pos + i] = s[i].code.toByte()
        }
        fun putIntLE(pos: Int, v: Int) {
            out[pos] = (v and 0xFF).toByte()
            out[pos + 1] = ((v ushr 8) and 0xFF).toByte()
            out[pos + 2] = ((v ushr 16) and 0xFF).toByte()
            out[pos + 3] = ((v ushr 24) and 0xFF).toByte()
        }
        fun putShortLE(pos: Int, v: Int) {
            out[pos] = (v and 0xFF).toByte()
            out[pos + 1] = ((v ushr 8) and 0xFF).toByte()
        }

        putStr(0, "RIFF")
        putIntLE(4, 36 + dataSize)
        putStr(8, "WAVE")
        putStr(12, "fmt ")
        putIntLE(16, 16)
        putShortLE(20, 1)
        putShortLE(22, 1)
        putIntLE(24, SAMPLE_RATE)
        putIntLE(28, SAMPLE_RATE * 2)
        putShortLE(32, 2)
        putShortLE(34, 16)
        putStr(36, "data")
        putIntLE(40, dataSize)

        var p = 44
        for (k in 0 until count) {
            putShortLE(p, pre[(idx - count + k + pre.size) % pre.size].toInt())
            p += 2
        }
        return out
    }

    private fun extractExactWakePhrase(json: String?): String? {
        if (json.isNullOrBlank()) return null
        val o = try {
            JSONObject(json)
        } catch (_: Exception) {
            return null
        }
        val raw = o.optString("text", "")
            .trim()
            .lowercase(Locale.US)
            .replace(WHITESPACE_RX, " ")
        if (raw.isEmpty() || raw == "[unk]") return null
        lastHeard = raw

        val tokens = raw.split(' ')
        if (tokens.size != 2 || tokens.any { it == "[unk]" }) return null
        if (raw !in WAKE_PHRASES) return null

        val arr = o.optJSONArray("result") ?: return null
        if (arr.length() != 2) return null

        val floor = max(minConf().toDouble(), profileFor(sensitivityProvider()).minWordConf).coerceAtMost(0.95)
        val w0 = arr.optJSONObject(0) ?: return null
        val w1 = arr.optJSONObject(1) ?: return null
        val word0 = w0.optString("word", "").trim().lowercase(Locale.US)
        val word1 = w1.optString("word", "").trim().lowercase(Locale.US)
        if (word0 == "[unk]" || word1 == "[unk]") return null
        if (word0 != tokens[0] || word1 != tokens[1]) return null
        val c0 = w0.optDouble("conf", 0.0)
        val c1 = w1.optDouble("conf", 0.0)
        if (c0 < floor || c1 < floor) return null

        val t0 = w0.optDouble("start", -1.0)
        val w1Start = w1.optDouble("start", -1.0)
        val t1 = w1.optDouble("end", -1.0)
        if (t0 < 0.0 || w1Start < 0.0 || t1 < 0.0) return null
        if (t1 - w1Start < 0.28) return null
        val span = t1 - t0
        if (span < 0.40 || span > 1.60) return null

        lastExtractC0 = c0
        lastExtractC1 = c1
        lastExtractFloor = floor
        return raw
    }

    private fun extractRingCommand(json: String?): String? {
        if (json.isNullOrBlank()) return null
        val o = try {
            JSONObject(json)
        } catch (_: Exception) {
            return null
        }
        val raw = o.optString("text", "")
            .trim()
            .lowercase(Locale.US)
            .replace(WHITESPACE_RX, " ")
        if (raw.isEmpty() || raw == "[unk]" || raw !in RING_COMMANDS) return null
        lastHeard = raw
        val arr = o.optJSONArray("result")
        if (arr != null) {
            val confFloor = (minConf().toDouble() * 0.85).coerceIn(0.2, 0.9)
            for (i in 0 until arr.length()) {
                val w = arr.optJSONObject(i) ?: continue
                if (w.optString("word", "") == "[unk]") return null
                if (w.has("conf") && w.optDouble("conf", 1.0) < confFloor) return null
            }
        }
        return raw
    }

    private fun load() {
        if (loading) return
        if (!modelBundled(context)) {
            lastError = "Vosk model missing in this build"
            return
        }
        loading = true
        loader.execute {
            try {
                LibVosk.setLogLevel(LogLevel.WARNINGS)
                val dir = unpack()
                val m = Model(dir.absolutePath)
                main.post {
                    model = m
                    loading = false
                    lastError = null
                    if (wantRunning) start()
                }
            } catch (e: Throwable) {
                main.post {
                    loading = false
                    lastError = "model: ${e.message ?: e.javaClass.simpleName}"
                }
            }
        }
    }

    /** Copy assets/vosk-model to filesDir once per app version. */
    private fun unpack(): File {
        if (!inAssets(context)) return savedModel(context) ?: throw IllegalStateException("no wake word model yet")
        val ver = try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "x"
        } catch (_: Exception) {
            "x"
        }
        val target = File(context.filesDir, "vosk-model")
        val marker = File(target, ".unpacked-$ver")
        if (marker.exists()) return target
        target.deleteRecursively()
        copyAssetDir(ASSET_DIR, target)
        marker.writeText(ver)
        return target
    }

    private fun copyAssetDir(path: String, dest: File) {
        val list = context.assets.list(path) ?: emptyArray()
        if (list.isEmpty()) {
            dest.parentFile?.mkdirs()
            context.assets.open(path).use { inp -> dest.outputStream().use { inp.copyTo(it) } }
            return
        }
        dest.mkdirs()
        for (name in list) copyAssetDir("$path/$name", File(dest, name))
    }
}
