package com.quietpanel.app.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max

/**
 * On-device wake word using openWakeWord's TFLite models (no audio leaves the device until it fires):
 *   16 kHz audio, 80 ms chunks -> melspectrogram model -> embedding model (76 mel frames)
 *   -> wake-word model (last N embeddings) -> score 0..1.
 * Models are bundled in assets/oww/ (melspectrogram.tflite, embedding_model.tflite, wakeword.tflite).
 */
class WakeWordEngine(
    private val context: Context,
    private val threshold: () -> Float,
    private val onWake: () -> Unit
) {
    companion object {
        private const val RATE = 16000
        private const val CHUNK = 1280          // 80 ms
        private const val CONTEXT = 480         // 3 x 160 hop of extra audio context for the mel model
        private const val MEL_BINS = 32
        private const val EMB_WINDOW = 76
        private const val WARMUP_CHUNKS = 30    // ~2.4 s before scores are trusted
        private const val COOLDOWN_MS = 2500L

        fun modelsPresent(ctx: Context): Boolean = try {
            val names = ctx.assets.list("oww")?.toSet() ?: emptySet()
            names.containsAll(listOf("melspectrogram.tflite", "embedding_model.tflite", "wakeword.tflite"))
        } catch (_: Exception) { false }
    }

    @Volatile private var running = false
    private var thread: Thread? = null
    @Volatile var lastScore: Float = 0f
        private set
    @Volatile var lastError: String? = null
        private set

    val isRunning: Boolean get() = running

    @SuppressLint("MissingPermission")
    fun start() {
        if (running) return
        if (!modelsPresent(context)) { lastError = "Wake word models missing"; return }
        running = true
        thread = Thread({ loop() }, "wake-word").apply { start() }
    }

    fun stop() {
        running = false
        thread?.join(800)
        thread = null
    }

    private fun load(name: String): Interpreter {
        val bytes = context.assets.open("oww/$name").use { it.readBytes() }
        val bb = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        bb.put(bytes); bb.rewind()
        return Interpreter(bb, Interpreter.Options().setNumThreads(1))
    }

    private fun directFloats(n: Int): ByteBuffer = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder())

    @SuppressLint("MissingPermission")
    private fun loop() {
        var mel: Interpreter? = null
        var emb: Interpreter? = null
        var ww: Interpreter? = null
        var rec: AudioRecord? = null
        try {
            val melM = load("melspectrogram.tflite"); mel = melM
            val embM = load("embedding_model.tflite"); emb = embM
            val wwM = load("wakeword.tflite"); ww = wwM

            val melIn = CONTEXT + CHUNK
            melM.resizeInput(0, intArrayOf(1, melIn))
            melM.allocateTensors()
            val melOutN = melM.getOutputTensor(0).numElements()
            val embInN = embM.getInputTensor(0).numElements()      // 1*76*32*1
            val embOutN = embM.getOutputTensor(0).numElements()    // 96
            val wwShape = wwM.getInputTensor(0).shape()             // [1, N, 96]
            val nFeat = if (wwShape.size >= 2) wwShape[1] else 16
            val wwInN = wwM.getInputTensor(0).numElements()
            val wwOutN = wwM.getOutputTensor(0).numElements()

            val melInBuf = directFloats(melIn); val melOutBuf = directFloats(melOutN)
            val embInBuf = directFloats(embInN); val embOutBuf = directFloats(embOutN)
            val wwInBuf = directFloats(wwInN); val wwOutBuf = directFloats(wwOutN)

            val melFrames = ArrayDeque<FloatArray>()
            repeat(EMB_WINDOW) { melFrames.addLast(FloatArray(MEL_BINS) { 1f }) }
            val feats = ArrayDeque<FloatArray>()
            repeat(nFeat) { feats.addLast(FloatArray(embOutN)) }

            val audio = FloatArray(melIn)           // [context | chunk]
            val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val r = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, max(minBuf, CHUNK * 4))
            rec = r
            if (r.state != AudioRecord.STATE_INITIALIZED) { lastError = "Microphone unavailable"; return }
            r.startRecording()

            val shorts = ShortArray(CHUNK)
            var filled = 0
            var chunks = 0
            var lastWake = 0L
            lastError = null

            while (running) {
                val n = r.read(shorts, filled, CHUNK - filled)
                if (n <= 0) continue
                filled += n
                if (filled < CHUNK) continue
                filled = 0
                chunks++

                // shift context, append new chunk (raw int16 values as float, as openWakeWord expects)
                System.arraycopy(audio, CHUNK, audio, 0, CONTEXT)
                for (i in 0 until CHUNK) audio[CONTEXT + i] = shorts[i].toFloat()

                melInBuf.rewind(); for (v in audio) melInBuf.putFloat(v); melInBuf.rewind()
                melOutBuf.rewind()
                melM.run(melInBuf, melOutBuf)
                melOutBuf.rewind()
                val frames = melOutN / MEL_BINS
                for (f in 0 until frames) {
                    val fr = FloatArray(MEL_BINS) { melOutBuf.float / 10f + 2f }
                    melFrames.addLast(fr)
                }
                while (melFrames.size > EMB_WINDOW) melFrames.removeFirst()

                embInBuf.rewind()
                for (fr in melFrames) for (v in fr) embInBuf.putFloat(v)
                embInBuf.rewind(); embOutBuf.rewind()
                embM.run(embInBuf, embOutBuf)
                embOutBuf.rewind()
                feats.addLast(FloatArray(embOutN) { embOutBuf.float })
                while (feats.size > nFeat) feats.removeFirst()

                if (chunks < WARMUP_CHUNKS) continue
                wwInBuf.rewind()
                for (fe in feats) for (v in fe) wwInBuf.putFloat(v)
                wwInBuf.rewind(); wwOutBuf.rewind()
                wwM.run(wwInBuf, wwOutBuf)
                wwOutBuf.rewind()
                val score = wwOutBuf.float
                lastScore = score
                val now = System.currentTimeMillis()
                if (score >= threshold() && now - lastWake > COOLDOWN_MS) {
                    lastWake = now
                    running = false
                    try { r.stop() } catch (_: Exception) {}
                    r.release(); rec = null
                    onWake()
                    break
                }
            }
        } catch (e: Throwable) {
            lastError = "Wake word error: ${e.javaClass.simpleName}"
            running = false
        } finally {
            try { rec?.stop() } catch (_: Exception) {}
            try { rec?.release() } catch (_: Exception) {}
            mel?.close(); emb?.close(); ww?.close()
        }
    }
}
