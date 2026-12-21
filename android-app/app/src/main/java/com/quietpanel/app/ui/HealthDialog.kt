package com.quietpanel.app.ui

import android.app.ActivityManager
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.DataSource
import com.quietpanel.app.data.PanelPrefs
import com.quietpanel.app.data.PanelRepository
import com.quietpanel.app.data.PanelSummary
import com.quietpanel.app.sensor.AmbientBrightnessController
import com.quietpanel.app.sensor.BatterySafetyMonitor
import java.util.Locale

class HealthDialog(
    private val context: Context,
    private val repository: PanelRepository,
    private val onRefreshNow: () -> Unit,
    private val micRmsProvider: () -> Float = { 0f },
    private val onTestChime: () -> Unit = {},
    private val onDismissed: () -> Unit = {}
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeSheet: PanelSheet.SheetHandle? = null

    private fun dp(v: Int): Int = PanelSheet.dp(context, v)
    private fun col(id: Int): Int = ContextCompat.getColor(context, id)

    fun show(
        summary: PanelSummary?,
        battery: BatterySafetyMonitor.BatteryState,
        light: AmbientBrightnessController.LightState
    ) {
        activeSheet?.dismiss()
        lateinit var sheet: PanelSheet.SheetHandle
        sheet = PanelSheet.create(
            context = context,
            onDismissed = {
                mainHandler.removeCallbacksAndMessages(null)
                activeSheet = null
                onDismissed()
            }
        )
        activeSheet = sheet

        val sourceLabel = summary?.source?.name ?: context.getString(R.string.status_offline)
        val verSuffix = if (repository.appVersion.isNotBlank()) " · v${repository.appVersion}" else ""
        val reloadBtn = PanelSheet.iconButton(context, R.drawable.ic_reload, "Refresh health") {
            sheet.dismiss()
            onRefreshNow()
        }

        sheet.setHeader(
            PanelSheet.header(
                context = context,
                title = context.getString(R.string.title_health),
                subtitle = "$sourceLabel$verSuffix",
                trailingViews = listOf(reloadBtn),
                onClose = { sheet.dismiss() }
            )
        )

        // Down services / status banner
        val prefs = PanelPrefs(context)
        if (prefs.needsRelink && prefs.panelToken.isNotBlank()) {
            sheet.container.addView(
                TextView(context).apply {
                    text = "● ${context.getString(R.string.link_needs_relink)}"
                    textSize = 12.5f
                    typeface = Typeface.MONOSPACE
                    setTextColor(col(R.color.danger_text))
                    setBackgroundResource(R.drawable.bg_badge_err)
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
            )
        }
        if (summary?.source != DataSource.POLARIS) {
            sheet.container.addView(
                TextView(context).apply {
                    text = "● Polaris hub unreachable"
                    textSize = 13f
                    typeface = Typeface.MONOSPACE
                    setTextColor(col(R.color.danger_text))
                    setBackgroundResource(R.drawable.bg_badge_err)
                    setPadding(dp(12), dp(9), dp(12), dp(9))
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10)
                }
            )
        } else if (summary.downServices.isEmpty()) {
            sheet.container.addView(
                TextView(context).apply {
                    text = "● All systems nominal"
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
            sheet.container.addView(
                hs,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10)
                }
            )
        }

        // Server Metrics Bento (4 cards with progress bars)
        val metrics = summary?.serverMetrics
        if (metrics != null) {
            sheet.container.addView(PanelSheet.sectionTitle(context, "Server Metrics", topDp = 4))
            val serverRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }

            val cpuText = buildString {
                if (metrics.loadAvg.isNotBlank()) append(metrics.loadAvg)
                metrics.cpuTempC?.let {
                    if (isNotEmpty()) append(" · ")
                    append("${it}°C")
                }
            }.ifBlank { "—" }
            val cpuPct = metrics.cpuTempC ?: ((metrics.loadAvg.split(' ').firstOrNull()?.toFloatOrNull() ?: 0f) * 25f).toInt().coerceIn(0, 100)

            val cards = listOf(
                Triple("RAM", metrics.ramPct?.let { "$it%" } ?: "—", metrics.ramPct ?: 0),
                Triple("Swap", metrics.swapPct?.let { "$it%" } ?: "—", metrics.swapPct ?: 0),
                Triple("Disk /", metrics.diskPct?.let { "$it%" } ?: "—", metrics.diskPct ?: 0),
                Triple("CPU", cpuText, cpuPct)
            )
            cards.forEachIndexed { idx, (label, valText, pct) ->
                serverRow.addView(
                    metricBarCard(label, valText, pct),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx < cards.lastIndex) marginEnd = dp(6)
                    }
                )
            }
            sheet.container.addView(
                serverRow,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(10)
                }
            )
        }

        // Wall Panel Telemetry Bento
        sheet.container.addView(PanelSheet.sectionTitle(context, "Wall Panel Telemetry", topDp = 4))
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
        sheet.container.addView(panelRow)

        // Quick Actions
        val actions = summary?.actions.orEmpty().take(4)
        if (actions.isNotEmpty()) {
            sheet.container.addView(PanelSheet.sectionTitle(context, "Quick Actions", topDp = 12))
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
                    setOnClickListener { v ->
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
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
            sheet.container.addView(actRow)
        }

        // Hardware & Display Diagnostics card
        val detected = DisplayProfileManager.detectPanel(context)
        val resolvedType = DisplayProfileManager.resolvePanelType(
            context,
            DisplayProfileManager.DisplayMode.fromKey(prefs.displayMode)
        )
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val ramGb = memInfo.totalMem / 1024.0 / 1024.0 / 1024.0

        sheet.container.addView(PanelSheet.sectionTitle(context, context.getString(R.string.section_diagnostics), topDp = 12))
        val diagCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_tile)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        diagCard.addView(TextView(context).apply {
            text = String.format(
                Locale.US,
                "%s %s · API %d · %.1f GB RAM",
                Build.MANUFACTURER,
                Build.MODEL,
                Build.VERSION.SDK_INT,
                ramGb
            )
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(col(R.color.fg_primary))
        })
        diagCard.addView(TextView(context).apply {
            text = "Panel: ${resolvedType.name} (${prefs.displayMode}) · ${detected.reason}"
            textSize = 11.5f
            setTextColor(col(R.color.fg_muted))
            setPadding(0, dp(4), 0, dp(2))
        })
        val ch = summary?.updateChannel?.ifBlank { prefs.updateChannel } ?: prefs.updateChannel
        diagCard.addView(TextView(context).apply {
            text = if (ch.equals("dev", ignoreCase = true)) "Updates: test channel" else "Updates: stable"
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(col(R.color.fg_muted))
            setPadding(0, 0, 0, dp(8))
        })

        val rmsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        rmsRow.addView(TextView(context).apply {
            text = "Mic"
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(col(R.color.fg_muted))
            layoutParams = LinearLayout.LayoutParams(dp(34), LinearLayout.LayoutParams.WRAP_CONTENT)
        })
        val rmsTrack = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GradientDrawable().apply {
                cornerRadius = dp(3).toFloat()
                setColor(col(R.color.bar_track))
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(8), 1f).apply { marginEnd = dp(10) }
        }
        val rmsFill = View(context).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(3).toFloat()
                setColor(col(R.color.accent))
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0f)
        }
        val rmsSpace = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        }
        rmsTrack.addView(rmsFill)
        rmsTrack.addView(rmsSpace)
        rmsRow.addView(rmsTrack)
        rmsRow.addView(PanelSheet.pill(context, "Test Chime", active = false) {
            onTestChime()
        }.apply {
            textSize = 11.5f
            setPadding(dp(12), dp(6), dp(12), dp(6))
        })
        diagCard.addView(rmsRow)
        sheet.container.addView(diagCard)

        val rmsPoll = object : Runnable {
            override fun run() {
                if (activeSheet == null) return
                val level = micRmsProvider().coerceIn(0f, 1f)
                (rmsFill.layoutParams as LinearLayout.LayoutParams).weight = level
                (rmsSpace.layoutParams as LinearLayout.LayoutParams).weight = 1f - level
                rmsTrack.requestLayout()
                mainHandler.postDelayed(this, 150L)
            }
        }

        sheet.dialog.show()
        mainHandler.postDelayed(rmsPoll, 150L)
    }

    private fun metricBarCard(label: String, value: String, pct: Int): LinearLayout {
        val clamped = pct.coerceIn(0, 100)
        val warn = clamped >= 80
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_tile)
            setPadding(dp(10), dp(9), dp(10), dp(9))
            addView(TextView(context).apply {
                text = label
                textSize = 11f
                setTextColor(col(R.color.fg_muted))
                setSingleLine(true)
            })
            addView(TextView(context).apply {
                text = value
                textSize = 14f
                typeface = Typeface.MONOSPACE
                setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
                setTextColor(col(if (warn) R.color.danger_text else R.color.fg_primary))
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, dp(6))
            })

            val barTrack = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                background = GradientDrawable().apply {
                    cornerRadius = dp(2).toFloat()
                    setColor(col(R.color.bar_track))
                }
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(3))
            }
            if (clamped > 0) {
                barTrack.addView(View(context).apply {
                    background = GradientDrawable().apply {
                        cornerRadius = dp(2).toFloat()
                        setColor(col(if (warn) R.color.danger_text else R.color.accent))
                    }
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, clamped.toFloat())
                })
            }
            if (clamped < 100) {
                barTrack.addView(View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, (100 - clamped).toFloat())
                })
            }
            addView(barTrack)
        }
    }

    private fun metricCard(label: String, value: String, warn: Boolean): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.bg_tile)
        setPadding(dp(10), dp(9), dp(10), dp(9))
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
