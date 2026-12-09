package com.quietpanel.app.data

import android.content.Context
import android.content.SharedPreferences

class PanelPrefs(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("quiet_panel_prefs", Context.MODE_PRIVATE)

    var serverUrl: String
        get() = prefs.getString("server_url", "")?.trim() ?: ""
        set(v) = prefs.edit().putString("server_url", v.trim().trimEnd('/')).apply()

    var clockDurSec: Int
        get() = prefs.getInt("clock_dur_sec", 30).coerceIn(5, 300)
        set(v) = prefs.edit().putInt("clock_dur_sec", v.coerceIn(5, 300)).apply()

    var wxDurSec: Int
        get() = prefs.getInt("wx_dur_sec", 10).coerceIn(5, 180)
        set(v) = prefs.edit().putInt("wx_dur_sec", v.coerceIn(5, 180)).apply()

    var autoCycle: Boolean
        get() = prefs.getBoolean("auto_cycle", true)
        set(v) = prefs.edit().putBoolean("auto_cycle", v).apply()

    var showSeconds: Boolean
        get() = prefs.getBoolean("show_seconds", true)
        set(v) = prefs.edit().putBoolean("show_seconds", v).apply()

    var nightLockClock: Boolean
        get() = prefs.getBoolean("night_lock_clock", true)
        set(v) = prefs.edit().putBoolean("night_lock_clock", v).apply()

    var sensorDimEnabled: Boolean
        get() = prefs.getBoolean("sensor_dim", true)
        set(v) = prefs.edit().putBoolean("sensor_dim", v).apply()

    // 0 = Auto, 1 = Landscape, 2 = Portrait, 3 = Reverse Landscape
    var orientationMode: Int
        get() = prefs.getInt("orientation_mode", 0).coerceIn(0, 3)
        set(v) = prefs.edit().putInt("orientation_mode", v.coerceIn(0, 3)).apply()

    var fallbackOpenMeteo: Boolean
        get() = prefs.getBoolean("fallback_open_meteo", true)
        set(v) = prefs.edit().putBoolean("fallback_open_meteo", v).apply()

    var standaloneCity: String
        get() = prefs.getString("standalone_city", "Munich") ?: "Munich"
        set(v) = prefs.edit().putString("standalone_city", v.trim()).apply()

    var standaloneLat: String
        get() = prefs.getString("standalone_lat", "48.1351") ?: "48.1351"
        set(v) = prefs.edit().putString("standalone_lat", v.trim()).apply()

    var standaloneLon: String
        get() = prefs.getString("standalone_lon", "11.5820") ?: "11.5820"
        set(v) = prefs.edit().putString("standalone_lon", v.trim()).apply()

    var telemetryEnabled: Boolean
        get() = prefs.getBoolean("telemetry_enabled", true)
        set(v) = prefs.edit().putBoolean("telemetry_enabled", v).apply()

    var overheatTempC: Int
        get() = prefs.getInt("overheat_temp_c", 39).coerceIn(32, 50)
        set(v) = prefs.edit().putInt("overheat_temp_c", v.coerceIn(32, 50)).apply()

    var autoStartOnBoot: Boolean
        get() = prefs.getBoolean("auto_start_boot", false)
        set(v) = prefs.edit().putBoolean("auto_start_boot", v).apply()

    var cachedPolarisJson: String?
        get() = prefs.getString("cached_polaris_json", null)
        set(v) = prefs.edit().putString("cached_polaris_json", v).apply()

    var cachedPolarisTs: Long
        get() = prefs.getLong("cached_polaris_ts", 0L)
        set(v) = prefs.edit().putLong("cached_polaris_ts", v).apply()
}
