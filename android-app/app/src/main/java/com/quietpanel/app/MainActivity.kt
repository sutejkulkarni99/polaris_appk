package com.quietpanel.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.quietpanel.app.data.CrashReporter
import com.quietpanel.app.data.DataSource
import com.quietpanel.app.data.PanelJsonParser
import com.quietpanel.app.data.PanelPrefs
import com.quietpanel.app.data.PanelRepository
import com.quietpanel.app.data.PanelSummary
import com.quietpanel.app.data.PanelUpdater
import com.quietpanel.app.data.RoutinesState
import com.quietpanel.app.data.SmartDevice
import com.quietpanel.app.databinding.ActivityMainBinding
import com.quietpanel.app.sensor.AmbientBrightnessController
import com.quietpanel.app.sensor.BatterySafetyMonitor
import com.quietpanel.app.ui.AgendaDialog
import com.quietpanel.app.ui.ClockWeatherController
import com.quietpanel.app.ui.ControlsDialog
import com.quietpanel.app.ui.DisplayProfileManager
import com.quietpanel.app.ui.HealthDialog
import com.quietpanel.app.ui.MyShopsDialog
import com.quietpanel.app.ui.PairDialog
import com.quietpanel.app.ui.PanelSheet
import com.quietpanel.app.ui.PinPadDialog
import com.quietpanel.app.ui.SettingsDialog
import com.quietpanel.app.ui.SetupDialog
import com.quietpanel.app.ui.ShoppingDialog
import com.quietpanel.app.ui.SmartHomeDialog
import com.quietpanel.app.ui.TimerDialog
import com.quietpanel.app.ui.TransitBoard
import com.quietpanel.app.voice.LeavingRoutine
import com.quietpanel.app.voice.LocationHelper
import com.quietpanel.app.voice.VoiceController
import org.json.JSONObject
import java.util.Calendar
import java.util.Date
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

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
    private var lastSlideNavMs: Long = 0L
    private var lastTelemetryMs: Long = 0L
    private var openDialogCount: Int = 0
    private val isDialogOpen: Boolean get() = openDialogCount > 0
    private var isVoiceRinging: Boolean = false
    private var isVoiceUiActive: Boolean = false
    private var isResumedState: Boolean = false
    private var holdClockUntilNextTouch: Boolean = false
    private var requestedSlideshowIgnoreSleep: Boolean = false
    private var awayTapWakeUntilMs: Long = 0L
    private var lastRoutinesFetchMs: Long = 0L
    private var routinesStartupChecked: Boolean = false
    private var cachedRoutines: RoutinesState? = null
    private val hideAwayCardRunnable = Runnable {
        awayTapWakeUntilMs = 0L
        binding.awayCard.visibility = View.GONE
        syncWakeOverride()
    }

    private fun isAway(): Boolean = prefs.awaySinceMs > 0L
    private fun isRequestedSlideshowActive(): Boolean = prefs.requestedSlideshowUntilMs > System.currentTimeMillis()

    // v2
    private lateinit var voice: VoiceController
    private lateinit var leaving: LeavingRoutine
    private lateinit var location: LocationHelper
    private lateinit var updater: PanelUpdater
    private var lastAnnounceId: String = ""
    private var lastLocationMs: Long = 0L
    private var lastRemotePrefsFetchMs: Long = 0L
    private var settingsUnlockedUntilMs: Long = 0L
    private var permissionsAsked = false
    private var pendingUpdatedVersion: String? = null
    private var pendingUpdatedNotes: String = ""
    private var updatedCardShown: Boolean = false
    private val hideUpdatedCardRunnable = Runnable {
        binding.updatedCard.visibility = View.GONE
    }

    private val updateStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            syncUpdateCard()
        }
    }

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
            mainHandler.postDelayed(this, 300_000L)
        }
    }

    @SuppressLint("ClickableViewAccessibility", "SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashReporter.install(this)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        applyImmersiveMode()

        // Respect notch & rounded corner display cutouts (e.g. OnePlus 6T)
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootContainer) { view, insets ->
            val cut = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            view.setPadding(cut.left, cut.top, cut.right, cut.bottom)
            insets
        }

        prefs = PanelPrefs(this)
        repository = PanelRepository(this, prefs)
        if (!prefs.leaveDelayV43) {
            prefs.leaveDelayV43 = true
            if (prefs.hasStoredLeaveDelay() && prefs.rawLeaveDelayMin() == 10) {
                prefs.leaveDelayMin = 2
                repository.setDevicePrefsAsync(JSONObject().put("leave_delay_min", 2))
            }
        }
        cachedRoutines = repository.cachedRoutines()
        updater = PanelUpdater(this, prefs, repository) { syncUpdateCard() }
        val installedCode = repository.appVersionCode
        if (prefs.pendingUpdateCode > 0 && installedCode == prefs.pendingUpdateCode.toLong()) {
            pendingUpdatedVersion = prefs.pendingUpdateVersion.ifBlank { repository.appVersion }
            pendingUpdatedNotes = prefs.pendingUpdateNotes
            repository.clearCachedUpdates()
            prefs.pendingUpdateNeedsTap = false
            prefs.lastInstalledVersionCode = installedCode
            prefs.lastInstalledVersionName = repository.appVersion
        } else if (prefs.lastInstalledVersionCode != installedCode) {
            repository.clearCachedUpdates()
            prefs.pendingUpdateNeedsTap = false
            prefs.pendingUpdateVersion = ""
            prefs.pendingUpdateCode = 0
            prefs.pendingUpdateNotes = ""
            prefs.lastInstalledVersionCode = installedCode
            prefs.lastInstalledVersionName = repository.appVersion
        } else if (!prefs.pendingUpdateNeedsTap) {
            repository.clearCachedUpdates()
        }
        CrashReporter.sendPending(repository, prefs)
        uiController = ClockWeatherController(
            context = this,
            binding = binding,
            prefs = prefs,
            onExpandTransit = { showTransitManual(refetch = true) },
            onToggleQuickDevice = { dev -> toggleQuickDevice(dev) },
            onOpenTimersSheet = { openTimers() },
            onOpenControlsSheet = { openControls() },
            onCheckEventCommute = { loc ->
                if (::voice.isInitialized) {
                    voice.askTextQuestion("when should I leave for $loc")
                } else {
                    openAgenda()
                }
            },
            onRunPinnedAction = {
                val id = prefs.pinnedActionId
                val action = currentSummary?.actions?.firstOrNull { it.id == id }
                if (action != null) {
                    repository.runActionAsync(action.id) { ok, err ->
                        mainHandler.post {
                            Toast.makeText(
                                this,
                                if (ok) "${action.name} ✓" else (err ?: "Action failed"),
                                Toast.LENGTH_SHORT
                            ).show()
                            if (ok) refreshSummary()
                        }
                    }
                }
            },
            pinnedActionLabel = {
                val id = prefs.pinnedActionId
                if (id.isBlank()) null
                else currentSummary?.actions?.firstOrNull { it.id == id }?.name
            },
            isSharingAudio = {
                !prefs.experimentOff && ::voice.isInitialized && voice.isSharingWakeAudio
            },
            onOpenShoppingSheet = { openShopping() },
            shopTripState = { repository.lastShopState }
        )

        brightnessController = AmbientBrightnessController(this, window, { prefs.isInSleepWindow() }) { light ->
            uiController.applyNightVisuals(light.isNight, light.visualDimAlpha, light.isBlackout, light.isSleep)
            if (::voice.isInitialized) voice.setNightMode(light.isNight, light.isBlackout)
        }
        applyDisplayProfile()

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
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
        }
        binding.slideshowWebView.apply {
            setBackgroundColor(Color.BLACK)
            isFocusable = true
            isFocusableInTouchMode = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val target = request?.url ?: return true
                    val scheme = target.scheme?.lowercase()
                    if (scheme != "http" && scheme != "https") return true
                    val allowedHost = Uri.parse(currentSummary?.frameUrl.orEmpty()).host
                    return allowedHost.isNullOrBlank() || !target.host.equals(allowedHost, ignoreCase = true)
                }

                override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                    mainHandler.post { recreate() }
                    return true
                }
            }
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
                if (slideshowActive && !isRequestedSlideshowActive()) hideSlideshow()
            },
            onNeedPermission = { ensurePermissions(force = true) },
            onShowTransit = { arr, stop -> transitArrivals = arr; transitStop = stop; showTransitManual(refetch = true) },
            isPolarisOnline = { currentSummary?.source == DataSource.POLARIS },
            onRingingChanged = { ringing ->
                isVoiceRinging = ringing
                syncWakeOverride()
            },
            onShowShopping = { openShopping() },
            onLeaving = { s ->
                leaving.start(s)
                syncLeavingCard()
            },
            onLeavingCancel = {
                leaving.cancel()
                syncLeavingCard()
            },
            onSlideshow = { on, mins ->
                if (on) {
                    startRequestedSlideshow(mins)
                } else {
                    stopRequestedSlideshow(holdClock = true)
                }
            },
            onBack = { _ ->
                exitAway()
            },
            onVoiceUiActiveChanged = { active ->
                isVoiceUiActive = active
                syncWakeOverride()
            },
            isAway = { isAway() }
        )
        leaving = LeavingRoutine(
            prefs = prefs,
            repository = repository,
            onChanged = {
                syncLeavingCard()
                uiController.syncQuickDeck(voice.keeper, currentSummary?.smartDevices.orEmpty())
            },
            onNotice = { title, text -> voice.notice(title, text) },
            onAllOffResult = { ok, _, err ->
                if (ok) {
                    enterAway()
                } else if (!err.isNullOrBlank()) {
                    Toast.makeText(this, err, Toast.LENGTH_LONG).show()
                }
            }
        )
        binding.btnKeepLightsOn.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            leaving.cancel()
            syncLeavingCard()
        }
        binding.btnLeaveNow.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            leaving.leaveNow()
            syncLeavingCard()
        }
        binding.btnImBack.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            handleImBackButton()
        }
        uiController.leavingLabel = { leaving.label() }
        uiController.onLeavingTap = { voice.startLeavingByTap() }
        uiController.onLeavingCancelTap = { leaving.cancel() }
        brightnessController.setNightBlackoutEnabled(prefs.nightBlackout)
        if (isAway()) {
            brightnessController.setAwayDark(cachedRoutines?.settings?.leaveDark ?: true)
        }
        if (prefs.requestedSlideshowUntilMs in 1L..System.currentTimeMillis()) {
            prefs.requestedSlideshowUntilMs = 0L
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
            override fun onSetLeaveAlert(label: String, inMin: Int, walkMin: Int) {
                val at = System.currentTimeMillis() + inMin * 60_000L
                voice.keeper.addReminder(at, "Leave for $label (${walkMin}m walk)")
                Toast.makeText(this@MainActivity, "Reminder set in $inMin min", Toast.LENGTH_SHORT).show()
                voice.tick()
            }
        })
        binding.transitChip.setOnClickListener { transitStop = ""; showTransitManual(refetch = true) }

        binding.btnUpdateInstall.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            val ver = prefs.pendingUpdateVersion.ifBlank { currentSummary?.latestVersion.orEmpty() }
            val code = if (prefs.pendingUpdateCode > 0) prefs.pendingUpdateCode else (currentSummary?.latestCode ?: 0)
            val notes = prefs.pendingUpdateNotes.ifBlank { currentSummary?.latestNotes.orEmpty() }
            updater.installCachedOrDownload(
                expectedVersion = ver,
                expectedCode = code,
                expectedNotes = notes,
                onProgress = { msg -> Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() },
                onError = { err -> Toast.makeText(this, err, Toast.LENGTH_LONG).show() }
            )
        }
        binding.btnUpdateDismiss.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            prefs.pendingUpdateDismissedAtMs = System.currentTimeMillis()
            syncUpdateCard()
        }
        binding.updatedCard.setOnClickListener {
            mainHandler.removeCallbacks(hideUpdatedCardRunnable)
            binding.updatedCard.visibility = View.GONE
        }

        ContextCompat.registerReceiver(
            this,
            updateStateReceiver,
            IntentFilter(UpdateResultReceiver.ACTION_UPDATE_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        applyOrientation()
        if (!prefs.setupDone && (!isSettingsLocked() || prefs.serverUrl.isBlank())) {
            mainHandler.postDelayed({ openSetup() }, 800L)
        }
        repository.loadCachedPolaris()?.let {
            currentSummary = it
            uiController.bindSummary(it)
        }
        syncUpdateCard()
        syncLeavingCard()
        if (prefs.panelToken.isNotBlank()) {
            repository.fetchMeAsync { _, _, _, _ ->
                mainHandler.post {
                    uiController.syncQuickDeck(voice.keeper, currentSummary?.smartDevices.orEmpty())
                }
            }
        }
        syncRoutinesIfDue(force = true)
    }

    override fun onResume() {
        super.onResume()
        isResumedState = true
        applyImmersiveMode()
        applyDisplayProfile()
        brightnessController.start(prefs.sensorDimEnabled)
        batteryMonitor.start()
        mainHandler.removeCallbacks(tickRunnable)
        mainHandler.removeCallbacks(refreshRunnable)
        mainHandler.removeCallbacks(driftRunnable)
        mainHandler.post(tickRunnable)
        mainHandler.post(refreshRunnable)
        mainHandler.postDelayed(driftRunnable, 300_000L)
        ensurePermissions(force = false)
        voice.onResume()
        if (prefs.serverUrl.isNotBlank() && transitData == null && !transitFetching) {
            fetchTransitBackground()
        }
        syncUpdateCard()
    }

    override fun onStop() {
        super.onStop()
        settingsUnlockedUntilMs = 0L
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            lastTouchMs = System.currentTimeMillis()
            holdClockUntilNextTouch = false
            if (isAway() && brightnessController.isAwayDark()) {
                val wasDark = brightnessController.isBlackoutActive()
                awayTapWakeUntilMs = System.currentTimeMillis() + 15_000L
                brightnessController.triggerTemporaryWake(15_000L)
                binding.awayCard.visibility = View.VISIBLE
                mainHandler.removeCallbacks(hideAwayCardRunnable)
                mainHandler.postDelayed(hideAwayCardRunnable, 15_000L)
                syncWakeOverride()
                if (wasDark) return true
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onPause() {
        super.onPause()
        isResumedState = false
        voice.onPause()
        brightnessController.stop()
        batteryMonitor.stop()
        mainHandler.removeCallbacks(tickRunnable)
        mainHandler.removeCallbacks(refreshRunnable)
        mainHandler.removeCallbacks(driftRunnable)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            syncWakeOverride()
            applyImmersiveMode()
        }
    }

    private fun onDialogOpened() {
        openDialogCount++
        syncWakeOverride()
    }

    private fun onDialogClosed() {
        openDialogCount = (openDialogCount - 1).coerceAtLeast(0)
        syncWakeOverride()
    }

    private fun applyDisplayProfile() {
        val palette = DisplayProfileManager.buildPalette(
            this,
            DisplayProfileManager.DisplayMode.fromKey(prefs.displayMode),
            DisplayProfileManager.AccentTheme.fromKey(prefs.accentTheme)
        )
        brightnessController.setBacklightFirstDim(palette.backlightFirstDim)
        uiController.applyDisplayPalette(palette)
    }

    private fun onSecondTick() {
        uiController.tickClock(Date())
        voice.tick()
        leaving.tick()
        transitTick()
        brightnessController.recompute(snap = false)

        uiController.evaluateSmartDeck(inTransitWindow(), transitData != null, voice.keeper)
        uiController.syncQuickDeck(voice.keeper, currentSummary?.smartDevices.orEmpty())

        val now = System.currentTimeMillis()
        syncLeavingCard()
        syncRoutinesIfDue(force = false)
        if (isAway() && awayTapWakeUntilMs > 0L && now >= awayTapWakeUntilMs) {
            awayTapWakeUntilMs = 0L
            binding.awayCard.visibility = View.GONE
            syncWakeOverride()
        }

        val light = brightnessController.currentLightState()
        val reqUntil = prefs.requestedSlideshowUntilMs
        if (reqUntil in 1L..now) {
            stopRequestedSlideshow(holdClock = true)
        } else if (reqUntil == Long.MAX_VALUE) {
            if (!light.isSleep) {
                requestedSlideshowIgnoreSleep = false
            }
            if (light.isSleep && !requestedSlideshowIgnoreSleep) {
                if (slideshowActive) hideSlideshow(clearRequest = false)
            } else if (!slideshowActive && !isAway() && !isDialogOpen && currentSummary?.frameUrl.orEmpty().isNotBlank()) {
                showSlideshow()
            }
        } else if (reqUntil > now) {
            if (!slideshowActive && !isAway() && !isDialogOpen && currentSummary?.frameUrl.orEmpty().isNotBlank()) {
                showSlideshow()
            }
        } else {
            if (slideshowActive && light.isSleep) {
                hideSlideshow(clearRequest = false)
            }
            val frameUrl = currentSummary?.frameUrl.orEmpty()
            val idleSec = currentSummary?.idleSeconds ?: 120
            if (!slideshowActive && frameUrl.isNotBlank() && !light.isSleep && !brightnessController.isBlackoutActive() &&
                !isDialogOpen && !inTransitWindow() && !transit.isShowing &&
                !holdClockUntilNextTouch && !isAway() &&
                (now - lastTouchMs) > idleSec * 1000L) {
                showSlideshow()
            }
        }

        // Report battery, lux & device telemetry back to Polaris every 60s
        if (System.currentTimeMillis() - lastTelemetryMs > 60_000L) {
            lastTelemetryMs = System.currentTimeMillis()
            val bat = batteryMonitor.latestState
            val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            val extra = JSONObject()
                .put("mode", prefs.mode)
                .put("voice_state", voice.state.name.lowercase())
                .put("wake_status", voice.wakeStatus)
                .put("wake_running", voice.wakeRunning)
                .put("wake_restarts", voice.wakeRestarts)
                .put("free_mem_mb", (mi.availMem / (1024L * 1024L)).toInt())
                .put("low_mem", mi.lowMemory)
            repository.postTelemetryAsync(light.lux, bat.levelPct, bat.tempC, bat.isPlugged, extra)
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
            if (slideshowActive && !isRequestedSlideshowActive()) hideSlideshow()
            voice.playAnnouncement(ann)
        }
        repository.flushOfflineShoppingQueueAsync { flushed ->
            if (flushed > 0) {
                mainHandler.post {
                    Toast.makeText(this, "Synced $flushed queued shopping item(s)", Toast.LENGTH_SHORT).show()
                }
            }
        }
        repository.outbox.flush()
        voice.updateMicButton()
        if (sum.updateChannel.isNotBlank()) prefs.updateChannel = sum.updateChannel
        updater.maybeAutoUpdate(sum, System.currentTimeMillis() - lastTouchMs) { msg ->
            mainHandler.post { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }
        }
        syncUpdateCard()
    }

    private fun syncRemotePrefsIfDue() {
        val now = System.currentTimeMillis()
        if (lastRemotePrefsFetchMs > 0L && now - lastRemotePrefsFetchMs < 30 * 60_000L) return
        lastRemotePrefsFetchMs = now
        repository.getDevicePrefsAsync { remote ->
            if (remote == null) return@getDevicePrefsAsync
            val rev = remote.optInt("remote_rev", -1)
            if (rev == prefs.remoteRev) return@getDevicePrefsAsync
            mainHandler.post {
                if (remote.has("settings_lock")) {
                    prefs.settingsLockRemote = remote.optBoolean("settings_lock", prefs.settingsLockRemote)
                }
                if (remote.has("auto_update")) {
                    prefs.autoUpdatePolicy = remote.optString("auto_update", prefs.autoUpdatePolicy)
                }
                val urlsArr = remote.optJSONArray("server_urls")
                if (urlsArr != null) {
                    val list = mutableListOf<String>()
                    for (i in 0 until urlsArr.length()) {
                        val u = urlsArr.optString(i, "").trim().trimEnd('/')
                        if (u.isNotBlank()) list.add(u)
                    }
                    prefs.remoteServerUrls = list
                    val first = list.firstOrNull()
                    if (!first.isNullOrBlank() && !first.equals(prefs.serverUrl, ignoreCase = true)) {
                        repository.checkUrlReachableAsync(first) { reachable ->
                            if (reachable) {
                                mainHandler.post { prefs.serverUrl = first }
                            }
                        }
                    }
                }
                if (rev >= 0) prefs.remoteRev = rev
            }
        }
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
                    if (sum.source == DataSource.POLARIS) {
                        handleV2(sum)
                        syncRemotePrefsIfDue()
                        if (prefs.panelToken.isNotBlank()) {
                            repository.uploadProfileAsync(force = false)
                            repository.fetchShopAsync { _, _, _ ->
                                mainHandler.post {
                                    uiController.syncQuickDeck(voice.keeper, currentSummary?.smartDevices.orEmpty())
                                }
                            }
                        }
                    }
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
        onDialogOpened()
        ControlsDialog(
            context = this,
            repository = repository,
            keeper = voice.keeper,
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
            isSettingsLocked = isSettingsLocked(),
            onRequestSettingsUnlock = { requestSettingsUnlock() },
            onDismissed = { onDialogClosed() }
        ).show()
    }

    private fun isSettingsLocked(): Boolean =
        prefs.settingsLockRemote && System.currentTimeMillis() >= settingsUnlockedUntilMs

    private fun requestSettingsUnlock() {
        onDialogOpened()
        PinPadDialog(
            context = this,
            prefs = prefs,
            onUnlocked = {
                onDialogClosed()
                settingsUnlockedUntilMs = System.currentTimeMillis() + 10 * 60_000L
                openSettings()
            },
            onDismissed = { onDialogClosed() }
        ).show()
    }

    private fun openSmartHome() {
        onDialogOpened()
        SmartHomeDialog(
            context = this,
            repository = repository,
            onBackToControls = {
                onDialogClosed()
                openControls()
            },
            onRefreshNeeded = { refreshSummary() },
            onDismissed = { onDialogClosed() }
        ).show(currentSummary?.smartDevices.orEmpty(), currentSummary?.actions.orEmpty())
    }

    private fun openSettings() {
        onDialogOpened()
        SettingsDialog(
            context = this,
            prefs = prefs,
            repository = repository,
            wakeStatus = voice.wakeStatus,
            voiceStatus = voice.localStatus,
            earStatus = voice.earStatus,
            onRunSetup = { openSetup() },
            latestVersion = currentSummary?.latestVersion.orEmpty(),
            latestCode = currentSummary?.latestCode ?: 0,
            updateChannel = currentSummary?.updateChannel.orEmpty(),
            onInstallUpdate = { downloadAndInstallUpdate() },
            onLinkDevice = {
                onDialogClosed()
                openPairDialog()
            },
            onOpenMyShops = {
                onDialogClosed()
                openMyShops()
            },
            actions = currentSummary?.actions.orEmpty(),
            onDismissed = { onDialogClosed() }
        ) {
            onDialogClosed()
            brightnessController.setAutoDimEnabled(prefs.sensorDimEnabled)
            brightnessController.setNightBlackoutEnabled(prefs.nightBlackout)
            applyDisplayProfile()
            uiController.forceRelayout()
            uiController.tickClock(Date())
            uiController.updateCycleThread()
            voice.onSettingsChanged()
            voice.reloadSensitivity()
            ensurePermissions(force = true)
            location.refresh()
            refreshSummary()
        }.show()
    }

    private fun openPairDialog() {
        onDialogOpened()
        PairDialog(
            context = this,
            prefs = prefs,
            repository = repository,
            onPaired = {
                onDialogClosed()
                applyDisplayProfile()
                uiController.forceRelayout()
                uiController.tickClock(Date())
                uiController.updateCycleThread()
                voice.onSettingsChanged()
                refreshSummary()
                if (prefs.panelToken.isNotBlank()) {
                    repository.fetchMeAsync { _, _, _, _ ->
                        mainHandler.post {
                            uiController.syncQuickDeck(voice.keeper, currentSummary?.smartDevices.orEmpty())
                        }
                    }
                    repository.fetchShopAsync(ignoreThrottle = true) { _, _, _ ->
                        mainHandler.post {
                            uiController.syncQuickDeck(voice.keeper, currentSummary?.smartDevices.orEmpty())
                        }
                    }
                }
            },
            onDismissed = { onDialogClosed() }
        ).show()
    }

    private fun openMyShops() {
        if (prefs.panelToken.isBlank()) {
            Toast.makeText(this, getString(R.string.account_not_linked), Toast.LENGTH_SHORT).show()
            return
        }
        val showSheet: (List<String>) -> Unit = { initial ->
            onDialogOpened()
            MyShopsDialog(
                context = this,
                repository = repository,
                initialShops = initial,
                knownShops = repository.lastShopState?.known.orEmpty(),
                onSaved = {
                    onDialogClosed()
                    repository.fetchShopAsync(ignoreThrottle = true) { _, _, _ ->
                        mainHandler.post {
                            uiController.syncQuickDeck(voice.keeper, currentSummary?.smartDevices.orEmpty())
                        }
                    }
                },
                onDismissed = { onDialogClosed() }
            ).show()
        }
        val cached = repository.lastShopState?.markets
        if (cached != null) {
            showSheet(cached)
        } else {
            repository.fetchShopAsync(ignoreThrottle = true) { state, _, err ->
                mainHandler.post {
                    if (state != null) {
                        showSheet(state.markets)
                    } else {
                        val fallback = try {
                            val acct = if (prefs.accountUserJson.isNotBlank()) JSONObject(prefs.accountUserJson) else null
                            PanelJsonParser.parseAccount(acct)?.shops.orEmpty()
                        } catch (_: Exception) {
                            emptyList()
                        }
                        if (!err.isNullOrBlank()) {
                            Toast.makeText(this, err, Toast.LENGTH_SHORT).show()
                        }
                        showSheet(fallback)
                    }
                }
            }
        }
    }

    private fun toggleOrientation() {
        prefs.orientationMode = (prefs.orientationMode + 1) % 4
        applyOrientation()
    }

    private fun openTimers() {
        if (voice.dismissRingingIfActive()) return
        onDialogOpened()
        TimerDialog(
            context = this,
            keeper = voice.keeper,
            onChanged = {
                voice.tick()
                uiController.syncQuickDeck(voice.keeper, currentSummary?.smartDevices.orEmpty())
            },
            onDismissed = { onDialogClosed() }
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
        onDialogOpened()
        ShoppingDialog(
            context = this,
            repository = repository,
            onVoiceAdd = { voice.startListening("tap") },
            onTripStateChanged = {
                uiController.syncQuickDeck(voice.keeper, currentSummary?.smartDevices.orEmpty())
            },
            onDismissed = { onDialogClosed() }
        ).show()
    }

    private fun openHealth() {
        onDialogOpened()
        HealthDialog(
            context = this,
            repository = repository,
            onRefreshNow = { refreshSummary() },
            micRmsProvider = { voice.currentMicRms },
            onTestChime = { voice.testChime() },
            onDismissed = { onDialogClosed() }
        ).show(currentSummary, batteryMonitor.latestState, brightnessController.currentLightState())
    }

    private fun openAgenda() {
        onDialogOpened()
        val events = currentSummary?.todayEvents?.takeIf { it.isNotEmpty() }
            ?: listOfNotNull(currentSummary?.nextEvent)
        AgendaDialog(
            context = this,
            onPlanCommute = { loc -> voice.askTextQuestion("when should I leave for $loc") },
            onDismissed = { onDialogClosed() }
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
        if (isRequestedSlideshowActive()) return
        if (slideshowActive) hideSlideshow()
        lastTouchMs = System.currentTimeMillis()
        transitManualUntil = System.currentTimeMillis() + 90_000L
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
        repository.setDevicePrefsAsync(body) { res ->
            mainHandler.post {
                if (res == null) {
                    voice.notice("Departures", "Couldn't save — Polaris not reachable")
                } else if (transit.isShowing) {
                    Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
                }
                if (transit.isShowing || uiController.currentDeckPage == ClockWeatherController.DeckPage.COMMUTE) {
                    fetchTransitNow()
                }
            }
        }
    }

    private fun openSetup() {
        onDialogOpened()
        SetupDialog(this, prefs, repository, location) {
            onDialogClosed()
            applyDisplayProfile()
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

    private fun forwardTapToKiosk(xFrac: Float, yFrac: Float) {
        val w = binding.slideshowWebView
        if (w.width <= 0 || w.height <= 0) return
        val x = w.width * xFrac
        val y = w.height * yFrac
        val t = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        val up = MotionEvent.obtain(t, t + 40L, MotionEvent.ACTION_UP, x, y, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        w.dispatchTouchEvent(down)
        w.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
    }

    private fun sendKioskKey(keyCode: Int) {
        val w = binding.slideshowWebView
        w.requestFocus()
        val t = SystemClock.uptimeMillis()
        w.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, keyCode, 0))
        w.dispatchKeyEvent(KeyEvent(t, t + 30L, KeyEvent.ACTION_UP, keyCode, 0))
    }

    private fun slideshowNext(label: String = "Next ›") {
        if (!isSlideshowActive) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastSlideNavMs < 400L) return
        lastSlideNavMs = now
        forwardTapToKiosk(0.90f, 0.55f)
        showSlideshowNavFlash(label, rightSide = true)
        binding.slideshowTouchScrim.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        if (binding.slideshowHud.visibility == View.VISIBLE) resetSlideshowHudAutoHide()
    }

    private fun slideshowPrev(label: String = "‹ Previous") {
        if (!isSlideshowActive) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastSlideNavMs < 400L) return
        lastSlideNavMs = now
        forwardTapToKiosk(0.10f, 0.55f)
        showSlideshowNavFlash(label, rightSide = false)
        binding.slideshowTouchScrim.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        if (binding.slideshowHud.visibility == View.VISIBLE) resetSlideshowHudAutoHide()
    }

    private fun slideshowTogglePause() {
        slideshowPaused = !slideshowPaused
        sendKioskKey(KeyEvent.KEYCODE_SPACE)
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
        syncUpdateCard()
        mainHandler.removeCallbacks(slideshowHintHideRunnable)
        binding.slideshowHint.animate().cancel()
        binding.slideshowHint.visibility = View.VISIBLE
        binding.slideshowHint.alpha = 1f
        mainHandler.postDelayed(slideshowHintHideRunnable, 2600L)
        return true
    }

    private fun hideSlideshow(clearRequest: Boolean = true) {
        if (clearRequest) {
            prefs.requestedSlideshowUntilMs = 0L
            requestedSlideshowIgnoreSleep = false
        }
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
        syncUpdateCard()
    }

    private fun startRequestedSlideshow(minutes: Int?) {
        val frameUrl = currentSummary?.frameUrl.orEmpty()
        if (frameUrl.isBlank()) {
            prefs.requestedSlideshowUntilMs = 0L
            requestedSlideshowIgnoreSleep = false
            Toast.makeText(this, getString(R.string.no_photos_set_up), Toast.LENGTH_SHORT).show()
            return
        }
        PanelSheet.dismissAll()
        holdClockUntilNextTouch = false
        if (minutes != null && minutes > 0) {
            prefs.requestedSlideshowUntilMs = System.currentTimeMillis() + minutes * 60_000L
            requestedSlideshowIgnoreSleep = true
        } else {
            prefs.requestedSlideshowUntilMs = Long.MAX_VALUE
            requestedSlideshowIgnoreSleep = prefs.isInSleepWindow()
        }
        showSlideshow()
    }

    private fun stopRequestedSlideshow(holdClock: Boolean) {
        prefs.requestedSlideshowUntilMs = 0L
        requestedSlideshowIgnoreSleep = false
        if (holdClock) {
            holdClockUntilNextTouch = true
        }
        if (slideshowActive) {
            hideSlideshow(clearRequest = false)
        }
    }

    private fun syncLeavingCard() {
        val countdown = leaving.formattedCountdown()
        if (countdown != null) {
            binding.leavingCardText.text = getString(R.string.lights_off_in, countdown)
            binding.leavingCard.visibility = View.VISIBLE
        } else {
            binding.leavingCard.visibility = View.GONE
        }
    }

    private fun enterAway(sinceMs: Long = System.currentTimeMillis()) {
        prefs.awaySinceMs = sinceMs
        prefs.requestedSlideshowUntilMs = 0L
        requestedSlideshowIgnoreSleep = false
        holdClockUntilNextTouch = false
        if (slideshowActive) hideSlideshow(clearRequest = true)
        PanelSheet.dismissAll()
        awayTapWakeUntilMs = 0L
        mainHandler.removeCallbacks(hideAwayCardRunnable)
        binding.awayCard.visibility = View.GONE
        val dark = (cachedRoutines ?: repository.cachedRoutines())?.settings?.leaveDark ?: true
        brightnessController.setAwayDark(dark)
        syncWakeOverride()
        voice.tick()
    }

    private fun exitAway() {
        prefs.awaySinceMs = 0L
        awayTapWakeUntilMs = 0L
        mainHandler.removeCallbacks(hideAwayCardRunnable)
        binding.awayCard.visibility = View.GONE
        brightnessController.setAwayDark(false)
        syncWakeOverride()
        voice.tick()
    }

    private fun handleImBackButton() {
        binding.btnImBack.isEnabled = false
        repository.homeBackAsync { res ->
            mainHandler.post {
                binding.btnImBack.isEnabled = true
                if (!res.ok && !res.error.isNullOrBlank()) {
                    Toast.makeText(this, res.error, Toast.LENGTH_LONG).show()
                } else if (res.failed.isNotBlank()) {
                    Toast.makeText(this, res.failed, Toast.LENGTH_LONG).show()
                }
                exitAway()
                if (res.screen == "slideshow") {
                    startRequestedSlideshow(null)
                }
            }
        }
    }

    private fun syncRoutinesIfDue(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && lastRoutinesFetchMs > 0L && now - lastRoutinesFetchMs < 5 * 60_000L) return
        if (prefs.serverUrl.isBlank()) return
        lastRoutinesFetchMs = now
        repository.fetchRoutinesAsync { state, _ ->
            mainHandler.post {
                if (state == null) return@post
                cachedRoutines = state
                val isStartupCheck = !routinesStartupChecked
                routinesStartupChecked = true
                if (isAway() && !state.away) {
                    exitAway()
                } else if (isStartupCheck && !isAway() && state.away) {
                    val sinceMs = if (state.sinceSec > 0L) state.sinceSec * 1000L else System.currentTimeMillis()
                    enterAway(sinceMs)
                } else if (isAway() && state.away) {
                    brightnessController.setAwayDark(state.settings.leaveDark)
                }
            }
        }
    }

    private fun syncWakeOverride() {
        val tapAwake = isAway() && System.currentTimeMillis() < awayTapWakeUntilMs
        brightnessController.setForceWake(isDialogOpen || isVoiceRinging || isVoiceUiActive || tapAwake)
    }

    private fun syncUpdateCard() {
        val ver = prefs.pendingUpdateVersion.ifBlank { currentSummary?.latestVersion.orEmpty() }
        val code = if (prefs.pendingUpdateCode > 0) prefs.pendingUpdateCode else (currentSummary?.latestCode ?: 0)
        val dismissedRecently = System.currentTimeMillis() - prefs.pendingUpdateDismissedAtMs < 3600_000L
        val available = ver.isNotBlank() && repository.isUpdateAvailable(ver, code)
        val showReady = prefs.pendingUpdateNeedsTap && available && !isSlideshowActive && !dismissedRecently
        if (showReady) {
            binding.updateReadyText.text = "Update ready — v$ver"
            binding.updateReadyCard.visibility = View.VISIBLE
            mainHandler.removeCallbacks(hideUpdatedCardRunnable)
            binding.updatedCard.visibility = View.GONE
        } else {
            binding.updateReadyCard.visibility = View.GONE
        }

        if (isSlideshowActive) {
            if (binding.updatedCard.visibility == View.VISIBLE) {
                mainHandler.removeCallbacks(hideUpdatedCardRunnable)
                binding.updatedCard.visibility = View.GONE
            }
            return
        }
        val updatedVer = pendingUpdatedVersion
        if (!showReady && !updatedCardShown && updatedVer != null) {
            val notes = pendingUpdatedNotes.trim()
            val head = getString(R.string.updated_to_version, updatedVer)
            binding.updatedCardText.text = if (notes.isNotBlank()) "$head · $notes" else head
            binding.updatedCard.visibility = View.VISIBLE
            updatedCardShown = true
            pendingUpdatedVersion = null
            prefs.lastUpdateNotes = notes
            prefs.pendingUpdateNotes = ""
            prefs.pendingUpdateVersion = ""
            prefs.pendingUpdateCode = 0
            mainHandler.removeCallbacks(hideUpdatedCardRunnable)
            mainHandler.postDelayed(hideUpdatedCardRunnable, 20_000L)
        }
    }

    private fun downloadAndInstallUpdate() {
        val ver = currentSummary?.latestVersion.orEmpty()
        val code = currentSummary?.latestCode ?: 0
        val notes = currentSummary?.latestNotes.orEmpty()
        updater.startManualUpdate(
            expectedVersion = ver,
            expectedCode = code,
            expectedNotes = notes,
            onProgress = { msg -> Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() },
            onError = { err -> Toast.makeText(this, err, Toast.LENGTH_LONG).show() }
        )
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        try {
            unregisterReceiver(updateStateReceiver)
        } catch (_: Exception) {
        }
        updater.shutdown()
        voice.shutdown()
        repository.shutdown()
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
