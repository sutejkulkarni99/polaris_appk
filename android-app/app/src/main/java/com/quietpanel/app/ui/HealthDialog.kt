package com.quietpanel.app.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.DataSource
import com.quietpanel.app.data.PanelRepository
import com.quietpanel.app.data.PanelSummary
import com.quietpanel.app.sensor.AmbientBrightnessController
import com.quietpanel.app.sensor.BatterySafetyMonitor
import java.util.Locale

class HealthDialog(
    private val context: Context,
    private val repository: PanelRepository,
    private val onRefreshNow: () -> Unit,
    private val onDismissed: () -> Unit = {}
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var dialog: Dialog? = null

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()
    private fun col(id: Int): Int = ContextCompat.getColor(context, id)

    fun show(
        summary: PanelSummary?,
        battery: BatterySafetyMonitor.BatteryState,
        light: AmbientBrightnessController.LightState
    ) {
        dialog?.dismiss()
        val d = Dialog(context, R.style.Theme_QuietPanel_Dialog)
        dialog = d

        val frame = FrameLayout(context).apply {
            setPadding(dp(12), 0, dp(12), 0)
        }
        val scroll = ScrollView(context).apply {
            setBackgroundResource(R.drawable.bg_sheet)
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
        }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        scroll.addView(root, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        frame.addView(scroll, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))

        // 1. Header
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        val titleCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(
            TextView(context).apply {
                text = "Homelab & Panel Health"
                textSize = 17f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(col(R.color.fg_primary))
            }
        )
        val sourceLabel = when (summary?.source) {
            DataSource.POLARIS -> "Polaris"
            DataSource.OPEN_METEO -> "Open-Meteo"
            DataSource.CACHE -> "Cached"
            else -> "Offline"
        }
        val ageLabel = if (summary != null) {
            val ageSec = ((System.currentTimeMillis() - summary.fetchedAtMs) / 1000L).coerceAtLeast(0L)
            if (ageSec < 60L) "${ageSec}s" else "${ageSec / 60L}m"
        } else {
            "—"
        }
        val verSuffix = if (repository.appVersion.isNotBlank()) " · v${repository.appVersion}" else ""
        titleCol.addView(
            TextView(context).apply {
                text = "$sourceLabel · $ageLabel$verSuffix"
                textSize = 11f
                typeface = Typeface.MONOSPACE
                setTextColor(col(R.color.fg_muted))
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.END
            }
        )
        header.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })

        val refreshBtn = ImageButton(context).apply {
            setImageResource(R.drawable.ic_reload)
            setBackgroundResource(R.drawable.bg_pill)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            contentDescription = "Refresh health"
            setOnClickListener {
                d.dismiss()
                onRefreshNow()
            }
        }
        header.addView(refreshBtn, LinearLayout.LayoutParams(dp(36), dp(34)).apply { marginEnd = dp(6) })

        val closeBtn = ImageButton(context).apply {
            setImageResource(R.drawable.ic_close)
            setBackgroundResource(R.drawable.bg_pill)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            contentDescription = "Close health"
            setOnClickListener { d.dismiss() }
        }
        header.addView(closeBtn, LinearLayout.LayoutParams(dp(36), dp(34)))
        root.addView(header)

        // 2. Status banner / down strip
        if (summary?.source != DataSource.POLARIS) {
            root.addView(
                TextView(context).apply {
                    text = "● Polaris hub unreachable"
                    textSize = 13f
                    typeface = Typeface.MONOSPACE
                    setTextColor(col(R.color.danger_text))
                    setBackgroundResource(R.drawable.bg_badge_err)
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10)
                }
            )
        } else if (summary.downServices.isEmpty()) {
            root.addView(
                TextView(context).apply {
                    text = "● All monitored homelab services operational"
                    textSize = 13f
                    setTextColor(col(R.color.emerald))
                    setBackgroundResource(R.drawable.bg_tile)
                    setPadding(dp(12), dp(9), dp(12), dp(9))
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10)
                }
            )
        } else {
            val strip = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            summary.downServices.forEachIndexed { idx, svc ->
                strip.addView(
                    TextView(context).apply {
                        text = "● $svc"
                        textSize = 12f
                        typeface = Typeface.MONOSPACE
                        setTextColor(col(R.color.danger_text))
                        setBackgroundResource(R.drawable.bg_badge_err)
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        setSingleLine(true)
                    },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        if (idx < summary.downServices.lastIndex) marginEnd = dp(6)
                    }
                )
            }
            val hs = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                addView(strip)
            }
            root.addView(
                hs,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10)
                }
            )
        }

        // 3. Fedora Server row
        val metrics = summary?.serverMetrics
        if (metrics != null) {
            root.addView(sectionLabel("Fedora Server"))
            val serverRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            val cards = mutableListOf<Triple<String, String, Boolean>>()
            metrics.ramPct?.let { cards.add(Triple("RAM", "$it%", it >= 85)) }
            metrics.swapPct?.let { cards.add(Triple("Swap", "$it%", it >= 80)) }
            metrics.diskPct?.let { cards.add(Triple("Disk /", "$it%", it >= 85)) }
            val cpuParts = mutableListOf<String>()
            if (metrics.loadAvg.isNotBlank()) cpuParts.add(metrics.loadAvg)
            metrics.cpuTempC?.let { cpuParts.add("${it}°C") }
            if (cpuParts.isNotEmpty()) {
                cards.add(Triple("CPU", cpuParts.joinToString(" · "), (metrics.cpuTempC ?: 0) >= 80))
            }
            cards.forEachIndexed { idx, (label, value, warn) ->
                serverRow.addView(
                    metricCard(label, value, warn),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx < cards.lastIndex) marginEnd = dp(6)
                    }
                )
            }
            root.addView(
                serverRow,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10)
                }
            )
        }

        // 4. Wall Panel Telemetry row
        root.addView(sectionLabel("Wall Panel"))
        val panelRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val batText = "${battery.levelPct}% · ${if (battery.isPlugged) "AC" else "Bat"}"
        val batWarn = !battery.isPlugged && battery.levelPct <= 20
        val thermalText = buildString {
            append(String.format(Locale.US, "%.1f°C", battery.tempC))
            if (battery.voltageMv > 0) {
                append(String.format(Locale.US, " · %.2fV", battery.voltageMv / 1000f))
            }
        }
        val thermalWarn = battery.tempC >= 39f
        val luxLabel = if (light.lux != null) "${light.lux.toInt()} lx" else light.source
        val displayText = "$luxLabel · ${(light.screenBrightness * 100).toInt()}%"

        panelRow.addView(metricCard("Battery", batText, batWarn), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        panelRow.addView(metricCard("Thermal", thermalText, thermalWarn), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        panelRow.addView(metricCard("Display", displayText, false), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(
            panelRow,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                if (!summary?.actions.isNullOrEmpty()) bottomMargin = dp(10)
            }
        )

        // 5. Quick Actions row
        val actions = summary?.actions.orEmpty().take(4)
        if (actions.isNotEmpty()) {
            root.addView(sectionLabel("Quick Actions"))
            val actRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            actions.forEachIndexed { idx, act ->
                val pill = TextView(context).apply {
                    text = if (act.icon.isNotBlank()) "${act.icon}  ${act.name}" else act.name
                    textSize = 12f
                    setTextColor(col(R.color.fg_soft))
                    setBackgroundResource(R.drawable.bg_pill)
                    gravity = Gravity.CENTER
                    setSingleLine(true)
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    setOnClickListener {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        repository.runActionAsync(act.id) { ok, err ->
                            mainHandler.post {
                                Toast.makeText(
                                    context,
                                    if (ok) "${act.name} ✓" else (err ?: "Action failed"),
                                    Toast.LENGTH_SHORT
                                ).show()
                                if (ok) onRefreshNow()
                            }
                        }
                    }
                }
                actRow.addView(
                    pill,
                    LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                        if (idx < actions.lastIndex) marginEnd = dp(6)
                    }
                )
            }
            root.addView(actRow)
        }

        d.setContentView(frame)
        d.setCanceledOnTouchOutside(true)
        d.window?.apply {
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.TOP)
        }
        d.setOnDismissListener {
            dialog = null
            onDismissed()
        }
        d.show()
    }

    private fun sectionLabel(title: String): TextView = TextView(context).apply {
        text = title
        textSize = 11.5f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(col(R.color.fg_muted))
        setPadding(0, 0, 0, dp(5))
    }

    private fun metricCard(label: String, value: String, warn: Boolean): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.bg_tile)
        setPadding(dp(10), dp(8), dp(10), dp(8))
        addView(
            TextView(context).apply {
                text = label
                textSize = 11f
                setTextColor(col(R.color.fg_muted))
                setSingleLine(true)
            }
        )
        addView(
            TextView(context).apply {
                text = value
                textSize = 13.5f
                typeface = Typeface.MONOSPACE
                setTextColor(col(if (warn) R.color.danger_text else R.color.fg_primary))
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, 0)
            }
        )
    }
}
