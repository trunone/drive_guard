package com.github.trunone.drive_guard.opendata

import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.GZIPInputStream

/** Small dependency-free HTTP helper for the open-data clients (HTTPS, gzip bodies, form POST). */
object OpenDataHttp {
    const val USER_AGENT = "DriveGuard/0.1 (Android; open-data driver HUD)"
    private const val DEFAULT_TIMEOUT_MS = 15000
    private const val LONG_TIMEOUT_MS = 25000

    fun openStream(
        url: String,
        timeoutMs: Int = DEFAULT_TIMEOUT_MS,
        headers: Map<String, String> = emptyMap()
    ): InputStream {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "*/*")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        val code = try {
            conn.responseCode
        } catch (e: IOException) {
            conn.disconnect()
            throw e
        }
        if (code !in 200..299) {
            conn.disconnect()
            throw IOException("HTTP $code")
        }
        val raw = BufferedInputStream(conn.inputStream, 32 * 1024)
        return maybeGunzip(raw)
    }

    private fun maybeGunzip(raw: InputStream): InputStream {
        val pushback = if (raw is PushbackInputStream) raw else PushbackInputStream(raw, 2)
        val b1 = pushback.read()
        val b2 = pushback.read()
        if (b2 >= 0) pushback.unread(b2)
        if (b1 >= 0) pushback.unread(b1)
        return if (b1 == 0x1f && b2 == 0x8b) GZIPInputStream(pushback, 32 * 1024) else pushback
    }

    fun getText(url: String, timeoutMs: Int = DEFAULT_TIMEOUT_MS, headers: Map<String, String> = emptyMap()): String =
        openStream(url, timeoutMs, headers).use { it.readBytes().toString(Charsets.UTF_8) }

    fun postForm(url: String, form: Map<String, String>, timeoutMs: Int = LONG_TIMEOUT_MS): String {
        val body = form.entries.joinToString("&") { (k, v) -> enc(k) + "=" + enc(v) }.toByteArray(Charsets.UTF_8)
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            setRequestProperty("Accept", "*/*")
            setFixedLengthStreamingMode(body.size)
        }
        conn.outputStream.use { it.write(body) }
        val code = conn.responseCode
        if (code !in 200..299) {
            conn.disconnect()
            throw IOException("HTTP $code")
        }
        return maybeGunzip(BufferedInputStream(conn.inputStream, 16 * 1024)).use { it.readBytes().toString(Charsets.UTF_8) }
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}
