package com.quietpanel.gesturelab

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject

/** Records every available sensor (fastest rate) plus input events into CSV rows on one clock. */
class SensorRec(context: Context) : SensorEventListener {
    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val thread = HandlerThread("sensors").apply { start() }
    private val handler = Handler(thread.looper)
    private val sb = StringBuilder(1 shl 20)
    private val lock = Any()
    @Volatile private var recording = false
    @Volatile var lastProx = Float.NaN
    @Volatile var lastLight = Float.NaN
    @Volatile var proxMax = 5f
    private var registered = false

    /** One sensor per type: the non-wake-up variant if it exists, else the wake-up one (proximity is often wake-up only). */
    val sensors: List<Sensor> = run {
        val all = sm.getSensorList(Sensor.TYPE_ALL)
        val byType = LinkedHashMap<Int, Sensor>()
        for (s in all) {
            if (s.reportingMode == Sensor.REPORTING_MODE_ONE_SHOT) continue
            val cur = byType[s.type]
            if (cur == null || (cur.isWakeUpSensor && !s.isWakeUpSensor)) byType[s.type] = s
        }
        byType.values.toList()
    }

    fun sensorListJson(): JSONArray {
        val a = JSONArray()
        for (s in sm.getSensorList(Sensor.TYPE_ALL)) {
            a.put(JSONObject().put("name", s.name).put("type", s.type).put("string_type", s.stringType)
                .put("vendor", s.vendor).put("max_range", s.maximumRange.toDouble()).put("resolution", s.resolution.toDouble())
                .put("min_delay_us", s.minDelay).put("wake_up", s.isWakeUpSensor))
        }
        return a
    }

    /** Start listening (keeps running; rows are only stored while recording). */
    fun start() {
        if (registered) return
        registered = true
        for (s in sensors) {
            if (s.type == Sensor.TYPE_PROXIMITY) proxMax = s.maximumRange
            try { sm.registerListener(this, s, SensorManager.SENSOR_DELAY_FASTEST, handler) } catch (_: Exception) {}
        }
    }

    fun stop() {
        if (!registered) return
        registered = false
        sm.unregisterListener(this)
    }

    fun beginRecording() {
        synchronized(lock) { sb.setLength(0); sb.append("t_ns,kind,name,type,v0,v1,v2,v3,v4,v5\n") }
        recording = true
        // current state rows so slow on-change sensors have a value at t=0
        val now = SystemClock.elapsedRealtimeNanos()
        if (!lastProx.isNaN()) addRow(now, "sensor", "Proximity(state)", Sensor.TYPE_PROXIMITY, floatArrayOf(lastProx))
        if (!lastLight.isNaN()) addRow(now, "sensor", "Light(state)", Sensor.TYPE_LIGHT, floatArrayOf(lastLight))
    }

    fun endRecording(): String {
        recording = false
        synchronized(lock) { return sb.toString() }
    }

    fun addInput(tNs: Long, name: String, x: Float, y: Float, extra: Float) {
        if (recording) addRow(tNs, "input", name, 0, floatArrayOf(x, y, extra))
    }

    private fun addRow(t: Long, kind: String, name: String, type: Int, v: FloatArray) {
        synchronized(lock) {
            sb.append(t).append(',').append(kind).append(',').append(name.replace(',', ' ')).append(',').append(type)
            val n = minOf(v.size, 6)
            for (i in 0 until n) sb.append(',').append(v[i])
            sb.append('\n')
        }
    }

    override fun onSensorChanged(e: SensorEvent) {
        val t = e.sensor.type
        if (t == Sensor.TYPE_PROXIMITY) lastProx = e.values[0]
        if (t == Sensor.TYPE_LIGHT) lastLight = e.values[0]
        if (recording) addRow(e.timestamp, "sensor", e.sensor.name, t, e.values)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
