package ir.musictag.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

class HttpResponse(val code: Int, val body: ByteArray) {
    val text: String get() = String(body, Charsets.UTF_8)
}

object Http {
    var userAgent = "MusicTagFixer/1.16 (Android)"

    fun request(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
        timeoutMs: Int = 20000,
        maxBytes: Int = 12 * 1024 * 1024,
    ): HttpResponse {
        var current = url
        repeat(5) {
            CancelToken.checkCurrent()
            val conn = URL(current).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.requestMethod = method
            conn.setRequestProperty("User-Agent", userAgent)
            for ((k, v) in headers) conn.setRequestProperty(k, v)
            val token = CancelToken.current()
            var keepAlive = false
            val result: HttpResponse? = try {
                val r = if (token != null) token.withHook({ conn.disconnect() }) { exchange(conn, body, maxBytes) }
                else exchange(conn, body, maxBytes)
                // Only reuse the socket when the response stream was cleanly read and closed.
                keepAlive = r != null
                r
            } catch (e: IOException) {
                CancelToken.checkCurrent() // a cancel-triggered disconnect surfaces as IOException
                throw e
            } finally {
                if (!keepAlive) conn.disconnect()
            }
            if (result != null) return result
            current = URL(URL(current), conn.getHeaderField("Location")).toString()
        }
        throw IOException("too many redirects")
    }

    /** Returns null for a redirect (Location header is read by the caller). */
    private fun exchange(conn: HttpURLConnection, body: ByteArray?, maxBytes: Int): HttpResponse? {
        if (body != null) {
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(body.size)
            conn.outputStream.use { it.write(body) }
        }
        val code = conn.responseCode
        if (code in 300..399 && conn.getHeaderField("Location") != null) return null
        val raw: InputStream? = if (code >= 400) conn.errorStream else conn.inputStream
        val stream = if (raw != null && "gzip".equals(conn.contentEncoding, true)) GZIPInputStream(raw) else raw
        val bytes = stream?.use { readLimited(it, maxBytes) } ?: ByteArray(0)
        return HttpResponse(code, bytes)
    }

    private fun readLimited(input: InputStream, max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            CancelToken.checkCurrent()
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > max) throw IOException("response too large")
        }
        return out.toByteArray()
    }
}
