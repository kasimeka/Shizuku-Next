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
    private const val HTTP_TEMPORARY_REDIRECT = 307
    private const val HTTP_PERMANENT_REDIRECT = 308
    private val REDIRECT_CODES =
        setOf(
            HttpURLConnection.HTTP_MOVED_PERM,
            HttpURLConnection.HTTP_MOVED_TEMP,
            HttpURLConnection.HTTP_SEE_OTHER,
            HTTP_TEMPORARY_REDIRECT,
            HTTP_PERMANENT_REDIRECT,
        )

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
        repeat(MAX_REDIRECTS + 1) {
            val conn =
                (URL(current).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = connectTimeoutMs
                    readTimeout = readTimeoutMs
                    for ((k, v) in headers) setRequestProperty(k, v)
                }
            val code = conn.responseCodeOrDisconnect()
            if (code !in REDIRECT_CODES) return Response(conn, code)

            val location = conn.getHeaderField("Location")
            conn.disconnect()
            if (location.isNullOrBlank()) throw IOException("HTTP $code redirect without a Location for $current")
            current = URI(current).resolve(location).toString()
        }
        throw IOException("Too many redirects for $url")
    }

    private fun HttpURLConnection.responseCodeOrDisconnect(): Int =
        try {
            responseCode
        } catch (e: IOException) {
            disconnect()
            throw e
        }
}
