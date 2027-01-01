package com.quietpanel.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class PanelSummary(
    val city: String = "Local",
    val idleSeconds: Int = 120,
    val frameUrl: String = "",
    val frameAlbumCount: Int? = null,
    val downServices: List<String> = emptyList(),
    val hubLux: Double? = null,
    val hubLuxTs: Long = 0L,
    val weather: WeatherData? = null,
    val smartDevices: List<SmartDevice> = emptyList(),
    val actions: List<PanelAction> = emptyList(),
    val announce: Announcement? = null,
    val reloadToken: String = "",
    val latestVersion: String = "",
    val latestCode: Int = 0,
    val latestNotes: String = "",
    val updateChannel: String = "stable",
    val fetchedAtMs: Long = System.currentTimeMillis(),
    val source: DataSource = DataSource.NONE,
    val serverMetrics: ServerMetrics? = null,
    val nextEvent: CalendarEvent? = null,
    val todayEvents: List<CalendarEvent> = emptyList(),
    val shoppingCount: Int? = null,
    val account: PanelAccount? = null,
    val experimentOff: Boolean = false
)

data class PanelAccount(
    val id: String,
    val name: String,
    val role: String,
    val mode: String,
    val channel: String,
    val shops: List<String>
)

data class ServerMetrics(
    val ramPct: Int?,
    val swapPct: Int?,
    val diskPct: Int?,
    val cpuTempC: Int?,
    val loadAvg: String
)

data class CalendarEvent(
    val title: String,
    val startMs: Long,
    val endMs: Long,
    val timeLabel: String,
    val location: String,
    val allDay: Boolean
)

enum class DataSource { NONE, POLARIS, OPEN_METEO, CACHE }

data class PanelAction(val id: String, val name: String, val icon: String)

data class Announcement(val id: String, val text: String, val audioUrl: String?)

data class VoiceResult(
    val heard: String,
    val reply: String,
    val audioUrl: String?,
    val handledBy: String,
    val totalMs: Int,
    val error: String?,
    val end: Boolean = false,
    val expectFollowup: Boolean = false,
    /** JSON array text of device actions from Polaris (timer_add, alarm_set, reminder, show, ...) */
    val actionsJson: String = "[]",
    /** Extra lines for the card (departure options, shopping list) */
    val card: String = "",
    /** reply text cleaned for speaking (Hbf -> main station, ...) */
    val speakText: String = "",
    val turnId: String = "",
    val labBrain: String = "",
    val labStt: String = "",
    val labFallback: Boolean = false,
    /** which answer of the running conversation this is (1 = first), and how many are possible; 0 = old server */
    val talkLevel: Int = 0,
    val talkMax: Int = 0
)

/** Answer of the server check for the wake word. [rest] = what was said after the name. */
data class WakeCheck(val wake: Boolean, val rest: String)

data class LabOption(
    val id: String,
    val label: String,
    val available: Boolean,
    val loaded: Boolean = true
)

data class LabChoice(
    val brain: String,
    val stt: String,
    val shadow: String,
    val saveAudio: Boolean,
    val sessionId: String,
    val sessionNote: String
)

data class LabModels(
    val brains: List<LabOption>,
    val stt: List<LabOption>,
    val choice: LabChoice,
    val testBrain: String,
    val testStt: String
)

data class WeatherData(
    val tempC: Double,
    val apparentTempC: Double?,
    val windKmh: Double?,
    val weatherCode: Int,
    val isDay: Boolean,
    val currentTimeIso: String,
    val highTodayC: Double?,
    val lowTodayC: Double?,
    val tomorrowCode: Int?,
    val tomorrowHighC: Double?,
    val tomorrowLowC: Double?,
    val sunriseTodayIso: String?,
    val sunsetTodayIso: String?,
    val sunriseTomorrowIso: String?,
    val hourlySlots: List<HourlySlot>,
    val nextPrecipChance: Int,
    val nextPrecipTimeLabel: String?,
    val nextPrecipIsSnow: Boolean,
    val nextPrecipIsNow: Boolean,
    val latitude: Double? = null,
    val longitude: Double? = null
)

data class HourlySlot(
    val timeLabel: String,
    val weatherCode: Int,
    val tempC: Double,
    val isDay: Boolean,
    val precipProb: Int,
    val isNow: Boolean
)

