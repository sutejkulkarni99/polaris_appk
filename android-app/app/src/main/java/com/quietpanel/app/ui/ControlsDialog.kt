package com.quietpanel.app.ui

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.DataSource
import com.quietpanel.app.data.PanelPrefs
import com.quietpanel.app.data.PanelSummary
import com.quietpanel.app.databinding.DialogControlsBinding
import com.quietpanel.app.sensor.AmbientBrightnessController
import com.quietpanel.app.sensor.BatterySafetyMonitor
import java.util.Locale

class ControlsDialog(
    private val context: Context,
    private val prefs: PanelPrefs,
    private val onSwitchScene: () -> Unit,
    private val onCycleOrientation: () -> Unit,
    private val onOpenSlideshow: () -> Unit,
    private val onOpenSmartHome: () -> Unit,
    private val onOpenSettings: () -> Unit,
    private val onRefreshNow: () -> Unit,
    private val onPreferencesChanged: () -> Unit,
    private val appVersion: String = "",
    private val isUpdateAvailable: (String) -> Boolean = { false },
    private val onInstallUpdate: () -> Unit = {},
    private val onOpenTimers: () -> Unit = {},
    private val onOpenShopping: () -> Unit = {},
    private val onOpenHealth: () -> Unit = {}
) {

    private var dialog: Dialog? = null
    private var binding: DialogControlsBinding? = null
    private val handler = Handler(Looper.getMainLooper())
    private val autoDismissRunnable = Runnable { dismiss() }

    private val orientLabels = arrayOf("Auto", "Landscape", "Portrait", "Rev Land")

    fun show(
        currentScene: ClockWeatherController.Scene,
        light: AmbientBrightnessController.LightState,
        battery: BatterySafetyMonitor.BatteryState,
        summary: PanelSummary?
    ) {
        dismiss()
        val b = DialogControlsBinding.inflate(LayoutInflater.from(context))
        binding = b

        val d = Dialog(context, R.style.Theme_QuietPanel_Dialog).apply {
            setContentView(b.root)
            setCanceledOnTouchOutside(true)
            window?.apply {
                setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
                setGravity(Gravity.TOP)
            }
        }
        dialog = d

        b.btnClose.setOnClickListener { dismiss() }
        b.btnSettings.setOnClickListener {
            dismiss()
            onOpenSettings()
        }
        b.btnReload.setOnClickListener {
            armAutoClose()
            onRefreshNow()
        }
        b.tileSlideshow.setOnClickListener {
            dismiss()
            onOpenSlideshow()
        }
        b.tileSmartHome.setOnClickListener {
            dismiss()
            onOpenSmartHome()
        }
        b.btnOpenTimers.setOnClickListener {
            dismiss()
            onOpenTimers()
        }
        b.btnOpenShopping.setOnClickListener {
            dismiss()
            onOpenShopping()
        }
        b.btnOpenHealth.setOnClickListener {
            dismiss()
            onOpenHealth()
        }
        b.tileOrientation.setOnClickListener {
            armAutoClose()
            prefs.orientationMode = (prefs.orientationMode + 1) % 4
            onCycleOrientation()
            syncUi(currentScene, light, battery, summary)
        }
        b.btnSwitchScene.setOnClickListener {
            dismiss()
            onSwitchScene()
        }
        b.btnAutoCycle.setOnClickListener {
            armAutoClose()
            prefs.autoCycle = !prefs.autoCycle
            onPreferencesChanged()
            syncUi(currentScene, light, battery, summary)
        }
        b.btnSecToggle.setOnClickListener {
            armAutoClose()
            prefs.showSeconds = !prefs.showSeconds
            onPreferencesChanged()
            syncUi(currentScene, light, battery, summary)
        }
        b.btnNightLock.setOnClickListener {
            armAutoClose()
            prefs.nightLockClock = !prefs.nightLockClock
            onPreferencesChanged()
            syncUi(currentScene, light, battery, summary)
        }
        b.btnSensorDim.setOnClickListener {
            armAutoClose()
            prefs.sensorDimEnabled = !prefs.sensorDimEnabled
            onPreferencesChanged()
            syncUi(currentScene, light, battery, summary)
        }

        bindRepeater(b.btnClkMinus) {
            stepDuration(isClock = true, dir = -1)
            syncUi(currentScene, light, battery, summary)
        }
        bindRepeater(b.btnClkPlus) {
            stepDuration(isClock = true, dir = 1)
            syncUi(currentScene, light, battery, summary)
        }
        bindRepeater(b.btnWxMinus) {
            stepDuration(isClock = false, dir = -1)
            syncUi(currentScene, light, battery, summary)
        }
        bindRepeater(b.btnWxPlus) {
            stepDuration(isClock = false, dir = 1)
            syncUi(currentScene, light, battery, summary)
        }

        syncUi(currentScene, light, battery, summary)
        d.setOnDismissListener {
            handler.removeCallbacks(autoDismissRunnable)
            binding = null
        }
        d.show()
        armAutoClose()
    }

    fun dismiss() {
        handler.removeCallbacks(autoDismissRunnable)
        dialog?.dismiss()
        dialog = null
    }

    private fun armAutoClose() {
        handler.removeCallbacks(autoDismissRunnable)
        handler.postDelayed(autoDismissRunnable, 14_000L)
    }

    private fun stepDuration(isClock: Boolean, dir: Int) {
        armAutoClose()
        if (isClock) {
            val cur = prefs.clockDurSec
            val delta = if (dir > 0) (if (cur < 30) 5 else if (cur < 120) 15 else 30) else (if (cur <= 30) -5 else if (cur <= 120) -15 else -30)
            prefs.clockDurSec = (cur + delta).coerceIn(5, 300)
        } else {
            val cur = prefs.wxDurSec
            val delta = if (dir > 0) (if (cur < 30) 5 else if (cur < 120) 15 else 30) else (if (cur <= 30) -5 else if (cur <= 120) -15 else -30)
            prefs.wxDurSec = (cur + delta).coerceIn(5, 180)
        }
        onPreferencesChanged()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun bindRepeater(btn: View, action: () -> Unit) {
        var repeating = false
        val repeatRunnable = object : Runnable {
            override fun run() {
                repeating = true
                action()
                handler.postDelayed(this, 130L)
            }
        }
        btn.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    repeating = false
                    handler.postDelayed(repeatRunnable, 360L)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(repeatRunnable)
                    if (!repeating && ev.actionMasked == MotionEvent.ACTION_UP) {
                        action()
                    }
                }
            }
            true
        }
    }

    private fun syncUi(
        currentScene: ClockWeatherController.Scene,
        light: AmbientBrightnessController.LightState,
        battery: BatterySafetyMonitor.BatteryState,
        summary: PanelSummary?
    ) {
        val b = binding ?: return
        val luxPart = if (light.lux != null) {
            val formatted = if (light.lux >= 10) "${light.lux.toInt()} lx" else String.format(Locale.US, "%.1f lx", light.lux)
            "$formatted · ${(light.screenBrightness * 100).toInt()}%"
        } else {
            "${if (light.isNight) "Night" else "Day"} · ${(light.screenBrightness * 100).toInt()}%"
        }
        val linkPart = when (summary?.source) {
            DataSource.POLARIS -> "Polaris"
            DataSource.OPEN_METEO -> "Open-Meteo"
            DataSource.CACHE -> "Cached"
            else -> "Offline"
        }
        val batPart = String.format(Locale.US, "%d%% %.0f°C", battery.levelPct, battery.tempC)
        val verPart = if (appVersion.isNotBlank()) " · v$appVersion" else ""
        val hasUpdate = summary != null && isUpdateAvailable(summary.latestVersion)
        val updPart = if (hasUpdate) " · ⬇ Update v${summary!!.latestVersion}" else ""
        b.ctrlStatusLine.text = "$luxPart · Bat $batPart · $linkPart$verPart$updPart"
        if (hasUpdate) {
            b.ctrlStatusLine.setTextColor(ContextCompat.getColor(context, R.color.accent))
            b.ctrlStatusLine.setOnClickListener {
                dismiss()
                onInstallUpdate()
            }
        } else {
            b.ctrlStatusLine.setTextColor(ContextCompat.getColor(context, R.color.fg_muted))
            b.ctrlStatusLine.setOnClickListener(null)
        }

        b.tileSlideSub.text = when {
            summary?.frameAlbumCount != null -> "${summary.frameAlbumCount} photos"
            !summary?.frameUrl.isNullOrBlank() -> "Ready"
            else -> "Not set"
        }
        val deviceCount = summary?.smartDevices?.size ?: 0
        b.tileHomeSub.text = if (deviceCount > 0) "$deviceCount devices" else "Standby"
        b.tileOrientSub.text = orientLabels[prefs.orientationMode]

        val downCount = summary?.downServices?.size ?: 0
        if (downCount > 0) {
            b.btnOpenHealth.text = "●  $downCount down"
            b.btnOpenHealth.setTextColor(ContextCompat.getColor(context, R.color.danger_text))
        } else {
            b.btnOpenHealth.text = "●  Health"
            b.btnOpenHealth.setTextColor(ContextCompat.getColor(context, R.color.fg_soft))
        }

        b.btnSwitchScene.text = if (currentScene == ClockWeatherController.Scene.CLOCK) "Show weather" else "Show clock"
        stylePill(b.btnAutoCycle, prefs.autoCycle, "Auto-cycle · ${if (prefs.autoCycle) "On" else "Paused"}")
        b.txtClkVal.text = formatDurationSec(prefs.clockDurSec)
        b.txtWxVal.text = formatDurationSec(prefs.wxDurSec)

        stylePill(b.btnSecToggle, prefs.showSeconds, "Seconds · ${if (prefs.showSeconds) "On" else "Off"}")
        stylePill(b.btnNightLock, prefs.nightLockClock, "Night · ${if (prefs.nightLockClock) "Clock" else "Cycle"}")
        stylePill(b.btnSensorDim, prefs.sensorDimEnabled, "Sensor · ${if (prefs.sensorDimEnabled) "Auto" else "Full"}")
    }

    private fun stylePill(tv: TextView, active: Boolean, label: String) {
        tv.text = label
        tv.setBackgroundResource(if (active) R.drawable.bg_pill_active else R.drawable.bg_pill)
        tv.setTextColor(ContextCompat.getColor(context, if (active) R.color.accent else R.color.fg_soft))
    }

    private fun formatDurationSec(sec: Int): String {
        return if (sec >= 60) {
            val m = sec / 60
            val r = sec % 60
            if (r == 0) "${m}m" else "${m}m ${r}s"
        } else {
            "${sec}s"
        }
    }
}
