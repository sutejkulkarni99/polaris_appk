package com.quietpanel.gesturelab

import android.content.Context

class Prefs(context: Context) {
    private val p = context.getSharedPreferences("gesturelab", Context.MODE_PRIVATE)

    var serverUrl: String
        get() = p.getString("server", "http://ip-100-64-90-163.taild87668.ts.net:3030") ?: ""
        set(v) = p.edit().putString("server", v.trim().trimEnd('/')).apply()

    var deviceId: String
        get() = p.getString("device", "oneplus-6t") ?: "oneplus-6t"
        set(v) = p.edit().putString("device", v.trim().lowercase().replace(Regex("[^a-z0-9_-]"), "").ifBlank { "phone" }).apply()

    var repeats: Int
        get() = p.getInt("repeats", 20).coerceIn(1, 100)
        set(v) = p.edit().putInt("repeats", v.coerceIn(1, 100)).apply()

    var gain: Float
        get() = p.getFloat("gain", 0.15f).coerceIn(0.02f, 0.6f)
        set(v) = p.edit().putFloat("gain", v.coerceIn(0.02f, 0.6f)).apply()

    var source: String
        get() = p.getString("source", "") ?: ""
        set(v) = p.edit().putString("source", v).apply()

    /** comma separated tone list from the last probe */
    var tones: String
        get() = p.getString("tones", "17000,17350,17700,18050,18400") ?: ""
        set(v) = p.edit().putString("tones", v).apply()

    var chirpF0: Int
        get() = p.getInt("chirp_f0", 18800)
        set(v) = p.edit().putInt("chirp_f0", v).apply()

    var chirpF1: Int
        get() = p.getInt("chirp_f1", 20600)
        set(v) = p.edit().putInt("chirp_f1", v).apply()

    var lastSession: String
        get() = p.getString("last_session", "") ?: ""
        set(v) = p.edit().putString("last_session", v).apply()

    fun toneArray(): IntArray = tones.split(",").mapNotNull { it.trim().toIntOrNull() }.toIntArray()
}