data class SmartDevice(
    val id: String,
    val name: String,
    val subtitle: String,
    val isOn: Boolean,
    val interactive: Boolean,
    val brightness: Int? = null,
    val colorTempK: Int? = null,
    val supportsDim: Boolean = false,
    val supportsColorTemp: Boolean = false
)

data class LampState(
    val id: String,
    val name: String,
    val online: Boolean,
    val isOn: Boolean,
    val brightness: Int?,
    val mode: String,
    val colorTempK: Int?,
    val hue: Int?,
    val sat: Int?,
    val minK: Int = 2500,
    val maxK: Int = 6500,
    val message: String = ""
)

data class LightWhitePreset(
    val key: String,
    val name: String,
    val k: Int
)

data class LightColorPreset(
    val key: String,
    val name: String,
    val hue: Int,
    val sat: Int
)

data class LightScene(
    val key: String,
    val name: String
)

data class LightFavourite(
    val slot: Int,
    val name: String,
    val brightness: Int?,
    val mode: String,
    val colorTempK: Int?,
    val hue: Int?,
    val sat: Int?
)

data class LightSleepTimer(
    val id: String,
    val endsAtSec: Long
)

data class LightsState(
    val allowed: Boolean = true,
    val lamps: List<LampState> = emptyList(),
    val whites: List<LightWhitePreset> = emptyList(),
    val colors: List<LightColorPreset> = emptyList(),
    val scenes: List<LightScene> = emptyList(),
    val favourites: List<LightFavourite> = emptyList(),
    val sleep: List<LightSleepTimer> = emptyList()
)

data class RoutineLamp(
    val id: String,
    val name: String
)

data class RoutineBackLamp(
    val mode: String,
    val brightness: Int? = null,
    val colorTempK: Int? = null,
    val hue: Int? = null,
    val sat: Int? = null
) {
    fun toJson(): JSONObject = JSONObject().apply {
        val m = when (mode) {
            "off", "before", "light" -> mode
            else -> "before"
        }
        put("mode", m)
        if (m == "light") {
            put("brightness", (brightness ?: 100).coerceIn(1, 100))
            if (hue != null && sat != null) {
                put("hue", hue.coerceIn(0, 360))
                put("sat", sat.coerceIn(0, 100))
            } else if (colorTempK != null) {
                put("color_temp_k", colorTempK)
            }
        }
    }
}

data class RoutineSettings(
    val leaveLamps: List<String> = emptyList(),
    val leaveDark: Boolean = true,
    val backScreen: String = "clock",
    val backLamps: Map<String, RoutineBackLamp> = emptyMap()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("leave", JSONObject().apply {
            val arr = JSONArray()
            leaveLamps.forEach { arr.put(it) }
            put("lamps", arr)
            put("dark", leaveDark)
        })
        put("back", JSONObject().apply {
            put("screen", if (backScreen == "slideshow") "slideshow" else "clock")
            val lampsObj = JSONObject()
            backLamps.forEach { (id, cfg) ->
                lampsObj.put(id, cfg.toJson())
            }
            put("lamps", lampsObj)
        })
    }
}

data class RoutinesState(
    val allowed: Boolean = true,
    val away: Boolean = false,
    val sinceSec: Long = 0L,
    val lamps: List<RoutineLamp> = emptyList(),
    val settings: RoutineSettings = RoutineSettings()
)

data class HomeBackResult(
    val ok: Boolean,
    val wasAway: Boolean = false,
    val ids: List<String> = emptyList(),
    val failed: String = "",
    val screen: String = "clock",
    val error: String? = null
)

data class ShoppingItem(
    val id: String,
    val name: String,
    val completed: Boolean = false,
    /** Shop this item belongs to, empty = any shop */
    val market: String = ""
)

data class ShopItem(
    val uid: String,
    val text: String,
    val why: String = "",
    /** Shop this item belongs to, empty = any shop */
    val market: String = ""
)

data class ShopTrip(
    val date: String,
    val hour: Int,
    val whenLabel: String,
    val markets: List<String>
)

data class ShopGroup(
    val market: String,
    val items: List<ShopItem>
)

data class ShopState(
    val user: String,
    val entity: String,
    val items: List<ShopItem>,
    val markets: List<String>,
    val trip: ShopTrip?,
    val groups: List<ShopGroup>,
    val warn: List<String>,
    /** Shops that have at least one item, in the order of "My shops" */
    val shops: List<String> = emptyList(),
    /** Every shop Polaris knows: the big German names and the ones added here or by voice */
    val known: List<String> = emptyList()
)

