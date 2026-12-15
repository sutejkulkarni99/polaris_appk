package com.quietpanel.app.ui

import android.app.Dialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.PanelPrefs
import com.quietpanel.app.data.PanelRepository
import com.quietpanel.app.databinding.DialogSettingsBinding

class SettingsDialog(
    private val context: Context,
    private val prefs: PanelPrefs,
    private val repository: PanelRepository,
    private val wakeStatus: String = "",
    private val voiceStatus: String = "",
    private val onRunSetup: () -> Unit = {},
    private val latestVersion: String = "",
    private val onInstallUpdate: () -> Unit = {},
    private val onSaved: () -> Unit
) {
    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()

    private fun sw(label: String, checked: Boolean): SwitchCompat = SwitchCompat(context).apply {
        text = label
        isChecked = checked
        textSize = 13f
        setTextColor(ContextCompat.getColor(context, R.color.fg_soft))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
    }

    private fun field(hint: String, value: String, numeric: Boolean): EditText = EditText(context).apply {
        setText(value)
        this.hint = hint
        textSize = 13f
        setSingleLine(true)
        inputType = if (numeric) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL else InputType.TYPE_CLASS_TEXT
        setTextColor(ContextCompat.getColor(context, R.color.fg_primary))
        setHintTextColor(ContextCompat.getColor(context, R.color.fg_muted))
        setBackgroundResource(R.drawable.bg_dialog_input)
        setPadding(dp(10), 0, dp(10), 0)
    }

    private fun label(text: String, top: Int = 14): TextView = TextView(context).apply {
        this.text = text
        textSize = 12f
        setTextColor(ContextCompat.getColor(context, R.color.fg_muted))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private var dialogRef: Dialog? = null

    fun show() {
        val b = DialogSettingsBinding.inflate(LayoutInflater.from(context))
        val dialog = Dialog(context, R.style.Theme_QuietPanel_Dialog).also { dialogRef = it }.apply {
            setContentView(b.root)
            setCanceledOnTouchOutside(true)
            window?.apply {
                setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
                setGravity(Gravity.TOP)
            }
        }

        b.editServerUrl.setText(prefs.serverUrl)
        b.switchOpenMeteo.isChecked = prefs.fallbackOpenMeteo
        b.editCity.setText(prefs.standaloneCity)
        b.editLat.setText(prefs.standaloneLat)
        b.editLon.setText(prefs.standaloneLon)
        b.switchTelemetry.isChecked = prefs.telemetryEnabled
        b.switchBootLaunch.isChecked = prefs.autoStartOnBoot
        b.editOverheatC.setText(prefs.overheatTempC.toString())

        // ---- v2 section, built in code and inserted above the Cancel/Save row ----
        val content = (b.root.getChildAt(0) as ScrollView).getChildAt(0) as LinearLayout
        val v2 = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val hasUpdate = repository.isUpdateAvailable(latestVersion)
        v2.addView(label("App: v${repository.appVersion}" + (if (hasUpdate) " · Update v$latestVersion ready" else " · up to date")))
        if (hasUpdate) {
            v2.addView(TextView(context).apply {
                text = "⬇ Download & install v$latestVersion ›"
                textSize = 14f
                setTextColor(ContextCompat.getColor(context, R.color.accent))
                setPadding(0, dp(8), 0, dp(8))
                setOnClickListener { dialogRef?.dismiss(); onInstallUpdate() }
            })
        }
        v2.addView(label("Setup: ${prefs.deviceId} · ${if (prefs.profile == "local") "Local voice" else "Thin"} · " +
            (if (prefs.fixedPosition) "fixed position" else "follows device") + (if (prefs.room.isNotBlank()) " · room ${prefs.room}" else "")))
        v2.addView(label("Speech: $voiceStatus", top = 2))
        v2.addView(TextView(context).apply {
            text = "Run setup again ›"; textSize = 14f
            setTextColor(ContextCompat.getColor(context, R.color.accent))
            setPadding(0, dp(8), 0, dp(4))
            setOnClickListener { dialogRef?.dismiss(); onRunSetup() }
        })
        v2.addView(label("Voice & identity"))
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
        }
        val editDevice = field("Device ID (e.g. op6t)", prefs.deviceId, false).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1.4f).apply { marginEnd = dp(6) }
        }
        val editWake = field("Wake strictness 0.3–0.9", prefs.wakeThreshold.toString(), true).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
        }
        row.addView(editDevice); row.addView(editWake)
        v2.addView(row)
        val swVoice = sw("Voice: mic button + hand wave", prefs.voiceEnabled)
        val swWake = sw("Hands-free wake word ($wakeStatus)", prefs.wakeWordEnabled)
        val swLead = sw("Strict: only \"Hey / Hello / OK Polaris\" (fewer false wakes)", prefs.wakeNeedsLead)
        val swSpeak = sw("Speak replies & announcements", prefs.speakReplies)
        val swWave = sw("Hand wave over proximity sensor starts listening", prefs.proximityWave)
        val swLoc = sw("Use location (position from setup) for weather, city & departures", prefs.useLocation)
        val swFollow = sw("Follow-up: listen again when Polaris asks a question", prefs.followUp)
        val swBrief = sw("Morning briefing on the first wave after 06:00", prefs.morningBriefing)
        val swBlackout = sw("Night blackout: pure black screen at night (wave or tap to peek 15s)", prefs.nightBlackout)
        listOf(swVoice, swWake, swLead, swSpeak, swFollow, swWave, swBrief, swBlackout, swLoc).forEach { v2.addView(it) }

        v2.addView(label("Departures screen in the rotation (hours, 0–24). Same value = off, 0 and 24 = all day"))
        val trow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
        }
        val editTStart = field("From (6)", prefs.transitStartHour.toString(), true).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) }
        }
        val editTEnd = field("Until (10)", prefs.transitEndHour.toString(), true).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) }
        }
        val editTDur = field("Show s (20)", prefs.transitDurSec.toString(), true).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
        }
        trow.addView(editTStart); trow.addView(editTEnd); trow.addView(editTDur)
        v2.addView(trow)
        v2.addView(label("Walking pace (walk times to stops)"))
        val rgPace = android.widget.RadioGroup(context).apply { orientation = android.widget.RadioGroup.HORIZONTAL }
        listOf("relaxed" to 301, "normal" to 302, "brisk" to 303).forEach { (name, id) ->
            rgPace.addView(android.widget.RadioButton(context).apply {
                text = name; this.id = id; textSize = 13f; setTextColor(ContextCompat.getColor(context, R.color.fg_soft))
            })
        }
        rgPace.check(when (prefs.walkPace) { "relaxed" -> 301; "brisk" -> 303; else -> 302 })
        v2.addView(rgPace)
        v2.addView(label("Voice language"))
        val rgLang = android.widget.RadioGroup(context).apply { orientation = android.widget.RadioGroup.HORIZONTAL }
        listOf("English" to 401, "Deutsch" to 402).forEach { (name, id) ->
            rgLang.addView(android.widget.RadioButton(context).apply {
                text = name; this.id = id; textSize = 13f; setTextColor(ContextCompat.getColor(context, R.color.fg_soft))
            })
        }
        rgLang.check(if (prefs.language == "de") 402 else 401)
        v2.addView(rgLang)
        v2.addView(label("Tips: 🚆 (bottom left) or long-press the mic = departures · tap the timer badge for time left, long-press to cancel.", top = 8))
        content.addView(v2, (content.childCount - 1).coerceAtLeast(0))

        b.btnTestConn.setOnClickListener {
            b.txtTestResult.visibility = View.VISIBLE
            b.txtTestResult.setTextColor(ContextCompat.getColor(context, R.color.fg_muted))
            b.txtTestResult.text = "Testing HTTPS MagicDNS connection..."
            repository.testConnectionAsync(b.editServerUrl.text.toString()) { ok, msg ->
                mainHandler.post {
                    b.txtTestResult.setTextColor(
                        ContextCompat.getColor(context, if (ok) R.color.emerald else R.color.danger_text)
                    )
                    b.txtTestResult.text = msg
                }
            }
        }

        b.btnCancelSettings.setOnClickListener { dialog.dismiss() }
        b.btnSaveSettings.setOnClickListener {
            prefs.serverUrl = b.editServerUrl.text.toString()
            prefs.fallbackOpenMeteo = b.switchOpenMeteo.isChecked
            prefs.standaloneCity = b.editCity.text.toString().ifBlank { "Erlangen" }
            prefs.standaloneLat = b.editLat.text.toString().ifBlank { "49.5897" }
            prefs.standaloneLon = b.editLon.text.toString().ifBlank { "11.0078" }
            prefs.telemetryEnabled = b.switchTelemetry.isChecked
            prefs.autoStartOnBoot = b.switchBootLaunch.isChecked
            val tempVal = b.editOverheatC.text.toString().toIntOrNull() ?: 39
            prefs.overheatTempC = tempVal.coerceIn(32, 50)
            prefs.deviceId = editDevice.text.toString()
            prefs.wakeThreshold = editWake.text.toString().toFloatOrNull() ?: 0.85f
            prefs.transitStartHour = editTStart.text.toString().toIntOrNull() ?: 6
            prefs.transitEndHour = editTEnd.text.toString().toIntOrNull() ?: 10
            prefs.transitDurSec = editTDur.text.toString().toIntOrNull() ?: 20
            prefs.morningBriefing = swBrief.isChecked
            val pace = when (rgPace.checkedRadioButtonId) { 301 -> "relaxed"; 303 -> "brisk"; else -> "normal" }
            val lang = if (rgLang.checkedRadioButtonId == 402) "de" else "en"
            val paceChanged = pace != prefs.walkPace
            val langChanged = lang != prefs.language
            prefs.walkPace = pace
            prefs.language = lang
            if (paceChanged || langChanged) {
                repository.setDevicePrefsAsync(org.json.JSONObject().put("pace", pace).put("lang", lang))
            }
            prefs.voiceEnabled = swVoice.isChecked
            prefs.wakeWordEnabled = swWake.isChecked
            prefs.wakeNeedsLead = swLead.isChecked
            prefs.speakReplies = swSpeak.isChecked
            prefs.proximityWave = swWave.isChecked
            prefs.useLocation = swLoc.isChecked
            prefs.followUp = swFollow.isChecked
            prefs.nightBlackout = swBlackout.isChecked

            dialog.dismiss()
            onSaved()
        }

        dialog.show()
    }
}
