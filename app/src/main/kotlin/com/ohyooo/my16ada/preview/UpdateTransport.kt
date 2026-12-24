package com.ohyooo.my16ada.preview

import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException

internal object LocalServerEndpoints {
    val hosts = listOf("logserver.local", "10.0.0.5")
    const val PORT = 8080
}

internal const val UPDATE_APK_MIME = "application/vnd.android.package-archive"

internal data class UpdateOffer(val url: URI, val versionCode: Int)

internal enum class UpdateIssue {
    NETWORK, TIMEOUT, RESPONSE, LINK, MISSING, SIZE, INCOMPLETE, STORAGE, VERSION
}

internal class UpdateException(val issue: UpdateIssue, val status: Int? = null) : IOException(issue.name)

internal object UpdateTransport {
    private const val PATH = "/upgrade"
    private const val APK_PATH = "/upgrade/apk"
    private const val LINK_LIMIT = 4_096L
    private const val APK_LIMIT = 64L * 1024 * 1024
    private const val PROGRESS_STEP = 256L * 1024
    private const val PROGRESS_INTERVAL_MS = 250L
    private const val IO_TIMEOUT_MS = 5_000
    private const val CHECK_LIMIT_MS = 10_000L
    private const val DOWNLOAD_LIMIT_MS = 120_000L
    private val versionQuery = Regex("v=([0-9]+)")

    fun endpoint(version: Int): URI = endpoint(LocalServerEndpoints.hosts.first(), PATH, "v=$version")

    fun parseOffer(origin: URI, body: String): UpdateOffer? {
        val ref = body.trim()
        if (ref.isEmpty()) return null
        val link = try { origin.resolve(ref) } catch (_: IllegalArgumentException) { return null }
        if (!onAllowedService(link) || link.rawPath != APK_PATH) return null
        val version = versionQuery.matchEntire(link.rawQuery.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
            ?: return null
        return UpdateOffer(link, version)
    }

    fun check(version: Int): UpdateOffer? = get(endpoint(version), "text/plain") { conn, response ->
        when (response) {
            HttpURLConnection.HTTP_NO_CONTENT -> null
            HttpURLConnection.HTTP_OK -> {
                val body = ByteArrayOutputStream()
                if (conn.inputStream.use { copy(it, body, LINK_LIMIT, CHECK_LIMIT_MS) } == 0L)
                    throw UpdateException(UpdateIssue.LINK)
                parseOffer(conn.url.toURI(), body.toString("UTF-8")) ?: throw UpdateException(UpdateIssue.LINK)
            }
            else -> throw UpdateException(UpdateIssue.RESPONSE, response)
        }
    }

    fun download(offer: UpdateOffer, file: File, progress: (Long, Long?) -> Unit): Long {
        if (parseOffer(offer.url, offer.url.toString()) != offer) throw UpdateException(UpdateIssue.LINK)
        return get(offer.url, UPDATE_APK_MIME) { conn, response ->
            if (response == HttpURLConnection.HTTP_NOT_FOUND) throw UpdateException(UpdateIssue.MISSING, response)
            if (response != HttpURLConnection.HTTP_OK) throw UpdateException(UpdateIssue.RESPONSE, response)
            val header = conn.getHeaderField("Content-Length")
            val length = header?.toLongOrNull()
            if (header != null && (length == null || length <= 0L)) throw UpdateException(UpdateIssue.INCOMPLETE)
            if (length != null && length > APK_LIMIT) throw UpdateException(UpdateIssue.SIZE)
            progress(0L, length)
            var last = 0L
            var lastProgressAt = SystemClock.elapsedRealtime()
            val count = conn.inputStream.use { input ->
                val out = try { file.outputStream() } catch (_: IOException) {
                    throw UpdateException(UpdateIssue.STORAGE)
                }
                out.use {
                    copy(input, out, APK_LIMIT, DOWNLOAD_LIMIT_MS) { bytes ->
                        if (bytes - last >= PROGRESS_STEP) {
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastProgressAt >= PROGRESS_INTERVAL_MS) {
                                progress(bytes, length)
                                last = bytes
                                lastProgressAt = now
                            }
                        }
                    }
                }
            }
            if (count == 0L || (length != null && count != length) || file.length() != count)
                throw UpdateException(UpdateIssue.INCOMPLETE)
            if (count != last) progress(count, length)
            count
        }
    }

    private fun endpoint(host: String, path: String, query: String?): URI =
        URI("http", null, host, LocalServerEndpoints.PORT, path, query, null)

    private fun onAllowedService(uri: URI): Boolean = !uri.isOpaque &&
        uri.scheme.equals("http", ignoreCase = true) && uri.port == LocalServerEndpoints.PORT &&
        uri.rawUserInfo == null && uri.rawFragment == null &&
        LocalServerEndpoints.hosts.any { it.equals(uri.host, ignoreCase = true) }

    private fun <T> get(primary: URI, accept: String, read: (HttpURLConnection, Int) -> T): T {
        check(onAllowedService(primary))
        var target = primary
        while (true) {
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
            val conn = target.toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection
            try {
                conn.requestMethod = "GET"
                conn.instanceFollowRedirects = false
                conn.useCaches = false
                conn.connectTimeout = IO_TIMEOUT_MS
                conn.readTimeout = IO_TIMEOUT_MS
                conn.setRequestProperty("Accept", accept)
                conn.setRequestProperty("Accept-Encoding", "identity")
                conn.setRequestProperty("Connection", "close")
                try { conn.connect() } catch (e: IOException) {
                    if (!target.host.equals(LocalServerEndpoints.hosts.first(), ignoreCase = true) ||
                        (e !is UnknownHostException && e !is SocketException && e !is SocketTimeoutException)) throw e
                    target = endpoint(LocalServerEndpoints.hosts.last(), primary.rawPath, primary.rawQuery)
                    continue
                }
                val response = conn.responseCode
                if (response !in 100..599) throw UpdateException(UpdateIssue.RESPONSE)
                return read(conn, response)
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun copy(input: InputStream, output: OutputStream, limit: Long, limitMs: Long,
        report: ((Long) -> Unit)? = null): Long {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        val starts = SystemClock.elapsedRealtime()
        var count = 0L
        while (true) {
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
            if (SystemClock.elapsedRealtime() - starts >= limitMs) throw UpdateException(UpdateIssue.TIMEOUT)
            val read = input.read(buffer)
            if (read == -1) return count
            count += read
            if (count > limit) throw UpdateException(UpdateIssue.SIZE)
            try { output.write(buffer, 0, read) } catch (_: IOException) {
                throw UpdateException(UpdateIssue.STORAGE)
            }
            report?.invoke(count)
        }
    }
}
