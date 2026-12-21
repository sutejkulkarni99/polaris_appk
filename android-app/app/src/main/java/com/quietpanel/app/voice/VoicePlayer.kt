package com.quietpanel.app.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import java.io.File

/** Plays a reply/announcement file asynchronously, ducking other audio while speaking. */
class VoicePlayer(context: Context) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val speechAttrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(speechAttrs)
        .build()
    private var player: MediaPlayer? = null

    fun play(file: File, onDone: () -> Unit) {
        stop()
        try {
            audioManager.requestAudioFocus(focusRequest)
            val mp = MediaPlayer()
            player = mp
            mp.setAudioAttributes(speechAttrs)
            mp.setDataSource(file.absolutePath)
            mp.setOnPreparedListener { prepared ->
                if (player === prepared) {
                    try {
                        prepared.start()
                    } catch (_: Exception) {
                        finish(onDone)
                    }
                } else {
                    try { prepared.release() } catch (_: Exception) {}
                }
            }
            mp.setOnCompletionListener { finish(onDone) }
            mp.setOnErrorListener { _, _, _ -> finish(onDone); true }
            mp.prepareAsync()
        } catch (_: Exception) {
            finish(onDone)
        }
    }

    private fun finish(onDone: () -> Unit) {
        val p = player
        player = null
        try { p?.release() } catch (_: Exception) {}
        audioManager.abandonAudioFocusRequest(focusRequest)
        onDone()
    }

    fun stop() {
        val p = player
        player = null
        if (p != null) {
            try { p.stop() } catch (_: Exception) {}
            try { p.release() } catch (_: Exception) {}
        }
        audioManager.abandonAudioFocusRequest(focusRequest)
    }

    val isPlaying: Boolean get() = player != null
}
