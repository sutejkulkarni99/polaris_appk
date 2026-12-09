package com.quietpanel.app

import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.webkit.WebSettings
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.quietpanel.app.data.DataSource
import com.quietpanel.app.data.PanelPrefs
import com.quietpanel.app.data.PanelRepository
import com.quietpanel.app.data.PanelSummary
import com.quietpanel.app.databinding.ActivityMainBinding
import com.quietpanel.app.sensor.AmbientBrightnessController
import com.quietpanel.app.sensor.BatterySafetyMonitor
import com.quietpanel.app.ui.ClockWeatherController
import com.quietpanel.app.ui.ControlsDialog
import com.quietpanel.app.ui.SceneGestures
import com.quietpanel.app.ui.SettingsDialog
import com.quietpanel.app.ui.SmartHomeDialog
import java.util.Date

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: PanelPrefs
    private lateinit var repository: PanelRepository
    private lateinit var uiController: ClockWeatherController
    private lateinit var brightnessController: AmbientBrightnessController
    private lateinit var batteryMonitor: BatterySafetyMonitor
    private lateinit var controlsDialog: ControlsDialog

    private val mainHandler = Handler(Looper.getMainLooper())
    private var currentSummary: PanelSummary? = null
    private var lastTouchMs: Long = System.currentTimeMillis()
    private var slideshowActive: Boolean = false
    private var lastTelemetryMs: Long = 0L
    private var isDialogOpen: Boolean = false

    private val tickRunnable = object : Runnable {
        override fun run() {
            onSecondTick()
            mainHandler.postDelayed(this, 1000L)
        }
    }

    private val refreshRunnable = object : Runnable {
        override fun run() {
            refreshSummary()
            mainHandler.postDelayed(this, 60_000L)
        }
    }

    private val driftRunnable = object : Runnable {
        override fun run() {
            uiController.performOledNudge()
            mainHandler.postDelayed(this, 900_000L)
        }
    }

    @SuppressLint("ClickableViewAccessibility", "SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        applyImmersiveMode()

        prefs = PanelPrefs(this)
        repository = PanelRepository(this, prefs)
        uiController = ClockWeatherController(this, binding, prefs)

        brightnessController = AmbientBrightnessController(this, window) { light ->
            uiController.applyNightVisuals(light.isNight, light.visualDimAlpha)
        }

        batteryMonitor = BatterySafetyMonitor(this) { bat ->
            val overheat = bat.tempC >= prefs.overheatTempC
            brightnessController.setOverheatDim(overheat)
            updateTopBadges()
        }

        controlsDialog = ControlsDialog(
            context = this,
            prefs = prefs,
            onSwitchScene = {
                val next = if (uiController.currentScene == ClockWeatherController.Scene.CLOCK) {
                    ClockWeatherController.Scene.WEATHER
                } else {
                    ClockWeatherController.Scene.CLOCK
                }
                uiController.switchTo(next)
            },
            onCycleOrientation = { applyOrientation() },
            onOpenSlideshow = {
                if (!showSlideshow()) {
                    Toast.makeText(this, "Set Immich frame_url in Polaris to use slideshow", Toast.LENGTH_SHORT).show()
                }
            },
            onOpenSmartHome = {
                isDialogOpen = true
                SmartHomeDialog(
                    context = this,
                    repository = repository,
                    onBackToControls = {
                        isDialogOpen = false
                        openControls()
                    },
                    onRefreshNeeded = {
                        isDialogOpen = false
                        refreshSummary()
                    }
                ).show(currentSummary?.smartDevices.orEmpty())
            },
            onOpenSettings = {
                isDialogOpen = true
                SettingsDialog(this, prefs, repository) {
                    isDialogOpen = false
                    refreshSummary()
                }.show()
            },
            onRefreshNow = { refreshSummary() },
            onPreferencesChanged = {
                brightnessController.setAutoDimEnabled(prefs.sensorDimEnabled)
                uiController.forceRelayout()
                uiController.tickClock(Date())
                uiController.updateCycleThread()
            }
        )

        val gestures = SceneGestures(
            context = this,
            onToggleScene = {
                val next = if (uiController.currentScene == ClockWeatherController.Scene.CLOCK) {
                    ClockWeatherController.Scene.WEATHER
                } else {
                    ClockWeatherController.Scene.CLOCK
                }
                uiController.switchTo(next)
            },
            onOpenControls = { openControls() },
            onUserActivity = { lastTouchMs = System.currentTimeMillis() }
        )

        binding.driftContainer.setOnTouchListener(gestures)
        binding.handleTouchArea.setOnClickListener { openControls() }
        binding.topLeftBadge.setOnClickListener { refreshSummary() }

        binding.slideshowWebView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
        }
        binding.slideshowTouchScrim.setOnClickListener { hideSlideshow() }

        applyOrientation()
        repository.loadCachedPolaris()?.let {
            currentSummary = it
            uiController.bindSummary(it)
        }
    }

    override fun onResume() {
        super.onResume()
        applyImmersiveMode()
        brightnessController.start(prefs.sensorDimEnabled)
        batteryMonitor.start()
        mainHandler.removeCallbacks(tickRunnable)
        mainHandler.removeCallbacks(refreshRunnable)
        mainHandler.removeCallbacks(driftRunnable)
        mainHandler.post(tickRunnable)
        mainHandler.post(refreshRunnable)
        mainHandler.postDelayed(driftRunnable, 900_000L)
    }

    override fun onPause() {
        super.onPause()
        brightnessController.stop()
        batteryMonitor.stop()
        mainHandler.removeCallbacks(tickRunnable)
        mainHandler.removeCallbacks(refreshRunnable)
        mainHandler.removeCallbacks(driftRunnable)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            isDialogOpen = false
            applyImmersiveMode()
        }
    }

    private fun onSecondTick() {
        uiController.tickClock(Date())
        brightnessController.recompute(snap = false)

        val light = brightnessController.currentLightState()
        val nightPaused = light.isNight && prefs.nightLockClock && uiController.currentScene == ClockWeatherController.Scene.CLOCK

        if (prefs.autoCycle && !slideshowActive && !isDialogOpen && !nightPaused) {
            uiController.elapsedSec++
            val limit = if (uiController.currentScene == ClockWeatherController.Scene.CLOCK) {
                prefs.clockDurSec
            } else {
                prefs.wxDurSec
            }
            if (uiController.elapsedSec >= limit) {
                val next = if (uiController.currentScene == ClockWeatherController.Scene.CLOCK) {
                    ClockWeatherController.Scene.WEATHER
                } else {
                    ClockWeatherController.Scene.CLOCK
                }
                uiController.switchTo(next)
            } else {
                uiController.updateCycleThread()
            }
        }

        val frameUrl = currentSummary?.frameUrl.orEmpty()
        val idleSec = currentSummary?.idleSeconds ?: 120
        if (!slideshowActive && frameUrl.isNotBlank() && (System.currentTimeMillis() - lastTouchMs) > idleSec * 1000L) {
            showSlideshow()
        }

        // Report battery & lux telemetry back to Polaris every 60s
        if (System.currentTimeMillis() - lastTelemetryMs > 60_000L) {
            lastTelemetryMs = System.currentTimeMillis()
            val bat = batteryMonitor.latestState
            repository.postTelemetryAsync(light.lux, bat.levelPct, bat.tempC, bat.isPlugged)
        }
    }

    private fun refreshSummary() {
        repository.fetchSummaryAsync { outcome ->
            mainHandler.post {
                outcome.summary?.let { sum ->
                    currentSummary = sum
                    brightnessController.updateHubLux(sum.hubLux)
                    uiController.bindSummary(sum)
                }
                updateTopBadges(outcome.errorMessage)
            }
        }
    }

    private fun updateTopBadges(errorMsg: String? = null) {
        val bat = batteryMonitor.latestState
        val overheating = bat.tempC >= prefs.overheatTempC

        if (overheating) {
            binding.topLeftBadge.visibility = View.VISIBLE
            binding.topLeftBadge.text = "Warm ${bat.tempC.toInt()}°C · Dimmed"
        } else if (!errorMsg.isNullOrBlank() && currentSummary?.source != DataSource.OPEN_METEO) {
            binding.topLeftBadge.visibility = View.VISIBLE
            binding.topLeftBadge.text = errorMsg
        } else {
            binding.topLeftBadge.visibility = View.GONE
        }

        val downCount = currentSummary?.downServices?.size ?: 0
        if (downCount > 0) {
            binding.topRightAlert.visibility = View.VISIBLE
            binding.topRightAlert.text = "● $downCount down"
        } else {
            binding.topRightAlert.visibility = View.GONE
        }
    }

    private fun openControls() {
        isDialogOpen = true
        controlsDialog.show(
            currentScene = uiController.currentScene,
            light = brightnessController.currentLightState(),
            battery = batteryMonitor.latestState,
            summary = currentSummary
        )
    }

    private fun showSlideshow(): Boolean {
        val base = currentSummary?.frameUrl.orEmpty()
        if (base.isBlank()) return false
        val sep = if (base.contains("?")) "&" else "?"
        val layoutParam = if (binding.rootContainer.width > binding.rootContainer.height) "landscape" else "portrait"
        val url = "$base${sep}layout=$layoutParam"
        if (binding.slideshowWebView.url != url) {
            binding.slideshowWebView.loadUrl(url)
        }
        binding.slideshowOverlay.visibility = View.VISIBLE
        slideshowActive = true
        binding.slideshowHint.alpha = 1f
        mainHandler.postDelayed({
            binding.slideshowHint.animate().alpha(0f).setDuration(400L).start()
        }, 2400L)
        return true
    }

    private fun hideSlideshow() {
        binding.slideshowOverlay.visibility = View.GONE
        slideshowActive = false
        lastTouchMs = System.currentTimeMillis()
    }

    private fun applyOrientation() {
        requestedOrientation = when (prefs.orientationMode) {
            1 -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            2 -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            3 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun applyImmersiveMode() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowCompat.getInsetsController(window, binding.root)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }
}
