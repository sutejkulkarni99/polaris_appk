package com.quietpanel.app.data

import android.content.Context
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.quietpanel.app.R
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.KeyStore
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.abs

/**
 * The lamps in the Wi-Fi of this panel. Polaris hears with every request how they look (header X-Lamps) and answers
 * with orders (X-Lamp-Do); the panel carries them out itself. Out of this Wi-Fi the header is "?" and nothing can be switched.
 * From the Tapo login only the derived key is kept, encrypted with a key of this device (Android Keystore).
 */
class LampWifi(private val context: Context, private val prefs: PanelPrefs) {
    data class Lamp(val id: String, val name: String, val ip: String)

    private val pool = Executors.newFixedThreadPool(4)
    /** for things that wait for the pool, so that they never take its places */
    private val side = Executors.newSingleThreadExecutor()
    private val clock = Executors.newSingleThreadScheduledExecutor()
    private val fades = ConcurrentHashMap<String, ScheduledFuture<*>>()
    private val lines = ConcurrentHashMap<String, TapoLamp>()
    private val quietUntil = ConcurrentHashMap<String, Long>()
    private val look = Any()
    private val memory = Any()
    private val changedAt = ConcurrentHashMap<String, Long>()
    @Volatile private var lamps: List<Lamp> = parseList(prefs.lampListJson)
    @Volatile private var seen: Map<String, JSONObject> = emptyMap()
    @Volatile private var seenAt = 0L
    @Volatile private var auth: ByteArray? = open(prefs.lampLogin)
    @Volatile private var wrongLogin = false

    val hasLogin: Boolean get() = auth != null
    val isHere: Boolean get() = seen.isNotEmpty()

    fun status(): String = when {
        !hasLogin -> context.getString(R.string.lamps_no_login)
        wrongLogin -> context.getString(R.string.lamps_wrong)
        isHere -> context.getString(R.string.lamps_connected, lamps.filter { it.id in seen }.joinToString(", ") { it.name })
        else -> context.getString(R.string.lamps_away)
    }

    // ------------------------------------------------ talk with Polaris
    fun header(): String {
        val s = fresh()
        if (s.isEmpty()) return "?"
        val o = JSONObject()
        s.forEach { (id, x) -> o.put(id, x) }
        return Base64.encodeToString(o.toString().toByteArray(), Base64.NO_WRAP)
    }

    /** Names and addresses of the lamps, sent by Polaris with the summary. */
    fun learn(b64: String) {
        val text = try { String(Base64.decode(b64, Base64.DEFAULT)) } catch (_: Exception) { return }
        if (text == prefs.lampListJson) return
        val l = parseList(text)
        lamps = l; prefs.lampListJson = text
        lines.clear(); quietUntil.clear(); seenAt = 0L
    }

