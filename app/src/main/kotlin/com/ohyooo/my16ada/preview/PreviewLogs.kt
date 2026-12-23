package com.ohyooo.my16ada.preview

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

internal data class PreviewLogFile(val name: String, val bytes: Long, val modified: Long) {
    val report: Boolean get() = name.startsWith(CHECK_FILE_PREFIX)
    val uploadReport: Boolean get() = name.startsWith(PREVIEW_UPLOAD_REPORT_PREFIX)
}

internal enum class PreviewUploadStatus { WAITING, UPLOADING, DELETED, FAILED, DELETE_FAILED }

internal data class PreviewUploadRow(val file: PreviewLogFile, val status: PreviewUploadStatus,
    val detail: String? = null, val finishedAt: Long = 0L) {
    val retryable: Boolean get() = status == PreviewUploadStatus.FAILED || status == PreviewUploadStatus.DELETE_FAILED
}

internal data class PreviewLogSnapshot(
    val files: List<PreviewLogFile> = emptyList(), val uploads: List<PreviewUploadRow> = emptyList(),
    val running: Boolean = false, val issue: String? = null, val initialized: Boolean = false,
)

internal class PreviewUploadPlan internal constructor(val files: List<PreviewLogFile>, val retry: Boolean,
    val deleteOnly: Set<String>) {
    val includesUploadReport: Boolean get() = files.any { !it.uploadReport && it.name !in deleteOnly }
}
internal data class PreviewLogPage(val text: String, val next: Long?)
private const val CHECK_FILE_PREFIX = "one_key_tests_"


