package com.quietpanel.app.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.PanelPrefs
import org.json.JSONObject

/**
 * Departures / arrivals board (data from /api/panel/transit).
 *  - Default view: your preferred stop (★) and pinned stops; without any, the nearest stops of each kind + main station.
 *  - Bottom strip: every stop within 1.5 km sorted by walk time. Tap = show that stop, long-press = pin / unpin.
 *  - Stop title: tap ★ = make preferred; long-press = set your own walk time.
 *  - Departure row: long-press = hide a line at that stop; countdown shows "leave X′ (Y′)".
 *  - Top: Departures ⇄ Arrivals.
 */
class TransitBoard(
    private val context: Context,
    private val root: FrameLayout,
    private val prefs: PanelPrefs,
    private val listener: Listener
) {
    interface Listener {
        fun onSelectStop(key: String)          // "" = default view
        fun onToggleArrivals()
        fun onSetPreferred(key: String)        // "" = clear
        fun onTogglePin(key: String)
        fun onWalkOverride(key: String, minutes: Int)   // 0 = clear
        fun onClose()
        fun onInteraction()
    }

    private var lastData: JSONObject? = null
    private var lastSelectedKey: String = ""
    private var lastArrivals: Boolean = false
    private var lastLoading: Boolean = false

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()
    private fun color(id: Int) = ContextCompat.getColor(context, id)

    val isShowing: Boolean get() = root.visibility == View.VISIBLE

    fun show() { root.visibility = View.VISIBLE; root.alpha = 0f; root.animate().alpha(1f).setDuration(300L).start() }
    fun hide() { root.visibility = View.GONE }

    private fun rebindLast() {
        bind(lastData, lastSelectedKey, lastArrivals, lastLoading)
    }

    fun bind(data: JSONObject?, selectedKey: String, arrivals: Boolean, loading: Boolean = false) {
        lastData = data
        lastSelectedKey = selectedKey
        lastArrivals = arrivals
        lastLoading = loading

        root.removeAllViews()
        val landscape = root.width >= root.height || root.height == 0
        val outer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(14), dp(20), dp(8)) }
        root.addView(outer, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        // ---- header ----
        val header = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(pill(if (arrivals) "Arrivals ⇄" else "Departures ⇄", true) { listener.onToggleArrivals() })
        if (selectedKey.isNotBlank()) header.addView(pill("‹ My stops", false) { listener.onSelectStop("") },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        header.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        val upd = when { loading -> "updating…"; data == null -> "offline"; else -> "live · ${data.optString("updated", "")}" }
        header.addView(text(upd, 12f, color(R.color.fg_muted), mono = true))
        header.addView(pill("✕", false) { listener.onClose() }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(10) })
        outer.addView(header)

        val stops = data?.optJSONArray("stops")
        val body = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        outer.addView(body, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(8) })
        if (stops == null || stops.length() == 0) {
            val err = data?.optString("error", "") ?: ""
            val msg = when {
                loading -> "Loading…"
                data == null -> "Can't reach Polaris right now."
                err == "no location" -> "Set the panel position in Settings → Run setup."
                err.isNotBlank() -> "Departures unavailable: ${err.take(80)}"
                else -> "No departures found."
            }
            body.addView(text(msg, 15f, color(R.color.fg_soft)).apply { setPadding(0, dp(20), 0, 0) })
        } else {
            val n = stops.length()
            val cols = if (landscape && n > 1) 2 else 1
            val columns = (0 until cols).map { idx ->
                LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }.also { c ->
                    body.addView(c, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { if (idx > 0) marginStart = dp(22) })
                }
            }
            val rows = when {
                n == 1 -> if (landscape) 8 else 12
                cols == 2 -> if (n > 2) 3 else 7
                else -> if (n > 2) 3 else 5
            }
            for (i in 0 until n) {
                val s = stops.optJSONObject(i) ?: continue
                val sKey = s.optString("key")
                val stopName = s.optString("name")
                val walkMin = s.optInt("walk_min", 0)
                val hiddenLines = prefs.getHiddenLines(sKey)
                val col = columns[if (cols == 2) (if (n <= 2) i else i % 2) else 0]
                col.addView(
                    stopHeader(s, hiddenLines),
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(if (col.childCount == 0) 0 else 10)
                    }
                )
                val deps = s.optJSONArray("departures")
                if (deps == null || deps.length() == 0) {
                    col.addView(text(if (arrivals) "no arrivals soon" else "no departures soon", 13f, color(R.color.fg_muted)))
                    continue
                }
                val visible = mutableListOf<JSONObject>()
                for (k in 0 until deps.length()) {
                    val d = deps.optJSONObject(k) ?: continue
                    val lineName = d.optString("line").trim()
                    if (lineName !in hiddenLines) visible.add(d)
                }
                if (visible.isEmpty()) {
                    col.addView(text("all upcoming lines hidden · tap filter badge to reset", 12.5f, color(R.color.fg_muted)))
                    continue
                }
                for (k in 0 until minOf(rows, visible.size)) {
                    col.addView(depRow(visible[k], sKey, stopName, walkMin, arrivals, hiddenLines))
                }
            }
        }

        // ---- nearby strip ----
        val near = data?.optJSONArray("nearby")
        if (near != null && near.length() > 0) {
            val strip = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            for (i in 0 until near.length()) {
                val s = near.getJSONObject(i)
                val key = s.optString("key")
                val mark = when { s.optBoolean("preferred") -> "★ "; s.optBoolean("pinned") -> "• "; else -> "" }
                val label = mark + shortName(s.optString("name")) + "  🚶" + s.optInt("walk_min") + "′ " + kindsLabel(s.optJSONArray("kinds"))
                val chip = pill(label, key == selectedKey) { listener.onSelectStop(key) }
                chip.setOnLongClickListener { listener.onTogglePin(key); true }
                strip.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
            }
            val hs = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(strip) }
            outer.addView(hs, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
            outer.addView(text("Tap a stop to view · long-press to pin · ★ = preferred · long-press row to hide line · " +
                (data?.optString("attribution", "Transitous") ?: ""), 9f, color(R.color.fg_muted)).apply { alpha = 0.6f; setPadding(0, dp(3), 0, 0) })
        }
    }

    private fun shortName(n: String): String {
        val parts = n.split(" ")
        return if (parts.size > 1 && parts[0].length > 3 && n.length > 18) parts.drop(1).joinToString(" ") else n
    }

    private fun kindsLabel(arr: org.json.JSONArray?): String {
        if (arr == null) return ""
        val m = mapOf("train" to "S/R", "tram" to "Tram", "subway" to "U", "bus" to "Bus")
        return (0 until arr.length()).mapNotNull { m[arr.optString(it)] }.joinToString("·")
    }

    private fun stopHeader(s: JSONObject, hiddenLines: Set<String>): View {
        val key = s.optString("key")
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val pref = s.optBoolean("preferred")
        val star = text(if (pref) "★" else "☆", 18f, if (pref) color(R.color.accent) else color(R.color.fg_muted)).apply {
            setPadding(0, 0, dp(6), 0)
            setOnClickListener { listener.onSetPreferred(if (pref) "" else key) }
        }
        row.addView(star)
        row.addView(text(s.optString("name"), 14f, color(R.color.fg_soft), bold = true).apply { ellipsize = TextUtils.TruncateAt.END; setSingleLine(true) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        if (hiddenLines.isNotEmpty()) {
            val resetPill = text("${hiddenLines.size} hidden ✕", 11f, color(R.color.fg_soft)).apply {
                setPadding(dp(8), dp(2), dp(8), dp(2))
                setBackgroundResource(R.drawable.bg_pill)
                setSingleLine(true)
                setOnClickListener {
                    listener.onInteraction()
                    prefs.clearHiddenLines(key)
                    rebindLast()
                }
            }
            row.addView(
                resetPill,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(6)
                }
            )
        }
        val how = s.optString("walk_how")
        val walk = text("🚶 ${s.optInt("walk_min")} min" + (if (how == "yours") " ✎" else ""), 12f, color(R.color.fg_muted), mono = true)
        row.addView(walk)
        row.setOnLongClickListener { askWalk(key, s.optString("name"), s.optInt("walk_min")); true }
        walk.setOnClickListener { askWalk(key, s.optString("name"), s.optInt("walk_min")) }
        return row
    }

    private fun askWalk(key: String, name: String, current: Int) {
        listener.onInteraction()
        val input = EditText(context).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(current.toString()); setSelection(text.length) }
        AlertDialog.Builder(context)
            .setTitle("Walk time to $name")
            .setMessage("Minutes from your door to the platform. Your value replaces the calculated one.")
            .setView(input)
            .setPositiveButton("Save") { _, _ -> input.text.toString().toIntOrNull()?.let { if (it in 1..60) listener.onWalkOverride(key, it) } }
            .setNeutralButton("Use calculated") { _, _ -> listener.onWalkOverride(key, 0) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun depRow(
        d: JSONObject,
        stopKey: String,
        stopName: String,
        walkMin: Int,
        arrivals: Boolean,
        hiddenLines: Set<String>
    ): View {
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(3), 0, dp(3)) }
        val reachable = d.optBoolean("reachable", true)
        val cancelled = d.optBoolean("cancelled", false)
        val delay = d.optInt("delay", 0)
        val lineRaw = d.optString("line").trim()
        row.addView(text(d.optString("time"), 15f, color(R.color.accent), mono = true), LinearLayout.LayoutParams(dp(52), LinearLayout.LayoutParams.WRAP_CONTENT))
        val pill = text(lineRaw.take(8), 12f, Color.WHITE, bold = true).apply {
            setPadding(dp(6), dp(1), dp(6), dp(1))
            background = GradientDrawable().apply { cornerRadius = dp(5).toFloat(); setColor(modeColor(d.optString("mode"))) }
        }
        row.addView(pill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
        val dest = text((if (arrivals) "from " else "") + d.optString("to"), 14f, color(R.color.fg_primary)).apply {
            ellipsize = TextUtils.TruncateAt.END; setSingleLine(true)
            if (cancelled) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        }
        row.addView(dest, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val track = d.optString("track")
        if (track.isNotBlank()) row.addView(text("Gl.$track", 11f, color(R.color.fg_muted), mono = true), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6) })

        val inMin = d.optInt("in_min", 0)
        val leaveMin = inMin - walkMin
        val dl = if (delay >= 2) "+$delay " else ""
        var rowAlpha = 1f
        val rightTv: TextView

        if (cancelled) {
            rowAlpha = 0.35f
            rightTv = text("cancelled", 13f, color(R.color.danger_text), mono = true)
        } else if (arrivals) {
            if (!reachable) rowAlpha = 0.35f
            val arrTxt = when {
                delay >= 2 -> "+$delay  ${if (inMin == 0) "now" else "$inMin′"}"
                else -> if (inMin == 0) "now" else "$inMin′"
            }
            val arrColor = if (delay >= 5) color(R.color.danger_text) else if (delay >= 2) color(R.color.accent) else color(R.color.fg_soft)
            rightTv = text(arrTxt, 13f, arrColor, mono = true)
        } else {
            when {
                !reachable || leaveMin < 0 -> {
                    rowAlpha = 0.35f
                    val txt = "$dl${if (inMin == 0) "now" else "${inMin}′"}"
                    rightTv = text(txt, 13f, color(R.color.fg_muted), mono = true)
                }
                leaveMin == 0 -> {
                    rightTv = text("${dl}GO · ${inMin}′", 13f, color(R.color.accent), bold = true)
                }
                leaveMin <= 3 -> {
                    rightTv = text("${dl}leave ${leaveMin}′ (${inMin}′)", 13f, color(R.color.accent), bold = true)
                }
                else -> {
                    val c = if (delay >= 5) color(R.color.danger_text) else if (delay >= 2) color(R.color.accent) else color(R.color.fg_soft)
                    rightTv = text("${dl}leave ${leaveMin}′ (${inMin}′)", 13f, c, mono = true)
                }
            }
        }

        row.addView(
            rightTv,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6) }
        )
        row.alpha = rowAlpha

        if (lineRaw.isNotBlank() && stopKey.isNotBlank()) {
            row.setOnLongClickListener {
                listener.onInteraction()
                val builder = AlertDialog.Builder(context)
                    .setTitle("$lineRaw at $stopName")
                    .setPositiveButton("Hide $lineRaw") { _, _ ->
                        listener.onInteraction()
                        prefs.hideTransitLine(stopKey, lineRaw)
                        rebindLast()
                    }
                    .setNegativeButton("Cancel", null)
                if (hiddenLines.isNotEmpty()) {
                    builder.setNeutralButton("Reset (${hiddenLines.size} hidden)") { _, _ ->
                        listener.onInteraction()
                        prefs.clearHiddenLines(stopKey)
                        rebindLast()
                    }
                }
                builder.show()
                true
            }
        }
        return row
    }

    private fun pill(t: String, active: Boolean, onClick: () -> Unit): TextView = text(t, 13f, if (active) color(R.color.accent) else color(R.color.fg_soft)).apply {
        setPadding(dp(10), dp(5), dp(10), dp(5))
        setBackgroundResource(if (active) R.drawable.bg_pill_active else R.drawable.bg_pill)
        setSingleLine(true)
        setOnClickListener { listener.onInteraction(); onClick() }
    }

    private fun modeColor(mode: String): Int = when (mode) {
        "train" -> Color.parseColor("#3F6FB5")
        "tram" -> Color.parseColor("#B5473F")
        "subway" -> Color.parseColor("#2E7D5B")
        "bus" -> Color.parseColor("#7A4FA3")
        else -> Color.parseColor("#555B66")
    }

    private fun text(t: String, size: Float, c: Int, bold: Boolean = false, mono: Boolean = false): TextView = TextView(context).apply {
        text = t; textSize = size; setTextColor(c)
        typeface = when { mono -> Typeface.MONOSPACE; bold -> Typeface.DEFAULT_BOLD; else -> Typeface.DEFAULT }
    }
}
