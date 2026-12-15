package com.quietpanel.gesturelab

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Synchronised play + stereo record at 48 kHz.
 * Recording starts first; playback starts after preRollMs. The frame index at which playback was
 * started is stored (playStartFrame); the server refines the real speaker→mic delay with the sync click.
 * recStartNs = elapsedRealtimeNanos (CLOCK_BOOTTIME, same clock as SensorEvent.timestamp) of record frame 0.
 */
class AudioIO {
    class Capture(
        val data: ShortArray, val channels: Int, val playStartFrame: Int, val recStartNs: Long,
        val timestampSource: String, val error: String?
    )

    @Volatile var cancelled = false

    companion object {
        val SOURCES: List<Pair<String, Int>> by lazy {
            val l = mutableListOf<Pair<String, Int>>()
            if (Build.VERSION.SDK_INT >= 24) l.add("UNPROCESSED" to MediaRecorder.AudioSource.UNPROCESSED)
            l.add("CAMCORDER" to MediaRecorder.AudioSource.CAMCORDER)
            l.add("MIC" to MediaRecorder.AudioSource.MIC)
            l.add("VOICE_RECOGNITION" to MediaRecorder.AudioSource.VOICE_RECOGNITION)
            l
        }

        fun sourceId(name: String): Int = SOURCES.firstOrNull { it.first == name }?.second ?: MediaRecorder.AudioSource.MIC
    }

    @SuppressLint("MissingPermission")
    fun playRecord(
        play: ShortArray?, source: Int, preRollMs: Int, tailMs: Int,
        onLevel: (Float, Float) -> Unit, onPlayStart: () -> Unit
    ): Capture {
        val fs = Dsp.FS
        val minBuf = AudioRecord.getMinBufferSize(fs, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) return Capture(ShortArray(0), 2, 0, 0, "-", "stereo 48 kHz recording not supported")
        val rec = try {
            AudioRecord(source, fs, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT, max(minBuf * 4, fs))
        } catch (e: Exception) {
            return Capture(ShortArray(0), 2, 0, 0, "-", "AudioRecord: ${e.message}")
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release(); return Capture(ShortArray(0), 2, 0, 0, "-", "source not available")
        }
        val channels = rec.channelCount
        val playFrames = play?.size ?: 0
        val totalFrames = fs * preRollMs / 1000 + playFrames + fs * tailMs / 1000
        val out = ShortArray(totalFrames * channels)
        var track: AudioTrack? = null
        var playThread: Thread? = null
        var playStartFrame = 0
        var recStartNs = 0L
        var tsSource = "estimate"
        var framesRead = 0
        try {
            rec.startRecording()
            val chunk = ShortArray(fs / 50 * channels)  // 20 ms
            var started = false
            while (framesRead < totalFrames && !cancelled) {
                val want = minOf(chunk.size, (totalFrames - framesRead) * channels)
                val n = rec.read(chunk, 0, want)
                if (n <= 0) { if (n < 0) break else continue }
                if (recStartNs == 0L) {
                    recStartNs = SystemClock.elapsedRealtimeNanos() - (n / channels).toLong() * 1_000_000_000L / fs
                    if (Build.VERSION.SDK_INT >= 24) {
                        val ts = AudioTimestamp()
                        if (rec.getTimestamp(ts, AudioTimestamp.TIMEBASE_BOOTTIME) == AudioRecord.SUCCESS) {
                            recStartNs = ts.nanoTime - ts.framePosition * 1_000_000_000L / fs
                            tsSource = "AudioTimestamp"
                        }
                    }
                }
                System.arraycopy(chunk, 0, out, framesRead * channels, n)
                framesRead += n / channels
                // level per channel
                var sl = 0.0; var sr = 0.0; var i = 0
                while (i + channels - 1 < n) {
                    val l = chunk[i] / 32768.0; sl += l * l
                    if (channels > 1) { val r = chunk[i + 1] / 32768.0; sr += r * r }
                    i += channels
                }
                val m = max(1, n / channels)
                onLevel(sqrt(sl / m).toFloat(), sqrt(sr / m).toFloat())
                if (!started && play != null && framesRead >= fs * preRollMs / 1000) {
                    started = true
                    playStartFrame = framesRead
                    track = makeTrack(play.size)
                    val t = track
                    if (t != null) {
                        t.play()
                        onPlayStart()
                        playThread = Thread {
                            var off = 0
                            while (off < play.size && !cancelled) {
                                val w = t.write(play, off, minOf(4800, play.size - off))
                                if (w <= 0) break
                                off += w
                            }
                        }.apply { priority = Thread.MAX_PRIORITY; start() }
                    }
                } else if (!started && play == null && framesRead >= fs * preRollMs / 1000) {
                    started = true; playStartFrame = framesRead; onPlayStart()
                }
            }
        } catch (e: Exception) {
            return Capture(out, channels, playStartFrame, recStartNs, tsSource, "record: ${e.message}")
        } finally {
            try { rec.stop() } catch (_: Exception) {}
            rec.release()
            try { playThread?.join(1500) } catch (_: Exception) {}
            try { track?.stop() } catch (_: Exception) {}
            try { track?.release() } catch (_: Exception) {}
        }
        val data = if (framesRead * channels < out.size) out.copyOf(framesRead * channels) else out
        return Capture(data, channels, playStartFrame, recStartNs, tsSource, if (cancelled) "cancelled" else null)
    }

    private fun makeTrack(frames: Int): AudioTrack? {
        return try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val fmt = AudioFormat.Builder()
                .setSampleRate(Dsp.FS)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
            val minB = AudioTrack.getMinBufferSize(Dsp.FS, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            AudioTrack(attrs, fmt, max(minB * 2, 9600 * 2), AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE)
        } catch (e: Exception) { null }
    }
}
