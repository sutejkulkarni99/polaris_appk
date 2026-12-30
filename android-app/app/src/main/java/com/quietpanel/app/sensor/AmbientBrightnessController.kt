package com.quietpanel.app.sensor

import android.animation.ValueAnimator
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Window
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class AmbientBrightnessController(
    context: Context,
    private val window: Window,
    private val isSleepNow: () -> Boolean,
    private val onLightStateChanged: (LightState) -> Unit
) : SensorEventListener {

    data class LightState(
        val lux: Double?,
        val source: String,
        val isNight: Boolean,
        val screenBrightness: Float,
        val visualDimAlpha: Float,
        val isBlackout: Boolean = false,
        val isSleep: Boolean = false
    )

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val lightSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_LIGHT)

    private var deviceLux: Double? = null
    private var deviceLuxTs: Long = 0L
    private var hubLux: Double? = null
    private var hubLuxTs: Long = 0L

    private var deviceEmaLux: Double? = null
    private var emaLux: Double? = null
    private var isNight: Boolean = false
    private var autoDimEnabled: Boolean = true
    private var forceNightDimForOverheat: Boolean = false
    private var nightBlackoutEnabled: Boolean = false
    private var awayDark: Boolean = false
    private var forceWake: Boolean = false
    private var temporaryWakeUntilMs: Long = 0L
    private var backlightFirstDim: Boolean = false

    private var currentWindowBrightness: Float = 1.0f
    private var brightnessAnimator: ValueAnimator? = null
    private var lastState: LightState? = null
    private var lastDispatchedNight: Boolean? = null
    private var lastDispatchedBlackout: Boolean? = null
    private var lastDispatchedSleep: Boolean? = null
    private var lastDispatchedAlpha: Float = -1f

    fun start(autoDim: Boolean) {
        autoDimEnabled = autoDim
        if (lightSensor != null) {
            sensorManager?.registerListener(this, lightSensor, SensorManager.SENSOR_DELAY_NORMAL)
        }
        recompute(snap = true)
    }

    fun stop() {
        sensorManager?.unregisterListener(this)
        brightnessAnimator?.cancel()
    }

    fun setAutoDimEnabled(enabled: Boolean) {
        autoDimEnabled = enabled
        recompute(snap = true)
    }

    fun setOverheatDim(overheating: Boolean) {
        if (forceNightDimForOverheat != overheating) {
            forceNightDimForOverheat = overheating
            recompute(snap = false)
        }
    }

    fun setNightBlackoutEnabled(enabled: Boolean) {
        nightBlackoutEnabled = enabled
        recompute(snap = false)
    }

    fun setAwayDark(dark: Boolean) {
        if (awayDark != dark) {
            awayDark = dark
            recompute(snap = false)
        }
    }

    fun isAwayDark(): Boolean = awayDark

    /**
     * For LCD panels, prioritize lowering the hardware backlight over alpha-dimming pixels,
     * which preserves contrast and prevents muddy/grey darks at night.
     */
    fun setBacklightFirstDim(enabled: Boolean) {
        if (backlightFirstDim != enabled) {
            backlightFirstDim = enabled
            recompute(snap = false)
        }
    }

    fun setForceWake(awake: Boolean) {
        if (forceWake != awake) {
            forceWake = awake
            recompute(snap = true)
        }
    }

    fun triggerTemporaryWake(durationMs: Long = 15_000L) {
        temporaryWakeUntilMs = System.currentTimeMillis() + durationMs
        recompute(snap = true)
    }

    fun isBlackoutActive(): Boolean = lastState?.isBlackout == true

    fun updateHubLux(lux: Double?) {
        if (lux != null && !lux.isNaN()) {
            hubLux = max(0.0, lux)
            hubLuxTs = System.currentTimeMillis()
        } else {
            hubLux = null
        }
        recompute(snap = emaLux == null)
    }

    fun currentLightState(): LightState {
        return lastState ?: LightState(null, "time", false, 1.0f, 1.0f, false, false)
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type != Sensor.TYPE_LIGHT || event.values.isEmpty()) return
        val reading = max(0.0, event.values[0].toDouble())
        val first = deviceLux == null || deviceEmaLux == null
        deviceLux = reading
        deviceLuxTs = System.currentTimeMillis()
        deviceEmaLux = if (first) reading else (deviceEmaLux!! * 0.65 + reading * 0.35)
        recompute(snap = first)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    fun recompute(snap: Boolean = false) {
        val now = System.currentTimeMillis()
        val sleep = isSleepNow()

        if ((now - deviceLuxTs) >= 25_000L) {
            deviceEmaLux = null
        }

        val (activeLux, src) = when {
            deviceEmaLux != null -> deviceEmaLux to "sensor"
            hubLux != null && (now - hubLuxTs) < 120_000L -> hubLux to "hub"
            else -> null to "time"
        }

        emaLux = activeLux
        if (activeLux == null) {
            isNight = sleep
        } else {
            // Hysteresis prevents night/day flicker near 8 lux
            isNight = if (isNight) {
                activeLux <= 11.0
            } else {
                activeLux < 7.5
            }
        }

        val awakeOverride = forceWake || now < temporaryWakeUntilMs
        val blackout = (awayDark || (sleep && nightBlackoutEnabled)) && !awakeOverride && !forceNightDimForOverheat

        val (baseBright, baseAlpha) = computeBrightness(emaLux, isNight)
        val (targetBright, targetAlpha) = when {
            blackout -> 0.01f to 0.0f
            !forceNightDimForOverheat && (isNight || awayDark) && awakeOverride -> max(baseBright, 0.35f) to 1.0f
            else -> baseBright to baseAlpha
        }
        animateWindowBrightness(targetBright, snap)

        val state = LightState(
            lux = emaLux,
            source = src,
            isNight = isNight,
            screenBrightness = targetBright,
            visualDimAlpha = targetAlpha,
            isBlackout = blackout,
            isSleep = sleep
        )
        lastState = state
        if (snap ||
            isNight != lastDispatchedNight ||
            blackout != lastDispatchedBlackout ||
            sleep != lastDispatchedSleep ||
            abs(targetAlpha - lastDispatchedAlpha) >= 0.015f
        ) {
            lastDispatchedNight = isNight
            lastDispatchedBlackout = blackout
            lastDispatchedSleep = sleep
            lastDispatchedAlpha = targetAlpha
            onLightStateChanged(state)
        }
    }

    private fun computeBrightness(lux: Double?, night: Boolean): Pair<Float, Float> {
        if (forceNightDimForOverheat) {
            return 0.08f to 0.55f
        }
        if (!autoDimEnabled) {
            return 1.0f to 1.0f
        }
        if (lux == null) {
            return if (night) {
                val alpha = if (backlightFirstDim) 0.90f else 0.72f
                val hw = if (backlightFirstDim) 0.06f else 0.12f
                hw to alpha
            } else {
                0.90f to 1.0f
            }
        }
        // Piecewise curve from pitch-dark 0 lux up to sunlit / bright room 200+ lux
        val hardware = when {
            lux >= 220.0 -> 1.0f
            lux >= 50.0 -> lerp(0.68f, 1.0f, ((lux - 50.0) / 170.0).toFloat())
            lux >= 8.0 -> lerp(0.32f, 0.68f, ((lux - 8.0) / 42.0).toFloat())
            lux >= 2.0 -> lerp(0.08f, 0.32f, ((lux - 2.0) / 6.0).toFloat())
            else -> lerp(0.01f, 0.08f, (lux / 2.0).toFloat())
        }
        val visualAlpha = if (backlightFirstDim) {
            when {
                lux >= 25.0 -> 1.0f
                lux >= 6.0 -> lerp(0.94f, 1.0f, ((lux - 6.0) / 19.0).toFloat())
                else -> lerp(0.90f, 0.94f, (lux / 6.0).toFloat())
            }
        } else {
            when {
                lux >= 35.0 -> 1.0f
                lux >= 8.0 -> lerp(0.84f, 1.0f, ((lux - 8.0) / 27.0).toFloat())
                lux >= 2.0 -> lerp(0.70f, 0.84f, ((lux - 2.0) / 6.0).toFloat())
                else -> lerp(0.55f, 0.70f, (lux / 2.0).toFloat())
            }
        }
        val minHw = if (backlightFirstDim && lux < 2.0) 0.01f else 0.01f
        return hardware.coerceIn(minHw, 1.0f) to visualAlpha.coerceIn(0.50f, 1.0f)
    }

    private fun animateWindowBrightness(target: Float, snap: Boolean) {
        if (snap || abs(target - currentWindowBrightness) < 0.015f) {
            brightnessAnimator?.cancel()
            applyWindowBrightness(target)
            return
        }
        brightnessAnimator?.cancel()
        brightnessAnimator = ValueAnimator.ofFloat(currentWindowBrightness, target).apply {
            duration = 950L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                applyWindowBrightness(anim.animatedValue as Float)
            }
            start()
        }
    }

    private fun applyWindowBrightness(value: Float) {
        currentWindowBrightness = value.coerceIn(0.01f, 1.0f)
        val lp = window.attributes
        lp.screenBrightness = currentWindowBrightness
        window.attributes = lp
    }

    private fun lerp(a: Float, b: Float, t: Float): Float {
        val clamped = min(1f, max(0f, t))
        return a + (b - a) * clamped
    }
}
