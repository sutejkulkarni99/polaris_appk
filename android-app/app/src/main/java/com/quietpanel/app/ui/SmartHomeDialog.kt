package com.quietpanel.app.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.PanelAction
import com.quietpanel.app.data.PanelPrefs
import com.quietpanel.app.data.PanelRepository
import com.quietpanel.app.data.SmartDevice

class SmartHomeDialog(
    private val context: Context,
    private val repository: PanelRepository,
    private val onBackToControls: () -> Unit,
    private val onRefreshNeeded: () -> Unit,
    private val onDismissed: () -> Unit = {}
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeSheet: PanelSheet.SheetHandle? = null

    private fun dp(v: Int): Int = PanelSheet.dp(context, v)
    private fun col(id: Int): Int = ContextCompat.getColor(context, id)

    fun show(devices: List<SmartDevice>, actions: List<PanelAction> = emptyList()) {
        activeSheet?.dismiss()
        var navigatingBack = false
        val prefs = PanelPrefs(context)
        val pendingDimRunnables = mutableMapOf<String, Runnable>()

        val sheet = PanelSheet.create(
            context = context,
            autoCloseMs = 20_000L,
            onDismissed = {
                pendingDimRunnables.clear()
                mainHandler.removeCallbacksAndMessages(null)
                activeSheet = null
                if (!navigatingBack) onDismissed()
            }
        )
        activeSheet = sheet

        sheet.setHeader(
            PanelSheet.header(
                context = context,
                title = context.getString(R.string.title_smart_home),
                subtitle = "2-Column Control",
                onBack = {
                    navigatingBack = true
                    sheet.dismiss()
                    onBackToControls()
                },
                onClose = { sheet.dismiss() }
            )
        )

        val currentDevices = devices.ifEmpty {
            listOf(
                SmartDevice("lamp1", "Lamp 1", "Tapo L530 · Standby", false, false),
                SmartDevice("lamp2", "Lamp 2", "Tapo L530 · Standby", false, false)
            )
        }.toMutableList()

        fun deviceSubtitle(device: SmartDevice): String {
            return when {
                !device.interactive -> device.subtitle
                device.isOn && device.brightness != null -> "On · ${device.brightness}%"
                device.isOn -> "On"
                else -> "Off"
            }
        }

        fun sendUpdate(
            device: SmartDevice,
            on: Boolean? = null,
            brightness: Int? = null,
            preset: String? = null,
            refreshAfter: Boolean = true
        ) {
            repository.setSmartDeviceAsync(device, on = on, brightness = brightness, preset = preset) { ok, err ->
                mainHandler.post {
                    if (ok && refreshAfter) {
                        onRefreshNeeded()
                    } else if (!ok && !err.isNullOrBlank()) {
                        Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        val devicesContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        lateinit var renderGrid: () -> Unit

        // Top quick scene strip
        val sceneStrip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
        }

        var previousSceneSnapshot: List<SmartDevice>? = null
        val undoBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_callout)
            setPadding(dp(12), dp(8), dp(10), dp(8))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
        }
        val undoMsg = TextView(context).apply {
            textSize = 12f
            setTextColor(col(R.color.fg_soft))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val undoBtn = PanelSheet.pill(context, context.getString(R.string.action_undo), active = true) {
            val snap = previousSceneSnapshot ?: return@pill
            previousSceneSnapshot = null
            undoBar.visibility = View.GONE
            sheet.armAutoClose()
            snap.forEachIndexed { i, prev ->
                if (i < currentDevices.size && prev.interactive) {
                    currentDevices[i] = prev
                    sendUpdate(
                        device = prev,
                        on = prev.isOn,
                        brightness = if (prev.isOn && (prev.supportsDim || prev.brightness != null)) prev.brightness else null,
                        refreshAfter = (i == snap.lastIndex)
                    )
                }
            }
            renderGrid()
        }.apply {
            textSize = 11.5f
            setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        undoBar.addView(undoMsg)
        undoBar.addView(undoBtn)
        val hideUndoRunnable = Runnable { undoBar.visibility = View.GONE }

        fun applyGroupScene(sceneLabel: String, on: Boolean, brightness: Int?, preset: String?) {
            sheet.armAutoClose()
            val snapshot = currentDevices.map { it.copy() }
            var anySent = false
            for (i in currentDevices.indices) {
                val dev = currentDevices[i]
                if (!dev.interactive) continue
                anySent = true
                val nextBri = if (on && (dev.supportsDim || dev.brightness != null)) {
                    brightness ?: dev.brightness ?: 100
                } else {
                    dev.brightness
                }
                val nextSub = when {
                    !on -> "Off"
                    nextBri != null -> "On · $nextBri%"
                    else -> "On"
                }
                currentDevices[i] = dev.copy(isOn = on, brightness = nextBri, subtitle = nextSub)
                sendUpdate(
                    device = dev,
                    on = on,
                    brightness = if (on && (dev.supportsDim || dev.brightness != null)) brightness else null,
                    preset = if (on && dev.supportsColorTemp) preset else null,
                    refreshAfter = (i == currentDevices.lastIndex)
                )
            }
            if (anySent) {
                previousSceneSnapshot = snapshot
                undoMsg.text = "Applied \"$sceneLabel\""
                undoBar.visibility = View.VISIBLE
                mainHandler.removeCallbacks(hideUndoRunnable)
                mainHandler.postDelayed(hideUndoRunnable, 7_000L)
                renderGrid()
            } else {
                Toast.makeText(context, "Connect Polaris with smart-home endpoints to control bulbs", Toast.LENGTH_SHORT).show()
            }
        }

        val scenes = listOf(
            Triple("All Off", false, Pair<Int?, String?>(null, null)),
            Triple("Daytime", true, Pair<Int?, String?>(100, "day")),
            Triple("Evening", true, Pair<Int?, String?>(40, "warm"))
        )
        scenes.forEachIndexed { idx, (label, targetOn, opts) ->
            val pill = PanelSheet.pill(context, label, active = false) {
                applyGroupScene(label, targetOn, opts.first, opts.second)
            }.apply {
                textSize = 12f
                layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                    if (idx < scenes.lastIndex) marginEnd = dp(8)
                }
            }
            sceneStrip.addView(pill)
        }
        sheet.container.addView(sceneStrip)
        sheet.container.addView(undoBar)
        sheet.container.addView(devicesContainer)

        renderGrid = {
            devicesContainer.removeAllViews()
            val accentColor = col(R.color.accent)
            val mutedColor = col(R.color.fg_muted)
            val primaryColor = col(R.color.fg_primary)
            val softColor = col(R.color.fg_soft)

            val pairs = currentDevices.chunked(2)
            pairs.forEachIndexed { rowIdx, pair ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        if (rowIdx < pairs.lastIndex) bottomMargin = dp(8)
                    }
                }

                pair.forEachIndexed { colIdx, device ->
                    val globalIdx = rowIdx * 2 + colIdx
                    val card = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(12), dp(12), dp(12), dp(12))
                        setBackgroundResource(if (device.isOn) R.drawable.bg_pill_active else R.drawable.bg_tile)
                        alpha = if (device.interactive) 1f else 0.72f
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (colIdx == 0) marginEnd = dp(8)
                        }
                    }

                    val headerRow = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    val icon = ImageView(context).apply {
                        setImageResource(R.drawable.ic_bulb)
                        ImageViewCompat.setImageTintList(
                            this,
                            ColorStateList.valueOf(if (device.isOn) accentColor else softColor)
                        )
                        layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply {
                            marginEnd = dp(10)
                        }
                    }
                    val textCol = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    val title = TextView(context).apply {
                        text = device.name
                        textSize = 14f
                        typeface = Typeface.DEFAULT_BOLD
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setTextColor(primaryColor)
                    }
                    val sub = TextView(context).apply {
                        text = deviceSubtitle(device)
                        textSize = 11.5f
                        typeface = Typeface.MONOSPACE
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setTextColor(if (device.isOn) accentColor else mutedColor)
                    }
                    textCol.addView(title)
                    textCol.addView(sub)
                    headerRow.addView(icon)
                    headerRow.addView(textCol)

                    headerRow.setOnClickListener {
                        sheet.armAutoClose()
                        performHapticFeedbackOrSkip(headerRow)
                        val targetOn = !device.isOn
                        if (device.interactive) {
                            val nextSub = if (targetOn) {
                                if (device.brightness != null) "On · ${device.brightness}%" else "On"
                            } else {
                                "Off"
                            }
                            currentDevices[globalIdx] = device.copy(isOn = targetOn, subtitle = nextSub)
                            renderGrid()
                        }
                        sendUpdate(device, on = targetOn)
                    }
                    card.addView(headerRow)

                    if (device.supportsDim || device.brightness != null) {
                        val seek = SeekBar(context).apply {
                            max = 100
                            progress = (device.brightness ?: 100).coerceIn(1, 100)
                            isEnabled = device.interactive
                            progressTintList = ColorStateList.valueOf(accentColor)
                            thumbTintList = ColorStateList.valueOf(accentColor)
                            setPadding(dp(8), 0, dp(8), 0)
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                dp(34)
                            ).apply {
                                topMargin = dp(6)
                            }
                            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                                    if (fromUser) {
                                        val pct = progress.coerceAtLeast(1)
                                        sub.text = "On · $pct%"
                                        sub.setTextColor(accentColor)
                                        sheet.armAutoClose()
                                        pendingDimRunnables[device.id]?.let { mainHandler.removeCallbacks(it) }
                                        val task = Runnable {
                                            pendingDimRunnables.remove(device.id)
                                            sendUpdate(device, on = true, brightness = pct, refreshAfter = false)
                                        }
                                        pendingDimRunnables[device.id] = task
                                        mainHandler.postDelayed(task, 180L)
                                    }
                                }

                                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                                    sheet.armAutoClose()
                                }

                                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                                    pendingDimRunnables.remove(device.id)?.let { mainHandler.removeCallbacks(it) }
                                    val pct = (seekBar?.progress ?: 100).coerceAtLeast(1)
                                    sheet.armAutoClose()
                                    currentDevices[globalIdx] = device.copy(
                                        isOn = true,
                                        brightness = pct,
                                        subtitle = "On · $pct%"
                                    )
                                    renderGrid()
                                    sendUpdate(device, on = true, brightness = pct, refreshAfter = true)
                                }
                            })
                        }
                        card.addView(seek)
                    }

                    if (device.interactive && (device.supportsColorTemp || device.supportsDim)) {
                        val presets = listOf(
                            Triple("Warm", "warm", null as Int?),
                            Triple("Day", "day", null as Int?),
                            Triple("Night 15%", "night", 15 as Int?)
                        )
                        val presetRow = LinearLayout(context).apply {
                            orientation = LinearLayout.HORIZONTAL
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply {
                                topMargin = dp(6)
                            }
                        }
                        presets.forEachIndexed { pIdx, (labelText, presetKey, presetBrightness) ->
                            val pill = TextView(context).apply {
                                text = labelText
                                textSize = 10.5f
                                gravity = Gravity.CENTER
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                setTextColor(softColor)
                                setBackgroundResource(R.drawable.bg_pill)
                                layoutParams = LinearLayout.LayoutParams(0, dp(26), 1f).apply {
                                    if (pIdx < presets.lastIndex) marginEnd = dp(5)
                                }
                                setOnClickListener { v ->
                                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                    sheet.armAutoClose()
                                    val nextBrightness = presetBrightness ?: device.brightness
                                    val nextSub = if (nextBrightness != null) "On · $nextBrightness%" else labelText
                                    currentDevices[globalIdx] = device.copy(
                                        isOn = true,
                                        brightness = nextBrightness,
                                        subtitle = nextSub
                                    )
                                    renderGrid()
                                    sendUpdate(device, on = true, brightness = presetBrightness, preset = presetKey)
                                }
                            }
                            presetRow.addView(pill)
                        }
                        card.addView(presetRow)
                    }

                    row.addView(card)
                }

                if (pair.size == 1) {
                    row.addView(View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                    })
                }
                devicesContainer.addView(row)
            }
        }

        renderGrid()

        if (actions.isNotEmpty()) {
            sheet.container.addView(PanelSheet.sectionTitle(context, "Scenes & Actions · ★ pin to Quick Deck", topDp = 12))
            val actionsContainer = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            val shownActions = actions.take(6)
            val starViews = mutableListOf<Pair<String, ImageView>>()
            fun syncStars() {
                val pinned = prefs.pinnedActionId
                starViews.forEach { (id, iv) ->
                    val isPinned = id == pinned
                    ImageViewCompat.setImageTintList(
                        iv,
                        ColorStateList.valueOf(col(if (isPinned) R.color.accent else R.color.fg_muted))
                    )
                    iv.alpha = if (isPinned) 1f else 0.55f
                }
            }
            shownActions.forEachIndexed { i, a ->
                val aRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        if (i < shownActions.lastIndex) bottomMargin = dp(6)
                    }
                }
                val pill = TextView(context).apply {
                    text = if (a.icon.isNotBlank()) "${a.icon} ${a.name}" else a.name
                    textSize = 12.5f
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(col(R.color.fg_soft))
                    setBackgroundResource(R.drawable.bg_pill)
                    setPadding(dp(14), 0, dp(12), 0)
                    layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(6) }
                    setOnClickListener { v ->
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        sheet.armAutoClose()
                        repository.runActionAsync(a.id) { ok, err ->
                            mainHandler.post {
                                Toast.makeText(context, if (ok) "${a.name} ✓" else (err ?: "Failed"), Toast.LENGTH_SHORT).show()
                                if (ok) onRefreshNeeded()
                            }
                        }
                    }
                }
                val starBtn = ImageView(context).apply {
                    setImageResource(R.drawable.ic_star)
                    setBackgroundResource(R.drawable.bg_pill)
                    setPadding(dp(9), dp(9), dp(9), dp(9))
                    contentDescription = "Pin to Quick Deck"
                    setOnClickListener { v ->
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        sheet.armAutoClose()
                        val nextPin = if (prefs.pinnedActionId == a.id) "" else a.id
                        prefs.pinnedActionId = nextPin
                        syncStars()
                        Toast.makeText(
                            context,
                            if (nextPin.isNotBlank()) "Pinned ${a.name} to Quick Deck" else "Unpinned",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                starViews.add(a.id to starBtn)
                aRow.addView(pill)
                aRow.addView(starBtn, LinearLayout.LayoutParams(dp(38), dp(38)))
                actionsContainer.addView(aRow)
            }
            syncStars()
            sheet.container.addView(actionsContainer)
        }

        if (devices.none { it.interactive }) {
            sheet.container.addView(TextView(context).apply {
                text = "Connect Polaris with smart-home endpoints in /api/panel/summary to control bulbs directly."
                textSize = 12f
                setTextColor(col(R.color.fg_muted))
                setPadding(0, dp(10), 0, 0)
            })
        }

        sheet.dialog.show()
    }

    private fun performHapticFeedbackOrSkip(v: View) {
        try {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        } catch (_: Exception) {
        }
    }
}
