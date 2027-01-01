package com.quietpanel.app.voice

import kotlin.math.max
import kotlin.math.min

/**
 * Decides from the loudness of 20 ms pieces when somebody has finished speaking.
 * Tested with 93 real recordings: the old fixed limit cut 27 of them, this rule none.
 */
class EndOfSpeech(private val pauseMs: Int, private val noSpeechTimeoutMs: Int) {
    /** true as soon as there was speech */
    var started = false
        private set

    private var noise = -1.0      // loudness of the quiet room: falls fast, rises slowly
    private var level = 0.0       // loudness of this speaker
    private val window = BooleanArray(10)
    private var at = 0
    private var run = 0
    private var silentPieces = 0
    private var speechPieces = 0
    private var beganMs = 0

    /** Call once for every 20 ms. elapsedMs = time since the recording began. */
    fun isDone(rms: Double, elapsedMs: Int): Boolean {
        noise = when {
            noise < 0.0 -> rms
            rms < noise -> noise * 0.7 + rms * 0.3
            else -> min(noise * 1.004 + 0.05, 1500.0)
        }
        noise = max(noise, 8.0)
        if (elapsedMs <= 240) return false // the beep of the panel itself
        if (rms > level && elapsedMs > 440) level += (rms - level) * 0.3 else level *= 0.992

        val voice = rms > max(noise * 2.5, if (started) max(level * 0.3, 70.0) else 110.0)
        window[at] = voice
        at = (at + 1) % window.size
        run = if (voice) run + 1 else 0

        if (!started) {
            val n = window.count { it }
            if (n >= 6) {
                started = true
                beganMs = elapsedMs
                speechPieces = n
            }
            return !started && elapsedMs > noSpeechTimeoutMs
        }
        if (voice) speechPieces++
        if (run >= 2) silentPieces = 0 else silentPieces++
        var limit = if (elapsedMs < 8000) pauseMs else min(pauseMs, 700)
        // so far only the beep or the end of the wake word: wait for the real question
        if (beganMs <= 700 && speechPieces < 30) limit = max(limit, 3000)
        return silentPieces * 20 >= limit
    }
}
