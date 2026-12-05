package moe.shizuku.manager.utils

import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * Lightweight `HttpURLConnection` wrapper for plain GET requests.
 *
 * Replaces `com.squareup.okhttp3:okhttp` + `okio` (424 classes / 1.1 MB) whose only callers were `UpdateHelper` and
 * `ModuleCatalog`. Handles 301/302/303/307/308 redirects explicitly (including cross-host / 307 / 308 which
 * `HttpURLConnection` does not follow automatically).
 */
internal object SimpleHttp {

    private const val MAX_REDIRECTS = 5

    class Response(
        private val connection: HttpURLConnection,
        val code: Int,
    ) : Closeable {
        val isSuccessful: Boolean
            get() = code in 200..299

        fun header(name: String): String? = connection.getHeaderField(name)

        fun byteStream(): InputStream =
            if (isSuccessful) connection.inputStream else connection.errorStream ?: ByteArrayInputStream(ByteArray(0))

        fun string(): String = byteStream().bufferedReader(Charsets.UTF_8).use { it.readText() }

        fun bytes(): ByteArray = byteStream().use { it.readBytes() }

        override fun close() {
            runCatching { connection.inputStream?.close() }
            runCatching { connection.errorStream?.close() }
            connection.disconnect()
        }
    }

    fun get(
        url: String,
        headers: Map<String, String> = emptyMap(),
        connectTimeoutMs: Int = 15_000,
        readTimeoutMs: Int = 30_000,
    ): Response {
        var current = url
        repeat(MAX_REDIRECTS + 1) { hop ->
            val conn =
                (URL(current).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = connectTimeoutMs
                    readTimeout = readTimeoutMs
                    for ((k, v) in headers) setRequestProperty(k, v)
                }
            val code =
                try {
                    conn.responseCode
                } catch (e: IOException) {
                    conn.disconnect()
                    throw e
                }
            if (code in setOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank() || hop == MAX_REDIRECTS) {
                    throw IOException("HTTP $code redirect without valid Location for $current")
                }
                current = URI(current).resolve(location).toString()
            } else {
                return Response(conn, code)
            }
        }
        throw IOException("Too many redirects for $url")
    }
}
