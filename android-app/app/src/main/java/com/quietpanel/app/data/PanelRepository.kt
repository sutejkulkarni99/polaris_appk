package com.quietpanel.app.data

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.Executors

class PanelRepository(context: Context, private val prefs: PanelPrefs) {

    private val client = PolarisTls.createHttpClient(context)
    private val ioExecutor = Executors.newSingleThreadExecutor()

    data class FetchOutcome(
        val summary: PanelSummary?,
        val errorMessage: String?,
        val latencyMs: Long = 0L
    )

    fun fetchSummaryAsync(callback: (FetchOutcome) -> Unit) {
        ioExecutor.execute {
            val baseUrl = normalizeUrl(prefs.serverUrl)
            if (baseUrl.isNotEmpty()) {
                val start = System.currentTimeMillis()
                try {
                    val req = Request.Builder()
                        .url("$baseUrl/api/panel/summary")
                        .header("Cache-Control", "no-store")
                        .build()
                    client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                        val body = resp.body?.string().orEmpty()
                        val parsed = PanelJsonParser.parsePolarisSummary(body)
                        prefs.cachedPolarisJson = body
                        prefs.cachedPolarisTs = System.currentTimeMillis()
                        callback(FetchOutcome(parsed, null, System.currentTimeMillis() - start))
                        return@execute
                    }
                } catch (e: Exception) {
                    // Fall through to Open-Meteo or cache if Polaris over Tailscale is unreachable
                    val polErr = e.message ?: "Polaris unreachable"
                    if (prefs.fallbackOpenMeteo) {
                        val meteo = fetchOpenMeteoSync()
                        if (meteo != null) {
                            callback(FetchOutcome(meteo, "Polaris offline · using Open-Meteo ($polErr)"))
                            return@execute
                        }
                    }
                    val cached = loadCachedPolaris()
                    callback(FetchOutcome(cached, "Offline · $polErr"))
                    return@execute
                }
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
            } catch (e: Exception) {
                callback(false, "Failed: ${e.javaClass.simpleName} · ${e.message ?: "check Tailscale"}")
            }
        }
    }

    fun postTelemetryAsync(
        lux: Double?,
        batteryPct: Int,
        batteryTempC: Float,
        isCharging: Boolean
    ) {
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (!prefs.telemetryEnabled || baseUrl.isEmpty()) return
        ioExecutor.execute {
            try {
                val json = JSONObject().apply {
                    if (lux != null) put("lux", lux)
                    put("battery_pct", batteryPct)
                    put("battery_temp_c", batteryTempC.toDouble())
                    put("charging", isCharging)
                    put("ts", System.currentTimeMillis() / 1000L)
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
        val baseUrl = normalizeUrl(prefs.serverUrl)
        if (baseUrl.isEmpty() || !device.interactive) {
            callback(false, "Connect Polaris with smart-home endpoints to control bulbs")
            return
        }
        ioExecutor.execute {
            try {
                val payload = JSONObject().apply {
                    put("id", device.id)
                    put("on", !device.isOn)
                }.toString().toRequestBody("application/json; charset=utf-8".toMediaType())

                val req = Request.Builder()
                    .url("$baseUrl/api/panel/home/toggle")
                    .post(payload)
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) callback(true, null)
                    else callback(false, "HTTP ${resp.code}")
                }
            } catch (e: Exception) {
                callback(false, e.message ?: "Toggle failed")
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

    private fun fetchOpenMeteoSync(): PanelSummary? {
        val lat = prefs.standaloneLat.toDoubleOrNull() ?: 48.1351
        val lon = prefs.standaloneLon.toDoubleOrNull() ?: 11.5820
        val url = "https://api.open-meteo.com/v1/forecast" +
            "?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,apparent_temperature,is_day,weather_code,wind_speed_10m" +
            "&hourly=temperature_2m,precipitation_probability,weather_code,is_day" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset" +
            "&timezone=auto"
        return try {
            val req = Request.Builder().url(url).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    null
                } else {
                    val body = resp.body?.string().orEmpty()
                    PanelJsonParser.parseOpenMeteoWeather(body, prefs.standaloneCity)
                }
            }
        } catch (_: Exception) {
            null
        }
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
}
