package com.quietpanel.gesturelab

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.concurrent.CountDownLatch

class MainActivity : Activity(), Lab.Ui {
    private lateinit var prefs: Prefs
    private lateinit var net: Net
    private lateinit var sensors: SensorRec
    private lateinit var live: LiveView
    private lateinit var bigText: TextView
    private lateinit var smallText: TextView
    private lateinit var phaseText: TextView
    private lateinit var statusText: TextView
    private lateinit var sessionText: TextView
    private lateinit var tapButton: Button
    private lateinit var pauseBtn: Button
    private lateinit var retryBtn: Button
    private lateinit var eUrl: EditText
    private lateinit var eDev: EditText
    private lateinit var eReps: EditText
    private lateinit var eGain: EditText

    private val main = Handler(Looper.getMainLooper())
    private var lab: Lab? = null
    private var labThread: Thread? = null
    @Volatile private var lvL = 0f
    @Volatile private var lvR = 0f
    @Volatile private var lastLevelMs = 0L
    @Volatile private var runT = -1f
    @Volatile private var hoverCount = 0
    private var tapLatch: CountDownLatch? = null
    @Volatile private var tapResult = false
    private val statusLines = ArrayDeque<String>()
    private var instrColor = Color.WHITE
    private val dens by lazy { resources.displayMetrics.density }

    // ------------------------------------------------------------ ui helpers
    private fun dp(v: Int) = (v * dens).toInt()

    private fun card(): GradientDrawable = GradientDrawable().apply {
        setColor(Color.parseColor("#111620")); cornerRadius = 14 * dens; setStroke(dp(1), Color.parseColor("#1E2634"))
    }

