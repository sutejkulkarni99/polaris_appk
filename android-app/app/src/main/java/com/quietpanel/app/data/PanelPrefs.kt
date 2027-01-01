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

    /** Voice figure on this panel: pip, radio, astro, bloom or off */
    var avatar: String
        get() = prefs.getString("avatar", "pip") ?: "pip"
        set(v) = prefs.edit().putString("avatar", v).apply()

    /** size of the voice figure: s, m, l or xl */
    var avatarSize: String
        get() = prefs.getString("avatar_size", "m") ?: "m"
        set(v) = prefs.edit().putString("avatar_size", v).apply()

    /** lamps in the Wi-Fi of this panel: list from Polaris, and the encrypted key made from the Tapo login (stays on this device) */
    var lampListJson: String
        get() = prefs.getString("lamp_list", "") ?: ""
        set(v) = prefs.edit().putString("lamp_list", v).apply()
    var lampLogin: String
        get() = prefs.getString("lamp_login", "") ?: ""
        set(v) = prefs.edit().putString("lamp_login", v).apply()

    /** who understands simple sentences: auto, device or server */
    var ear: String
        get() = prefs.getString("ear", "auto") ?: "auto"
        set(v) = prefs.edit().putString("ear", if (v == "device" || v == "server") v else "auto").apply()
    /** time of the speech model for the sample sentence on this device, 0 = not measured */
    var earMs: Int
        get() = prefs.getInt("ear_ms", 0)
        set(v) = prefs.edit().putInt("ear_ms", v).apply()
    val earTryKey: String get() = prefs.getString("ear_try_key", "") ?: ""
    val earTries: Int get() = prefs.getInt("ear_tries", 0)
    /** written at once, because an error in the speech engine could end the app right after it */
    @android.annotation.SuppressLint("ApplySharedPref")
    fun noteEarTry(key: String, n: Int) { prefs.edit().putString("ear_try_key", key).putInt("ear_tries", n).commit() }
    var appBuild: Int
        get() = prefs.getInt("app_build", 0)
        set(v) = prefs.edit().putInt("app_build", v).apply()

    /** the figure looks out of the corner now and then, also when nobody talks */
    var avatarVisits: Boolean
        get() = prefs.getBoolean("avatar_visits", true)
        set(v) = prefs.edit().putBoolean("avatar_visits", v).apply()

    /** How long a pause may be before the panel answers, in ms */
    var listenPauseMs: Int
        get() = prefs.getInt("listen_pause_ms", 1200).coerceIn(600, 3000)
        set(v) = prefs.edit().putInt("listen_pause_ms", v.coerceIn(600, 3000)).apply()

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

    val isDev: Boolean get() = effectiveMode == "dev"

    var shareWakeAudio: Boolean
        get() = prefs.getBoolean("share_wake_audio", isDev)
        set(v) = prefs.edit().putBoolean("share_wake_audio", v).apply()

    var leaveChecklist: String
        get() = prefs.getString("leave_checklist", "Wallet, phone, keys") ?: "Wallet, phone, keys"
        set(v) = prefs.edit().putString("leave_checklist", v.trim()).apply()

    var leaveDelayMin: Int
        get() = prefs.getInt("leave_delay_min", 2).coerceIn(1, 60)
        set(v) = prefs.edit().putInt("leave_delay_min", v.coerceIn(1, 60)).apply()

    var leaveLightsAtMs: Long
        get() = prefs.getLong("leave_lights_at_ms", 0L)
        set(v) = prefs.edit().putLong("leave_lights_at_ms", v).apply()

    // ---- v4.3.0: requested slideshow, one-time leave delay migration, away state, cached routines ----
    var requestedSlideshowUntilMs: Long
        get() = prefs.getLong("requested_slideshow_until_ms", 0L)
        set(v) = prefs.edit().putLong("requested_slideshow_until_ms", v).apply()

    var leaveDelayV43: Boolean
        get() = prefs.getBoolean("leave_delay_v43", false)
        set(v) = prefs.edit().putBoolean("leave_delay_v43", v).apply()

    var awaySinceMs: Long
        get() = prefs.getLong("away_since_ms", 0L)
        set(v) = prefs.edit().putLong("away_since_ms", v).apply()

    var cachedRoutinesJson: String
        get() = prefs.getString("cached_routines_json", "") ?: ""
        set(v) = prefs.edit().putString("cached_routines_json", v).apply()

    fun hasStoredLeaveDelay(): Boolean = prefs.contains("leave_delay_min")
    fun rawLeaveDelayMin(): Int = prefs.getInt("leave_delay_min", -1)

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

    // ---- v4.0.1: failover URLs, remote config, PIN lock, OTA updates ----
    var remoteServerUrls: List<String>
        get() {
            val raw = prefs.getString("remote_server_urls", "[]") ?: "[]"
            return try {
                val arr = JSONArray(raw)
                val out = mutableListOf<String>()
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "").trim().trimEnd('/')
                    if (s.isNotBlank()) out.add(s)
                }
                out
            } catch (_: Exception) {
                emptyList()
            }
        }
        set(v) {
            val arr = JSONArray()
            v.map { it.trim().trimEnd('/') }.filter { it.isNotBlank() }.distinct().forEach { arr.put(it) }
            prefs.edit().putString("remote_server_urls", arr.toString()).apply()
        }

    var lastGoodUrl: String
        get() = prefs.getString("last_good_url", "")?.trim()?.trimEnd('/') ?: ""
        set(v) = prefs.edit().putString("last_good_url", v.trim().trimEnd('/')).apply()

    fun candidateUrls(): List<String> {
        val raw = mutableListOf<String>()
        raw.add(serverUrl)
        raw.add(lastGoodUrl)
        raw.addAll(remoteServerUrls)
        raw.addAll(BUILTIN_URLS)
        return raw.map { it.trim().trimEnd('/') }.filter { it.isNotBlank() }.distinct()
    }

    var remoteRev: Int
        get() = prefs.getInt("remote_rev", -1)
        set(v) = prefs.edit().putInt("remote_rev", v).apply()

    var settingsLockRemote: Boolean
        get() = prefs.getBoolean("settings_lock_remote", false)
        set(v) = prefs.edit().putBoolean("settings_lock_remote", v).apply()

    var autoUpdatePolicy: String
        get() = when (prefs.getString("auto_update_policy", "auto")?.trim()?.lowercase()) {
            "ask" -> "ask"
            "off" -> "off"
            else -> "auto"
        }
        set(v) {
            val normalized = when (v.trim().lowercase()) {
                "ask" -> "ask"
                "off" -> "off"
                else -> "auto"
            }
            prefs.edit().putString("auto_update_policy", normalized).apply()
        }

    var settingsPin: String
        get() = (prefs.getString("settings_pin", "2580") ?: "2580").let {
            if (it.length == 4 && it.all { ch -> ch.isDigit() }) it else "2580"
        }
        set(v) {
            val clean = v.trim()
            if (clean.length == 4 && clean.all { ch -> ch.isDigit() }) {
                prefs.edit().putString("settings_pin", clean).apply()
            }
        }

    var pinLockoutUntilMs: Long
        get() = prefs.getLong("pin_lockout_until_ms", 0L)
        set(v) = prefs.edit().putLong("pin_lockout_until_ms", v).apply()

    var pinFailCount: Int
        get() = prefs.getInt("pin_fail_count", 0).coerceAtLeast(0)
        set(v) = prefs.edit().putInt("pin_fail_count", v.coerceAtLeast(0)).apply()

    var lastUpdateAttemptMs: Long
        get() = prefs.getLong("last_update_attempt_ms", 0L)
        set(v) = prefs.edit().putLong("last_update_attempt_ms", v).apply()

    var lastDevAttemptCode: Int
        get() = prefs.getInt("last_dev_attempt_code", 0)
        set(v) = prefs.edit().putInt("last_dev_attempt_code", v).apply()

    var lastInstalledVersionCode: Long
        get() = prefs.getLong("last_installed_version_code", 0L)
        set(v) = prefs.edit().putLong("last_installed_version_code", v).apply()

    var lastInstalledVersionName: String
        get() = prefs.getString("last_installed_version_name", "") ?: ""
        set(v) = prefs.edit().putString("last_installed_version_name", v).apply()

    var updateChannel: String
        get() = if (prefs.getString("update_channel", "stable") == "dev") "dev" else "stable"
        set(v) = prefs.edit().putString("update_channel", if (v.trim().lowercase() == "dev") "dev" else "stable").apply()

    var pendingUpdateVersion: String
        get() = prefs.getString("pending_update_version", "") ?: ""
        set(v) = prefs.edit().putString("pending_update_version", v.trim()).apply()

    var pendingUpdateCode: Int
        get() = prefs.getInt("pending_update_code", 0)
        set(v) = prefs.edit().putInt("pending_update_code", v).apply()

    var pendingUpdateNeedsTap: Boolean
        get() = prefs.getBoolean("pending_update_needs_tap", false)
        set(v) = prefs.edit().putBoolean("pending_update_needs_tap", v).apply()

    var pendingUpdateDismissedAtMs: Long
        get() = prefs.getLong("pending_update_dismissed_at_ms", 0L)
        set(v) = prefs.edit().putLong("pending_update_dismissed_at_ms", v).apply()

    var pendingUpdateNotes: String
        get() = prefs.getString("pending_update_notes", "") ?: ""
        set(v) = prefs.edit().putString("pending_update_notes", v.trim().take(140)).apply()

    var lastUpdateNotes: String
        get() = prefs.getString("last_update_notes", "") ?: ""
        set(v) = prefs.edit().putString("last_update_notes", v.trim().take(140)).apply()

    // ---- v4.1.0: pairing token, account, experiment flag, profile backup ----
    var panelToken: String
        get() = prefs.getString("panel_token", "")?.trim() ?: ""
        set(v) = prefs.edit().putString("panel_token", v.trim()).apply()

    var accountUserJson: String
        get() = prefs.getString("account_user_json", "") ?: ""
        set(v) = prefs.edit().putString("account_user_json", v).apply()

    var experimentOff: Boolean
        get() = prefs.getBoolean("experiment_off", false)
        set(v) = prefs.edit().putBoolean("experiment_off", v).apply()

    var needsRelink: Boolean
        get() = prefs.getBoolean("needs_relink", false)
        set(v) = prefs.edit().putBoolean("needs_relink", v).apply()

    var lastProfileUploadMs: Long
        get() = prefs.getLong("last_profile_upload_ms", 0L)
        set(v) = prefs.edit().putLong("last_profile_upload_ms", v).apply()

    val accountMode: String?
        get() {
            if (panelToken.isBlank()) return null
            val raw = accountUserJson
            if (raw.isBlank()) return null
            return try {
                val m = JSONObject(raw).optString("mode", "").trim().lowercase()
                when (m) {
                    "dev", "casual" -> m
                    else -> null
                }
            } catch (_: Exception) {
                null
            }
        }

    val effectiveMode: String
        get() = accountMode ?: mode

    fun exportProfile(): JSONObject {
        val out = JSONObject()
        val all = prefs.all
        for (key in PROFILE_KEYS) {
            if (!all.containsKey(key)) continue
            val value = all[key] ?: continue
            when (value) {
                is Boolean, is Int, is Long, is Float, is Double, is String -> out.put(key, value)
            }
        }
        return out
    }

    fun applyProfile(settings: JSONObject): Set<String> {
        val applied = mutableSetOf<String>()
        val editor = prefs.edit()
        for (key in PROFILE_KEYS) {
            if (!settings.has(key) || settings.isNull(key)) continue
            val expectedType = PROFILE_KEY_TYPES[key] ?: continue
            val raw = settings.opt(key) ?: continue
            when (expectedType) {
                ProfileType.BOOL -> if (raw is Boolean) {
                    editor.putBoolean(key, raw)
                    applied.add(key)
                }
                ProfileType.INT -> if (raw is Int || raw is Long || raw is Double) {
                    val num = (raw as Number)
                    val intVal = num.toInt()
                    if (raw is Int || raw is Long || num.toDouble() == intVal.toDouble()) {
                        editor.putInt(key, intVal)
                        applied.add(key)
                    }
                }
                ProfileType.FLOAT -> if (raw is Number) {
                    editor.putFloat(key, raw.toFloat())
                    applied.add(key)
                }
                ProfileType.STRING -> if (raw is String) {
                    editor.putString(key, raw)
                    applied.add(key)
                }
            }
        }
        if (applied.isNotEmpty()) {
            editor.apply()
        }
        return applied
    }

    private enum class ProfileType { BOOL, INT, FLOAT, STRING }

    companion object {
        val BUILTIN_URLS = listOf(
            "http://ip-100-64-90-163.taild87668.ts.net:3030",
            "http://100.116.47.43:3030"
        )

        private val PROFILE_KEY_TYPES: Map<String, ProfileType> = mapOf(
            "clock_dur_sec" to ProfileType.INT,
            "wx_dur_sec" to ProfileType.INT,
            "auto_cycle" to ProfileType.BOOL,
            "show_seconds" to ProfileType.BOOL,
            "night_lock_clock" to ProfileType.BOOL,
            "sensor_dim" to ProfileType.BOOL,
            "orientation_mode" to ProfileType.INT,
            "fallback_open_meteo" to ProfileType.BOOL,
            "standalone_city" to ProfileType.STRING,
            "standalone_lat" to ProfileType.STRING,
            "standalone_lon" to ProfileType.STRING,
            "telemetry_enabled" to ProfileType.BOOL,
            "overheat_temp_c" to ProfileType.INT,
            "auto_start_boot" to ProfileType.BOOL,
            "use_location" to ProfileType.BOOL,
            "voice_enabled" to ProfileType.BOOL,
            "wake_polaris" to ProfileType.BOOL,
            "wake_conf2" to ProfileType.FLOAT,
            "speak_replies" to ProfileType.BOOL,
            "follow_up" to ProfileType.BOOL,
            "transit_start_h" to ProfileType.INT,
            "transit_end_h" to ProfileType.INT,
            "morning_briefing" to ProfileType.BOOL,
            "profile" to ProfileType.STRING,
            "room" to ProfileType.STRING,
            "fixed_position" to ProfileType.BOOL,
            "pos_label" to ProfileType.STRING,
            "walk_pace" to ProfileType.STRING,
            "night_blackout" to ProfileType.BOOL,
            "transit_hidden_lines" to ProfileType.STRING,
            "voice_lang" to ProfileType.STRING,
            "pure_clock_mode" to ProfileType.BOOL,
            "wake_sensitivity" to ProfileType.STRING,
            "sleep_start_min" to ProfileType.INT,
            "sleep_end_min" to ProfileType.INT,
            "voice_mute_sleep" to ProfileType.BOOL,
            "mode" to ProfileType.STRING,
            "share_wake_audio" to ProfileType.BOOL,
            "leave_checklist" to ProfileType.STRING,
            "leave_delay_min" to ProfileType.INT,
            "display_mode" to ProfileType.STRING,
            "clock_style" to ProfileType.STRING,
            "accent_theme" to ProfileType.STRING,
            "lcd_anti_retention" to ProfileType.BOOL,
            "pinned_action_id" to ProfileType.STRING,
            "avatar" to ProfileType.STRING,
            "avatar_size" to ProfileType.STRING,
            "ear" to ProfileType.STRING,
            "avatar_visits" to ProfileType.BOOL,
            "listen_pause_ms" to ProfileType.INT
        )

        val PROFILE_KEYS: List<String> = PROFILE_KEY_TYPES.keys.toList()
    }
}
