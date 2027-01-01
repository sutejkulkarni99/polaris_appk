package com.quietpanel.app.data

import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.SigningInfo
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.net.UnknownServiceException
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class PanelRepository(context: Context, private val prefs: PanelPrefs) {

    data class ConnectionSnapshot(
        val serverUrl: String,
        val deviceId: String,
        val lat: String = "",
        val lon: String = "",
        val useLocation: Boolean = true
    )

    private val appContext = context.applicationContext
    private val tokenInterceptor = Interceptor { chain ->
        val req = chain.request()
        val token = prefs.panelToken
        val reqHost = req.url.host.lowercase()
        val allowedHosts = prefs.candidateUrls()
            .mapNotNull { normalizeUrl(it).toHttpUrlOrNull()?.host?.lowercase() }
            .toSet()
        val isPolarisHost = reqHost in allowedHosts
        val finalReq = if (token.isNotBlank() && isPolarisHost) {
            req.newBuilder().header("X-Panel-Token", token).build()
        } else {
            req
        }
        val resp = chain.proceed(finalReq)
        val isPairCall = req.url.encodedPath.endsWith("/api/panel/pair")
        if (token.isNotBlank() && isPolarisHost && !isPairCall) {
            // 403 for a lamp or a routine only means "not from here", the link of the panel is fine
            val onlyLamps = req.url.encodedPath.startsWith("/api/panel/home/") || req.url.encodedPath == "/api/panel/routines"
            if (resp.code == 401 || (resp.code == 403 && !onlyLamps)) {
                prefs.needsRelink = true
            } else if (resp.isSuccessful && prefs.needsRelink) {
                prefs.needsRelink = false
            }
        }
        resp
    }
    /** lamps that this panel reaches itself, see LampWifi */
    val lampWifi = LampWifi(appContext, prefs)
    private val lampInterceptor = Interceptor { chain ->
        val req = chain.request()
        val path = req.url.encodedPath
        if (path !in LAMP_PATHS && !path.startsWith("/api/panel/home/")) return@Interceptor chain.proceed(req)
        val resp = chain.proceed(req.newBuilder().header("X-Lamps", lampWifi.header()).build())
        resp.header("X-Lamp-List")?.let { lampWifi.learn(it) }
        val orders = resp.header("X-Lamp-Do") ?: return@Interceptor resp
        if (lampWifi.run(orders) || !path.startsWith("/api/panel/home/")) return@Interceptor resp
        resp.close()
        resp.newBuilder().code(409).message("Conflict")
            .body("{\"ok\":false,\"error\":\"The lamp did not answer\"}".toResponseBody("application/json".toMediaType())).build()
    }
    private val client = PolarisTls.createHttpClient(appContext).newBuilder()
        .addInterceptor(tokenInterceptor)
        .addInterceptor(lampInterceptor)
        .build()
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val lightsExecutor = Executors.newSingleThreadExecutor()
    private val voiceExecutor = Executors.newSingleThreadExecutor()
    private val wakeExecutor = Executors.newSingleThreadExecutor()
    private val transitExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val throttleLock = Any()
    private val lastThrottleSendMs = mutableMapOf<String, Long>()
    private val pendingThrottleRequests = mutableMapOf<String, Pair<JSONObject, (Boolean, String?) -> Unit>>()
    private val throttleArmedKeys = mutableSetOf<String>()
    private val throttleRunnables = mutableMapOf<String, Runnable>()
    private val slowClient = client.newBuilder().readTimeout(90, TimeUnit.SECONDS).writeTimeout(30, TimeUnit.SECONDS).build()
    /** the wake word check must be quick or not at all */
    private val wakeClient = client.newBuilder().callTimeout(3, TimeUnit.SECONDS).build()
    private val failoverClient = client.newBuilder().connectTimeout(5, TimeUnit.SECONDS).build()
    private val geoClient = client.newBuilder().callTimeout(4, TimeUnit.SECONDS).readTimeout(4, TimeUnit.SECONDS).build()
    @Volatile
    var lastShopState: ShopState? = null
        private set
    @Volatile
    private var lastShopFetchMs: Long = 0L
    private val cacheDir: File = context.cacheDir
    val appVersion: String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
    } catch (_: Exception) { "" }
    val appVersionCode: Long = try {
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
    } catch (_: Exception) { 0L }

    /** speech models from Polaris, and everything the panel did by itself and still has to report */
    val packages = PackageStore(context.applicationContext, prefs, slowClient) { normalizeUrl(prefs.serverUrl) }
    val outbox = OutBox(context.applicationContext, prefs, client) { normalizeUrl(prefs.serverUrl) }

    init { prefs.appBuild = appVersionCode.toInt() }

    private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")

    /** device_id + rounded location (if allowed) as query string for the summary. */
    private fun summaryQuery(): String {
        val sb = StringBuilder("?device_id=").append(enc(prefs.deviceId))
        if (prefs.useLocation && prefs.lastLat.isNotBlank() && prefs.lastLon.isNotBlank()) {
            sb.append("&lat=").append(prefs.lastLat).append("&lon=").append(prefs.lastLon)
        }
        return sb.toString()
    }

    data class FetchOutcome(
        val summary: PanelSummary?,
        val errorMessage: String?,
        val latencyMs: Long = 0L
    )

    fun fetchSummaryAsync(callback: (FetchOutcome) -> Unit) {
        ioExecutor.execute {
            val candidates = prefs.candidateUrls().map { normalizeUrl(it) }.filter { it.isNotEmpty() }.distinct()
            if (candidates.isNotEmpty()) {
                val start = System.currentTimeMillis()
                val primaryUrl = normalizeUrl(prefs.serverUrl)
                var lastErr = "Polaris unreachable"
                var httpFailed = false
                for ((idx, baseUrl) in candidates.withIndex()) {
                    try {
                        val httpClient = if (idx == 0) client else failoverClient
                        val req = Request.Builder()
                            .url("$baseUrl/api/panel/summary" + summaryQuery())
                            .header("Cache-Control", "no-store")
                            .build()
                        httpClient.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) {
                                lastErr = "HTTP ${resp.code}"
                                httpFailed = true
                                return@use
                            }
                            val body = resp.body?.string().orEmpty()
                            var parsed = PanelJsonParser.parsePolarisSummary(body)
                            val pLat = if (prefs.useLocation) prefs.lastLat.toDoubleOrNull() else null
                            val pLon = if (prefs.useLocation) prefs.lastLon.toDoubleOrNull() else null
                            if (pLat != null && pLon != null) {
                                val wxLat = parsed.weather?.latitude
                                val wxLon = parsed.weather?.longitude
                                val wxMismatch = wxLat == null || wxLon == null ||
                                    com.quietpanel.app.voice.LocationHelper.distanceMeters(pLat, pLon, wxLat, wxLon) > 3000.0
                                val cityStuck = parsed.city.equals("Local", true) ||
                                    (parsed.city.equals("Munich", true) &&
                                        com.quietpanel.app.voice.LocationHelper.distanceMeters(pLat, pLon, 48.137, 11.575) > 3000.0)
                                if (wxMismatch || cityStuck) {
                                    val localCity = resolveLocalitySync(pLat, pLon)
                                    val localWx = if (wxMismatch) fetchOpenMeteoCoordsSync(pLat, pLon) else null
                                    parsed = parsed.copy(
                                        city = localCity.ifBlank { parsed.city },
                                        weather = localWx ?: parsed.weather
                                    )
                                }
                            }
                            prefs.lastGoodUrl = baseUrl
                            if (baseUrl != primaryUrl) {
                                prefs.serverUrl = baseUrl
                                CrashReporter.report("url_failover", "url failover → $baseUrl", this)
                            }
                            prefs.cachedPolarisJson = body
                            prefs.cachedPolarisTs = System.currentTimeMillis()
                            prefs.experimentOff = parsed.experimentOff
                            val acctJson = try { JSONObject(body).optJSONObject("account") } catch (_: Exception) { null }
                            if (acctJson != null) {
                                prefs.accountUserJson = acctJson.toString()
                            } else if (prefs.panelToken.isBlank()) {
                                prefs.accountUserJson = ""
                            }
                            callback(FetchOutcome(parsed, null, System.currentTimeMillis() - start))
                            return@execute
                        }
                        if (httpFailed) break
                    } catch (e: IOException) {
                        lastErr = e.message ?: e.javaClass.simpleName
                        continue
                    } catch (e: Exception) {
                        lastErr = e.message ?: "Polaris unreachable"
                        break
                    }
                }
                // Fall through to Open-Meteo or cache if Polaris over Tailscale is unreachable
                if (prefs.fallbackOpenMeteo) {
                    val meteo = fetchOpenMeteoSync()
                    if (meteo != null) {
                        callback(FetchOutcome(meteo, "Polaris offline · using Open-Meteo ($lastErr)"))
                        return@execute
                    }
                }
                val cached = loadCachedPolaris()
                callback(FetchOutcome(cached, "Offline · $lastErr"))
                return@execute
            }

            // Standalone mode (no Polaris URL configured)
            val meteo = fetchOpenMeteoSync()
            if (meteo != null) {
                callback(FetchOutcome(meteo, null))
            } else {
                callback(FetchOutcome(loadCachedPolaris(), "Offline · tap to retry"))
            }
        }
    }

    fun testConnectionAsync(rawUrl: String, callback: (Boolean, String) -> Unit) {
        ioExecutor.execute {
            val url = normalizeUrl(rawUrl)
            if (url.isEmpty()) {
                callback(false, "Enter a Polaris URL first")
                return@execute
            }
            val start = System.currentTimeMillis()
            try {
                val req = Request.Builder()
                    .url("$url/api/panel/summary")
                    .header("Cache-Control", "no-store")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        callback(false, "Server returned HTTP ${resp.code}")
                        return@execute
                    }
                    val body = resp.body?.string().orEmpty()
                    val parsed = PanelJsonParser.parsePolarisSummary(body)
                    val ms = System.currentTimeMillis() - start
                    callback(true, "Connected in ${ms}ms · ${parsed.city}")
                }
            } catch (e: UnknownServiceException) {
                val msg = e.message.orEmpty()
                if (msg.contains("CLEARTEXT", ignoreCase = true)) {
                    callback(false, "This address needs HTTPS or a Tailscale address")
                } else {
                    callback(false, "Failed: ${e.javaClass.simpleName} · ${msg.ifBlank { "check Tailscale" }}")
                }
            } catch (e: Exception) {
                callback(false, "Failed: ${e.javaClass.simpleName} · ${e.message ?: "check Tailscale"}")
            }
        }
    }

    fun postTelemetryAsync(
        lux: Double?,
        batteryPct: Int,
        batteryTempC: Float,
        isCharging: Boolean,
        extra: JSONObject? = null
    ) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (!prefs.telemetryEnabled || baseUrl.isEmpty()) return
        ioExecutor.execute {
            try {
                val json = JSONObject().apply {
                    put("device_id", prefs.deviceId)
                    put("app_version", appVersion)
                    if (prefs.useLocation && prefs.lastLat.isNotBlank()) {
                        put("lat", prefs.lastLat.toDoubleOrNull() ?: 0.0)
                        put("lon", prefs.lastLon.toDoubleOrNull() ?: 0.0)
                    }
                    if (lux != null) put("lux", lux)
                    put("battery_pct", batteryPct)
                    put("battery_temp_c", batteryTempC.toDouble())
                    put("charging", isCharging)
                    put("ts", System.currentTimeMillis() / 1000L)
                    if (extra != null) {
                        val keys = extra.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            put(k, extra.opt(k))
                        }
                    }
                }
                val body = json.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder()
                    .url("$baseUrl/api/panel/telemetry")
                    .post(body)
                    .build()
                client.newCall(req).execute().close()
            } catch (_: Exception) {
                // Hub may not implement telemetry endpoint yet; fail silently
            }
        }
    }

    fun toggleSmartDeviceAsync(device: SmartDevice, callback: (Boolean, String?) -> Unit) {
        setSmartDeviceAsync(device, on = !device.isOn, callback = callback)
    }

    private fun parseErrorText(body: String, code: Int): String {
        return try {
            JSONObject(body).optString("error", "").trim().ifBlank { "HTTP $code" }
        } catch (_: Exception) {
            "HTTP $code"
        }
    }

    fun setSmartDeviceAsync(
        device: SmartDevice,
        on: Boolean? = null,
        brightness: Int? = null,
        preset: String? = null,
        callback: (Boolean, String?) -> Unit
    ) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty() || !device.interactive) {
            callback(false, "Connect Polaris with smart-home endpoints to control bulbs")
            return
        }
        lightsExecutor.execute {
            try {
                val json = JSONObject().apply {
                    put("id", device.id)
                    if (on != null) put("on", on)
                    if (brightness != null) put("brightness", brightness.coerceIn(1, 100))
                    if (!preset.isNullOrBlank()) put("preset", preset)
                }.toString().toRequestBody("application/json; charset=utf-8".toMediaType())

                val req = Request.Builder()
                    .url("$baseUrl/api/panel/home/set")
                    .post(json)
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        callback(true, null)
                        return@execute
                    }
                    val respText = resp.body?.string().orEmpty()
                    if ((resp.code == 404 || resp.code == 405) && on != null) {
                        val fbPayload = JSONObject().apply {
                            put("id", device.id)
                            put("on", on)
                        }.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                        val fbReq = Request.Builder()
                            .url("$baseUrl/api/panel/home/toggle")
                            .post(fbPayload)
                            .build()
                        client.newCall(fbReq).execute().use { fbResp ->
                            if (fbResp.isSuccessful) callback(true, null)
                            else callback(false, parseErrorText(fbResp.body?.string().orEmpty(), fbResp.code))
                        }
                        return@execute
                    }
                    callback(false, parseErrorText(respText, resp.code))
                }
            } catch (e: Exception) {
                val b = JSONObject().put("id", device.id)
                if (on != null) b.put("on", on)
                if (brightness != null) b.put("brightness", brightness)
                if (preset.isNullOrBlank() && lampWifi.direct(b)) callback(true, null) else callback(false, e.message ?: "Smart-home update failed")
            }
        }
    }

    fun fetchLightsAsync(callback: (LightsState?, String?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty()) {
            callback(null, "Polaris not configured")
            return
        }
        lightsExecutor.execute {
            try {
                val req = Request.Builder()
                    .url("$baseUrl/api/panel/home/lights")
                    .header("Cache-Control", "no-store")
                    .build()
                client.newCall(req).execute().use { resp ->
                    val txt = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        callback(null, parseErrorText(txt, resp.code))
                        return@execute
                    }
                    val state = PanelJsonParser.parseLightsState(JSONObject(txt))
                    callback(state, null)
                }
            } catch (e: Exception) {
                callback(null, e.message ?: "Failed to load lights")
            }
        }
    }

    fun setLightAsync(body: JSONObject, callback: (Boolean, String?) -> Unit) {
        postLightJsonAsync("/api/panel/home/set", body, callback)
    }

    fun setLightThrottledAsync(
        throttleKey: String,
        body: JSONObject,
        isFinal: Boolean,
        callback: (Boolean, String?) -> Unit
    ) {
        val copy = JSONObject(body.toString())
        val sendNow: Pair<JSONObject, (Boolean, String?) -> Unit>?
        synchronized(throttleLock) {
            if (isFinal) {
                throttleRunnables.remove(throttleKey)?.let { mainHandler.removeCallbacks(it) }
                throttleArmedKeys.remove(throttleKey)
                pendingThrottleRequests.remove(throttleKey)
                lastThrottleSendMs[throttleKey] = SystemClock.elapsedRealtime()
                sendNow = copy to callback
            } else {
                pendingThrottleRequests[throttleKey] = copy to callback
                val now = SystemClock.elapsedRealtime()
                val last = lastThrottleSendMs[throttleKey] ?: 0L
                val elapsed = now - last
                if (elapsed >= 250L && throttleKey !in throttleArmedKeys) {
                    lastThrottleSendMs[throttleKey] = now
                    sendNow = pendingThrottleRequests.remove(throttleKey)
                } else {
                    sendNow = null
                    if (throttleKey !in throttleArmedKeys) {
                        throttleArmedKeys.add(throttleKey)
                        val delay = (250L - elapsed).coerceIn(1L, 250L)
                        val task = Runnable {
                            val next: Pair<JSONObject, (Boolean, String?) -> Unit>?
                            synchronized(throttleLock) {
                                throttleArmedKeys.remove(throttleKey)
                                throttleRunnables.remove(throttleKey)
                                next = pendingThrottleRequests.remove(throttleKey)
                                if (next != null) {
                                    lastThrottleSendMs[throttleKey] = SystemClock.elapsedRealtime()
                                }
                            }
                            if (next != null) {
                                setLightAsync(next.first, next.second)
                            }
                        }
                        throttleRunnables[throttleKey] = task
                        mainHandler.postDelayed(task, delay)
                    }
                }
            }
        }
        if (sendNow != null) {
            setLightAsync(sendNow.first, sendNow.second)
        }
    }

    fun lightSceneAsync(key: String, id: String = "all", callback: (Boolean, String?) -> Unit) {
        val body = JSONObject().put("key", key).put("id", id)
        postLightJsonAsync("/api/panel/home/scene", body, callback)
    }

    fun lightFavouriteAsync(
        action: String,
        slot: Int,
        name: String? = null,
        callback: (Boolean, String?) -> Unit
    ) {
        val body = JSONObject()
            .put("action", action)
            .put("slot", slot)
        if (action == "save") {
            body.put("name", (name ?: "").trim().take(20))
        }
        postLightJsonAsync("/api/panel/home/favourite", body, callback)
    }

    fun lightSleepAsync(id: String = "all", minutes: Int, callback: (Boolean, String?) -> Unit) {
        val body = JSONObject()
            .put("id", id)
            .put("minutes", minutes.coerceIn(0, 180))
        postLightJsonAsync("/api/panel/home/sleep", body, callback)
    }

    fun cachedRoutines(): RoutinesState? {
        val raw = prefs.cachedRoutinesJson
        if (raw.isBlank()) return null
        return try {
            PanelJsonParser.parseRoutinesState(JSONObject(raw))
        } catch (_: Exception) {
            null
        }
    }

    fun fetchRoutinesAsync(callback: (RoutinesState?, String?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty()) {
            callback(null, "Polaris not configured")
            return
        }
        lightsExecutor.execute {
            try {
                val req = Request.Builder()
                    .url("$baseUrl/api/panel/routines")
                    .header("Cache-Control", "no-store")
                    .build()
                client.newCall(req).execute().use { resp ->
                    val txt = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        callback(null, parseErrorText(txt, resp.code))
                        return@execute
                    }
                    val obj = JSONObject(txt)
                    val state = PanelJsonParser.parseRoutinesState(obj)
                    prefs.cachedRoutinesJson = obj.toString()
                    callback(state, null)
                }
            } catch (e: Exception) {
                callback(null, e.message ?: "Failed to load routines")
            }
        }
    }

    fun saveRoutinesAsync(settings: RoutineSettings, callback: (RoutinesState?, String?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty()) {
            callback(null, "Polaris not configured")
            return
        }
        val payload = JSONObject().put("settings", settings.toJson()).toString()
        lightsExecutor.execute {
            try {
                val reqBody = payload.toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder()
                    .url("$baseUrl/api/panel/routines")
                    .put(reqBody)
                    .build()
                client.newCall(req).execute().use { resp ->
                    val txt = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        callback(null, parseErrorText(txt, resp.code))
                        return@execute
                    }
                    val obj = JSONObject(txt)
                    val state = PanelJsonParser.parseRoutinesState(obj)
                    prefs.cachedRoutinesJson = obj.toString()
                    callback(state, null)
                }
            } catch (e: Exception) {
                callback(null, e.message ?: "Failed to save routines")
            }
        }
    }

    fun homeBackAsync(callback: (HomeBackResult) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty()) {
            callback(HomeBackResult(ok = false, error = "Polaris not configured"))
            return
        }
        lightsExecutor.execute {
            try {
                val reqBody = "{}".toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder()
                    .url("$baseUrl/api/panel/home/back")
                    .post(reqBody)
                    .build()
                client.newCall(req).execute().use { resp ->
                    val txt = resp.body?.string().orEmpty()
                    val obj = try { JSONObject(txt) } catch (_: Exception) { JSONObject() }
                    if (!resp.isSuccessful) {
                        callback(PanelJsonParser.parseHomeBackResult(obj, ok = false, error = parseErrorText(txt, resp.code)))
                        return@execute
                    }
                    callback(PanelJsonParser.parseHomeBackResult(obj, ok = obj.optBoolean("ok", true)))
                }
            } catch (e: Exception) {
                callback(HomeBackResult(ok = false, error = e.message ?: "Request failed"))
            }
        }
    }

    private fun postLightJsonAsync(path: String, body: JSONObject, callback: (Boolean, String?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty()) {
            callback(false, "Polaris not configured")
            return
        }
        val payload = body.toString()
        lightsExecutor.execute {
            try {
                val reqBody = payload.toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder()
                    .url("$baseUrl$path")
                    .post(reqBody)
                    .build()
                client.newCall(req).execute().use { resp ->
                    val txt = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        callback(true, null)
                    } else {
                        callback(false, parseErrorText(txt, resp.code))
                    }
                }
            } catch (e: Exception) {
                // Polaris away, lamps here: simple changes still work
                if (path == "/api/panel/home/set" && lampWifi.direct(body)) callback(true, null) else callback(false, e.message ?: "Request failed")
            }
        }
    }

    fun fetchShoppingAsync(callback: (List<ShoppingItem>?, String?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty()) {
            callback(null, "Polaris not configured")
            return
        }
        ioExecutor.execute {
            try {
                val req = Request.Builder()
                    .url("$baseUrl/api/panel/shopping?device_id=" + enc(prefs.deviceId))
                    .header("Cache-Control", "no-store")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.code == 200) {
                        val body = resp.body?.string().orEmpty()
                        val arr = JSONObject(body).optJSONArray("items")
                        val out = mutableListOf<ShoppingItem>()
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val el = arr.opt(i)
                                if (el is JSONObject) {
                                    val name = el.optString("name", "").ifBlank { el.optString("summary", "") }.trim()
                                    if (name.isNotBlank()) {
                                        val id = el.optString("id", "").ifBlank { name }
                                        out.add(ShoppingItem(id, name, el.optBoolean("completed", false)))
                                    }
                                } else {
                                    val s = arr.optString(i, "").trim()
                                    if (s.isNotBlank()) out.add(ShoppingItem(s, s, false))
                                }
                            }
                        }
                        callback(out, null)
                        return@execute
                    }
                    if (resp.code == 404) {
                        val fbUrl = "$baseUrl/api/panel/voice/text?speak=0&q=" +
                            enc("what is on my shopping list") + "&device_id=" + enc(prefs.deviceId)
                        slowClient.newCall(Request.Builder().url(fbUrl).build()).execute().use { fbResp ->
                            if (!fbResp.isSuccessful) {
                                callback(null, "HTTP ${fbResp.code}")
                                return@execute
                            }
                            val card = try {
                                JSONObject(fbResp.body?.string().orEmpty()).optString("card", "")
                            } catch (_: Exception) { "" }
                            val out = card.split('\n').mapNotNull { raw ->
                                val clean = raw.trim().removePrefix("• ").removePrefix("- ").trim()
                                if (clean.isBlank()) null else ShoppingItem(clean, clean, false)
                            }
                            callback(out, null)
                        }
                        return@execute
                    }
                    callback(null, "HTTP ${resp.code}")
                }
            } catch (e: Exception) {
                callback(null, e.message ?: "Shopping list unavailable")
            }
        }
    }

    fun mutateShoppingAsync(action: String, itemName: String, callback: (Boolean, String?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        val clean = itemName.trim()
        if (baseUrl.isEmpty() || clean.isBlank()) {
            callback(false, "Polaris not configured")
            return
        }
        ioExecutor.execute {
            try {
                val payload = JSONObject().apply {
                    put("action", action)
                    put("item", clean)
                }.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder()
                    .url("$baseUrl/api/panel/shopping?device_id=" + enc(prefs.deviceId))
                    .post(payload)
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        callback(true, null)
                        return@execute
                    }
                    if (resp.code == 404) {
                        val q = if (action == "add") "add $clean to my shopping list" else "remove $clean from my shopping list"
                        val fbUrl = "$baseUrl/api/panel/voice/text?speak=0&q=" +
                            enc(q) + "&device_id=" + enc(prefs.deviceId)
                        slowClient.newCall(Request.Builder().url(fbUrl).build()).execute().use { fbResp ->
                            callback(fbResp.isSuccessful, if (fbResp.isSuccessful) null else "HTTP ${fbResp.code}")
                        }
                        return@execute
                    }
                    callback(false, "HTTP ${resp.code}")
                }
            } catch (e: Exception) {
                callback(false, e.message ?: "Shopping update failed")
            }
        }
    }

    fun enqueueOfflineShopping(action: String, itemName: String) {
        val clean = itemName.trim()
        if (clean.isBlank()) return
        try {
            val arr = try { JSONArray(prefs.offlineShoppingQueueJson) } catch (_: Exception) { JSONArray() }
            arr.put(JSONObject().put("action", action).put("item", clean).put("ts", System.currentTimeMillis()))
            prefs.offlineShoppingQueueJson = arr.toString()
        } catch (_: Exception) {}
    }

    fun flushOfflineShoppingQueueAsync(callback: (Int) -> Unit = {}) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        val raw = prefs.offlineShoppingQueueJson
        if (baseUrl.isEmpty() || raw == "[]" || raw.isBlank()) return
        ioExecutor.execute {
            val arr = try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
            if (arr.length() == 0) return@execute
            val remaining = JSONArray()
            var flushed = 0
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val act = o.optString("action", "")
                val item = o.optString("item", "").trim()
                if (act.isBlank() || item.isBlank()) continue
                try {
                    val payload = JSONObject().put("action", act).put("item", item)
                        .toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                    val req = Request.Builder()
                        .url("$baseUrl/api/panel/shopping?device_id=" + enc(prefs.deviceId))
                        .post(payload)
                        .build()
                    client.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) flushed++ else remaining.put(o)
                    }
                } catch (_: Exception) {
                    remaining.put(o)
                }
            }
            prefs.offlineShoppingQueueJson = remaining.toString()
            if (flushed > 0) callback(flushed)
        }
    }

    fun runActionAsync(actionId: String, callback: (Boolean, String?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty()) { callback(false, "Polaris not configured"); return }
        ioExecutor.execute {
            try {
                val payload = JSONObject().put("id", actionId).toString()
                    .toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder().url("$baseUrl/api/panel/action").post(payload).build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) callback(true, null) else callback(false, "HTTP ${resp.code}")
                }
            } catch (e: Exception) {
                callback(false, e.message ?: "Action failed")
            }
        }
    }

    /** Sends a 16 kHz mono 16-bit WAV to Polaris; Polaris runs Whisper -> HA/Ollama -> Piper. */
    private fun parseVoice(resp: okhttp3.Response): VoiceResult {
        val txt = resp.body?.string().orEmpty()
        val o = try { JSONObject(txt) } catch (_: Exception) { JSONObject() }
        if (!resp.isSuccessful) return VoiceResult("", "", null, "", 0, o.optString("error", "HTTP ${resp.code}"))
        val ms = o.optJSONObject("ms")
        val lab = o.optJSONObject("lab")
        val talk = o.optJSONObject("talk")
        return VoiceResult(
            heard = o.optString("heard", ""),
            reply = o.optString("reply", ""),
            audioUrl = if (o.isNull("audio_url")) null else o.optString("audio_url", "").ifBlank { null },
            handledBy = o.optString("handled_by", ""),
            totalMs = ms?.optInt("total", 0) ?: 0,
            error = null,
            end = o.optBoolean("end", false),
            expectFollowup = o.optBoolean("expect_followup", false),
            actionsJson = o.optJSONArray("actions")?.toString() ?: "[]",
            card = if (o.isNull("card")) "" else o.optString("card", ""),
            speakText = o.optString("speak_text", ""),
            turnId = o.optString("turn_id", ""),
            labBrain = lab?.optString("brain", "") ?: "",
            labStt = lab?.optString("stt", "") ?: "",
            labFallback = lab?.optBoolean("fallback", false) ?: false,
            talkLevel = talk?.optInt("level", 0) ?: 0,
            talkMax = talk?.optInt("max", 0) ?: 0
        )
    }

    /** src = how listening started: wake, tap, wave or followup */
    fun sendVoiceAsync(wav: ByteArray, src: String = "", callback: (VoiceResult) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty()) {
            callback(VoiceResult("", "", null, "", 0, "Polaris not configured")); return
        }
        voiceExecutor.execute {
            try {
                val body = wav.toRequestBody("audio/wav".toMediaType())
                val req = Request.Builder()
                    .url("$baseUrl/api/panel/voice?device_id=" + enc(prefs.deviceId) + "&lang=" + enc(prefs.language) + (if (src.isNotBlank()) "&src=" + enc(src) else ""))
                    .post(body)
                    .build()
                slowClient.newCall(req).execute().use { resp -> callback(parseVoice(resp)) }
            } catch (e: Exception) {
                callback(VoiceResult("", "", null, "", 0, e.message ?: "Voice request failed"))
            }
        }
    }

    /** Same pipeline as voice, but with text (used for the morning briefing). */
    fun sendTextAsync(text: String, speak: Boolean = true, sttSrc: String = "", src: String = "", callback: (VoiceResult) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty()) { callback(VoiceResult("", "", null, "", 0, "Polaris not configured")); return }
        voiceExecutor.execute {
            try {
                val srcParam = (if (sttSrc.isNotBlank()) "&stt_src=" + enc(sttSrc) else "") + (if (src.isNotBlank()) "&src=" + enc(src) else "")
                val url = "$baseUrl/api/panel/voice/text?speak=" + (if (speak) "1" else "0") + "&q=" + enc(text) + "&device_id=" + enc(prefs.deviceId) + "&lang=" + enc(prefs.language) + srcParam
                slowClient.newCall(Request.Builder().url(url).build()).execute().use { resp -> callback(parseVoice(resp)) }
            } catch (e: Exception) {
                callback(VoiceResult("", "", null, "", 0, e.message ?: "Request failed"))
            }
        }
    }

    fun parseLabChoice(o: JSONObject): LabChoice {
        val session = o.optJSONObject("session")
        return LabChoice(
            brain = o.optString("brain", ""),
            stt = o.optString("stt", ""),
            shadow = if (o.isNull("shadow")) "" else o.optString("shadow", ""),
            saveAudio = o.optBoolean("save_audio", false),
            sessionId = session?.optString("id", "") ?: "",
            sessionNote = session?.optString("note", "") ?: ""
        )
    }

    fun fetchLabModelsAsync(callback: (LabModels?, String?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty()) {
            callback(null, "Polaris not configured")
            return
        }
        ioExecutor.execute {
            try {
                val req = Request.Builder()
                    .url("$baseUrl/api/panel/voice/models?device_id=" + enc(prefs.deviceId))
                    .header("Cache-Control", "no-store")
                    .build()
                client.newCall(req).execute().use { resp ->
                    val txt = resp.body?.string().orEmpty()
                    val o = try { JSONObject(txt) } catch (_: Exception) { JSONObject() }
                    if (!resp.isSuccessful) {
                        callback(null, o.optString("error").ifBlank { "HTTP ${resp.code}" })
                        return@execute
                    }
                    val brains = mutableListOf<LabOption>()
                    val brainsArr = o.optJSONArray("brains")
                    if (brainsArr != null) {
                        for (i in 0 until brainsArr.length()) {
                            val item = brainsArr.optJSONObject(i) ?: continue
                            val id = item.optString("id", "")
                            if (id.isNotBlank()) {
                                brains.add(
                                    LabOption(
                                        id = id,
                                        label = item.optString("label", id),
                                        available = item.optBoolean("available", false),
                                        loaded = item.optBoolean("loaded", true)
                                    )
                                )
                            }
                        }
                    }
                    val stt = mutableListOf<LabOption>()
                    val sttArr = o.optJSONArray("stt")
                    if (sttArr != null) {
                        for (i in 0 until sttArr.length()) {
                            val item = sttArr.optJSONObject(i) ?: continue
                            val id = item.optString("id", "")
                            if (id.isNotBlank()) {
                                stt.add(
                                    LabOption(
                                        id = id,
                                        label = item.optString("label", id),
                                        available = item.optBoolean("available", false)
                                    )
                                )
                            }
                        }
                    }
                    val choice = parseLabChoice(o.optJSONObject("choice") ?: JSONObject())
                    callback(
                        LabModels(
                            brains = brains,
                            stt = stt,
                            choice = choice,
                            testBrain = o.optString("test_brain", ""),
                            testStt = o.optString("test_stt", "")
                        ),
                        null
                    )
                }
            } catch (e: Exception) {
                callback(null, e.message ?: "Failed to load models")
            }
        }
    }

    fun setLabConfigAsync(body: JSONObject, callback: (LabChoice?, String?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty()) {
            callback(null, "Polaris not configured")
            return
        }
        ioExecutor.execute {
            try {
                val safeBody = JSONObject(body.toString())
                if (prefs.experimentOff && safeBody.has("save_audio")) {
                    safeBody.put("save_audio", false)
                }
                val reqBody = safeBody.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder()
                    .url("$baseUrl/api/panel/voice/config?device_id=" + enc(prefs.deviceId))
                    .post(reqBody)
                    .build()
                client.newCall(req).execute().use { resp ->
                    val txt = resp.body?.string().orEmpty()
                    val o = try { JSONObject(txt) } catch (_: Exception) { JSONObject() }
                    if (!resp.isSuccessful) {
                        callback(null, o.optString("error").ifBlank { "HTTP ${resp.code}" })
                        return@execute
                    }
                    callback(parseLabChoice(o.optJSONObject("choice") ?: JSONObject()), null)
                }
            } catch (e: Exception) {
                callback(null, e.message ?: "Failed to save config")
            }
        }
    }

    fun sendVoiceFeedbackAsync(turnId: String, rating: Int, callback: (Boolean) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty() || turnId.isBlank()) {
            callback(false)
            return
        }
        ioExecutor.execute {
            try {
                val reqBody = JSONObject()
                    .put("turn_id", turnId)
                    .put("rating", rating)
                    .toString()
                    .toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder()
                    .url("$baseUrl/api/panel/voice/feedback?device_id=" + enc(prefs.deviceId))
                    .post(reqBody)
                    .build()
                client.newCall(req).execute().use { resp ->
                    callback(resp.isSuccessful)
                }
            } catch (_: Exception) {
                callback(false)
            }
        }
    }

    /**
     * Unsure wake word: the server listens to the short clip once more.
     * callback(null) = server not reachable, too old, or too slow. Then the panel stays silent.
     */
    fun checkWakeAsync(meta: JSONObject, wav: ByteArray, keepAudio: Boolean, callback: (WakeCheck?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty()) { callback(null); return }
        wakeExecutor.execute {
            val res = try {
                val payload = JSONObject(meta.toString())
                    .put("keep_audio", keepAudio && !prefs.experimentOff)
                    .put("audio_b64", Base64.encodeToString(wav, Base64.NO_WRAP))
                val req = Request.Builder()
                    .url("$baseUrl/api/panel/voice/wake-check?device_id=" + enc(prefs.deviceId))
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                wakeClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) null
                    else {
                        val o = JSONObject(resp.body?.string().orEmpty())
                        WakeCheck(o.optBoolean("wake", false), o.optString("rest", "").trim())
                    }
                }
            } catch (e: Exception) {
                Log.w("QP", "checkWakeAsync failed: ${e.message}")
                null
            }
            callback(res)
        }
    }

    fun postWakeEventAsync(meta: JSONObject, wav: ByteArray?) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty()) return
        ioExecutor.execute {
            try {
                val payload = JSONObject(meta.toString())
                if (wav != null && !prefs.experimentOff) {
                    payload.put("audio_b64", Base64.encodeToString(wav, Base64.NO_WRAP))
                }
                val reqBody = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder()
                    .url("$baseUrl/api/panel/voice/wake?device_id=" + enc(prefs.deviceId))
                    .post(reqBody)
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        Log.w("QP", "postWakeEventAsync HTTP ${resp.code}")
                    }
                }
            } catch (e: Exception) {
                Log.w("QP", "postWakeEventAsync failed: ${e.message}")
            }
        }
    }

    fun allLightsOffAsync(callback: (Boolean, Int, String?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty()) {
            callback(false, 0, "Polaris not configured")
            return
        }
        lightsExecutor.execute {
            try {
                val reqBody = "{}".toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder()
                    .url("$baseUrl/api/panel/home/all_off?device_id=" + enc(prefs.deviceId))
                    .post(reqBody)
                    .build()
                client.newCall(req).execute().use { resp ->
                    val txt = resp.body?.string().orEmpty()
                    val o = try { JSONObject(txt) } catch (_: Exception) { JSONObject() }
                    if (resp.isSuccessful) {
                        callback(o.optBoolean("ok", true), o.optInt("count", 0), null)
                    } else {
                        callback(false, 0, parseErrorText(txt, resp.code))
                    }
                }
            } catch (e: Exception) {
                callback(false, 0, e.message ?: "Request failed")
            }
        }
    }

    fun postCrashAsync(json: JSONObject, callback: (Boolean) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty()) {
            callback(false)
            return
        }
        ioExecutor.execute {
            try {
                val payload = JSONObject(json.toString()).put("app_version", appVersion)
                val reqBody = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder()
                    .url("$baseUrl/api/panel/crash?device_id=" + enc(prefs.deviceId))
                    .post(reqBody)
                    .build()
                client.newCall(req).execute().use { resp ->
                    callback(resp.isSuccessful)
                }
            } catch (_: Exception) {
                callback(false)
            }
        }
    }

    /** Polaris TTS for a short local text -> audio path (or null). */
    fun sayAsync(text: String, callback: (String?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty() || text.isBlank()) { callback(null); return }
        voiceExecutor.execute {
            try {
                val url = "$baseUrl/api/panel/say?text=" + enc(text) + "&device_id=" + enc(prefs.deviceId) + "&lang=" + enc(prefs.language)
                slowClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    val o = try { JSONObject(resp.body?.string().orEmpty()) } catch (_: Exception) { JSONObject() }
                    callback(if (resp.isSuccessful && !o.isNull("audio_url")) o.optString("audio_url", "").ifBlank { null } else null)
                }
            } catch (_: Exception) { callback(null) }
        }
    }

    /** Live departures for the stops near this panel. */
    fun fetchTransitAsync(stop: String = "", arrivals: Boolean = false, callback: (JSONObject?) -> Unit) {
        fetchTransitAsync(
            snapshot = ConnectionSnapshot(
                serverUrl = prefs.serverUrl,
                deviceId = prefs.deviceId,
                lat = prefs.lastLat,
                lon = prefs.lastLon,
                useLocation = prefs.useLocation
            ),
            stop = stop,
            arrivals = arrivals,
            callback = callback
        )
    }

    /** Safe snapshot overload used by Setup Wizard so live prefs are never mutated mid-request. */
    fun fetchTransitAsync(
        snapshot: ConnectionSnapshot,
        stop: String = "",
        arrivals: Boolean = false,
        callback: (JSONObject?) -> Unit
    ) {
        val baseUrl = normalizeUrl(snapshot.serverUrl)
        if (baseUrl.isEmpty()) { callback(null); return }
        transitExecutor.execute {
            try {
                val q = StringBuilder("?device_id=").append(enc(snapshot.deviceId))
                if (snapshot.useLocation && snapshot.lat.isNotBlank() && snapshot.lon.isNotBlank()) {
                    q.append("&lat=").append(snapshot.lat).append("&lon=").append(snapshot.lon)
                }
                val url = "$baseUrl/api/panel/transit$q&stop=" + enc(stop) + "&arr=" + (if (arrivals) "1" else "0")
                slowClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    val o = try { JSONObject(resp.body?.string().orEmpty()) } catch (_: Exception) { null }
                    callback(if (resp.isSuccessful) o else null)
                }
            } catch (_: Exception) { callback(null) }
        }
    }

    // ---- v4.1.0: pairing, account check, profile backup/restore, shopping trips ----
    data class PairOutcome(
        val ok: Boolean,
        val deviceId: String = "",
        val userJson: JSONObject? = null,
        val experimentOff: Boolean = false,
        val token: String = "",
        val error: String = ""
    )

    fun pairDeviceAsync(rawUrl: String, code: String, name: String, callback: (PairOutcome) -> Unit) {
        val baseUrl = normalizeUrl(rawUrl)
        if (baseUrl.isEmpty()) {
            callback(PairOutcome(ok = false, error = "Enter a Polaris URL first"))
            return
        }
        ioExecutor.execute {
            try {
                val payload = JSONObject()
                    .put("code", code.trim())
                    .put("name", name.trim())
                    .toString()
                    .toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder()
                    .url("$baseUrl/api/panel/pair")
                    .post(payload)
                    .build()
                client.newCall(req).execute().use { resp ->
                    val txt = resp.body?.string().orEmpty()
                    val o = try { JSONObject(txt) } catch (_: Exception) { JSONObject() }
                    if (!resp.isSuccessful) {
                        val err = o.optString("error").ifBlank { "HTTP ${resp.code}" }
                        callback(PairOutcome(ok = false, error = err))
                        return@execute
                    }
                    callback(
                        PairOutcome(
                            ok = true,
                            deviceId = o.optString("device_id", name.trim()),
                            userJson = o.optJSONObject("user"),
                            experimentOff = o.optBoolean("experiment_off", false),
                            token = o.optString("token", "")
                        )
                    )
                }
            } catch (e: UnknownServiceException) {
                val msg = e.message.orEmpty()
                val friendly = if (msg.contains("CLEARTEXT", ignoreCase = true)) {
                    "This address needs HTTPS or a Tailscale address"
                } else {
                    msg.ifBlank { "Connection failed" }
                }
                callback(PairOutcome(ok = false, error = friendly))
            } catch (e: Exception) {
                callback(PairOutcome(ok = false, error = e.message ?: "Pairing failed"))
            }
        }
    }

    fun fetchMeAsync(callback: (Boolean, JSONObject?, Boolean, Int) -> Unit = { _, _, _, _ -> }) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty() || prefs.panelToken.isBlank()) {
            callback(false, null, prefs.experimentOff, 0)
            return
        }
        ioExecutor.execute {
            try {
                val req = Request.Builder()
                    .url("$baseUrl/api/panel/me")
                    .header("Cache-Control", "no-store")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        callback(false, null, prefs.experimentOff, resp.code)
                        return@execute
                    }
                    val o = try { JSONObject(resp.body?.string().orEmpty()) } catch (_: Exception) { JSONObject() }
                    val user = o.optJSONObject("user")
                    val expOff = o.optBoolean("experiment_off", false)
                    prefs.experimentOff = expOff
                    if (user != null) {
                        prefs.accountUserJson = user.toString()
                    }
                    callback(true, user, expOff, resp.code)
                }
            } catch (_: Exception) {
                callback(false, null, prefs.experimentOff, 0)
            }
        }
    }

    fun fetchProfileAsync(callback: (JSONObject?, Long, String?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty() || prefs.panelToken.isBlank()) {
            callback(null, 0L, "Not linked")
            return
        }
        ioExecutor.execute {
            try {
                val req = Request.Builder()
                    .url("$baseUrl/api/panel/profile")
                    .header("Cache-Control", "no-store")
                    .build()
                client.newCall(req).execute().use { resp ->
                    val o = try { JSONObject(resp.body?.string().orEmpty()) } catch (_: Exception) { JSONObject() }
                    if (!resp.isSuccessful) {
                        callback(null, 0L, o.optString("error").ifBlank { "HTTP ${resp.code}" })
                        return@execute
                    }
                    val settings = if (o.isNull("settings")) null else o.optJSONObject("settings")
                    callback(settings, o.optLong("ts", 0L), null)
                }
            } catch (e: Exception) {
                callback(null, 0L, e.message ?: "Profile fetch failed")
            }
        }
    }

    fun uploadProfileAsync(force: Boolean = false, callback: (Boolean) -> Unit = {}) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty() || prefs.panelToken.isBlank()) {
            callback(false)
            return
        }
        val now = System.currentTimeMillis()
        if (!force && now - prefs.lastProfileUploadMs < 6 * 3600_000L) {
            callback(false)
            return
        }
        ioExecutor.execute {
            try {
                val payload = JSONObject()
                    .put("settings", prefs.exportProfile())
                    .toString()
                    .toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder()
                    .url("$baseUrl/api/panel/profile")
                    .put(payload)
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        prefs.lastProfileUploadMs = System.currentTimeMillis()
                        callback(true)
                    } else {
                        callback(false)
                    }
                }
            } catch (_: Exception) {
                callback(false)
            }
        }
    }

    fun fetchShopAsync(ignoreThrottle: Boolean = false, callback: (ShopState?, Int, String?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty() || prefs.panelToken.isBlank()) {
            callback(null, 0, "Not linked")
            return
        }
        val now = System.currentTimeMillis()
        if (!ignoreThrottle && lastShopFetchMs > 0L && now - lastShopFetchMs < 60_000L) {
            callback(lastShopState, if (lastShopState != null) 200 else 0, null)
            return
        }
        lastShopFetchMs = now
        ioExecutor.execute {
            try {
                val req = Request.Builder()
                    .url("$baseUrl/api/panel/shop")
                    .header("Cache-Control", "no-store")
                    .build()
                client.newCall(req).execute().use { resp ->
                    val txt = resp.body?.string().orEmpty()
                    val o = try { JSONObject(txt) } catch (_: Exception) { JSONObject() }
                    if (!resp.isSuccessful) {
                        val err = o.optString("error").ifBlank { "HTTP ${resp.code}" }
                        callback(null, resp.code, err)
                        return@execute
                    }
                    val state = PanelJsonParser.parseShopState(o)
                    lastShopState = state
                    callback(state, resp.code, null)
                }
            } catch (e: Exception) {
                callback(null, 0, e.message ?: "Shopping unavailable")
            }
        }
    }

    /** [market] = the shop chosen on the screen; a shop inside the text ("milk from Rewe") counts more */
    fun shopAddAsync(text: String, market: String = "", callback: (added: List<String>?, question: String, err: String?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty() || prefs.panelToken.isBlank()) {
            callback(null, "", "Not linked"); return
        }
        ioExecutor.execute {
            try {
                val body = JSONObject().put("text", text.trim()).put("market", market).put("can_ask", true)
                    .toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder().url("$baseUrl/api/panel/shop/add").post(body).build()
                client.newCall(req).execute().use { resp ->
                    val o = try { JSONObject(resp.body?.string().orEmpty()) } catch (_: Exception) { JSONObject() }
                    if (!resp.isSuccessful) {
                        callback(null, "", o.optString("error").ifBlank { "HTTP ${resp.code}" })
                        return@execute
                    }
                    val arr = o.optJSONArray("added")
                    val added = mutableListOf<String>()
                    if (arr != null) for (i in 0 until arr.length()) {
                        val s = arr.optString(i, "").trim()
                        if (s.isNotBlank()) added.add(s)
                    }
                    callback(added, o.optString("ask"), null)
                }
            } catch (e: Exception) {
                callback(null, "", e.message ?: "Add failed")
            }
        }
    }

    fun shopDoneAsync(uid: String, market: String, callback: (Boolean, String?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty() || prefs.panelToken.isBlank()) {
            callback(false, "Not linked"); return
        }
        ioExecutor.execute {
            try {
                val body = JSONObject().put("uid", uid).put("market", market)
                    .toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder().url("$baseUrl/api/panel/shop/done").post(body).build()
                client.newCall(req).execute().use { resp ->
                    val o = try { JSONObject(resp.body?.string().orEmpty()) } catch (_: Exception) { JSONObject() }
                    if (resp.isSuccessful) callback(true, null)
                    else callback(false, o.optString("error").ifBlank { "HTTP ${resp.code}" })
                }
            } catch (e: Exception) {
                callback(false, e.message ?: "Update failed")
            }
        }
    }

    /** Puts an item on the list of another shop, empty = any shop. */
    fun shopMoveAsync(uid: String, market: String, callback: (Boolean, String?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty() || prefs.panelToken.isBlank()) {
            callback(false, "Not linked"); return
        }
        ioExecutor.execute {
            try {
                val body = JSONObject().put("uid", uid).put("market", market)
                    .toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder().url("$baseUrl/api/panel/shop/shop").post(body).build()
                client.newCall(req).execute().use { resp ->
                    val o = try { JSONObject(resp.body?.string().orEmpty()) } catch (_: Exception) { JSONObject() }
                    if (resp.isSuccessful) callback(o.optBoolean("ok", true), null)
                    else callback(false, o.optString("error").ifBlank { "HTTP ${resp.code}" })
                }
            } catch (e: Exception) {
                callback(false, e.message ?: "Update failed")
            }
        }
    }

    /** Answer to a question about a shop that is not in the record yet. [callback] gets a second question, if there is one. */
    fun shopAnswerAsync(text: String, callback: (reply: String, question: String, err: String?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty() || prefs.panelToken.isBlank()) {
            callback("", "", "Not linked"); return
        }
        ioExecutor.execute {
            try {
                val body = JSONObject().put("text", text)
                    .toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder().url("$baseUrl/api/panel/shop/answer").post(body).build()
                client.newCall(req).execute().use { resp ->
                    val o = try { JSONObject(resp.body?.string().orEmpty()) } catch (_: Exception) { JSONObject() }
                    if (resp.isSuccessful) callback(o.optString("reply"), o.optString("ask"), null)
                    else callback("", "", o.optString("error").ifBlank { "HTTP ${resp.code}" })
                }
            } catch (e: Exception) {
                callback("", "", e.message ?: "Update failed")
            }
        }
    }

    fun shopRemoveAsync(uid: String, callback: (Boolean, String?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty() || prefs.panelToken.isBlank()) {
            callback(false, "Not linked"); return
        }
        ioExecutor.execute {
            try {
                val body = JSONObject().put("uid", uid)
                    .toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder().url("$baseUrl/api/panel/shop/remove").post(body).build()
                client.newCall(req).execute().use { resp ->
                    val o = try { JSONObject(resp.body?.string().orEmpty()) } catch (_: Exception) { JSONObject() }
                    if (resp.isSuccessful) callback(true, null)
                    else callback(false, o.optString("error").ifBlank { "HTTP ${resp.code}" })
                }
            } catch (e: Exception) {
                callback(false, e.message ?: "Remove failed")
            }
        }
    }

    fun shopCreateTripAsync(whenValue: String, markets: List<String>, callback: (ShopTrip?, String?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty() || prefs.panelToken.isBlank()) {
            callback(null, "Not linked"); return
        }
        ioExecutor.execute {
            try {
                val body = JSONObject()
                    .put("when", whenValue)
                    .put("markets", JSONArray(markets))
                    .toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder().url("$baseUrl/api/panel/shop/trip").post(body).build()
                client.newCall(req).execute().use { resp ->
                    val o = try { JSONObject(resp.body?.string().orEmpty()) } catch (_: Exception) { JSONObject() }
                    if (!resp.isSuccessful) {
                        callback(null, o.optString("error").ifBlank { "HTTP ${resp.code}" })
                        return@execute
                    }
                    val to = o.optJSONObject("trip")
                    val trip = if (to != null) {
                        val ms = mutableListOf<String>()
                        val arr = to.optJSONArray("markets")
                        if (arr != null) for (i in 0 until arr.length()) {
                            val s = arr.optString(i, "").trim()
                            if (s.isNotBlank()) ms.add(s)
                        }
                        ShopTrip(to.optString("date", ""), to.optInt("hour", 0), to.optString("when", whenValue), ms)
                    } else null
                    callback(trip, null)
                }
            } catch (e: Exception) {
                callback(null, e.message ?: "Trip plan failed")
            }
        }
    }

    fun shopClearTripAsync(callback: (Boolean, String?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty() || prefs.panelToken.isBlank()) {
            callback(false, "Not linked"); return
        }
        ioExecutor.execute {
            try {
                val req = Request.Builder().url("$baseUrl/api/panel/shop/trip").delete().build()
                client.newCall(req).execute().use { resp ->
                    val o = try { JSONObject(resp.body?.string().orEmpty()) } catch (_: Exception) { JSONObject() }
                    if (resp.isSuccessful) callback(true, null)
                    else callback(false, o.optString("error").ifBlank { "HTTP ${resp.code}" })
                }
            } catch (e: Exception) {
                callback(false, e.message ?: "Clear trip failed")
            }
        }
    }

    fun shopSaveMarketsAsync(shops: List<String>, callback: (List<String>?, String?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty() || prefs.panelToken.isBlank()) {
            callback(null, "Not linked"); return
        }
        ioExecutor.execute {
            try {
                val body = JSONObject()
                    .put("shops", JSONArray(shops.take(6)))
                    .toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                val req = Request.Builder().url("$baseUrl/api/panel/shop/markets").post(body).build()
                client.newCall(req).execute().use { resp ->
                    val o = try { JSONObject(resp.body?.string().orEmpty()) } catch (_: Exception) { JSONObject() }
                    if (!resp.isSuccessful) {
                        callback(null, o.optString("error").ifBlank { "HTTP ${resp.code}" })
                        return@execute
                    }
                    val arr = o.optJSONArray("shops")
                    val saved = mutableListOf<String>()
                    if (arr != null) for (i in 0 until arr.length()) {
                        val s = arr.optString(i, "").trim()
                        if (s.isNotBlank()) saved.add(s)
                    }
                    callback(saved, null)
                }
            } catch (e: Exception) {
                callback(null, e.message ?: "Save shops failed")
            }
        }
    }

    /** Per-device preferences stored on Polaris (preferred stop, pins, walk times, pace, position, profile, room). */
    fun getDevicePrefsAsync(callback: (JSONObject?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty()) { callback(null); return }
        ioExecutor.execute {
            try {
                val req = Request.Builder()
                    .url("$baseUrl/api/panel/device/prefs?device_id=" + enc(prefs.deviceId))
                    .header("Cache-Control", "no-store")
                    .build()
                client.newCall(req).execute().use { resp ->
                    val o = try { JSONObject(resp.body?.string().orEmpty()) } catch (_: Exception) { null }
                    callback(if (resp.isSuccessful) o?.optJSONObject("prefs") else null)
                }
            } catch (_: Exception) { callback(null) }
        }
    }

    fun checkUrlReachableAsync(rawUrl: String, callback: (Boolean) -> Unit) {
        val url = normalizeUrl(rawUrl)
        if (url.isEmpty()) { callback(false); return }
        ioExecutor.execute {
            callback(healthCheckUrlSync(url))
        }
    }

    private fun healthCheckUrlSync(rawUrl: String): Boolean {
        val url = normalizeUrl(rawUrl)
        if (url.isEmpty()) return false
        return try {
            val req = Request.Builder()
                .url("$url/api/health")
                .header("Cache-Control", "no-store")
                .build()
            failoverClient.newCall(req).execute().use { resp -> resp.isSuccessful }
        } catch (_: Exception) {
            false
        }
    }

    fun fetchApkInfoAsync(callback: (JSONObject?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty()) { callback(null); return }
        ioExecutor.execute {
            try {
                val req = Request.Builder()
                    .url("$baseUrl/api/panel/apk/info?device_id=" + enc(prefs.deviceId))
                    .header("Cache-Control", "no-store")
                    .build()
                client.newCall(req).execute().use { resp ->
                    val o = try { JSONObject(resp.body?.string().orEmpty()) } catch (_: Exception) { null }
                    callback(if (resp.isSuccessful) o else null)
                }
            } catch (_: Exception) { callback(null) }
        }
    }

    fun setDevicePrefsAsync(body: JSONObject, callback: (JSONObject?) -> Unit = {}) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty()) { callback(null); return }
        ioExecutor.execute {
            try {
                val req = Request.Builder().url("$baseUrl/api/panel/device/prefs?device_id=" + enc(prefs.deviceId))
                    .post(body.toString().toRequestBody("application/json".toMediaType())).build()
                client.newCall(req).execute().use { resp ->
                    val o = try { JSONObject(resp.body?.string().orEmpty()) } catch (_: Exception) { null }
                    callback(if (resp.isSuccessful) o?.optJSONObject("prefs") else null)
                }
            } catch (_: Exception) { callback(null) }
        }
    }

    /** Address search for the setup page (Polaris -> OpenStreetMap). Each item: name, lat, lon. */
    fun geocodeAsync(q: String, rawUrl: String = prefs.serverUrl, callback: (List<Triple<String, Double, Double>>) -> Unit) {
        val baseUrl = normalizeUrl(rawUrl)
        if (baseUrl.isEmpty() || q.isBlank()) { callback(emptyList()); return }
        ioExecutor.execute {
            try {
                val url = "$baseUrl/api/panel/geocode?q=" + enc(q) + "&device_id=" + enc(prefs.deviceId)
                slowClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    val arr = try { JSONObject(resp.body?.string().orEmpty()).optJSONArray("results") } catch (_: Exception) { null }
                    val out = mutableListOf<Triple<String, Double, Double>>()
                    if (arr != null) for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i); out.add(Triple(o.optString("name"), o.optDouble("lat"), o.optDouble("lon")))
                    }
                    callback(out)
                }
            } catch (_: Exception) { callback(emptyList()) }
        }
    }

    /** Download a server audio file to a stable cache name (for ringing; not cleaned up by replies). */
    fun downloadAudioNamedAsync(path: String, name: String, callback: (File?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty()) { callback(null); return }
        voiceExecutor.execute {
            try {
                val url = if (path.startsWith("http")) path else "$baseUrl$path"
                slowClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    if (!resp.isSuccessful) { callback(null); return@execute }
                    val f = File(cacheDir, "ring_$name.mp3")
                    f.writeBytes(resp.body?.bytes() ?: ByteArray(0))
                    callback(if (f.length() > 0) f else null)
                }
            } catch (_: Exception) { callback(null) }
        }
    }

    fun downloadAudioAsync(path: String, callback: (File?) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty()) { callback(null); return }
        voiceExecutor.execute {
            try {
                val url = if (path.startsWith("http")) path else "$baseUrl$path"
                slowClient.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    if (!resp.isSuccessful) { callback(null); return@execute }
                    val f = File(cacheDir, "reply_${System.currentTimeMillis()}.mp3")
                    f.writeBytes(resp.body?.bytes() ?: ByteArray(0))
                    cacheDir.listFiles()?.filter { it.name.startsWith("reply_") && it != f }?.forEach { it.delete() }
                    callback(if (f.length() > 0) f else null)
                }
            } catch (_: Exception) {
                callback(null)
            }
        }
    }

    fun isUpdateAvailable(latest: String, latestCode: Int = 0): Boolean {
        if (latestCode > 0 && appVersionCode > 0L) {
            return latestCode.toLong() > appVersionCode
        }
        val latestClean = latest.trim().trimStart('v', 'V')
        val currentClean = appVersion.trim().trimStart('v', 'V')
        if (latestClean.isEmpty() || currentClean.isEmpty()) return false
        fun parseParts(v: String): IntArray {
            val parts = v.split(".")
            return IntArray(3) { i ->
                parts.getOrNull(i)?.trim()?.takeWhile { it.isDigit() }?.toIntOrNull() ?: 0
            }
        }
        val lp = parseParts(latestClean)
        val cp = parseParts(currentClean)
        for (i in 0 until 3) {
            if (lp[i] != cp[i]) return lp[i] > cp[i]
        }
        return false
    }

    data class ApkDownloadResult(
        val file: File? = null,
        val error: String? = null,
        val version: String = "",
        val code: Int = 0
    )

    fun cachedApkFile(): File? {
        val f = File(File(cacheDir, "updates"), "QuietPanel-update.apk")
        return if (f.exists() && f.length() > 1_000_000L) f else null
    }

    fun clearCachedUpdates() {
        try {
            File(cacheDir, "updates").listFiles()?.forEach { it.delete() }
        } catch (_: Exception) {}
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { inp ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = inp.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun signingCertHashes(info: SigningInfo?): Set<String> {
        if (info == null) return emptySet()
        val sigs = if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
        if (sigs.isNullOrEmpty()) return emptySet()
        val digest = MessageDigest.getInstance("SHA-256")
        return sigs.map { sig ->
            digest.reset()
            digest.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    fun downloadApkAsync(callback: (File?, String?) -> Unit) {
        downloadApkWithMetaAsync { res -> callback(res.file, res.error) }
    }

    fun downloadApkWithMetaAsync(callback: (ApkDownloadResult) -> Unit) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty()) {
            callback(ApkDownloadResult(error = "Polaris URL not configured"))
            return
        }
        ioExecutor.execute {
            val updatesDir = File(cacheDir, "updates").apply { mkdirs() }
            updatesDir.listFiles()?.forEach { it.delete() }
            val partFile = File(updatesDir, "QuietPanel-update.apk.part")
            val outFile = File(updatesDir, "QuietPanel-update.apk")
            try {
                val dlClient = slowClient.newBuilder()
                    .readTimeout(180, TimeUnit.SECONDS)
                    .build()
                val req = Request.Builder()
                    .url("$baseUrl/api/panel/apk/latest?device_id=" + enc(prefs.deviceId))
                    .build()
                dlClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        partFile.delete()
                        callback(ApkDownloadResult(error = "HTTP ${resp.code}"))
                        return@execute
                    }
                    val expectedSha = resp.header("X-Sha256")?.trim()?.lowercase().orEmpty()
                    val hdrVersion = resp.header("X-Version")?.trim().orEmpty()
                    val hdrCode = resp.header("X-Code")?.trim()?.toIntOrNull() ?: 0
                    val stream = resp.body?.byteStream()
                    if (stream == null) {
                        partFile.delete()
                        callback(ApkDownloadResult(error = "Empty response"))
                        return@execute
                    }
                    stream.use { inp ->
                        partFile.outputStream().use { out ->
                            inp.copyTo(out)
                        }
                    }
                    if (partFile.length() <= 1_000_000L) {
                        partFile.delete()
                        callback(ApkDownloadResult(error = "Downloaded file is incomplete"))
                        return@execute
                    }
                    if (!partFile.renameTo(outFile)) {
                        partFile.copyTo(outFile, overwrite = true)
                        partFile.delete()
                    }

                    // 1. SHA-256 check (if X-Sha256 header provided)
                    if (expectedSha.isNotEmpty()) {
                        val actualSha = sha256Hex(outFile).lowercase()
                        if (actualSha != expectedSha) {
                            outFile.delete()
                            CrashReporter.report("ota_hash_mismatch", "expected=$expectedSha actual=$actualSha", this)
                            callback(ApkDownloadResult(error = "Update checksum mismatch"))
                            return@execute
                        }
                    }

                    // 2. Package name check
                    val pm = appContext.packageManager
                    val archiveInfo = pm.getPackageArchiveInfo(
                        outFile.absolutePath,
                        PackageManager.GET_SIGNING_CERTIFICATES
                    )
                    if (archiveInfo == null || archiveInfo.packageName != appContext.packageName) {
                        outFile.delete()
                        CrashReporter.report("ota_pkg_mismatch", "pkg=${archiveInfo?.packageName ?: "null"}", this)
                        callback(ApkDownloadResult(error = "Update package mismatch"))
                        return@execute
                    }

                    // 3. Version code strictly newer check
                    val archiveCode = archiveInfo.longVersionCode
                    if (archiveCode <= appVersionCode) {
                        outFile.delete()
                        CrashReporter.report("ota_not_newer", "archive=$archiveCode installed=$appVersionCode", this)
                        callback(ApkDownloadResult(error = "Update is not newer than installed version"))
                        return@execute
                    }

                    // 4. Signing certificate SHA-256 check
                    val installedInfo = pm.getPackageInfo(
                        appContext.packageName,
                        PackageManager.GET_SIGNING_CERTIFICATES
                    )
                    val installedHashes = signingCertHashes(installedInfo.signingInfo)
                    val archiveHashes = signingCertHashes(archiveInfo.signingInfo)
                    if (installedHashes.isEmpty() || archiveHashes.isEmpty() || installedHashes.intersect(archiveHashes).isEmpty()) {
                        outFile.delete()
                        CrashReporter.report("ota_sig_mismatch", "archiveCerts=${archiveHashes.size} installedCerts=${installedHashes.size}", this)
                        callback(ApkDownloadResult(error = "Update signing certificate mismatch"))
                        return@execute
                    }

                    val resolvedVersion = hdrVersion.ifBlank { archiveInfo.versionName ?: "" }
                    val resolvedCode = if (hdrCode > 0) hdrCode else archiveCode.toInt()
                    callback(ApkDownloadResult(file = outFile, version = resolvedVersion, code = resolvedCode))
                }
            } catch (e: Exception) {
                partFile.delete()
                outFile.delete()
                callback(ApkDownloadResult(error = e.message ?: "Download failed"))
            }
        }
    }

    fun loadCachedPolaris(): PanelSummary? {
        val raw = prefs.cachedPolarisJson ?: return null
        return try {
            PanelJsonParser.parsePolarisSummary(raw, prefs.cachedPolarisTs).copy(source = DataSource.CACHE)
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchOpenMeteoCoordsSync(lat: Double, lon: Double): WeatherData? {
        val url = "https://api.open-meteo.com/v1/forecast" +
            "?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,apparent_temperature,is_day,weather_code,wind_speed_10m" +
            "&hourly=temperature_2m,precipitation_probability,weather_code,is_day" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset" +
            "&timezone=auto"
        return try {
            val req = Request.Builder().url(url).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null
                else {
                    val body = resp.body?.string().orEmpty()
                    PanelJsonParser.parseWeatherObject(JSONObject(body))
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveLocalitySync(lat: Double, lon: Double): String {
        val cLat = prefs.cachedGeoLat.toDoubleOrNull()
        val cLon = prefs.cachedGeoLon.toDoubleOrNull()
        if (prefs.cachedGeoCity.isNotBlank() && cLat != null && cLon != null &&
            com.quietpanel.app.voice.LocationHelper.distanceMeters(lat, lon, cLat, cLon) <= 400.0
        ) {
            return prefs.cachedGeoCity
        }

        var resolved = ""
        try {
            val url = "https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=$lat&lon=$lon&zoom=14&accept-language=${enc(prefs.language)}"
            val ua = "QuietPanel/${appVersion.ifBlank { "4.0" }}"
            val req = Request.Builder().url(url).header("User-Agent", ua).build()
            geoClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val addr = JSONObject(resp.body?.string().orEmpty()).optJSONObject("address")
                    if (addr != null) {
                        val city = addr.optString("city", "")
                            .ifBlank { addr.optString("town", "") }
                            .ifBlank { addr.optString("village", "") }
                            .ifBlank { addr.optString("municipality", "") }
                            .trim()
                        val suburb = addr.optString("suburb", "")
                            .ifBlank { addr.optString("city_district", "") }
                            .ifBlank { addr.optString("quarter", "") }
                            .trim()
                        resolved = when {
                            suburb.isNotBlank() && city.isNotBlank() && !suburb.equals(city, true) ->
                                if ("$suburb, $city".length <= 24) "$suburb, $city" else suburb
                            city.isNotBlank() -> city
                            else -> suburb
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }

        if (resolved.isBlank()) {
            val labelFallback = prefs.posLabel.split(',').map { it.trim() }.firstOrNull { seg ->
                seg.isNotBlank() && !seg.equals("GPS fix", true) && !seg.all { ch -> ch.isDigit() || ch == ' ' }
            }
            if (!labelFallback.isNullOrBlank()) resolved = labelFallback.take(24)
        }

        if (resolved.isNotBlank()) {
            prefs.cachedGeoCity = resolved
            prefs.cachedGeoLat = lat.toString()
            prefs.cachedGeoLon = lon.toString()
            prefs.standaloneCity = resolved
        }
        return resolved
    }

    private fun fetchOpenMeteoSync(): PanelSummary? {
        val pLat = if (prefs.useLocation) prefs.lastLat.toDoubleOrNull() else null
        val pLon = if (prefs.useLocation) prefs.lastLon.toDoubleOrNull() else null
        val lat = pLat ?: prefs.standaloneLat.toDoubleOrNull() ?: return null
        val lon = pLon ?: prefs.standaloneLon.toDoubleOrNull() ?: return null
        val wx = fetchOpenMeteoCoordsSync(lat, lon) ?: return null
        val city = if (pLat != null && pLon != null) {
            resolveLocalitySync(pLat, pLon).ifBlank { prefs.standaloneCity }
        } else {
            prefs.standaloneCity
        }
        return PanelSummary(
            city = city.ifBlank { "Local" },
            weather = wx,
            fetchedAtMs = System.currentTimeMillis(),
            source = DataSource.OPEN_METEO
        )
    }

    fun shutdown() {
        mainHandler.removeCallbacksAndMessages(null)
        ioExecutor.shutdownNow()
        lightsExecutor.shutdownNow()
        voiceExecutor.shutdownNow()
        wakeExecutor.shutdownNow()
        transitExecutor.shutdownNow()
    }

    private fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    private companion object {
        /** requests in which Polaris needs to know how the lamps here look */
        val LAMP_PATHS = setOf("/api/panel/summary", "/api/panel/voice", "/api/panel/voice/text", "/api/panel/routines")
    }
}
