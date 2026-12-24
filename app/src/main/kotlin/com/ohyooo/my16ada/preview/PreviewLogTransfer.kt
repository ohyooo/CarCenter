package com.ohyooo.my16ada.preview

import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.UUID
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal const val PREVIEW_UPLOAD_REPORT_PREFIX = "upload_report_"
internal val previewLogName = Regex("(?:[0-9]{8}-[0-9]{4}-[0-9]+|(?:one_key_tests_|$PREVIEW_UPLOAD_REPORT_PREFIX)[0-9]{8}-[0-9]{6}-[0-9]{3}(?:-[0-9]+)?)[.]log")
private val previewLogSession = Regex("[0-9]{8}-[0-9]{6}-[0-9]{3}(?:-[0-9]+)?")
private val previewLogHost = Regex("[A-Za-z0-9.\\[\\]:-]{1,253}")
internal const val PREVIEW_LOG_FILE_BYTES = 4L * 1024 * 1024
internal const val PREVIEW_LOG_PARALLEL_UPLOADS = 8

internal data class PreviewTransfer(val accepted: Boolean, val diagnostics: String, val receiptUnconfirmed: Boolean = false)


internal class PreviewTransferCancellation {
    private val lock = Any()
    private val open = mutableSetOf<HttpURLConnection>()
    @Volatile var stopped = false
        private set

    fun check() {
        if (stopped) throw InterruptedIOException("Log upload cancelled")
    }

    fun attach(connection: HttpURLConnection) = synchronized(lock) {
        check()
        open += connection
    }

    fun detach(connection: HttpURLConnection) = synchronized(lock) { open -= connection }

    fun cancel() {
        val closing = synchronized(lock) {
            stopped = true
            open.toList()
        }
        if (closing.isNotEmpty()) Thread({
            closing.forEach { it.disconnect() }
        }, "CarCenter-LogCancel").start()
    }
}


