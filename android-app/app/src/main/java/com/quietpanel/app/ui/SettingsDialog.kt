package com.quietpanel.app.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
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
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.PanelPrefs
import com.quietpanel.app.data.PanelRepository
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
    private val onInstallUpdate: () -> Unit = {},
    private val onDismissed: () -> Unit = {},
    private val onSaved: () -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeSheet: PanelSheet.SheetHandle? = null

    private fun dp(v: Int): Int = PanelSheet.dp(context, v)
    private fun col(id: Int): Int = ContextCompat.getColor(context, id)

    fun show() {
        activeSheet?.dismiss()
        var saved = false
        lateinit var sheet: PanelSheet.SheetHandle
        sheet = PanelSheet.create(
            context = context,
            onDismissed = {
                activeSheet = null
                if (!saved) onDismissed()
            }
        )
        activeSheet = sheet

        val verText = if (repository.appVersion.isNotBlank()) "v${repository.appVersion}" else "Panel"
        sheet.container.addView(
            PanelSheet.header(
                context = context,
                title = "Settings",
                subtitle = "${prefs.deviceId} · $verText",
                onClose = { sheet.dismiss() }
            )
        )

        if (repository.isUpdateAvailable(latestVersion)) {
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
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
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
                    setOnClickListener {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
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

        // ---- 1. Display & Cycling ----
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
        val swVoice = sw("Voice assistant (microphone on)", prefs.voiceEnabled)
        val swWakeWord = sw("Listen for wake word: Hey Polaris" + if (wakeStatus.isNotBlank()) " ($wakeStatus)" else "", prefs.wakeWordEnabled)
        val swVoiceSleep = sw("Wake word off during deep sleep", prefs.voiceMuteInSleep)
        val swTts = sw("Speak replies: TTS" + if (voiceStatus.isNotBlank()) " ($voiceStatus)" else "", prefs.speakReplies)
        val swBrief = sw("Morning briefing on wake", prefs.morningBriefing)
        val swFollow = sw("Follow-up listening after replies", prefs.followUp)
        fun syncVoiceEnabled() {
            listOf(swWakeWord, swVoiceSleep, swBrief, swFollow).forEach { it.isEnabled = swVoice.isChecked }
        }
        syncVoiceEnabled()
        swVoice.setOnCheckedChangeListener { _, _ -> syncVoiceEnabled() }
        listOf(swVoice, swWakeWord, swVoiceSleep, swTts, swBrief, swFollow).forEach { secVoice.addView(it) }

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

        if (prefs.isDev) {
            VoiceLabSection(context, repository) { msg ->
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }.build(sheet.container)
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
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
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
        secServer.addView(swOpenMeteo)
        secServer.addView(deviceRow)
        secServer.addView(swBoot)
        secServer.addView(swTelemetry)
        sheet.container.addView(secServer)

        // Bottom Save / Cancel Row
        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
            }
        }
        val cancelBtn = PanelSheet.pill(context, "Cancel", active = false) {
            sheet.dismiss()
        }.apply {
            setPadding(dp(16), 0, dp(16), 0)
        }
        val saveBtn = PanelSheet.pill(context, "Save", active = true) {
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
            prefs.voiceEnabled = swVoice.isChecked
            prefs.wakeWordEnabled = swWakeWord.isChecked
            prefs.voiceMuteInSleep = swVoiceSleep.isChecked
            prefs.speakReplies = swTts.isChecked
            prefs.morningBriefing = swBrief.isChecked
            prefs.followUp = swFollow.isChecked
            prefs.leaveChecklist = newChecklist
            prefs.leaveDelayMin = leaveDelay

            prefs.transitStartHour = tStart
            prefs.transitEndHour = tEnd
            prefs.walkPace = selectedPace

            prefs.serverUrl = editUrl.text.toString()
            prefs.fallbackOpenMeteo = swOpenMeteo.isChecked
            prefs.autoStartOnBoot = swBoot.isChecked
            prefs.telemetryEnabled = swTelemetry.isChecked

            if (paceChanged || langChanged || leaveChanged) {
                repository.setDevicePrefsAsync(
                    JSONObject()
                        .put("pace", selectedPace)
                        .put("lang", selectedLang)
                        .put("leave_checklist", prefs.leaveChecklist)
                        .put("leave_delay_min", prefs.leaveDelayMin)
                )
            }

            saved = true
            sheet.dismiss()
            onSaved()
        }.apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(20), 0, dp(20), 0)
        }
        actions.addView(cancelBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)).apply { marginEnd = dp(8) })
        actions.addView(saveBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)))
        sheet.container.addView(actions)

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
                topMargin = dp(12)
            }
        }
        sheet.container.addView(modePill)

        sheet.dialog.show()
    }
}