    private fun label(t: String, size: Float = 12f, color: Int = Color.parseColor("#8B949E")) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color)
    }

    private fun field(hint: String, value: String, type: Int) = EditText(this).apply {
        setText(value); this.hint = hint; textSize = 13f; inputType = type; setSingleLine(true)
        setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#6E7681"))
    }

    private fun button(t: String, accent: Boolean = false, onClick: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; textSize = 13f
        setTextColor(if (accent) Color.parseColor("#0D1117") else Color.WHITE)
        background = GradientDrawable().apply {
            setColor(Color.parseColor(if (accent) "#2A9D8F" else "#1F2937")); cornerRadius = 10 * dens
        }
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)).apply { topMargin = dp(6) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        prefs = Prefs(this)
        net = Net(prefs, File(filesDir, "pending"))
        sensors = SensorRec(this)

        val root = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.parseColor("#07090D")); setPadding(dp(10), dp(10), dp(10), dp(10)) }
        // left: controls
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = card(); setPadding(dp(12), dp(10), dp(12), dp(10)) }
        val scroll = ScrollView(this).apply { addView(left) }
        root.addView(scroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.36f))
        left.addView(label("Gesture Lab ${BuildConfigVersion.NAME}", 17f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD })
        left.addView(label("touch-free swipe recorder · data goes to Polaris"))
        eUrl = field("Polaris URL", prefs.serverUrl, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        eDev = field("device id", prefs.deviceId, InputType.TYPE_CLASS_TEXT)
        eReps = field("repeats per class", prefs.repeats.toString(), InputType.TYPE_CLASS_NUMBER)
        eGain = field("speaker gain 0.02–0.6", prefs.gain.toString(), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        left.addView(label("Polaris URL")); left.addView(eUrl)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val c1 = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(label("device id")); addView(eDev) }
        val c2 = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(label("repeats/class")); addView(eReps) }
        val c3 = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(label("gain")); addView(eGain) }
        row.addView(c1, LinearLayout.LayoutParams(0, -2, 1.3f)); row.addView(c2, LinearLayout.LayoutParams(0, -2, 1f)); row.addView(c3, LinearLayout.LayoutParams(0, -2, 1f))
        left.addView(row)
        sessionText = label("session: " + prefs.lastSession.ifBlank { "–" })
        left.addView(sessionText)
        left.addView(button("1 · Probe (new session, ≈ 40 s)", true) { startProbe() })
        left.addView(button("2 · Start / continue recording session", true) { startSession() })
        pauseBtn = button("Pause") { togglePause() }
        left.addView(pauseBtn)
        left.addView(button("Stop") { lab?.stop(); tapResult = false; tapLatch?.countDown() })
        retryBtn = button("Retry uploads") { saveFields(); net.retryPending { ok, fail -> status("retry: $ok uploaded, $fail failed") } }
        left.addView(retryBtn)
        left.addView(button("Open report") { openReport() })
        statusText = label("", 11f, Color.parseColor("#C9D1D9")).apply { typeface = Typeface.MONOSPACE }
        left.addView(statusText, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        // right: instructions + live plot
        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = card(); setPadding(dp(14), dp(10), dp(14), dp(10)) }
        root.addView(right, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.64f).apply { leftMargin = dp(10) })
        bigText = label("READY", 26f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD }
        smallText = label("1 · Probe first (once per position), then 2 · Start session. Mount the phone where the panel will be.", 13f)
        phaseText = label("", 20f, Color.parseColor("#E9C46A")).apply { typeface = Typeface.DEFAULT_BOLD }
        right.addView(bigText); right.addView(smallText); right.addView(phaseText)
        val frame = FrameLayout(this)
        live = LiveView(this).apply { durS = Lab.RUN_S.toFloat(); g0 = Lab.G0.toFloat(); g1 = Lab.G1.toFloat(); cue0 = Lab.CUE0.toFloat() }
        frame.addView(live, FrameLayout.LayoutParams(-1, -1))
        tapButton = Button(this).apply {
            textSize = 20f; isAllCaps = false; setTextColor(Color.parseColor("#0D1117")); visibility = View.GONE
            background = GradientDrawable().apply { setColor(Color.parseColor("#E9C46A")); cornerRadius = 16 * dens }
            setOnClickListener { tapResult = true; visibility = View.GONE; tapLatch?.countDown() }
        }
        frame.addView(tapButton, FrameLayout.LayoutParams(dp(260), dp(72), Gravity.CENTER))
        right.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8) })
        setContentView(root)

        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
        net.log("app start ${BuildConfigVersion.NAME} model=${Build.MODEL} sdk=${Build.VERSION.SDK_INT} sensors=${sensors.sensors.size}")
        main.post(tick)
        main.post(slowTick)
    }

    override fun onResume() { super.onResume(); sensors.start(); live.proxMax = sensors.proxMax }
    override fun onPause() { super.onPause(); if (lab == null) sensors.stop() }
    override fun onDestroy() { lab?.stop(); sensors.stop(); super.onDestroy() }

    // ------------------------------------------------------------ input capture (hover / touch go into the sensor log)
    private fun evNs(e: MotionEvent): Long = SystemClock.elapsedRealtimeNanos() - (SystemClock.uptimeMillis() - e.eventTime) * 1_000_000L

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_HOVER_MOVE || ev.actionMasked == MotionEvent.ACTION_HOVER_ENTER) {
            hoverCount++
            sensors.addInput(evNs(ev), "hover", ev.x, ev.y, ev.getAxisValue(MotionEvent.AXIS_DISTANCE))
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        sensors.addInput(evNs(ev), "touch_" + ev.actionMasked, ev.x, ev.y, ev.pressure)
        return super.dispatchTouchEvent(ev)
    }

    // ------------------------------------------------------------ actions
    private fun saveFields() {
        prefs.serverUrl = eUrl.text.toString()
        prefs.deviceId = eDev.text.toString()
        prefs.repeats = eReps.text.toString().toIntOrNull() ?: 20
        prefs.gain = eGain.text.toString().toFloatOrNull() ?: 0.15f
    }

    private fun busy(): Boolean {
        if (labThread?.isAlive == true) { status("busy — Stop first"); return true }
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1); status("microphone permission needed"); return true
        }
        return false
    }

    private fun startProbe() {
        if (busy()) return
        saveFields()
        val l = Lab(this, prefs, net, sensors, this); lab = l
        val sid = l.newSessionId(); prefs.lastSession = sid; sessionText.text = "session: $sid"
        sensors.start()
        labThread = Thread {
            try { l.probe(sid, { hoverCount }, { hoverCount = 0 }) } catch (e: Exception) { net.log("probe crash: $e"); status("probe error: ${e.message}") }
            finished()
        }.apply { start() }
    }

    private fun startSession() {
        if (busy()) return
        saveFields()
        val l = Lab(this, prefs, net, sensors, this); lab = l
        val sid = prefs.lastSession.ifBlank { l.newSessionId().also { prefs.lastSession = it } }
        sessionText.text = "session: $sid"
        sensors.start()
        labThread = Thread {
            try { l.session(sid) } catch (e: Exception) { net.log("session crash: $e"); status("session error: ${e.message}"); finished() }
        }.apply { start() }
    }

    private fun togglePause() {
        val l = lab ?: return
        l.paused = !l.paused
        pauseBtn.text = if (l.paused) "Resume" else "Pause"
        status(if (l.paused) "paused after the current run" else "resumed")
    }

    private fun openReport() {
        saveFields()
        val sid = prefs.lastSession
        if (sid.isBlank()) { status("no session yet"); return }
        val d = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#0D1117")) }
        val wv = WebView(this)
        wv.webViewClient = WebViewClient()
        wv.settings.builtInZoomControls = true; wv.settings.displayZoomControls = false
        wv.settings.loadWithOverviewMode = true; wv.settings.useWideViewPort = true
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val close = Button(this).apply { text = "Close"; setOnClickListener { d.dismiss() } }
        val reload = Button(this).apply { text = "Reload"; setOnClickListener { wv.reload() } }
        bar.addView(close); bar.addView(reload); bar.addView(label("  $sid"))
        box.addView(bar); box.addView(wv, LinearLayout.LayoutParams(-1, 0, 1f))
        d.setContentView(box)
        wv.loadUrl(prefs.serverUrl + "/api/gesturelab/report/" + sid)
        d.show()
    }

    // ------------------------------------------------------------ periodic UI
    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            val idle = now - lastLevelMs > 300
            live.push(if (idle) 0f else lvL, if (idle) 0f else lvR, sensors.lastProx, sensors.lastLight)
            live.runT = runT
            live.invalidate()
            val t = runT
            if (t >= 0) {
                when {
                    t < Lab.CUE0 -> { phaseText.text = "get ready"; phaseText.setTextColor(Color.parseColor("#8B949E")) }
                    t < Lab.G0 -> { phaseText.text = "cue… %.1f".format(Lab.G0 - t); phaseText.setTextColor(Color.parseColor("#E9C46A")) }
                    t < Lab.G1 -> { phaseText.text = "▶ NOW"; phaseText.setTextColor(Color.parseColor("#2A9D8F")) }
                    else -> { phaseText.text = "hold still"; phaseText.setTextColor(Color.parseColor("#8B949E")) }
                }
            } else phaseText.text = ""
            main.postDelayed(this, 20)
        }
    }

    private val slowTick = object : Runnable {
        override fun run() {
            net.flushLog()
            val pc = net.pendingCount()
            retryBtn.text = if (pc > 0) "Retry uploads ($pc waiting)" else "Retry uploads"
            val sid = prefs.lastSession
            if (sid.isNotBlank() && labThread?.isAlive == true) {
                net.status(sid) { j ->
                    if (j != null) main.post {
                        sessionText.text = "session: $sid · server: %d received, %d analysed%s".format(
                            j.optInt("runs_received"), j.optInt("runs_analyzed"), if (j.optBoolean("analyzing")) " (analysing…)" else "")
                    }
                }
            }
            main.postDelayed(this, 4000)
        }
    }

    // ------------------------------------------------------------ Lab.Ui
    override fun instruction(big: String, small: String, color: Int) {
        main.post { bigText.text = big; bigText.setTextColor(color); smallText.text = small; instrColor = color }
    }

    override fun status(text: String) {
        main.post {
            statusLines.addLast(text); while (statusLines.size > 9) statusLines.removeFirst()
            statusText.text = statusLines.joinToString("\n")
        }
    }

    override fun runClock(t: Float) { runT = t }

    override fun level(l: Float, r: Float) { lvL = l; lvR = r; lastLevelMs = SystemClock.elapsedRealtime() }

    override fun waitForTap(label: String): Boolean {
        val latch = CountDownLatch(1)
        tapLatch = latch; tapResult = false
        main.post { tapButton.text = label; tapButton.visibility = View.VISIBLE }
        latch.await()
        main.post { tapButton.visibility = View.GONE }
        return tapResult
    }

    override fun finished() {
        main.post { pauseBtn.text = "Pause"; status("done") }
    }
}