object PanelJsonParser {

    fun parsePolarisSummary(jsonStr: String, fetchedAtMs: Long = System.currentTimeMillis()): PanelSummary {
        val root = JSONObject(jsonStr)
        val city = root.optString("city", "").ifBlank { "Local" }
        val idleSeconds = root.optInt("idle_seconds", 120).coerceAtLeast(15)
        val frameUrl = root.optString("frame_url", "")
        val frameAlbum = root.optJSONObject("frame_album")
        val frameCount = if (frameAlbum != null && frameAlbum.has("count")) frameAlbum.optInt("count") else null

        val downList = mutableListOf<String>()
        val downArr = root.optJSONArray("down")
        if (downArr != null) {
            for (i in 0 until downArr.length()) {
                val item = downArr.optString(i, "")
                if (item.isNotBlank()) downList.add(item)
            }
        }

        val sensor = root.optJSONObject("sensor")
        val hubLux = if (sensor != null && sensor.has("lux") && !sensor.isNull("lux")) {
            sensor.optDouble("lux")
        } else null
        val hubLuxTs = sensor?.optLong("ts", 0L) ?: 0L

        val wxObj = root.optJSONObject("weather")
        val weather = if (wxObj != null) parseWeatherObject(wxObj) else null

        // Optional smart-home devices array if exposed by Polaris
        val devices = parseSmartDevices(root.optJSONArray("home_devices") ?: root.optJSONArray("devices"))

        val actions = mutableListOf<PanelAction>()
        val actArr = root.optJSONArray("actions")
        if (actArr != null) {
            for (i in 0 until actArr.length()) {
                val o = actArr.optJSONObject(i) ?: continue
                val id = o.optString("id", "")
                if (id.isNotBlank()) actions.add(PanelAction(id, o.optString("name", id), o.optString("icon", "")))
            }
        }
        val annObj = root.optJSONObject("announce")
        val announce = if (annObj != null && annObj.optString("id", "").isNotBlank()) {
            Announcement(
                annObj.optString("id"),
                annObj.optString("text", ""),
                if (annObj.isNull("audio_url")) null else annObj.optString("audio_url", "").ifBlank { null }
            )
        } else null

        val serverMetrics = parseServerMetrics(root.optJSONObject("server_metrics") ?: root.optJSONObject("metrics"))
        val todayEvents = parseCalendarEvents(root.optJSONArray("today_events"))
        val nextEvent = parseCalendarEvent(root.optJSONObject("next_event")) ?: todayEvents.firstOrNull()
        val shoppingArr = root.optJSONArray("shopping")
        val shoppingCount = when {
            root.has("shopping_count") && !root.isNull("shopping_count") -> root.optInt("shopping_count").coerceAtLeast(0)
            shoppingArr != null -> shoppingArr.length()
            else -> null
        }

        val account = parseAccount(root.optJSONObject("account"))
        val experimentOff = root.optBoolean("experiment_off", false)

        return PanelSummary(
            actions = actions,
            announce = announce,
            reloadToken = root.optString("reload_token", ""),
            latestVersion = root.optString("latest_version", ""),
            latestCode = root.optInt("latest_code", 0),
            latestNotes = root.optString("latest_notes", "").trim().take(140),
            updateChannel = root.optString("update_channel", "stable").ifBlank { "stable" },
            city = city,
            idleSeconds = idleSeconds,
            frameUrl = frameUrl,
            frameAlbumCount = frameCount,
            downServices = downList,
            hubLux = hubLux,
            hubLuxTs = hubLuxTs,
            weather = weather,
            smartDevices = devices,
            fetchedAtMs = fetchedAtMs,
            source = DataSource.POLARIS,
            serverMetrics = serverMetrics,
            nextEvent = nextEvent,
            todayEvents = todayEvents,
            shoppingCount = shoppingCount,
            account = account,
            experimentOff = experimentOff
        )
    }

    fun parseAccount(o: JSONObject?): PanelAccount? {
        if (o == null) return null
        val id = o.optString("id", "").trim()
        val name = o.optString("name", "").trim()
        if (id.isEmpty() && name.isEmpty()) return null
        val shops = mutableListOf<String>()
        val shopsArr = o.optJSONArray("shops")
        if (shopsArr != null) {
            for (i in 0 until shopsArr.length()) {
                val s = shopsArr.optString(i, "").trim()
                if (s.isNotBlank()) shops.add(s)
            }
        }
        return PanelAccount(
            id = id,
            name = name.ifBlank { id },
            role = o.optString("role", "").trim(),
            mode = o.optString("mode", "").trim().lowercase(),
            channel = o.optString("channel", "").trim().lowercase(),
            shops = shops
        )
    }

