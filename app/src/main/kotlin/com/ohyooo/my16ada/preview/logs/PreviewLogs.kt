package com.ohyooo.my16ada.preview.logs

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.ohyooo.my16ada.preview.PREVIEW_LOG_FILE_BYTES
import com.ohyooo.my16ada.preview.PREVIEW_LOG_PARALLEL_UPLOADS
import com.ohyooo.my16ada.preview.PREVIEW_UPLOAD_REPORT_PREFIX
import com.ohyooo.my16ada.preview.PreviewLogLevel
import com.ohyooo.my16ada.preview.PreviewLogTransfer
import com.ohyooo.my16ada.preview.PreviewTransfer
import com.ohyooo.my16ada.preview.PreviewTransferCancellation
import com.ohyooo.my16ada.preview.previewLogStack
import com.ohyooo.my16ada.preview.redactPreviewLog
import com.ohyooo.my16ada.preview.traceLevel
import com.ohyooo.my16ada.preview.traceLine
import com.ohyooo.my16ada.sdk.ReadTrace
import com.ohyooo.my16ada.sdk.ReadTraceEvent
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

internal data class PreviewLogFile(val name: String, val bytes: Long, val modified: Long) {
    val report: Boolean get() = name.startsWith(CHECK_FILE_PREFIX)
    val uploadReport: Boolean get() = name.startsWith(PREVIEW_UPLOAD_REPORT_PREFIX)
}

internal enum class PreviewUploadStatus { WAITING, UPLOADING, DELETED, FAILED, DELETE_FAILED }

internal data class PreviewUploadRow(val file: PreviewLogFile, val status: PreviewUploadStatus,
    val detail: String? = null, val finishedAt: Long = 0L, val sourceAvailable: Boolean = true) {
    val failed: Boolean get() = status == PreviewUploadStatus.FAILED || status == PreviewUploadStatus.DELETE_FAILED
    val retryable: Boolean get() = failed && sourceAvailable
}

internal data class PreviewLogSnapshot(
    val files: List<PreviewLogFile> = emptyList(), val uploads: List<PreviewUploadRow> = emptyList(),
    val running: Boolean = false, val issue: String? = null, val initialized: Boolean = false,
)

internal class PreviewUploadPlan internal constructor(val files: List<PreviewLogFile>, val retry: Boolean,
    val deleteOnly: Set<String>) {
    val includesUploadReport: Boolean get() = files.any { !it.uploadReport && it.name !in deleteOnly }
}
internal data class PreviewLogPage(val text: String, val endOffset: Long)
private const val CHECK_FILE_PREFIX = "one_key_tests_"


