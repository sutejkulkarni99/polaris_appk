package com.quietpanel.app.data

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Speech models that Polaris hands out after linking, so that the app itself stays small.
 * Downloads only without a data limit (Wi-Fi), continues after a break, checks every file, and keeps the old
 * version until the new one is complete. Until a package is there, everything runs through Polaris.
 */
class PackageStore(
    private val context: Context,
    private val prefs: PanelPrefs,
    private val http: OkHttpClient,
    private val baseUrl: () -> String
) {
    private val worker = Executors.newSingleThreadExecutor()
    private val root = File(context.filesDir, "packages")
    @Volatile private var busy = false
    @Volatile private var lastLookMs = 0L
    /** short text for the settings, empty = nothing going on */
    @Volatile var progress: String = ""
        private set

    /** Folder of the newest complete package of this kind ("ear", "wake"), or null. */
    fun folder(kind: String): File? = root.listFiles()
        ?.filter { it.isDirectory && it.name.startsWith("$kind-") && !it.name.endsWith(".part") && File(it, OK).exists() }
        ?.maxByOrNull { File(it, OK).lastModified() }

    fun memoryGb(): Double {
        val mi = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
        return mi.totalMem / 1024.0 / 1024.0 / 1024.0
    }

    /** [want] = the kinds this device needs. [changed] runs (on a worker thread) when a new package is ready. */
    fun sync(want: Set<String>, now: Boolean = false, changed: (String) -> Unit) {
        val t = System.currentTimeMillis()
        if (busy || want.isEmpty() || baseUrl().isBlank()) return
        if (!now && t - lastLookMs < (if (want.all { folder(it) != null }) LOOK_MS else RETRY_MS)) return
        lastLookMs = t; busy = true
        worker.execute {
            try { look(want, changed) } catch (e: Exception) { progress = "waiting: " + (e.message ?: e.javaClass.simpleName).take(60) } finally { busy = false }
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun device() = "device_id=" + enc(prefs.deviceId)

    private fun look(want: Set<String>, changed: (String) -> Unit) {
        val body = http.newCall(Request.Builder().url(baseUrl() + "/api/panel/packages?" + device()).build()).execute().use { r ->
            if (!r.isSuccessful) { progress = ""; return }
            r.body?.string().orEmpty()
        }
        val list = JSONObject(body).optJSONArray("packages") ?: return
        for (i in 0 until list.length()) {
            val p = list.optJSONObject(i) ?: continue
            val kind = p.optString("kind")
            if (kind !in want || !fits(p)) continue
            val dir = File(root, kind + "-" + p.optString("version").filter { it.isLetterOrDigit() || it == '_' })
            if (File(dir, OK).exists()) continue
            if (isLimited()) { progress = "waiting for Wi-Fi"; return }
            if (load(p, kind, dir)) {
                root.listFiles()?.filter { it.name.startsWith("$kind-") && it != dir }?.forEach { it.deleteRecursively() }
                progress = ""
                changed(kind)
            }
        }
    }

    private fun fits(p: JSONObject): Boolean {
        val n = p.optJSONObject("needs") ?: return true
        if (n.optInt("bits", 32) == 64 && Build.SUPPORTED_64_BIT_ABIS.isEmpty()) return false
        if (memoryGb() < n.optDouble("ram_gb", 0.0)) return false
        root.mkdirs()
        return root.usableSpace > p.optLong("bytes") * 2 + 300_000_000L
    }

    /** Tailscale can look like a connection with a data limit although the panel is on Wi-Fi, so the real networks are asked too. */
    @Suppress("DEPRECATION")
    private fun isLimited(): Boolean = try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        cm.isActiveNetworkMetered && cm.allNetworks.none { n ->
            val c = cm.getNetworkCapabilities(n)
            c != null && (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) &&
                !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        }
    } catch (_: Exception) { true }

    private fun load(p: JSONObject, kind: String, dir: File): Boolean {
        val part = File(root, dir.name + ".part").apply { mkdirs() }
        val files = p.optJSONArray("files") ?: return false
        val all = p.optLong("bytes").coerceAtLeast(1L)
        var before = 0L
        for (i in 0 until files.length()) {
            val f = files.optJSONObject(i) ?: return false
            val name = f.optString("name"); val size = f.optLong("bytes"); val sum = f.optString("sha256")
            if (name.isBlank() || name.contains("..") || name.startsWith("/")) return false
            val out = File(part, name).apply { parentFile?.mkdirs() }
            if (out.length() > size) out.delete()
            if (out.length() < size) {
                val have = out.length()
                val url = baseUrl() + "/api/panel/packages/" + enc(p.optString("id")) + "/" + enc(p.optString("version")) + "/" + name.split('/').joinToString("/") { enc(it) } + "?" + device()
                val req = Request.Builder().url(url).apply { if (have > 0) header("Range", "bytes=$have-") }.build()
                http.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) { progress = "waiting: HTTP ${r.code}"; return false }
                    val goOn = have > 0 && r.code == 206
                    val inp = r.body?.byteStream() ?: return false
                    FileOutputStream(out, goOn).use { o ->
                        val buf = ByteArray(128 * 1024); var at = before + if (goOn) have else 0L
                        while (true) {
                            val n = inp.read(buf); if (n < 0) break
                            o.write(buf, 0, n); at += n
                            progress = "$kind ${(at * 100 / all).coerceIn(0, 100)} %"
                        }
                    }
                }
            }
            if (out.length() != size || hash(out) != sum) { out.delete(); progress = "one file was damaged, trying again later"; return false }
            before += size
        }
        dir.deleteRecursively()
        if (!part.renameTo(dir)) return false
        File(dir, OK).writeText(p.optString("version"))
        return true
    }

    private fun hash(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val b = ByteArray(128 * 1024); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val OK = ".ok"
        const val LOOK_MS = 6 * 3600_000L
        const val RETRY_MS = 90_000L
    }
}