    fun parseShopState(o: JSONObject): ShopState {
        val items = mutableListOf<ShopItem>()
        val itemsArr = o.optJSONArray("items")
        if (itemsArr != null) {
            for (i in 0 until itemsArr.length()) {
                val it = itemsArr.optJSONObject(i) ?: continue
                val uid = it.optString("uid", "").trim()
                val text = it.optString("text", "").trim()
                if (text.isNotBlank()) {
                    items.add(ShopItem(uid = uid.ifBlank { text }, text = text, why = it.optString("why", "").trim(), market = it.optString("market", "").trim()))
                }
            }
        }

        val markets = mutableListOf<String>()
        val mArr = o.optJSONArray("markets")
        if (mArr != null) {
            for (i in 0 until mArr.length()) {
                val s = mArr.optString(i, "").trim()
                if (s.isNotBlank()) markets.add(s)
            }
        }

        val tripObj = o.optJSONObject("trip")
        val trip = if (tripObj != null) {
            val tMarkets = mutableListOf<String>()
            val tmArr = tripObj.optJSONArray("markets")
            if (tmArr != null) {
                for (i in 0 until tmArr.length()) {
                    val s = tmArr.optString(i, "").trim()
                    if (s.isNotBlank()) tMarkets.add(s)
                }
            }
            ShopTrip(
                date = tripObj.optString("date", "").trim(),
                hour = tripObj.optInt("hour", 0),
                whenLabel = tripObj.optString("when", "").trim(),
                markets = tMarkets
            )
        } else null

        val groups = mutableListOf<ShopGroup>()
        val gArr = o.optJSONArray("groups")
        if (gArr != null) {
            for (i in 0 until gArr.length()) {
                val go = gArr.optJSONObject(i) ?: continue
                val market = go.optString("market", "").trim()
                val gItems = mutableListOf<ShopItem>()
                val giArr = go.optJSONArray("items")
                if (giArr != null) {
                    for (j in 0 until giArr.length()) {
                        val io = giArr.optJSONObject(j) ?: continue
                        val uid = io.optString("uid", "").trim()
                        val text = io.optString("text", "").trim()
                        if (text.isNotBlank()) {
                            gItems.add(ShopItem(uid = uid.ifBlank { text }, text = text, why = io.optString("why", "").trim(), market = io.optString("market", "").trim()))
                        }
                    }
                }
                if (market.isNotBlank() || gItems.isNotEmpty()) {
                    groups.add(ShopGroup(market = market, items = gItems))
                }
            }
        }

        val warn = mutableListOf<String>()
        val wArr = o.optJSONArray("warn")
        if (wArr != null) {
            for (i in 0 until wArr.length()) {
                val s = wArr.optString(i, "").trim()
                if (s.isNotBlank()) warn.add(s)
            }
        }

        val shops = mutableListOf<String>()
        o.optJSONArray("shops")?.let { arr ->
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.optString("market", "")?.trim()?.takeIf { it.isNotBlank() }?.let { shops.add(it) }
        }

        val known = mutableListOf<String>()
        o.optJSONArray("known")?.let { arr ->
            for (i in 0 until arr.length()) arr.optString(i, "").trim().takeIf { it.isNotBlank() }?.let { known.add(it) }
        }

        return ShopState(
            shops = shops,
            known = known,
            user = o.optString("user", "").trim(),
            entity = o.optString("entity", "").trim(),
            items = items,
            markets = markets,
            trip = trip,
            groups = groups,
            warn = warn
        )
    }

    private fun parseServerMetrics(o: JSONObject?): ServerMetrics? {
        if (o == null) return null
        fun optIntOrNull(k: String): Int? = if (o.has(k) && !o.isNull(k)) o.optInt(k) else null
        val ram = optIntOrNull("ram_pct")
        val swap = optIntOrNull("swap_pct")
        val disk = optIntOrNull("disk_pct")
        val temp = optIntOrNull("cpu_temp_c")
        val load = o.optString("load", "").trim()
        if (ram == null && swap == null && disk == null && temp == null && load.isBlank()) return null
        return ServerMetrics(ram, swap, disk, temp, load)
    }