    private fun parseList(text: String): List<Lamp> = try {
        val a = JSONArray(text)
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val ip = o.optString("ip")
            if (!LOCAL.matches(ip)) null else Lamp(o.optString("id"), o.optString("name"), ip)
        }
    } catch (_: Exception) { emptyList() }

    /** Looks at the lamps in the background, so that the next request does not have to wait. */
    fun prepare() { if (hasLogin) side.execute { fresh(6_000L) } }

    /** State of every lamp that answers. Empty = not in the Wi-Fi of the lamps. */
    fun fresh(maxAgeMs: Long = 20_000L): Map<String, JSONObject> {
        if (!hasLogin || lamps.isEmpty()) return emptyMap()
        synchronized(look) {
            val now = SystemClock.elapsedRealtime()
            if (seenAt != 0L && now - seenAt < (if (seen.isEmpty()) AWAY_MS else maxAgeMs)) return seen
            var wrong = false
            val jobs = lamps.filter { (quietUntil[it.id] ?: 0L) < now }.map { l -> l to pool.submit(Callable { read(l) }) }
            val m = LinkedHashMap<String, JSONObject>()
            jobs.forEach { (l, j) ->
                try { m[l.id] = j.get(4, TimeUnit.SECONDS) } catch (e: Exception) {
                    if (e is ExecutionException && e.cause is TapoLamp.WrongLogin) wrong = true
                    quietUntil[l.id] = SystemClock.elapsedRealtime() + AWAY_MS - 2_000L // no power or not here: do not wait for it every time
                }
            }
            wrongLogin = wrong && m.isEmpty()
            synchronized(memory) {
                // a lamp that was switched while we were looking: the new state counts
                m.keys.toList().forEach { id -> if ((changedAt[id] ?: 0L) >= now) seen[id]?.let { m[id] = it } }
                seen = m; seenAt = SystemClock.elapsedRealtime()
            }
            return m
        }
    }

    // ------------------------------------------------ one lamp
    private fun send(l: Lamp, method: String, params: JSONObject? = null): JSONObject {
        val a = auth ?: throw IOException("no login")
        val line = lines.getOrPut(l.id) { TapoLamp(l.ip, a) }
        val q = JSONObject().put("method", method).put("request_time_milis", System.currentTimeMillis()).put("terminal_uuid", prefs.deviceId)
        if (params != null) q.put("params", params)
        val r = JSONObject(line.ask(q.toString()))
        if (r.optInt("error_code", -1) != 0) throw IOException("lamp error ${r.optInt("error_code")}")
        return r.optJSONObject("result") ?: JSONObject()
    }

    private fun read(l: Lamp): JSONObject {
        val r = send(l, "get_device_info")
        val s = JSONObject().put("on", r.optBoolean("device_on")).put("brightness", r.optInt("brightness", 100).coerceIn(1, 100))
        val k = r.optInt("color_temp", 0)
        if (k > 0) s.put("k", k) else s.put("hs", JSONArray().put(r.optInt("hue", 0)).put(r.optInt("saturation", 100)))
        return s
    }

    private fun change(l: Lamp, on: Boolean, brightness: Int?, k: Int?, hs: Pair<Int, Int>?) {
        val p = JSONObject().put("device_on", on)
        if (on) {
            if (brightness != null) p.put("brightness", brightness.coerceIn(1, 100))
            if (hs != null) p.put("hue", hs.first.coerceIn(0, 360)).put("saturation", hs.second.coerceIn(0, 100)).put("color_temp", 0)
            else if (k != null) p.put("color_temp", k.coerceIn(2500, 6500))
        }
        send(l, "set_device_info", p)
        synchronized(memory) {
            changedAt[l.id] = SystemClock.elapsedRealtime()
            val s = JSONObject((seen[l.id] ?: JSONObject()).toString()).put("on", on)
            if (on && brightness != null) s.put("brightness", brightness)
            if (on && hs != null) { s.remove("k"); s.put("hs", JSONArray().put(hs.first).put(hs.second)) } else if (on && k != null) { s.remove("hs"); s.put("k", k) }
            if (!s.has("brightness")) s.put("brightness", 100)
            seen = seen + (l.id to s)
        }
    }

    // ------------------------------------------------ orders
    /** Carries out what Polaris answered. false = no lamp did it. */
    fun run(b64: String): Boolean {
        val a = try { JSONArray(String(Base64.decode(b64, Base64.DEFAULT))) } catch (_: Exception) { return false }
        val per = LinkedHashMap<String, MutableList<JSONObject>>()
        for (i in 0 until a.length()) a.optJSONObject(i)?.let { per.getOrPut(it.optString("id")) { mutableListOf() }.add(it) }
        val jobs = per.map { (id, l) -> pool.submit(Callable { l.forEach { order(id, it) }; true }) }
        val r = jobs.map { try { it.get(8, TimeUnit.SECONDS) } catch (_: Exception) { false } }
        if (r.any { !it }) { quietUntil.clear(); seenAt = 0L } // look again before the next answer
        return r.isEmpty() || r.any { it }
    }

    private fun order(id: String, o: JSONObject) {
        val l = lamps.firstOrNull { it.id == id } ?: throw IOException("unknown lamp")
        fades.remove(id)?.cancel(false)
        if (o.optBoolean("fade_stop")) return
        if (o.has("fade")) { fade(l, o.optLong("fade", 60L), o.optInt("from", 100)); return }
        val hs = o.optJSONArray("hs")
        change(l, o.optBoolean("on"), if (o.has("brightness")) o.optInt("brightness") else null, if (o.has("k")) o.optInt("k") else null,
            if (hs != null) hs.optInt(0) to hs.optInt(1) else null)
    }

    /** Polaris does not answer, but the lamps are here: simple changes still work. */
    fun direct(body: JSONObject): Boolean {
        if (body.has("preset") || fresh().isEmpty()) return false
        val ids = body.optJSONArray("id")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: listOf(body.optString("id"))
        val picked = lamps.filter { it.id in seen && ("all" in ids || it.id in ids) }
        val hs = if (body.has("hue")) body.optInt("hue") to body.optInt("sat", 100) else null
        var n = 0
        picked.forEach { l ->
            try {
                fades.remove(l.id)?.cancel(false)
                change(l, body.optBoolean("on", true), if (body.has("brightness")) body.optInt("brightness") else null,
                    if (body.has("color_temp_k")) body.optInt("color_temp_k") else null, hs)
                n++
            } catch (_: Exception) {}
        }
        return n > 0
    }

    /** Sleep timer: dims slowly and switches off. Stops when somebody changes the lamp. */
    private fun fade(l: Lamp, seconds: Long, from: Int) {
        val start = SystemClock.elapsedRealtime(); val end = start + seconds * 1000L
        var last = -1; var late = 0
        val step = (seconds / 60L).coerceIn(5L, 30L)
        fun stop() { fades.remove(l.id)?.cancel(false) }
        fades[l.id] = clock.scheduleWithFixedDelay({
            try {
                val now = SystemClock.elapsedRealtime()
                if (now >= end) { change(l, false, null, null, null); stop() }
                else {
                    val s = read(l); val b = s.optInt("brightness", 100)
                    if (!s.optBoolean("on") || (last > 0 && abs(b - last) > 4)) stop()
                    else {
                        val want = (from * (end - now) / (end - start).toDouble()).toInt().coerceAtLeast(1)
                        if (want < b) change(l, true, want, null, null)
                        last = minOf(want, b)
                    }
                }
            } catch (_: Exception) { if (SystemClock.elapsedRealtime() > end && ++late > 20) stop() }
        }, step, step, TimeUnit.SECONDS)
    }

    // ------------------------------------------------ Tapo login
    /** Tries the login at the lamps and keeps its derived key only if a lamp accepts it. [done] runs on a worker thread. */
    fun login(email: String, password: String, done: (Boolean, String) -> Unit) {
        side.execute {
            if (lamps.isEmpty()) { done(false, context.getString(R.string.lamps_unknown)); return@execute }
            var wrong = false
            for (mail in listOf(email.trim(), email.trim().lowercase()).distinct()) {
                val a = TapoLamp.authOf(mail, password)
                val names = lamps.filter { l ->
                    try { TapoLamp(l.ip, a).ask("{\"method\":\"get_device_info\"}"); true } catch (_: TapoLamp.WrongLogin) { wrong = true; false } catch (_: Exception) { false }
                }.map { it.name }
                if (names.isNotEmpty()) {
                    auth = a; prefs.lampLogin = close(a)
                    lines.clear(); quietUntil.clear(); seenAt = 0L; wrongLogin = false
                    fresh(0L)
                    done(true, context.getString(R.string.lamps_connected, names.joinToString(", ")))
                    return@execute
                }
            }
            done(false, context.getString(if (wrong) R.string.lamps_wrong else R.string.lamps_nobody))
        }
    }

    fun forget() {
        auth = null; prefs.lampLogin = ""
        fades.values.forEach { it.cancel(false) }; fades.clear(); lines.clear()
        seen = emptyMap(); seenAt = 0L; wrongLogin = false
    }

    private fun deviceKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return g.generateKey()
    }

    private fun close(a: ByteArray): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, deviceKey())
        val text = c.doFinal(a)
        return Base64.encodeToString(c.iv + text, Base64.NO_WRAP)
    }

    private fun open(s: String): ByteArray? = try {
        if (s.isBlank()) null else {
            val b = Base64.decode(s, Base64.DEFAULT)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, deviceKey(), GCMParameterSpec(128, b, 0, 12))
            c.doFinal(b, 12, b.size - 12)
        }
    } catch (_: Exception) { null }

    private companion object {
        const val ALIAS = "qp_lamps"
        const val AWAY_MS = 30_000L
        /** only addresses of home networks */
        val LOCAL = Regex("(?:192\\.168|10\\.\\d{1,3}|172\\.(?:1[6-9]|2\\d|3[01]))\\.\\d{1,3}\\.\\d{1,3}")
    }
}
