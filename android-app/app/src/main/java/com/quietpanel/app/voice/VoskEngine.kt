package com.quietpanel.app.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
 *  - Strict 2-word wake grammar: ["hey polaris", "ok polaris", "hallo polaris", "[unk]"]
 *  - Adaptive PCM RMS energy gate (noise floor EMA + 1.2 s rolling peak)
 *  - Sensitivity profiles ("low" / "normal" / "high") with double-partial/final gate in strict mode
 *  - Post-TTS / post-session suppress guard + immediate recognizer reset on trigger
 */
class VoskEngine(
    private val context: Context,
    private val sensitivityProvider: () -> String,
    private val minConf: () -> Float,
    private val onWake: () -> Unit,
    private val onCommand: (String) -> Unit
) {
    private data class SensitivityProfile(
        val minRms: Double,
        val snrFactor: Double,
        val requireFinalOrDoublePartial: Boolean,
        val wakeCooldownMs: Long
    )

    companion object {
        private const val ASSET_DIR = "vosk-model"
        private const val SAMPLE_RATE = 16000
        private const val CHUNK_SAMPLES = 640 // 40 ms at 16 kHz
        private const val PEAK_WINDOW_MS = 1200L
        private const val RING_SIZE = 32

        private const val GRAMMAR_WAKE = """["hey polaris", "ok polaris", "hallo polaris", "[unk]"]"""
        private const val GRAMMAR_RING = """["hey polaris", "ok polaris", "hallo polaris", "stop", "cancel", "snooze", "[unk]"]"""

        private val WAKE_PHRASES = setOf("hey polaris", "ok polaris", "hallo polaris")
        private val RING_COMMANDS = setOf("stop", "cancel", "snooze")
        private val WHITESPACE_RX = Regex("\\s+")

        fun modelBundled(ctx: Context): Boolean = try {
            ctx.assets.list(ASSET_DIR)?.isNotEmpty() == true
        } catch (_: Exception) {
            false
        }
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

    private var audioThread: Thread? = null

    @Volatile var lastError: String? = null
        private set
    @Volatile var lastHeard: String = ""
        private set

    @Volatile private var firstPartialPhrase: String = ""
    @Volatile private var firstPartialAtMs: Long = 0L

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
        firstPartialPhrase = ""
        firstPartialAtMs = 0L
        pendingReset = true
    }

    fun reloadSensitivity() {
        firstPartialPhrase = ""
        firstPartialAtMs = 0L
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

    /** Release the microphone. */
    fun stop() {
        wantRunning = false
        stopCapture()
    }

    private fun stopCapture() {
        running = false
        val t = audioThread
        audioThread = null
        if (t != null && t != Thread.currentThread()) {
            try {
                t.join(550L)
            } catch (_: InterruptedException) {
            }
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
        firstPartialPhrase = ""
        firstPartialAtMs = 0L
        pendingReset = false

        val t = Thread({
            val chunk = ShortArray(CHUNK_SAMPLES)
            var noiseFloorRms = 180.0
            val ringTimes = LongArray(RING_SIZE)
            val ringRms = DoubleArray(RING_SIZE)
            var ringIdx = 0

            try {
                audioRecord.startRecording()
                while (running) {
                    val n = audioRecord.read(chunk, 0, chunk.size)
                    if (n <= 0) continue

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
                        val wakePhrase = extractExactWakePhrase(resJson, isPartial = false)
                        if (wakePhrase != null && tryAcceptWake(now, peakRmsLast1200Ms, noiseFloorRms, isPartial = false, phrase = wakePhrase)) {
                            try {
                                rec.reset()
                            } catch (_: Exception) {
                            }
                            main.post { onWake() }
                        } else {
                            firstPartialPhrase = ""
                            firstPartialAtMs = 0L
                        }
                    } else {
                        val partialJson = rec.partialResult
                        val partialPhrase = extractExactWakePhrase(partialJson, isPartial = true)
                        if (partialPhrase != null) {
                            if (tryAcceptWake(now, peakRmsLast1200Ms, noiseFloorRms, isPartial = true, phrase = partialPhrase)) {
                                try {
                                    rec.reset()
                                } catch (_: Exception) {
                                }
                                main.post { onWake() }
                            }
                        } else {
                            firstPartialPhrase = ""
                            firstPartialAtMs = 0L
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
            requireFinalOrDoublePartial = false,
            wakeCooldownMs = 1800L
        )
        "normal" -> SensitivityProfile(
            minRms = 600.0,
            snrFactor = 2.0,
            requireFinalOrDoublePartial = false,
            wakeCooldownMs = 2500L
        )
        else -> SensitivityProfile(
            minRms = 900.0,
            snrFactor = 2.6,
            requireFinalOrDoublePartial = true,
            wakeCooldownMs = 3500L
        )
    }

    private fun tryAcceptWake(
        now: Long,
        peakRms: Double,
        noiseFloorRms: Double,
        isPartial: Boolean,
        phrase: String
    ): Boolean {
        val profile = profileFor(sensitivityProvider())
        if (now < suppressWakeUntilMs) return false
        if (now - lastWakeTriggerMs < profile.wakeCooldownMs) return false

        val gateRms = maxOf(profile.minRms, noiseFloorRms * profile.snrFactor)
        if (peakRms < gateRms) return false

        if (profile.requireFinalOrDoublePartial && isPartial) {
            if (firstPartialPhrase != phrase || now - firstPartialAtMs > 1800L) {
                firstPartialPhrase = phrase
                firstPartialAtMs = now
                return false
            }
            if (now - firstPartialAtMs < 150L) {
                return false
            }
        }

        lastWakeTriggerMs = now
        firstPartialPhrase = ""
        firstPartialAtMs = 0L
        return true
    }

    private fun extractExactWakePhrase(json: String?, isPartial: Boolean): String? {
        if (json.isNullOrBlank()) return null
        val o = try {
            JSONObject(json)
        } catch (_: Exception) {
            return null
        }
        val raw = o.optString(if (isPartial) "partial" else "text", "")
            .trim()
            .lowercase(Locale.US)
            .replace(WHITESPACE_RX, " ")
        if (raw.isEmpty() || raw == "[unk]") return null
        if (!isPartial) lastHeard = raw

        val tokens = raw.split(' ')
        if (tokens.size != 2 || tokens.any { it == "[unk]" }) return null
        if (raw !in WAKE_PHRASES) return null

        if (!isPartial) {
            val arr = o.optJSONArray("result")
            if (arr != null && arr.length() > 0) {
                var t0 = -1.0
                var t1 = -1.0
                val confFloor = minConf().toDouble().coerceIn(0.2, 0.9)
                for (i in 0 until arr.length()) {
                    val w = arr.optJSONObject(i) ?: continue
                    val word = w.optString("word", "").trim().lowercase(Locale.US)
                    if (word == "[unk]") return null
                    if (w.has("conf") && w.optDouble("conf", 1.0) < confFloor) return null
                    if (t0 < 0) t0 = w.optDouble("start", 0.0)
                    t1 = w.optDouble("end", 0.0)
                }
                if (t0 >= 0 && t1 - t0 > 1.8) return null
            }
        }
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
