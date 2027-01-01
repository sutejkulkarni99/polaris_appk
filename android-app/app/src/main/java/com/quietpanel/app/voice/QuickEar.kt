package com.quietpanel.app.voice

import android.os.SystemClock
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.quietpanel.app.data.PanelPrefs
import java.io.File
import java.util.concurrent.Executors

/**
 * Understands short English sentences on the device itself (speech model from Polaris, see PackageStore).
 * After a new model arrived, a sample is timed once; "automatic" uses the model only if it is quick enough here.
 */
class QuickEar(private val prefs: PanelPrefs) {
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var engine: OfflineRecognizer? = null
    @Volatile private var loading = false
    @Volatile private var problem = ""

    /** [always] = the user chose "on this device", the speed does not matter then */
    fun usable(always: Boolean): Boolean = engine != null && (always || prefs.earMs in 1..FAST_MS)
    val isLoaded: Boolean get() = engine != null

    fun state(): String = when {
        problem.isNotBlank() -> problem
        loading -> "getting ready"
        engine == null -> ""
        !usable(prefs.ear == "device") -> slow(prefs.earMs)
        else -> "ready (${prefs.earMs} ms)"
    }

    fun load(dir: File, done: () -> Unit) {
        if (engine != null || loading || problem.isNotBlank()) return
        val key = dir.name + "/" + prefs.appBuild
        // a model that stopped the app twice is left alone until a new model or a new app version comes
        if (prefs.earTryKey == key && prefs.earTries == SLOW && prefs.ear != "device") { problem = slow(prefs.earMs); return }
        if (prefs.earTryKey == key && prefs.earTries in 2 until SLOW) { problem = "switched off after an error"; return }
        loading = true; problem = ""
        worker.execute {
            try {
                prefs.noteEarTry(key, if (prefs.earTryKey == key && prefs.earTries < SLOW) prefs.earTries + 1 else 1)
                val e = OfflineRecognizer(config = OfflineRecognizerConfig(modelConfig = OfflineModelConfig(
                    transducer = OfflineTransducerModelConfig(
                        encoder = File(dir, "encoder.int8.onnx").path, decoder = File(dir, "decoder.int8.onnx").path, joiner = File(dir, "joiner.int8.onnx").path),
                    tokens = File(dir, "tokens.txt").path, numThreads = 4, modelType = "nemo_transducer")))
                val sample = samples(File(dir, "test.wav").readBytes())
                decode(e, sample) // the first run is always slower
                val ms = (1..3).map { val t = SystemClock.elapsedRealtime(); val s = decode(e, sample); if (s.isBlank()) 99_999 else (SystemClock.elapsedRealtime() - t).toInt() }.sorted()[1]
                prefs.earMs = ms
                prefs.noteEarTry(key, 0)
                engine = e
                if (ms > FAST_MS && prefs.ear != "device") { engine = null; e.release(); prefs.noteEarTry(key, SLOW); problem = slow(ms) }
            } catch (t: Throwable) {
                problem = "not possible here: " + (t.message ?: t.javaClass.simpleName).take(60)
            }
            loading = false
            done()
        }
    }

    /** the settings were changed or a new model came: a model that was refused before may try again */
    fun again() { if (!loading) problem = "" }

    private fun slow(ms: Int) = "too slow on this device ($ms ms), Polaris does it"

    fun release() { worker.execute { engine?.release(); engine = null; problem = "" } }

    /** Calls [done] exactly once: the sentence and the time it took, or null after [maxMs] or an error. */
    fun hear(wav: ByteArray, done: (String?, Int) -> Unit) {
        worker.execute {
            val t = SystemClock.elapsedRealtime()
            val text = try { engine?.let { decode(it, samples(wav)) } } catch (_: Throwable) { null }
            done(text, (SystemClock.elapsedRealtime() - t).toInt())
        }
    }

    private fun decode(e: OfflineRecognizer, x: FloatArray): String {
        val s = e.createStream()
        try { s.acceptWaveform(x, 16000); e.decode(s); return e.getResult(s).text.trim() } finally { s.release() }
    }

    companion object {
        /** time for the sample of about four seconds */
        const val FAST_MS = 900
        private const val SLOW = 9

        /** 16 bit mono sound file with the usual 44 byte head */
        fun samples(wav: ByteArray): FloatArray {
            val n = ((wav.size - 44) / 2).coerceAtLeast(0)
            return FloatArray(n) { i -> ((wav[44 + 2 * i].toInt() and 0xFF) or (wav[45 + 2 * i].toInt() shl 8)) / 32768f }
        }
    }
}
