package com.quietpanel.app.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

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

    var orientationLock: String
        get() = when (orientationMode) {
            1 -> "landscape"
            2 -> "portrait"
            3 -> "reverse_landscape"
            else -> "auto"
        }
        set(v) {
            orientationMode = when (v.trim().lowercase()) {
                "landscape" -> 1
                "portrait" -> 2
                "reverse_landscape" -> 3
                else -> 0
            }
        }

    var fallbackOpenMeteo: Boolean
        get() = prefs.getBoolean("fallback_open_meteo", true)
        set(v) = prefs.edit().putBoolean("fallback_open_meteo", v).apply()

    var standaloneCity: String
        get() = prefs.getString("standalone_city", "") ?: ""
        set(v) = prefs.edit().putString("standalone_city", v.trim()).apply()

    var standaloneLat: String
        get() = prefs.getString("standalone_lat", "") ?: ""
        set(v) = prefs.edit().putString("standalone_lat", v.trim()).apply()

    var standaloneLon: String
        get() = prefs.getString("standalone_lon", "") ?: ""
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

    // ---- v2: identity, location, voice, wake word ----
    var deviceId: String
        get() = (prefs.getString("device_id", "") ?: "").ifBlank { "panel" }
        set(v) = prefs.edit().putString("device_id", v.trim().lowercase().replace(Regex("[^a-z0-9_-]"), "").take(32)).apply()

    var useLocation: Boolean
        get() = prefs.getBoolean("use_location", true)
        set(v) = prefs.edit().putBoolean("use_location", v).apply()

    var lastLat: String
        get() = prefs.getString("last_lat", "") ?: ""
        set(v) = prefs.edit().putString("last_lat", v).apply()

    var lastLon: String
        get() = prefs.getString("last_lon", "") ?: ""
        set(v) = prefs.edit().putString("last_lon", v).apply()

    var voiceEnabled: Boolean
        get() = prefs.getBoolean("voice_enabled", true)
        set(v) = prefs.edit().putBoolean("voice_enabled", v).apply()

    var wakeWordEnabled: Boolean
        get() = prefs.getBoolean("wake_polaris", true)
        set(v) = prefs.edit().putBoolean("wake_polaris", v).apply()

    // Vosk wake confidence: 0.3 (sensitive) .. 0.9 (strict)
    var wakeThreshold: Float
        get() = prefs.getFloat("wake_conf2", 0.85f).coerceIn(0.2f, 0.9f)
        set(v) = prefs.edit().putFloat("wake_conf2", v.coerceIn(0.2f, 0.9f)).apply()

    var speakReplies: Boolean
        get() = prefs.getBoolean("speak_replies", true)
        set(v) = prefs.edit().putBoolean("speak_replies", v).apply()

    var followUp: Boolean
        get() = prefs.getBoolean("follow_up", true)
        set(v) = prefs.edit().putBoolean("follow_up", v).apply()

    // ---- v2.2: transit board window (hours, local). start == end -> off; 0..24 -> all day ----
    var transitStartHour: Int
        get() = prefs.getInt("transit_start_h", 6).coerceIn(0, 24)
        set(v) = prefs.edit().putInt("transit_start_h", v.coerceIn(0, 24)).apply()

    var transitEndHour: Int
        get() = prefs.getInt("transit_end_h", 10).coerceIn(0, 24)
        set(v) = prefs.edit().putInt("transit_end_h", v.coerceIn(0, 24)).apply()

    var morningBriefing: Boolean
        get() = prefs.getBoolean("morning_briefing", true)
        set(v) = prefs.edit().putBoolean("morning_briefing", v).apply()

    var lastBriefingDay: String
        get() = prefs.getString("last_briefing_day", "") ?: ""
        set(v) = prefs.edit().putString("last_briefing_day", v).apply()

    var timeItemsJson: String
        get() = prefs.getString("time_items", "[]") ?: "[]"
        set(v) = prefs.edit().putString("time_items", v).apply()

    // ---- v2.3: setup, profile, position ----
    var setupDone: Boolean
        get() = prefs.getBoolean("setup_done_23", false)
        set(v) = prefs.edit().putBoolean("setup_done_23", v).apply()

    /** "local" = speech recognition + voice on this device, "thin" = Polaris does speech */
    var profile: String
        get() = prefs.getString("profile", "thin") ?: "thin"
        set(v) = prefs.edit().putString("profile", if (v == "local") "local" else "thin").apply()

    var room: String
        get() = prefs.getString("room", "") ?: ""
        set(v) = prefs.edit().putString("room", v.trim().lowercase().replace(Regex("[^a-z0-9_]"), "_").take(40)).apply()

    /** Fixed position (wall panel): location is not updated from sensors */
    var fixedPosition: Boolean
        get() = prefs.getBoolean("fixed_position", true)
        set(v) = prefs.edit().putBoolean("fixed_position", v).apply()

    var posLabel: String
        get() = prefs.getString("pos_label", "") ?: ""
        set(v) = prefs.edit().putString("pos_label", v).apply()

    var walkPace: String
        get() = prefs.getString("walk_pace", "normal") ?: "normal"
        set(v) = prefs.edit().putString("walk_pace", v).apply()

    var lastAcc: Float
        get() = prefs.getFloat("last_acc", 0f)
        set(v) = prefs.edit().putFloat("last_acc", v).apply()

    var lastReloadToken: String
        get() = prefs.getString("last_reload_token", "") ?: ""
        set(v) = prefs.edit().putString("last_reload_token", v).apply()

    var nightBlackout: Boolean
        get() = prefs.getBoolean("night_blackout", false)
        set(v) = prefs.edit().putBoolean("night_blackout", v).apply()

    // ---- v2.5: per-stop transit line filter ----
    var transitHiddenLinesJson: String
        get() = prefs.getString("transit_hidden_lines", "{}") ?: "{}"
        set(v) = prefs.edit().putString("transit_hidden_lines", v).apply()

    fun getHiddenLines(stopKey: String): Set<String> {
        if (stopKey.isBlank()) return emptySet()
        return try {
            val root = JSONObject(transitHiddenLinesJson)
            val arr = root.optJSONArray(stopKey) ?: return emptySet()
            val out = mutableSetOf<String>()
            for (i in 0 until arr.length()) {
                val line = arr.optString(i, "").trim()
                if (line.isNotBlank()) out.add(line)
            }
            out
        } catch (_: Exception) {
            emptySet()
        }
    }

    fun hideTransitLine(stopKey: String, line: String) {
        val cleanLine = line.trim()
        if (stopKey.isBlank() || cleanLine.isBlank()) return
        try {
            val root = try { JSONObject(transitHiddenLinesJson) } catch (_: Exception) { JSONObject() }
            val current = getHiddenLines(stopKey).toMutableSet()
            current.add(cleanLine)
            val arr = JSONArray()
            current.forEach { arr.put(it) }
            root.put(stopKey, arr)
            transitHiddenLinesJson = root.toString()
        } catch (_: Exception) {}
    }

    fun clearHiddenLines(stopKey: String) {
        if (stopKey.isBlank()) return
        try {
            val root = try { JSONObject(transitHiddenLinesJson) } catch (_: Exception) { JSONObject() }
            root.remove(stopKey)
            transitHiddenLinesJson = root.toString()
        } catch (_: Exception) {}
    }

    // ---- v2.6: voice language ----
    var language: String
        get() = prefs.getString("voice_lang", "en") ?: "en"
        set(v) = prefs.edit().putString("voice_lang", if (v.trim().lowercase().startsWith("de")) "de" else "en").apply()

    // ---- v2.7: SplitStage focus & reverse-geocode cache ----
    var pureClockMode: Boolean
        get() = prefs.getBoolean("pure_clock_mode", false)
        set(v) = prefs.edit().putBoolean("pure_clock_mode", v).apply()

    var cachedGeoCity: String
        get() = prefs.getString("cached_geo_city", "") ?: ""
        set(v) = prefs.edit().putString("cached_geo_city", v).apply()

    var cachedGeoLat: String
        get() = prefs.getString("cached_geo_lat", "") ?: ""
        set(v) = prefs.edit().putString("cached_geo_lat", v).apply()

    var cachedGeoLon: String
        get() = prefs.getString("cached_geo_lon", "") ?: ""
        set(v) = prefs.edit().putString("cached_geo_lon", v).apply()

    // ---- v2.8: strict wake sensitivity ----
    var wakeSensitivity: String
        get() = when (prefs.getString("wake_sensitivity", "low")?.trim()?.lowercase()) {
            "normal" -> "normal"
            "high" -> "high"
            else -> "low"
        }
        set(v) {
            val normalized = when (v.trim().lowercase()) {
                "normal" -> "normal"
                "high" -> "high"
                else -> "low"
            }
            prefs.edit().putString("wake_sensitivity", normalized).apply()
        }

    // ---- v2.9: deep sleep window & voice sleep mute ----
    var sleepStartMin: Int
        get() = prefs.getInt("sleep_start_min", 1380).coerceIn(0, 1439)
        set(v) = prefs.edit().putInt("sleep_start_min", (v.coerceIn(0, 1439) / 30) * 30).apply()

    var sleepEndMin: Int
        get() = prefs.getInt("sleep_end_min", 420).coerceIn(0, 1439)
        set(v) = prefs.edit().putInt("sleep_end_min", (v.coerceIn(0, 1439) / 30) * 30).apply()

    var voiceMuteInSleep: Boolean
        get() = prefs.getBoolean("voice_mute_sleep", true)
        set(v) = prefs.edit().putBoolean("voice_mute_sleep", v).apply()

    fun isInSleepWindow(cal: Calendar = Calendar.getInstance()): Boolean {
        val m = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val s = sleepStartMin
        val e = sleepEndMin
        if (s == e) return false
        return if (s < e) m >= s && m < e else m >= s || m < e
    }

    // ---- v3.0: mode, wake audio sharing, leaving routine ----
    var mode: String
        get() = if (prefs.getString("mode", "casual") == "dev") "dev" else "casual"
        set(v) = prefs.edit().putString("mode", if (v == "dev") "dev" else "casual").apply()

    val isDev: Boolean get() = mode == "dev"

    var shareWakeAudio: Boolean
        get() = prefs.getBoolean("share_wake_audio", isDev)
        set(v) = prefs.edit().putBoolean("share_wake_audio", v).apply()

    var leaveChecklist: String
        get() = prefs.getString("leave_checklist", "Wallet, phone, keys") ?: "Wallet, phone, keys"
        set(v) = prefs.edit().putString("leave_checklist", v.trim()).apply()

    var leaveDelayMin: Int
        get() = prefs.getInt("leave_delay_min", 10).coerceIn(1, 60)
        set(v) = prefs.edit().putInt("leave_delay_min", v.coerceIn(1, 60)).apply()

    var leaveLightsAtMs: Long
        get() = prefs.getLong("leave_lights_at_ms", 0L)
        set(v) = prefs.edit().putLong("leave_lights_at_ms", v).apply()

    // ---- v4.0: OLED/LCD display mode, themes, clock style, pinned action, offline shopping queue ----
    var displayMode: String
        get() = when (prefs.getString("display_mode", "auto")?.trim()?.lowercase()) {
            "oled" -> "oled"
            "lcd" -> "lcd"
            else -> "auto"
        }
        set(v) = prefs.edit().putString("display_mode", v.trim().lowercase()).apply()

    var clockStyle: String
        get() = when (prefs.getString("clock_style", "swiss")?.trim()?.lowercase()) {
            "mono" -> "mono"
            "hairline" -> "hairline"
            else -> "swiss"
        }
        set(v) = prefs.edit().putString("clock_style", v.trim().lowercase()).apply()

    var accentTheme: String
        get() = when (prefs.getString("accent_theme", "brass")?.trim()?.lowercase()) {
            "ice" -> "ice"
            "emerald" -> "emerald"
            "paper" -> "paper"
            else -> "brass"
        }
        set(v) = prefs.edit().putString("accent_theme", v.trim().lowercase()).apply()

    var antiRetentionEnabled: Boolean
        get() = prefs.getBoolean("lcd_anti_retention", true)
        set(v) = prefs.edit().putBoolean("lcd_anti_retention", v).apply()

    var pinnedActionId: String
        get() = prefs.getString("pinned_action_id", "") ?: ""
        set(v) = prefs.edit().putString("pinned_action_id", v.trim()).apply()

    var offlineShoppingQueueJson: String
        get() = prefs.getString("offline_shopping_queue", "[]") ?: "[]"
        set(v) = prefs.edit().putString("offline_shopping_queue", v).apply()
}