internal class PreviewLogs private constructor(context: Context) {
    private val app = requireNotNull(context.applicationContext)
    private val preferences = app.getSharedPreferences("preview_log", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "CarCenter-LogWriter") }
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
            PreviewLogFile(target.name, count, time).also { files[it.name] = it }
        } catch (error: Exception) {
            part.delete()
            failedWrite(error)
            null
        }
    }


    fun read(name: String, offset: Long, callback: (PreviewLogPage?) -> Unit) {
        writer.execute {
            val metadata = files[name]
            val root = directory
            val page = if (metadata == null || root == null || offset < 0L) null else try {
                flush()
                RandomAccessFile(File(root, metadata.name), "r").use { input ->
                    if (offset > input.length()) return@use null
                    input.seek(offset)
                    val bytes = ByteArray(minOf(PAGE_BYTES.toLong(), input.length() - offset).toInt())
                    input.readFully(bytes)
                    val end = if (offset + bytes.size >= input.length()) bytes.size
                    else bytes.indexOfLast { it == '\n'.code.toByte() }.let { if (it < 0) bytes.size else it + 1 }
                    PreviewLogPage(String(bytes, 0, end, Charsets.UTF_8),
                        (offset + end).takeIf { it < input.length() })
                }
            } catch (_: IOException) { null } catch (_: SecurityException) { null }
            main.post { callback(page) }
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
            if (!plan.retry) rows.clear()
            val now = System.currentTimeMillis()
            uploadAudit = if (plan.includesUploadReport) UploadAudit(now, mutableListOf(
                "report=LOG_UPLOAD version=1",
                "batch_started_at=\"${clock.format(Date(now))}\" timezone=UTC+08:00 " +
                    "files=${plan.files.count { !it.uploadReport }} retry=${plan.retry} method=POST path=/log",
                "Stage times use milliseconds relative to the start of this file attempt.",
            )) else null
            outstanding = plan.files.size
            plan.files.forEach { rows[it.name] = PreviewUploadRow(it, PreviewUploadStatus.WAITING) }
            publish()
            for (file in plan.files) {
                val known = files[file.name]
                if (known == null || known.bytes != file.bytes || active?.file?.name == file.name) {
                    finish(file, PreviewTransfer(false, "LOCAL_FILE：日志已变更或不存在，未发送。"))
                    continue
                }
                if (file.name in acceptedRetained) {
                    finish(file, PreviewTransfer(true, "此前 HTTP 200；本次未重发。"))
                } else {
                    sendFile(root, file, cancellation)
                }
            }
        }
    }

    private fun sendFile(root: File, file: PreviewLogFile, cancellation: PreviewTransferCancellation) {
        val key = file.name
        val attempt = (uploadAttempts[key] ?: 0) + 1
        uploadAttempts[key] = attempt
        network.execute {
            val startedAt = System.currentTimeMillis()
            writer.execute {
                rows[key] = PreviewUploadRow(file, PreviewUploadStatus.UPLOADING)
                if (PreviewLogLevel.INFO.ordinal >= level.ordinal) append(startedAt, PreviewLogLevel.INFO,
                    "interface=http request=\"POST /log file=$key\" phase=START")
                publish()
            }
            val report = transport.upload(root, key, file.bytes, cancellation)
            writer.execute { finish(file, report, startedAt) }
        }
    }

    private fun finish(file: PreviewLogFile, report: PreviewTransfer, startedAt: Long? = null) {
        val name = file.name
        val attempt = uploadAttempts[name] ?: 0
        val details = mutableListOf(report.diagnostics)
        val status = if (!report.accepted) PreviewUploadStatus.FAILED else {
            acceptedRetained.add(name)
            val deleted = try {
                directory?.let { File(it, name).delete() } == true
            } catch (error: SecurityException) {
                details += previewLogStack(error)
                false
            }
            if (deleted) {
                files.remove(name)?.let { total -= it.bytes }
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
            "worker_started=${startedAt != null} worker_started_at=\"${startedAt?.let { clock.format(Date(it)) } ?: "none"}\" " +
            "finished_at=\"${clock.format(Date(now))}\" result=${status.name}")
        if (!file.uploadReport) uploadAudit?.lines?.addAll(details.flatMap { it.lines() })
        if (status == PreviewUploadStatus.DELETED) retainedFailures.remove(name) else retainedFailures.add(name)
        rows[name] = PreviewUploadRow(file, status, details.joinToString("\n"), now)
        outstanding--
        val severity = if (status == PreviewUploadStatus.DELETED) PreviewLogLevel.INFO else PreviewLogLevel.ERROR
        if (severity.ordinal >= level.ordinal) {
            for (line in details.asSequence().flatMap { it.lineSequence() }) {
                append(now, severity, "interface=http phase=${status.name} request=\"POST /log file=$name\" " +
                    "response=\"${com.ohyooo.my16ada.sdk.boundedReadText(redactPreviewLog(line.trim()))}\"")
            }
        }
        flush()
        if (outstanding == 0) completeUploadBatch()
        publish()
    }

    private fun completeUploadBatch() {
        val audit = uploadAudit.also { uploadAudit = null }
        val root = directory
        val cancellation = transfer
        if (audit != null && root != null && cancellation != null) {
            audit.lines += "batch_finished_at=\"${clock.format(Date(System.currentTimeMillis()))}\""
            val report = writeReport(PREVIEW_UPLOAD_REPORT_PREFIX, audit.startedAt, audit.lines)
            when {
                report == null -> issue = "上传诊断报告未能保存；所选文件的上传结果仍可查看。"
                cancellation.stopped -> {
                    retainedFailures.add(report.name)
                    rows[report.name] = PreviewUploadRow(report, PreviewUploadStatus.FAILED,
                        "报告已封存；本次上传取消，未发送报告。", System.currentTimeMillis())
                }
                else -> {
                    outstanding = 1
                    rows[report.name] = PreviewUploadRow(report, PreviewUploadStatus.WAITING)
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
            repeat(TRACE_BATCH_SIZE) {
                val event = tracePending.poll() ?: return@repeat
                append(event.recordedAtMillis, traceLevel(event), traceLine(event))
            }

            val dropped = lost.getAndSet(0)
            if (dropped > 0) append(System.currentTimeMillis(), PreviewLogLevel.WARN, "event=TRACE_OVERFLOW dropped=$dropped")
            flush()
            publish()
            traceScheduled.set(false)
            if (tracePending.isNotEmpty()) queueDrain()
        }
    }

    private data class Volume(val file: File, val output: BufferedOutputStream, val bucket: Long)

    private fun append(at: Long, severity: PreviewLogLevel, line: String) {
        val root = directory ?: return
        val bytes = "${clock.format(Date(at))}  ${severity.name}  $line\n".toByteArray(Charsets.UTF_8)
        try {
            val bucket = at / 60_000L
            val current = active
            if (current != null && (current.bucket != bucket ||
                    (files[current.file.name]?.bytes ?: 0L) + bytes.size > PREVIEW_LOG_FILE_BYTES)) sealVolume()
            if (!room(bytes.size.toLong())) return
            val log = active ?: run {
                val file = File(root, "${minute.format(Date(at))}-${++serial}.log")
                Volume(file, FileOutputStream(file).buffered(), bucket).also { active = it }
            }
            log.output.write(bytes)
            val count = (files[log.file.name]?.bytes ?: 0L) + bytes.size
            files[log.file.name] = PreviewLogFile(log.file.name, count, at)
            total += bytes.size
        } catch (error: Exception) { abandonVolume(error) }
    }

    private fun flush() {
        val open = active ?: return
        try { open.output.flush() } catch (error: IOException) { abandonVolume(error) }
    }

    private fun sealVolume() {
        flush()
        val open = active ?: return
        try { open.output.close(); active = null } catch (error: IOException) { abandonVolume(error) }
    }

    private fun abandonVolume(error: Exception) {
        val open = active
        active = null
        if (open != null) {
            try { open.output.close() } catch (_: IOException) {   }
            val removed = files.remove(open.file.name)
            if (removed != null) total -= removed.bytes

            try { open.file.delete() } catch (_: SecurityException) {   }
        }
        failedWrite(error)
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
            files.remove(file.name)
        }
        if (total + incoming <= TOTAL_LIMIT) return true
        issue = "日志达到容量上限，失败或上传中的文件已保留。"
        return false
    }

    private fun failedWrite(error: Exception) {
        issue = "日志写入失败：${error.javaClass.simpleName}"
        Log.e("CarCenter", "Preview log storage failed: ${error.javaClass.simpleName}")
    }

    private fun publish() {
        snapshot = PreviewLogSnapshot(files.values.sortedByDescending { it.modified }, rows.values.toList(), outstanding > 0, issue, initialized = true)
        signal()
    }

    private fun signal() {
        if (updateQueued.compareAndSet(false, true)) main.postDelayed({
            updateQueued.set(false)
            listeners.toList().forEach { it() }
        }, 150L)
    }

    private companion object {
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
