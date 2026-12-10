package com.quietpanel.app.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.io.File
import java.util.concurrent.Executors

/**
 * On-device keyword spotting with Vosk (small English model, offline). Only a tiny grammar is active:
 * the wake phrases ("polaris", "hey/hello/ok/okay polaris") and the ring words ("stop", "cancel", "snooze").
 * No audio leaves the phone. The mic is shared with VoiceRecorder, so the owner stops this before recording.
 */
class VoskEngine(
    private val context: Context,
    private val minConf: () -> Float,
    private val needLead: () -> Boolean,
    private val onWake: () -> Unit,
    private val onCommand: (String) -> Unit
) {
    companion object {
        private const val ASSET_DIR = "vosk-model"
        // "polar is" covers models whose vocabulary lacks "polaris" (missing words are ignored by Vosk)
        private val GRAMMAR = """["polaris", "hey polaris", "hello polaris", "ok polaris", "okay polaris",
            "polar is", "hey polar is", "hello polar is", "ok polar is", "okay polar is", "stop", "cancel", "snooze", "[unk]"]"""
        private val LEADS = setOf("hey", "hello", "ok", "okay")
        fun modelBundled(ctx: Context): Boolean = try {
            (ctx.assets.list(ASSET_DIR)?.isNotEmpty() == true)
        } catch (_: Exception) { false }
    }

    private val main = Handler(Looper.getMainLooper())
    private val loader = Executors.newSingleThreadExecutor()
    @Volatile private var model: Model? = null
    @Volatile private var loading = false
    private var service: SpeechService? = null
    private var wantRunning = false

    @Volatile var lastError: String? = null
        private set
    private var lastFire = 0L
    @Volatile var lastHeard: String = ""
        private set

    val isRunning: Boolean get() = service != null
    val isReady: Boolean get() = model != null
    val status: String
        get() = when {
            lastError != null -> lastError ?: ""
            loading -> "loading model…"
            service != null -> "listening" + if (lastHeard.isNotBlank()) " · last: $lastHeard" else ""
            model != null -> "ready"
            else -> "off"
        }

    /** Start listening (loads/unpacks the model the first time). Must be called on the main thread. */
    fun start() {
        wantRunning = true
        if (service != null) return
        val m = model
        if (m == null) { load(); return }
        try {
            val rec = Recognizer(m, 16000f, GRAMMAR)
            rec.setWords(true)
            val s = SpeechService(rec, 16000f)
            s.startListening(listener)
            service = s
            lastError = null
        } catch (e: Exception) {
            lastError = "mic busy: ${e.message ?: e.javaClass.simpleName}"
            service = null
        }
    }

    /** Release the microphone. */
    fun stop() {
        wantRunning = false
        val s = service ?: return
        service = null
        try { s.stop() } catch (_: Exception) {}
        try { s.shutdown() } catch (_: Exception) {}
    }

    private fun load() {
        if (loading) return
        if (!modelBundled(context)) { lastError = "Vosk model missing in this build"; return }
        loading = true
        loader.execute {
            try {
                LibVosk.setLogLevel(LogLevel.WARNINGS)
                val dir = unpack()
                val m = Model(dir.absolutePath)
                main.post {
                    model = m; loading = false; lastError = null
                    if (wantRunning) start()
                }
            } catch (e: Throwable) {
                main.post { loading = false; lastError = "model: ${e.message ?: e.javaClass.simpleName}" }
            }
        }
    }

    /** Copy assets/vosk-model to filesDir once per app version. */
    private fun unpack(): File {
        val ver = try { context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "x" } catch (_: Exception) { "x" }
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

    private fun handle(json: String) {
        val o = try { JSONObject(json) } catch (_: Exception) { return }
        val text = o.optString("text", "").trim()
        if (text.isBlank()) return
        val arr = o.optJSONArray("result")
        val words = mutableListOf<Pair<String, Double>>()
        var t0 = -1.0; var t1 = -1.0
        if (arr != null) for (i in 0 until arr.length()) {
            val w = arr.optJSONObject(i) ?: continue
            words.add(w.optString("word", "") to w.optDouble("conf", 1.0))
            if (w.optString("word") != "[unk]") {
                if (t0 < 0) t0 = w.optDouble("start", 0.0)
                t1 = w.optDouble("end", 0.0)
            }
        } else text.split(" ").forEach { words.add(it to 1.0) }
        lastHeard = text
        // merge "polar" + "is" -> "polaris"
        var i = 0
        while (i < words.size - 1) {
            if (words[i].first == "polar" && words[i + 1].first == "is") {
                words[i] = "polaris" to minOf(words[i].second, words[i + 1].second); words.removeAt(i + 1)
            }
            i++
        }
        val real = words.filter { it.first != "[unk]" }
        if (real.isEmpty()) return
        // Ignore when the phrase is buried in other speech: any unknown words around it, or a long segment
        if (words.size - real.size > 0) return
        if (t0 >= 0 && t1 - t0 > 1.6) return
        if (System.currentTimeMillis() - lastFire < 3000) return
        val conf = minConf().toDouble()
        val last = real.last()
        if (last.first == "polaris") {
            val lead = real.dropLast(1)
            val leadOk = if (needLead()) lead.size == 1 && lead[0].first in LEADS else lead.size <= 1 && lead.all { it.first in LEADS }
            if (leadOk && real.all { it.second >= conf }) { lastFire = System.currentTimeMillis(); onWake() }
            return
        }
        if (real.size == 1 && last.first in setOf("stop", "cancel", "snooze") && last.second >= conf * 0.9) { lastFire = System.currentTimeMillis(); onCommand(last.first) }
    }

    private val listener = object : RecognitionListener {
        override fun onPartialResult(hypothesis: String?) {}
        override fun onResult(hypothesis: String?) { hypothesis?.let { handle(it) } }
        override fun onFinalResult(hypothesis: String?) { hypothesis?.let { handle(it) } }
        override fun onError(exception: Exception?) {
            lastError = "error: ${exception?.message ?: "?"}"
            stop()
            // retry after a short pause
            wantRunning = true
            main.postDelayed({ if (wantRunning && service == null) { lastError = null; start() } }, 3000)
        }
        override fun onTimeout() {}
    }
}
