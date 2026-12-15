package com.quietpanel.app.ui

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.PanelAction
import com.quietpanel.app.data.PanelRepository
import com.quietpanel.app.data.SmartDevice
import com.quietpanel.app.databinding.DialogSmartHomeBinding

class SmartHomeDialog(
    private val context: Context,
    private val repository: PanelRepository,
    private val onBackToControls: () -> Unit,
    private val onRefreshNeeded: () -> Unit,
    private val onDismissed: () -> Unit = {}
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeDialog: Dialog? = null
    private val autoCloseRunnable = Runnable { activeDialog?.dismiss() }

    private fun armAutoClose() {
        mainHandler.removeCallbacks(autoCloseRunnable)
        mainHandler.postDelayed(autoCloseRunnable, 20_000L)
    }

    fun show(devices: List<SmartDevice>, actions: List<PanelAction> = emptyList()) {
        val b = DialogSmartHomeBinding.inflate(LayoutInflater.from(context))
        val dialog = Dialog(context, R.style.Theme_QuietPanel_Dialog).apply {
            setContentView(b.root)
            setCanceledOnTouchOutside(true)
            window?.apply {
                setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
                setGravity(Gravity.TOP)
            }
        }
        activeDialog = dialog

        var navigatingBack = false
        val density = context.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val currentDevices = devices.ifEmpty {
            listOf(
                SmartDevice("lamp1", "Lamp 1", "Tapo L530 · Standby", false, false),
                SmartDevice("lamp2", "Lamp 2", "Tapo L530 · Standby", false, false)
            )
        }.toMutableList()

        b.homeDevicesContainer.orientation = LinearLayout.VERTICAL

        fun deviceSubtitle(device: SmartDevice): String {
            return if (device.isOn && device.brightness != null) {
                "On · ${device.brightness}%"
            } else {
                device.subtitle
            }
        }

        fun sendUpdate(device: SmartDevice, on: Boolean? = null, brightness: Int? = null, preset: String? = null) {
            repository.setSmartDeviceAsync(device, on = on, brightness = brightness, preset = preset) { ok, err ->
                mainHandler.post {
                    if (ok) {
                        onRefreshNeeded()
                    } else if (!err.isNullOrBlank()) {
                        Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        lateinit var renderGrid: () -> Unit
        renderGrid = {
            b.homeDevicesContainer.removeAllViews()
            val accentColor = ContextCompat.getColor(context, R.color.accent)
            val mutedColor = ContextCompat.getColor(context, R.color.fg_muted)
            val primaryColor = ContextCompat.getColor(context, R.color.fg_primary)
            val softColor = ContextCompat.getColor(context, R.color.fg_soft)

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
                            if (colIdx == 0) marginEnd = dp(10)
                        }
                    }

                    val headerRow = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    val icon = ImageView(context).apply {
                        setImageResource(R.drawable.ic_bulb)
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
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setTextColor(if (device.isOn) accentColor else mutedColor)
                    }
                    textCol.addView(title)
                    textCol.addView(sub)
                    headerRow.addView(icon)
                    headerRow.addView(textCol)

                    headerRow.setOnClickListener {
                        armAutoClose()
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

                    if (device.interactive && (device.supportsDim || device.brightness != null)) {
                        val seek = SeekBar(context).apply {
                            max = 100
                            progress = (device.brightness ?: if (device.isOn) 100 else 50).coerceIn(1, 100)
                            progressTintList = ColorStateList.valueOf(accentColor)
                            thumbTintList = ColorStateList.valueOf(accentColor)
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply {
                                topMargin = dp(8)
                            }
                            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                                    if (fromUser) {
                                        val pct = progress.coerceAtLeast(1)
                                        sub.text = "On · $pct%"
                                        sub.setTextColor(accentColor)
                                        armAutoClose()
                                    }
                                }

                                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                                    armAutoClose()
                                }

                                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                                    val pct = (seekBar?.progress ?: 100).coerceAtLeast(1)
                                    armAutoClose()
                                    currentDevices[globalIdx] = device.copy(
                                        isOn = true,
                                        brightness = pct,
                                        subtitle = "On · $pct%"
                                    )
                                    renderGrid()
                                    sendUpdate(device, on = true, brightness = pct)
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
                                topMargin = dp(8)
                            }
                        }
                        presets.forEachIndexed { pIdx, (labelText, presetKey, presetBrightness) ->
                            val pill = TextView(context).apply {
                                text = labelText
                                textSize = 11f
                                gravity = Gravity.CENTER
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                setTextColor(softColor)
                                setBackgroundResource(R.drawable.bg_pill)
                                layoutParams = LinearLayout.LayoutParams(0, dp(28), 1f).apply {
                                    if (pIdx < presets.lastIndex) marginEnd = dp(6)
                                }
                                setOnClickListener {
                                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                    armAutoClose()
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
                    val spacer = View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                    }
                    row.addView(spacer)
                }

                b.homeDevicesContainer.addView(row)
            }
        }

        renderGrid()

        // v2: scene / action buttons from Polaris (config "actions") in dedicated container
        if (actions.isNotEmpty()) {
            val parent = b.homeDevicesContainer.parent as LinearLayout
            val actionsContainer = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(10)
                }
            }
            val shownActions = actions.take(5)
            shownActions.forEachIndexed { i, a ->
                val pill = TextView(context).apply {
                    text = if (a.icon.isNotBlank()) "${a.icon}  ${a.name}" else a.name
                    textSize = 12.5f
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(ContextCompat.getColor(context, R.color.fg_soft))
                    setBackgroundResource(R.drawable.bg_pill)
                    layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                        if (i < shownActions.lastIndex) marginEnd = dp(8)
                    }
                    setOnClickListener {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        armAutoClose()
                        repository.runActionAsync(a.id) { ok, err ->
                            mainHandler.post {
                                Toast.makeText(context, if (ok) "${a.name} ✓" else (err ?: "Failed"), Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
                actionsContainer.addView(pill)
            }
            parent.addView(actionsContainer, parent.indexOfChild(b.homeDevicesContainer) + 1)
        }

        if (devices.any { it.interactive }) b.txtHomeNote.visibility = View.GONE

        b.btnHomeBack.setOnClickListener {
            navigatingBack = true
            dialog.dismiss()
            onBackToControls()
        }
        b.btnHomeClose.setOnClickListener { dialog.dismiss() }

        dialog.setOnDismissListener {
            mainHandler.removeCallbacks(autoCloseRunnable)
            if (activeDialog === dialog) activeDialog = null
            if (!navigatingBack) onDismissed()
        }

        dialog.show()
        armAutoClose()
    }

    private fun performHapticFeedbackOrSkip(v: View) {
        try {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        } catch (_: Exception) {
        }
    }
}