internal class PreviewLogTransfer(
    private val endpoints: () -> List<URL> = {
        LocalServerEndpoints.hosts.map { URL("http", it, LocalServerEndpoints.PORT, "/log") }
    },
) {
    fun upload(root: File, name: String, sealedSize: Long, cancellation: PreviewTransferCancellation? = null): PreviewTransfer {
        val file = File(root, name)
        val started = System.nanoTime()
        fun elapsed(from: Long, to: Long) = (to - from).coerceAtLeast(0L) / 1_000_000L
        fun local(result: String): String {
            val duration = elapsed(started, System.nanoTime())
            return "stage=LOCAL_FILE start_ms=0 end_ms=$duration duration_ms=$duration status=none result=$result"
        }
        return try {
            cancellation?.check()
            val directory = root.canonicalFile
            if (!previewLogName.matches(name) || !previewLogSession.matches(root.name) ||
                file.canonicalFile.parentFile != directory || !file.isFile ||
                sealedSize !in 1L..PREVIEW_LOG_FILE_BYTES || file.length() != sealedSize) {
                return PreviewTransfer(false, local("INVALID_SEALED_FILE"))
            }
            val targets = endpoints()
            val traces = mutableListOf<String>()
            val boundary = UUID.randomUUID().toString()
            val prefix = ("--$boundary\r\nContent-Disposition: form-data; name=\"start\"\r\n\r\n${root.name}\r\n" +
                "--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$name\"\r\n" +
                "Content-Type: application/octet-stream\r\n\r\n").toByteArray(Charsets.UTF_8)
            val suffix = "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)
            for ((index, target) in targets.withIndex()) {
                var phase = "PREPARE"
                var phaseStarted = System.nanoTime()
                var code: Int? = null
                var connection: HttpURLConnection? = null
                var sendDeadline: Long? = null
                fun deadlinePassed() = sendDeadline?.let { System.nanoTime() - it >= 0L } == true
                fun checkDeadline() {
                    cancellation?.check()
                    if (deadlinePassed()) throw SocketTimeoutException("Log POST deadline exceeded")
                }
                val address = target.host.takeIf(previewLogHost::matches)?.let { "$it:${target.port}" } ?: "unavailable"
                fun record(now: Long, outcome: String) {
                    traces += "stage=$phase result=$outcome status=${code ?: "none"} " +
                        "duration_ms=${elapsed(phaseStarted, now)} start_ms=${elapsed(started, phaseStarted)} " +
                        "end_ms=${elapsed(started, now)} endpoint_attempt=${index + 1} target=$address"
                }
                fun begin(next: String) {
                    val now = System.nanoTime()
                    record(now, "OK")
                    phase = next
                    phaseStarted = now
                }
                try {
                    cancellation?.check()
                    require(target.protocol == "http" && target.path == "/log" && target.query == null && target.userInfo == null)
                    file.inputStream().use { input ->
                        check(input.channel.size() == sealedSize)
                        val http = (target.openConnection(Proxy.NO_PROXY) as HttpURLConnection).also { connection = it }
                        cancellation?.attach(http)
                        http.requestMethod = "POST"
                        http.instanceFollowRedirects = false
                        http.useCaches = false
                        http.connectTimeout = 5_000
                        http.readTimeout = 10_000
                        http.doOutput = true
                        http.setRequestProperty("Connection", "close")
                        http.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                        http.setFixedLengthStreamingMode((prefix.size + sealedSize + suffix.size).toInt())
                        begin("CONNECT")
                        http.connect()
                        begin("SEND")
                        val limit = phaseStarted + TimeUnit.MILLISECONDS.toNanos(SEND_DEADLINE_MS)
                        sendDeadline = limit

                        val timer = sendTimers.schedule(Runnable { http.disconnect() }, (limit - System.nanoTime()).coerceAtLeast(0L),
                            TimeUnit.NANOSECONDS)
                        try {
                            checkDeadline()
                            http.outputStream.use { output ->
                                output.write(prefix)
                                var remaining = sealedSize
                                val buffer = ByteArray(8 * 1024)
                                while (remaining > 0L) {
                                    checkDeadline()
                                    val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                                    if (read <= 0) throw IOException("Sealed file changed")
                                    output.write(buffer, 0, read)
                                    remaining -= read
                                }
                                checkDeadline()
                                output.write(suffix)
                            }
                            begin("WAIT_HTTP")
                            checkDeadline()
                            code = http.responseCode.takeIf { it in 100..599 }
                        } finally {
                            if (timer.cancel(false)) sendTimers.purge()
                        }
                    }
                    record(System.nanoTime(), when (code) {
                        HttpURLConnection.HTTP_OK -> "OK"
                        null -> if (deadlinePassed()) "TOTAL_TIMEOUT" else "NO_HTTP_STATUS"
                        else -> "HTTP_ERROR"
                    })
                    return PreviewTransfer(code == HttpURLConnection.HTTP_OK, traces.joinToString("\n"), receiptUnconfirmed = code == null)
                } catch (e: Exception) {
                    val uncertain = phase == "SEND" || phase == "WAIT_HTTP"
                    record(System.nanoTime(), when {
                        cancellation?.stopped == true -> "CANCELLED"
                        deadlinePassed() -> "TOTAL_TIMEOUT"
                        else -> "ERROR"
                    })
                    traces += "exception=${e.javaClass.simpleName} body_may_have_been_sent=$uncertain"
                    traces += previewLogStack(e)
                    val connectFailure = e is UnknownHostException || e is SocketException || e is SocketTimeoutException
                    if (cancellation?.stopped == true || phase != "CONNECT" || !connectFailure || index == targets.lastIndex) {
                        return PreviewTransfer(false, traces.joinToString("\n"), receiptUnconfirmed = uncertain)
                    }
                } finally {
                    connection?.let { http -> cancellation?.detach(http); http.disconnect() }
                }
            }
            PreviewTransfer(false, local("NO_CONFIGURED_ENDPOINT"))
        } catch (e: Exception) {
            if (cancellation?.stopped == true) PreviewTransfer(false, local("CANCELLED"))
            else PreviewTransfer(false, "${local("ERROR")}\n${previewLogStack(e)}")
        }
    }

    private companion object {
        const val SEND_DEADLINE_MS = 30_000L
        val sendTimers = ScheduledThreadPoolExecutor(PREVIEW_LOG_PARALLEL_UPLOADS) {
            Thread(it, "CarCenter-LogDeadline").apply { isDaemon = true }
        }.apply {
            setKeepAliveTime(SEND_DEADLINE_MS, TimeUnit.MILLISECONDS)
            allowCoreThreadTimeOut(true)
        }
    }
}


internal fun previewLogStack(error: Throwable): String = generateSequence(error) { it.cause }.take(4)
    .joinToString("\n") { cause ->
        buildString {
            append(cause.javaClass.name)
            cause.stackTrace.asSequence().filter {
                it.className.startsWith("com.ohyooo.my16ada.") || it.className.startsWith("java.net.") ||
                    it.className.startsWith("java.io.") || it.className.startsWith("libcore.")
            }.take(8).forEach { frame ->
                append("\n  at ").append(frame.className).append('.').append(frame.methodName)
                if (frame.lineNumber > 0) append(':').append(frame.lineNumber)
            }
        }
    }
