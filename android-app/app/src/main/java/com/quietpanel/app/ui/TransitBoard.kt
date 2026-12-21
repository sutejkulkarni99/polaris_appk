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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.PanelPrefs
import org.json.JSONObject

/**
 * Swiss Bento departures / arrivals board (data from /api/panel/transit).
 *  - Each stop is wrapped in a #0D1016 Bento card with vector icons and vertically aligned badges.
 *  - Bottom strip: tap = view stop, long-press = menu (favourite / pin / walk time).
 *  - Stop star: tap to set/clear preferred stop; walk label / long-press: override walk minutes.
 *  - Departure row: long-press to hide a line at that stop.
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
        fun onSetLeaveAlert(label: String, inMin: Int, walkMin: Int) {}
    }

    private var lastData: JSONObject? = null
    private var lastSelectedKey: String = ""
    private var lastArrivals: Boolean = false
    private var lastLoading: Boolean = false

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()
    private fun color(id: Int) = ContextCompat.getColor(context, id)

    val isShowing: Boolean get() = root.visibility == View.VISIBLE

    fun show() {
        root.visibility = View.VISIBLE
        root.alpha = 0f
        root.animate().alpha(1f).setDuration(260L).start()
    }

    fun hide() {
        root.visibility = View.GONE
    }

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
        val outer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(12))
        }
        root.addView(outer, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        // ---- header ----
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(pill(if (arrivals) "Arrivals ⇄" else "Departures ⇄", true) { listener.onToggleArrivals() })
        if (selectedKey.isNotBlank()) {
            header.addView(
                pill("‹ My stops", false) { listener.onSelectStop("") },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(8)
                }
            )
        }
        header.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        val upd = when {
            loading -> "updating…"
            data == null -> "offline"
            else -> "live · ${data.optString("updated", "")}"
        }
        header.addView(text(upd, 12f, color(R.color.fg_muted), mono = true))
        header.addView(
            pill("✕", false) { listener.onClose() },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(10)
            }
        )
        outer.addView(header)

        val stops = data?.optJSONArray("stops")
        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val body = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        scroll.addView(body, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        outer.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            topMargin = dp(10)
        })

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
                    body.addView(c, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx > 0) marginStart = dp(14)
                    })
                }
            }
            val rows = when {
                n == 1 -> if (landscape) 8 else 12
                cols == 2 -> if (n > 2) 4 else 7
                else -> if (n > 2) 3 else 5
            }
            for (i in 0 until n) {
                val s = stops.optJSONObject(i) ?: continue
                val sKey = s.optString("key")
                val stopName = s.optString("name")
                val walkMin = s.optInt("walk_min", 0)
                val hiddenLines = prefs.getHiddenLines(sKey)
                val col = columns[if (cols == 2) (if (n <= 2) i else i % 2) else 0]

                val stopCard = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundResource(R.drawable.bg_tile)
                    setPadding(dp(14), dp(14), dp(14), dp(14))
                }
                stopCard.addView(
                    stopHeader(s, hiddenLines),
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(8)
                    }
                )

                val deps = s.optJSONArray("departures")
                if (deps == null || deps.length() == 0) {
                    stopCard.addView(text(if (arrivals) "no arrivals soon" else "no departures soon", 13f, color(R.color.fg_muted)))
                } else {
                    val visible = mutableListOf<JSONObject>()
                    for (k in 0 until deps.length()) {
                        val d = deps.optJSONObject(k) ?: continue
                        val lineName = d.optString("line").trim()
                        if (lineName !in hiddenLines) visible.add(d)
                    }
                    if (visible.isEmpty()) {
                        stopCard.addView(text("all upcoming lines hidden · tap filter badge to reset", 12.5f, color(R.color.fg_muted)))
                    } else {
                        for (k in 0 until minOf(rows, visible.size)) {
                            stopCard.addView(depRow(visible[k], sKey, stopName, walkMin, arrivals, hiddenLines))
                        }
                    }
                }

                col.addView(
                    stopCard,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(10)
                    }
                )
            }
        }

        // ---- nearby strip ----
        val near = data?.optJSONArray("nearby")
        if (near != null && near.length() > 0) {
            val strip = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            for (i in 0 until near.length()) {
                val s = near.getJSONObject(i)
                val key = s.optString("key")
                val active = key == selectedKey
                val preferred = s.optBoolean("preferred")
                val pinned = s.optBoolean("pinned")

                val chip = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundResource(if (active) R.drawable.bg_pill_active else R.drawable.bg_pill)
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                    setOnClickListener {
                        listener.onInteraction()
                        listener.onSelectStop(key)
                    }
                    setOnLongClickListener {
                        showStopMenu(key, s.optString("name"), s.optInt("walk_min"), preferred, pinned)
                        true
                    }
                }

                if (preferred) {
                    chip.addView(ImageView(context).apply {
                        setImageResource(R.drawable.ic_star)
                        setColorFilter(color(R.color.accent))
                        layoutParams = LinearLayout.LayoutParams(dp(13), dp(13)).apply { marginEnd = dp(5) }
                    })
                } else if (pinned) {
                    chip.addView(text("• ", 12f, color(R.color.accent), bold = true))
                }

                chip.addView(text(shortName(s.optString("name")), 12.5f, if (active) color(R.color.accent) else color(R.color.fg_soft)).apply {
                    setSingleLine(true)
                })

                chip.addView(ImageView(context).apply {
                    setImageResource(R.drawable.ic_walk)
                    setColorFilter(color(R.color.fg_muted))
                    layoutParams = LinearLayout.LayoutParams(dp(12), dp(12)).apply {
                        marginStart = dp(6)
                        marginEnd = dp(3)
                    }
                })

                val kinds = kindsLabel(s.optJSONArray("kinds"))
                val meta = "${s.optInt("walk_min")}′" + if (kinds.isNotBlank()) " $kinds" else ""
                chip.addView(text(meta, 11.5f, color(R.color.fg_muted), mono = true).apply {
                    setSingleLine(true)
                })

                strip.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(6)
                })
            }
            val hs = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                addView(strip)
            }
            outer.addView(hs, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            })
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
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val pref = s.optBoolean("preferred")
        val star = ImageView(context).apply {
            setImageResource(R.drawable.ic_star)
            setColorFilter(color(if (pref) R.color.accent else R.color.fg_muted))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            contentDescription = if (pref) "Preferred stop" else "Set preferred stop"
            setOnClickListener {
                listener.onInteraction()
                setColorFilter(color(if (!pref) R.color.accent else R.color.fg_muted))
                listener.onSetPreferred(if (pref) "" else key)
            }
        }
        row.addView(star, LinearLayout.LayoutParams(dp(44), dp(44)))

        row.addView(
            text(s.optString("name"), 14.5f, color(R.color.fg_primary), bold = true).apply {
                ellipsize = TextUtils.TruncateAt.END
                setSingleLine(true)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        )

        if (hiddenLines.isNotEmpty()) {
            val resetPill = text("${hiddenLines.size} hidden ✕", 11f, color(R.color.fg_soft)).apply {
                setPadding(dp(8), dp(3), dp(8), dp(3))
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
                    marginEnd = dp(8)
                }
            )
        }

        val how = s.optString("walk_how")
        val walkWrap = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { askWalk(key, s.optString("name"), s.optInt("walk_min")) }
        }
        walkWrap.addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_walk)
            setColorFilter(color(if (how == "yours") R.color.accent else R.color.fg_muted))
            layoutParams = LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(4) }
        })
        walkWrap.addView(
            text(
                "${s.optInt("walk_min")} min",
                12f,
                color(if (how == "yours") R.color.accent else R.color.fg_muted),
                mono = true
            )
        )
        row.addView(walkWrap)
        row.setOnLongClickListener { askWalk(key, s.optString("name"), s.optInt("walk_min")); true }
        return row
    }

    private fun showStopMenu(key: String, name: String, walk: Int, preferred: Boolean, pinned: Boolean) {
        listener.onInteraction()
        val items = arrayOf(
            if (preferred) "Remove favourite ★" else "Set as favourite ★",
            if (pinned) "Unpin stop" else "Pin stop",
            "Set walk time (${walk} min)…"
        )
        AlertDialog.Builder(context)
            .setTitle(name)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> listener.onSetPreferred(if (preferred) "" else key)
                    1 -> listener.onTogglePin(key)
                    2 -> askWalk(key, name, walk)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun askWalk(key: String, name: String, current: Int) {
        listener.onInteraction()
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(current.toString())
            setSelection(text.length)
        }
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
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(36)
            setPadding(0, dp(4), 0, dp(4))
        }
        val reachable = d.optBoolean("reachable", true)
        val cancelled = d.optBoolean("cancelled", false)
        val delay = d.optInt("delay", 0)
        val lineRaw = d.optString("line").trim()

        val timeTv = text(d.optString("time"), 14.5f, color(R.color.accent), mono = true).apply {
            fontFeatureSettings = "tnum"
        }
        row.addView(timeTv, LinearLayout.LayoutParams(dp(52), LinearLayout.LayoutParams.WRAP_CONTENT))

        val pill = text(lineRaw.take(8), 12f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(dp(4), dp(2), dp(4), dp(2))
            background = GradientDrawable().apply {
                cornerRadius = dp(5).toFloat()
                setColor(PanelFormatters.transitModeColor(d.optString("mode")))
            }
        }
        row.addView(pill, LinearLayout.LayoutParams(dp(50), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(10)
        })

        val dest = text((if (arrivals) "from " else "") + d.optString("to"), 14f, color(R.color.fg_primary)).apply {
            ellipsize = TextUtils.TruncateAt.END
            setSingleLine(true)
            if (cancelled) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        }
        row.addView(dest, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val track = d.optString("track")
        if (track.isNotBlank()) {
            row.addView(
                text("Gl. $track", 11f, color(R.color.fg_muted), mono = true),
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(6)
                }
            )
        }

        val inMin = d.optInt("in_min", 0)
        val leaveMin = inMin - walkMin
        val dl = if (delay >= 2) "+$delay " else ""
        var rowAlpha = 1f
        val rightTv: TextView

        if (cancelled) {
            rowAlpha = 0.35f
            rightTv = text("cancelled", 12.5f, color(R.color.danger_text), mono = true)
        } else if (arrivals) {
            if (!reachable) rowAlpha = 0.35f
            val arrTxt = when {
                delay >= 2 -> "+$delay  ${if (inMin == 0) "now" else "${inMin}′"}"
                else -> if (inMin == 0) "now" else "${inMin}′"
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
                leaveMin in 0..3 -> {
                    val label = if (leaveMin == 0) "${dl}GO · ${inMin}′" else "${dl}GO · ${leaveMin}′ (${inMin}′)"
                    rightTv = text(label, 12.5f, color(R.color.accent), bold = true).apply {
                        setBackgroundResource(R.drawable.bg_pill_active)
                        setPadding(dp(8), dp(3), dp(8), dp(3))
                    }
                }
                else -> {
                    val c = if (delay >= 5) color(R.color.danger_text) else if (delay >= 2) color(R.color.accent) else color(R.color.fg_soft)
                    rightTv = text("${dl}in ${leaveMin}′ (${inMin}′)", 13f, c, mono = true)
                }
            }
        }

        row.addView(
            rightTv,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(8)
            }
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
        if (!cancelled && !arrivals && reachable && leaveMin >= 2) {
            row.setOnClickListener {
                listener.onInteraction()
                val destLabel = buildString {
                    if (lineRaw.isNotBlank()) append(lineRaw).append(' ')
                    append(d.optString("to", stopName))
                }.trim()
                val options = arrayOf(
                    "Remind 5 min before leaving",
                    "Remind 10 min before leaving",
                    "Remind 15 min before leaving"
                )
                val offsets = intArrayOf(5, 10, 15)
                AlertDialog.Builder(context)
                    .setTitle(context.getString(R.string.leave_alert_title))
                    .setItems(options) { _, which ->
                        val alertIn = (leaveMin - offsets[which]).coerceAtLeast(1)
                        listener.onSetLeaveAlert(destLabel, alertIn, walkMin)
                    }
                    .setNegativeButton(context.getString(R.string.btn_cancel), null)
                    .show()
            }
        }
        return row
    }

    private fun pill(t: String, active: Boolean, onClick: () -> Unit): TextView =
        text(t, 13f, if (active) color(R.color.accent) else color(R.color.fg_soft)).apply {
            setPadding(dp(10), dp(5), dp(10), dp(5))
            setBackgroundResource(if (active) R.drawable.bg_pill_active else R.drawable.bg_pill)
            setSingleLine(true)
            setOnClickListener { listener.onInteraction(); onClick() }
        }

    private fun text(t: String, size: Float, c: Int, bold: Boolean = false, mono: Boolean = false): TextView =
        TextView(context).apply {
            text = t
            textSize = size
            setTextColor(c)
            typeface = when {
                mono -> Typeface.MONOSPACE
                bold -> Typeface.DEFAULT_BOLD
                else -> Typeface.DEFAULT
            }
        }
}
