package com.quietpanel.app.sensor

import android.animation.ValueAnimator
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Window
import android.view.animation.DecelerateInterpolator
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class AmbientBrightnessController(
    context: Context,
    private val window: Window,
    private val onLightStateChanged: (LightState) -> Unit
) : SensorEventListener {

    data class LightState(
        val lux: Double?,
        val source: String,
        val isNight: Boolean,
        val screenBrightness: Float,
        val visualDimAlpha: Float
    )

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val lightSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_LIGHT)

    private var deviceLux: Double? = null
    private var deviceLuxTs: Long = 0L
    private var hubLux: Double? = null
    private var hubLuxTs: Long = 0L

    private var emaLux: Double? = null
    private var isNight: Boolean = false
    private var autoDimEnabled: Boolean = true
    private var forceNightDimForOverheat: Boolean = false

    private var currentWindowBrightness: Float = 1.0f
    private var brightnessAnimator: ValueAnimator? = null
    private var lastState: LightState? = null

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
        return lastState ?: LightState(null, "time", false, 1.0f, 1.0f)
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type != Sensor.TYPE_LIGHT || event.values.isEmpty()) return
        val reading = max(0.0, event.values[0].toDouble())
        val first = deviceLux == null
        deviceLux = reading
        deviceLuxTs = System.currentTimeMillis()
        recompute(snap = first)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    fun recompute(snap: Boolean = false) {
        val now = System.currentTimeMillis()
        val cal = Calendar.getInstance()
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val nightSchedule = (hour >= 23 || hour < 7)

        val (rawLux, src) = when {
            deviceLux != null && (now - deviceLuxTs) < 25_000L -> deviceLux to "sensor"
            hubLux != null && (now - hubLuxTs) < 120_000L -> hubLux to "hub"
            else -> null to "time"
        }

        if (rawLux == null) {
            emaLux = null
            isNight = nightSchedule
        } else {
            emaLux = if (emaLux == null || snap) rawLux else (emaLux!! * 0.65 + rawLux * 0.35)
            // Hysteresis prevents night/day flicker near 8 lux
            isNight = if (isNight) {
                emaLux!! <= 11.0
            } else {
                emaLux!! < 7.5
            }
        }

        val (targetBright, targetAlpha) = computeBrightness(emaLux, isNight)
        animateWindowBrightness(targetBright, snap)

        val state = LightState(
            lux = emaLux,
            source = src,
            isNight = isNight,
            screenBrightness = targetBright,
            visualDimAlpha = targetAlpha
        )
        lastState = state
        onLightStateChanged(state)
    }

    private fun computeBrightness(lux: Double?, night: Boolean): Pair<Float, Float> {
        if (forceNightDimForOverheat) {
            return 0.08f to 0.55f
        }
        if (!autoDimEnabled) {
            return 1.0f to 1.0f
        }
        if (lux == null) {
            return if (night) 0.12f to 0.72f else 0.90f to 1.0f
        }
        // Piecewise curve from pitch-dark 0 lux up to sunlit / bright room 200+ lux
        val hardware = when {
            lux >= 220.0 -> 1.0f
            lux >= 50.0 -> lerp(0.68f, 1.0f, ((lux - 50.0) / 170.0).toFloat())
            lux >= 8.0 -> lerp(0.32f, 0.68f, ((lux - 8.0) / 42.0).toFloat())
            lux >= 2.0 -> lerp(0.08f, 0.32f, ((lux - 2.0) / 6.0).toFloat())
            else -> lerp(0.01f, 0.08f, (lux / 2.0).toFloat())
        }
        val visualAlpha = when {
            lux >= 35.0 -> 1.0f
            lux >= 8.0 -> lerp(0.84f, 1.0f, ((lux - 8.0) / 27.0).toFloat())
            lux >= 2.0 -> lerp(0.70f, 0.84f, ((lux - 2.0) / 6.0).toFloat())
            else -> lerp(0.55f, 0.70f, (lux / 2.0).toFloat())
        }
        return hardware.coerceIn(0.01f, 1.0f) to visualAlpha.coerceIn(0.50f, 1.0f)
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
