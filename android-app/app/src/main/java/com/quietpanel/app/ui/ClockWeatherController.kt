package com.quietpanel.app.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.text.Html
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.animation.PathInterpolatorCompat
import com.quietpanel.app.R
import com.quietpanel.app.data.PanelJsonParser
import com.quietpanel.app.data.PanelPrefs
import com.quietpanel.app.data.PanelSummary
import com.quietpanel.app.data.WeatherData
import com.quietpanel.app.databinding.ActivityMainBinding
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

class ClockWeatherController(
    private val context: Context,
    private val binding: ActivityMainBinding,
    private val prefs: PanelPrefs
) {

    enum class Scene { CLOCK, WEATHER }

    var currentScene: Scene = Scene.CLOCK
        private set

    var elapsedSec: Int = 0
    private var lastHmKey: String = ""
    private var lastSummary: PanelSummary? = null
    private var isNightMode: Boolean = false
    private var lastLayoutKey: String = ""

    private val slotViews = mutableListOf<View>()
    private val easeInterpolator = PathInterpolatorCompat.create(0.16f, 1f, 0.3f, 1f)
    private var threadAnimator: ValueAnimator? = null

    private val dayFormat = SimpleDateFormat("EEEE, d MMMM", Locale.getDefault())
    private val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US)
    private val hmFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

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
    }

    fun applyResponsiveSizing(widthPx: Int, heightPx: Int) {
        if (widthPx <= 0 || heightPx <= 0) return
        val density = context.resources.displayMetrics.density
        val wDp = widthPx / density
        val hDp = heightPx / density
        val portrait = hDp >= wDp
        val key = "${widthPx}x${heightPx}_sec=${prefs.showSeconds}"
        if (key == lastLayoutKey) return
        lastLayoutKey = key

        val showSec = prefs.showSeconds
        val clockView = binding.clockInclude
        val wxView = binding.weatherInclude

        if (!portrait) {
            // Landscape (19.5:9 OnePlus 6T OR 4:3 Galaxy Tab S2)
            val maxHeightClock = hDp * (if (showSec) 0.56f else 0.62f)
            val maxWidthClock = wDp * (if (showSec) 0.27f else 0.315f)
            val clockSp = min(maxHeightClock, maxWidthClock).coerceIn(88f, 276f)
            val secSp = (clockSp * 0.20f).coerceIn(18f, 50f)
            val subSp = (hDp * 0.044f).coerceIn(13.5f, 23f)

            clockView.clockTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, clockSp)
            clockView.clockSec.setTextSize(TypedValue.COMPLEX_UNIT_SP, secSp)
            clockView.clockSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, subSp)
            clockView.clockSub.maxLines = if (wDp < 580f) 2 else 1
            clockView.clockEvent.setTextSize(TypedValue.COMPLEX_UNIT_SP, (subSp * 0.85f).coerceIn(12f, 17f))

            val padH = (wDp * 0.035f).coerceIn(16f, 44f) * density
            val padV = (hDp * 0.036f).coerceIn(12f, 32f) * density
            wxView.weatherRoot.setPadding(padH.toInt(), padV.toInt(), padH.toInt(), padV.toInt())

            val heroIconPx = ((hDp * 0.175f).coerceIn(50f, 108f) * density).toInt()
            wxView.wxHeroIcon.layoutParams = wxView.wxHeroIcon.layoutParams.apply {
                width = heroIconPx; height = heroIconPx
            }
            wxView.wxTemp.setTextSize(TypedValue.COMPLEX_UNIT_SP, (hDp * 0.25f).coerceIn(58f, 140f))
            wxView.wxCondTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, (hDp * 0.054f).coerceIn(17f, 32f))
            val condMetaSp = (hDp * 0.034f).coerceIn(12f, 19f)
            wxView.wxCondRange.setTextSize(TypedValue.COMPLEX_UNIT_SP, condMetaSp)
            wxView.wxCondExtra.setTextSize(TypedValue.COMPLEX_UNIT_SP, condMetaSp)

            arrangeHourlyRows(portrait = false, slotIconDp = (hDp * 0.08f).coerceIn(28f, 52f), slotTempSp = (hDp * 0.040f).coerceIn(14f, 23f), slotTimeSp = (hDp * 0.031f).coerceIn(11f, 16f))
            wxView.wxFoot.orientation = LinearLayout.HORIZONTAL
            wxView.wxNoteRow.layoutParams = (wxView.wxNoteRow.layoutParams as LinearLayout.LayoutParams).apply {
                width = 0; weight = 1f
            }
            (wxView.wxSunText.layoutParams as LinearLayout.LayoutParams).apply {
                marginStart = (10f * density).toInt()
                topMargin = 0
            }
            wxView.wxNoteText.setTextSize(TypedValue.COMPLEX_UNIT_SP, (hDp * 0.035f).coerceIn(12.5f, 19f))
            wxView.wxSunText.setTextSize(TypedValue.COMPLEX_UNIT_SP, (hDp * 0.031f).coerceIn(11.5f, 17f))
        } else {
            // Portrait (OnePlus 6T portrait OR Tab S2 portrait)
            val clockSp = (wDp * (if (showSec) 0.255f else 0.295f)).coerceIn(72f, 176f)
            val secSp = (clockSp * 0.21f).coerceIn(16f, 36f)
            val subSp = (wDp * 0.041f).coerceIn(14f, 21f)

            clockView.clockTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, clockSp)
            clockView.clockSec.setTextSize(TypedValue.COMPLEX_UNIT_SP, secSp)
            clockView.clockSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, subSp)
            clockView.clockSub.maxLines = 2
            clockView.clockEvent.setTextSize(TypedValue.COMPLEX_UNIT_SP, (subSp * 0.85f).coerceIn(12f, 17f))

            val padH = (wDp * 0.055f).coerceIn(18f, 36f) * density
            val padV = (hDp * 0.042f).coerceIn(22f, 40f) * density
            wxView.weatherRoot.setPadding(padH.toInt(), padV.toInt(), padH.toInt(), padV.toInt())

            val heroIconPx = ((wDp * 0.16f).coerceIn(52f, 96f) * density).toInt()
            wxView.wxHeroIcon.layoutParams = wxView.wxHeroIcon.layoutParams.apply {
                width = heroIconPx; height = heroIconPx
            }
            wxView.wxTemp.setTextSize(TypedValue.COMPLEX_UNIT_SP, (wDp * 0.20f).coerceIn(58f, 112f))
            wxView.wxCondTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, (wDp * 0.052f).coerceIn(18f, 28f))
            val condMetaSp = (wDp * 0.034f).coerceIn(12.5f, 18f)
            wxView.wxCondRange.setTextSize(TypedValue.COMPLEX_UNIT_SP, condMetaSp)
            wxView.wxCondExtra.setTextSize(TypedValue.COMPLEX_UNIT_SP, condMetaSp)

            arrangeHourlyRows(portrait = true, slotIconDp = (wDp * 0.095f).coerceIn(32f, 52f), slotTempSp = (wDp * 0.044f).coerceIn(16f, 22f), slotTimeSp = (wDp * 0.033f).coerceIn(12f, 16f))
            wxView.wxFoot.orientation = LinearLayout.VERTICAL
            wxView.wxNoteRow.layoutParams = (wxView.wxNoteRow.layoutParams as LinearLayout.LayoutParams).apply {
                width = LinearLayout.LayoutParams.MATCH_PARENT; weight = 0f
            }
            (wxView.wxSunText.layoutParams as LinearLayout.LayoutParams).apply {
                marginStart = 0
                topMargin = (6f * density).toInt()
            }
            wxView.wxNoteText.setTextSize(TypedValue.COMPLEX_UNIT_SP, (wDp * 0.038f).coerceIn(13.5f, 19f))
            wxView.wxSunText.setTextSize(TypedValue.COMPLEX_UNIT_SP, (wDp * 0.034f).coerceIn(12f, 17f))
        }

        val now = Date()
        updateClockSub(now)
        updateClockEvent(now)
    }

    private fun arrangeHourlyRows(portrait: Boolean, slotIconDp: Float, slotTempSp: Float, slotTimeSp: Float) {
        val density = context.resources.displayMetrics.density
        val row1 = binding.weatherInclude.wxHoursRow1
        val row2 = binding.weatherInclude.wxHoursRow2
        row1.removeAllViews()
        row2.removeAllViews()

        if (portrait) {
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

        val accentColor = ContextCompat.getColor(context, R.color.accent)
        val mutedColor = ContextCompat.getColor(context, R.color.fg_muted)
        val density = context.resources.displayMetrics.density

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
                slot.findViewById<TextView>(R.id.slotTemp).text = "${item.tempC.roundToInt()}°"
                val bar = slot.findViewById<View>(R.id.slotPrecipBar)
                bar.layoutParams = bar.layoutParams.apply {
                    width = ((36f * (item.precipProb / 100f)) * density).roundToInt()
                }
            }
        }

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
            binding.weatherInclude.wxNoteText.setTextColor(ContextCompat.getColor(context, R.color.fg_soft))
        } else {
            binding.weatherInclude.wxNoteText.text = ""
        }

        updateSunText(Date())
    }

    @Suppress("DEPRECATION")
    private fun updateClockSub(now: Date) {
        val dateText = dayFormat.format(now)
        val summary = lastSummary
        val w = summary?.weather
        val rest = mutableListOf<String>()
        if (!summary?.city.isNullOrBlank()) rest.add(summary!!.city)
        if (w != null) rest.add("<b>${w.tempC.roundToInt()}° ${PanelJsonParser.conditionLabel(w.weatherCode)}</b>")

        val portrait = binding.rootContainer.height >= binding.rootContainer.width
        val joined = if (rest.isEmpty()) {
            dateText
        } else if (portrait) {
            "$dateText<br>${rest.joinToString(" · ")}"
        } else {
            "$dateText · ${rest.joinToString(" · ")}"
        }
        binding.clockInclude.clockSub.text = Html.fromHtml(joined)
    }

    private fun updateClockEvent(now: Date) {
        val tv = binding.clockInclude.clockEvent
        val ev = lastSummary?.nextEvent
        if (ev == null) {
            tv.visibility = View.GONE
            return
        }
        if (ev.allDay) {
            tv.text = "📅 Today · ${ev.title}"
            tv.setTextColor(ContextCompat.getColor(context, R.color.fg_soft))
            tv.visibility = View.VISIBLE
            return
        }
        if (ev.startMs <= 0L) {
            tv.visibility = View.GONE
            return
        }
        val diffMin = ((ev.startMs - now.time) / 60_000L).toInt()
        val ongoing = now.time >= ev.startMs && ((ev.endMs > ev.startMs && now.time < ev.endMs) || diffMin >= -20)
        if (!ongoing && diffMin !in 0..120) {
            tv.visibility = View.GONE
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
        val loc = if (ev.location.isNotBlank()) " · ${ev.location}" else ""
        tv.text = "📅 ${ev.timeLabel} ${ev.title}$loc · $tail"
        tv.setTextColor(ContextCompat.getColor(context, if (ongoing || diffMin <= 20) R.color.accent else R.color.fg_soft))
        tv.visibility = View.VISIBLE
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

    fun switchTo(next: Scene, animate: Boolean = true) {
        if (currentScene == next && animate) {
            elapsedSec = 0
            updateCycleThread(snapZero = true)
            return
        }
        currentScene = next
        elapsedSec = 0
        updateCycleThread(snapZero = true)

        val incoming: View = if (next == Scene.CLOCK) binding.clockInclude.clockRoot else binding.weatherInclude.weatherRoot
        val outgoing: View = if (next == Scene.CLOCK) binding.weatherInclude.weatherRoot else binding.clockInclude.clockRoot

        incoming.animate().cancel()
        outgoing.animate().cancel()

        if (!animate) {
            outgoing.visibility = View.INVISIBLE
            outgoing.alpha = 0f
            outgoing.translationY = 0f
            incoming.visibility = View.VISIBLE
            incoming.alpha = 1f
            incoming.translationY = 0f
            return
        }

        val shiftPx = 10f * context.resources.displayMetrics.density
        outgoing.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        incoming.setLayerType(View.LAYER_TYPE_HARDWARE, null)

        incoming.visibility = View.VISIBLE
        incoming.alpha = 0f
        incoming.translationY = shiftPx

        outgoing.animate()
            .alpha(0f)
            .translationY(-shiftPx * 0.6f)
            .setDuration(420L)
            .setInterpolator(easeInterpolator)
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    outgoing.visibility = View.INVISIBLE
                    outgoing.translationY = 0f
                    outgoing.setLayerType(View.LAYER_TYPE_NONE, null)
                }
            })
            .start()

        incoming.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(550L)
            .setInterpolator(easeInterpolator)
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    incoming.setLayerType(View.LAYER_TYPE_NONE, null)
                }
            })
            .start()
    }

    fun applyNightVisuals(night: Boolean, visualDimAlpha: Float, blackout: Boolean = false) {
        isNightMode = night
        binding.rootContainer.setBackgroundColor(
            ContextCompat.getColor(context, if (night) R.color.bg_night else R.color.bg_day)
        )
        binding.transitBoard.setBackgroundColor(
            ContextCompat.getColor(context, if (night) R.color.bg_night else R.color.bg_day)
        )

        val primaryColor = ContextCompat.getColor(context, if (night) R.color.lume else R.color.fg_primary)
        binding.clockInclude.clockTime.setTextColor(primaryColor)
        binding.weatherInclude.wxTemp.setTextColor(primaryColor)

        val secondaryAlpha = if (night) 0.55f else 1.0f
        binding.clockInclude.clockSec.alpha = secondaryAlpha
        binding.clockInclude.clockSub.alpha = secondaryAlpha
        binding.weatherInclude.wxHead.alpha = secondaryAlpha
        binding.weatherInclude.wxHeroIcon.alpha = secondaryAlpha
        binding.weatherInclude.wxCondCol.alpha = secondaryAlpha
        binding.weatherInclude.wxHoursSection.alpha = secondaryAlpha
        binding.weatherInclude.wxFoot.alpha = secondaryAlpha

        val lineColor = ContextCompat.getColor(context, if (night) R.color.line_lume else R.color.line)
        binding.weatherInclude.wxDivider1.setBackgroundColor(lineColor)
        binding.weatherInclude.wxDivider2.setBackgroundColor(lineColor)
        binding.weatherInclude.wxDivider3.setBackgroundColor(lineColor)

        if (blackout) {
            binding.driftContainer.animate().alpha(0f).setDuration(350L).start()
            binding.handleBar.alpha = 0f
            binding.cycleThread.visibility = View.INVISIBLE
            binding.transitChip.alpha = 0f
            binding.timerBadge.alpha = 0f
            binding.clockInclude.clockEvent.alpha = 0f
        } else {
            binding.driftContainer.animate().alpha(visualDimAlpha).setDuration(900L).start()
            binding.handleBar.alpha = if (night) 0.25f else 0.75f
            binding.cycleThread.visibility = if (night) View.INVISIBLE else View.VISIBLE
            binding.timerBadge.alpha = if (night) 0.65f else 1.0f
            binding.transitChip.alpha = if (night) 0.15f else 0.45f
            binding.clockInclude.clockEvent.alpha = if (night) 0.45f else 0.92f
        }
    }

    fun updateCycleThread(snapZero: Boolean = false) {
        val fill = binding.cycleFill
        val trackWidth = binding.cycleThread.width
        val nightPaused = isNightMode && prefs.nightLockClock && currentScene == Scene.CLOCK
        if (!prefs.autoCycle || nightPaused || snapZero || trackWidth <= 0) {
            threadAnimator?.cancel()
            fill.layoutParams = fill.layoutParams.apply { width = 0 }
            fill.setBackgroundColor(
                Color.parseColor(if (currentScene == Scene.WEATHER) "#7AEAB354" else "#40FFFFFF")
            )
            return
        }

        val limit = if (currentScene == Scene.CLOCK) prefs.clockDurSec else prefs.wxDurSec
        val pct = min(1f, max(0f, elapsedSec.toFloat() / limit.toFloat()))
        val targetW = (trackWidth * pct).roundToInt()
        val curW = fill.width

        fill.setBackgroundColor(
            Color.parseColor(if (currentScene == Scene.WEATHER) "#7AEAB354" else "#40FFFFFF")
        )
        threadAnimator?.cancel()
        threadAnimator = ValueAnimator.ofInt(curW, targetW).apply {
            duration = 950L
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                fill.layoutParams = fill.layoutParams.apply { width = anim.animatedValue as Int }
            }
            start()
        }
    }

    fun performOledNudge() {
        val density = context.resources.displayMetrics.density
        val dx = (Random.nextFloat() - 0.5f) * 6f * density
        val dy = (Random.nextFloat() - 0.5f) * 4f * density
        binding.driftContainer.animate()
            .translationX(dx)
            .translationY(dy)
            .setDuration(40_000L)
            .setInterpolator(LinearInterpolator())
            .start()
        listOf(binding.micButton, binding.transitChip, binding.timerBadge).forEach { v ->
            v.animate()
                .translationX(dx * 0.5f)
                .translationY(dy * 0.5f)
                .setDuration(40_000L)
                .setInterpolator(LinearInterpolator())
                .start()
        }
    }
}
