package com.quietpanel.app.data

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.Executors

/**
 * What the panel did by itself and Polaris still has to hear about. Saved on the device, sent in the background.
 * Every entry has its own id, so Polaris does nothing twice when an entry arrives two times.
 */
class OutBox(context: Context, private val prefs: PanelPrefs, private val http: OkHttpClient, private val baseUrl: () -> String) {
    private val file = File(context.filesDir, "outbox.json")
    private val worker = Executors.newSingleThreadExecutor()
    private val lock = Any()
    private val items = ArrayList<JSONObject>()

    init {
        try {
            val a = JSONArray(file.readText())
            for (i in 0 until a.length()) a.optJSONObject(i)?.let { items.add(it) }
        } catch (_: Exception) {}
    }

    /** things the user would miss (the log of short talks does not count) */
    val waiting: Int get() = synchronized(lock) { items.count { it.optString("kind") != "turn" } }

    fun add(kind: String, body: JSONObject) {
        body.put("id", UUID.randomUUID().toString()).put("kind", kind).put("ts", System.currentTimeMillis())
        synchronized(lock) {
            items.add(body)
            // never grow without end: first the sound of old talks goes, then old talks themselves
            val talks = items.filter { it.optString("kind") == "turn" }
            talks.dropLast(12).forEach { it.remove("audio_b64") }
            items.removeAll(talks.dropLast(200).toSet())
        }
        worker.execute { save() }
        flush()
    }

    private fun save() {
        val text = synchronized(lock) { JSONArray(items).toString() }
        try { val t = File(file.path + ".new"); t.writeText(text); t.renameTo(file) } catch (_: Exception) {}
    }

    fun flush(sent: (Int) -> Unit = {}) {
        if (synchronized(lock) { items.isEmpty() } || baseUrl().isBlank()) return
        worker.execute {
            val now = synchronized(lock) { items.take(20) }
            if (now.isEmpty()) return@execute
            try {
                val body = JSONObject().put("items", JSONArray(now)).toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                val url = baseUrl() + "/api/panel/sync?device_id=" + URLEncoder.encode(prefs.deviceId, "UTF-8")
                http.newCall(Request.Builder().url(url).post(body).build()).execute().use { r ->
                    if (!r.isSuccessful) return@execute
                    val done = JSONObject(r.body?.string().orEmpty()).optJSONArray("done") ?: return@execute
                    val ids = (0 until done.length()).map { done.optString(it) }.toSet()
                    val n = synchronized(lock) { val b = items.count { it.optString("kind") != "turn" }; items.removeAll { it.optString("id") in ids }; b - items.count { it.optString("kind") != "turn" } }
                    save()
                    if (n > 0) sent(n)
                }
            } catch (_: Exception) {} // no connection: the next round tries again
        }
    }
}
