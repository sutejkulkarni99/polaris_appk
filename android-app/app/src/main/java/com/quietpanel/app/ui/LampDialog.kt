package com.quietpanel.app.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.quietpanel.app.R
import com.quietpanel.app.data.LampState
import com.quietpanel.app.data.LightsState
import com.quietpanel.app.data.PanelRepository
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

class LampDialog(
    private val context: Context,
    private val repository: PanelRepository,
    private val targetId: String,
    private val initialState: LightsState,
    private val onBack: (LightsState) -> Unit,
    private val onRefreshNeeded: () -> Unit,
    private val onDismissed: () -> Unit = {}
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private fun dp(v: Int): Int = PanelSheet.dp(context, v)

    fun show() {
        val palette = PanelSheet.activePalette(context)
        var state = initialState
        var dismissed = false
        var navigatingBack = false

        fun seedLamp(s: LightsState): LampState {
            return if (targetId == "all") {
                s.lamps.firstOrNull { it.isOn } ?: s.lamps.firstOrNull()
                    ?: LampState("all", context.getString(R.string.lamp_both), true, false, 100, "white", 2700, 0, 0)
            } else {
                s.lamps.firstOrNull { it.id == targetId }
                    ?: LampState(targetId, targetId, true, false, 100, "white", 2700, 0, 0)
            }
        }

        val initialSeed = seedLamp(state)
        val minK = initialSeed.minK.coerceAtLeast(1500)
        val maxK = initialSeed.maxK.coerceAtLeast(minK + 100)
        val kStepCount = ((maxK - minK) / 100).coerceAtLeast(1)

        var localOn = initialSeed.isOn
        var localBri = (initialSeed.brightness ?: 100).coerceIn(1, 100)
        var localMode = if (initialSeed.mode == "color") "color" else "white"
        var localKelvin = (initialSeed.colorTempK ?: minK).coerceIn(minK, maxK)
        var localHue = (initialSeed.hue ?: 0).coerceIn(0, 360)
        var localSat = (initialSeed.sat ?: 0).coerceIn(0, 100)

        var lastGoodOn = localOn
        var lastGoodBri = localBri
        var lastGoodMode = localMode
        var lastGoodKelvin = localKelvin
        var lastGoodHue = localHue
        var lastGoodSat = localSat

        val allowed = state.allowed

        val sheet = PanelSheet.create(
            context = context,
            autoCloseMs = 45_000L,
            onDismissed = {
                dismissed = true
                mainHandler.removeCallbacksAndMessages(null)
                if (!navigatingBack) onDismissed()
            }
        )

        fun updateStateSnapshot(): LightsState {
            val updatedLamps = state.lamps.map { lamp ->
                if (targetId == "all" || lamp.id == targetId) {
                    lamp.copy(
                        isOn = localOn,
                        brightness = localBri,
                        mode = localMode,
                        colorTempK = localKelvin,
                        hue = localHue,
                        sat = localSat
                    )
                } else {
                    lamp
                }
            }
            state = state.copy(lamps = updatedLamps)
            return state
        }

        fun revertToLastGood() {
            localOn = lastGoodOn
            localBri = lastGoodBri
            localMode = lastGoodMode
            localKelvin = lastGoodKelvin
            localHue = lastGoodHue
            localSat = lastGoodSat
        }

        fun commitLastGood() {
            lastGoodOn = localOn
            lastGoodBri = localBri
            lastGoodMode = localMode
            lastGoodKelvin = localKelvin
            lastGoodHue = localHue
            lastGoodSat = localSat
        }

        val titleText = if (targetId == "all") {
            context.getString(R.string.lamp_both)
        } else {
            initialSeed.name
        }

        lateinit var syncUi: () -> Unit

        val powerPill = TextView(context).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minHeight = dp(36)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            isEnabled = allowed
            setOnClickListener { v ->
                if (!allowed) return@setOnClickListener
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                sheet.armAutoClose()
                val nextOn = !localOn
                localOn = nextOn
                syncUi()
                val body = JSONObject().put("id", targetId).put("on", nextOn)
                repository.setLightAsync(body) { ok, err ->
                    mainHandler.post {
                        if (dismissed) return@post
                        if (ok) {
                            commitLastGood()
                            onRefreshNeeded()
                        } else {
                            revertToLastGood()
                            syncUi()
                            if (!err.isNullOrBlank()) {
                                Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }
        }

        sheet.setHeader(
            PanelSheet.header(
                context = context,
                title = titleText,
                onBack = {
                    navigatingBack = true
                    val latest = updateStateSnapshot()
                    sheet.dismiss()
                    onBack(latest)
                },
                trailingViews = listOf(powerPill),
                onClose = { sheet.dismiss() }
            )
        )

        if (!allowed) {
            sheet.container.addView(TextView(context).apply {
                text = context.getString(R.string.lamp_not_allowed)
                textSize = 12.5f
                setTextColor(palette.fgMuted)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setBackgroundResource(R.drawable.bg_callout)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(10)
                }
            })
        }

        val controlsRoot = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            alpha = if (allowed) 1f else 0.45f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        // Brightness section
        val briHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(2)
            }
        }
        val briLabel = TextView(context).apply {
            text = context.getString(R.string.lamp_brightness)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.fgMuted)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val briValue = TextView(context).apply {
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            setTextColor(palette.fgPrimary)
        }
        briHeader.addView(briLabel)
        briHeader.addView(briValue)
        controlsRoot.addView(briHeader)

        val briSeek = SeekBar(context).apply {
            max = 99
            progress = (localBri - 1).coerceIn(0, 99)
            minimumHeight = dp(48)
            isEnabled = allowed
            progressTintList = ColorStateList.valueOf(palette.accent)
            thumbTintList = ColorStateList.valueOf(palette.accent)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(48)
            ).apply {
                bottomMargin = dp(10)
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser || !allowed) return
                    sheet.armAutoClose()
                    val pct = (progress + 1).coerceIn(1, 100)
                    localBri = pct
                    localOn = true
                    briValue.text = "$pct %"
                    val body = JSONObject().put("id", targetId).put("brightness", pct)
                    repository.setLightThrottledAsync("$targetId:bri", body, isFinal = false) { ok, err ->
                        mainHandler.post {
                            if (dismissed) return@post
                            if (ok) {
                                commitLastGood()
                            } else {
                                revertToLastGood()
                                syncUi()
                                if (!err.isNullOrBlank()) {
                                    Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                    sheet.armAutoClose()
                }

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    if (!allowed) return
                    sheet.armAutoClose()
                    val pct = ((seekBar?.progress ?: 99) + 1).coerceIn(1, 100)
                    localBri = pct
                    localOn = true
                    syncUi()
                    val body = JSONObject().put("id", targetId).put("brightness", pct)
                    repository.setLightThrottledAsync("$targetId:bri", body, isFinal = true) { ok, err ->
                        mainHandler.post {
                            if (dismissed) return@post
                            if (ok) {
                                commitLastGood()
                                onRefreshNeeded()
                            } else {
                                revertToLastGood()
                                syncUi()
                                if (!err.isNullOrBlank()) {
                                    Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                }
            })
        }
        controlsRoot.addView(briSeek)

        // Tabs: White | Colour
        val tabRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(12)
            }
        }
        val whiteTab = TextView(context).apply {
            text = context.getString(R.string.lamp_white)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minHeight = dp(38)
            isEnabled = allowed
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                marginEnd = dp(8)
            }
            setOnClickListener { v ->
                if (!allowed) return@setOnClickListener
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                sheet.armAutoClose()
                localMode = "white"
                syncUi()
            }
        }
        val colorTab = TextView(context).apply {
            text = context.getString(R.string.lamp_colour)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minHeight = dp(38)
            isEnabled = allowed
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
            setOnClickListener { v ->
                if (!allowed) return@setOnClickListener
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                sheet.armAutoClose()
                localMode = "color"
                syncUi()
            }
        }
        tabRow.addView(whiteTab)
        tabRow.addView(colorTab)
        controlsRoot.addView(tabRow)

        // White section
        val whiteSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val kelvinLabel = TextView(context).apply {
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.END
            setTextColor(palette.fgPrimary)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(4)
            }
        }
        whiteSection.addView(kelvinLabel)

        val kelvinTrackBg = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(
                Color.parseColor("#FFA757"),
                Color.parseColor("#FFE4CE"),
                Color.parseColor("#DCE6FF")
            )
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(999).toFloat()
            setSize(0, dp(12))
        }
        val kelvinSeek = SeekBar(context).apply {
            max = kStepCount
            progress = ((localKelvin - minK) / 100f).roundToInt().coerceIn(0, kStepCount)
            minimumHeight = dp(44)
            isEnabled = allowed
            progressDrawable = kelvinTrackBg
            splitTrack = false
            thumbTintList = ColorStateList.valueOf(Color.WHITE)
            setPadding(dp(12), dp(14), dp(12), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(44)
            ).apply {
                bottomMargin = dp(12)
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser || !allowed) return
                    sheet.armAutoClose()
                    val k = (minK + progress * 100).coerceIn(minK, maxK)
                    localKelvin = k
                    localMode = "white"
                    localOn = true
                    kelvinLabel.text = "$k K"
                    val body = JSONObject().put("id", targetId).put("color_temp_k", k)
                    repository.setLightThrottledAsync("$targetId:kelvin", body, isFinal = false) { ok, err ->
                        mainHandler.post {
                            if (dismissed) return@post
                            if (ok) {
                                commitLastGood()
                            } else {
                                revertToLastGood()
                                syncUi()
                                if (!err.isNullOrBlank()) {
                                    Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                    sheet.armAutoClose()
                }

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    if (!allowed) return
                    sheet.armAutoClose()
                    val p = seekBar?.progress ?: 0
                    val k = (minK + p * 100).coerceIn(minK, maxK)
                    localKelvin = k
                    localMode = "white"
                    localOn = true
                    syncUi()
                    val body = JSONObject().put("id", targetId).put("color_temp_k", k)
                    repository.setLightThrottledAsync("$targetId:kelvin", body, isFinal = true) { ok, err ->
                        mainHandler.post {
                            if (dismissed) return@post
                            if (ok) {
                                commitLastGood()
                                onRefreshNeeded()
                            } else {
                                revertToLastGood()
                                syncUi()
                                if (!err.isNullOrBlank()) {
                                    Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                }
            })
        }
        whiteSection.addView(kelvinSeek)

        val whiteGrid = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        whiteSection.addView(whiteGrid)
        controlsRoot.addView(whiteSection)

        // Colour section
        val colorSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val colorWheel = ColorWheelView(context).apply {
            isEnabled = allowed
            setColor(localHue, localSat)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(12)
            }
            onColorChanged = { hue, sat, isFinal ->
                if (allowed) {
                    sheet.armAutoClose()
                    localHue = hue
                    localSat = sat
                    localMode = "color"
                    localOn = true
                    val body = JSONObject().put("id", targetId).put("hue", hue).put("sat", sat)
                    repository.setLightThrottledAsync("$targetId:color", body, isFinal = isFinal) { ok, err ->
                        mainHandler.post {
                            if (dismissed) return@post
                            if (ok) {
                                commitLastGood()
                                if (isFinal) onRefreshNeeded()
                            } else {
                                revertToLastGood()
                                syncUi()
                                if (!err.isNullOrBlank()) {
                                    Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                }
            }
        }
        colorSection.addView(colorWheel)

        val colorGrid = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        colorSection.addView(colorGrid)
        controlsRoot.addView(colorSection)

        sheet.container.addView(controlsRoot)

        fun styleTab(view: TextView, active: Boolean) {
            view.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(999).toFloat()
                if (active) {
                    setColor(palette.accentDim)
                    setStroke(dp(1), palette.accent)
                } else {
                    setColor(palette.elevatedSurface)
                    setStroke(dp(1), palette.borderHairline)
                }
            }
            view.setTextColor(if (active) palette.accent else palette.fgSoft)
        }

        fun renderWhitePresets() {
            whiteGrid.removeAllViews()
            val rows = state.whites.chunked(3)
            rows.forEachIndexed { rIdx, items ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        if (rIdx < rows.lastIndex) bottomMargin = dp(8)
                    }
                }
                items.forEachIndexed { cIdx, preset ->
                    val isSelected = localMode == "white" && abs(localKelvin - preset.k) <= 100
                    val cell = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(10), dp(8), dp(10), dp(8))
                        isEnabled = allowed
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(12).toFloat()
                            if (isSelected) {
                                setColor(palette.accentDim)
                                setStroke(dp(1), palette.accent)
                            } else {
                                setColor(palette.elevatedSurface)
                                setStroke(dp(1), palette.borderHairline)
                            }
                        }
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (cIdx < 2) marginEnd = dp(6)
                        }
                        setOnClickListener { v ->
                            if (!allowed) return@setOnClickListener
                            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            sheet.armAutoClose()
                            localMode = "white"
                            localKelvin = preset.k.coerceIn(minK, maxK)
                            localOn = true
                            syncUi()
                            val body = JSONObject().put("id", targetId).put("preset", preset.key)
                            repository.setLightAsync(body) { ok, err ->
                                mainHandler.post {
                                    if (dismissed) return@post
                                    if (ok) {
                                        commitLastGood()
                                        onRefreshNeeded()
                                    } else {
                                        revertToLastGood()
                                        syncUi()
                                        if (!err.isNullOrBlank()) {
                                            Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            }
                        }
                    }
                    val dot = View(context).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(kelvinToColorInt(preset.k))
                            setStroke(dp(1), Color.argb(60, 0, 0, 0))
                        }
                        layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                            marginEnd = dp(8)
                        }
                    }
                    val label = TextView(context).apply {
                        text = preset.name
                        textSize = 11.5f
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setTextColor(if (isSelected) palette.accent else palette.fgSoft)
                    }
                    cell.addView(dot)
                    cell.addView(label)
                    row.addView(cell)
                }
                val emptyCount = 3 - items.size
                repeat(emptyCount) { idx ->
                    row.addView(View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 1, 1f).apply {
                            if (idx < emptyCount - 1) marginEnd = dp(6)
                        }
                    })
                }
                whiteGrid.addView(row)
            }
        }

        fun renderColorPresets() {
            colorGrid.removeAllViews()
            val rows = state.colors.chunked(5)
            rows.forEachIndexed { rIdx, items ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        if (rIdx < rows.lastIndex) bottomMargin = dp(8)
                    }
                }
                items.forEachIndexed { cIdx, preset ->
                    val cell = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        setPadding(dp(2), dp(4), dp(2), dp(4))
                        isEnabled = allowed
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (cIdx < 4) marginEnd = dp(4)
                        }
                        setOnClickListener { v ->
                            if (!allowed) return@setOnClickListener
                            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            sheet.armAutoClose()
                            localMode = "color"
                            localHue = preset.hue.coerceIn(0, 360)
                            localSat = preset.sat.coerceIn(0, 100)
                            localOn = true
                            syncUi()
                            val body = JSONObject().put("id", targetId).put("preset", preset.key)
                            repository.setLightAsync(body) { ok, err ->
                                mainHandler.post {
                                    if (dismissed) return@post
                                    if (ok) {
                                        commitLastGood()
                                        onRefreshNeeded()
                                    } else {
                                        revertToLastGood()
                                        syncUi()
                                        if (!err.isNullOrBlank()) {
                                            Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            }
                        }
                    }
                    val swatchColor = Color.HSVToColor(
                        floatArrayOf(preset.hue.coerceIn(0, 360).toFloat(), preset.sat.coerceIn(0, 100) / 100f, 1f)
                    )
                    val dot = View(context).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(swatchColor)
                            setStroke(dp(1), Color.argb(90, 255, 255, 255))
                        }
                        layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                            bottomMargin = dp(4)
                        }
                    }
                    val name = TextView(context).apply {
                        text = preset.name
                        textSize = 10.5f
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        gravity = Gravity.CENTER
                        setTextColor(palette.fgSoft)
                    }
                    cell.addView(dot)
                    cell.addView(name)
                    row.addView(cell)
                }
                val emptyCount = 5 - items.size
                repeat(emptyCount) { idx ->
                    row.addView(View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 1, 1f).apply {
                            if (idx < emptyCount - 1) marginEnd = dp(4)
                        }
                    })
                }
                colorGrid.addView(row)
            }
        }

        syncUi = {
            powerPill.text = context.getString(if (localOn) R.string.lamp_on else R.string.lamp_off)
            powerPill.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(999).toFloat()
                if (localOn) {
                    setColor(palette.accentDim)
                    setStroke(dp(1), palette.accent)
                } else {
                    setColor(palette.elevatedSurface)
                    setStroke(dp(1), palette.borderHairline)
                }
            }
            powerPill.setTextColor(if (localOn) palette.accent else palette.fgSoft)

            briValue.text = "$localBri %"
            val targetBriProgress = (localBri - 1).coerceIn(0, 99)
            if (briSeek.progress != targetBriProgress) {
                briSeek.progress = targetBriProgress
            }

            val isWhite = localMode != "color"
            styleTab(whiteTab, isWhite)
            styleTab(colorTab, !isWhite)
            whiteSection.visibility = if (isWhite) View.VISIBLE else View.GONE
            colorSection.visibility = if (isWhite) View.GONE else View.VISIBLE

            kelvinLabel.text = "$localKelvin K"
            val targetKProgress = ((localKelvin - minK) / 100f).roundToInt().coerceIn(0, kStepCount)
            if (kelvinSeek.progress != targetKProgress) {
                kelvinSeek.progress = targetKProgress
            }
            colorWheel.setColor(localHue, localSat)

            renderWhitePresets()
            renderColorPresets()
        }

        syncUi()
        sheet.dialog.show()
    }
}
