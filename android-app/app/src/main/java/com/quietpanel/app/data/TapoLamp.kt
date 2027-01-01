package com.quietpanel.app.data

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Talks with one Tapo lamp directly in its own Wi-Fi ("KLAP", version 2: the lamp proves that it knows the login, then
 * every message is encrypted and signed). [auth] is made from the Tapo login by [authOf]; the login itself is not kept.
 * Plain socket instead of the web client of the app, so that nothing of Polaris (address, token) can ever reach the lamp.
 * No Android code, so it can be tested alone.
 */
class TapoLamp(val ip: String, private val auth: ByteArray, private val port: Int = 80) {
    class WrongLogin : IOException("The Tapo login does not fit this lamp")
    private class SessionGone : IOException("session ended")

    private var key = ByteArray(0)
    private var iv = ByteArray(0)
    private var sig = ByteArray(0)
    private var seq = 0
    private var cookie = ""
    private var until = 0L
    private val random = SecureRandom()

    /** Sends one JSON request and returns the JSON answer. */
    @Synchronized
    fun ask(json: String): String {
        var again = true
        while (true) {
            try {
                if (System.nanoTime() > until || until == 0L) greet()
                return talk(json)
            } catch (e: WrongLogin) {
                until = 0L; throw e
            } catch (e: IOException) {
                until = 0L
                if (!again || (e !is SessionGone && e !is java.net.SocketException)) throw e
                again = false // the lamp forgets old sessions, for example after a power cut: greet once more
            }
        }
    }

    private fun greet() {
        val mine = ByteArray(16).also { random.nextBytes(it) }
        cookie = ""
        val a = post("/app/handshake1", mine)
        if (a.code != 200 || a.body.size != 48) throw IOException("The lamp answered ${a.code}")
        val theirs = a.body.copyOfRange(0, 16)
        if (!MessageDigest.isEqual(a.body.copyOfRange(16, 48), sha256(mine, theirs, auth))) throw WrongLogin()
        cookie = a.cookie
        val b = post("/app/handshake2", sha256(theirs, mine, auth))
        if (b.code != 200) throw IOException("The lamp answered ${b.code}")
        key = sha256("lsk".toByteArray(), mine, theirs, auth).copyOf(16)
        val v = sha256("iv".toByteArray(), mine, theirs, auth)
        iv = v.copyOf(12)
        seq = ByteBuffer.wrap(v, 28, 4).int
        sig = sha256("ldk".toByteArray(), mine, theirs, auth).copyOf(28)
        until = System.nanoTime() + 3600L * 1_000_000_000L // sessions of the lamp last a day, one hour is safe
    }

    private fun talk(json: String): String {
        seq += 1
        val n = ByteBuffer.allocate(4).putInt(seq).array()
        val text = aes(Cipher.ENCRYPT_MODE, n).doFinal(json.toByteArray())
        val r = post("/app/request?seq=$seq", sha256(sig, n, text) + text)
        if (r.code == 403 || r.code == 401) throw SessionGone()
        if (r.code != 200) throw IOException("The lamp answered ${r.code}")
        if (r.body.size < 48 || (r.body.size - 32) % 16 != 0) throw SessionGone()
        val answer = r.body.copyOfRange(32, r.body.size)
        if (!MessageDigest.isEqual(r.body.copyOf(32), sha256(sig, n, answer))) throw IOException("The answer of the lamp is not genuine")
        return String(aes(Cipher.DECRYPT_MODE, n).doFinal(answer))
    }

    private fun aes(mode: Int, n: ByteArray): Cipher {
        val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
        c.init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(iv + n))
        return c
    }

    private class Answer(val code: Int, val cookie: String, val body: ByteArray)

    private fun post(path: String, body: ByteArray): Answer = Socket().use { s ->
        s.connect(InetSocketAddress(ip, port), CONNECT_MS)
        s.soTimeout = READ_MS
        val head = "POST $path HTTP/1.1\r\nHost: $ip\r\nContent-Type: application/octet-stream\r\nContent-Length: ${body.size}\r\n" +
            (if (cookie.isBlank()) "" else "Cookie: $cookie\r\n") + "Connection: close\r\n\r\n"
        s.getOutputStream().apply { write(head.toByteArray() + body); flush() }
        read(s.getInputStream().buffered())
    }

    private fun read(inp: InputStream): Answer {
        fun line(): String {
            val b = ByteArrayOutputStream()
            while (true) {
                val c = inp.read()
                if (c < 0) { if (b.size() == 0) throw java.net.SocketException("no answer"); break }
                if (c == 10) break
                if (c != 13) b.write(c)
                if (b.size() > 4000) throw IOException("strange answer")
            }
            return b.toString()
        }
        val code = line().split(' ').getOrNull(1)?.toIntOrNull() ?: throw IOException("strange answer")
        var size = -1; var cook = ""
        while (true) {
            val l = line(); if (l.isEmpty()) break
            val name = l.substringBefore(':').trim().lowercase(); val value = l.substringAfter(':').trim()
            if (name == "content-length") size = value.toIntOrNull() ?: -1
            if (name == "set-cookie") Regex("TP_SESSIONID=[^; ]+").find(value)?.let { cook = it.value }
        }
        if (size > MAX_BYTES) throw IOException("strange answer")
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (size < 0 || out.size() < size) {
            val n = inp.read(buf, 0, if (size < 0) buf.size else minOf(buf.size, size - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_BYTES) throw IOException("strange answer")
        }
        if (size >= 0 && out.size() < size) throw IOException("the answer was cut off")
        return Answer(code, cook, out.toByteArray())
    }

    companion object {
        private const val CONNECT_MS = 900
        private const val READ_MS = 2500
        private const val MAX_BYTES = 64 * 1024

        fun authOf(email: String, password: String): ByteArray = sha256(hash("SHA-1", email.toByteArray()), hash("SHA-1", password.toByteArray()))
        private fun hash(kind: String, vararg p: ByteArray): ByteArray = MessageDigest.getInstance(kind).run { p.forEach { update(it) }; digest() }
        private fun sha256(vararg p: ByteArray) = hash("SHA-256", *p)
    }
}
