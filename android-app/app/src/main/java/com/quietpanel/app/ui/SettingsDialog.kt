package com.quietpanel.app.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.LightColorPreset
import com.quietpanel.app.data.LightWhitePreset
import com.quietpanel.app.data.PanelAction
import com.quietpanel.app.data.PanelPrefs
import com.quietpanel.app.data.PanelRepository
import com.quietpanel.app.data.RoutineBackLamp
import com.quietpanel.app.data.RoutineSettings
import com.quietpanel.app.data.RoutinesState
import org.json.JSONObject
import java.util.Locale

class SettingsDialog(
    private val context: Context,
    private val prefs: PanelPrefs,
    private val repository: PanelRepository,
    private val wakeStatus: String = "",
    private val voiceStatus: String = "",
    private val earStatus: String = "",
    private val onRunSetup: () -> Unit = {},
    private val latestVersion: String = "",
    private val latestCode: Int = 0,
    private val updateChannel: String = "stable",
    private val onInstallUpdate: () -> Unit = {},
    private val onLinkDevice: () -> Unit = {},
    private val onOpenMyShops: () -> Unit = {},
    private val actions: List<PanelAction> = emptyList(),
    private val onDismissed: () -> Unit = {},
    private val onSaved: () -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeSheet: PanelSheet.SheetHandle? = null
    private var voiceLabSection: VoiceLabSection? = null

    private fun dp(v: Int): Int = PanelSheet.dp(context, v)
    private fun col(id: Int): Int = ContextCompat.getColor(context, id)

    fun show() {
        activeSheet?.dismiss()
        var routineClosed = false
        var store: () -> Boolean = { false }
        var next: (() -> Unit)? = null
        val dm = context.resources.displayMetrics
        val wide = dm.widthPixels / dm.density >= 720f
        lateinit var sheet: PanelSheet.SheetHandle
        sheet = PanelSheet.create(
            context = context,
            maxWidthDp = if (wide) 960 else 520,
            sideWidthDp = if (wide) 250 else 0,
            onDismissed = {
                // every change is kept, however the page is closed
                val changed = try { store() } catch (_: Exception) { false }
                routineClosed = true
                mainHandler.removeCallbacksAndMessages(null)
                voiceLabSection?.cancel()
                voiceLabSection = null
                activeSheet = null
                if (changed) onSaved() else onDismissed()
                next?.invoke()
            }
        )
        activeSheet = sheet
        fun leaveTo(go: () -> Unit) { next = go; sheet.dismiss() }

        val verText = if (repository.appVersion.isNotBlank()) repository.appVersion else "?"
        val pages = SettingsPages(
            context, sheet, wide,
            title = context.getString(R.string.title_settings),
            subtitle = context.getString(R.string.set_auto_saved),
            onLocked = { go -> PinPadDialog(context, prefs, onUnlocked = go).show() }
        )

        if (repository.isUpdateAvailable(latestVersion, latestCode)) {
            pages.addTop(
                PanelSheet.pill(context, context.getString(R.string.set_update, latestVersion), active = true) { leaveTo(onInstallUpdate) }.apply {
                    typeface = Typeface.DEFAULT_BOLD
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)).apply { bottomMargin = dp(10) }
                }
            )
        }

        fun note(text: String): TextView = TextView(context).apply {
            this.text = text
            textSize = 11.5f
            setTextColor(col(R.color.fg_muted))
            setPadding(0, dp(4), 0, 0)
        }
        fun sw(label: String, checked: Boolean): SwitchCompat = SwitchCompat(context).apply {
            text = label
            isChecked = checked
            textSize = 13f
            setTextColor(col(R.color.fg_soft))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
            }
        }

        fun stepperRow(labelProvider: () -> String, onStep: (Int) -> Unit): LinearLayout {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            val tv = TextView(context).apply {
                text = labelProvider()
                textSize = 13f
                setTextColor(col(R.color.fg_soft))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
            }
            fun stepBtn(sym: String, dir: Int): TextView = TextView(context).apply {
                text = sym
                textSize = 15f
                typeface = Typeface.MONOSPACE
                gravity = Gravity.CENTER
                setTextColor(col(R.color.fg_primary))
                setBackgroundResource(R.drawable.bg_step_btn)
                setOnClickListener { v ->
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onStep(dir)
                    tv.text = labelProvider()
                }
            }
            row.addView(tv)
            row.addView(stepBtn("−", -1), LinearLayout.LayoutParams(dp(34), dp(32)).apply { marginEnd = dp(6) })
            row.addView(stepBtn("+", 1), LinearLayout.LayoutParams(dp(34), dp(32)))
            return row
        }

        fun <T> segmentedRow(
            title: String,
            options: List<Pair<String, T>>,
            initial: T,
            onSelected: (T) -> Unit
        ): LinearLayout {
            val wrap = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            wrap.addView(TextView(context).apply {
                text = title
                textSize = 12f
                setTextColor(col(R.color.fg_muted))
                setPadding(0, 0, 0, dp(6))
            })
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            var current = initial
            val pills = mutableListOf<Pair<T, TextView>>()
            fun syncPills() {
                pills.forEach { (value, tv) ->
                    val active = value == current
                    tv.setBackgroundResource(if (active) R.drawable.bg_pill_active else R.drawable.bg_pill)
                    tv.setTextColor(col(if (active) R.color.accent else R.color.fg_soft))
                }
            }
            options.forEachIndexed { idx, (label, value) ->
                val tv = TextView(context).apply {
                    text = label
                    textSize = 12f
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setOnClickListener { v ->
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        current = value
                        onSelected(value)
                        syncPills()
                    }
                }
                pills.add(value to tv)
                row.addView(tv, LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                    if (idx < options.lastIndex) marginEnd = dp(6)
                })
            }
            syncPills()
            wrap.addView(row)
            return wrap
        }

        fun input(value: String, hintText: String, type: Int): EditText = EditText(context).apply {
            setText(value)
            hint = hintText
            textSize = 13f
            setSingleLine(true)
            inputType = type
            setTextColor(col(R.color.fg_primary))
            setHintTextColor(col(R.color.fg_muted))
            setBackgroundResource(R.drawable.bg_dialog_input)
            setPadding(dp(10), 0, dp(10), 0)
        }
        fun hm(m: Int) = String.format(Locale.US, "%02d:%02d", m / 60, m % 60)
        fun words(id: Int, vararg a: Any): String = context.getString(id, *a)

        // the values while the page is open
        var selectedDisplayMode = prefs.displayMode
        var selectedClockStyle = prefs.clockStyle
        var selectedAccentTheme = prefs.accentTheme
        var selectedPinnedAction = prefs.pinnedActionId
        var clockHoldSec = prefs.clockDurSec
        var weatherHoldSec = prefs.wxDurSec
        var sleepStart = prefs.sleepStartMin
        var sleepEnd = prefs.sleepEndMin
        var selectedLang = prefs.language
        var selectedSensitivity = prefs.wakeSensitivity
        var selectedPause = when {
            prefs.listenPauseMs <= 900 -> 800
            prefs.listenPauseMs >= 1600 -> 1800
            else -> 1200
        }
        var selectedEar = prefs.ear
        var selectedAvatar = prefs.avatar
        var selectedSize = prefs.avatarSize
        var leaveDelay = prefs.leaveDelayMin
        var tStart = prefs.transitStartHour
        var tEnd = prefs.transitEndHour
        var selectedPace = prefs.walkPace
        var modeChanged = false

        val swVoice = sw(words(R.string.set_sw_voice), prefs.voiceEnabled)
        val swWakeWord = sw(words(R.string.set_sw_wake), prefs.wakeWordEnabled)
        val swFollow = sw(words(R.string.set_followup), prefs.followUp)
        val swTts = sw(words(R.string.set_speak), prefs.speakReplies)
        val swBrief = sw(words(R.string.set_briefing), prefs.morningBriefing)
        val swVisits = sw(words(R.string.set_visits), prefs.avatarVisits)
        val swShowSec = sw(words(R.string.set_seconds), prefs.showSeconds)
        val swAntiRetention = sw(words(R.string.set_burn_in), prefs.antiRetentionEnabled)
        val swNightLock = sw(words(R.string.set_night_clock), prefs.nightLockClock)
        val swNightBlackout = sw(words(R.string.set_night_black), prefs.nightBlackout)
        val swVoiceSleep = sw(words(R.string.set_night_wake), prefs.voiceMuteInSleep)
        val swSensorDim = sw(words(R.string.set_auto_dim), prefs.sensorDimEnabled)
        val swBoot = sw(words(R.string.set_boot), prefs.autoStartOnBoot)
        val swTelemetry = sw(words(R.string.set_telemetry), prefs.telemetryEnabled)
        val swShareAudio = sw(words(R.string.set_share_audio), prefs.shareWakeAudio)
        val swOpenMeteo = sw(words(R.string.set_meteo), prefs.fallbackOpenMeteo)
        val onOff = { b: Boolean -> words(if (b) R.string.set_on else R.string.set_off) }

        // ---- Voice ----
        val pVoice = pages.add("voice", words(R.string.set_voice), R.drawable.ic_mic, words(R.string.set_voice_hint)) { onOff(swVoice.isChecked) }
        val voice1 = pages.card(pVoice)
        voice1.addView(swVoice)
        voice1.addView(swWakeWord)
        if (prefs.isDev && wakeStatus.isNotBlank()) voice1.addView(note(wakeStatus))
        voice1.addView(segmentedRow(
            title = words(R.string.set_wakes),
            options = listOf(words(R.string.set_strict) to "low", words(R.string.set_normal) to "normal", words(R.string.set_easy) to "high"),
            initial = selectedSensitivity
        ) { selectedSensitivity = it })
        val voice2 = pages.card(pVoice)
        voice2.addView(segmentedRow(
            title = words(R.string.listen_pause_title),
            options = listOf(words(R.string.listen_pause_short) to 800, words(R.string.listen_pause_normal) to 1200, words(R.string.listen_pause_long) to 1800),
            initial = selectedPause
        ) { selectedPause = it })
        voice2.addView(swFollow)
        voice2.addView(swTts)
        if (prefs.isDev && voiceStatus.isNotBlank()) voice2.addView(note(voiceStatus))
        val voiceEar = pages.card(pVoice)
        voiceEar.addView(segmentedRow(
            title = words(R.string.set_ear),
            options = listOf(words(R.string.set_ear_auto) to "auto", words(R.string.set_ear_device) to "device", words(R.string.set_ear_server) to "server"),
            initial = selectedEar
        ) { selectedEar = it })
        voiceEar.addView(note(words(R.string.set_ear_note)))
        if (earStatus.isNotBlank()) voiceEar.addView(note(words(R.string.set_ear_state, earStatus)))
        val voice3 = pages.card(pVoice)
        voice3.addView(segmentedRow(
            title = words(R.string.set_language),
            options = listOf("English" to "en", "Deutsch" to "de"),
            initial = selectedLang
        ) { selectedLang = it })
        voice3.addView(swBrief)
        fun syncVoiceEnabled() { listOf(swWakeWord, swVoiceSleep, swBrief, swFollow, swShareAudio).forEach { it.isEnabled = swVoice.isChecked } }
        syncVoiceEnabled()
        swVoice.setOnCheckedChangeListener { _, _ -> syncVoiceEnabled() }

        // ---- Figure ----
        val sizes = listOf(words(R.string.set_size_s) to "s", words(R.string.set_size_m) to "m", words(R.string.set_size_l) to "l", words(R.string.set_size_xl) to "xl")
        val pFigure = pages.add("figure", words(R.string.set_figure), R.drawable.ic_face, words(R.string.set_figure_hint)) {
            val k = AvatarArt.Kind.of(selectedAvatar)
            if (k == null) words(R.string.set_off) else k.label + " · " + (sizes.firstOrNull { it.second == selectedSize }?.first ?: "")
        }
        val preview = SizePreview(context)
        fun syncPreview() = preview.set(AvatarArt.Kind.of(selectedAvatar), CornerWalk.sizeOf(selectedSize))
        pages.card(pFigure).addView(AvatarPicker.row(context, selectedAvatar) { selectedAvatar = it; syncPreview() })
        val figure2 = pages.card(pFigure)
        figure2.addView(segmentedRow(title = words(R.string.set_size), options = sizes, initial = selectedSize) { selectedSize = it; syncPreview() })
        figure2.addView(preview, LinearLayout.LayoutParams(dp(192), dp(120)).apply { topMargin = dp(8); gravity = Gravity.CENTER_HORIZONTAL })
        syncPreview()
        val figure3 = pages.card(pFigure)
        figure3.addView(swVisits)
        figure3.addView(note(words(R.string.set_visits_note)))

        // ---- Screen ----
        val detected = DisplayProfileManager.detectPanel(context)
        val styles = listOf("Swiss" to "swiss", "Mono" to "mono", "Hairline" to "hairline")
        val colours = listOf("Brass" to "brass", "Ice" to "ice", "Emerald" to "emerald", "Paper" to "paper")
        val pScreen = pages.add("screen", words(R.string.set_screen), R.drawable.ic_screen, words(R.string.set_screen_hint)) {
            listOfNotNull(styles.firstOrNull { it.second == selectedClockStyle }?.first, colours.firstOrNull { it.second == selectedAccentTheme }?.first).joinToString(" · ")
        }
        val screen1 = pages.card(pScreen)
        screen1.addView(segmentedRow(title = words(R.string.set_clock_style), options = styles, initial = selectedClockStyle) { selectedClockStyle = it })
        screen1.addView(segmentedRow(title = words(R.string.set_colour), options = colours, initial = selectedAccentTheme) { selectedAccentTheme = it })
        screen1.addView(swShowSec)
        val screen2 = pages.card(pScreen)
        screen2.addView(stepperRow({ words(R.string.set_clock_for, clockHoldSec) }) { dir ->
            val delta = if (dir > 0) (if (clockHoldSec < 30) 5 else 15) else (if (clockHoldSec <= 30) -5 else -15)
            clockHoldSec = (clockHoldSec + delta).coerceIn(5, 300)
        })
        screen2.addView(stepperRow({ words(R.string.set_weather_for, weatherHoldSec) }) { dir ->
            val delta = if (dir > 0) (if (weatherHoldSec < 30) 5 else 15) else (if (weatherHoldSec <= 30) -5 else -15)
            weatherHoldSec = (weatherHoldSec + delta).coerceIn(5, 180)
        })
        if (actions.isNotEmpty()) {
            val pinOpts = mutableListOf(words(R.string.set_none) to "")
            actions.take(3).forEach { a -> pinOpts.add(a.name.take(10) to a.id) }
            screen2.addView(segmentedRow(
                title = words(R.string.set_pinned),
                options = pinOpts,
                initial = if (pinOpts.any { it.second == selectedPinnedAction }) selectedPinnedAction else ""
            ) { selectedPinnedAction = it })
        }
        val screen3 = pages.card(pScreen)
        screen3.addView(segmentedRow(
            title = words(R.string.set_panel_type),
            options = listOf(words(R.string.set_auto_type, detected.type.name) to "auto", "OLED" to "oled", "LCD" to "lcd"),
            initial = selectedDisplayMode
        ) { selectedDisplayMode = it })
        screen3.addView(swAntiRetention)

        // ---- Night ----
        val pNight = pages.add("night", words(R.string.set_night), R.drawable.ic_moon, words(R.string.set_night_hint)) {
            if (sleepStart == sleepEnd) words(R.string.set_off) else hm(sleepStart) + " – " + hm(sleepEnd)
        }
        val night1 = pages.card(pNight)
        night1.addView(stepperRow({ if (sleepStart == sleepEnd) words(R.string.set_night_off) else words(R.string.set_night_from, hm(sleepStart)) }) { dir ->
            sleepStart = (sleepStart + dir * 30 + 1440) % 1440
        })
        night1.addView(stepperRow({ words(R.string.set_night_to, hm(sleepEnd)) }) { dir ->
            sleepEnd = (sleepEnd + dir * 30 + 1440) % 1440
        })
        val night2 = pages.card(pNight)
        listOf(swNightLock, swNightBlackout, swVoiceSleep, swSensorDim).forEach { night2.addView(it) }

        // ---- Leaving and back ----
        val pHome = pages.add("home", words(R.string.set_home), R.drawable.ic_home, words(R.string.set_home_hint)) { words(R.string.set_lights_off, leaveDelay) }
        val home1 = pages.card(pHome)
        home1.addView(note(words(R.string.set_remind)).apply { setPadding(0, 0, 0, dp(6)) })
        val editLeaveChecklist = input(prefs.leaveChecklist, words(R.string.set_remind_hint), InputType.TYPE_CLASS_TEXT)
        home1.addView(editLeaveChecklist, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)).apply { bottomMargin = dp(4) })
        home1.addView(stepperRow({ words(R.string.set_lights_off, leaveDelay) }) { dir -> leaveDelay = (leaveDelay + dir).coerceIn(1, 60) })
        val secRoutines = pages.card(pHome)

        var routinesLoaded = false
        var routinesAllowed = false
        var originalRoutinesJson = ""
        var routinesState: RoutinesState? = null
        var lightWhites: List<LightWhitePreset> = emptyList()
        var lightColors: List<LightColorPreset> = emptyList()
        val editLeaveLamps = linkedSetOf<String>()
        var editLeaveDark = true
        var editBackScreen = "clock"
        val editBackLamps = linkedMapOf<String, RoutineBackLamp>()

        fun buildRoutineSettings(): RoutineSettings = RoutineSettings(
            leaveLamps = routinesState?.lamps?.map { it.id }?.filter { it in editLeaveLamps } ?: editLeaveLamps.toList(),
            leaveDark = editLeaveDark,
            backScreen = editBackScreen,
            backLamps = LinkedHashMap(editBackLamps)
        )

        fun renderRoutinesCard() {
            if (routineClosed) return
            secRoutines.removeAllViews()
            val st = routinesState
            if (!routinesLoaded || st == null) {
                secRoutines.alpha = 1f
                secRoutines.addView(TextView(context).apply {
                    text = context.getString(R.string.polaris_not_reachable)
                    textSize = 12.5f
                    setTextColor(col(R.color.fg_muted))
                })
                return
            }

            val allowed = st.allowed
            secRoutines.alpha = if (allowed) 1f else 0.45f

            // When I leave
            secRoutines.addView(TextView(context).apply {
                text = context.getString(R.string.routine_when_leave)
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(col(R.color.fg_muted))
                setPadding(0, 0, 0, dp(4))
            })
            st.lamps.forEach { lamp ->
                val lampSw = sw(context.getString(R.string.routine_lamp_off, lamp.name), lamp.id in editLeaveLamps).apply {
                    isEnabled = allowed
                    setOnCheckedChangeListener { _, checked ->
                        if (!allowed) return@setOnCheckedChangeListener
                        if (checked) editLeaveLamps.add(lamp.id) else editLeaveLamps.remove(lamp.id)
                    }
                }
                secRoutines.addView(lampSw)
            }
            val swDark = sw(context.getString(R.string.routine_dark_screen), editLeaveDark).apply {
                isEnabled = allowed
                setOnCheckedChangeListener { _, checked ->
                    if (!allowed) return@setOnCheckedChangeListener
                    editLeaveDark = checked
                }
            }
            secRoutines.addView(swDark)

            // When I'm back
            secRoutines.addView(TextView(context).apply {
                text = context.getString(R.string.routine_when_back)
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(col(R.color.fg_muted))
                setPadding(0, dp(12), 0, dp(4))
            })
            st.lamps.forEach { lamp ->
                val cfg = editBackLamps[lamp.id] ?: RoutineBackLamp("before")
                val lampWrap = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        bottomMargin = dp(8)
                    }
                }
                lampWrap.addView(TextView(context).apply {
                    text = lamp.name
                    textSize = 13f
                    setTextColor(col(R.color.fg_soft))
                    setPadding(0, dp(2), 0, dp(4))
                })
                val modeRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                val modeOptions = listOf(
                    context.getString(R.string.routine_stay_off) to "off",
                    context.getString(R.string.routine_as_before) to "before",
                    context.getString(R.string.routine_set_light) to "light"
                )
                modeOptions.forEachIndexed { idx, (label, modeKey) ->
                    val pill = PanelSheet.pill(context, label, active = cfg.mode == modeKey) {
                        if (!allowed) return@pill
                        val current = editBackLamps[lamp.id] ?: RoutineBackLamp("before")
                        editBackLamps[lamp.id] = if (modeKey == "light") {
                            current.copy(
                                mode = "light",
                                brightness = (current.brightness ?: 60).coerceIn(1, 100),
                                colorTempK = if (current.hue == null && current.colorTempK == null) {
                                    lightWhites.firstOrNull()?.k ?: 2700
                                } else {
                                    current.colorTempK
                                }
                            )
                        } else {
                            RoutineBackLamp(mode = modeKey)
                        }
                        renderRoutinesCard()
                    }.apply {
                        isEnabled = allowed
                        textSize = 11.5f
                        layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                            if (idx < modeOptions.lastIndex) marginEnd = dp(6)
                        }
                    }
                    modeRow.addView(pill)
                }
                lampWrap.addView(modeRow)

                if (cfg.mode == "light") {
                    val curBri = (cfg.brightness ?: 60).coerceIn(1, 100)
                    val briRow = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(6), 0, dp(2))
                    }
                    val briValTv = TextView(context).apply {
                        text = "$curBri %"
                        textSize = 11.5f
                        typeface = Typeface.MONOSPACE
                        setTextColor(col(R.color.fg_primary))
                        gravity = Gravity.END
                        layoutParams = LinearLayout.LayoutParams(dp(44), LinearLayout.LayoutParams.WRAP_CONTENT)
                    }
                    val briSeek = SeekBar(context).apply {
                        max = 99
                        progress = (curBri - 1).coerceIn(0, 99)
                        isEnabled = allowed
                        progressTintList = ColorStateList.valueOf(col(R.color.accent))
                        thumbTintList = ColorStateList.valueOf(col(R.color.accent))
                        layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f)
                        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                                if (!fromUser || !allowed) return
                                val pct = (progress + 1).coerceIn(1, 100)
                                briValTv.text = "$pct %"
                                val latest = editBackLamps[lamp.id] ?: RoutineBackLamp("light")
                                editBackLamps[lamp.id] = latest.copy(mode = "light", brightness = pct)
                            }
                            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                        })
                    }
                    briRow.addView(briSeek)
                    briRow.addView(briValTv)
                    lampWrap.addView(briRow)

                    if (lightWhites.isNotEmpty()) {
                        lightWhites.chunked(3).forEach { chunk ->
                            val wRow = LinearLayout(context).apply {
                                orientation = LinearLayout.HORIZONTAL
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                ).apply {
                                    topMargin = dp(5)
                                }
                            }
                            chunk.forEachIndexed { cIdx, preset ->
                                val active = cfg.hue == null && cfg.colorTempK == preset.k
                                val cell = LinearLayout(context).apply {
                                    orientation = LinearLayout.HORIZONTAL
                                    gravity = Gravity.CENTER_VERTICAL
                                    setPadding(dp(8), dp(6), dp(8), dp(6))
                                    isEnabled = allowed
                                    background = GradientDrawable().apply {
                                        shape = GradientDrawable.RECTANGLE
                                        cornerRadius = dp(10).toFloat()
                                        setColor(col(if (active) R.color.accent_dim else R.color.surface_elevated))
                                        setStroke(dp(1), col(if (active) R.color.accent else R.color.border_hairline))
                                    }
                                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                        if (cIdx < 2) marginEnd = dp(5)
                                    }
                                    setOnClickListener {
                                        if (!allowed) return@setOnClickListener
                                        val latest = editBackLamps[lamp.id] ?: RoutineBackLamp("light")
                                        editBackLamps[lamp.id] = latest.copy(
                                            mode = "light",
                                            brightness = (latest.brightness ?: 60).coerceIn(1, 100),
                                            colorTempK = preset.k,
                                            hue = null,
                                            sat = null
                                        )
                                        renderRoutinesCard()
                                    }
                                }
                                cell.addView(View(context).apply {
                                    background = GradientDrawable().apply {
                                        shape = GradientDrawable.OVAL
                                        setColor(kelvinToColorInt(preset.k))
                                    }
                                    layoutParams = LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(6) }
                                })
                                cell.addView(TextView(context).apply {
                                    text = preset.name
                                    textSize = 10.5f
                                    maxLines = 1
                                    ellipsize = TextUtils.TruncateAt.END
                                    setTextColor(col(if (active) R.color.accent else R.color.fg_soft))
                                })
                                wRow.addView(cell)
                            }
                            repeat(3 - chunk.size) {
                                wRow.addView(View(context).apply {
                                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                                })
                            }
                            lampWrap.addView(wRow)
                        }
                    }

                    if (lightColors.isNotEmpty()) {
                        lightColors.chunked(5).forEach { chunk ->
                            val cRow = LinearLayout(context).apply {
                                orientation = LinearLayout.HORIZONTAL
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                ).apply {
                                    topMargin = dp(6)
                                }
                            }
                            chunk.forEachIndexed { cIdx, preset ->
                                val active = cfg.hue == preset.hue && cfg.sat == preset.sat
                                val cell = LinearLayout(context).apply {
                                    orientation = LinearLayout.VERTICAL
                                    gravity = Gravity.CENTER_HORIZONTAL
                                    isEnabled = allowed
                                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                        if (cIdx < 4) marginEnd = dp(4)
                                    }
                                    setOnClickListener {
                                        if (!allowed) return@setOnClickListener
                                        val latest = editBackLamps[lamp.id] ?: RoutineBackLamp("light")
                                        editBackLamps[lamp.id] = latest.copy(
                                            mode = "light",
                                            brightness = (latest.brightness ?: 60).coerceIn(1, 100),
                                            colorTempK = null,
                                            hue = preset.hue.coerceIn(0, 360),
                                            sat = preset.sat.coerceIn(0, 100)
                                        )
                                        renderRoutinesCard()
                                    }
                                }
                                val swatchColor = Color.HSVToColor(
                                    floatArrayOf(preset.hue.coerceIn(0, 360).toFloat(), preset.sat.coerceIn(0, 100) / 100f, 1f)
                                )
                                cell.addView(View(context).apply {
                                    background = GradientDrawable().apply {
                                        shape = GradientDrawable.OVAL
                                        setColor(swatchColor)
                                        setStroke(dp(if (active) 2 else 1), if (active) col(R.color.accent) else Color.argb(90, 255, 255, 255))
                                    }
                                    layoutParams = LinearLayout.LayoutParams(dp(26), dp(26)).apply { bottomMargin = dp(2) }
                                })
                                cell.addView(TextView(context).apply {
                                    text = preset.name
                                    textSize = 9.5f
                                    maxLines = 1
                                    ellipsize = TextUtils.TruncateAt.END
                                    gravity = Gravity.CENTER
                                    setTextColor(col(if (active) R.color.accent else R.color.fg_soft))
                                })
                                cRow.addView(cell)
                            }
                            repeat(5 - chunk.size) {
                                cRow.addView(View(context).apply {
                                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                                })
                            }
                            lampWrap.addView(cRow)
                        }
                    }
                }
                secRoutines.addView(lampWrap)
            }

            // Screen when I'm back
            secRoutines.addView(TextView(context).apply {
                text = context.getString(R.string.routine_screen_back)
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(col(R.color.fg_muted))
                setPadding(0, dp(6), 0, dp(4))
            })
            val screenRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            listOf(
                context.getString(R.string.routine_screen_clock) to "clock",
                context.getString(R.string.routine_screen_slideshow) to "slideshow"
            ).forEachIndexed { idx, (label, key) ->
                screenRow.addView(
                    PanelSheet.pill(context, label, active = editBackScreen == key) {
                        if (!allowed) return@pill
                        editBackScreen = key
                        renderRoutinesCard()
                    }.apply {
                        isEnabled = allowed
                        textSize = 12f
                        layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                            if (idx == 0) marginEnd = dp(8)
                        }
                    }
                )
            }
            secRoutines.addView(screenRow)
        }

        secRoutines.addView(TextView(context).apply {
            text = "…"
            textSize = 12.5f
            setTextColor(col(R.color.fg_muted))
        })

        repository.fetchRoutinesAsync { st, _ ->
            mainHandler.post {
                if (routineClosed) return@post
                if (st == null) {
                    routinesLoaded = false
                    routinesAllowed = false
                    routinesState = null
                    renderRoutinesCard()
                    return@post
                }
                routinesState = st
                routinesLoaded = true
                routinesAllowed = st.allowed
                editLeaveLamps.clear()
                editLeaveLamps.addAll(st.settings.leaveLamps)
                editLeaveDark = st.settings.leaveDark
                editBackScreen = st.settings.backScreen
                editBackLamps.clear()
                st.lamps.forEach { lamp ->
                    editBackLamps[lamp.id] = st.settings.backLamps[lamp.id] ?: RoutineBackLamp("before")
                }
                st.settings.backLamps.forEach { (id, cfg) ->
                    if (!editBackLamps.containsKey(id)) editBackLamps[id] = cfg
                }
                originalRoutinesJson = buildRoutineSettings().toJson().toString()
                renderRoutinesCard()
            }
        }
        repository.fetchLightsAsync { ls, _ ->
            mainHandler.post {
                if (routineClosed || ls == null) return@post
                lightWhites = ls.whites
                lightColors = ls.colors
                if (routinesLoaded) renderRoutinesCard()
            }
        }

        // ---- Lamps ----
        val lampWifi = repository.lampWifi
        val pLamps = pages.add("lamps", words(R.string.set_lamps), R.drawable.ic_bulb, words(R.string.set_lamps_hint)) { words(if (!lampWifi.hasLogin) R.string.set_off else if (lampWifi.isHere) R.string.lamps_here else R.string.lamps_gone) }
        val lamps1 = pages.card(pLamps)
        val lampStatus = TextView(context).apply { text = lampWifi.status(); textSize = 13f; setTextColor(col(R.color.fg_soft)) }
        lamps1.addView(lampStatus)
        lamps1.addView(note(words(R.string.lamps_tailscale)))
        val lamps2 = pages.card(pLamps)
        lamps2.addView(note(words(R.string.lamps_login_title)).apply { setPadding(0, 0, 0, dp(6)) })
        val lampMail = input("", words(R.string.lamps_mail), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        val lampPass = input("", words(R.string.lamps_password), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        listOf(lampMail, lampPass).forEach { lamps2.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply { bottomMargin = dp(8) }) }
        val lampResult = note("")
        lamps2.addView(PanelSheet.pill(context, words(R.string.lamps_connect), active = true) {
            if (lampMail.text.isBlank() || lampPass.text.isEmpty()) return@pill
            lampResult.text = words(R.string.lamps_trying)
            lampWifi.login(lampMail.text.toString(), lampPass.text.toString()) { ok, msg ->
                mainHandler.post {
                    lampResult.setTextColor(col(if (ok) R.color.emerald else R.color.danger_text))
                    lampResult.text = msg
                    lampStatus.text = lampWifi.status()
                    if (ok) { lampMail.setText(""); lampPass.setText("") }
                }
            }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)))
        lamps2.addView(lampResult)
        lamps2.addView(note(words(R.string.lamps_login_note)))
        if (lampWifi.hasLogin) lamps2.addView(PanelSheet.pill(context, words(R.string.lamps_forget), active = false) {
            lampWifi.forget(); lampStatus.text = lampWifi.status()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(10) })

        // ---- Bus and train ----
        val pBus = pages.add("bus", words(R.string.set_bus), R.drawable.ic_train, words(R.string.set_bus_hint)) { "$tStart – $tEnd h" }
        val bus1 = pages.card(pBus)
        bus1.addView(stepperRow({ words(R.string.set_bus_from, tStart) }) { dir -> tStart = (tStart + dir).coerceIn(0, 24) })
        bus1.addView(stepperRow({ words(R.string.set_bus_to, tEnd) }) { dir -> tEnd = (tEnd + dir).coerceIn(0, 24) })
        bus1.addView(segmentedRow(
            title = words(R.string.set_pace),
            options = listOf(words(R.string.set_relaxed) to "relaxed", words(R.string.set_normal) to "normal", words(R.string.set_brisk) to "brisk"),
            initial = selectedPace
        ) { selectedPace = it })

        // ---- Account and shops ----
        val pAccount = pages.add("account", words(R.string.set_account), R.drawable.ic_user, words(R.string.set_account_hint)) {
            try { JSONObject(prefs.accountUserJson).optString("name", "") } catch (_: Exception) { "" }
        }
        val secAccount = pages.card(pAccount)
        if (prefs.needsRelink && prefs.panelToken.isNotBlank()) {
            secAccount.addView(TextView(context).apply {
                text = "● ${context.getString(R.string.link_needs_relink)}"
                textSize = 11.5f
                typeface = Typeface.MONOSPACE
                setTextColor(col(R.color.danger_text))
                setBackgroundResource(R.drawable.bg_badge_err)
                setPadding(dp(10), dp(5), dp(10), dp(5))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            })
        }
        if (prefs.panelToken.isBlank()) {
            secAccount.addView(PanelSheet.pill(context, context.getString(R.string.account_not_linked), active = true) {
                leaveTo(onLinkDevice)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(38)
                )
            })
        } else {
            val acctObj = try {
                if (prefs.accountUserJson.isNotBlank()) JSONObject(prefs.accountUserJson) else null
            } catch (_: Exception) { null }
            val acctName = acctObj?.optString("name", "")?.ifBlank { acctObj.optString("id", "User") } ?: "User"
            val acctRole = acctObj?.optString("role", "")?.ifBlank { "member" } ?: "member"
            val acctRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            acctRow.addView(TextView(context).apply {
                text = context.getString(R.string.account_signed_in, acctName, acctRole)
                textSize = 13f
                setTextColor(col(R.color.fg_primary))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
            })
            acctRow.addView(PanelSheet.pill(context, context.getString(R.string.account_relink), active = false) {
                leaveTo(onLinkDevice)
            }.apply {
                setPadding(dp(14), 0, dp(14), 0)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)))
            secAccount.addView(acctRow)

            secAccount.addView(TextView(context).apply {
                text = context.getString(R.string.shop_phone_note)
                textSize = 11.5f
                setTextColor(col(R.color.fg_muted))
                setPadding(0, dp(6), 0, 0)
            })

            secAccount.addView(PanelSheet.pill(context, context.getString(R.string.shop_my_shops), active = false) {
                leaveTo(onOpenMyShops)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(36)
                ).apply { topMargin = dp(8) }
            })
        }

        // ---- System ----
        val pSystem = pages.add("system", words(R.string.set_system), R.drawable.ic_settings, words(R.string.set_system_hint), locked = !prefs.isDev) { verText }
        val sys1 = pages.card(pSystem)
        sys1.addView(note(words(R.string.set_server)).apply { setPadding(0, 0, 0, dp(6)) })
        val urlRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val editUrl = input(prefs.serverUrl, "https://polaris.tailnet.ts.net", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val testResultTv = note("").apply { visibility = View.GONE }
        val btnTest = PanelSheet.pill(context, words(R.string.set_test), active = true) {
            testResultTv.visibility = View.VISIBLE
            testResultTv.setTextColor(col(R.color.fg_muted))
            testResultTv.text = words(R.string.set_testing)
            repository.testConnectionAsync(editUrl.text.toString()) { ok, msg ->
                mainHandler.post {
                    testResultTv.setTextColor(col(if (ok) R.color.emerald else R.color.danger_text))
                    testResultTv.text = msg
                }
            }
        }
        urlRow.addView(editUrl, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(8) })
        urlRow.addView(btnTest, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)))
        sys1.addView(urlRow)
        sys1.addView(testResultTv)
        val waiting = repository.outbox.waiting
        if (waiting > 0) sys1.addView(note(words(R.string.set_waiting, waiting)))
        sys1.addView(swBoot)
        sys1.addView(swTelemetry)
        val sys2 = pages.card(pSystem)
        sys2.addView(TextView(context).apply { text = words(R.string.set_version, verText); textSize = 13f; setTextColor(col(R.color.fg_soft)) })
        val testChannel = updateChannel.equals("dev", ignoreCase = true) || prefs.updateChannel == "dev"
        sys2.addView(note(words(if (testChannel) R.string.set_channel_dev else R.string.set_channel_stable)))
        if (prefs.lastUpdateNotes.isNotBlank()) sys2.addView(note(prefs.lastUpdateNotes))
        val sys3 = pages.card(pSystem)
        sys3.addView(note(words(R.string.set_pin)).apply { setPadding(0, 0, 0, dp(6)) })
        val editPin = input(prefs.settingsPin, "", InputType.TYPE_CLASS_NUMBER).apply { filters = arrayOf(android.text.InputFilter.LengthFilter(4)) }
        sys3.addView(editPin, LinearLayout.LayoutParams(dp(110), dp(40)))
        val adminMode = prefs.accountMode
        if (adminMode != null) {
            sys3.addView(note(context.getString(R.string.mode_admin_set, words(if (adminMode == "dev") R.string.set_mode_dev else R.string.set_mode_casual))))
        } else {
            sys3.addView(segmentedRow(
                title = words(R.string.set_mode),
                options = listOf(words(R.string.set_mode_dev) to "dev", words(R.string.set_mode_casual) to "casual"),
                initial = if (prefs.isDev) "dev" else "casual"
            ) { m ->
                if (m != (if (prefs.isDev) "dev" else "casual")) {
                    prefs.mode = m
                    modeChanged = true
                    repository.setDevicePrefsAsync(JSONObject().put("mode", m))
                }
            })
        }
        sys3.addView(PanelSheet.pill(context, words(R.string.set_setup), active = false) { leaveTo(onRunSetup) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(10) })

        // ---- Developer ----
        if (prefs.isDev) {
            val pDev = pages.add("dev", words(R.string.set_dev), R.drawable.ic_code, words(R.string.set_dev_hint)) { "Voice Lab" }
            val dev1 = pages.card(pDev)
            dev1.addView(swShareAudio)
            dev1.addView(swOpenMeteo)
            dev1.addView(note(words(R.string.set_device, prefs.deviceId)))
            voiceLabSection = VoiceLabSection(context, repository) { msg ->
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }.also { it.build(pDev.body) }
        }

        fun picture(): String = listOf(
            selectedDisplayMode, selectedClockStyle, selectedAccentTheme, selectedPinnedAction, clockHoldSec, weatherHoldSec, sleepStart, sleepEnd,
            selectedLang, selectedSensitivity, selectedPause, selectedEar, selectedAvatar, selectedSize, leaveDelay, tStart, tEnd, selectedPace,
            editLeaveChecklist.text.toString().trim(), editUrl.text.toString().trim(), editPin.text.toString().trim(),
            if (routinesLoaded && routinesAllowed) buildRoutineSettings().toJson().toString() != originalRoutinesJson else false,
            listOf(swVoice, swWakeWord, swFollow, swTts, swBrief, swVisits, swShowSec, swAntiRetention, swNightLock, swNightBlackout,
                swVoiceSleep, swSensorDim, swBoot, swTelemetry, swShareAudio, swOpenMeteo).map { it.isChecked }
        ).joinToString("|")
        val before = picture()
        store = {
            val changed = picture() != before
            if (changed) {
                prefs.displayMode = selectedDisplayMode
                prefs.antiRetentionEnabled = swAntiRetention.isChecked
                prefs.clockStyle = selectedClockStyle
                prefs.accentTheme = selectedAccentTheme
                prefs.pinnedActionId = selectedPinnedAction

                prefs.clockDurSec = clockHoldSec
                prefs.wxDurSec = weatherHoldSec
                prefs.showSeconds = swShowSec.isChecked
                prefs.nightLockClock = swNightLock.isChecked
                prefs.nightBlackout = swNightBlackout.isChecked
                prefs.sensorDimEnabled = swSensorDim.isChecked
                prefs.sleepStartMin = sleepStart
                prefs.sleepEndMin = sleepEnd

                val langChanged = selectedLang != prefs.language
                val paceChanged = selectedPace != prefs.walkPace
                val newChecklist = editLeaveChecklist.text.toString().trim()
                val leaveChanged = newChecklist != prefs.leaveChecklist || leaveDelay != prefs.leaveDelayMin
                prefs.language = selectedLang
                prefs.wakeSensitivity = selectedSensitivity
                prefs.avatar = selectedAvatar
                prefs.avatarSize = selectedSize
                prefs.ear = selectedEar
                prefs.avatarVisits = swVisits.isChecked
                prefs.listenPauseMs = selectedPause
                prefs.voiceEnabled = swVoice.isChecked
                prefs.wakeWordEnabled = swWakeWord.isChecked
                prefs.voiceMuteInSleep = swVoiceSleep.isChecked
                prefs.speakReplies = swTts.isChecked
                prefs.morningBriefing = swBrief.isChecked
                prefs.followUp = swFollow.isChecked
                prefs.shareWakeAudio = swShareAudio.isChecked
                prefs.leaveChecklist = newChecklist
                prefs.leaveDelayMin = leaveDelay

                prefs.transitStartHour = tStart
                prefs.transitEndHour = tEnd
                prefs.walkPace = selectedPace

                prefs.serverUrl = editUrl.text.toString()
                prefs.fallbackOpenMeteo = swOpenMeteo.isChecked
                prefs.autoStartOnBoot = swBoot.isChecked
                prefs.telemetryEnabled = swTelemetry.isChecked
                val newPin = editPin.text.toString().trim()
                if (newPin.length == 4 && newPin.all { it.isDigit() }) {
                    prefs.settingsPin = newPin
                }

                if (paceChanged || langChanged || leaveChanged) {
                    repository.setDevicePrefsAsync(
                        JSONObject()
                            .put("pace", selectedPace)
                            .put("lang", selectedLang)
                            .put("leave_checklist", prefs.leaveChecklist)
                            .put("leave_delay_min", prefs.leaveDelayMin)
                    )
                }
                if (routinesLoaded && routinesAllowed) {
                    val updated = buildRoutineSettings()
                    if (updated.toJson().toString() != originalRoutinesJson) {
                        val appCtx = context.applicationContext
                        repository.saveRoutinesAsync(updated) { _, err ->
                            if (!err.isNullOrBlank()) {
                                Handler(Looper.getMainLooper()).post {
                                    Toast.makeText(appCtx, err, Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    }
                }
                if (prefs.panelToken.isNotBlank()) {
                    repository.uploadProfileAsync(force = true)
                }
            }
            changed || modeChanged
        }

        pages.start()
        sheet.dialog.show()
    }
}
