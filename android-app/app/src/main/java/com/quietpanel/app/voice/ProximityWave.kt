package com.quietpanel.app.voice

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

/** A hand passing over the proximity sensor (near -> far within 1.2 s) counts as a "wave". No camera. */
class ProximityWave(context: Context, private val onWave: () -> Unit) : SensorEventListener {
    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val sensor: Sensor? = sm?.getDefaultSensor(Sensor.TYPE_PROXIMITY)
    private var nearSince = 0L
    private var lastWave = 0L

    val available: Boolean get() = sensor != null

    fun start() { sensor?.let { sm?.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) } }
    fun stop() { sm?.unregisterListener(this) }

    override fun onSensorChanged(event: SensorEvent) {
        val s = sensor ?: return
        val near = event.values[0] < s.maximumRange.coerceAtMost(5f)
        val now = System.currentTimeMillis()
        if (near) {
            nearSince = now
        } else if (nearSince > 0 && now - nearSince < 1200 && now - lastWave > 3000) {
            lastWave = now
            nearSince = 0
            onWave()
        } else {
            nearSince = 0
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
