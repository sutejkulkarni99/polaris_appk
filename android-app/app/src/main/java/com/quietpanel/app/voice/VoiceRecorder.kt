package com.quietpanel.app.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Records one spoken request: 16 kHz mono 16-bit PCM, stops when the speaker pauses, max 15 s.
 * Since 4.4.1 (see EndOfSpeech) "silence" is measured against the room and against this speaker,
 * no longer with a fixed loudness limit, which cut off soft words. Returns a complete WAV file.
 * Reuses a fixed PCM chunk buffer to avoid GC churn (50 allocs/sec removed).
 */
class VoiceRecorder {

    @Volatile private var cancelled = false
    @Volatile private var activeRecord: AudioRecord? = null
    @Volatile private var thread: Thread? = null

    val isRunning: Boolean get() = thread?.isAlive == true

    @SuppressLint("MissingPermission")
    fun record(
        maxMs: Int = 15000,
        silenceMs: Int = 1200,
        noSpeechTimeoutMs: Int = 5000,
        onLevel: (Float) -> Unit = {},
        onDone: (wav: ByteArray?, error: String?) -> Unit
    ) {
        cancelled = false
        val t = Thread({
            val rate = 16000
            val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = try {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    rate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    max(minBuf, rate * 2)
                )
            } catch (_: Exception) {
                onDone(null, "Microphone unavailable")
                return@Thread
            }
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                onDone(null, "Microphone unavailable")
                return@Thread
            }
            activeRecord = rec
            val chunk = ShortArray(320) // 20 ms
            val chunkBytes = ByteArray(chunk.size * 2)
            val pcm = ByteArrayOutputStream(rate * 4)
            val ear = EndOfSpeech(silenceMs, noSpeechTimeoutMs)
            var elapsed = 0
            try {
                rec.startRecording()
                while (!cancelled && elapsed < maxMs) {
                    val n = rec.read(chunk, 0, chunk.size)
                    if (n <= 0) continue
                    elapsed += n * 1000 / rate
                    var sum = 0.0
                    var bp = 0
                    for (i in 0 until n) {
                        val s = chunk[i].toInt()
                        sum += (s * s).toDouble()
                        chunkBytes[bp++] = (s and 0xFF).toByte()
                        chunkBytes[bp++] = ((s ushr 8) and 0xFF).toByte()
                    }
                    pcm.write(chunkBytes, 0, bp)
                    val rms = sqrt(sum / n)
                    onLevel((rms / 3000.0).coerceIn(0.0, 1.0).toFloat())
                    if (ear.isDone(rms, elapsed)) break
                }
            } catch (_: Exception) {
                if (!cancelled) {
                    safeRelease(rec)
                    activeRecord = null
                    onDone(null, "Recording failed")
                    return@Thread
                }
            } finally {
                safeRelease(rec)
                if (activeRecord === rec) activeRecord = null
            }
            when {
                cancelled -> onDone(null, null)
                !ear.started -> onDone(null, "Didn't hear anything")
                else -> onDone(toWav(pcm.toByteArray(), rate), null)
            }
        }, "voice-recorder")
        thread = t
        t.start()
    }

    /** Non-blocking cancel: signals the recording thread and unblocks AudioRecord immediately. */
    fun cancel() {
        cancelled = true
        val rec = activeRecord
        if (rec != null) {
            try {
                rec.stop()
            } catch (_: Exception) {}
        }
        thread?.interrupt()
    }

    private fun safeRelease(rec: AudioRecord) {
        try { rec.stop() } catch (_: Exception) {}
        try { rec.release() } catch (_: Exception) {}
    }

    companion object {
        fun toWav(pcm: ByteArray, rate: Int): ByteArray {
            val b = ByteBuffer.allocate(44 + pcm.size).order(ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray())
            b.putInt(36 + pcm.size)
            b.put("WAVE".toByteArray())
            b.put("fmt ".toByteArray())
            b.putInt(16)
            b.putShort(1)
            b.putShort(1)
            b.putInt(rate)
            b.putInt(rate * 2)
            b.putShort(2)
            b.putShort(16)
            b.put("data".toByteArray())
            b.putInt(pcm.size)
            b.put(pcm)
            return b.array()
        }
    }
}
