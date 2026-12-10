package com.quietpanel.app.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.quietpanel.app.R
import org.json.JSONObject

/** Renders /api/panel/transit: nearby stops with live departures, walk time, unreachable ones greyed out. */
class TransitBoard(private val context: Context, private val root: FrameLayout) {

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()
    private fun color(id: Int) = ContextCompat.getColor(context, id)

    val isShowing: Boolean get() = root.visibility == View.VISIBLE

    fun show() { root.visibility = View.VISIBLE; root.alpha = 0f; root.animate().alpha(1f).setDuration(350L).start() }
    fun hide() { root.visibility = View.GONE }

    fun bind(data: JSONObject?) {
        root.removeAllViews()
        val landscape = root.width >= root.height || root.height == 0
        val outer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(18), dp(22), dp(10))
        }
        root.addView(outer, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        val header = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(text("Departures", 20f, color(R.color.fg_primary), bold = true))
        header.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        header.addView(text(if (data == null) "offline" else "live · ${data.optString("updated", "")}", 12f, color(R.color.fg_muted), mono = true))
        outer.addView(header)

        val stops = data?.optJSONArray("stops")
        if (stops == null || stops.length() == 0) {
            val err = data?.optString("error", "") ?: ""
            val msg = when {
                data == null -> "Can't reach Polaris right now."
                err == "no location" -> "Turn on location in Settings to see nearby stops."
                err.isNotBlank() -> "Departures unavailable: ${err.take(80)}"
                else -> "No stops found within 1.5 km."
            }
            outer.addView(text(msg, 15f, color(R.color.fg_soft)).apply { setPadding(0, dp(24), 0, 0) })
            return
        }

        val cols = if (landscape && stops.length() > 1) 2 else 1
        val grid = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        outer.addView(grid, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(8) })
        val columns = (0 until cols).map {
            LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }.also { c ->
                grid.addView(c, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { if (it > 0) marginStart = dp(22) })
            }
        }
        val rowsPerStop = if (cols == 2) (if (stops.length() > 2) 4 else 7) else (if (stops.length() > 2) 3 else 5)
        for (i in 0 until stops.length()) {
            val s = stops.optJSONObject(i) ?: continue
            val col = columns[if (cols == 2) (if (stops.length() <= 2) i else i % 2) else 0]
            col.addView(stopHeader(s), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(if (col.childCount == 0) 2 else 12) })
            val deps = s.optJSONArray("departures")
            if (deps == null || deps.length() == 0) {
                col.addView(text("no departures soon", 13f, color(R.color.fg_muted)))
                continue
            }
            for (k in 0 until minOf(rowsPerStop, deps.length())) col.addView(depRow(deps.getJSONObject(k)))
        }
        outer.addView(text(data?.optString("attribution", "Transitous") ?: "Transitous", 9f, color(R.color.fg_muted)).apply { alpha = 0.6f; gravity = Gravity.END })
    }

    private fun stopHeader(s: JSONObject): View {
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val name = s.optString("name")
        row.addView(text(name, 14f, color(R.color.fg_soft), bold = true).apply { ellipsize = TextUtils.TruncateAt.END; setSingleLine(true) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(text("🚶 ${s.optInt("walk_min")} min", 12f, color(R.color.fg_muted), mono = true))
        return row
    }

    private fun depRow(d: JSONObject): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(3), 0, dp(3))
        }
        val reachable = d.optBoolean("reachable", true)
        val cancelled = d.optBoolean("cancelled", false)
        val delay = d.optInt("delay", 0)
        row.addView(text(d.optString("time"), 15f, color(R.color.accent), mono = true), LinearLayout.LayoutParams(dp(52), LinearLayout.LayoutParams.WRAP_CONTENT))
        val pill = text(d.optString("line").take(8), 12f, Color.WHITE, bold = true).apply {
            setPadding(dp(6), dp(1), dp(6), dp(1))
            background = GradientDrawable().apply { cornerRadius = dp(5).toFloat(); setColor(modeColor(d.optString("mode"))) }
        }
        row.addView(pill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
        val dest = text(d.optString("to"), 14f, color(R.color.fg_primary)).apply {
            ellipsize = TextUtils.TruncateAt.END; setSingleLine(true)
            if (cancelled) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        }
        row.addView(dest, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val inMin = d.optInt("in_min", 0)
        val right = when {
            cancelled -> "cancelled"
            delay >= 2 -> "+$delay  ${if (inMin == 0) "now" else "$inMin′"}"
            else -> if (inMin == 0) "now" else "$inMin′"
        }
        row.addView(text(right, 13f, if (cancelled || delay >= 5) color(R.color.danger_text) else if (delay >= 2) color(R.color.accent) else color(R.color.fg_soft), mono = true),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6) })
        row.alpha = if (!reachable || cancelled) 0.35f else 1f
        return row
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
        typeface = when {
            mono -> Typeface.MONOSPACE
            bold -> Typeface.DEFAULT_BOLD
            else -> Typeface.DEFAULT
        }
    }
}
