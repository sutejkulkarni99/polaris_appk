package com.quietpanel.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.quietpanel.app.voice.LocationHelper
import com.quietpanel.app.voice.ProximityWave
import com.quietpanel.app.voice.VoiceController
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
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
import com.quietpanel.app.ui.AgendaDialog
import com.quietpanel.app.ui.ClockWeatherController
import com.quietpanel.app.ui.ControlsDialog
import com.quietpanel.app.ui.HealthDialog
import com.quietpanel.app.ui.SceneGestures
import com.quietpanel.app.ui.SettingsDialog
import com.quietpanel.app.ui.ShoppingDialog
import com.quietpanel.app.ui.SmartHomeDialog
import com.quietpanel.app.ui.TimerDialog
import com.quietpanel.app.ui.TransitBoard
import com.quietpanel.app.ui.SetupDialog
import org.json.JSONObject
import java.util.Calendar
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
    private var isVoiceRinging: Boolean = false

    // v2
    private lateinit var voice: VoiceController
    private lateinit var location: LocationHelper
    private lateinit var proximity: ProximityWave
    private var lastAnnounceId: String = ""
    private var lastLocationMs: Long = 0L
    private var permissionsAsked = false

    // v2.2 departures board
    private lateinit var transit: TransitBoard
    private var transitData: JSONObject? = null
    private var lastTransitFetchMs: Long = 0L
    private var transitFetching = false
    private var transitInRotation = false
    private var transitElapsed = 0
    private var transitManualUntil = 0L
    private var transitStop = ""
    private var transitArrivals = false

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
            uiController.applyNightVisuals(light.isNight, light.visualDimAlpha, light.isBlackout)
            if (::voice.isInitialized) voice.setNightMode(light.isNight, light.isBlackout)
        }

        batteryMonitor = BatterySafetyMonitor(this) { bat ->
            val overheat = bat.tempC >= prefs.overheatTempC
            brightnessController.setOverheatDim(overheat)
            updateTopBadges()
        }

        controlsDialog = ControlsDialog(
            context = this,
            prefs = prefs,
            appVersion = repository.appVersion,
            isUpdateAvailable = { repository.isUpdateAvailable(it) },
            onInstallUpdate = { downloadAndInstallUpdate() },
            onOpenTimers = { openTimers() },
            onOpenShopping = { openShopping() },
            onOpenHealth = { openHealth() },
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
                syncWakeOverride()
                SmartHomeDialog(
                    context = this,
                    repository = repository,
                    onBackToControls = {
                        isDialogOpen = false
                        syncWakeOverride()
                        openControls()
                    },
                    onRefreshNeeded = { refreshSummary() },
                    onDismissed = {
                        isDialogOpen = false
                        syncWakeOverride()
                    }
                ).show(currentSummary?.smartDevices.orEmpty(), currentSummary?.actions.orEmpty())
            },
            onOpenSettings = {
                isDialogOpen = true
                syncWakeOverride()
                SettingsDialog(
                    this,
                    prefs,
                    repository,
                    wakeStatus = voice.wakeStatus,
                    voiceStatus = voice.localStatus,
                    onRunSetup = { openSetup() },
                    latestVersion = currentSummary?.latestVersion.orEmpty(),
                    onInstallUpdate = { downloadAndInstallUpdate() }
                ) {
                    isDialogOpen = false
                    syncWakeOverride()
                    brightnessController.setNightBlackoutEnabled(prefs.nightBlackout)
                    voice.onSettingsChanged()
                    ensurePermissions(force = true)
                    location.refresh()
                    refreshSummary()
                }.show()
            },
            onRefreshNow = { refreshSummary() },
            onPreferencesChanged = {
                brightnessController.setAutoDimEnabled(prefs.sensorDimEnabled)
                brightnessController.setNightBlackoutEnabled(prefs.nightBlackout)
                uiController.forceRelayout()
                uiController.tickClock(Date())
                uiController.updateCycleThread()
            }
        )

        val gestures = SceneGestures(
            context = this,
            onToggleScene = {
                if (brightnessController.isBlackoutActive()) {
                    brightnessController.triggerTemporaryWake(15_000L)
                } else {
                    val next = if (uiController.currentScene == ClockWeatherController.Scene.CLOCK) {
                        ClockWeatherController.Scene.WEATHER
                    } else {
                        ClockWeatherController.Scene.CLOCK
                    }
                    uiController.switchTo(next)
                }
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

        location = LocationHelper(this, prefs)
        voice = VoiceController(
            activity = this,
            binding = binding,
            prefs = prefs,
            repository = repository,
            onActivity = {
                lastTouchMs = System.currentTimeMillis()
                if (slideshowActive) hideSlideshow()
            },
            onNeedPermission = { ensurePermissions(force = true) },
            onShowTransit = { arr, stop -> transitArrivals = arr; transitStop = stop; showTransitManual(refetch = true) },
            isPolarisOnline = { currentSummary?.source == DataSource.POLARIS },
            onRingingChanged = { ringing ->
                isVoiceRinging = ringing
                syncWakeOverride()
            },
            onShowShopping = { openShopping() }
        )
        brightnessController.setNightBlackoutEnabled(prefs.nightBlackout)
        proximity = ProximityWave(this) {
            lastTouchMs = System.currentTimeMillis()
            if (brightnessController.isBlackoutActive()) {
                brightnessController.triggerTemporaryWake(15_000L)
                return@ProximityWave
            }
            if (slideshowActive) hideSlideshow()
            if (!voice.onWave() && prefs.voiceEnabled) {
                if (briefingDue()) { prefs.lastBriefingDay = todayKey(); voice.briefing() }
                else voice.startListening("wave")
            }
        }
        binding.micButton.setOnClickListener { voice.startListening("tap") }
        binding.micButton.setOnLongClickListener { showTransitManual(); true }
        binding.timerBadge.setOnClickListener { openTimers() }
        binding.timerBadge.setOnLongClickListener { voice.onBadgeLongPress(); true }
        binding.topRightAlert.setOnClickListener { openHealth() }
        binding.clockInclude.clockEvent.setOnClickListener { openAgenda() }
        binding.voiceCard.setOnClickListener { voice.onCardTap() }

        transit = TransitBoard(this, binding.transitBoard, prefs, object : TransitBoard.Listener {
            override fun onSelectStop(key: String) { transitStop = key; touchTransit(); fetchTransitNow() }
            override fun onToggleArrivals() { transitArrivals = !transitArrivals; touchTransit(); fetchTransitNow() }
            override fun onSetPreferred(key: String) { touchTransit(); savePrefs(JSONObject().put("preferred", key)) }
            override fun onTogglePin(key: String) {
                touchTransit()
                val pins = transitData?.optJSONArray("nearby")?.let { arr ->
                    (0 until arr.length()).map { arr.getJSONObject(it) }.filter { it.optBoolean("pinned") }.map { it.optString("key") }
                }.orEmpty().toMutableList()
                if (key in pins) pins.remove(key) else pins.add(key)
                savePrefs(JSONObject().put("pins", org.json.JSONArray(pins)))
            }
            override fun onWalkOverride(key: String, minutes: Int) {
                touchTransit(); savePrefs(JSONObject().put("walk_override", JSONObject().put(key, minutes)))
            }
            override fun onClose() { endTransit() }
            override fun onInteraction() { touchTransit() }
        })
        binding.transitChip.setOnClickListener { transitStop = ""; showTransitManual(refetch = true) }

        applyOrientation()
        if (!prefs.setupDone) mainHandler.postDelayed({ openSetup() }, 800L)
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
        ensurePermissions(force = false)
        voice.onResume()
        if (prefs.proximityWave && prefs.voiceEnabled) proximity.start()
    }

    override fun onPause() {
        super.onPause()
        voice.onPause()
        proximity.stop()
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
            syncWakeOverride()
            applyImmersiveMode()
        }
    }

    private fun onSecondTick() {
        uiController.tickClock(Date())
        voice.tick()
        transitTick()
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
            if (transitInRotation) {
                // departures board is up as the 3rd screen
            } else if (uiController.elapsedSec >= limit && uiController.currentScene == ClockWeatherController.Scene.WEATHER &&
                inTransitWindow() && transitData != null) {
                transitInRotation = true
                transitElapsed = 0
                transitStop = ""; transitArrivals = false
                transit.bind(transitData, "", false)
                transit.show()
            } else if (uiController.elapsedSec >= limit) {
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

        if (slideshowActive && light.isNight) {
            hideSlideshow()
        }

        val frameUrl = currentSummary?.frameUrl.orEmpty()
        val idleSec = currentSummary?.idleSeconds ?: 120
        if (!slideshowActive && frameUrl.isNotBlank() && !light.isNight && !brightnessController.isBlackoutActive() &&
            !inTransitWindow() && !transit.isShowing &&
            (System.currentTimeMillis() - lastTouchMs) > idleSec * 1000L) {
            showSlideshow()
        }

        // Report battery & lux telemetry back to Polaris every 60s
        if (System.currentTimeMillis() - lastTelemetryMs > 60_000L) {
            lastTelemetryMs = System.currentTimeMillis()
            val bat = batteryMonitor.latestState
            repository.postTelemetryAsync(light.lux, bat.levelPct, bat.tempC, bat.isPlugged)
        }
    }

    private fun ensurePermissions(force: Boolean) {
        if (permissionsAsked && !force) return
        val wanted = mutableListOf<String>()
        if (prefs.voiceEnabled && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            wanted.add(Manifest.permission.RECORD_AUDIO)
        }
        if (prefs.useLocation && ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            wanted.add(Manifest.permission.ACCESS_FINE_LOCATION)
            wanted.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        permissionsAsked = true
        if (wanted.isNotEmpty()) ActivityCompat.requestPermissions(this, wanted.toTypedArray(), 42)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 42) {
            location.refresh()
            voice.onSettingsChanged()
            mainHandler.postDelayed({ refreshSummary() }, 1500L)
        }
    }

    private fun handleV2(sum: PanelSummary) {
        // remote reload: Polaris changes reload_token -> panel restarts its UI once
        if (sum.reloadToken.isNotBlank()) {
            val last = prefs.lastReloadToken
            prefs.lastReloadToken = sum.reloadToken
            if (last.isNotBlank() && last != sum.reloadToken) {
                mainHandler.postDelayed({ recreate() }, 500L)
                return
            }
        }
        val ann = sum.announce
        if (ann != null && ann.id != lastAnnounceId) {
            lastAnnounceId = ann.id
            if (slideshowActive) hideSlideshow()
            voice.playAnnouncement(ann)
        }
        voice.updateMicButton()
    }

    private fun refreshSummary() {
        if (System.currentTimeMillis() - lastLocationMs > 30 * 60_000L) {
            lastLocationMs = System.currentTimeMillis()
            location.refresh()
        }
        repository.fetchSummaryAsync { outcome ->
            mainHandler.post {
                outcome.summary?.let { sum ->
                    currentSummary = sum
                    brightnessController.updateHubLux(sum.hubLux)
                    uiController.bindSummary(sum)
                    if (sum.source == DataSource.POLARIS) handleV2(sum)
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

        binding.transitChip.visibility = if (prefs.serverUrl.isNotBlank()) View.VISIBLE else View.GONE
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
        syncWakeOverride()
        controlsDialog.show(
            currentScene = uiController.currentScene,
            light = brightnessController.currentLightState(),
            battery = batteryMonitor.latestState,
            summary = currentSummary
        )
    }

    private fun openTimers() {
        if (voice.dismissRingingIfActive()) return
        isDialogOpen = true
        syncWakeOverride()
        TimerDialog(
            context = this,
            keeper = voice.keeper,
            onChanged = { voice.tick() },
            onDismissed = {
                isDialogOpen = false
                syncWakeOverride()
            }
        ).show()
    }

    private fun openShopping() {
        isDialogOpen = true
        syncWakeOverride()
        ShoppingDialog(
            context = this,
            repository = repository,
            onDismissed = {
                isDialogOpen = false
                syncWakeOverride()
            }
        ).show()
    }

    private fun openHealth() {
        isDialogOpen = true
        syncWakeOverride()
        HealthDialog(
            context = this,
            repository = repository,
            onRefreshNow = { refreshSummary() },
            onDismissed = {
                isDialogOpen = false
                syncWakeOverride()
            }
        ).show(currentSummary, batteryMonitor.latestState, brightnessController.currentLightState())
    }

    private fun openAgenda() {
        isDialogOpen = true
        syncWakeOverride()
        val events = currentSummary?.todayEvents?.takeIf { it.isNotEmpty() }
            ?: listOfNotNull(currentSummary?.nextEvent)
        AgendaDialog(
            context = this,
            onPlanCommute = { loc -> voice.askTextQuestion("when should I leave for $loc") },
            onDismissed = {
                isDialogOpen = false
                syncWakeOverride()
            }
        ).show(events)
    }

    // ---------------- v2.2: departures board ----------------
    private fun inTransitWindow(): Boolean {
        val st = prefs.transitStartHour; val en = prefs.transitEndHour
        if (st == en) return false
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return if (st < en) h in st until en else (h >= st || h < en)
    }

    private fun transitTick() {
        val now = System.currentTimeMillis()
        val wanted = inTransitWindow() || transit.isShowing
        if (wanted && !transitFetching && now - lastTransitFetchMs > 60_000L && prefs.serverUrl.isNotBlank()) {
            transitFetching = true
            lastTransitFetchMs = now
            val stop = if (transit.isShowing) transitStop else ""
            val arr = transit.isShowing && transitArrivals
            repository.fetchTransitAsync(stop, arr) { data ->
                mainHandler.post {
                    transitFetching = false
                    if (data != null) transitData = data
                    if (transit.isShowing) transit.bind(transitData, transitStop, transitArrivals)
                }
            }
        }
        if (transitInRotation) {
            transitElapsed++
            if (transitElapsed >= prefs.transitDurSec || !inTransitWindow()) endTransit()
        } else if (transit.isShowing && transitManualUntil in 1L until now) {
            endTransit()
        }
    }

    private fun showTransitManual(refetch: Boolean = false) {
        if (slideshowActive) hideSlideshow()
        lastTouchMs = System.currentTimeMillis()
        transitManualUntil = System.currentTimeMillis() + 90_000L
        transitInRotation = false
        val dropCache = transitStop.isNotBlank() || transitArrivals || transitData == null
        val needFetch = dropCache || refetch
        transit.bind(if (dropCache) null else transitData, transitStop, transitArrivals, loading = needFetch)
        transit.show()
        if (needFetch) fetchTransitNow()
    }

    /** Any interaction keeps the board open (90 s) and stops the rotation timer. */
    private fun touchTransit() {
        lastTouchMs = System.currentTimeMillis()
        transitManualUntil = System.currentTimeMillis() + 90_000L
        transitInRotation = false
    }

    private fun fetchTransitNow() {
        transit.bind(transitData, transitStop, transitArrivals, loading = true)
        transitFetching = true
        lastTransitFetchMs = System.currentTimeMillis()
        repository.fetchTransitAsync(transitStop, transitArrivals) { data ->
            mainHandler.post {
                transitFetching = false
                if (data != null) transitData = data
                if (transit.isShowing) transit.bind(transitData, transitStop, transitArrivals)
            }
        }
    }

    private fun savePrefs(body: JSONObject) {
        repository.setDevicePrefsAsync(body) { _ -> mainHandler.post { if (transit.isShowing) fetchTransitNow() } }
    }

    private fun openSetup() {
        isDialogOpen = true
        syncWakeOverride()
        SetupDialog(this, prefs, repository, location) {
            isDialogOpen = false
            syncWakeOverride()
            voice.onSettingsChanged()
            ensurePermissions(force = true)
            transitData = null; lastTransitFetchMs = 0L
            refreshSummary()
        }.show()
    }

    private fun endTransit() {
        transit.hide()
        transitManualUntil = 0L
        transitStop = ""; transitArrivals = false
        if (transitInRotation) {
            transitInRotation = false
            uiController.switchTo(ClockWeatherController.Scene.CLOCK)
        }
        lastTouchMs = System.currentTimeMillis()
    }

    private fun todayKey(): String {
        val c = Calendar.getInstance()
        return "${c.get(Calendar.YEAR)}-${c.get(Calendar.DAY_OF_YEAR)}"
    }

    private fun briefingDue(): Boolean {
        if (!prefs.morningBriefing) return false
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return h in 6..11 && prefs.lastBriefingDay != todayKey()
    }

    private fun showSlideshow(): Boolean {
        val base = currentSummary?.frameUrl.orEmpty()
        if (base.isBlank()) return false
        val sep = if (base.contains("?")) "&" else "?"
        val layoutParam = if (binding.rootContainer.width > binding.rootContainer.height) "landscape" else "portrait"
        val url = "$base${sep}layout=$layoutParam"
        binding.slideshowWebView.onResume()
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
        binding.slideshowWebView.loadUrl("about:blank")
        binding.slideshowWebView.onPause()
    }

    private fun syncWakeOverride() {
        brightnessController.setForceWake(isDialogOpen || isVoiceRinging)
    }

    private fun downloadAndInstallUpdate() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            Toast.makeText(this, "Allow installing updates from Quiet Panel, then tap Update again", Toast.LENGTH_LONG).show()
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            } catch (_: Exception) {
            }
            return
        }
        Toast.makeText(this, "Downloading Quiet Panel update…", Toast.LENGTH_SHORT).show()
        repository.downloadApkAsync { file, err ->
            mainHandler.post {
                if (file == null) {
                    Toast.makeText(this, "Update failed: ${err ?: "download error"}", Toast.LENGTH_LONG).show()
                    return@post
                }
                try {
                    val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
                    } else {
                        Uri.fromFile(file)
                    }
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(intent)
                } catch (e: Exception) {
                    Toast.makeText(this, "Install failed: ${e.message ?: "unable to launch installer"}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onDestroy() {
        voice.shutdown()
        binding.slideshowWebView.loadUrl("about:blank")
        binding.slideshowWebView.destroy()
        super.onDestroy()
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
