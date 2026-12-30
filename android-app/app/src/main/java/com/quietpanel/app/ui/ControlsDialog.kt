package com.quietpanel.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.DataSource
import com.quietpanel.app.data.PanelPrefs
import com.quietpanel.app.data.PanelRepository
import com.quietpanel.app.data.PanelSummary
import com.quietpanel.app.voice.TimeKeeper

class ControlsDialog(
    private val context: Context,
    private val repository: PanelRepository,
    private val keeper: TimeKeeper,
    private val currentSummary: PanelSummary?,
    private val onOpenSmartHome: () -> Unit,
    private val onOpenTimers: () -> Unit,
    private val onOpenShopping: () -> Unit,
    private val onOpenTransit: () -> Unit,
    private val onOpenHealth: () -> Unit,
    private val onStartSlideshow: () -> Unit,
    private val onSwitchScene: () -> Unit,
    private val onToggleCycle: () -> Unit,
    private val onToggleOrientation: () -> Unit,
    private val onOpenSettings: () -> Unit,
    private val onInstallUpdate: () -> Unit = {},
    private val isSettingsLocked: Boolean = false,
    private val onRequestSettingsUnlock: () -> Unit = {},
    private val onDismissed: () -> Unit = {}
) {
    private data class BentoTile(
        val iconRes: Int,
        val title: String,
        val subtitle: String,
        val active: Boolean = false,
        val subtitleColor: Int? = null,
        val action: () -> Unit
    )

    private fun dp(v: Int): Int = PanelSheet.dp(context, v)
    private fun col(id: Int): Int = ContextCompat.getColor(context, id)

    @SuppressLint("ClickableViewAccessibility")
    fun show() {
        val prefs = PanelPrefs(context)
        val panelTag = DisplayProfileManager.resolvePanelType(
            context,
            DisplayProfileManager.DisplayMode.fromKey(prefs.displayMode)
        ).name
        val holdHandler = Handler(Looper.getMainLooper())
        lateinit var holdRunnable: Runnable
        val sheet = PanelSheet.create(
            context = context,
            autoCloseMs = 25_000L,
            onDismissed = {
                holdHandler.removeCallbacksAndMessages(null)
                onDismissed()
            }
        )

        val verText = if (repository.appVersion.isNotBlank()) "v${repository.appVersion}" else "Panel"
        val connText = if (currentSummary?.source == DataSource.POLARIS) {
            context.getString(R.string.status_connected)
        } else {
            context.getString(R.string.status_offline)
        }

        val settingsBtn = PanelSheet.iconButton(context, R.drawable.ic_settings, context.getString(R.string.title_settings)) {
            if (!isSettingsLocked) {
                sheet.dismiss()
                onOpenSettings()
            }
        }
        if (isSettingsLocked) {
            var holdTriggered = false
            holdRunnable = Runnable {
                if (sheet.dialog.isShowing) {
                    holdTriggered = true
                    settingsBtn.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    sheet.dismiss()
                    onRequestSettingsUnlock()
                }
            }
            settingsBtn.setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        holdTriggered = false
                        sheet.armAutoClose()
                        holdHandler.removeCallbacks(holdRunnable)
                        holdHandler.postDelayed(holdRunnable, 3000L)
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        holdHandler.removeCallbacks(holdRunnable)
                        if (!holdTriggered) {
                            Toast.makeText(
                                context,
                                context.getString(R.string.settings_hold_to_unlock),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        holdHandler.removeCallbacks(holdRunnable)
                        true
                    }
                    else -> false
                }
            }
        }

        sheet.setHeader(
            PanelSheet.header(
                context = context,
                title = context.getString(R.string.title_command_center),
                subtitle = "$verText · $connText · $panelTag",
                trailingViews = listOf(settingsBtn),
                onClose = { sheet.dismiss() }
            )
        )

        if (currentSummary != null && repository.isUpdateAvailable(currentSummary.latestVersion, currentSummary.latestCode)) {
            val updatePill = PanelSheet.pill(
                context = context,
                label = "⬇ Update v${currentSummary.latestVersion}",
                active = true
            ) {
                sheet.dismiss()
                onInstallUpdate()
            }.apply {
                typeface = Typeface.DEFAULT_BOLD
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(36)
                ).apply {
                    bottomMargin = dp(10)
                }
            }
            sheet.container.addView(updatePill)
        }

        val activeLights = currentSummary?.smartDevices?.count { it.isOn } ?: 0
        val timerBadge = keeper.badgeText()
        val shoppingCount = currentSummary?.shoppingCount
        val downCount = currentSummary?.downServices?.size ?: 0

        val tiles = listOf(
            BentoTile(
                iconRes = R.drawable.ic_bulb,
                title = "Smart Home",
                subtitle = if (activeLights > 0) "$activeLights on" else "Standby",
                active = activeLights > 0,
                action = onOpenSmartHome
            ),
            BentoTile(
                iconRes = R.drawable.ic_timer,
                title = "Timers",
                subtitle = timerBadge ?: "Start timer",
                active = timerBadge != null,
                action = onOpenTimers
            ),
            BentoTile(
                iconRes = R.drawable.ic_cart,
                title = "Shopping",
                subtitle = if (shoppingCount != null) "$shoppingCount items" else "View list",
                action = onOpenShopping
            ),
            BentoTile(
                iconRes = R.drawable.ic_train,
                title = "Departures",
                subtitle = "Live board",
                action = onOpenTransit
            ),
            BentoTile(
                iconRes = R.drawable.ic_slideshow,
                title = "Photo Frame",
                subtitle = "Start slideshow",
                action = onStartSlideshow
            ),
            BentoTile(
                iconRes = R.drawable.ic_server,
                title = "System Health",
                subtitle = if (downCount > 0) "$downCount down" else "All nominal",
                subtitleColor = col(if (downCount > 0) R.color.danger_text else R.color.emerald),
                action = onOpenHealth
            )
        )

        val rows = tiles.chunked(2)
        rows.forEachIndexed { rowIdx, pair ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = if (rowIdx < rows.lastIndex) dp(8) else dp(12)
                }
            }
            pair.forEachIndexed { colIdx, item ->
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundResource(if (item.active) R.drawable.bg_pill_active else R.drawable.bg_tile)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    layoutParams = LinearLayout.LayoutParams(0, dp(78), 1f).apply {
                        if (colIdx == 0) marginEnd = dp(8)
                    }
                    setOnClickListener {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        sheet.dismiss()
                        item.action()
                    }
                }
                val icon = ImageView(context).apply {
                    setImageResource(item.iconRes)
                    if (item.active) {
                        ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(col(R.color.accent)))
                    }
                    layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply {
                        marginEnd = dp(10)
                    }
                }
                val textCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                textCol.addView(TextView(context).apply {
                    text = item.title
                    textSize = 13.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(col(R.color.fg_primary))
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                textCol.addView(TextView(context).apply {
                    text = item.subtitle
                    textSize = 11f
                    typeface = Typeface.MONOSPACE
                    setTextColor(item.subtitleColor ?: col(if (item.active) R.color.accent else R.color.fg_muted))
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(2), 0, 0)
                })
                card.addView(icon)
                card.addView(textCol)
                row.addView(card)
            }
            sheet.container.addView(row)
        }

        // Bottom Segmented Action Strip
        val actionStrip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val switchScenePill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_pill)
            setPadding(dp(8), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(6) }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                sheet.armAutoClose()
                onSwitchScene()
            }
        }
        switchScenePill.addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_expand)
            ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(col(R.color.fg_soft)))
            layoutParams = LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(5) }
        })
        switchScenePill.addView(TextView(context).apply {
            text = "Switch Scene"
            textSize = 12f
            setTextColor(col(R.color.fg_soft))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })

        lateinit var cyclePill: TextView
        fun refreshCyclePill() {
            val active = prefs.autoCycle
            cyclePill.text = "Cycle: ${if (active) "On" else "Off"}"
            cyclePill.setBackgroundResource(if (active) R.drawable.bg_pill_active else R.drawable.bg_pill)
            cyclePill.setTextColor(col(if (active) R.color.accent else R.color.fg_soft))
        }
        cyclePill = TextView(context).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(8), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(6) }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                sheet.armAutoClose()
                onToggleCycle()
                refreshCyclePill()
            }
        }
        refreshCyclePill()

        lateinit var orientPill: TextView
        fun refreshOrientPill() {
            val locked = prefs.orientationMode != 0
            val label = when (prefs.orientationMode) {
                1 -> "Landscape"
                2 -> "Portrait"
                3 -> "Rev Land"
                else -> "Auto"
            }
            orientPill.text = "Rotation: $label"
            orientPill.setBackgroundResource(if (locked) R.drawable.bg_pill_active else R.drawable.bg_pill)
            orientPill.setTextColor(col(if (locked) R.color.accent else R.color.fg_soft))
        }
        orientPill = TextView(context).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(8), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f)
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                sheet.armAutoClose()
                onToggleOrientation()
                refreshOrientPill()
            }
        }
        refreshOrientPill()

        actionStrip.addView(switchScenePill)
        actionStrip.addView(cyclePill)
        actionStrip.addView(orientPill)
        sheet.container.addView(actionStrip)

        sheet.dialog.show()
    }
}
