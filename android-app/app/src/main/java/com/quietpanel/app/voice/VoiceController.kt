package com.quietpanel.app.voice

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.core.content.ContextCompat
import com.quietpanel.app.data.Announcement
import com.quietpanel.app.data.PanelPrefs
import com.quietpanel.app.data.PanelRepository
import com.quietpanel.app.databinding.ActivityMainBinding

/**
 * Voice flow: [wake word | mic tap | hand wave] -> record -> Polaris /api/panel/voice -> show + speak reply.
 * Owns the microphone: the wake-word engine is paused while recording/speaking and resumed afterwards.
 */
class VoiceController(
    private val activity: Activity,
    private val binding: ActivityMainBinding,
    private val prefs: PanelPrefs,
    private val repository: PanelRepository,
    private val onActivity: () -> Unit,
    private val onNeedPermission: () -> Unit
) {
    enum class State { IDLE, LISTENING, THINKING, SPEAKING }

    private val main = Handler(Looper.getMainLooper())
    private val recorder = VoiceRecorder()
    private val player = VoicePlayer(activity)
    private val wake = WakeWordEngine(activity, { prefs.wakeThreshold }) { main.post { startListening("wake") } }
    private val hideCard = Runnable { binding.voiceCard.visibility = View.GONE }
    private var resumed = false

    var state: State = State.IDLE
        private set

    val wakeAvailable: Boolean get() = WakeWordEngine.modelsPresent(activity)
    val wakeStatus: String
        get() = when {
            !wakeAvailable -> "models missing"
            wake.lastError != null -> wake.lastError ?: ""
            wake.isRunning -> "listening"
            else -> "off"
        }

    fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun onResume() {
        resumed = true
        updateMicButton()
        resumeWake()
    }

    fun onPause() {
        resumed = false
        wake.stop()
        recorder.cancel()
        player.stop()
        state = State.IDLE
    }

    fun onSettingsChanged() {
        updateMicButton()
        wake.stop()
        resumeWake()
    }

    fun updateMicButton() {
        val show = prefs.voiceEnabled && prefs.serverUrl.isNotBlank()
        binding.micButton.visibility = if (show) View.VISIBLE else View.GONE
        binding.micButton.alpha = if (wake.isRunning) 0.55f else 0.32f
    }

    private fun resumeWake() {
        if (!resumed || !prefs.voiceEnabled || !prefs.wakeWordEnabled || state != State.IDLE) return
        if (!hasMicPermission() || !wakeAvailable) return
        wake.start()
        main.postDelayed({ updateMicButton() }, 400)
    }

    /** source: "tap", "wave" or "wake" */
    fun startListening(source: String) {
        if (!prefs.voiceEnabled || prefs.serverUrl.isBlank()) return
        if (!hasMicPermission()) { onNeedPermission(); return }
        if (state == State.LISTENING || state == State.THINKING) return
        if (state == State.SPEAKING) player.stop()
        wake.stop()
        onActivity()
        binding.micButton.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        state = State.LISTENING
        showCard("Listening…", if (source == "wake") "Go ahead" else "Speak now", "")
        recorder.record(
            onLevel = { lvl -> main.post { binding.voiceDot.scaleX = 1f + lvl; binding.voiceDot.scaleY = 1f + lvl } },
            onDone = { wav, err -> main.post { onRecorded(wav, err) } }
        )
    }

    private fun onRecorded(wav: ByteArray?, err: String?) {
        binding.voiceDot.scaleX = 1f; binding.voiceDot.scaleY = 1f
        if (wav == null) {
            state = State.IDLE
            if (err != null) showCard("Voice", err, "", hideAfterMs = 2500) else hideNow()
            resumeWake()
            return
        }
        state = State.THINKING
        showCard("Thinking…", "", "")
        repository.sendVoiceAsync(wav) { res ->
            main.post {
                onActivity()
                if (res.error != null) {
                    state = State.IDLE
                    showCard("Voice offline", res.error, "", hideAfterMs = 4000)
                    resumeWake()
                    return@post
                }
                if (res.heard.isBlank()) {
                    state = State.IDLE
                    showCard("Voice", "Didn't catch that", "", hideAfterMs = 2500)
                    resumeWake()
                    return@post
                }
                val secs = if (res.totalMs > 0) String.format(java.util.Locale.US, " · %.1fs", res.totalMs / 1000f) else ""
                showCard("Polaris$secs", "“${res.heard}”", res.reply)
                speak(res.audioUrl, holdMs = 9000)
            }
        }
    }

    fun playAnnouncement(a: Announcement) {
        if (state != State.IDLE) return
        onActivity()
        showCard("Announcement", "", a.text)
        if (a.audioUrl != null && prefs.speakReplies) {
            wake.stop()
            speak(a.audioUrl, holdMs = 12000)
        } else {
            scheduleHide(12000)
        }
    }

    private fun speak(audioUrl: String?, holdMs: Long) {
        if (audioUrl == null || !prefs.speakReplies) {
            state = State.IDLE
            scheduleHide(holdMs)
            resumeWake()
            return
        }
        state = State.SPEAKING
        repository.downloadAudioAsync(audioUrl) { file ->
            main.post {
                if (file == null || state != State.SPEAKING) {
                    state = State.IDLE; scheduleHide(holdMs); resumeWake(); return@post
                }
                player.play(file) {
                    main.post {
                        if (state == State.SPEAKING) state = State.IDLE
                        scheduleHide(4000)
                        resumeWake()
                    }
                }
            }
        }
    }

    private fun showCard(title: String, heard: String, reply: String, hideAfterMs: Long = 0) {
        main.removeCallbacks(hideCard)
        binding.voiceStatus.text = title
        binding.voiceHeard.text = heard
        binding.voiceHeard.visibility = if (heard.isBlank()) View.GONE else View.VISIBLE
        binding.voiceReply.text = reply
        binding.voiceReply.visibility = if (reply.isBlank()) View.GONE else View.VISIBLE
        binding.voiceCard.visibility = View.VISIBLE
        if (hideAfterMs > 0) scheduleHide(hideAfterMs)
    }

    private fun scheduleHide(ms: Long) {
        main.removeCallbacks(hideCard)
        main.postDelayed(hideCard, ms)
    }

    private fun hideNow() {
        main.removeCallbacks(hideCard)
        binding.voiceCard.visibility = View.GONE
    }
}