    private fun parseCalendarEvents(arr: JSONArray?): List<CalendarEvent> {
        if (arr == null || arr.length() == 0) return emptyList()
        val out = mutableListOf<CalendarEvent>()
        for (i in 0 until arr.length()) {
            val ev = parseCalendarEvent(arr.optJSONObject(i))
            if (ev != null) out.add(ev)
        }
        return out
    }

    private val eventTimeFmt = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    }

    private fun parseCalendarEvent(o: JSONObject?): CalendarEvent? {
        if (o == null) return null
        val title = o.optString("title", "").ifBlank { o.optString("summary", "") }.trim()
        if (title.isBlank()) return null
        val startMs = when {
            o.has("start_ms") && !o.isNull("start_ms") -> o.optLong("start_ms", 0L)
            o.has("start_ts") && !o.isNull("start_ts") -> o.optLong("start_ts", 0L) * 1000L
            else -> 0L
        }
        val endMs = when {
            o.has("end_ms") && !o.isNull("end_ms") -> o.optLong("end_ms", 0L)
            o.has("end_ts") && !o.isNull("end_ts") -> o.optLong("end_ts", 0L) * 1000L
            else -> 0L
        }
        val allDay = o.optBoolean("all_day", false)
        val location = o.optString("location", "").trim()
        val rawTime = o.optString("time", "").trim()
        val timeLabel = when {
            rawTime.isNotBlank() -> rawTime
            allDay -> "All day"
            startMs > 0L -> eventTimeFmt.get()?.format(Date(startMs)) ?: ""
            else -> ""
        }
        return CalendarEvent(
            title = title,
            startMs = startMs,
            endMs = endMs,
            timeLabel = timeLabel,
            location = location,
            allDay = allDay
        )
    }

    fun parseOpenMeteoWeather(jsonStr: String, cityName: String): PanelSummary {
        val wxObj = JSONObject(jsonStr)
        return PanelSummary(
            city = cityName.ifBlank { "Local" },
            weather = parseWeatherObject(wxObj),
            fetchedAtMs = System.currentTimeMillis(),
            source = DataSource.OPEN_METEO
        )
    }

    fun parseLightsState(root: JSONObject): LightsState {
        fun optNullableInt(o: JSONObject, key: String): Int? =
            if (o.has(key) && !o.isNull(key)) o.optInt(key) else null

        val allowed = root.optBoolean("allowed", true)

        val lamps = mutableListOf<LampState>()
        val lampsArr = root.optJSONArray("lamps")
        if (lampsArr != null) {
            for (i in 0 until lampsArr.length()) {
                val o = lampsArr.optJSONObject(i) ?: continue
                val id = o.optString("id", "").trim()
                if (id.isEmpty()) continue
                val minK = optNullableInt(o, "min_k") ?: 2500
                val maxK = (optNullableInt(o, "max_k") ?: 6500).coerceAtLeast(minK)
                val rawMode = o.optString("mode", "white").trim().lowercase()
                lamps.add(
                    LampState(
                        id = id,
                        name = o.optString("name", id).trim().ifBlank { id },
                        online = o.optBoolean("online", true),
                        isOn = o.optBoolean("on", false),
                        brightness = optNullableInt(o, "brightness")?.coerceIn(1, 100),
                        mode = if (rawMode == "color") "color" else "white",
                        colorTempK = optNullableInt(o, "color_temp_k"),
                        hue = optNullableInt(o, "hue")?.coerceIn(0, 360),
                        sat = optNullableInt(o, "sat")?.coerceIn(0, 100),
                        minK = minK,
                        maxK = maxK,
                        message = if (o.isNull("message")) "" else o.optString("message", "").trim()
                    )
                )
            }
        }

        val whites = mutableListOf<LightWhitePreset>()
        val wArr = root.optJSONArray("whites")
        if (wArr != null) {
            for (i in 0 until wArr.length()) {
                val o = wArr.optJSONObject(i) ?: continue
                val key = o.optString("key", "").trim()
                if (key.isEmpty()) continue
                whites.add(
                    LightWhitePreset(
                        key = key,
                        name = o.optString("name", key).trim().ifBlank { key },
                        k = o.optInt("k", 2700)
                    )
                )
            }
        }

        val colors = mutableListOf<LightColorPreset>()
        val cArr = root.optJSONArray("colors")
        if (cArr != null) {
            for (i in 0 until cArr.length()) {
                val o = cArr.optJSONObject(i) ?: continue
                val key = o.optString("key", "").trim()
                if (key.isEmpty()) continue
                colors.add(
                    LightColorPreset(
                        key = key,
                        name = o.optString("name", key).trim().ifBlank { key },
                        hue = o.optInt("hue", 0).coerceIn(0, 360),
                        sat = o.optInt("sat", 100).coerceIn(0, 100)
                    )
                )
            }
        }

        val scenes = mutableListOf<LightScene>()
        val sArr = root.optJSONArray("scenes")
        if (sArr != null) {
            for (i in 0 until sArr.length()) {
                val o = sArr.optJSONObject(i) ?: continue
                val key = o.optString("key", "").trim()
                if (key.isEmpty()) continue
                scenes.add(
                    LightScene(
                        key = key,
                        name = o.optString("name", key).trim().ifBlank { key }
                    )
                )
            }
        }

        val favourites = mutableListOf<LightFavourite>()
        val fArr = root.optJSONArray("favourites")
        if (fArr != null) {
            for (i in 0 until fArr.length()) {
                val o = fArr.optJSONObject(i) ?: continue
                val slot = o.optInt("slot", 0)
                if (slot !in 1..6) continue
                val rawMode = o.optString("mode", "white").trim().lowercase()
                favourites.add(
                    LightFavourite(
                        slot = slot,
                        name = if (o.isNull("name")) "" else o.optString("name", "").trim(),
                        brightness = optNullableInt(o, "brightness")?.coerceIn(1, 100),
                        mode = if (rawMode == "color") "color" else "white",
                        colorTempK = optNullableInt(o, "color_temp_k"),
                        hue = optNullableInt(o, "hue")?.coerceIn(0, 360),
                        sat = optNullableInt(o, "sat")?.coerceIn(0, 100)
                    )
                )
            }
        }

        val sleep = mutableListOf<LightSleepTimer>()
        val slArr = root.optJSONArray("sleep")
        if (slArr != null) {
            for (i in 0 until slArr.length()) {
                val o = slArr.optJSONObject(i) ?: continue
                val endsAt = if (o.has("ends_at") && !o.isNull("ends_at")) o.optLong("ends_at", 0L) else 0L
                if (endsAt <= 0L) continue
                sleep.add(
                    LightSleepTimer(
                        id = o.optString("id", "all").trim().ifBlank { "all" },
                        endsAtSec = endsAt
                    )
                )
            }
        }

        return LightsState(
            allowed = allowed,
            lamps = lamps,
            whites = whites,
            colors = colors,
            scenes = scenes,
            favourites = favourites,
            sleep = sleep
        )
    }

    fun parseRoutinesState(root: JSONObject): RoutinesState {
        fun optNullableInt(o: JSONObject, key: String): Int? =
            if (o.has(key) && !o.isNull(key)) o.optInt(key) else null

        val allowed = root.optBoolean("allowed", true)
        val away = root.optBoolean("away", false)
        val sinceSec = if (root.has("since") && !root.isNull("since")) root.optLong("since", 0L) else 0L

        val lamps = mutableListOf<RoutineLamp>()
        val lampsArr = root.optJSONArray("lamps")
        if (lampsArr != null) {
            for (i in 0 until lampsArr.length()) {
                val o = lampsArr.optJSONObject(i) ?: continue
                val id = o.optString("id", "").trim()
                if (id.isEmpty()) continue
                lamps.add(RoutineLamp(id = id, name = o.optString("name", id).trim().ifBlank { id }))
            }
        }

        val settingsObj = root.optJSONObject("settings") ?: JSONObject()
        val leaveObj = settingsObj.optJSONObject("leave") ?: JSONObject()
        val leaveLamps = mutableListOf<String>()
        val llArr = leaveObj.optJSONArray("lamps")
        if (llArr != null) {
            for (i in 0 until llArr.length()) {
                val id = llArr.optString(i, "").trim()
                if (id.isNotEmpty()) leaveLamps.add(id)
            }
        }
        val leaveDark = leaveObj.optBoolean("dark", true)

        val backObj = settingsObj.optJSONObject("back") ?: JSONObject()
        val backScreen = if (backObj.optString("screen", "clock").trim().lowercase() == "slideshow") {
            "slideshow"
        } else {
            "clock"
        }
        val backLamps = linkedMapOf<String, RoutineBackLamp>()
        val blObj = backObj.optJSONObject("lamps")
        if (blObj != null) {
            val keys = blObj.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val o = blObj.optJSONObject(id) ?: continue
                val mode = when (o.optString("mode", "before").trim().lowercase()) {
                    "off" -> "off"
                    "light" -> "light"
                    else -> "before"
                }
                backLamps[id] = RoutineBackLamp(
                    mode = mode,
                    brightness = optNullableInt(o, "brightness")?.coerceIn(1, 100),
                    colorTempK = optNullableInt(o, "color_temp_k"),
                    hue = optNullableInt(o, "hue")?.coerceIn(0, 360),
                    sat = optNullableInt(o, "sat")?.coerceIn(0, 100)
                )
            }
        }

        return RoutinesState(
            allowed = allowed,
            away = away,
            sinceSec = sinceSec,
            lamps = lamps,
            settings = RoutineSettings(
                leaveLamps = leaveLamps,
                leaveDark = leaveDark,
                backScreen = backScreen,
                backLamps = backLamps
            )
        )
    }

    fun parseHomeBackResult(root: JSONObject, ok: Boolean, error: String? = null): HomeBackResult {
        val ids = mutableListOf<String>()
        val arr = root.optJSONArray("ids")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "").trim()
                if (s.isNotEmpty()) ids.add(s)
            }
        }
        val screen = if (root.optString("screen", "clock").trim().lowercase() == "slideshow") {
            "slideshow"
        } else {
            "clock"
        }
        return HomeBackResult(
            ok = ok,
            wasAway = root.optBoolean("was_away", false),
            ids = ids,
            failed = if (root.isNull("failed")) "" else root.optString("failed", "").trim(),
            screen = screen,
            error = error
        )
    }

    private fun parseSmartDevices(arr: JSONArray?): List<SmartDevice> {
        if (arr == null || arr.length() == 0) {
            return emptyList()
        }
        val out = mutableListOf<SmartDevice>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val brightness = if (o.has("brightness") && !o.isNull("brightness")) {
                o.optInt("brightness").coerceIn(0, 100)
            } else null
            val colorTempK = if (o.has("color_temp_k") && !o.isNull("color_temp_k")) {
                o.optInt("color_temp_k")
            } else null
            val supportsDim = o.optBoolean("supports_dim", brightness != null)
            val supportsColorTemp = o.optBoolean("supports_color_temp", colorTempK != null)
            out.add(
                SmartDevice(
                    id = o.optString("id", "dev_$i"),
                    name = o.optString("name", "Device ${i + 1}"),
                    subtitle = o.optString("subtitle", if (o.optBoolean("on", false)) "On" else "Off"),
                    isOn = o.optBoolean("on", false),
                    interactive = o.optBoolean("interactive", true),
                    brightness = brightness,
                    colorTempK = colorTempK,
                    supportsDim = supportsDim,
                    supportsColorTemp = supportsColorTemp
                )
            )
        }
        return out
    }

    fun parseWeatherObject(w: JSONObject): WeatherData? {
        val cu = w.optJSONObject("current") ?: return null
        val curTemp = cu.optDouble("temperature_2m", Double.NaN)
        if (curTemp.isNaN()) return null

        val apparent = if (cu.has("apparent_temperature") && !cu.isNull("apparent_temperature")) {
            cu.optDouble("apparent_temperature")
        } else null
        val wind = if (cu.has("wind_speed_10m") && !cu.isNull("wind_speed_10m")) {
            cu.optDouble("wind_speed_10m")
        } else null
        val curCode = cu.optInt("weather_code", 0)
        val curDay = cu.optInt("is_day", 1) != 0
        val curTime = cu.optString("time", "")

        val daily = w.optJSONObject("daily")
        val maxArr = daily?.optJSONArray("temperature_2m_max")
        val minArr = daily?.optJSONArray("temperature_2m_min")
        val dCodeArr = daily?.optJSONArray("weather_code")
        val sunriseArr = daily?.optJSONArray("sunrise")
        val sunsetArr = daily?.optJSONArray("sunset")

        val highToday = if (maxArr != null && maxArr.length() > 0) maxArr.optDouble(0) else null
        val lowToday = if (minArr != null && minArr.length() > 0) minArr.optDouble(0) else null
        val tmrwCode = if (dCodeArr != null && dCodeArr.length() > 1) dCodeArr.optInt(1) else null
        val tmrwHigh = if (maxArr != null && maxArr.length() > 1) maxArr.optDouble(1) else null
        val tmrwLow = if (minArr != null && minArr.length() > 1) minArr.optDouble(1) else null

        val srToday = if (sunriseArr != null && sunriseArr.length() > 0) sunriseArr.optString(0) else null
        val ssToday = if (sunsetArr != null && sunsetArr.length() > 0) sunsetArr.optString(0) else null
        val srTmrw = if (sunriseArr != null && sunriseArr.length() > 1) sunriseArr.optString(1) else null

        val hourly = w.optJSONObject("hourly")
        val times = hourly?.optJSONArray("time")
        val hTemps = hourly?.optJSONArray("temperature_2m")
        val hCodes = hourly?.optJSONArray("weather_code")
        val hDays = hourly?.optJSONArray("is_day")
        val hPrecips = hourly?.optJSONArray("precipitation_probability")

        var idx = -1
        val prefix = if (curTime.length >= 13) curTime.substring(0, 13) else ""
        if (times != null) {
            for (i in 0 until times.length()) {
                val t = times.optString(i, "")
                if (prefix.isNotEmpty() && t.startsWith(prefix)) {
                    idx = i
                    break
                }
            }
            if (idx < 0 && times.length() > 0) idx = 0
        }

        val slots = mutableListOf<HourlySlot>()
        var bestPrecip = 0
        var bestPrecipIdx = -1
        var bestPrecipSnow = false

        if (idx >= 0 && times != null && hTemps != null && hCodes != null) {
            for (k in 0 until 6) {
                val j = idx + k * 2
                if (j >= times.length()) break
                val rawTime = times.optString(j, "")
                val label = if (k == 0) "Now" else if (rawTime.length >= 16) rawTime.substring(11, 16) else rawTime
                val slotCode = if (k == 0) curCode else hCodes.optInt(j, 0)
                val slotTemp = if (k == 0) curTemp else hTemps.optDouble(j, curTemp)
                val slotDay = if (k == 0) curDay else (hDays?.optInt(j, 1) ?: 1) != 0
                val slotPrecip = hPrecips?.optInt(j, 0) ?: 0
                slots.add(HourlySlot(label, slotCode, slotTemp, slotDay, slotPrecip.coerceIn(0, 100), k == 0))
            }

            val limit = minOf(times.length(), idx + 11)
            for (m in idx until limit) {
                val p = hPrecips?.optInt(m, 0) ?: 0
                if (p > bestPrecip) {
                    bestPrecip = p
                    bestPrecipIdx = m
                    val hc = hCodes.optInt(m, 0)
                    bestPrecipSnow = hc in 71..77 || hc == 85 || hc == 86
                }
            }
        }

        val precipTimeLabel = if (bestPrecipIdx >= 0 && times != null) {
            val raw = times.optString(bestPrecipIdx, "")
            if (raw.length >= 16) raw.substring(11, 16) else raw
        } else null

        return WeatherData(
            tempC = curTemp,
            apparentTempC = apparent,
            windKmh = wind,
            weatherCode = curCode,
            isDay = curDay,
            currentTimeIso = curTime,
            highTodayC = highToday,
            lowTodayC = lowToday,
            tomorrowCode = tmrwCode,
            tomorrowHighC = tmrwHigh,
            tomorrowLowC = tmrwLow,
            sunriseTodayIso = srToday,
            sunsetTodayIso = ssToday,
            sunriseTomorrowIso = srTmrw,
            hourlySlots = slots,
            nextPrecipChance = bestPrecip,
            nextPrecipTimeLabel = precipTimeLabel,
            nextPrecipIsSnow = bestPrecipSnow,
            nextPrecipIsNow = bestPrecipIdx == idx,
            latitude = w.optDouble("latitude", Double.NaN).takeIf { !it.isNaN() },
            longitude = w.optDouble("longitude", Double.NaN).takeIf { !it.isNaN() }
        )
    }

    fun conditionLabel(code: Int): String = when {
        code == 0 -> "Clear"
        code == 1 -> "Mostly clear"
        code == 2 -> "Partly cloudy"
        code == 3 -> "Overcast"
        code == 45 || code == 48 -> "Fog"
        code in 51..57 -> "Drizzle"
        code in 61..67 -> "Rain"
        code in 71..77 -> "Snow"
        code in 80..82 -> "Showers"
        code == 85 || code == 86 -> "Snow showers"
        code >= 95 -> "Thunderstorm"
        else -> ""
    }
}
