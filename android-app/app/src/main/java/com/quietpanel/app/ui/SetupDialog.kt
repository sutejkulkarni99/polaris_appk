package com.quietpanel.app.ui

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.Dialog
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.PanelPrefs
import com.quietpanel.app.data.PanelRepository
import com.quietpanel.app.voice.LocationHelper
import org.json.JSONObject
import java.util.Locale

/** First-run setup (also: Settings → Run setup): Polaris URL, device ID, room, voice profile, panel position. */
class SetupDialog(
    private val activity: Activity,
    private val prefs: PanelPrefs,
    private val repository: PanelRepository,
    private val location: LocationHelper,
    private val onDone: () -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private fun dp(v: Int): Int = (v * activity.resources.displayMetrics.density).toInt()
    private fun c(id: Int) = ContextCompat.getColor(activity, id)

    private var posLat: Double? = prefs.lastLat.toDoubleOrNull()
    private var posLon: Double? = prefs.lastLon.toDoubleOrNull()
    private var posAcc: Float = prefs.lastAcc
    private var posLabel: String = prefs.posLabel

    private fun label(t: String, top: Int = 16, size: Float = 12f, color: Int = R.color.fg_muted) = TextView(activity).apply {
        text = t; textSize = size; setTextColor(c(color))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }
    }

    private fun field(hint: String, value: String, type: Int = InputType.TYPE_CLASS_TEXT) = EditText(activity).apply {
        setText(value); this.hint = hint; textSize = 14f; setSingleLine(true); inputType = type
        setTextColor(c(R.color.fg_primary)); setHintTextColor(c(R.color.fg_muted))
        setBackgroundResource(R.drawable.bg_dialog_input); setPadding(dp(10), 0, dp(10), 0)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(42)).apply { topMargin = dp(6) }
    }

    private fun button(t: String, onClick: () -> Unit) = Button(activity).apply {
        text = t; isAllCaps = false; textSize = 13f; setTextColor(c(R.color.fg_primary))
        setBackgroundResource(R.drawable.bg_pill); setPadding(dp(14), 0, dp(14), 0)
        setOnClickListener { onClick() }
    }

    private fun radio(t: String, id: Int) = RadioButton(activity).apply {
        text = t; this.id = id; textSize = 13f; setTextColor(c(R.color.fg_soft))
    }

    private fun deviceInfo(): Pair<Double, Boolean> {
        val am = activity.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo(); am.getMemoryInfo(mi)
        val gb = mi.totalMem / 1024.0 / 1024.0 / 1024.0
        val is64 = Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()
        return gb to is64
    }

    private fun posText(): String {
        val la = posLat; val lo = posLon
        if (la == null || lo == null) return "Position: not set"
        val acc = if (posAcc > 0) String.format(Locale.US, " ±%.0f m", posAcc) else ""
        return String.format(Locale.US, "Position: %.5f, %.5f%s", la, lo, acc) + if (posLabel.isNotBlank()) "\n$posLabel" else ""
    }

    fun show() {
        val dialog = Dialog(activity, R.style.Theme_QuietPanel_Dialog)
        val scroll = ScrollView(activity)
        val col = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(18), dp(22), dp(22)); setBackgroundResource(R.drawable.bg_sheet) }
        scroll.addView(col)

        col.addView(label("Quiet Panel setup", 0, 20f, R.color.fg_primary))
        col.addView(label("Set once per device. You can run it again from Settings.", 4))

        // --- Polaris ---
        col.addView(label("Polaris URL"))
        val editUrl = field("http://ip-100-64-90-163.taild87668.ts.net:3030", prefs.serverUrl, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        col.addView(editUrl)
        val testRes = label("", 4)
        col.addView(button("Test connection") {
            testRes.text = "Testing…"
            repository.testConnectionAsync(editUrl.text.toString()) { ok, msg -> main.post { testRes.text = (if (ok) "✓ " else "✗ ") + msg } }
        }.apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)).apply { topMargin = dp(6) } })
        col.addView(testRes)

        // --- identity ---
        col.addView(label("Device ID and room"))
        val editId = field("Device ID, e.g. oneplus-6t", if (prefs.deviceId == "panel") "" else prefs.deviceId)
        val editRoom = field("Room (Home Assistant area, optional), e.g. living_room", prefs.room)
        col.addView(editId); col.addView(editRoom)

        // --- profile ---
        val (gb, is64) = deviceInfo()
        val suggestLocal = gb >= 5.5 && is64
        col.addView(label("Voice profile"))
        col.addView(label(String.format(Locale.US, "This device: %.1f GB RAM, %s, Android %s → %s recommended",
            gb, if (is64) "64-bit" else "32-bit", Build.VERSION.RELEASE, if (suggestLocal) "Local voice" else "Thin"), 2))
        val rgProfile = RadioGroup(activity).apply { orientation = RadioGroup.VERTICAL }
        rgProfile.addView(radio("Local voice: speech recognition and voice on this phone (fast). Polaris does the thinking.", 101))
        rgProfile.addView(radio("Thin: Polaris does speech too (for weaker devices)", 102))
        val curLocal = if (prefs.setupDone) prefs.profile == "local" else suggestLocal
        rgProfile.check(if (curLocal) 101 else 102)
        col.addView(rgProfile)

        // --- language ---
        col.addView(label("Voice language"))
        val rgLang = RadioGroup(activity).apply { orientation = RadioGroup.HORIZONTAL }
        rgLang.addView(radio("English", 401))
        rgLang.addView(radio("Deutsch", 402))
        rgLang.check(if (prefs.language == "de") 402 else 401)
        col.addView(rgLang)

        // --- position ---
        col.addView(label("Panel position (used for departures, walk times and weather)"))
        val rgPos = RadioGroup(activity).apply { orientation = RadioGroup.VERTICAL }
        rgPos.addView(radio("Fixed: this panel stays here (most accurate, recommended for wall panels)", 201))
        rgPos.addView(radio("Follow device: update from GPS/network (only accurate fixes are used)", 202))
        rgPos.check(if (prefs.fixedPosition) 201 else 202)
        col.addView(rgPos)
        val posInfo = label(posText(), 6, 13f, R.color.fg_soft)
        col.addView(posInfo)

        val gpsRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) } }
        val gpsStatus = label("", 0)
        gpsRow.addView(button("Use GPS here now") {
            val fine = ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (!fine) {
                ActivityCompat.requestPermissions(activity, arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 43)
                gpsStatus.text = "Allow precise location, then tap again"
                return@button
            }
            gpsStatus.text = "Searching… (best near a window, up to 45 s)"
            location.bestFix(45_000L, { l -> main.post { gpsStatus.text = String.format(Locale.US, "±%.0f m (%s)…", l.accuracy, l.provider) } }) { l ->
                main.post {
                    if (l == null) { gpsStatus.text = "No fix. Is location turned on?"; return@post }
                    posLat = l.latitude; posLon = l.longitude; posAcc = l.accuracy; posLabel = "GPS fix"
                    gpsStatus.text = if (l.accuracy <= 30f) "✓ Good fix" else "Fix is rough (±${l.accuracy.toInt()} m); an address may be better"
                    posInfo.text = posText()
                }
            }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)))
        gpsRow.addView(gpsStatus.apply { setPadding(dp(10), 0, 0, 0) })
        col.addView(gpsRow)

        val editAddr = field("…or type an address, e.g. Paul-Gossen-Straße 10, Erlangen", "")
        col.addView(editAddr)
        val results = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        col.addView(button("Find address") {
            results.removeAllViews(); results.addView(label("Searching…", 4))
            repository.geocodeAsync(editAddr.text.toString(), editUrl.text.toString()) { list ->
                main.post {
                    results.removeAllViews()
                    if (list.isEmpty()) results.addView(label("Nothing found (check the URL / spelling).", 4))
                    list.forEach { (name, la, lo) ->
                        results.addView(label("📍 $name", 6, 13f, R.color.fg_primary).apply {
                            setPadding(0, dp(4), 0, dp(4))
                            setOnClickListener {
                                posLat = la; posLon = lo; posAcc = 0f; posLabel = name.take(80)
                                posInfo.text = posText(); results.removeAllViews()
                                rgPos.check(201)
                            }
                        })
                    }
                }
            }
        }.apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)).apply { topMargin = dp(6) } })
        col.addView(results)

        // --- actions ---
        val actions = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(20) } }
        val err = label("", 0, 12f, R.color.danger_text)
        actions.addView(button("Later") { dialog.dismiss(); onDone() }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)).apply { marginEnd = dp(8) })
        actions.addView(button("Save") {
            if (editUrl.text.isBlank()) { err.text = "Polaris URL is needed"; return@button }
            if (editId.text.isBlank()) { err.text = "Device ID is needed"; return@button }
            val fixed = rgPos.checkedRadioButtonId == 201
            if (fixed && (posLat == null || posLon == null)) { err.text = "Set the position (GPS or address) or choose Follow device"; return@button }
            prefs.serverUrl = editUrl.text.toString()
            prefs.deviceId = editId.text.toString()
            prefs.room = editRoom.text.toString()
            prefs.profile = if (rgProfile.checkedRadioButtonId == 101) "local" else "thin"
            prefs.language = if (rgLang.checkedRadioButtonId == 402) "de" else "en"
            prefs.fixedPosition = fixed
            prefs.useLocation = true
            val body = JSONObject().put("profile", prefs.profile).put("room", prefs.room).put("lang", prefs.language)
            val la = posLat; val lo = posLon
            if (fixed && la != null && lo != null) {
                location.storeFixed(la, lo, posAcc, posLabel)
                body.put("position", JSONObject().put("lat", la).put("lon", lo).put("acc", posAcc.toDouble()).put("fixed", true).put("label", posLabel))
            } else {
                body.put("position", JSONObject.NULL)
            }
            prefs.setupDone = true
            repository.setDevicePrefsAsync(body)
            dialog.dismiss()
            onDone()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)))
        col.addView(err)
        col.addView(actions)

        dialog.setContentView(scroll)
        dialog.setCancelable(false)
        dialog.window?.apply {
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dialog.show()
        scroll.visibility = View.VISIBLE
    }
}
