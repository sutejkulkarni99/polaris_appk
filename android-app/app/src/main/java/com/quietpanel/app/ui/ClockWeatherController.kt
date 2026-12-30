package com.quietpanel.app.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Html
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.animation.PathInterpolatorCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.PanelJsonParser
import com.quietpanel.app.data.PanelPrefs
import com.quietpanel.app.data.PanelSummary
import com.quietpanel.app.data.ShopState
import com.quietpanel.app.data.SmartDevice
import com.quietpanel.app.databinding.ActivityMainBinding
import com.quietpanel.app.voice.TimeKeeper
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class ClockWeatherController(
    private val context: Context,
    private val binding: ActivityMainBinding,
    private val prefs: PanelPrefs,
    private val onExpandTransit: () -> Unit = {},
    private val onToggleQuickDevice: (SmartDevice) -> Unit = {},
    private val onOpenTimersSheet: () -> Unit = {},
    private val onOpenControlsSheet: () -> Unit = {},
    private val onCheckEventCommute: (String) -> Unit = {},
    private val onRunPinnedAction: () -> Unit = {},
    private val pinnedActionLabel: () -> String? = { null },
    private val isSharingAudio: () -> Boolean = { false },
    private val onOpenShoppingSheet: () -> Unit = {},
    private val shopTripState: () -> ShopState? = { null }
) {

    enum class Scene { CLOCK, WEATHER }
    enum class DeckPage { WEATHER, COMMUTE, QUICK }

    var currentScene: Scene = Scene.CLOCK
        private set

    var currentDeckPage: DeckPage = DeckPage.WEATHER
        private set

    var elapsedSec: Int = 0
    private var lastHmKey: String = ""
    private var lastSummary: PanelSummary? = null
    private var lastTransitData: JSONObject? = null
    private var isNightMode: Boolean = false
    private var isSleepMode: Boolean = false
    private var lastLayoutKey: String = ""
    private var manualDeckHoldUntilMs: Long = 0L
    private var activePalette: DisplayProfileManager.ThemePalette = DisplayProfileManager.buildPalette(
        context,
        DisplayProfileManager.DisplayMode.fromKey(prefs.displayMode),
        DisplayProfileManager.AccentTheme.fromKey(prefs.accentTheme)
    )
    private var activeClockStyle: DisplayProfileManager.ClockStyle =
        DisplayProfileManager.ClockStyle.fromKey(prefs.clockStyle)
    private var lastVisualDimAlpha: Float = 1.0f
    private var lastBlackout: Boolean = false
    private var antiRetentionView: View? = null
    private var oledStep: Int = 0
    private val oledOrbit = arrayOf(
        1f to 0f,
        0.7f to 0.7f,
        0f to 1f,
        -0.7f to 0.7f,
        -1f to 0f,
        -0.7f to -0.7f,
        0f to -1f,
        0.7f to -0.7f
    )

    private var quickStructureKey: String = ""
    private var quickTimerCountdownTv: TextView? = null
    private var quickTimerTargetId: Long = -1L

    var leavingLabel: (() -> String?)? = null
    var onLeavingTap: (() -> Unit)? = null
    var onLeavingCancelTap: (() -> Unit)? = null

    private val slotViews = mutableListOf<View>()
    private val easeInterpolator = PathInterpolatorCompat.create(0.16f, 1f, 0.3f, 1f)

    private val dayFormat = SimpleDateFormat("EEEE, d MMMM", Locale.getDefault())
    private val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US)
    private val hmFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

    private val showPureClock: Boolean
        get() = prefs.pureClockMode || (isSleepMode && prefs.nightLockClock)

    init {
        val inflater = LayoutInflater.from(context)
        val row1 = binding.weatherInclude.wxHoursRow1
        for (i in 0 until 6) {
            val slot = inflater.inflate(R.layout.item_weather_slot, row1, false)
            slotViews.add(slot)
            row1.addView(slot)
        }
        binding.rootContainer.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
            applyResponsiveSizing(right - left, bottom - top)
        }
        binding.dotWeather.text = context.getString(R.string.deck_weather)
        binding.dotCommute.text = context.getString(R.string.deck_commute)
        binding.dotQuick.text = context.getString(R.string.deck_quick)
        binding.dotWeather.setOnClickListener { switchDeckPage(DeckPage.WEATHER, fromUser = true) }
        binding.dotCommute.setOnClickListener { switchDeckPage(DeckPage.COMMUTE, fromUser = true) }
        binding.dotQuick.setOnClickListener { switchDeckPage(DeckPage.QUICK, fromUser = true) }
        applyDisplayPalette(activePalette)
        updateDeckDots()
        bindTransitDeck(null)
    }

    fun applyDisplayPalette(palette: DisplayProfileManager.ThemePalette) {
        activePalette = palette
        activeClockStyle = DisplayProfileManager.ClockStyle.fromKey(prefs.clockStyle)
        applyClockTypeface(showPureClock)

        val bg = if (isNightMode) palette.bgNight else palette.bgDay
        binding.rootContainer.setBackgroundColor(bg)
        binding.transitBoard.setBackgroundColor(bg)

        binding.contextDeckCard.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(24).toFloat()
            setColor(palette.cardSurface)
            if (palette.useSubtleCardBorder) {
                setStroke(dp(1), palette.borderHairline)
            }
        }

        binding.weatherInclude.wxCity.setTextColor(palette.fgSoft)
        binding.weatherInclude.wxCondTitle.setTextColor(palette.fgPrimary)
        binding.weatherInclude.wxCondRange.setTextColor(palette.fgMuted)
        binding.weatherInclude.wxCondExtra.setTextColor(palette.fgMuted)
        binding.weatherInclude.wxSunText.setTextColor(palette.fgMuted)
        binding.clockInclude.clockSub.setTextColor(palette.fgSoft)
        binding.clockInclude.clockSec.setTextColor(palette.fgMuted)

        if (!palette.enablePixelDrift) {
            resetDriftPosition()
        }

        updateDeckDots()
        applyNightVisuals(isNightMode, lastVisualDimAlpha, lastBlackout, isSleepMode)
        lastSummary?.weather?.let { w ->
            binding.weatherInclude.wxSparkline.setData(w.hourlySlots, palette.accent, isNightMode)
        }
        quickStructureKey = ""
        lastLayoutKey = ""
        if (binding.rootContainer.width > 0 && binding.rootContainer.height > 0) {
            applyResponsiveSizing(binding.rootContainer.width, binding.rootContainer.height)
        }
    }

    private fun applyClockTypeface(pure: Boolean) {
        val (timeTf, secTf) = when (activeClockStyle) {
            DisplayProfileManager.ClockStyle.MONO ->
                Typeface.MONOSPACE to Typeface.MONOSPACE
            DisplayProfileManager.ClockStyle.HAIRLINE ->
                Typeface.create(if (pure) "sans-serif-thin" else "sans-serif-light", Typeface.NORMAL) to
                    Typeface.create("sans-serif-light", Typeface.NORMAL)
            DisplayProfileManager.ClockStyle.SWISS ->
                Typeface.create(if (pure) "sans-serif-light" else "sans-serif-condensed", Typeface.NORMAL) to
                    Typeface.create("sans-serif-condensed", Typeface.NORMAL)
        }
        binding.clockInclude.clockTime.typeface = timeTf
        binding.clockInclude.clockSec.typeface = secTf
    }

    /**
     * Gentle LCD pixel-refresh sweep triggered on sleep/wake transitions to reduce
     * temporary image retention on static IPS/LCD wall panels.
     */
    fun runAntiRetentionSweep() {
        if (activePalette.panelType != DisplayProfileManager.PanelType.LCD) return
        if (!prefs.antiRetentionEnabled) return
        val root = binding.rootContainer
        if (antiRetentionView == null) {
            val v = View(context).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(
                        Color.TRANSPARENT,
                        Color.argb(46, 210, 220, 235),
                        Color.TRANSPARENT
                    )
                )
                isClickable = false
                isFocusable = false
                visibility = View.GONE
            }
            root.addView(
                v,
                FrameLayout.LayoutParams(
                    (root.width * 0.28f).toInt().coerceAtLeast(dp(120)),
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            antiRetentionView = v
        }
        val sweep = antiRetentionView ?: return
        val w = root.width.toFloat().coerceAtLeast(1000f)
        sweep.animate().cancel()
        sweep.visibility = View.VISIBLE
        sweep.alpha = 0.85f
        sweep.translationX = -sweep.layoutParams.width.toFloat()
        sweep.animate()
            .translationX(w)
            .alpha(0.15f)
            .setDuration(1400L)
            .setInterpolator(LinearInterpolator())
            .withEndAction {
                sweep.visibility = View.GONE
                sweep.alpha = 0f
            }
            .start()
    }

    private fun resetDriftPosition() {
        binding.driftContainer.animate().cancel()
        binding.driftContainer.translationX = 0f
        binding.driftContainer.translationY = 0f
        listOf(binding.micButton, binding.transitChip, binding.controlsChip, binding.timerBadge).forEach { v ->
            v.animate().cancel()
            v.translationX = 0f
            v.translationY = 0f
        }
    }

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).roundToInt()

    fun togglePureClockMode() {
        prefs.pureClockMode = !prefs.pureClockMode
        lastLayoutKey = ""
        val wrap = binding.contextDeckWrap
        wrap.animate().cancel()

        if (showPureClock) {
            wrap.animate()
                .alpha(0f)
                .setDuration(180L)
                .setInterpolator(easeInterpolator)
                .setListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (showPureClock) {
                            wrap.visibility = View.GONE
                            lastLayoutKey = ""
                            applyResponsiveSizing(binding.rootContainer.width, binding.rootContainer.height)
                        }
                    }
                })
                .start()
        } else {
            applyResponsiveSizing(binding.rootContainer.width, binding.rootContainer.height)
            wrap.alpha = 0f
            wrap.animate()
                .alpha(1f)
                .setDuration(220L)
                .setInterpolator(easeInterpolator)
                .setListener(null)
                .start()
        }
        updateClockSub(Date())
    }

    fun applyResponsiveSizing(widthPx: Int, heightPx: Int) {
        if (widthPx <= 0 || heightPx <= 0) return
        val density = context.resources.displayMetrics.density
        val wDp = widthPx / density
        val hDp = heightPx / density
        val portrait = hDp >= wDp
        val pure = showPureClock
        val key = "${widthPx}x${heightPx}_sec=${prefs.showSeconds}_pure=$pure" +
            "_cs=${activeClockStyle.key}"
        if (key == lastLayoutKey) return
        lastLayoutKey = key

        val showSec = prefs.showSeconds
        val clockView = binding.clockInclude
        val wxView = binding.weatherInclude

        if (pure) {
            binding.contextDeckWrap.visibility = View.GONE
            clockView.clockRoot.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
            applyClockTypeface(pure = true)
            val clockSp = if (!portrait) {
                min(hDp * 0.52f, wDp * 0.26f).coerceIn(72f, 240f)
            } else {
                (wDp * 0.25f).coerceIn(68f, 168f)
            }
            val secSp = (clockSp * 0.20f).coerceIn(16f, 44f)
            val subSp = (min(wDp, hDp) * 0.036f).coerceIn(13f, 20f)
            clockView.clockTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, clockSp)
            clockView.clockSec.setTextSize(TypedValue.COMPLEX_UNIT_SP, secSp)
            clockView.clockSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, subSp)
            clockView.clockSub.maxLines = 2
            clockView.clockEvent.setTextSize(TypedValue.COMPLEX_UNIT_SP, (subSp * 0.85f).coerceIn(12f, 16f))
        } else {
            applyClockTypeface(pure = false)
            binding.contextDeckWrap.visibility = View.VISIBLE
            binding.contextDeckWrap.alpha = 1f

            val clockSp: Float
            val subSp: Float
            if (!portrait) {
                binding.stageSplit.orientation = LinearLayout.HORIZONTAL
                clockView.clockRoot.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.45f)
                binding.contextDeckWrap.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.55f)
                val colW = wDp * 0.43f
                clockSp = min(hDp * 0.36f, colW * (if (showSec) 0.265f else 0.315f)).coerceIn(54f, 152f)
                subSp = (hDp * 0.033f).coerceIn(12f, 16f)
            } else {
                binding.stageSplit.orientation = LinearLayout.VERTICAL
                clockView.clockRoot.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 0.38f)
                binding.contextDeckWrap.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 0.62f)
                clockSp = min(hDp * 0.16f, wDp * (if (showSec) 0.235f else 0.28f)).coerceIn(58f, 144f)
                subSp = (wDp * 0.035f).coerceIn(12.5f, 17f)
            }

            val secSp = (clockSp * 0.21f).coerceIn(14f, 32f)
            clockView.clockTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, clockSp)
            clockView.clockSec.setTextSize(TypedValue.COMPLEX_UNIT_SP, secSp)
            clockView.clockSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, subSp)
            clockView.clockSub.maxLines = 2
            clockView.clockEvent.setTextSize(TypedValue.COMPLEX_UNIT_SP, (subSp * 0.88f).coerceIn(11.5f, 15.5f))

            val deckW = if (!portrait) wDp * 0.50f else wDp * 0.88f
            val deckH = if (!portrait) hDp * 0.78f else hDp * 0.50f

            val heroIconPx = ((min(deckH * 0.20f, deckW * 0.16f)).coerceIn(40f, 76f) * density).toInt()
            wxView.wxHeroIcon.layoutParams = wxView.wxHeroIcon.layoutParams.apply {
                width = heroIconPx; height = heroIconPx
            }
            wxView.wxTemp.setTextSize(TypedValue.COMPLEX_UNIT_SP, min(deckH * 0.23f, deckW * 0.18f).coerceIn(44f, 88f))
            wxView.wxCondTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, (deckW * 0.044f).coerceIn(15f, 23f))
            val condMetaSp = (deckW * 0.028f).coerceIn(11f, 15f)
            wxView.wxCondRange.setTextSize(TypedValue.COMPLEX_UNIT_SP, condMetaSp)
            wxView.wxCondExtra.setTextSize(TypedValue.COMPLEX_UNIT_SP, condMetaSp)

            val twoRows = portrait || deckW < 380f
            arrangeHourlyRows(
                twoRows = twoRows,
                slotIconDp = (min(deckH * 0.11f, deckW * 0.09f)).coerceIn(24f, 40f),
                slotTempSp = (deckW * 0.036f).coerceIn(13f, 18f),
                slotTimeSp = (deckW * 0.027f).coerceIn(10.5f, 14f)
            )
            wxView.wxFoot.orientation = if (deckW < 360f) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            wxView.wxNoteRow.layoutParams = (wxView.wxNoteRow.layoutParams as LinearLayout.LayoutParams).apply {
                if (wxView.wxFoot.orientation == LinearLayout.HORIZONTAL) {
                    width = 0; weight = 1f
                } else {
                    width = LinearLayout.LayoutParams.MATCH_PARENT; weight = 0f
                }
            }
            (wxView.wxSunText.layoutParams as LinearLayout.LayoutParams).apply {
                if (wxView.wxFoot.orientation == LinearLayout.HORIZONTAL) {
                    marginStart = dp(10); topMargin = 0
                } else {
                    marginStart = 0; topMargin = dp(4)
                }
            }
            wxView.wxNoteText.setTextSize(TypedValue.COMPLEX_UNIT_SP, (deckW * 0.029f).coerceIn(11.5f, 15f))
            wxView.wxSunText.setTextSize(TypedValue.COMPLEX_UNIT_SP, (deckW * 0.026f).coerceIn(10.5f, 14f))
            binding.clockInclude.clockRoot.post { fitSplitClock() }
        }

        val now = Date()
        updateClockSub(now)
        updateClockEvent(now)
    }

    private fun fitSplitClock() {
        if (showPureClock) return
        val root = binding.clockInclude.clockRoot
        val clockTv = binding.clockInclude.clockTime
        val secTv = binding.clockInclude.clockSec
        val availW = root.width - root.paddingLeft - root.paddingRight
        val availH = root.height - root.paddingTop - root.paddingBottom
        if (availW <= 0 || availH <= 0) return

        val density = context.resources.displayMetrics.density
        val scaledDensity = context.resources.displayMetrics.scaledDensity
        val showSec = prefs.showSeconds
        val gapPx = if (showSec) 8f * density else 0f

        val testPx = 100f
        val timePaint = Paint(clockTv.paint).apply { textSize = testPx }
        val timeW = timePaint.measureText("88:88")
        val secW = if (showSec) {
            Paint(secTv.paint).apply { textSize = testPx * 0.21f }.measureText("88")
        } else 0f

        val maxW = (availW - gapPx - 4f * density).coerceAtLeast(40f * density)
        val sizeByW = (testPx * (maxW / (timeW + secW))) / scaledDensity
        val maxH = (availH * 0.68f).coerceAtLeast(48f * density)
        val sizeByH = maxH / scaledDensity
        val targetSp = min(sizeByW, sizeByH).coerceIn(54f, 200f)

        clockTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, targetSp)
        secTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, (targetSp * 0.21f).coerceIn(14f, 36f))
    }

    private fun arrangeHourlyRows(twoRows: Boolean, slotIconDp: Float, slotTempSp: Float, slotTimeSp: Float) {
        val density = context.resources.displayMetrics.density
        val row1 = binding.weatherInclude.wxHoursRow1
        val row2 = binding.weatherInclude.wxHoursRow2
        row1.removeAllViews()
        row2.removeAllViews()

        if (twoRows) {
            row2.visibility = View.VISIBLE
            slotViews.forEachIndexed { idx, v ->
                if (idx < 3) row1.addView(v) else row2.addView(v)
            }
        } else {
            row2.visibility = View.GONE
            slotViews.forEach { row1.addView(it) }
        }

        val iconPx = (slotIconDp * density).toInt()
        slotViews.forEach { slot ->
            val ic = slot.findViewById<WeatherIconView>(R.id.slotIcon)
            ic.layoutParams = ic.layoutParams.apply { width = iconPx; height = iconPx }
            slot.findViewById<TextView>(R.id.slotTemp).setTextSize(TypedValue.COMPLEX_UNIT_SP, slotTempSp)
            slot.findViewById<TextView>(R.id.slotTime).setTextSize(TypedValue.COMPLEX_UNIT_SP, slotTimeSp)
        }
    }

    fun forceRelayout() {
        lastLayoutKey = ""
        applyResponsiveSizing(binding.rootContainer.width, binding.rootContainer.height)
    }

    fun tickClock(now: Date) {
        val cal = Calendar.getInstance().apply { time = now }
        val h = cal.get(Calendar.HOUR_OF_DAY)
        val m = cal.get(Calendar.MINUTE)
        val s = cal.get(Calendar.SECOND)
        val hmKey = "$h:$m"

        binding.clockInclude.clockSec.visibility = if (prefs.showSeconds) View.VISIBLE else View.GONE
        if (prefs.showSeconds) {
            binding.clockInclude.clockSec.text = String.format(Locale.US, "%02d", s)
        }

        if (hmKey != lastHmKey) {
            lastHmKey = hmKey
            val hhmm = String.format(Locale.US, "%02d:%02d", h, m)
            binding.clockInclude.clockTime.text = hhmm
            binding.weatherInclude.wxClockMini.text = hhmm
            updateClockSub(now)
            updateClockEvent(now)
            updateSunText(now)
        }
    }

    fun bindSummary(summary: PanelSummary) {
        lastSummary = summary
        binding.weatherInclude.wxCity.text = summary.city
        lastHmKey = ""
        tickClock(Date())

        val w = summary.weather
        if (w == null) {
            binding.weatherInclude.wxCondTitle.text = context.getString(R.string.waiting_weather)
            return
        }

        binding.weatherInclude.wxHeroIcon.setWeather(w.weatherCode, w.isDay)
        binding.weatherInclude.wxTemp.text = "${w.tempC.roundToInt()}°"
        binding.weatherInclude.wxCondTitle.text = PanelJsonParser.conditionLabel(w.weatherCode)

        if (w.highTodayC != null && w.lowTodayC != null) {
            binding.weatherInclude.wxCondRange.text = "H ${w.highTodayC.roundToInt()}° · L ${w.lowTodayC.roundToInt()}°"
        } else {
            binding.weatherInclude.wxCondRange.text = ""
        }

        val extras = mutableListOf<String>()
        if (w.apparentTempC != null) extras.add("Feels ${w.apparentTempC.roundToInt()}°")
        if (w.windKmh != null) extras.add("${w.windKmh.roundToInt()} km/h")
        binding.weatherInclude.wxCondExtra.text = extras.joinToString(" · ")

        val accentColor = activePalette.accent
        val mutedColor = activePalette.fgMuted

        slotViews.forEachIndexed { idx, slot ->
            val item = w.hourlySlots.getOrNull(idx)
            if (item == null) {
                slot.visibility = View.INVISIBLE
            } else {
                slot.visibility = View.VISIBLE
                val tm = slot.findViewById<TextView>(R.id.slotTime)
                tm.text = item.timeLabel
                tm.setTextColor(if (item.isNow) accentColor else mutedColor)
                slot.findViewById<WeatherIconView>(R.id.slotIcon).setWeather(item.weatherCode, item.isDay)
                slot.findViewById<TextView>(R.id.slotTemp).apply {
                    text = "${item.tempC.roundToInt()}°"
                    setTextColor(activePalette.fgPrimary)
                }
                val precipTv = slot.findViewById<TextView>(R.id.slotPrecipText)
                if (item.precipProb >= 20) {
                    precipTv.text = "${item.precipProb}%"
                    precipTv.visibility = View.VISIBLE
                } else {
                    precipTv.visibility = View.INVISIBLE
                }
            }
        }

        binding.weatherInclude.wxSparkline.setData(w.hourlySlots, activePalette.accent, isNightMode)

        if (w.nextPrecipChance >= 40 && w.nextPrecipTimeLabel != null) {
            binding.weatherInclude.wxNoteIcon.setWeather(if (w.nextPrecipIsSnow) 71 else 61, true)
            val label = if (w.nextPrecipIsSnow) "Snow" else "Rain"
            val whenTxt = if (w.nextPrecipIsNow) "likely now" else "around ${w.nextPrecipTimeLabel}"
            binding.weatherInclude.wxNoteText.text = "$label $whenTxt · ${w.nextPrecipChance}%"
            binding.weatherInclude.wxNoteText.setTextColor(ContextCompat.getColor(context, R.color.sky))
        } else if (w.tomorrowHighC != null && w.tomorrowLowC != null) {
            val tCode = w.tomorrowCode ?: 3
            binding.weatherInclude.wxNoteIcon.setWeather(tCode, true)
            binding.weatherInclude.wxNoteText.text =
                "Tomorrow · ${PanelJsonParser.conditionLabel(tCode)} · ${w.tomorrowHighC.roundToInt()}° / ${w.tomorrowLowC.roundToInt()}°"
            binding.weatherInclude.wxNoteText.setTextColor(activePalette.fgSoft)
        } else {
            binding.weatherInclude.wxNoteText.text = ""
        }

        updateSunText(Date())
    }

    private fun updateClockSub(now: Date) {
        val dateText = dayFormat.format(now).uppercase(Locale.getDefault())
        val summary = lastSummary
        val w = summary?.weather
        val parts = mutableListOf<String>()
        parts.add(dateText)
        if (!summary?.city.isNullOrBlank()) {
            parts.add(summary!!.city.uppercase(Locale.getDefault()))
        }
        if ((showPureClock || currentDeckPage != DeckPage.WEATHER) && w != null) {
            parts.add("<b>${w.tempC.roundToInt()}° ${PanelJsonParser.conditionLabel(w.weatherCode)}</b>")
        }
        binding.clockInclude.clockSub.text = Html.fromHtml(parts.joinToString("  ·  "), Html.FROM_HTML_MODE_LEGACY)
    }

    private fun updateClockEvent(now: Date) {
        val tv = binding.clockInclude.clockEvent
        val ev = lastSummary?.nextEvent
        if (ev == null) {
            tv.visibility = View.GONE
            tv.setOnClickListener(null)
            return
        }
        if (ev.allDay) {
            tv.text = "Today · ${ev.title}"
            tv.setTextColor(activePalette.fgSoft)
            tv.visibility = View.VISIBLE
            tv.setOnClickListener(null)
            return
        }
        if (ev.startMs <= 0L) {
            tv.visibility = View.GONE
            tv.setOnClickListener(null)
            return
        }
        val diffMin = ((ev.startMs - now.time) / 60_000L).toInt()
        val ongoing = now.time >= ev.startMs && ((ev.endMs > ev.startMs && now.time < ev.endMs) || diffMin >= -20)
        if (!ongoing && diffMin !in 0..120) {
            tv.visibility = View.GONE
            tv.setOnClickListener(null)
            return
        }
        val tail = when {
            ongoing -> "now"
            diffMin < 60 -> "in ${diffMin}m"
            else -> {
                val h = diffMin / 60
                val m = diffMin % 60
                if (m == 0) "in ${h}h" else "in ${h}h ${m}m"
            }
        }
        val hasLocation = ev.location.isNotBlank()
        val loc = if (hasLocation) " · ${ev.location}" else ""
        val hint = if (hasLocation && !ongoing) "  ·  ${context.getString(R.string.check_departure)} ›" else ""
        tv.text = "${ev.timeLabel} ${ev.title}$loc · $tail$hint"
        tv.setTextColor(if (ongoing || diffMin <= 20) activePalette.accent else activePalette.fgSoft)
        tv.visibility = View.VISIBLE
        if (hasLocation && !ongoing) {
            tv.setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onCheckEventCommute(ev.location)
            }
        } else {
            tv.setOnClickListener(null)
        }
    }

    private fun updateSunText(now: Date) {
        val w = lastSummary?.weather ?: return
        val sr = parseIso(w.sunriseTodayIso) ?: return
        val ss = parseIso(w.sunsetTodayIso) ?: return
        val sr2 = parseIso(w.sunriseTomorrowIso)

        val nowMs = now.time
        val srMs = sr.time
        val ssMs = ss.time
        val midTxt = when {
            nowMs < srMs -> "Sunrise in ${formatDurationMs(srMs - nowMs)}"
            nowMs <= ssMs -> "Sunset in ${formatDurationMs(ssMs - nowMs)}"
            sr2 != null -> "Sunrise in ${formatDurationMs(sr2.time - nowMs)}"
            else -> "After sunset"
        }
        binding.weatherInclude.wxSunText.text = "↑ ${hmFormat.format(sr)} · $midTxt · ↓ ${hmFormat.format(ss)}"
    }

    private fun parseIso(raw: String?): Date? {
        if (raw.isNullOrBlank() || raw.length < 16) return null
        return try {
            isoFormat.parse(raw.substring(0, 16))
        } catch (_: Exception) {
            null
        }
    }

    private fun formatDurationMs(ms: Long): String {
        val mins = max(0L, (ms / 60_000L))
        val h = mins / 60
        val m = mins % 60
        return if (h > 0) "${h}h ${m}m" else "${m}m"
    }

    // ---------------- Context Deck (Weather / Commute / Quick) ----------------

    fun cycleDeckPage(dir: Int, fromUser: Boolean = false) {
        if (fromUser && prefs.pureClockMode) {
            togglePureClockMode()
        }
        val pages = DeckPage.values()
        val nextIdx = (currentDeckPage.ordinal + dir + pages.size) % pages.size
        switchDeckPage(pages[nextIdx], fromUser = fromUser)
    }

    fun switchDeckPage(page: DeckPage, fromUser: Boolean = false) {
        if (fromUser) {
            manualDeckHoldUntilMs = System.currentTimeMillis() + 300_000L
        }
        if (currentDeckPage == page) {
            updateDeckDots()
            return
        }
        val outgoing = viewForPage(currentDeckPage)
        val incoming = viewForPage(page)
        val dir = if (page.ordinal >= currentDeckPage.ordinal) 1 else -1
        currentDeckPage = page
        updateDeckDots()
        updateClockSub(Date())

        val shiftPx = 8f * context.resources.displayMetrics.density * dir
        outgoing.animate().cancel()
        incoming.animate().cancel()

        incoming.visibility = View.VISIBLE
        incoming.alpha = 0f
        incoming.translationX = shiftPx

        outgoing.animate()
            .alpha(0f)
            .translationX(-shiftPx)
            .setDuration(200L)
            .setInterpolator(easeInterpolator)
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (currentDeckPage != pageForView(outgoing)) {
                        outgoing.visibility = View.GONE
                        outgoing.translationX = 0f
                    }
                }
            })
            .start()

        incoming.animate()
            .alpha(1f)
            .translationX(0f)
            .setDuration(200L)
            .setInterpolator(easeInterpolator)
            .setListener(null)
            .start()
    }

    private fun viewForPage(page: DeckPage): View = when (page) {
        DeckPage.WEATHER -> binding.weatherInclude.weatherRoot
        DeckPage.COMMUTE -> binding.deckTransitContainer
        DeckPage.QUICK -> binding.deckQuickContainer
    }

    private fun pageForView(v: View): DeckPage = when (v) {
        binding.weatherInclude.weatherRoot -> DeckPage.WEATHER
        binding.deckTransitContainer -> DeckPage.COMMUTE
        else -> DeckPage.QUICK
    }

    private fun updateDeckDots() {
        val accentColor = activePalette.accent
        val mutedColor = activePalette.fgMuted
        fun styleDot(tv: TextView, active: Boolean) {
            if (active) {
                tv.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(999).toFloat()
                    setColor(activePalette.accentDim)
                    setStroke(dp(1), Color.argb(120, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
                }
                tv.setTextColor(accentColor)
            } else {
                tv.background = null
                tv.setTextColor(mutedColor)
            }
        }
        styleDot(binding.dotWeather, currentDeckPage == DeckPage.WEATHER)
        styleDot(binding.dotCommute, currentDeckPage == DeckPage.COMMUTE)
        styleDot(binding.dotQuick, currentDeckPage == DeckPage.QUICK)
    }

    fun evaluateSmartDeck(inTransitWindow: Boolean, hasTransit: Boolean, keeper: TimeKeeper) {
        if (!prefs.autoCycle || System.currentTimeMillis() < manualDeckHoldUntilMs || showPureClock) return
        val now = System.currentTimeMillis()
        val urgentTimer = keeper.items.any { it.kind == TimeKeeper.Kind.TIMER && !it.paused && it.leftMs(now) in 1L..180_000L }
        val target = when {
            urgentTimer -> DeckPage.QUICK
            inTransitWindow && hasTransit -> DeckPage.COMMUTE
            else -> DeckPage.WEATHER
        }
        if (target != currentDeckPage) {
            switchDeckPage(target, fromUser = false)
        }
    }

    fun bindTransitDeck(data: JSONObject?) {
        lastTransitData = data
        val container = binding.deckTransitContainer
        container.removeAllViews()

        val primaryColor = activePalette.fgPrimary
        val softColor = activePalette.fgSoft
        val mutedColor = activePalette.fgMuted
        val accentColor = activePalette.accent

        val stops = data?.optJSONArray("stops")
        val stop = if (stops != null && stops.length() > 0) stops.optJSONObject(0) else null
        if (stop == null) {
            container.gravity = Gravity.CENTER
            val msg = TextView(context).apply {
                text = if (prefs.serverUrl.isBlank()) "Connect Polaris to show live departures." else "Waiting for nearby departures…"
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(mutedColor)
            }
            val openPill = PanelSheet.pill(context, "Open Departures Board") { onExpandTransit() }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12) }
            }
            container.addView(msg)
            container.addView(openPill)
            return
        }

        container.gravity = Gravity.TOP
        val stopKey = stop.optString("key", "")
        val stopName = stop.optString("name", "Departures")
        val walkMin = stop.optInt("walk_min", 0)
        val hiddenLines = prefs.getHiddenLines(stopKey)

        // Header row
        val headRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        headRow.addView(TextView(context).apply {
            text = stopName
            textSize = 15.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(primaryColor)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })

        val walkIc = ImageView(context).apply {
            setImageResource(R.drawable.ic_walk)
            setColorFilter(mutedColor)
            layoutParams = LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(4) }
        }
        headRow.addView(walkIc)
        headRow.addView(TextView(context).apply {
            text = "${walkMin}′"
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(mutedColor)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(10) }
        })

        val expandBtn = ImageButton(context).apply {
            setImageResource(R.drawable.ic_expand)
            setBackgroundResource(R.drawable.bg_pill)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(7), dp(7), dp(7), dp(7))
            contentDescription = "Expand departures"
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onExpandTransit()
            }
        }
        headRow.addView(expandBtn, LinearLayout.LayoutParams(dp(32), dp(32)))
        container.addView(headRow)

        val deps = stop.optJSONArray("departures")
        val reachableList = mutableListOf<JSONObject>()
        if (deps != null) {
            for (i in 0 until deps.length()) {
                val d = deps.optJSONObject(i) ?: continue
                val line = d.optString("line").trim()
                val reachable = d.optBoolean("reachable", true)
                val cancelled = d.optBoolean("cancelled", false)
                if (!cancelled && reachable && line !in hiddenLines) {
                    reachableList.add(d)
                }
            }
        }

        if (reachableList.isEmpty()) {
            container.addView(TextView(context).apply {
                text = "No reachable departures soon."
                textSize = 13.5f
                setTextColor(mutedColor)
                setPadding(0, dp(14), 0, 0)
            })
        } else {
            val rowsWrap = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                )
            }
            reachableList.take(4).forEach { d ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(36)
                    setPadding(0, dp(5), 0, dp(5))
                }
                val lineRaw = d.optString("line").trim()
                val linePill = TextView(context).apply {
                    text = lineRaw.take(7)
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    maxLines = 1
                    setTextColor(Color.WHITE)
                    background = GradientDrawable().apply {
                        cornerRadius = dp(6).toFloat()
                        setColor(PanelFormatters.transitModeColor(d.optString("mode")))
                    }
                    setPadding(dp(4), dp(2), dp(4), dp(2))
                }
                row.addView(linePill, LinearLayout.LayoutParams(dp(48), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(10)
                })

                val dest = TextView(context).apply {
                    text = d.optString("to", "")
                    textSize = 13.5f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(primaryColor)
                }
                row.addView(dest, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                })

                val inMin = d.optInt("in_min", 0)
                val leaveMin = inMin - walkMin
                val urgent = leaveMin in 0..4
                val badge = TextView(context).apply {
                    text = when {
                        leaveMin <= 0 -> "GO · ${inMin}′"
                        urgent -> "GO · ${leaveMin}′"
                        else -> "in ${inMin}′"
                    }
                    textSize = 12f
                    typeface = if (urgent) Typeface.DEFAULT_BOLD else Typeface.MONOSPACE
                    if (urgent) {
                        setBackgroundResource(R.drawable.bg_pill_active)
                        setTextColor(accentColor)
                        setPadding(dp(9), dp(3), dp(9), dp(3))
                    } else {
                        setTextColor(softColor)
                    }
                }
                row.addView(badge)
                rowsWrap.addView(row)
            }
            container.addView(rowsWrap)
        }

        container.setOnClickListener { onExpandTransit() }
    }

    fun syncQuickDeck(keeper: TimeKeeper, devices: List<SmartDevice>) {
        val now = System.currentTimeMillis()
        val timers = keeper.items.filter { it.kind == TimeKeeper.Kind.TIMER }.sortedBy { it.leftMs(now) }
        val activeTimer = timers.firstOrNull()
        val bulbPair = devices.take(2)
        val pinnedLabel = pinnedActionLabel()
        val sharingAudio = isSharingAudio()

        val leaveText = leavingLabel?.invoke()
        val tripCardText = buildTodayTripCardText(shopTripState())
        val structKey = buildString {
            append(activeTimer?.id ?: -1L).append(':').append(activeTimer?.paused ?: false)
            append('|')
            bulbPair.forEach { d -> append(d.id).append(':').append(d.isOn).append(':').append(d.brightness ?: -1).append(';') }
            append('|')
            append(leaveText ?: "")
            append('|')
            append(pinnedLabel ?: "")
            append('|')
            append(sharingAudio)
            append('|')
            append(tripCardText ?: "")
        }

        if (structKey == quickStructureKey && quickTimerCountdownTv != null && activeTimer != null && activeTimer.id == quickTimerTargetId) {
            quickTimerCountdownTv?.text = PanelFormatters.formatTimerCountdown(activeTimer.leftMs(now), activeTimer.paused)
            return
        }
        if (structKey == quickStructureKey && activeTimer == null && binding.deckQuickContainer.childCount > 0) {
            return
        }

        quickStructureKey = structKey
        quickTimerCountdownTv = null
        quickTimerTargetId = activeTimer?.id ?: -1L

        val container = binding.deckQuickContainer
        container.removeAllViews()
        container.gravity = Gravity.TOP

        val primaryColor = activePalette.fgPrimary
        val softColor = activePalette.fgSoft
        val mutedColor = activePalette.fgMuted
        val accentColor = activePalette.accent

        // Timers section
        container.addView(TextView(context).apply {
            text = "TIMERS"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
            setTextColor(mutedColor)
        })

        if (activeTimer != null) {
            val timerCard = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_callout)
                setPadding(dp(12), dp(10), dp(10), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) }
            }

            val leftCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
            }
            val countTv = TextView(context).apply {
                text = PanelFormatters.formatTimerCountdown(activeTimer.leftMs(now), activeTimer.paused)
                textSize = 26f
                fontFeatureSettings = "tnum"
                typeface = Typeface.MONOSPACE
                setTextColor(if (activeTimer.paused) mutedColor else accentColor)
            }
            quickTimerCountdownTv = countTv
            leftCol.addView(countTv)
            leftCol.addView(TextView(context).apply {
                text = activeTimer.label.ifBlank { "Timer" }.replaceFirstChar { it.uppercase() }
                textSize = 12.5f
                setTextColor(softColor)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            timerCard.addView(leftCol)

            fun smallPill(label: String, marginEndDp: Int = 6, action: () -> Unit) {
                val p = PanelSheet.pill(context, label) {
                    action()
                    quickStructureKey = ""
                    syncQuickDeck(keeper, devices)
                }.apply {
                    textSize = 12f
                    setPadding(dp(9), dp(6), dp(9), dp(6))
                }
                timerCard.addView(p, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { if (marginEndDp > 0) marginEnd = dp(marginEndDp) })
            }

            smallPill(if (activeTimer.paused) "Resume" else "Pause") { keeper.togglePauseById(activeTimer.id) }
            smallPill("+1m") { keeper.adjustById(activeTimer.id, 60L) }
            smallPill("✕", marginEndDp = 0) { keeper.removeById(activeTimer.id) }
            container.addView(timerCard)
        } else {
            val presetRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
            val presets = listOf(
                Triple("3m Tea", 180L, "tea"),
                Triple("10m", 600L, ""),
                Triple("25m Focus", 1500L, "focus")
            )
            presets.forEach { (lbl, secs, name) ->
                val p = PanelSheet.pill(context, lbl) {
                    keeper.addTimer(secs, name)
                    quickStructureKey = ""
                    syncQuickDeck(keeper, devices)
                }.apply { textSize = 12f }
                presetRow.addView(p, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(6)
                })
            }
            val moreBtn = PanelSheet.pill(context, "Timers ›", active = true) { onOpenTimersSheet() }.apply {
                textSize = 12f
            }
            presetRow.addView(moreBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            container.addView(presetRow)
        }

        // Smart Home quick bulbs (hidden when no lamps are configured)
        if (bulbPair.isNotEmpty()) {
            container.addView(TextView(context).apply {
                text = "SMART HOME"
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                letterSpacing = 0.08f
                setTextColor(mutedColor)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(14) }
            })

            val bulbRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
            bulbPair.forEachIndexed { idx, device ->
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundResource(if (device.isOn) R.drawable.bg_pill_active else R.drawable.bg_callout)
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                    alpha = if (device.interactive) 1f else 0.65f
                    setOnClickListener {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        onToggleQuickDevice(device)
                    }
                }
                card.addView(ImageView(context).apply {
                    setImageResource(R.drawable.ic_bulb)
                    layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) }
                })
                val col = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                col.addView(TextView(context).apply {
                    text = device.name
                    textSize = 13f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(primaryColor)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                col.addView(TextView(context).apply {
                    text = when {
                        !device.interactive -> "Standby"
                        device.isOn && device.brightness != null -> "On · ${device.brightness}%"
                        device.isOn -> "On"
                        else -> "Off"
                    }
                    textSize = 11f
                    setTextColor(if (device.isOn) accentColor else mutedColor)
                    maxLines = 1
                })
                card.addView(col)
                bulbRow.addView(card, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < bulbPair.lastIndex) marginEnd = dp(8)
                })
            }
            container.addView(bulbRow)
        }

        if (tripCardText != null) {
            val tripRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_callout)
                setPadding(dp(12), dp(9), dp(12), dp(9))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
                setOnClickListener { v ->
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onOpenShoppingSheet()
                }
            }
            tripRow.addView(TextView(context).apply {
                text = tripCardText
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(accentColor)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
            tripRow.addView(TextView(context).apply {
                text = "›"
                textSize = 14f
                setTextColor(mutedColor)
            })
            container.addView(tripRow)
        }

        // Controls shortcut + optional pinned favorite action row
        val footRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        if (pinnedLabel != null) {
            footRow.addView(PanelSheet.pill(context, "★ $pinnedLabel", active = true) {
                onRunPinnedAction()
            }.apply {
                textSize = 12f
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply { marginEnd = dp(8) }
            })
        }
        footRow.addView(PanelSheet.pill(context, "Controls ›") { onOpenControlsSheet() }.apply {
            textSize = 12f
        })
        container.addView(footRow)

        val leavePill = if (leaveText != null) {
            PanelSheet.pill(context, leaveText, active = true) { onLeavingCancelTap?.invoke() }
        } else {
            PanelSheet.pill(context, "🚪 ${context.getString(R.string.im_leaving)}", active = false) { onLeavingTap?.invoke() }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(42)
            ).apply { topMargin = dp(10) }
        }
        container.addView(leavePill)

        if (sharingAudio) {
            container.addView(TextView(context).apply {
                text = "mic clip sharing on"
                textSize = 10.5f
                typeface = Typeface.MONOSPACE
                gravity = Gravity.END
                setTextColor(mutedColor)
                setPadding(0, dp(4), 0, 0)
            })
        }
    }

    fun switchTo(next: Scene, animate: Boolean = true) {
        currentScene = next
        elapsedSec = 0
        if (next == Scene.WEATHER) {
            if (prefs.pureClockMode) togglePureClockMode()
            switchDeckPage(DeckPage.WEATHER, fromUser = true)
        }
    }

    fun applyNightVisuals(night: Boolean, visualDimAlpha: Float, blackout: Boolean = false, sleep: Boolean = false) {
        val sleepChanged = isSleepMode != sleep
        isSleepMode = sleep
        isNightMode = night
        lastVisualDimAlpha = visualDimAlpha
        lastBlackout = blackout

        val bg = if (blackout) Color.BLACK else if (night) activePalette.bgNight else activePalette.bgDay
        binding.rootContainer.setBackgroundColor(bg)
        binding.transitBoard.setBackgroundColor(bg)

        val primaryColor = if (night) activePalette.nightLume else activePalette.fgPrimary
        binding.clockInclude.clockTime.setTextColor(primaryColor)
        binding.weatherInclude.wxTemp.setTextColor(primaryColor)

        val secondaryAlpha = if (night) activePalette.secondaryNightAlpha else 1.0f
        binding.clockInclude.clockSec.alpha = secondaryAlpha
        binding.clockInclude.clockSub.alpha = secondaryAlpha
        binding.weatherInclude.wxHead.alpha = secondaryAlpha
        binding.weatherInclude.wxHeroIcon.alpha = secondaryAlpha
        binding.weatherInclude.wxCondCol.alpha = secondaryAlpha
        binding.weatherInclude.wxHoursSection.alpha = secondaryAlpha
        binding.weatherInclude.wxSparkline.alpha = secondaryAlpha
        binding.weatherInclude.wxFoot.alpha = secondaryAlpha
        binding.deckTransitContainer.alpha = secondaryAlpha
        binding.deckQuickContainer.alpha = secondaryAlpha
        binding.deckDotsRow.alpha = if (night) 0.55f else 0.9f

        if (blackout) {
            binding.driftContainer.animate().alpha(0f).setDuration(350L).start()
            binding.transitChip.alpha = 0f
            binding.controlsChip.alpha = 0f
            binding.timerBadge.alpha = 0f
            binding.clockInclude.clockEvent.alpha = 0f
        } else {
            binding.driftContainer.animate().alpha(visualDimAlpha).setDuration(900L).start()
            binding.timerBadge.alpha = if (night) 0.72f else 1.0f
            binding.transitChip.alpha = if (night) 0.14f else 0.24f
            binding.controlsChip.alpha = if (night) 0.12f else 0.20f
            binding.clockInclude.clockEvent.alpha = if (night) 0.58f else 0.92f
        }

        if (sleepChanged) {
            runAntiRetentionSweep()
            if (prefs.nightLockClock) {
                lastLayoutKey = ""
                applyResponsiveSizing(binding.rootContainer.width, binding.rootContainer.height)
                updateClockSub(Date())
            }
        }
    }

    fun updateCycleThread(snapZero: Boolean = false) {
        // Kept as compatibility hook for ControlsDialog; SplitStage replaces the old bottom progress bar.
    }

    fun performOledNudge() {
        if (!activePalette.enablePixelDrift) {
            resetDriftPosition()
            return
        }
        val density = context.resources.displayMetrics.density
        val (ux, uy) = oledOrbit[oledStep % oledOrbit.size]
        oledStep++
        val dx = ux * 10f * density
        val dy = uy * 8f * density
        binding.driftContainer.animate()
            .translationX(dx)
            .translationY(dy)
            .setDuration(40_000L)
            .setInterpolator(LinearInterpolator())
            .start()
        listOf(binding.micButton, binding.transitChip, binding.controlsChip, binding.timerBadge).forEach { v ->
            v.animate()
                .translationX(dx * 0.5f)
                .translationY(dy * 0.5f)
                .setDuration(40_000L)
                .setInterpolator(LinearInterpolator())
                .start()
        }
    }

    private fun buildTodayTripCardText(state: ShopState?): String? {
        val trip = state?.trip ?: return null
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        if (trip.date != today) return null
        val prefix = if (trip.whenLabel.equals("evening", ignoreCase = true) || trip.hour >= 17) {
            context.getString(R.string.shop_trip_tonight)
        } else {
            context.getString(R.string.shop_trip_today)
        }
        val parts = if (trip.markets.isNotEmpty()) {
            trip.markets.mapNotNull { market ->
                val count = state.groups.firstOrNull { it.market.equals(market, ignoreCase = true) }?.items?.size ?: 0
                if (count > 0) "$market $count" else null
            }
        } else {
            state.groups.filter { it.items.isNotEmpty() }.map { "${it.market} ${it.items.size}" }
        }
        if (parts.isEmpty()) return null
        return "$prefix: ${parts.joinToString(" · ")}"
    }
}
