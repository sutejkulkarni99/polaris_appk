package com.quietpanel.app.voice

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.Announcement
import com.quietpanel.app.data.PanelPrefs
import com.quietpanel.app.data.PanelRepository
import com.quietpanel.app.data.VoiceResult
import com.quietpanel.app.databinding.ActivityMainBinding
import com.quietpanel.app.ui.AvatarArt
import com.quietpanel.app.ui.VoiceHaloView
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Voice flow (v2.2):
 *   ["Polaris" (Vosk, on device) | mic tap] -> record -> Polaris /api/panel/voice
 *   -> run device actions (timers, alarms, reminders, show departures) -> show + speak reply -> optional follow-up.
 * Timers/alarms/reminders run here (TimeKeeper) and ring until stopped by tap or saying "stop" / "snooze".
 * Saying "Polaris" while a reply is playing interrupts it (barge-in).
 */
class VoiceController(
    private val activity: Activity,
    private val binding: ActivityMainBinding,
    private val prefs: PanelPrefs,
    private val repository: PanelRepository,
    private val onActivity: () -> Unit,
    private val onNeedPermission: () -> Unit,
    private val onShowTransit: (arrivals: Boolean, stop: String) -> Unit,
    private val isPolarisOnline: () -> Boolean = { true },
    private val onRingingChanged: (Boolean) -> Unit = {},
    private val onShowShopping: () -> Unit = {},
    private val onLeaving: (Int) -> Unit = {},
    private val onLeavingCancel: () -> Unit = {},
    private val onSlideshow: (on: Boolean, minutes: Int?) -> Unit = { _, _ -> },
    private val onBack: (screen: String) -> Unit = {},
    private val onVoiceUiActiveChanged: (Boolean) -> Unit = {},
    private val isAway: () -> Boolean = { false }
) {
    enum class State { IDLE, LISTENING, THINKING, SPEAKING, RINGING }

    private val main = Handler(Looper.getMainLooper())
    private val recorder = VoiceRecorder()
    private val player = VoicePlayer(activity)
    val keeper = TimeKeeper(activity, prefs)
    private val audio = activity.getSystemService(android.content.Context.AUDIO_SERVICE) as AudioManager
    /** true while a phone / VoIP call uses the audio (then the panel never listens) */
    private val inCall: Boolean get() = try { audio.mode == AudioManager.MODE_IN_CALL || audio.mode == AudioManager.MODE_IN_COMMUNICATION || audio.mode == AudioManager.MODE_RINGTONE } catch (_: Exception) { false }
    private var wasInCall = false
    private val vosk = VoskEngine(
        context = activity,
        sensitivityProvider = { prefs.wakeSensitivity },
        minConf = { prefs.wakeThreshold },
        onWake = { main.post { onWakeWord() } },
        onCommand = { w -> main.post { onCommandWord(w) } },
        onWakeDetail = { meta, wav ->
            val sendWav = if (prefs.isDev || prefs.shareWakeAudio) wav else null
            if (meta.optString("event") == "near_miss") {
                repository.postWakeEventAsync(meta, sendWav)
            } else {
                main.removeCallbacks(flushWake)
                pendingWake = meta to sendWav
                main.postDelayed(flushWake, 12_000L)
            }
        },
        shouldCaptureAudio = { prefs.isDev || prefs.shareWakeAudio },
        onWakeMaybe = { meta, wav -> checkWake(meta, wav) },
        onWakeHint = { hintWake() }
    )
    private val local = LocalSpeech(activity) { prefs.language }
    private var localSttBroken = false
    private val ear = QuickEar(prefs)
    /** simple English sentences are understood on this device */
    private val earOn: Boolean get() = prefs.ear != "server" && prefs.language != "de" && ear.usable(prefs.ear == "device")
    private var quickTopic = ""
    private var quickAtMs = 0L
    private var quickLevel = 0
    private var turnNo = 0
    private var modelsAtMs = -60_000L
    val earStatus: String get() = when {
        prefs.ear == "server" -> ""
        prefs.language == "de" -> "English only, Polaris does it"
        else -> ear.state().ifBlank { repository.packages.progress }
    }

    /** Gets the speech models from Polaris if this device needs them, and loads what is there. */
    fun syncModels(now: Boolean = false) {
        val t = SystemClock.elapsedRealtime()
        if (!now && t - modelsAtMs < 15_000L) return
        modelsAtMs = t
        if (now) ear.again()
        val want = HashSet<String>()
        if (prefs.voiceEnabled && prefs.wakeWordEnabled && !VoskEngine.modelBundled(activity)) want.add("wake")
        val wantEar = prefs.voiceEnabled && prefs.ear != "server" && prefs.language != "de"
        if (wantEar) want.add("ear")
        if (wantEar) repository.packages.folder("ear")?.let { d -> if (!ear.isLoaded && resumed) ear.load(d) { main.post { if (earOn) local.initTts() } } }
        else if (ear.isLoaded) ear.release()
        repository.packages.sync(want, now) { kind -> main.post { if (kind == "wake") syncWake() else syncModels(now = true) } }
    }

    private val useLocalStt: Boolean get() = prefs.profile == "local" && !earOn && !localSttBroken && local.sttAvailable
    private val useLocalTts: Boolean get() = prefs.profile == "local" && local.ttsReady
    private val hideCard = Runnable {
        if (state != State.RINGING) {
            binding.voiceCard.visibility = View.GONE
            notifyVoiceUiActive()
        }
    }
    private var pendingAfterReply: (() -> Unit)? = null
    private val refreshMicRunnable = Runnable { updateMicButton() }
    private var pendingWake: Pair<JSONObject, ByteArray?>? = null
    private val flushWake = Runnable { sendPendingWake("no_speech", "") }
    private var wakeDownSinceMs = 0L
    var wakeRestarts: Int = 0
    val wakeRunning: Boolean get() = vosk.isRunning
    val currentMicRms: Float get() = vosk.currentRms
    val isSharingWakeAudio: Boolean get() = prefs.isDev || prefs.shareWakeAudio
    private var resumed = false
    private var nightMode = false
    private var blackoutMode = false
    private var lastSleepMute: Boolean? = null
    /** how the running question started: wake, tap, wave or followup (sent to Polaris) */
    private var listenSource = ""
    private var talkLevel = 0
    private var talkMax = 0
    private var wakeChecking = false

    var state: State = State.IDLE
        private set

    init {
        binding.btnTalkNew.setOnClickListener { askTextQuestion("new question") }
        binding.voiceAvatar.setAvatar(prefs.avatar)
        binding.voiceAvatar.setSize(prefs.avatarSize)
        // upright phone: the figure stands on top of the card, not in front of the text
        binding.voiceCard.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placeFigure() }
    }

    private fun placeFigure() {
        val r = binding.root
        val onCard = r.height > r.width && binding.voiceCard.visibility == View.VISIBLE
        binding.voiceAvatar.setFloor(if (onCard) (r.height - binding.voiceCard.top).toFloat().coerceIn(0f, r.height * .6f) else 0f)
    }

    private var nextVisitMs = 0L
    /** Now and then the figure looks out of its corner, only when nothing else is going on. */
    private fun maybeVisit() {
        val now = System.currentTimeMillis()
        if (nextVisitMs == 0L) { nextVisitMs = now + 120_000L; return }
        if (now < nextVisitMs) return
        nextVisitMs = now + 240_000L + (Math.random() * 360_000).toLong()
        if (!prefs.avatarVisits || !prefs.voiceEnabled || !resumed || inCall) return
        if (nightMode || blackoutMode || prefs.isInSleepWindow() || isAway()) return
        if (state != State.IDLE || binding.voiceCard.visibility == View.VISIBLE) return
        if (binding.slideshowOverlay.visibility == View.VISIBLE) return
        binding.voiceAvatar.visit(9_000L)
    }

    /** The figure follows the state of the voice. What happens while idle is decided by the card (notifyVoiceUiActive). */
    private fun syncAvatar(before: State, next: State) {
        val v = binding.voiceAvatar
        when (next) {
            State.LISTENING -> if (listenSource == "followup") v.show(AvatarArt.Pose.LISTEN) else v.show(AvatarArt.Pose.HELLO, 650L, AvatarArt.Pose.LISTEN)
            State.THINKING -> v.show(AvatarArt.Pose.THINK)
            State.SPEAKING -> v.show(AvatarArt.Pose.SPEAK)
            State.RINGING -> v.show(AvatarArt.Pose.EXCITED)
            State.IDLE -> if (v.isShowing) {
                if (before == State.SPEAKING) v.show(AvatarArt.Pose.HAPPY, 1500L, AvatarArt.Pose.IDLE) else v.show(AvatarArt.Pose.IDLE)
            }
        }
        if (next != State.LISTENING) v.setMic(0f)
    }

    /** With a figure the card starts on the left in landscape, so that the corner stays free. */
    private fun layoutCard() {
        val w = binding.root.width
        val side = binding.voiceAvatar.isShowing && w > binding.root.height
        val lp = binding.voiceCard.layoutParams as? FrameLayout.LayoutParams ?: return
        val g = Gravity.BOTTOM or (if (side) Gravity.START else Gravity.CENTER_HORIZONTAL)
        if (lp.gravity != g) { lp.gravity = g; binding.voiceCard.layoutParams = lp }
        val max = if (side) (w * (if (prefs.avatarSize == "xl") 0.46f else 0.6f)).toInt() else Int.MAX_VALUE
        binding.voiceHeard.maxWidth = max
        binding.voiceReply.maxWidth = max
    }

    /** Dots: how far the running conversation is. */
    private fun showTalk() {
        if (talkMax <= 1 || talkLevel <= 0) { binding.voiceTalkRow.visibility = View.GONE; return }
        val d = activity.resources.displayMetrics.density
        val dots = binding.voiceDots
        dots.removeAllViews()
        for (i in 1..talkMax) {
            val dot = View(activity)
            dot.setBackgroundResource(R.drawable.bg_voice_dot)
            dot.alpha = if (i <= talkLevel) 1f else 0.22f
            val lp = android.widget.LinearLayout.LayoutParams((8 * d).toInt(), (8 * d).toInt())
            lp.marginEnd = (7 * d).toInt()
            dots.addView(dot, lp)
        }
        dots.contentDescription = activity.getString(R.string.talk_dots, talkLevel, talkMax)
        binding.voiceTalkRow.visibility = View.VISIBLE
    }

    /** Somebody probably calls Polaris and is still talking: the figure already listens. It leaves again if the check says no. */
    private fun hintWake() {
        if (!resumed || state != State.IDLE) return
        binding.voiceAvatar.show(AvatarArt.Pose.LISTEN)
        main.postDelayed({ if (state == State.IDLE && !wakeChecking) notifyVoiceUiActive() }, 9_000L)
    }

    /** The panel was not sure about the wake word: Polaris listens to the short clip once more. */
    private fun checkWake(meta: JSONObject, wav: ByteArray) {
        if (wakeChecking || (state != State.IDLE && state != State.SPEAKING)) return
        wakeChecking = true
        repository.checkWakeAsync(meta, wav, isSharingWakeAudio) { res ->
            main.post {
                wakeChecking = false
                if (res == null || !res.wake || !resumed || inCall) { notifyVoiceUiActive(); return@post } // hides the figure again
                if (state != State.IDLE && state != State.SPEAKING) return@post
                if (res.rest.length < 3) { onWakeWord(); return@post }
                // name and question came in one breath
                chirp()
                listenSource = "wake"
                askTextQuestion(res.rest, "wake")
            }
        }
    }

    private fun updateState(next: State) {
        val before = state
        state = next
        syncAvatar(before, next)
        if (next != State.LISTENING) {
            binding.voiceHeard.setOnClickListener(null)
            binding.voiceHeard.isClickable = false
        }
        vosk.setRinging(next == State.RINGING)
        binding.voiceHalo.setMode(
            when (next) {
                State.LISTENING -> VoiceHaloView.Mode.LISTENING
                State.THINKING -> VoiceHaloView.Mode.THINKING
                State.RINGING -> VoiceHaloView.Mode.RINGING
                State.IDLE, State.SPEAKING -> VoiceHaloView.Mode.OFF
            }
        )
        notifyVoiceUiActive()
    }

    private fun notifyVoiceUiActive() {
        val active = state != State.IDLE || binding.voiceCard.visibility == View.VISIBLE
        placeFigure()
        if (!active) binding.voiceAvatar.hide()
        onVoiceUiActiveChanged(active)
    }

    fun notice(title: String, text: String, holdMs: Long = 3500L) {
        if (state == State.IDLE) showCard(title, "", text, hideAfterMs = holdMs)
    }

    val wakeStatus: String get() = if (!VoskEngine.modelBundled(activity)) "model missing" else vosk.status
    val localStatus: String get() = when {
        prefs.profile != "local" -> "Polaris does speech"
        localSttBroken -> "local recognizer failed, using Polaris"
        !local.sttAvailable -> "no recognizer on this phone, using Polaris"
        else -> "on device" + if (local.ttsReady) " · voice ready" else ""
    }

    fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    // ---------------- lifecycle ----------------
    fun onResume() {
        resumed = true
        if (prefs.profile == "local") local.initTts()
        updateMicButton()
        syncWake()
        tick()
    }

    fun onPause() {
        resumed = false
        vosk.stop()
        recorder.cancel()
        local.cancelListen()
        stopVoiceOut()
        if (state == State.RINGING) stopRinging(silent = true)
        updateState(State.IDLE)
    }

    fun onSettingsChanged() {
        if (!prefs.voiceEnabled && state == State.LISTENING) {
            recorder.cancel()
            local.cancelListen()
            updateState(State.IDLE)
            hideNow()
        }
        localSttBroken = false
        local.syncLanguage()
        if (prefs.profile == "local") local.initTts()
        vosk.reloadSensitivity()
        binding.voiceAvatar.setAvatar(prefs.avatar)
        binding.voiceAvatar.setSize(prefs.avatarSize)
        syncModels(now = true)
        updateMicButton()
        vosk.stop()
        syncWake()
    }

    fun reloadSensitivity() {
        vosk.reloadSensitivity()
        vosk.stop()
        syncWake()
    }

    fun setNightMode(night: Boolean, blackout: Boolean) {
        nightMode = night
        blackoutMode = blackout
        binding.voiceAvatar.setNight(night)
        updateMicButton()
    }

    fun updateMicButton() {
        val show = prefs.voiceEnabled && prefs.serverUrl.isNotBlank()
        binding.micButton.visibility = if (show) View.VISIBLE else View.GONE
        binding.micButton.alpha = when {
            blackoutMode -> 0f
            nightMode -> 0.08f
            vosk.isRunning -> 0.28f
            else -> 0.18f
        }
    }

    private fun wantWake(): Boolean =
        resumed && !inCall && prefs.voiceEnabled && hasMicPermission() && VoskEngine.modelBundled(activity) &&
            (prefs.wakeWordEnabled || state == State.RINGING) &&
            !(prefs.voiceMuteInSleep && prefs.isInSleepWindow() && state != State.RINGING && !isAway()) &&
            state != State.LISTENING

    /** Keep the keyword spotter running whenever the mic is not used by the recorder. */
    private fun syncWake() {
        if (wantWake()) vosk.start() else vosk.stop()
        main.removeCallbacks(refreshMicRunnable)
        main.postDelayed(refreshMicRunnable, 500)
    }

    fun testChime() = chirp()

    // ---------------- 1 s tick from MainActivity ----------------
    fun tick() {
        val sm = prefs.voiceMuteInSleep && prefs.isInSleepWindow() && !isAway()
        if (sm != lastSleepMute) {
            lastSleepMute = sm
            syncWake()
        }
        val call = inCall
        if (call != wasInCall) {
            wasInCall = call
            if (call) { if (state == State.LISTENING) { recorder.cancel(); local.cancelListen(); updateState(State.IDLE); hideNow() }; vosk.stop() } else syncWake()
        }
        val want = wantWake()
        if (want && state == State.IDLE && !vosk.isRunning) {
            val now = System.currentTimeMillis()
            if (wakeDownSinceMs == 0L) wakeDownSinceMs = now
            else if (now - wakeDownSinceMs > 20_000L) {
                vosk.stop()
                vosk.start()
                wakeDownSinceMs = 0L
                wakeRestarts++
            }
        } else {
            wakeDownSinceMs = 0L
        }
        val due = keeper.takeDue()
        if (due.isNotEmpty()) ring(due)
        maybeVisit()
        syncModels()
        val b = keeper.badgeText()
        if (b == null) binding.timerBadge.visibility = View.GONE
        else { binding.timerBadge.text = b; binding.timerBadge.visibility = View.VISIBLE }
    }

    // ---------------- inputs ----------------
    private fun onWakeWord() {
        when (state) {
            State.RINGING -> { stopRinging(); startListening("wake") }
            State.SPEAKING -> { stopVoiceOut(); updateState(State.IDLE); startListening("wake") }
            State.IDLE -> startListening("wake")
            else -> {}
        }
    }

    private fun onCommandWord(w: String) {
        when (state) {
            State.RINGING -> if (w == "snooze") snoozeRinging() else stopRinging()
            State.SPEAKING -> {} // only "Polaris" interrupts speech (its own voice could say "stop")
            else -> {}
        }
    }

    fun onCardTap() {
        when (state) {
            State.RINGING -> stopRinging()
            State.SPEAKING -> { stopVoiceOut(); updateState(State.IDLE); hideNow(); syncWake() }
            else -> hideNow()
        }
    }

    fun onBadgeTap() {
        if (state == State.RINGING) { stopRinging(); return }
        val txt = keeper.queryText("")
        showCard("Timers", "", txt + "\nLong-press to cancel all timers.", hideAfterMs = 6000)
    }

    fun onBadgeLongPress() {
        val n = keeper.cancelTimers("")
        showCard("Timers", "", if (n > 0) "Cancelled $n timer${if (n > 1) "s" else ""}." else "No timers.", hideAfterMs = 3000)
        tick()
    }

    /** source: "tap", "wave", "Wave wake", "wake", "Hey Polaris", or "followup" */
    fun startListening(source: String) {
        if (!prefs.voiceEnabled || prefs.serverUrl.isBlank()) return
        if (!hasMicPermission()) { onNeedPermission(); return }
        if (state == State.RINGING) { stopRinging(); return }
        if (inCall) { showCard("Voice", "Paused during a call", "", hideAfterMs = 2000); return }
        if (state == State.LISTENING || state == State.THINKING) return
        if (state == State.SPEAKING) stopVoiceOut()
        vosk.stop()
        onActivity()
        val followUp = source.equals("followup", true)
        if (!followUp) binding.micButton.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        if (source.equals("wake", true) || source.equals("Hey Polaris", true)) chirp()
        listenSource = when {
            followUp -> "followup"
            source.equals("wake", true) || source.equals("Hey Polaris", true) -> "wake"
            source.equals("wave", true) || source.equals("Wave wake", true) -> "wave"
            else -> "tap"
        }
        if (!followUp) { talkLevel = 0; talkMax = 0 }
        repository.lampWifi.prepare()
        updateState(State.LISTENING)
        val attribution = when {
            followUp -> "Follow-up"
            source.equals("wake", true) || source.equals("Hey Polaris", true) -> "Hey Polaris"
            source.equals("wave", true) || source.equals("Wave wake", true) -> "Wave"
            source.equals("tap", true) -> "Tap"
            else -> source.ifBlank { "Tap" }
        }
        val subtitle = when {
            followUp -> ""
            attribution == "Hey Polaris" || attribution == "Wave" -> "Go ahead"
            else -> "Speak now"
        }
        showCard("Listening · $attribution", subtitle, "")
        if (followUp) showTalk()
        if (state == State.LISTENING && (source.equals("wake", true) || source.equals("Hey Polaris", true))) {
            binding.voiceHeard.text = "Tap here if I woke up by mistake"
            binding.voiceHeard.visibility = View.VISIBLE
            binding.voiceHeard.setOnClickListener {
                recorder.cancel()
                local.cancelListen()
                sendPendingWake("user_cancel", "")
                updateState(State.IDLE)
                hideNow()
                vosk.suppressWakeFor(3000L)
                syncWake()
            }
        }
        main.postDelayed({
            if (state != State.LISTENING) return@postDelayed
            if (useLocalStt) {
                local.listen(
                    partial = { t -> if (state == State.LISTENING) { binding.voiceHeard.text = "“$t”"; binding.voiceHeard.visibility = View.VISIBLE } },
                    level = { lvl ->
                        binding.voiceDot.scaleX = 1f + lvl
                        binding.voiceDot.scaleY = 1f + lvl
                        binding.voiceHalo.setLevel(lvl)
                        binding.voiceAvatar.setMic(lvl)
                    },
                    done = { text, err, fatal -> onLocalHeard(text, err, fatal, followUp, source) }
                )
                return@postDelayed
            }
            recorder.record(
                silenceMs = prefs.listenPauseMs,
                noSpeechTimeoutMs = if (followUp) 4000 else 5000,
                onLevel = { lvl ->
                    main.post {
                        binding.voiceDot.scaleX = 1f + lvl
                        binding.voiceDot.scaleY = 1f + lvl
                        binding.voiceHalo.setLevel(lvl)
                        binding.voiceAvatar.setMic(lvl)
                    }
                },
                onDone = { wav, err -> main.post { onRecorded(wav, err, followUp) } }
            )
        }, if (source == "wake") 180L else 60L)
    }

    private fun chirp() {
        try {
            val tg = ToneGenerator(AudioManager.STREAM_MUSIC, 45)
            tg.startTone(ToneGenerator.TONE_PROP_ACK, 120)
            main.postDelayed({ try { tg.release() } catch (_: Exception) {} }, 400)
        } catch (_: Exception) {}
    }

    private fun sendPendingWake(outcome: String, heard: String) {
        main.removeCallbacks(flushWake)
        val (meta, wav) = pendingWake ?: return
        pendingWake = null
        meta.put("outcome", outcome)
        if (heard.isNotBlank()) meta.put("heard", heard.take(200))
        repository.postWakeEventAsync(meta, wav)
    }

    private fun onLocalHeard(text: String?, err: String?, fatal: Boolean, followUp: Boolean, source: String) {
        binding.voiceDot.scaleX = 1f; binding.voiceDot.scaleY = 1f
        if (state != State.LISTENING) return
        if (text == null) {
            sendPendingWake("no_speech", "")
            vosk.suppressWakeFor(1200L)
            updateState(State.IDLE)
            if (fatal) {
                // local recognition does not work on this phone (no offline pack / no engine): use Polaris from now on
                localSttBroken = true
                showCard("Voice", "Local recognizer unavailable — using Polaris", "", hideAfterMs = 2500)
                main.postDelayed({ if (state == State.IDLE) startListening(source) }, 600)
                return
            }
            if (err != null && !followUp) showCard("Voice", err, "", hideAfterMs = 2500) else hideNow()
            syncWake()
            return
        }
        if (!isPolarisOnline()) {
            val off = OfflineRules.handle(text, prefs.language)
            if (off != null) {
                val localReply = runActions(off.second) ?: off.first
                showCard("Polaris offline · on panel", "“$text”", localReply)
                updateState(State.IDLE)
                if (useLocalTts) {
                    speakLocal(localReply, 6000)
                } else {
                    scheduleHide(6000)
                    syncWake()
                }
                return
            }
        }
        lastHeardLocal = text
        updateState(State.THINKING)
        showCard("Thinking…", "“$text”", "")
        if (followUp) showTalk()
        syncWake()
        repository.sendTextAsync(text, speak = !useLocalTts, sttSrc = "phone", src = listenSource) { res -> main.post { onResult(res) } }
    }

    private var lastHeardLocal: String = ""

    /** Stop any spoken output (server audio or on-device voice). */
    private fun stopVoiceOut() {
        vosk.suppressWakeFor(1200L)
        player.stop()
        local.stopSpeaking()
    }

    private fun onRecorded(wav: ByteArray?, err: String?, followUp: Boolean) {
        binding.voiceDot.scaleX = 1f; binding.voiceDot.scaleY = 1f
        if (state != State.LISTENING) return // cancelled by a timer, a tap or a new question
        if (wav == null) {
            sendPendingWake("no_speech", "")
            vosk.suppressWakeFor(1200L)
            updateState(State.IDLE)
            if (err != null && !followUp) showCard("Voice", err, "", hideAfterMs = 2500) else hideNow()
            syncWake()
            return
        }
        updateState(State.THINKING)
        showCard("Thinking…", "", "")
        if (followUp) showTalk()
        syncWake()
        val src = listenSource
        fun polaris() = repository.sendVoiceAsync(wav, src) { res -> main.post { onResult(res) } }
        if (!earOn) { polaris(); return }
        // first this device: simple sentences are answered at once, everything else goes to Polaris
        val turn = ++turnNo
        var decided = false
        fun decide(text: String?, ms: Int) {
            if (decided || turn != turnNo) return
            decided = true
            if (state != State.THINKING) return
            val topic = if (followUp && SystemClock.elapsedRealtime() - quickAtMs < 60_000L) quickTopic else ""
            val a = if (text.isNullOrBlank()) null else QuickRules.handle(text, topic, keeper.timerCount(), online = isPolarisOnline())
            if (a != null) { onQuick(text.orEmpty(), a, ms, src, wav); return }
            quickTopic = ""
            if (!isPolarisOnline()) lastHeardLocal = text.orEmpty()
            polaris()
        }
        main.postDelayed({ decide(null, 0) }, 1500L)
        ear.hear(wav) { text, ms -> main.post { decide(text, ms) } }
    }

    /** The panel answers by itself. Polaris gets the result in the background. */
    private fun onQuick(heard: String, a: QuickRules.Answer, ms: Int, src: String, wav: ByteArray?) {
        sendPendingWake("spoke", heard)
        lastHeardLocal = ""
        val own: String? = when (val op = a.op) {
            is QuickRules.Op.TimerAdd -> { keeper.addTimer(op.seconds, op.label); null }
            is QuickRules.Op.TimerCancel -> if (keeper.cancelTimers("") == 0) "There are no timers running." else null
            is QuickRules.Op.TimerQuery -> keeper.queryText("")
            is QuickRules.Op.ShopAdd -> { repository.outbox.add("shop_add", JSONObject().put("text", op.text)); null }
            null -> null
        }
        val reply = own ?: a.reply
        val log = JSONObject().put("heard", heard).put("reply", reply).put("topic", a.topic).put("ms", ms).put("src", src)
        if (wav != null && isSharingWakeAudio && wav.size < 480_000) log.put("audio_b64", android.util.Base64.encodeToString(wav, android.util.Base64.NO_WRAP))
        repository.outbox.add("turn", log)
        tick()
        quickLevel = if (src == "followup") quickLevel + 1 else 1
        quickTopic = if (a.end) "" else a.topic
        quickAtMs = SystemClock.elapsedRealtime()
        val most = when (a.topic) { "shopping" -> 5; "sum" -> 3; else -> 1 }
        talkMax = if (a.end || most == 1) 0 else most
        talkLevel = quickLevel.coerceAtMost(most)
        showCard("On this device" + String.format(Locale.US, " · %.1fs", ms / 1000f), "“$heard”", reply)
        showTalk()
        val goOn = prefs.followUp && !a.end && quickLevel < most
        sayLocal(reply, 7000L) { if (goOn && resumed && state == State.IDLE) startListening("followup") }
    }

    /** Morning briefing (first wave after 06:00, or "good morning"). */
    fun briefing() {
        if (state != State.IDLE || prefs.serverUrl.isBlank()) return
        onActivity()
        updateState(State.THINKING)
        val isDe = prefs.language == "de"
        showCard(if (isDe) "Guten Morgen" else "Good morning", "", "…")
        repository.sendTextAsync(if (isDe) "guten morgen" else "good morning", speak = !useLocalTts) { res -> main.post { onResult(res, showHeard = false) } }
    }

    fun dismissRingingIfActive(): Boolean {
        if (state == State.RINGING) {
            stopRinging()
            return true
        }
        return false
    }

    fun askTextQuestion(query: String, source: String = "tap") {
        val q = query.trim()
        if (q.isBlank() || prefs.serverUrl.isBlank()) return
        when (state) {
            State.RINGING -> stopRinging(silent = true)
            State.LISTENING -> {
                recorder.cancel()
                local.cancelListen()
            }
            State.SPEAKING -> stopVoiceOut()
            else -> {}
        }
        onActivity()
        lastHeardLocal = q
        updateState(State.THINKING)
        showCard("Thinking…", "“$q”", "")
        syncWake()
        listenSource = source
        turnNo++
        if (source == "wake" && earOn) QuickRules.handle(q, "", keeper.timerCount(), online = isPolarisOnline())?.let { onQuick(q, it, 0, source, null); return }
        repository.sendTextAsync(q, speak = !useLocalTts, src = source) { res -> main.post { onResult(res) } }
    }

    fun startLeavingByTap() = askTextQuestion("I'm leaving")

    private fun onResult(res: VoiceResult, showHeard: Boolean = true) {
        onActivity()
        if (state != State.THINKING) return // interrupted (ringing, new wake word)
        if (res.error != null) {
            val heard = lastHeardLocal; lastHeardLocal = ""
            val off = if (heard.isNotBlank()) OfflineRules.handle(heard, prefs.language) else null
            if (off != null) {
                // Polaris unreachable: simple timer / time commands still work on the panel
                val localReply = runActions(off.second) ?: off.first
                showCard("Polaris offline · on panel", "“$heard”", localReply)
                updateState(State.IDLE)
                sayLocal(localReply, 6000)
                return
            }
            vosk.suppressWakeFor(1200L)
            updateState(State.IDLE)
            binding.voiceAvatar.show(AvatarArt.Pose.HUH)
            showCard("Voice offline", res.error, "", hideAfterMs = 4000)
            syncWake()
            return
        }
        lastHeardLocal = ""
        quickTopic = ""; quickLevel = 0
        if (res.heard.isBlank()) {
            vosk.suppressWakeFor(1200L)
            updateState(State.IDLE)
            if (listenSource == "followup") {
                hideNow() // the microphone had opened by itself and nobody spoke to Polaris: stay silent
            } else {
                binding.voiceAvatar.show(AvatarArt.Pose.HUH)
                showCard("Voice", "Didn't catch that", "", hideAfterMs = 2500)
            }
            syncWake()
            return
        }
        sendPendingWake("spoke", res.heard)
        pendingAfterReply = null
        val actions = try { JSONArray(res.actionsJson) } catch (_: Exception) { JSONArray() }
        val localReply = runActions(actions)
        val afterReply = pendingAfterReply
        pendingAfterReply = null
        val reply = localReply ?: res.reply
        val secs = if (res.totalMs > 0) String.format(Locale.US, " · %.1fs", res.totalMs / 1000f) else ""
        val body = if (res.card.isNotBlank()) reply + "\n\n" + res.card else reply
        showCard("Polaris$secs", if (showHeard) "“${res.heard}”" else "", body)
        talkLevel = res.talkLevel
        talkMax = res.talkMax
        showTalk()
        val hasTurnId = res.turnId.isNotBlank()
        val devMeta = if (prefs.isDev) {
            listOfNotNull(
                res.labStt.takeIf { it.isNotBlank() },
                res.labBrain.takeIf { it.isNotBlank() },
                if (res.labFallback) "fallback" else null
            ).joinToString(" · ")
        } else ""
        if (hasTurnId || devMeta.isNotBlank()) {
            binding.voiceLabRow.visibility = View.VISIBLE
            binding.voiceLabTag.text = devMeta
            binding.voiceLabTag.setTextColor(
                ContextCompat.getColor(activity, if (res.labFallback) R.color.accent else R.color.fg_muted)
            )
            if (hasTurnId) {
                binding.voiceRateUp.visibility = View.VISIBLE
                binding.voiceRateDown.visibility = View.VISIBLE
                binding.voiceRateUp.isEnabled = true
                binding.voiceRateDown.isEnabled = true
                binding.voiceRateUp.setBackgroundResource(R.drawable.bg_pill)
                binding.voiceRateDown.setBackgroundResource(R.drawable.bg_pill)
                fun rate(r: Int) {
                    onActivity()
                    binding.voiceRateUp.isEnabled = false
                    binding.voiceRateDown.isEnabled = false
                    binding.voiceRateUp.setBackgroundResource(if (r > 0) R.drawable.bg_pill_active else R.drawable.bg_pill)
                    binding.voiceRateDown.setBackgroundResource(if (r < 0) R.drawable.bg_pill_active else R.drawable.bg_pill)
                    repository.sendVoiceFeedbackAsync(res.turnId, r) { _ ->
                        main.post { scheduleHide(4000) }
                    }
                    scheduleHide(4000)
                }
                binding.voiceRateUp.setOnClickListener { rate(1) }
                binding.voiceRateDown.setOnClickListener { rate(-1) }
            } else {
                binding.voiceRateUp.visibility = View.GONE
                binding.voiceRateDown.visibility = View.GONE
            }
        }
        val hold = if (res.card.isNotBlank()) 25_000L else 9000L
        val wantFollowUp = prefs.followUp && !res.end && res.expectFollowup && afterReply == null
        val next: () -> Unit = {
            if (afterReply != null) {
                afterReply.invoke()
            } else if (wantFollowUp && resumed && state == State.IDLE) {
                startListening("followup")
            }
        }
        if (localReply != null) {
            sayLocal(localReply, hold, next)
        } else if (useLocalTts) {
            speakLocal(res.speakText.ifBlank { res.reply }, hold, next)
        } else {
            updateState(State.IDLE)
            speak(res.audioUrl, holdMs = hold, then = next)
        }
    }

    /** Runs device actions. Returns a locally made reply if the server left it to the panel. */
    private fun runActions(arr: JSONArray): String? {
        var reply: String? = null
        for (i in 0 until arr.length()) {
            val a = arr.optJSONObject(i) ?: continue
            val label = a.optString("label", "")
            when (a.optString("type")) {
                "timer_add" -> keeper.addTimer(a.optDouble("seconds", 0.0).toLong().coerceAtLeast(1), label)
                "timer_cancel" -> if (keeper.cancelTimers(label) == 0) reply = "There are no timers running."
                "timer_pause" -> if (keeper.pause(label) == 0) reply = "There's no running timer to pause."
                "timer_resume" -> if (keeper.resume(label) == 0) reply = "There's no paused timer."
                "timer_adjust" -> if (keeper.adjust(a.optDouble("seconds", 0.0).toLong(), label) == 0) reply = "There's no timer to change."
                "timer_query" -> reply = keeper.queryText(label)
                "alarm_set" -> keeper.setAlarm(a.optLong("at"), label, a.optString("repeat", ""))
                "alarm_cancel" -> if (keeper.cancelAlarms() == 0) reply = "There are no alarms set."
                "reminder" -> keeper.addReminder(a.optLong("at"), a.optString("text", "Reminder."))
                "show" -> when (a.optString("what")) {
                    "transit" -> onShowTransit(a.optBoolean("arrivals", false), a.optString("stop", ""))
                    "shopping" -> onShowShopping()
                }
                "leaving" -> onLeaving(a.optInt("lights_off_in_s", prefs.leaveDelayMin * 60))
                "leaving_cancel" -> onLeavingCancel()
                "slideshow" -> {
                    val on = a.optBoolean("on", false)
                    if (on) {
                        val mins = if (a.has("minutes") && !a.isNull("minutes")) {
                            val m = a.optInt("minutes", 0)
                            if (m > 0) m else null
                        } else null
                        pendingAfterReply = { onSlideshow(true, mins) }
                    } else {
                        pendingAfterReply = null
                        onSlideshow(false, null)
                    }
                }
                "back" -> {
                    val screen = if (a.optString("screen", "clock").trim().lowercase() == "slideshow") {
                        "slideshow"
                    } else {
                        "clock"
                    }
                    onBack(screen)
                    if (screen == "slideshow") {
                        pendingAfterReply = { onSlideshow(true, null) }
                    }
                }
            }
        }
        tick()
        return reply
    }

    /** Speak a reply made on the panel: on-device voice if available, else Polaris TTS. */
    private fun sayLocal(text: String, hold: Long, then: () -> Unit = {}) {
        if (useLocalTts) { speakLocal(text, hold, then); return }
        if (!isPolarisOnline()) {
            if (local.ttsReady) { speakLocal(text, hold, then); return }
            updateState(State.IDLE)
            scheduleHide(hold)
            then()
            if (state == State.IDLE) syncWake()
            return
        }
        updateState(State.SPEAKING)
        repository.sayAsync(text) { url -> main.post { if (state == State.SPEAKING) { updateState(State.IDLE); speak(url, hold, then) } } }
    }

    private fun speakLocal(text: String, holdMs: Long, then: () -> Unit = {}) {
        if (!prefs.speakReplies || text.isBlank()) {
            vosk.suppressWakeFor(1200L)
            updateState(State.IDLE); scheduleHide(holdMs); then(); if (state == State.IDLE) syncWake(); return
        }
        vosk.suppressWakeFor(1200L)
        updateState(State.SPEAKING)
        syncWake()
        val ok = local.speak(text) {
            vosk.suppressWakeFor(1200L)
            if (state == State.SPEAKING) {
                updateState(State.IDLE)
                scheduleHide(holdMs.coerceAtMost(8000L))
                then()
            }
            if (state == State.IDLE) syncWake()
        }
        if (!ok) {
            vosk.suppressWakeFor(1200L)
            updateState(State.IDLE); scheduleHide(holdMs); then(); if (state == State.IDLE) syncWake()
        }
    }

    fun playAnnouncement(a: Announcement) {
        if (state != State.IDLE) return
        onActivity()
        showCard("Announcement", "", a.text)
        if (a.audioUrl != null && prefs.speakReplies) speak(a.audioUrl, holdMs = 12000) else scheduleHide(12000)
    }

    private fun speak(audioUrl: String?, holdMs: Long, then: () -> Unit = {}) {
        if (audioUrl == null || !prefs.speakReplies) {
            vosk.suppressWakeFor(1200L)
            updateState(State.IDLE)
            scheduleHide(holdMs)
            then()
            if (state == State.IDLE) syncWake()
            return
        }
        vosk.suppressWakeFor(1200L)
        updateState(State.SPEAKING)
        syncWake() // keyword spotter stays on, so the wake word can interrupt the reply
        repository.downloadAudioAsync(audioUrl) { file ->
            main.post {
                if (file == null || state != State.SPEAKING) {
                    vosk.suppressWakeFor(1200L)
                    if (state == State.SPEAKING) updateState(State.IDLE)
                    scheduleHide(holdMs); then()
                    if (state == State.IDLE) syncWake()
                    return@post
                }
                vosk.suppressWakeFor(1200L)
                player.play(file) {
                    main.post {
                        vosk.suppressWakeFor(1200L)
                        if (state == State.SPEAKING) {
                            updateState(State.IDLE)
                            scheduleHide(holdMs.coerceAtMost(8000L))
                            then()
                        }
                        if (state == State.IDLE) syncWake()
                    }
                }
            }
        }
    }

    // ---------------- ringing ----------------
    private val ringing = mutableListOf<TimeKeeper.Item>()
    private var ringStarted = 0L
    private var ringCycle = 0
    private var ringAudio: java.io.File? = null
    private var tone: ToneGenerator? = null

    private val ringStep = object : Runnable {
        override fun run() {
            if (state != State.RINGING || ringing.isEmpty()) return
            val onlyReminders = ringing.all { it.kind == TimeKeeper.Kind.REMINDER }
            val maxMs = if (onlyReminders) 60_000L else if (ringing.any { it.kind == TimeKeeper.Kind.ALARM }) 10 * 60_000L else 5 * 60_000L
            if (System.currentTimeMillis() - ringStarted > maxMs) { stopRinging(); return }
            ringCycle++
            val canSpeak = (ringAudio != null || useLocalTts) && prefs.speakReplies
            val speakNow = canSpeak && (ringCycle == 2 || ringCycle % 4 == 0)
            if (speakNow && !(onlyReminders && ringCycle > 8)) {
                if (useLocalTts) local.speak(ringing.joinToString(". ") { it.text }) {} else player.play(ringAudio!!) { }
                main.postDelayed(this, 5000L)
                return
            }
            if (!onlyReminders || ringCycle <= 1) beep(if (onlyReminders) ToneGenerator.TONE_PROP_PROMPT else ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD)
            main.postDelayed(this, if (onlyReminders) 5000L else 2200L)
        }
    }

    private fun beep(kind: Int) {
        try {
            if (tone == null) tone = ToneGenerator(AudioManager.STREAM_ALARM, 95)
            tone?.startTone(kind, 900)
        } catch (_: Exception) {}
    }

    private fun ring(items: List<TimeKeeper.Item>) {
        onActivity()
        if (state == State.LISTENING) recorder.cancel()
        if (state == State.LISTENING) local.cancelListen()
        if (state == State.SPEAKING) stopVoiceOut()
        val wasRinging = state == State.RINGING
        ringing.addAll(items)
        updateState(State.RINGING)
        onRingingChanged(true)
        val first = ringing.first()
        val title = when (first.kind) {
            TimeKeeper.Kind.TIMER -> if (first.label.isBlank()) "Timer done" else "${first.label.replaceFirstChar { it.uppercase() }} timer done"
            TimeKeeper.Kind.ALARM -> "${first.label} · ${TimeKeeper.hm(first.endAt)}"
            TimeKeeper.Kind.REMINDER -> "Reminder"
        }
        val text = ringing.joinToString("\n") { it.text }
        showCard(title, "Tap, wave or say “stop”" + if (first.kind != TimeKeeper.Kind.REMINDER) " · “snooze”" else "", text)
        binding.voiceRingActions.visibility = View.VISIBLE
        binding.btnRingSnooze.visibility = if (first.kind != TimeKeeper.Kind.REMINDER) View.VISIBLE else View.GONE
        binding.btnRingStop.setOnClickListener { stopRinging() }
        binding.btnRingSnooze.setOnClickListener { snoozeRinging() }
        if (!wasRinging) {
            ringStarted = System.currentTimeMillis(); ringCycle = 0; ringAudio = null
            main.removeCallbacks(ringStep); main.post(ringStep)
        }
        syncWake()
        if (!useLocalTts) repository.sayAsync(text.replace("\n", ". ")) { url ->
            if (url != null) repository.downloadAudioNamedAsync(url, "cur") { f -> main.post { if (state == State.RINGING) ringAudio = f } }
        }
    }

    private fun stopRinging(silent: Boolean = false) {
        main.removeCallbacks(ringStep)
        vosk.suppressWakeFor(1200L)
        stopVoiceOut()
        try { tone?.stopTone(); tone?.release() } catch (_: Exception) {}
        tone = null
        ringing.clear(); ringAudio = null
        if (state == State.RINGING) updateState(State.IDLE)
        binding.voiceRingActions.visibility = View.GONE
        onRingingChanged(false)
        if (!silent) { showCard("Stopped", "", "", hideAfterMs = 1200); syncWake() }
        tick()
    }

    private fun snoozeRinging() {
        val items = ringing.filter { it.kind != TimeKeeper.Kind.REMINDER }.toList()
        items.forEach { keeper.snooze(it) }
        stopRinging(silent = true)
        vosk.suppressWakeFor(1200L)
        showCard("Snoozed", "", "9 more minutes.", hideAfterMs = 2500)
        syncWake()
        tick()
    }

    // ---------------- card ----------------
    private fun showCard(title: String, heard: String, reply: String, hideAfterMs: Long = 0) {
        main.removeCallbacks(hideCard)
        layoutCard()
        if (state != State.RINGING) binding.voiceRingActions.visibility = View.GONE
        binding.voiceLabRow.visibility = View.GONE
        binding.voiceTalkRow.visibility = View.GONE
        binding.voiceStatus.text = title
        binding.voiceHeard.text = heard
        binding.voiceHeard.visibility = if (heard.isBlank()) View.GONE else View.VISIBLE
        binding.voiceReply.text = reply
        binding.voiceReply.visibility = if (reply.isBlank()) View.GONE else View.VISIBLE
        binding.voiceCard.visibility = View.VISIBLE
        notifyVoiceUiActive()
        if (hideAfterMs > 0) scheduleHide(hideAfterMs)
    }

    private fun scheduleHide(ms: Long) {
        main.removeCallbacks(hideCard)
        main.postDelayed(hideCard, ms)
    }

    private fun hideNow() {
        main.removeCallbacks(hideCard)
        binding.voiceRingActions.visibility = View.GONE
        binding.voiceCard.visibility = View.GONE
        notifyVoiceUiActive()
    }

    fun shutdown() {
        main.removeCallbacksAndMessages(null)
        try { tone?.stopTone(); tone?.release() } catch (_: Exception) {}
        tone = null
        vosk.shutdown()
        ear.release()
        recorder.cancel()
        player.stop()
        local.shutdown()
    }
}
