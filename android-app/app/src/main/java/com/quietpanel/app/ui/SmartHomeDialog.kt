package com.quietpanel.app.ui

import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputFilter
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.LampState
import com.quietpanel.app.data.LightFavourite
import com.quietpanel.app.data.LightsState
import com.quietpanel.app.data.PanelAction
import com.quietpanel.app.data.PanelPrefs
import com.quietpanel.app.data.PanelRepository
import com.quietpanel.app.data.SmartDevice
import org.json.JSONObject
import kotlin.math.ceil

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
        val seededLamps = devices.map { dev ->
            LampState(
                id = dev.id,
                name = dev.name,
                online = dev.interactive,
                isOn = dev.isOn,
                brightness = dev.brightness?.coerceIn(1, 100),
                mode = "white",
                colorTempK = dev.colorTempK,
                hue = null,
                sat = null,
                message = if (!dev.interactive) dev.subtitle else ""
            )
        }
        showInternal(LightsState(allowed = true, lamps = seededLamps), actions)
    }

    private fun showInternal(initialState: LightsState, actions: List<PanelAction>) {
        activeSheet?.dismiss()
        var navigatingBack = false
        var navigatingToChild = false
        var dismissed = false
        val prefs = PanelPrefs(context)
        val palette = PanelSheet.activePalette(context)

        var state = initialState
        var lastConfirmedState = initialState
        var activeDraggingCount = 0
        var lastWriteMs = 0L

        val sheet = PanelSheet.create(
            context = context,
            autoCloseMs = 30_000L,
            onDismissed = {
                dismissed = true
                mainHandler.removeCallbacksAndMessages(null)
                activeSheet = null
                if (!navigatingBack && !navigatingToChild) onDismissed()
            }
        )
        activeSheet = sheet

        sheet.setHeader(
            PanelSheet.header(
                context = context,
                title = context.getString(R.string.title_smart_home),
                onBack = {
                    navigatingBack = true
                    sheet.dismiss()
                    onBackToControls()
                },
                onClose = { sheet.dismiss() }
            )
        )

        val notAllowedBanner = TextView(context).apply {
            text = context.getString(R.string.lamp_not_allowed)
            textSize = 12.5f
            setTextColor(palette.fgMuted)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundResource(R.drawable.bg_callout)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
        }
        sheet.container.addView(notAllowedBanner)

        val mainContent = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        sheet.container.addView(mainContent)

        val scenesScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
        }
        val scenesRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        scenesScroll.addView(scenesRow)
        mainContent.addView(scenesScroll)

        val lampsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        mainContent.addView(lampsContainer)

        val bothRowContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        mainContent.addView(bothRowContainer)

        val favTitle = PanelSheet.sectionTitle(context, context.getString(R.string.lamp_favourites), topDp = 12)
        val favContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        mainContent.addView(favTitle)
        mainContent.addView(favContainer)

        val sleepTitle = PanelSheet.sectionTitle(context, context.getString(R.string.lamp_sleep_timer), topDp = 12)
        val sleepContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        mainContent.addView(sleepTitle)
        mainContent.addView(sleepContainer)

        if (actions.isNotEmpty()) {
            sheet.container.addView(PanelSheet.sectionTitle(context, "Scenes & Actions · ★ pin to Quick Deck", topDp = 14))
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

        lateinit var renderAll: () -> Unit

        fun fetchLightsNow() {
            if (dismissed) return
            repository.fetchLightsAsync { loaded, _ ->
                mainHandler.post {
                    if (dismissed || loaded == null) return@post
                    if (activeDraggingCount > 0) return@post
                    if (SystemClock.elapsedRealtime() - lastWriteMs < 2_000L) return@post
                    state = loaded
                    lastConfirmedState = loaded
                    renderAll()
                }
            }
        }

        fun openLampDetail(targetId: String) {
            if (!state.allowed) return
            sheet.armAutoClose()
            navigatingToChild = true
            val snapshot = state
            sheet.dismiss()
            LampDialog(
                context = context,
                repository = repository,
                targetId = targetId,
                initialState = snapshot,
                onBack = { latest ->
                    showInternal(latest, actions)
                },
                onRefreshNeeded = onRefreshNeeded,
                onDismissed = onDismissed
            ).show()
        }

        fun showSaveFavouriteDialog(slot: Int, existingName: String) {
            sheet.armAutoClose()
            val input = EditText(context).apply {
                hint = context.getString(R.string.lamp_name_optional)
                setText(existingName)
                setSelection(text.length)
                filters = arrayOf(InputFilter.LengthFilter(20))
                isSingleLine = true
                setPadding(dp(16), dp(12), dp(16), dp(12))
            }
            AlertDialog.Builder(context)
                .setTitle(context.getString(R.string.lamp_favourites))
                .setView(input)
                .setPositiveButton(context.getString(R.string.btn_save)) { _, _ ->
                    sheet.armAutoClose()
                    val name = input.text.toString().trim().take(20)
                    lastWriteMs = SystemClock.elapsedRealtime()
                    repository.lightFavouriteAsync("save", slot, name) { ok, err ->
                        mainHandler.post {
                            if (dismissed) return@post
                            if (ok) {
                                lastWriteMs = 0L
                                fetchLightsNow()
                                onRefreshNeeded()
                            } else if (!err.isNullOrBlank()) {
                                Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
                .setNegativeButton(context.getString(R.string.btn_cancel), null)
                .show()
        }

        fun showFavouriteOptions(fav: LightFavourite) {
            sheet.armAutoClose()
            val options = arrayOf(
                context.getString(R.string.lamp_save_current_here),
                context.getString(R.string.lamp_delete)
            )
            AlertDialog.Builder(context)
                .setTitle(fav.name.ifBlank { "${context.getString(R.string.lamp_favourites)} ${fav.slot}" })
                .setItems(options) { _, which ->
                    sheet.armAutoClose()
                    if (which == 0) {
                        showSaveFavouriteDialog(fav.slot, fav.name)
                    } else if (which == 1) {
                        lastWriteMs = SystemClock.elapsedRealtime()
                        repository.lightFavouriteAsync("delete", fav.slot) { ok, err ->
                            mainHandler.post {
                                if (dismissed) return@post
                                if (ok) {
                                    lastWriteMs = 0L
                                    fetchLightsNow()
                                    onRefreshNeeded()
                                } else if (!err.isNullOrBlank()) {
                                    Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                }
                .setNegativeButton(context.getString(R.string.btn_cancel), null)
                .show()
        }

        fun renderScenes() {
            scenesRow.removeAllViews()
            val allowed = state.allowed
            val allOffPill = PanelSheet.pill(context, context.getString(R.string.lamp_all_off), active = false) {
                if (!allowed) return@pill
                sheet.armAutoClose()
                lastWriteMs = SystemClock.elapsedRealtime()
                val prev = lastConfirmedState
                state = state.copy(lamps = state.lamps.map { it.copy(isOn = false) })
                renderAll()
                val body = JSONObject().put("id", "all").put("on", false)
                repository.setLightAsync(body) { ok, err ->
                    mainHandler.post {
                        if (dismissed) return@post
                        if (ok) {
                            lastConfirmedState = state
                            onRefreshNeeded()
                        } else {
                            state = prev
                            renderAll()
                            if (!err.isNullOrBlank()) {
                                Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }.apply {
                isEnabled = allowed
                textSize = 12f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(34)
                ).apply {
                    if (state.scenes.isNotEmpty()) marginEnd = dp(8)
                }
            }
            scenesRow.addView(allOffPill)

            state.scenes.forEachIndexed { idx, scene ->
                val chip = PanelSheet.pill(context, scene.name, active = false) {
                    if (!allowed) return@pill
                    sheet.armAutoClose()
                    lastWriteMs = SystemClock.elapsedRealtime()
                    repository.lightSceneAsync(scene.key, "all") { ok, err ->
                        mainHandler.post {
                            if (dismissed) return@post
                            if (ok) {
                                lastWriteMs = 0L
                                fetchLightsNow()
                                onRefreshNeeded()
                            } else if (!err.isNullOrBlank()) {
                                Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }.apply {
                    isEnabled = allowed
                    textSize = 12f
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        dp(34)
                    ).apply {
                        if (idx < state.scenes.lastIndex) marginEnd = dp(8)
                    }
                }
                scenesRow.addView(chip)
            }
        }

        fun renderLamps() {
            lampsContainer.removeAllViews()
            val allowed = state.allowed
            val offLabel = context.getString(R.string.lamp_off)
            val mutedColor = col(R.color.fg_muted)
            val primaryColor = col(R.color.fg_primary)
            val softColor = col(R.color.fg_soft)

            if (state.lamps.isEmpty()) {
                lampsContainer.addView(TextView(context).apply {
                    text = context.getString(R.string.lamp_none)
                    textSize = 13f
                    setTextColor(mutedColor)
                    gravity = Gravity.CENTER
                    setPadding(dp(12), dp(18), dp(12), dp(18))
                    setBackgroundResource(R.drawable.bg_tile)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                })
                return
            }

            val pairs = state.lamps.chunked(2)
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

                pair.forEachIndexed { colIdx, lamp ->
                    val tintColor = if (lamp.online && lamp.isOn) {
                        lampSwatchColor(lamp.mode, lamp.colorTempK, lamp.hue, lamp.sat)
                    } else {
                        softColor
                    }

                    val card = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(12), dp(12), dp(10), dp(10))
                        setBackgroundResource(if (lamp.online && lamp.isOn) R.drawable.bg_pill_active else R.drawable.bg_tile)
                        alpha = if (lamp.online) 1f else 0.7f
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (colIdx == 0) marginEnd = dp(8)
                        }
                    }

                    val headerRow = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }

                    val toggleArea = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        isEnabled = allowed
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    val icon = ImageView(context).apply {
                        setImageResource(R.drawable.ic_bulb)
                        ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(tintColor))
                        layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply {
                            marginEnd = dp(8)
                        }
                    }
                    val textCol = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    val title = TextView(context).apply {
                        text = lamp.name
                        textSize = 14f
                        typeface = Typeface.DEFAULT_BOLD
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setTextColor(primaryColor)
                    }
                    val sub = TextView(context).apply {
                        text = lampStatusSubtitle(lamp, state.colors, offLabel)
                        textSize = 11f
                        typeface = Typeface.MONOSPACE
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setTextColor(if (lamp.online && lamp.isOn) tintColor else mutedColor)
                    }
                    textCol.addView(title)
                    textCol.addView(sub)
                    toggleArea.addView(icon)
                    toggleArea.addView(textCol)

                    toggleArea.setOnClickListener { v ->
                        if (!allowed) return@setOnClickListener
                        sheet.armAutoClose()
                        performHapticFeedbackOrSkip(v)
                        if (!lamp.online) {
                            val msg = lamp.message.ifBlank { offLabel }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            return@setOnClickListener
                        }
                        lastWriteMs = SystemClock.elapsedRealtime()
                        val prev = lastConfirmedState
                        val targetOn = !lamp.isOn
                        state = state.copy(
                            lamps = state.lamps.map { if (it.id == lamp.id) it.copy(isOn = targetOn) else it }
                        )
                        renderAll()
                        val body = JSONObject().put("id", lamp.id).put("on", targetOn)
                        repository.setLightAsync(body) { ok, err ->
                            mainHandler.post {
                                if (dismissed) return@post
                                if (ok) {
                                    lastConfirmedState = state
                                    onRefreshNeeded()
                                } else {
                                    state = prev
                                    renderAll()
                                    if (!err.isNullOrBlank()) {
                                        Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        }
                    }

                    toggleArea.setOnLongClickListener { v ->
                        if (!allowed) return@setOnLongClickListener false
                        performHapticFeedbackOrSkip(v)
                        openLampDetail(lamp.id)
                        true
                    }

                    val chevronBtn = TextView(context).apply {
                        text = "›"
                        textSize = 20f
                        gravity = Gravity.CENTER
                        setTextColor(if (allowed) palette.fgSoft else palette.fgMuted)
                        isEnabled = allowed
                        minWidth = dp(32)
                        minHeight = dp(36)
                        layoutParams = LinearLayout.LayoutParams(dp(32), dp(36))
                        setOnClickListener { v ->
                            if (!allowed) return@setOnClickListener
                            performHapticFeedbackOrSkip(v)
                            openLampDetail(lamp.id)
                        }
                    }

                    headerRow.addView(toggleArea)
                    headerRow.addView(chevronBtn)
                    card.addView(headerRow)

                    if (lamp.online) {
                        val seek = SeekBar(context).apply {
                            max = 99
                            progress = ((lamp.brightness ?: 100).coerceIn(1, 100)) - 1
                            isEnabled = allowed
                            progressTintList = ColorStateList.valueOf(palette.accent)
                            thumbTintList = ColorStateList.valueOf(palette.accent)
                            setPadding(dp(6), 0, dp(6), 0)
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                dp(34)
                            ).apply {
                                topMargin = dp(6)
                            }
                            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                                    if (!fromUser || !allowed) return
                                    val pct = (progress + 1).coerceIn(1, 100)
                                    val preview = lamp.copy(isOn = true, brightness = pct)
                                    sub.text = lampStatusSubtitle(preview, state.colors, offLabel)
                                    sub.setTextColor(lampSwatchColor(preview.mode, preview.colorTempK, preview.hue, preview.sat))
                                    sheet.armAutoClose()
                                    lastWriteMs = SystemClock.elapsedRealtime()
                                    val body = JSONObject().put("id", lamp.id).put("brightness", pct)
                                    repository.setLightThrottledAsync("${lamp.id}:bri", body, isFinal = false) { ok, err ->
                                        mainHandler.post {
                                            if (dismissed) return@post
                                            if (!ok) {
                                                state = lastConfirmedState
                                                renderAll()
                                                if (!err.isNullOrBlank()) {
                                                    Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        }
                                    }
                                }

                                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                                    activeDraggingCount++
                                    sheet.armAutoClose()
                                }

                                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                                    activeDraggingCount = (activeDraggingCount - 1).coerceAtLeast(0)
                                    if (!allowed) return
                                    val pct = ((seekBar?.progress ?: 99) + 1).coerceIn(1, 100)
                                    sheet.armAutoClose()
                                    lastWriteMs = SystemClock.elapsedRealtime()
                                    val prev = lastConfirmedState
                                    state = state.copy(
                                        lamps = state.lamps.map {
                                            if (it.id == lamp.id) it.copy(isOn = true, brightness = pct) else it
                                        }
                                    )
                                    renderAll()
                                    val body = JSONObject().put("id", lamp.id).put("brightness", pct)
                                    repository.setLightThrottledAsync("${lamp.id}:bri", body, isFinal = true) { ok, err ->
                                        mainHandler.post {
                                            if (dismissed) return@post
                                            if (ok) {
                                                lastConfirmedState = state
                                                onRefreshNeeded()
                                            } else {
                                                state = prev
                                                renderAll()
                                                if (!err.isNullOrBlank()) {
                                                    Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        }
                                    }
                                }
                            })
                        }
                        card.addView(seek)
                    }

                    row.addView(card)
                }

                if (pair.size == 1) {
                    row.addView(View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                    })
                }
                lampsContainer.addView(row)
            }
        }

        fun renderBothRow() {
            bothRowContainer.removeAllViews()
            if (state.lamps.size < 2) return
            val allowed = state.allowed
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_tile)
                setPadding(dp(14), dp(10), dp(10), dp(10))
                isEnabled = allowed
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(8)
                }
                setOnClickListener { v ->
                    if (!allowed) return@setOnClickListener
                    performHapticFeedbackOrSkip(v)
                    openLampDetail("all")
                }
            }
            val label = TextView(context).apply {
                text = context.getString(R.string.lamp_both)
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(palette.fgPrimary)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val chevron = TextView(context).apply {
                text = "›"
                textSize = 20f
                gravity = Gravity.CENTER
                setTextColor(palette.fgSoft)
                setPadding(dp(8), 0, dp(4), 0)
            }
            row.addView(label)
            row.addView(chevron)
            bothRowContainer.addView(row)
        }

        fun renderFavourites() {
            favContainer.removeAllViews()
            val allowed = state.allowed
            val bySlot = state.favourites.associateBy { it.slot }
            for (slot in 1..6) {
                val fav = bySlot[slot]
                val cell = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    isEnabled = allowed
                    setPadding(dp(2), dp(2), dp(2), dp(2))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (slot < 6) marginEnd = dp(4)
                    }
                }
                if (fav != null) {
                    val swatchColor = lampSwatchColor(fav.mode, fav.colorTempK, fav.hue, fav.sat)
                    val dot = View(context).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(swatchColor)
                            setStroke(dp(1), Color.argb(90, 255, 255, 255))
                        }
                        layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                            bottomMargin = dp(4)
                        }
                    }
                    val label = TextView(context).apply {
                        text = fav.name
                        textSize = 10f
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        gravity = Gravity.CENTER
                        setTextColor(palette.fgSoft)
                    }
                    cell.addView(dot)
                    cell.addView(label)
                    cell.setOnClickListener { v ->
                        if (!allowed) return@setOnClickListener
                        performHapticFeedbackOrSkip(v)
                        sheet.armAutoClose()
                        lastWriteMs = SystemClock.elapsedRealtime()
                        repository.lightFavouriteAsync("apply", slot) { ok, err ->
                            mainHandler.post {
                                if (dismissed) return@post
                                if (ok) {
                                    lastWriteMs = 0L
                                    fetchLightsNow()
                                    onRefreshNeeded()
                                } else if (!err.isNullOrBlank()) {
                                    Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                    cell.setOnLongClickListener { v ->
                        if (!allowed) return@setOnLongClickListener false
                        performHapticFeedbackOrSkip(v)
                        showFavouriteOptions(fav)
                        true
                    }
                } else {
                    val plusCircle = TextView(context).apply {
                        text = "+"
                        textSize = 18f
                        gravity = Gravity.CENTER
                        setTextColor(palette.fgMuted)
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(palette.elevatedSurface)
                            setStroke(dp(1), palette.borderHairline)
                        }
                        layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
                    }
                    cell.addView(plusCircle)
                    cell.setOnClickListener { v ->
                        if (!allowed) return@setOnClickListener
                        performHapticFeedbackOrSkip(v)
                        showSaveFavouriteDialog(slot, "")
                    }
                }
                favContainer.addView(cell)
            }
        }

        fun renderSleep() {
            sleepContainer.removeAllViews()
            val allowed = state.allowed
            val nowMs = System.currentTimeMillis()
            val longestEndMs = state.sleep.map { it.endsAtSec * 1000L }.filter { it > nowMs }.maxOrNull()

            if (longestEndMs != null) {
                val minsLeft = ceil((longestEndMs - nowMs) / 60_000.0).toInt().coerceAtLeast(1)
                val info = TextView(context).apply {
                    text = context.getString(R.string.lamp_fading_out, minsLeft)
                    textSize = 12.5f
                    setTextColor(palette.fgSoft)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(8)
                    }
                }
                val cancelPill = PanelSheet.pill(context, context.getString(R.string.btn_cancel), active = true) {
                    if (!allowed) return@pill
                    sheet.armAutoClose()
                    lastWriteMs = SystemClock.elapsedRealtime()
                    repository.lightSleepAsync("all", 0) { ok, err ->
                        mainHandler.post {
                            if (dismissed) return@post
                            if (ok) {
                                lastWriteMs = 0L
                                fetchLightsNow()
                                onRefreshNeeded()
                            } else if (!err.isNullOrBlank()) {
                                Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }.apply {
                    isEnabled = allowed
                    textSize = 12f
                }
                sleepContainer.addView(info)
                sleepContainer.addView(cancelPill)
            } else {
                val durations = listOf(10, 20, 30, 60)
                durations.forEachIndexed { idx, mins ->
                    val chip = PanelSheet.pill(context, "$mins min", active = false) {
                        if (!allowed) return@pill
                        sheet.armAutoClose()
                        lastWriteMs = SystemClock.elapsedRealtime()
                        repository.lightSleepAsync("all", mins) { ok, err ->
                            mainHandler.post {
                                if (dismissed) return@post
                                if (ok) {
                                    lastWriteMs = 0L
                                    fetchLightsNow()
                                    onRefreshNeeded()
                                } else if (!err.isNullOrBlank()) {
                                    Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }.apply {
                        isEnabled = allowed
                        textSize = 12f
                        layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                            if (idx < durations.lastIndex) marginEnd = dp(6)
                        }
                    }
                    sleepContainer.addView(chip)
                }
            }
        }

        renderAll = {
            notAllowedBanner.visibility = if (state.allowed) View.GONE else View.VISIBLE
            mainContent.alpha = if (state.allowed) 1f else 0.45f
            renderScenes()
            renderLamps()
            renderBothRow()
            renderFavourites()
            renderSleep()
        }

        renderAll()
        sheet.dialog.show()
        fetchLightsNow()

        val refreshRunnable = object : Runnable {
            override fun run() {
                if (dismissed) return
                fetchLightsNow()
                mainHandler.postDelayed(this, 5_000L)
            }
        }
        mainHandler.postDelayed(refreshRunnable, 5_000L)

        val sleepTickRunnable = object : Runnable {
            override fun run() {
                if (dismissed) return
                if (state.sleep.isNotEmpty()) {
                    renderSleep()
                }
                mainHandler.postDelayed(this, 60_000L)
            }
        }
        mainHandler.postDelayed(sleepTickRunnable, 60_000L)
    }

    private fun performHapticFeedbackOrSkip(v: View) {
        try {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        } catch (_: Exception) {
        }
    }
}
