package com.quietpanel.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.WebSettings
import android.widget.FrameLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.quietpanel.app.data.DataSource
import com.quietpanel.app.data.PanelPrefs
import com.quietpanel.app.data.PanelRepository
import com.quietpanel.app.data.PanelSummary
import com.quietpanel.app.data.SmartDevice
import com.quietpanel.app.databinding.ActivityMainBinding
import com.quietpanel.app.sensor.AmbientBrightnessController
import com.quietpanel.app.sensor.BatterySafetyMonitor
import com.quietpanel.app.ui.AgendaDialog
import com.quietpanel.app.ui.ClockWeatherController
import com.quietpanel.app.ui.ControlsDialog
import com.quietpanel.app.ui.HealthDialog
import com.quietpanel.app.ui.SettingsDialog
import com.quietpanel.app.ui.SetupDialog
import com.quietpanel.app.ui.ShoppingDialog
import com.quietpanel.app.ui.SmartHomeDialog
import com.quietpanel.app.ui.TimerDialog
import com.quietpanel.app.ui.TransitBoard
import com.quietpanel.app.voice.LocationHelper
import com.quietpanel.app.voice.VoiceController
import org.json.JSONObject
import java.util.Calendar
import java.util.Date
import kotlin.math.abs

class MainActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: PanelPrefs
    private lateinit var repository: PanelRepository
    private lateinit var uiController: ClockWeatherController
    private lateinit var brightnessController: AmbientBrightnessController
    private lateinit var batteryMonitor: BatterySafetyMonitor

    private val mainHandler = Handler(Looper.getMainLooper())
    private var currentSummary: PanelSummary? = null
    private var lastTouchMs: Long = System.currentTimeMillis()
    private var slideshowActive: Boolean = false
    private val isSlideshowActive: Boolean get() = slideshowActive && binding.slideshowOverlay.visibility == View.VISIBLE
    private var slideshowPaused: Boolean = false
    private var lastTelemetryMs: Long = 0L
    private var isDialogOpen: Boolean = false
    private var isVoiceRinging: Boolean = false
    private var isResumedState: Boolean = false

    // v2
    private lateinit var voice: VoiceController
    private lateinit var location: LocationHelper
    private var lastAnnounceId: String = ""
    private var lastLocationMs: Long = 0L
    private var permissionsAsked = false

    // v2.8 proximity air-swipe + double-wave guard
    private var proxSensorManager: SensorManager? = null
    private var proxSensor: Sensor? = null
    private var proxRegistered: Boolean = false
    private var proxInitialized: Boolean = false
    private var proxIsNear: Boolean = false
    private var proxNearAtMs: Long = 0L
    private var lastAirSwipeMs: Long = 0L
    private var lastHomeWaveMs: Long = 0L

    private val slideshowHudHideRunnable = Runnable { hideSlideshowHud() }
    private val slideshowFlashHideRunnable = Runnable { fadeOutSlideshowNavFlash() }
    private val slideshowHintHideRunnable = Runnable {
        binding.slideshowHint.animate().alpha(0f).setDuration(400L).withEndAction {
            binding.slideshowHint.visibility = View.GONE
        }.start()
    }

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
        uiController = ClockWeatherController(
            context = this,
            binding = binding,
            prefs = prefs,
            onExpandTransit = { showTransitManual(refetch = true) },
            onToggleQuickDevice = { dev -> toggleQuickDevice(dev) },
            onOpenTimersSheet = { openTimers() },
            onOpenControlsSheet = { openControls() }
        )

        brightnessController = AmbientBrightnessController(this, window) { light ->
            uiController.applyNightVisuals(light.isNight, light.visualDimAlpha, light.isBlackout)
            if (::voice.isInitialized) voice.setNightMode(light.isNight, light.isBlackout)
        }

        batteryMonitor = BatterySafetyMonitor(this) { bat ->
            val overheat = bat.tempC >= prefs.overheatTempC
            brightnessController.setOverheatDim(overheat)
            updateTopBadges()
        }

        binding.rootContainer.setOnClickListener {
            if (brightnessController.isBlackoutActive()) {
                brightnessController.triggerTemporaryWake(15_000L)
            }
        }
        binding.clockInclude.clockRoot.setOnClickListener {
            lastTouchMs = System.currentTimeMillis()
            if (brightnessController.isBlackoutActive()) {
                brightnessController.triggerTemporaryWake(15_000L)
            } else {
                uiController.togglePureClockMode()
            }
        }
        binding.clockInclude.clockRoot.setOnLongClickListener {
            openControls()
            true
        }
        binding.contextDeckCard.onSwipe = { dir ->
            lastTouchMs = System.currentTimeMillis()
            if (brightnessController.isBlackoutActive()) {
                brightnessController.triggerTemporaryWake(15_000L)
            } else {
                uiController.cycleDeckPage(dir, fromUser = true)
            }
        }
        binding.contextDeckCard.onLongPress = { openControls() }
        binding.controlsChip.setOnClickListener { openControls() }
        binding.handleTouchArea.setOnClickListener { openControls() }
        binding.topLeftBadge.setOnClickListener { refreshSummary() }

        binding.slideshowWebView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
        }
        setupSlideshowControls()

        location = LocationHelper(this, prefs).apply {
            onLocationUpdated = {
                refreshSummary()
                if (prefs.serverUrl.isNotBlank()) fetchTransitNow()
            }
        }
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
        proxSensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        proxSensor = proxSensorManager?.getDefaultSensor(Sensor.TYPE_PROXIMITY)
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
        isResumedState = true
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
        syncProximitySensor()
        if (prefs.serverUrl.isNotBlank() && transitData == null && !transitFetching) {
            fetchTransitBackground()
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            lastTouchMs = System.currentTimeMillis()
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onPause() {
        super.onPause()
        isResumedState = false
        voice.onPause()
        syncProximitySensor()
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

        uiController.evaluateSmartDeck(inTransitWindow(), transitData != null, voice.keeper)
        uiController.syncQuickDeck(voice.keeper, currentSummary?.smartDevices.orEmpty())

        val light = brightnessController.currentLightState()
        if (slideshowActive && light.isNight) {
            hideSlideshow()
        }

        val frameUrl = currentSummary?.frameUrl.orEmpty()
        val idleSec = currentSummary?.idleSeconds ?: 120
        if (!slideshowActive && frameUrl.isNotBlank() && !light.isNight && !brightnessController.isBlackoutActive() &&
            !isDialogOpen && !inTransitWindow() && !transit.isShowing &&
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
        ControlsDialog(
            context = this,
            repository = repository,
            currentSummary = currentSummary,
            onOpenSmartHome = { openSmartHome() },
            onOpenTimers = { openTimers() },
            onOpenShopping = { openShopping() },
            onOpenTransit = { showTransitManual(refetch = true) },
            onOpenHealth = { openHealth() },
            onStartSlideshow = {
                if (!showSlideshow()) {
                    Toast.makeText(this, "Set Immich frame_url in Polaris to use slideshow", Toast.LENGTH_SHORT).show()
                }
            },
            onSwitchScene = {
                uiController.cycleDeckPage(1, fromUser = true)
                if (prefs.pureClockMode) uiController.togglePureClockMode()
            },
            onToggleCycle = {
                prefs.autoCycle = !prefs.autoCycle
                uiController.updateCycleThread()
                refreshSummary()
            },
            onToggleOrientation = { toggleOrientation() },
            onOpenSettings = { openSettings() },
            onInstallUpdate = { downloadAndInstallUpdate() },
            onDismissed = {
                isDialogOpen = false
                syncWakeOverride()
            }
        ).show()
    }

    private fun openSmartHome() {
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
    }

    private fun openSettings() {
        isDialogOpen = true
        syncWakeOverride()
        SettingsDialog(
            context = this,
            prefs = prefs,
            repository = repository,
            wakeStatus = voice.wakeStatus,
            voiceStatus = voice.localStatus,
            onRunSetup = { openSetup() },
            latestVersion = currentSummary?.latestVersion.orEmpty(),
            onInstallUpdate = { downloadAndInstallUpdate() },
            onDismissed = {
                isDialogOpen = false
                syncWakeOverride()
            }
        ) {
            isDialogOpen = false
            syncWakeOverride()
            brightnessController.setAutoDimEnabled(prefs.sensorDimEnabled)
            brightnessController.setNightBlackoutEnabled(prefs.nightBlackout)
            uiController.forceRelayout()
            uiController.tickClock(Date())
            uiController.updateCycleThread()
            voice.onSettingsChanged()
            voice.reloadSensitivity()
            syncProximitySensor()
            ensurePermissions(force = true)
            location.refresh()
            refreshSummary()
        }.show()
    }

    private fun toggleOrientation() {
        prefs.orientationMode = (prefs.orientationMode + 1) % 4
        applyOrientation()
    }

    private fun openTimers() {
        if (voice.dismissRingingIfActive()) return
        isDialogOpen = true
        syncWakeOverride()
        TimerDialog(
            context = this,
            keeper = voice.keeper,
            onChanged = {
                voice.tick()
                uiController.syncQuickDeck(voice.keeper, currentSummary?.smartDevices.orEmpty())
            },
            onDismissed = {
                isDialogOpen = false
                syncWakeOverride()
            }
        ).show()
    }

    private fun toggleQuickDevice(device: SmartDevice) {
        if (!device.interactive) {
            Toast.makeText(this, "Connect Polaris with smart-home endpoints to control bulbs", Toast.LENGTH_SHORT).show()
            return
        }
        val targetOn = !device.isOn
        currentSummary?.let { cur ->
            val updated = cur.smartDevices.map { d ->
                if (d.id == device.id) d.copy(isOn = targetOn, subtitle = if (targetOn) "On" else "Off") else d
            }
            currentSummary = cur.copy(smartDevices = updated)
            uiController.syncQuickDeck(voice.keeper, updated)
        }
        repository.toggleSmartDeviceAsync(device) { ok, err ->
            mainHandler.post {
                if (ok) refreshSummary()
                else if (!err.isNullOrBlank()) Toast.makeText(this, err, Toast.LENGTH_SHORT).show()
            }
        }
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
        val wanted = inTransitWindow() || transit.isShowing ||
            uiController.currentDeckPage == ClockWeatherController.DeckPage.COMMUTE ||
            transitData == null
        if (wanted && !transitFetching && now - lastTransitFetchMs > 60_000L && prefs.serverUrl.isNotBlank()) {
            fetchTransitBackground()
        }
        if (transit.isShowing && transitManualUntil in 1L until now) {
            endTransit()
        }
    }

    private fun fetchTransitBackground() {
        transitFetching = true
        lastTransitFetchMs = System.currentTimeMillis()
        val stop = if (transit.isShowing) transitStop else ""
        val arr = transit.isShowing && transitArrivals
        repository.fetchTransitAsync(stop, arr) { data ->
            mainHandler.post {
                transitFetching = false
                if (data != null) {
                    transitData = data
                    uiController.bindTransitDeck(data)
                }
                if (transit.isShowing) transit.bind(transitData, transitStop, transitArrivals)
            }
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
        if (transit.isShowing) transit.bind(transitData, transitStop, transitArrivals, loading = true)
        transitFetching = true
        lastTransitFetchMs = System.currentTimeMillis()
        repository.fetchTransitAsync(transitStop, transitArrivals) { data ->
            mainHandler.post {
                transitFetching = false
                if (data != null) {
                    transitData = data
                    uiController.bindTransitDeck(data)
                }
                if (transit.isShowing) transit.bind(transitData, transitStop, transitArrivals)
            }
        }
    }

    private fun savePrefs(body: JSONObject) {
        repository.setDevicePrefsAsync(body) { _ -> mainHandler.post { if (transit.isShowing || uiController.currentDeckPage == ClockWeatherController.DeckPage.COMMUTE) fetchTransitNow() } }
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
        transitInRotation = false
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

    @SuppressLint("ClickableViewAccessibility")
    private fun setupSlideshowControls() {
        binding.btnSlidePrev.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            slideshowPrev("‹ Previous")
            resetSlideshowHudAutoHide()
        }
        binding.btnSlidePause.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            slideshowTogglePause()
            resetSlideshowHudAutoHide()
        }
        binding.btnSlideNext.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            slideshowNext("Next ›")
            resetSlideshowHudAutoHide()
        }
        binding.btnSlideExit.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            hideSlideshow()
        }

        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float
            ): Boolean {
                if (e1 == null) return false
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                val density = resources.displayMetrics.density

                if (dy > 110f * density && abs(dy) > abs(dx) * 1.3f) {
                    binding.slideshowTouchScrim.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    hideSlideshow()
                    return true
                }

                if (abs(dx) > abs(dy) && abs(dx) > 70f * density && abs(velocityX) > 250f) {
                    if (dx < 0f) slideshowNext("Next ›") else slideshowPrev("‹ Previous")
                    return true
                }
                return false
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                val w = binding.slideshowTouchScrim.width.toFloat()
                if (w > 0f && e.x in (w * 0.30f)..(w * 0.70f)) {
                    binding.slideshowTouchScrim.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    hideSlideshow()
                    return true
                }
                return false
            }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                val w = binding.slideshowTouchScrim.width.toFloat()
                if (w <= 0f) {
                    toggleSlideshowHud()
                    return true
                }
                when {
                    e.x < w * 0.30f -> slideshowPrev("‹ Previous")
                    e.x > w * 0.70f -> slideshowNext("Next ›")
                    else -> toggleSlideshowHud()
                }
                return true
            }
        })

        binding.slideshowTouchScrim.setOnTouchListener { _, event ->
            detector.onTouchEvent(event)
        }
    }

    private fun dispatchSlideshowKey(key: String, code: String, keyCode: Int) {
        val js = """
            (function() {
              try {
                var opts = { key: '$key', code: '$code', keyCode: $keyCode, which: $keyCode, bubbles: true, cancelable: true };
                document.dispatchEvent(new KeyboardEvent('keydown', opts));
                window.dispatchEvent(new KeyboardEvent('keydown', opts));
                document.dispatchEvent(new KeyboardEvent('keyup', opts));
              } catch (e) {}
            })();
        """.trimIndent()
        binding.slideshowWebView.evaluateJavascript(js, null)
    }

    private fun slideshowNext(label: String = "Next ›") {
        if (!isSlideshowActive) return
        dispatchSlideshowKey("ArrowRight", "ArrowRight", 39)
        showSlideshowNavFlash(label, rightSide = true)
        binding.slideshowTouchScrim.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        if (binding.slideshowHud.visibility == View.VISIBLE) resetSlideshowHudAutoHide()
    }

    private fun slideshowPrev(label: String = "‹ Previous") {
        if (!isSlideshowActive) return
        dispatchSlideshowKey("ArrowLeft", "ArrowLeft", 37)
        showSlideshowNavFlash(label, rightSide = false)
        binding.slideshowTouchScrim.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        if (binding.slideshowHud.visibility == View.VISIBLE) resetSlideshowHudAutoHide()
    }

    private fun slideshowTogglePause() {
        slideshowPaused = !slideshowPaused
        dispatchSlideshowKey(" ", "Space", 32)
        binding.btnSlidePause.text = if (slideshowPaused) "Play" else "Pause"
    }

    private fun showSlideshowNavFlash(label: String, rightSide: Boolean) {
        mainHandler.removeCallbacks(slideshowFlashHideRunnable)
        val lp = binding.slideshowNavFlash.layoutParams as FrameLayout.LayoutParams
        lp.gravity = Gravity.CENTER_VERTICAL or (if (rightSide) Gravity.END else Gravity.START)
        binding.slideshowNavFlash.layoutParams = lp
        binding.slideshowNavFlash.text = label
        binding.slideshowNavFlash.animate().cancel()
        binding.slideshowNavFlash.alpha = 1f
        binding.slideshowNavFlash.visibility = View.VISIBLE
        mainHandler.postDelayed(slideshowFlashHideRunnable, 550L)
    }

    private fun fadeOutSlideshowNavFlash() {
        binding.slideshowNavFlash.animate().cancel()
        binding.slideshowNavFlash.animate()
            .alpha(0f)
            .setDuration(250L)
            .withEndAction { binding.slideshowNavFlash.visibility = View.GONE }
            .start()
    }

    private fun toggleSlideshowHud() {
        if (binding.slideshowHud.visibility == View.VISIBLE) {
            hideSlideshowHud()
        } else {
            showSlideshowHud()
        }
    }

    private fun showSlideshowHud() {
        mainHandler.removeCallbacks(slideshowHintHideRunnable)
        binding.slideshowHint.animate().cancel()
        binding.slideshowHint.visibility = View.GONE
        binding.slideshowHud.animate().cancel()
        binding.slideshowHud.alpha = 0f
        binding.slideshowHud.visibility = View.VISIBLE
        binding.slideshowHud.animate().alpha(1f).setDuration(180L).start()
        resetSlideshowHudAutoHide()
    }

    private fun resetSlideshowHudAutoHide() {
        mainHandler.removeCallbacks(slideshowHudHideRunnable)
        mainHandler.postDelayed(slideshowHudHideRunnable, 4500L)
    }

    private fun hideSlideshowHud() {
        mainHandler.removeCallbacks(slideshowHudHideRunnable)
        if (binding.slideshowHud.visibility != View.VISIBLE) return
        binding.slideshowHud.animate().cancel()
        binding.slideshowHud.animate()
            .alpha(0f)
            .setDuration(200L)
            .withEndAction { binding.slideshowHud.visibility = View.GONE }
            .start()
    }

    private fun syncProximitySensor() {
        val want = isResumedState && (prefs.useProximityWave || prefs.slideshowAirSwipe) && proxSensor != null
        if (want && !proxRegistered) {
            proxInitialized = false
            proxIsNear = false
            proxNearAtMs = 0L
            proxSensorManager?.registerListener(this, proxSensor, SensorManager.SENSOR_DELAY_NORMAL)
            proxRegistered = true
        } else if (!want && proxRegistered) {
            proxSensorManager?.unregisterListener(this)
            proxRegistered = false
            proxInitialized = false
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        val sensor = event?.sensor ?: return
        if (sensor.type != Sensor.TYPE_PROXIMITY || event.values.isEmpty()) return
        val value = event.values[0]
        val isNear = value < minOf(sensor.maximumRange, 3.0f)
        val now = SystemClock.elapsedRealtime()

        if (!proxInitialized) {
            proxInitialized = true
            proxIsNear = isNear
            return
        }

        if (isNear == proxIsNear) return
        proxIsNear = isNear

        if (isNear) {
            proxNearAtMs = now
            return
        }

        val pulseMs = now - proxNearAtMs
        if (pulseMs < 40L || pulseMs > 700L) return

        if (isSlideshowActive) {
            if (prefs.slideshowAirSwipe && (now - lastAirSwipeMs >= 1200L)) {
                lastAirSwipeMs = now
                mainHandler.post { slideshowNext(label = "Air Swipe ›") }
            }
            return
        }

        if (prefs.useProximityWave && !isDialogOpen) {
            if (lastHomeWaveMs > 0L && (now - lastHomeWaveMs) in 120L..1200L) {
                lastHomeWaveMs = 0L
                mainHandler.post { onProximityDoubleWaveWake() }
            } else {
                lastHomeWaveMs = now
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun onProximityDoubleWaveWake() {
        lastTouchMs = System.currentTimeMillis()
        if (brightnessController.isBlackoutActive()) {
            brightnessController.triggerTemporaryWake(15_000L)
            return
        }
        if (!voice.onWave() && prefs.voiceEnabled) {
            if (briefingDue()) {
                prefs.lastBriefingDay = todayKey()
                voice.briefing()
            } else {
                voice.startListening("Wave wake")
            }
        }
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
        slideshowPaused = false
        binding.btnSlidePause.text = "Pause"
        binding.slideshowHud.visibility = View.GONE
        binding.slideshowNavFlash.visibility = View.GONE
        binding.slideshowOverlay.animate().cancel()
        binding.slideshowOverlay.alpha = 0f
        binding.slideshowOverlay.visibility = View.VISIBLE
        binding.slideshowOverlay.animate().alpha(1f).setDuration(350L).start()
        slideshowActive = true
        syncProximitySensor()
        mainHandler.removeCallbacks(slideshowHintHideRunnable)
        binding.slideshowHint.animate().cancel()
        binding.slideshowHint.visibility = View.VISIBLE
        binding.slideshowHint.alpha = 1f
        mainHandler.postDelayed(slideshowHintHideRunnable, 2600L)
        return true
    }

    private fun hideSlideshow() {
        slideshowPaused = false
        binding.btnSlidePause.text = "Pause"
        mainHandler.removeCallbacks(slideshowHudHideRunnable)
        mainHandler.removeCallbacks(slideshowFlashHideRunnable)
        mainHandler.removeCallbacks(slideshowHintHideRunnable)
        binding.slideshowHud.animate().cancel()
        binding.slideshowNavFlash.animate().cancel()
        binding.slideshowHint.animate().cancel()
        binding.slideshowHud.visibility = View.GONE
        binding.slideshowNavFlash.visibility = View.GONE
        binding.slideshowOverlay.visibility = View.GONE
        slideshowActive = false
        lastTouchMs = System.currentTimeMillis()
        binding.slideshowWebView.loadUrl("about:blank")
        binding.slideshowWebView.onPause()
        syncProximitySensor()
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
