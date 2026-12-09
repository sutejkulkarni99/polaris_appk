package com.quietpanel.app.ui

import android.app.Dialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.PanelPrefs
import com.quietpanel.app.data.PanelRepository
import com.quietpanel.app.databinding.DialogSettingsBinding

class SettingsDialog(
    private val context: Context,
    private val prefs: PanelPrefs,
    private val repository: PanelRepository,
    private val onSaved: () -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    fun show() {
        val b = DialogSettingsBinding.inflate(LayoutInflater.from(context))
        val dialog = Dialog(context, R.style.Theme_QuietPanel_Dialog).apply {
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
            prefs.standaloneCity = b.editCity.text.toString().ifBlank { "Munich" }
            prefs.standaloneLat = b.editLat.text.toString().ifBlank { "48.1351" }
            prefs.standaloneLon = b.editLon.text.toString().ifBlank { "11.5820" }
            prefs.telemetryEnabled = b.switchTelemetry.isChecked
            prefs.autoStartOnBoot = b.switchBootLaunch.isChecked
            val tempVal = b.editOverheatC.text.toString().toIntOrNull() ?: 39
            prefs.overheatTempC = tempVal.coerceIn(32, 50)

            dialog.dismiss()
            onSaved()
        }

        dialog.show()
    }
}
