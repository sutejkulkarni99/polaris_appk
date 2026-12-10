package com.quietpanel.app.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import java.io.File

/** Plays a reply/announcement file, ducking other audio while speaking. */
class VoicePlayer(context: Context) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var player: MediaPlayer? = null

    @Suppress("DEPRECATION")
    fun play(file: File, onDone: () -> Unit) {
        stop()
        try {
            audioManager.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mp.setDataSource(file.absolutePath)
            mp.setOnCompletionListener { finish(onDone) }
            mp.setOnErrorListener { _, _, _ -> finish(onDone); true }
            mp.prepare()
            mp.start()
            player = mp
        } catch (_: Exception) {
            finish(onDone)
        }
    }

    @Suppress("DEPRECATION")
    private fun finish(onDone: () -> Unit) {
        try { player?.release() } catch (_: Exception) {}
        player = null
        audioManager.abandonAudioFocus(null)
        onDone()
    }

    @Suppress("DEPRECATION")
    fun stop() {
        try { player?.stop() } catch (_: Exception) {}
        try { player?.release() } catch (_: Exception) {}
        player = null
        audioManager.abandonAudioFocus(null)
    }

    val isPlaying: Boolean get() = player != null
}
