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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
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
        var saved = false
        var routineClosed = false
        lateinit var sheet: PanelSheet.SheetHandle
        sheet = PanelSheet.create(
            context = context,
            onDismissed = {
                routineClosed = true
                mainHandler.removeCallbacksAndMessages(null)
                voiceLabSection?.cancel()
                voiceLabSection = null
                activeSheet = null
                if (!saved) onDismissed()
            }
        )
        activeSheet = sheet

        val verText = if (repository.appVersion.isNotBlank()) "v${repository.appVersion}" else "Panel"
        sheet.setHeader(
            PanelSheet.header(
                context = context,
                title = context.getString(R.string.title_settings),
                subtitle = "${prefs.deviceId} · $verText",
                onClose = { sheet.dismiss() }
            )
        )

        if (repository.isUpdateAvailable(latestVersion, latestCode)) {
            sheet.container.addView(
                PanelSheet.pill(context, "⬇ Install update v$latestVersion ›", active = true) {
                    saved = true
                    sheet.dismiss()
                    onInstallUpdate()
                }.apply {
                    typeface = Typeface.DEFAULT_BOLD
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(38)
                    ).apply {
                        bottomMargin = dp(10)
                    }
                }
            )
        }

        fun bentoCard(): LinearLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_tile)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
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

        // ---- 0. Account ----
        sheet.container.addView(PanelSheet.sectionTitle(context, context.getString(R.string.account_section), topDp = 4))
        val secAccount = bentoCard()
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
                saved = true
                sheet.dismiss()
                onLinkDevice()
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
                saved = true
                sheet.dismiss()
                onLinkDevice()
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
                saved = true
                sheet.dismiss()
                onOpenMyShops()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(36)
                ).apply { topMargin = dp(8) }
            })
        }
        sheet.container.addView(secAccount)

        // ---- 1. Display & Theme (OLED / LCD, Clock Style, Accent Theme) ----
        var selectedDisplayMode = prefs.displayMode
        var selectedClockStyle = prefs.clockStyle
        var selectedAccentTheme = prefs.accentTheme
        var selectedPinnedAction = prefs.pinnedActionId
        val detected = DisplayProfileManager.detectPanel(context)
        val autoLabel = "Auto · ${detected.type.name}"

        sheet.container.addView(PanelSheet.sectionTitle(context, context.getString(R.string.section_display), topDp = 4))
        val secTheme = bentoCard()
        secTheme.addView(segmentedRow(
            title = "Panel Type (${detected.reason})",
            options = listOf(autoLabel to "auto", "OLED" to "oled", "LCD" to "lcd"),
            initial = selectedDisplayMode
        ) { selectedDisplayMode = it })
        val swAntiRetention = sw("LCD anti-retention sweep on sleep/wake", prefs.antiRetentionEnabled)
        secTheme.addView(swAntiRetention)
        secTheme.addView(segmentedRow(
            title = "Clock Style",
            options = listOf("Swiss" to "swiss", "Mono" to "mono", "Hairline" to "hairline"),
            initial = selectedClockStyle
        ) { selectedClockStyle = it })
        secTheme.addView(segmentedRow(
            title = "Accent Theme",
            options = listOf("Brass" to "brass", "Ice" to "ice", "Emerald" to "emerald", "Paper" to "paper"),
            initial = selectedAccentTheme
        ) { selectedAccentTheme = it })
        if (actions.isNotEmpty()) {
            val pinOpts = mutableListOf("None" to "")
            actions.take(3).forEach { a -> pinOpts.add(a.name.take(10) to a.id) }
            secTheme.addView(segmentedRow(
                title = "Pinned Quick Deck Action",
                options = pinOpts,
                initial = if (pinOpts.any { it.second == selectedPinnedAction }) selectedPinnedAction else ""
            ) { selectedPinnedAction = it })
        }
        sheet.container.addView(secTheme)

        // ---- 2. Display & Cycling ----
        var clockHoldSec = prefs.clockDurSec
        var weatherHoldSec = prefs.wxDurSec
        var sleepStart = prefs.sleepStartMin
        var sleepEnd = prefs.sleepEndMin
        fun hm(m: Int) = String.format(Locale.US, "%02d:%02d", m / 60, m % 60)
        sheet.container.addView(PanelSheet.sectionTitle(context, "Display & Cycling", topDp = 4))
        val secDisplay = bentoCard()
        secDisplay.addView(stepperRow({ "Clock hold: ${clockHoldSec}s" }) { dir ->
            val delta = if (dir > 0) (if (clockHoldSec < 30) 5 else 15) else (if (clockHoldSec <= 30) -5 else -15)
            clockHoldSec = (clockHoldSec + delta).coerceIn(5, 300)
        })
        secDisplay.addView(stepperRow({ "Weather hold: ${weatherHoldSec}s" }) { dir ->
            val delta = if (dir > 0) (if (weatherHoldSec < 30) 5 else 15) else (if (weatherHoldSec <= 30) -5 else -15)
            weatherHoldSec = (weatherHoldSec + delta).coerceIn(5, 180)
        })
        val swShowSec = sw("Show seconds", prefs.showSeconds)
        val swNightLock = sw("Night clock lock: clock screen during deep sleep", prefs.nightLockClock)
        val swNightBlackout = sw("Night blackout: black screen during deep sleep", prefs.nightBlackout)
        val swSensorDim = sw("Sensor auto-dim: auto brightness", prefs.sensorDimEnabled)
        listOf(swShowSec, swNightLock, swNightBlackout, swSensorDim).forEach { secDisplay.addView(it) }
        secDisplay.addView(stepperRow({
            "Deep sleep starts: ${hm(sleepStart)}" + if (sleepStart == sleepEnd) " (off)" else ""
        }) { dir ->
            sleepStart = (sleepStart + dir * 30 + 1440) % 1440
        })
        secDisplay.addView(stepperRow({ "Deep sleep ends: ${hm(sleepEnd)}" }) { dir ->
            sleepEnd = (sleepEnd + dir * 30 + 1440) % 1440
        })
        sheet.container.addView(secDisplay)

        // ---- 2. Voice & Language ----
        var selectedLang = prefs.language
        var selectedSensitivity = prefs.wakeSensitivity
        sheet.container.addView(PanelSheet.sectionTitle(context, "Voice & Language", topDp = 4))
        val secVoice = bentoCard()
        secVoice.addView(segmentedRow(
            title = "Language",
            options = listOf("English" to "en", "Deutsch" to "de"),
            initial = selectedLang
        ) { selectedLang = it })
        secVoice.addView(segmentedRow(
            title = "Wake sensitivity",
            options = listOf("Strict" to "low", "Normal" to "normal", "High" to "high"),
            initial = selectedSensitivity
        ) { selectedSensitivity = it })
        var selectedAvatar = prefs.avatar
        secVoice.addView(AvatarPicker.row(context, selectedAvatar) { selectedAvatar = it })
        val swVoice = sw("Voice assistant (microphone on)", prefs.voiceEnabled)
        val swWakeWord = sw("Listen for wake word: Hey Polaris" + if (wakeStatus.isNotBlank()) " ($wakeStatus)" else "", prefs.wakeWordEnabled)
        val swVoiceSleep = sw("Wake word off during deep sleep", prefs.voiceMuteInSleep)
        val swTts = sw("Speak replies: TTS" + if (voiceStatus.isNotBlank()) " ($voiceStatus)" else "", prefs.speakReplies)
        val swBrief = sw("Morning briefing on wake", prefs.morningBriefing)
        val swFollow = sw("Follow-up listening after replies", prefs.followUp)
        val swShareAudio = sw("Share wake audio clips for diagnostics", prefs.shareWakeAudio)
        fun syncVoiceEnabled() {
            listOf(swWakeWord, swVoiceSleep, swBrief, swFollow, swShareAudio).forEach { it.isEnabled = swVoice.isChecked }
        }
        syncVoiceEnabled()
        swVoice.setOnCheckedChangeListener { _, _ -> syncVoiceEnabled() }
        listOf(swVoice, swWakeWord, swVoiceSleep, swTts, swBrief, swFollow, swShareAudio).forEach { secVoice.addView(it) }

        var leaveDelay = prefs.leaveDelayMin
        secVoice.addView(TextView(context).apply {
            text = "Leaving checklist"
            textSize = 12f
            setTextColor(col(R.color.fg_muted))
            setPadding(0, dp(10), 0, dp(6))
        })
        val editLeaveChecklist = EditText(context).apply {
            setText(prefs.leaveChecklist)
            hint = "Wallet, phone, keys"
            textSize = 13f
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT
            setTextColor(col(R.color.fg_primary))
            setHintTextColor(col(R.color.fg_muted))
            setBackgroundResource(R.drawable.bg_dialog_input)
            setPadding(dp(10), 0, dp(10), 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(40)
            ).apply {
                bottomMargin = dp(4)
            }
        }
        secVoice.addView(editLeaveChecklist)
        secVoice.addView(stepperRow({ "Lights off after: $leaveDelay min" }) { dir ->
            leaveDelay = (leaveDelay + dir).coerceIn(1, 60)
        })

        sheet.container.addView(secVoice)

        // ---- Leaving & coming back (v4.3.0) ----
        sheet.container.addView(PanelSheet.sectionTitle(context, context.getString(R.string.routine_title), topDp = 4))
        val secRoutines = bentoCard()
        sheet.container.addView(secRoutines)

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

        if (prefs.isDev) {
            voiceLabSection = VoiceLabSection(context, repository) { msg ->
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }.also { it.build(sheet.container) }
        }

        // ---- 3. Commute & Transit ----
        var tStart = prefs.transitStartHour
        var tEnd = prefs.transitEndHour
        var selectedPace = prefs.walkPace
        sheet.container.addView(PanelSheet.sectionTitle(context, "Commute & Transit", topDp = 4))
        val secCommute = bentoCard()
        secCommute.addView(stepperRow({ "Transit window start: $tStart:00" }) { dir ->
            tStart = (tStart + dir).coerceIn(0, 24)
        })
        secCommute.addView(stepperRow({ "Transit window end: $tEnd:00" }) { dir ->
            tEnd = (tEnd + dir).coerceIn(0, 24)
        })
        secCommute.addView(segmentedRow(
            title = "Walking pace",
            options = listOf("Relaxed" to "relaxed", "Normal" to "normal", "Brisk" to "brisk"),
            initial = selectedPace
        ) { selectedPace = it })

        val setupBtn = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_pill)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(36)
            ).apply {
                topMargin = dp(8)
            }
            setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                saved = true
                sheet.dismiss()
                onRunSetup()
            }
        }
        setupBtn.addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_expand)
            ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(col(R.color.accent)))
            layoutParams = LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(8) }
        })
        setupBtn.addView(TextView(context).apply {
            text = "Run Setup Wizard ›"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(col(R.color.accent))
        })
        secCommute.addView(setupBtn)
        sheet.container.addView(secCommute)

        // ---- 4. Server & Connection ----
        sheet.container.addView(PanelSheet.sectionTitle(context, "Server & Connection", topDp = 4))
        val secServer = bentoCard()
        secServer.addView(TextView(context).apply {
            text = "Polaris URL"
            textSize = 12f
            setTextColor(col(R.color.fg_muted))
            setPadding(0, 0, 0, dp(6))
        })
        val urlRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val editUrl = EditText(context).apply {
            setText(prefs.serverUrl)
            hint = "https://polaris.tailnet.ts.net"
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setTextColor(col(R.color.fg_primary))
            setHintTextColor(col(R.color.fg_muted))
            setBackgroundResource(R.drawable.bg_dialog_input)
            setPadding(dp(10), 0, dp(10), 0)
        }
        val testResultTv = TextView(context).apply {
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            visibility = View.GONE
            setPadding(0, dp(6), 0, 0)
        }
        val btnTest = PanelSheet.pill(context, "Test", active = true) {
            testResultTv.visibility = View.VISIBLE
            testResultTv.setTextColor(col(R.color.fg_muted))
            testResultTv.text = "Testing HTTPS connection…"
            repository.testConnectionAsync(editUrl.text.toString()) { ok, msg ->
                mainHandler.post {
                    testResultTv.setTextColor(col(if (ok) R.color.emerald else R.color.danger_text))
                    testResultTv.text = msg
                }
            }
        }.apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14), 0, dp(14), 0)
        }
        urlRow.addView(editUrl, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(8) })
        urlRow.addView(btnTest, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)))
        secServer.addView(urlRow)
        secServer.addView(testResultTv)

        val swOpenMeteo = sw("Open-Meteo offline weather fallback", prefs.fallbackOpenMeteo)
        val deviceRow = TextView(context).apply {
            text = "Device ID: ${prefs.deviceId}"
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            setTextColor(col(R.color.fg_muted))
            setPadding(0, dp(8), 0, dp(2))
        }
        val swBoot = sw("Launch on boot", prefs.autoStartOnBoot)
        val swTelemetry = sw("Report battery & lux telemetry", prefs.telemetryEnabled)
        val channelText = if (updateChannel.equals("dev", ignoreCase = true) || prefs.updateChannel == "dev") {
            "Updates: test channel"
        } else {
            "Updates: stable"
        }
        val channelRow = TextView(context).apply {
            text = channelText
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(col(R.color.fg_muted))
            setPadding(0, dp(4), 0, dp(6))
        }
        val pinLabel = TextView(context).apply {
            text = "Settings unlock PIN (4 digits)"
            textSize = 12f
            setTextColor(col(R.color.fg_muted))
            setPadding(0, dp(6), 0, dp(4))
        }
        val editPin = EditText(context).apply {
            setText(prefs.settingsPin)
            hint = "2580"
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(col(R.color.fg_primary))
            setHintTextColor(col(R.color.fg_muted))
            setBackgroundResource(R.drawable.bg_dialog_input)
            setPadding(dp(10), 0, dp(10), 0)
            filters = arrayOf(android.text.InputFilter.LengthFilter(4))
            layoutParams = LinearLayout.LayoutParams(dp(110), dp(38))
        }
        secServer.addView(swOpenMeteo)
        secServer.addView(deviceRow)
        secServer.addView(channelRow)
        secServer.addView(swBoot)
        secServer.addView(swTelemetry)
        secServer.addView(pinLabel)
        secServer.addView(editPin)
        sheet.container.addView(secServer)

        // ---- About ----
        sheet.container.addView(PanelSheet.sectionTitle(context, "About", topDp = 4))
        val secAbout = bentoCard()
        secAbout.addView(TextView(context).apply {
            text = "Quiet Panel $verText"
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            setTextColor(col(R.color.fg_soft))
        })
        if (prefs.lastUpdateNotes.isNotBlank()) {
            secAbout.addView(TextView(context).apply {
                text = prefs.lastUpdateNotes
                textSize = 11.5f
                setTextColor(col(R.color.fg_muted))
                setPadding(0, dp(4), 0, 0)
            })
        }
        sheet.container.addView(secAbout)

        val adminMode = prefs.accountMode
        if (adminMode != null) {
            val modeLabel = if (adminMode == "dev") "Developer" else "Casual"
            val modeReadOnly = TextView(context).apply {
                text = context.getString(R.string.mode_admin_set, modeLabel)
                textSize = 12f
                typeface = Typeface.MONOSPACE
                setTextColor(col(R.color.fg_muted))
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    topMargin = dp(8)
                    bottomMargin = dp(6)
                }
            }
            sheet.container.addView(modeReadOnly)
        } else {
            val modePill = PanelSheet.pill(context, "Mode: Developer ⇄ Everyday", active = false) {
                val next = if (prefs.isDev) "casual" else "dev"
                prefs.mode = next
                repository.setDevicePrefsAsync(JSONObject().put("mode", next))
                Toast.makeText(
                    context,
                    if (next == "dev") "Developer mode enabled" else "Everyday mode enabled",
                    Toast.LENGTH_SHORT
                ).show()
                saved = true
                sheet.dismiss()
                onSaved()
            }.apply {
                textSize = 11.5f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    topMargin = dp(8)
                    bottomMargin = dp(6)
                }
            }
            sheet.container.addView(modePill)
        }

        // Sticky Bottom Save / Cancel Bar
        val footerBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val cancelBtn = PanelSheet.pill(context, context.getString(R.string.btn_cancel), active = false) {
            sheet.dismiss()
        }.apply {
            setPadding(dp(16), 0, dp(16), 0)
        }
        val saveBtn = PanelSheet.pill(context, context.getString(R.string.btn_save), active = true) {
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

            saved = true
            sheet.dismiss()
            onSaved()
        }.apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(20), 0, dp(20), 0)
        }
        footerBar.addView(cancelBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)).apply { marginEnd = dp(8) })
        footerBar.addView(saveBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)))
        sheet.setFooter(footerBar)

        sheet.dialog.show()
    }
}