internal class PreviewLogs private constructor(context: Context) {
    private val app = requireNotNull(context.applicationContext)
    private val preferences = app.getSharedPreferences("preview_log", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val writer = Executors.newSingleThreadScheduledExecutor { Thread(it, "CarCenter-LogWriter") }
    private val network = Executors.newFixedThreadPool(PREVIEW_LOG_PARALLEL_UPLOADS) { Thread(it, "CarCenter-LogUpload") }
    private val transport = PreviewLogTransfer()
    private val listeners = linkedSetOf<() -> Unit>()
    private val updateQueued = AtomicBoolean()
    private val tracePending = ArrayBlockingQueue<ReadTraceEvent>(TRACE_QUEUE_SIZE)
    private val traceScheduled = AtomicBoolean()
    private val lost = AtomicInteger()
    private val uploadEpoch = AtomicLong()
    @Volatile private var transfer: PreviewTransferCancellation? = null

    @Volatile var snapshot = PreviewLogSnapshot()
        private set
    @Volatile var level = preferences.getString("level", null)?.let { name ->
        PreviewLogLevel.entries.firstOrNull { it.name == name }
    } ?: PreviewLogLevel.DEBUG
        private set


    private val files = linkedMapOf<String, PreviewLogFile>()
    private val rows = linkedMapOf<String, PreviewUploadRow>()
    private var filesChanged = false
    private var rowsChanged = false
    private var uploadPublicationPending = false
    private var pendingUploads: Iterator<PreviewLogFile>? = null
    private var inFlightUploads = 0
    private val retainedFailures = mutableSetOf<String>()
    private val acceptedRetained = mutableSetOf<String>()
    private val uploadAttempts = mutableMapOf<String, Int>()
    private data class UploadAudit(val startedAt: Long, val lines: MutableList<String>)
    private var uploadAudit: UploadAudit? = null
    private var directory: File? = null
    private var active: Volume? = null
    private var total = 0L
    private var serial = 0L
    private var outstanding = 0
    private var issue: String? = null
    private val clock = formatter("yyyy-MM-dd HH:mm:ss.SSS")
    private val clockDate = Date()
    private var clockText = ""
    private val date = formatter("yyyyMMdd-HHmmss-SSS")
    private val minute = formatter("yyyyMMdd-HHmm")
    private val started = System.currentTimeMillis()

    init {
        writer.execute(::start)
        ReadTrace.listener = ReadTrace { event ->
            if (traceLevel(event).ordinal >= level.ordinal) {
                if (!tracePending.offer(event)) lost.incrementAndGet()
                queueDrain()
            }
        }
    }

    fun listen(onChange: () -> Unit): () -> Unit {
        listeners.add(onChange)
        return { listeners -= onChange }
    }

    fun setLevel(value: PreviewLogLevel) {
        level = value
        preferences.edit().putString("level", value.name).apply()
        event(PreviewLogLevel.INFO, "event=LOG_LEVEL level=${value.name}")
        signal()
    }

    fun event(severity: PreviewLogLevel, message: String) {
        if (severity.ordinal < level.ordinal) return
        val at = System.currentTimeMillis()
        writer.execute {
            append(at, severity, redactPreviewLog(message))
            flush()
            publish()
        }
    }

    fun seal() { writer.execute { sealVolume(); publish() } }

    fun cancelUploads() {
        uploadEpoch.incrementAndGet()
        transfer?.cancel()
    }


    fun persistCheck(checkedAt: Long, lines: List<String>) {
        val frozen = lines.toList()
        writer.execute {
            if (writeReport(CHECK_FILE_PREFIX, checkedAt, frozen) == null && issue == null) {
                issue = "一键只读报告未能保存。"
            }
            publish()
        }
    }

    private fun writeReport(prefix: String, time: Long, lines: List<String>): PreviewLogFile? {
        val root = directory ?: return null
        val stamp = prefix + date.format(Date(time))
        var next = 0
        var target = File(root, "$stamp.log")
        while (target.exists()) target = File(root, "$stamp-${++next}.log")
        val part = File(root, "$stamp.part")
        var count = 0L
        return try {
            part.outputStream().buffered().use { output ->
                for (line in lines) {
                    val item = (redactPreviewLog(line).replace('\n', ' ').replace('\r', ' ').take(REPORT_LINE_LIMIT) + '\n')
                        .toByteArray(Charsets.UTF_8)
                    count += item.size
                    if (count > PREVIEW_LOG_FILE_BYTES) throw IOException("Report exceeds file limit")
                    output.write(item)
                }
            }
            if (count == 0L) throw IOException("Empty report")
            if (!room(count) || !part.renameTo(target)) throw IOException("Cannot seal report")
            total += count
            PreviewLogFile(target.name, count, time).also(::index)
        } catch (error: Exception) {
            part.delete()
            failedWrite(error)
            null
        }
    }


    fun read(name: String, offset: Long, callback: (PreviewLogPage?) -> Unit): () -> Unit {
        val delivery = AtomicReference<((PreviewLogPage?) -> Unit)?>(callback)
        val queued = writer.submit {
            if (delivery.get() == null) return@submit
            if (active?.file?.name == name && offset >= 0L) {
                flush()
                publish()
            }
            val metadata = files[name]
            val root = directory
            val page = if (metadata == null || root == null || offset < 0L) null else try {
                RandomAccessFile(File(root, metadata.name), "r").use { input ->
                    val length = input.length()
                    if (offset > length) return@use null
                    input.seek(offset)
                    val bytes = ByteArray(minOf(PAGE_BYTES.toLong(), length - offset).toInt())
                    input.readFully(bytes)
                    val end = if (offset + bytes.size >= length) bytes.size
                    else bytes.indexOfLast { it == '\n'.code.toByte() }.let { if (it < 0) bytes.size else it + 1 }
                    PreviewLogPage(String(bytes, 0, end, Charsets.UTF_8), offset + end)
                }
            } catch (_: IOException) { null } catch (_: SecurityException) { null }
            if (delivery.get() != null) main.post { delivery.getAndSet(null)?.invoke(page) }
        }
        return {
            delivery.set(null)

            queued.cancel(false)
        }
    }


    fun prepare(names: Set<String>, retry: Boolean, callback: (PreviewUploadPlan?) -> Unit) {
        writer.execute {
            val plan = if (outstanding != 0 || names.isEmpty()) null else {
                if (active?.file?.name in names) sealVolume()
                val selected = names.mapNotNull { name ->
                    files[name]?.takeIf { !retry || rows[name]?.retryable == true }
                }
                if (selected.size != names.size) null
                else PreviewUploadPlan(selected, retry, selected.mapNotNullTo(linkedSetOf()) {
                    it.name.takeIf(acceptedRetained::contains)
                })
            }
            publish()
            main.post { callback(plan) }
        }
    }


    fun upload(plan: PreviewUploadPlan) {
        val epoch = uploadEpoch.get()
        writer.execute {
            val root = directory ?: return@execute
            if (outstanding != 0 || uploadEpoch.get() != epoch) return@execute
            val cancellation = PreviewTransferCancellation()
            transfer = cancellation
            if (uploadEpoch.get() != epoch) {
                transfer = null
                return@execute
            }
            if (!plan.retry) {
                rows.clear()
                rowsChanged = true
            }
            val now = System.currentTimeMillis()
            uploadAudit = if (plan.includesUploadReport) UploadAudit(now, mutableListOf(
                "report=LOG_UPLOAD version=1",
                "batch_started_at=\"${timestamp(now)}\" timezone=UTC+08:00 " +
                    "files=${plan.files.count { !it.uploadReport }} retry=${plan.retry} method=POST path=/log",
                "Stage times use milliseconds relative to the start of this file attempt.",
            )) else null
            outstanding = plan.files.size
            pendingUploads = plan.files.iterator()
            plan.files.forEach { setRow(PreviewUploadRow(it, PreviewUploadStatus.WAITING)) }
            fillUploadSlots(root, cancellation)
            publish()
        }
    }

    private fun fillUploadSlots(root: File, cancellation: PreviewTransferCancellation) {
        val pending = pendingUploads ?: return
        while (inFlightUploads < PREVIEW_LOG_PARALLEL_UPLOADS && pending.hasNext()) {
            val file = pending.next()
            val known = files[file.name]
            when {
                known != file || active?.file?.name == file.name ->
                    finish(file, PreviewTransfer(false, "LOCAL_FILE：日志已变更或不存在，未发送。"))
                file.name in acceptedRetained ->
                    finish(file, PreviewTransfer(true, "此前 HTTP 200；本次未重发。"))
                cancellation.stopped ->
                    finish(file, PreviewTransfer(false, "LOCAL_FILE：本次上传已取消，未发送。"))
                else -> sendFile(root, file, cancellation)
            }
        }
        if (!pending.hasNext()) pendingUploads = null
    }

    private fun sendFile(root: File, file: PreviewLogFile, cancellation: PreviewTransferCancellation) {
        inFlightUploads++
        val key = file.name
        val attempt = (uploadAttempts[key] ?: 0) + 1
        uploadAttempts[key] = attempt
        network.execute {
            val startedAt = System.currentTimeMillis()
            writer.execute {
                setRow(PreviewUploadRow(file, PreviewUploadStatus.UPLOADING))
                if (PreviewLogLevel.INFO.ordinal >= level.ordinal) append(startedAt, PreviewLogLevel.INFO,
                    "interface=http request=\"POST /log file=$key\" phase=START")
                publishUploadProgress()
            }
            val report = transport.upload(root, key, file.bytes, cancellation)
            writer.execute {
                inFlightUploads--

                finish(file, report, startedAt)
                fillUploadSlots(root, cancellation)
                publishUploadProgress()
            }
        }
    }

    private fun finish(file: PreviewLogFile, report: PreviewTransfer, startedAt: Long? = null) {
        val name = file.name
        val attempt = uploadAttempts[name] ?: 0
        val details = mutableListOf(report.diagnostics)
        if (report.receiptUnconfirmed) details += "未收到明确回执；服务端可能已接收。本地文件已保留，不会自动重发。"
        val status = if (!report.accepted) PreviewUploadStatus.FAILED else {
            acceptedRetained.add(name)
            val deleted = try {
                directory?.let { File(it, name).delete() } == true
            } catch (error: SecurityException) {
                details += previewLogStack(error)
                false
            }
            if (deleted) {
                removeFile(name)?.let { total -= it.bytes }
                acceptedRetained.remove(name)
                uploadAttempts.remove(name)
                PreviewUploadStatus.DELETED
            } else {
                details += "HTTP 200 已收件，本地删除失败；重试只删除，不重新发送。"
                PreviewUploadStatus.DELETE_FAILED
            }
        }
        val now = System.currentTimeMillis()
        details.add(0, "file=$name bytes=${file.bytes} upload_attempt=$attempt retry_count=${(attempt - 1).coerceAtLeast(0)} " +
            "worker_started=${startedAt != null} worker_started_at=\"${startedAt?.let { timestamp(it) } ?: "none"}\" " +
            "finished_at=\"${timestamp(now)}\" result=${status.name}")
        val sourceAvailable = files[name] == file
        if (sourceAvailable) retainedFailures.add(name) else retainedFailures.remove(name)
        setRow(PreviewUploadRow(file, status, details.joinToString("\n"), now, sourceAvailable))
        outstanding--
        val auditLines = if (file.uploadReport) null else uploadAudit?.lines
        val severity = if (status == PreviewUploadStatus.DELETED) PreviewLogLevel.INFO else PreviewLogLevel.ERROR
        val recordLog = severity.ordinal >= level.ordinal
        if (recordLog || auditLines != null) {
            for (detail in details) for (line in detail.lineSequence()) {
                auditLines?.add(line)
                if (recordLog) append(now, severity, "interface=http phase=${status.name} request=\"POST /log file=$name\" " +
                    "response=\"${com.ohyooo.my16ada.sdk.boundedReadText(redactPreviewLog(line.trim()))}\"")
            }
        }
        flush()
        if (outstanding == 0) completeUploadBatch()
    }

    private fun completeUploadBatch() {
        val audit = uploadAudit.also { uploadAudit = null }
        val root = directory
        val cancellation = transfer
        if (audit != null && root != null && cancellation != null) {
            audit.lines += "batch_finished_at=\"${timestamp(System.currentTimeMillis())}\""
            val report = writeReport(PREVIEW_UPLOAD_REPORT_PREFIX, audit.startedAt, audit.lines)
            when {
                report == null -> issue = "上传诊断报告未能保存；所选文件的上传结果仍可查看。"
                cancellation.stopped -> {
                    retainedFailures.add(report.name)
                    setRow(PreviewUploadRow(report, PreviewUploadStatus.FAILED,
                        "报告已封存；本次上传取消，未发送报告。", System.currentTimeMillis()))
                }
                else -> {
                    outstanding = 1
                    setRow(PreviewUploadRow(report, PreviewUploadStatus.WAITING))
                    sendFile(root, report, cancellation)
                    return
                }
            }
        }
        transfer = null
    }

    private fun start() {
        val root = File(app.filesDir, "preview-log")
        try {
            if (root.exists() && !root.deleteRecursively()) issue = "启动时未完整清理旧日志。"
            val stamp = date.format(Date(started))
            var target = File(root, stamp)
            var index = 0
            while (target.exists()) target = File(root, "$stamp-${++index}")
            if (!target.mkdirs()) throw IOException("Log directory creation failed")
            directory = target
            if (PreviewLogLevel.INFO.ordinal >= level.ordinal) append(started, PreviewLogLevel.INFO, "event=APP_START")
            if (issue != null) append(started, PreviewLogLevel.ERROR, "event=STARTUP_CLEANUP_INCOMPLETE")
            flush()
        } catch (error: Exception) { failedWrite(error) }
        publish()
    }

    private fun queueDrain() {
        if (traceScheduled.compareAndSet(false, true)) writer.execute {
            var drained = 0
            while (drained < TRACE_BATCH_SIZE) {
                val event = tracePending.poll() ?: break
                append(event.recordedAtMillis, traceLevel(event), traceLine(event))
                drained++
            }

            val dropped = lost.getAndSet(0)
            if (dropped > 0) append(System.currentTimeMillis(), PreviewLogLevel.WARN, "event=TRACE_OVERFLOW dropped=$dropped")
            flush()
            publish()
            traceScheduled.set(false)
            if (tracePending.isNotEmpty()) queueDrain()
        }
    }

    private data class Volume(
        val file: File, val stream: FileOutputStream, val output: BufferedOutputStream, val bucket: Long,
        var bytes: Long = 0L, var modified: Long = 0L, var flushed: PreviewLogFile? = null,
    )

    private fun append(at: Long, severity: PreviewLogLevel, line: String) {
        val root = directory ?: return
        val bytes = "${timestamp(at)}  ${severity.name}  $line\n".toByteArray(Charsets.UTF_8)
        try {
            val bucket = at / 60_000L
            val current = active
            if (current != null && (current.bucket != bucket ||
                    current.bytes + bytes.size > PREVIEW_LOG_FILE_BYTES)) sealVolume()
            if (!room(bytes.size.toLong())) return
            val log = active ?: run {
                val file = File(root, "${minute.format(Date(at))}-${++serial}.log")
                val stream = FileOutputStream(file)
                Volume(file, stream, stream.buffered(), bucket).also { active = it }
            }
            log.output.write(bytes)
            log.bytes += bytes.size
            log.modified = at
            total += bytes.size
        } catch (error: Exception) { abandonVolume(error) }
    }

    private fun flush() {
        val open = active ?: return
        if ((open.flushed?.bytes ?: 0L) == open.bytes) return
        try {
            open.output.flush()
            val indexed = PreviewLogFile(open.file.name, open.bytes, open.modified)
            open.flushed = indexed
            index(indexed)
        } catch (error: Exception) {
            abandonVolume(error)
        }
    }

    private fun sealVolume() {
        flush()
        val open = active ?: return
        try { open.output.close(); active = null } catch (error: Exception) { abandonVolume(error) }
    }

    private fun abandonVolume(error: Exception) {
        val open = active
        active = null
        if (open == null) {
            failedWrite(error)
            return
        }

        try { open.stream.close() } catch (_: IOException) {  }
        removeFile(open.file.name)
        total -= open.bytes
        val confirmed = open.flushed
        val prefix = confirmed?.bytes ?: 0L
        val restored = try {
            open.file.isFile && RandomAccessFile(open.file, "rw").use { handle ->
                val length = handle.length()
                if (length < prefix) false
                else {
                    if (length > prefix) handle.setLength(prefix)
                    handle.length() == prefix
                }
            }
        } catch (_: IOException) { false } catch (_: SecurityException) { false }
        val note = if (!restored) {

            total += try { open.file.length() } catch (_: SecurityException) { PREVIEW_LOG_FILE_BYTES }
            "；文件未封存，已排除上传"
        } else if (confirmed != null) {
            total += confirmed.bytes
            index(confirmed)
            "；已保留先前写入的日志"
        } else {
            try { open.file.delete() } catch (_: SecurityException) {  }
            ""
        }
        failedWrite(error, note)
    }


    private fun room(incoming: Long): Boolean {
        if (total + incoming <= TOTAL_LIMIT) return true
        sealVolume()
        val root = directory ?: return false
        val protected = rows.values.filter { it.status == PreviewUploadStatus.WAITING ||
            it.status == PreviewUploadStatus.UPLOADING }.mapTo(mutableSetOf()) { it.file.name } + retainedFailures
        val candidates = files.values.filter { it.name !in protected }.sortedBy { it.modified }
        for (file in candidates) {
            if (total + incoming <= TOTAL_LIMIT / 2) break
            val removed = try { File(root, file.name).delete() } catch (_: SecurityException) { false }
            if (!removed) continue
            total -= file.bytes
            removeFile(file.name)
        }
        if (total + incoming <= TOTAL_LIMIT) return true
        issue = "日志达到容量上限，失败或上传中的文件已保留。"
        return false
    }

    private fun failedWrite(error: Exception, note: String = "") {
        issue = "日志写入失败：${error.javaClass.simpleName}$note"
        Log.e("CarCenter", "Preview log storage failed: ${error.javaClass.simpleName}")
    }

    private fun timestamp(at: Long): String {
        if (clockText.isEmpty() || clockDate.time != at) {
            clockDate.time = at
            clockText = clock.format(clockDate)
        }
        return clockText
    }

    private fun index(file: PreviewLogFile) {
        files[file.name] = file
        filesChanged = true
    }

    @IgnorableReturnValue
    private fun removeFile(name: String): PreviewLogFile? = files.remove(name)?.also { filesChanged = true }

    private fun setRow(row: PreviewUploadRow) {
        rows[row.file.name] = row
        rowsChanged = true
    }

    private fun publishUploadProgress() {
        if (outstanding == 0) {
            publish()
        } else if (!uploadPublicationPending) {
            uploadPublicationPending = true
            writer.schedule({
                uploadPublicationPending = false
                publish(0L)
            }, UI_INTERVAL_MS, TimeUnit.MILLISECONDS)
        }
    }

    private fun publish(notifyDelay: Long = UI_INTERVAL_MS) {
        val previous = snapshot
        val running = outstanding > 0
        if (previous.initialized && !filesChanged && !rowsChanged && running == previous.running && issue == previous.issue) return
        val sortedFiles = if (filesChanged) files.values.sortedByDescending { it.modified } else previous.files
        val uploadRows = if (rowsChanged) rows.values.toList() else previous.uploads
        filesChanged = false
        rowsChanged = false
        snapshot = PreviewLogSnapshot(sortedFiles, uploadRows, running, issue, initialized = true)
        signal(notifyDelay)
    }

    private fun signal(delay: Long = UI_INTERVAL_MS) {
        if (updateQueued.compareAndSet(false, true)) main.postDelayed({
            updateQueued.set(false)
            listeners.toList().forEach { it() }
        }, delay)
    }

    private companion object {
        const val UI_INTERVAL_MS = 150L
        const val TRACE_QUEUE_SIZE = 4096
        const val TRACE_BATCH_SIZE = 128
        const val REPORT_LINE_LIMIT = 2_048
        const val PAGE_BYTES = 24 * 1024
        const val TOTAL_LIMIT = 20L * 1024 * 1024
        fun formatter(pattern: String) = SimpleDateFormat(pattern, Locale.US).apply {
            timeZone = TimeZone.getTimeZone("GMT+08:00")
        }
    }

    internal object Session {
        @android.annotation.SuppressLint("StaticFieldLeak")
        @Volatile private var instance: PreviewLogs? = null
        fun get(context: Context): PreviewLogs = instance ?: synchronized(this) {
            instance ?: PreviewLogs(context).also { instance = it }
        }
    }
}
