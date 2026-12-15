package com.quietpanel.gesturelab

import android.util.Log
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Uploads (zip per run), status polling and wireless logging to Polaris. Failed uploads are kept on disk. */
class Net(private val prefs: Prefs, private val pendingDir: File) {
    private val io = Executors.newSingleThreadExecutor()
    private val logIo = Executors.newSingleThreadExecutor()
    private val logBuf = StringBuilder()
    private val tf = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun base() = prefs.serverUrl.trim().trimEnd('/')

    fun zip(files: Map<String, ByteArray>): ByteArray {
        val bo = ByteArrayOutputStream()
        ZipOutputStream(bo).use { z ->
            for ((name, data) in files) {
                z.putNextEntry(ZipEntry(name)); z.write(data); z.closeEntry()
            }
        }
        return bo.toByteArray()
    }

    private fun post(url: String, body: ByteArray, type: String): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.doOutput = true
            c.connectTimeout = 10000; c.readTimeout = 60000
            c.setRequestProperty("Content-Type", type)
            c.setFixedLengthStreamingMode(body.size)
            c.outputStream.use { it.write(body) }
            val code = c.responseCode
            val txt = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            return code to txt
        } finally { c.disconnect() }
    }

    fun get(path: String): Pair<Int, String> {
        var c: HttpURLConnection? = null
        return try {
            val cc = URL(base() + path).openConnection() as HttpURLConnection
            c = cc
            cc.connectTimeout = 8000; cc.readTimeout = 20000
            val code = cc.responseCode
            val txt = (if (code < 400) cc.inputStream else cc.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            code to txt
        } catch (e: Exception) {
            -1 to (e.message ?: "error")
        } finally {
            c?.disconnect()
        }
    }

    /** Upload a zip; on failure save it to pendingDir. Callback on the network thread. */
    fun upload(session: String, run: String, kind: String, zipBytes: ByteArray, done: (Boolean, String) -> Unit) {
        io.execute {
            val url = base() + "/api/gesturelab/upload?session=" + enc(session) + "&run=" + enc(run) + "&kind=" + enc(kind)
            val (code, txt) = try { post(url, zipBytes, "application/zip") } catch (e: Exception) { -1 to (e.message ?: "error") }
            if (code == 200) {
                done(true, "uploaded $run")
            } else {
                try {
                    pendingDir.mkdirs()
                    File(pendingDir, "$session~$run~$kind.zip").writeBytes(zipBytes)
                } catch (_: Exception) {}
                done(false, "upload failed ($code) $run: ${txt.take(120)}")
            }
        }
    }

    fun pendingCount(): Int = pendingDir.listFiles()?.size ?: 0

    fun retryPending(done: (Int, Int) -> Unit) {
        io.execute {
            var ok = 0; var fail = 0
            for (f in pendingDir.listFiles() ?: emptyArray()) {
                val parts = f.name.removeSuffix(".zip").split("~")
                if (parts.size != 3) continue
                val url = base() + "/api/gesturelab/upload?session=" + enc(parts[0]) + "&run=" + enc(parts[1]) + "&kind=" + enc(parts[2])
                val code = try { post(url, f.readBytes(), "application/zip").first } catch (_: Exception) { -1 }
                if (code == 200) { f.delete(); ok++ } else fail++
            }
            done(ok, fail)
        }
    }

    /** Wireless log: Log.i + batched POST to Polaris every few seconds. */
    fun log(msg: String) {
        Log.i("GestureLab", msg)
        synchronized(logBuf) { logBuf.append(tf.format(Date())).append(' ').append(prefs.deviceId).append(' ').append(msg).append('\n') }
    }

    fun flushLog() {
        val body: String
        synchronized(logBuf) { if (logBuf.isEmpty()) return; body = logBuf.toString(); logBuf.setLength(0) }
        logIo.execute {
            try { post(base() + "/api/gesturelab/log?device_id=" + enc(prefs.deviceId), body.toByteArray(), "text/plain") } catch (_: Exception) {}
        }
    }

    fun status(session: String, done: (JSONObject?) -> Unit) {
        io.execute {
            val (code, txt) = get("/api/gesturelab/status/" + enc(session))
            done(if (code == 200) try { JSONObject(txt) } catch (_: Exception) { null } else null)
        }
    }
}
