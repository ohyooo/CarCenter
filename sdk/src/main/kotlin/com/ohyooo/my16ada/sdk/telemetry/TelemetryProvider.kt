
package com.ohyooo.my16ada.sdk.telemetry

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.ohyooo.my16ada.sdk.DataProvider
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.ReadTrace
import com.ohyooo.my16ada.sdk.ReadTraceBus
import com.ohyooo.my16ada.sdk.ReadTracePhase
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.Subscription
import com.ohyooo.my16ada.sdk.reportDetails
import com.ohyooo.my16ada.sdk.traceNumber
import com.ohyooo.my16ada.sdk.usesSu
import com.ohyooo.my16ada.sdk.withRequestStart
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

private const val CPU_ONLINE_KEY = "cpu.online"
@field:JvmSynthetic internal const val CPU_ONLINE_READING_ID = "linux.$CPU_ONLINE_KEY"
@field:JvmSynthetic internal const val CPU_ONLINE_PATH = "/sys/devices/system/cpu/online"


public class TelemetryProvider : DataProvider {
    override val id: String = "telemetry"

    @Volatile
    private var suProcess: Process? = null

    @Volatile
    internal var suEnabled: Boolean = false
        set(value) {
            field = value
            if (!value) suProcess?.destroy()
        }
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var generation = 0L
    private var sink: ((List<Reading>) -> Unit)? = null
    private var pending = false
    private var queued = false
    private val queuedAudit = ArrayList<ReadTrace>(0)
    private var queuedCheck: Check? = null
    private var activeCheck: Check? = null
    private class Check(private val deadline: Long?, @Volatile private var trace: ReadTrace?) : Subscription {
        @Volatile private var ended = false
        private val stateLock = ReentrantLock()
        @Volatile private var beganNanos = 0L
        val tracing get() = trace != null && !ended
        val completed get() = ended
        private var active = false
        private val shared = ArrayList<ReadTrace>(0)
        fun share(traces: List<ReadTrace>) { shared.addAll(traces) }
        fun pending() = !ended && (deadline == null || SystemClock.elapsedRealtime() < deadline)
        fun attachToRead() { active = true }
        override fun cancel() { if (!active) end(ReadTracePhase.CANCELLED) }
        fun queued(phase: ReadTracePhase) = field("linux.snapshot", phase, 0L)
        fun beginWorker(): Unit = stateLock.withLock {
            if (!tracing) return
            beganNanos = SystemClock.elapsedRealtimeNanos()
            field("linux.snapshot", ReadTracePhase.START, beganNanos)
        }
        fun field(id: String, phase: ReadTracePhase, startedNanos: Long, state: DataState? = null,
                  counts: Map<DataState, Int> = emptyMap(), details: Map<String, Long> = emptyMap(),
                  request: String? = null, response: String? = null): Unit = stateLock.withLock {
            if (!ended) trace?.reportDetails(id, phase, startedNanos, state, counts, details, request, response)
        }
        fun end(phase: ReadTracePhase, state: DataState? = null, counts: Map<DataState, Int> = emptyMap()): Unit = stateLock.withLock {
            if (ended) return
            ended = true
            val actual = if (phase == ReadTracePhase.TIMEOUT && beganNanos == 0L) ReadTracePhase.NOT_SENT else phase
            val receiver = trace
            trace = null
            receiver?.report("linux.snapshot", actual, beganNanos, state, counts)
            val sharedPhase = if (actual == ReadTracePhase.FINISH) ReadTracePhase.SHARED else actual
            for (observer in shared) observer.report("linux.snapshot", sharedPhase, beganNanos, state, counts)
            shared.clear()
        }
    }


    internal fun refreshBefore(deadline: Long, trace: ReadTrace? = null): Subscription? {
        check(Looper.myLooper() == main.looper)
        val check = Check(deadline, trace ?: ReadTraceBus.trace)
        if (sink == null || !check.pending()) {
            check.end(ReadTracePhase.NOT_SENT, DataState.UNAVAILABLE)
            return null
        }
        if (!pending) {
            refresh(check)

            if (check.completed) return null
        } else {
            if (queuedCheck?.pending() == true) {
                check.end(ReadTracePhase.NOT_SENT, DataState.UNAVAILABLE)
                return null
            }
            queuedCheck?.end(ReadTracePhase.NOT_SENT, DataState.UNAVAILABLE)
            queuedCheck = check
            check.queued(ReadTracePhase.QUEUED)
        }
        return check
    }
    private var current = emptyMap<String, Reading>()
    @Volatile private var requestId = 0L

    private var previous = emptyMap<String, LinuxMetrics.Cpu>()
    private data class Snapshot(val rows: Map<String, Reading>, val cpu: Map<String, LinuxMetrics.Cpu>)

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val MAX_FILE_BYTES = 65_536
        val thermalZone = Regex("thermal_zone[0-9]+")
        val frequencies = listOf(CPUFREQ_CPUINFO_CUR, CPUFREQ_SCALING_CUR, CPUFREQ_SCALING_MIN, CPUFREQ_SCALING_MAX)
        val worker = ThreadPoolExecutor(0, 1, 5, TimeUnit.SECONDS, ArrayBlockingQueue(1),
            { action -> Thread(action, "MY16ADA-Telemetry").apply { isDaemon = true } })
    }

    override fun start(context: Context, emit: (List<Reading>) -> Unit) {
        stop()
        sink = emit
        refresh()
    }

    override fun stop() {
        check(Looper.myLooper() == main.looper)
        generation++
        suProcess?.destroy()
        requestId++
        previous = emptyMap()
        sink = null
        pending = false
        queued = false
        queuedAudit.toList().also { queuedAudit.clear() }.forEach { it.report("linux.snapshot", ReadTracePhase.CANCELLED, 0L) }
        queuedCheck?.cancel()
        queuedCheck = null
        activeCheck?.end(ReadTracePhase.CANCELLED)
        activeCheck = null
        current = emptyMap()
        main.removeCallbacksAndMessages(null)
    }

    override fun refresh(): Unit = refresh(null)

    private fun refresh(queuedDiagnostic: Check?, observer: ReadTrace? = ReadTraceBus.trace,
        shared: List<ReadTrace> = emptyList()) {
        check(Looper.myLooper() == main.looper)
        if (sink == null) return

        if (pending) {
            queued = true
            for (candidate in listOfNotNull(observer).filter { it !== ReadTrace.listener } + shared) {
                candidate.report("linux.snapshot", ReadTracePhase.QUEUED, 0L)
                if (queuedAudit.size < 8) queuedAudit.add(candidate)
                else candidate.report("linux.snapshot", ReadTracePhase.SHARED, 0L)
            }
            return
        }
        val diagnostic = queuedDiagnostic ?: observer?.let { Check(null, it) }
        diagnostic?.share(shared)
        diagnostic?.attachToRead()
        activeCheck = diagnostic
        val token = generation
        val ticket = ++requestId


        val startedNanos = SystemClock.elapsedRealtimeNanos()
        val started = startedNanos / 1_000_000L
        fun connection(state: DataState, detail: String) = Reading(
            "linux.connection", "系统统计", "系统资源", if (state == DataState.OK) "快照已返回" else null,
            state = state, source = "procfs/sysfs", detail = detail
        ).withRequestStart(startedNanos)
        val baseline = previous
        val priorRows = current
        val publishedEarly = linkedMapOf<String, Reading>()
        pending = true

        fun withinTimeout() = SystemClock.elapsedRealtime() - started < TIMEOUT_MS
        fun valid() = token == generation && ticket == requestId
        fun finish(rows: List<Reading>) {
            val next = queued
            val waiting = queuedCheck
            queuedCheck = null
            val observers = queuedAudit.toList().also { queuedAudit.clear() }
            val completed = requestId
            queued = false
            pending = false
            activeCheck = null
            sink?.invoke(rows)

            if (token != generation || completed != requestId) {
                waiting?.cancel()
                observers.forEach { it.report("linux.snapshot", ReadTracePhase.CANCELLED, 0L) }
                return
            }
            val follow = waiting?.takeIf { it.pending() }
            if (waiting != null && follow == null) waiting.end(ReadTracePhase.NOT_SENT, DataState.UNAVAILABLE)
            if (next) follow?.queued(ReadTracePhase.SHARED)
            if (next || follow != null) {
                val primary = if (follow == null) observers.firstOrNull() else null
                val sharedObservers = if (primary == null) observers else observers.drop(1)
                refresh(follow, primary ?: ReadTraceBus.trace, sharedObservers)
            }
        }
        fun failed(state: DataState, note: String, phase: ReadTracePhase = ReadTracePhase.FINISH) {
            if (!valid()) return
            diagnostic?.end(phase, state)
            requestId++

            if (publishedEarly.isNotEmpty()) current = LinkedHashMap(priorRows).apply { putAll(publishedEarly) }
            val stale = current.values.mapNotNull { row ->
                if (row.requestStartedNanos == startedNanos) return@mapNotNull null
                val old = when (row.state) {
                    DataState.OK, DataState.CACHED -> if (row.value == null) DataState.UNAVAILABLE else DataState.CACHED
                    DataState.WAITING -> DataState.UNAVAILABLE
                    else -> return@mapNotNull row
                }
                row.copy(state = old, detail = row.detail + " · " + note)
            }
            finish(stale + connection(state, note))
        }
        val timeout = Runnable {
            if (valid()) suProcess?.destroy()
            failed(DataState.UNAVAILABLE, "系统统计读取超过 10 秒，已忽略迟到结果，可手动重试", ReadTracePhase.TIMEOUT)
        }
        main.postDelayed(timeout, TIMEOUT_MS)
        try {
            worker.execute {
                if (!valid()) return@execute
                if (withinTimeout()) diagnostic?.beginWorker()
                val result = try {
                    collect(baseline, startedNanos, diagnostic, progress = { block ->
                        main.post {
                            if (!valid() || !withinTimeout()) return@post
                            for (row in block) publishedEarly[row.id] = row
                            sink?.invoke(block)
                        }
                    }) { valid() && withinTimeout() }
                } catch (e: Exception) {
                    ReadTrace.failure(e)
                    main.post {
                        if (!valid()) return@post
                        main.removeCallbacks(timeout)
                        failed(if (e is SecurityException) DataState.DENIED else DataState.ERROR, e.javaClass.simpleName)
                    }
                    return@execute
                }
                if (!valid()) return@execute


                val delivery = ArrayList<Reading>(result.rows.size + 1)
                val counts = if (diagnostic?.tracing == true) result.rows.values.groupingBy { it.state }.eachCount() else emptyMap()
                for (old in priorRows.values) if (old.id !in result.rows) {
                    delivery.add(old.copy(value = null, state = DataState.UNAVAILABLE, detail = "本次快照不再包含此项"))
                }
                if (!valid()) return@execute
                main.post {
                    if (!valid()) return@post
                    main.removeCallbacks(timeout)
                    if (!withinTimeout()) {
                        timeout.run()
                        return@post
                    }
                    for (row in result.rows.values) if ((publishedEarly[row.id] ?: priorRows[row.id]) !== row) delivery.add(row)
                    current = result.rows
                    previous = result.cpu
                    delivery.add(connection(DataState.OK, "各项可用性和权限见对应条目"))
                    diagnostic?.end(ReadTracePhase.FINISH, counts.keys.singleOrNull(), counts)
                    finish(delivery)
                }
            }
        } catch (caught: RejectedExecutionException) {
            ReadTrace.failure(caught)
            main.removeCallbacks(timeout)
            failed(DataState.UNAVAILABLE, "读取工作线程仍被占用，可稍后手动重试", ReadTracePhase.NOT_SENT)
        }
    }

    private fun read(path: String, data: ByteArray, limit: Int, valid: () -> Boolean): String {
        require(path.startsWith("/proc/") || path.startsWith("/sys/"))
        if (!usesSu(path)) return readBounded(FileInputStream(path), data, limit)
        if (!suEnabled || !valid()) throw SecurityException("su_disabled")
        val process = ProcessBuilder("su", "-c", "exec /system/bin/cat $path")
            .redirectErrorStream(true).start()
        suProcess = process
        try {
            process.outputStream.close()
            if (!suEnabled || !valid()) throw SecurityException("su_disabled")
            val text = readBounded(process.inputStream, data, limit)
            if (process.waitFor() != 0) throw IOException("su_failed")
            if (!suEnabled) throw SecurityException("su_disabled")
            return text
        } finally {
            suProcess = null
            process.destroy()
        }
    }

    private fun readBounded(stream: InputStream, data: ByteArray, limit: Int): String =
        stream.use { input ->
            var count = 0
            while (count <= limit) {
                val got = input.read(data, count, limit + 1 - count)
                if (got < 0) break
                if (got == 0) throw IOException("Non-progressing read")
                count += got
            }
            require(count <= limit) { "Oversized virtual file" }
            String(data, 0, count, Charsets.UTF_8).trim()
        }

    private fun collect(baseline: Map<String, LinuxMetrics.Cpu>, startedNanos: Long, diagnostic: Check?,
        progress: (List<Reading>) -> Unit, valid: () -> Boolean): Snapshot {
        val out = linkedMapOf<String, Reading>()


        val buffer = ByteArray(MAX_FILE_BYTES + 1)
        var nextCpu = emptyMap<String, LinuxMetrics.Cpu>()
        var sectionCounts: IntArray? = null
        var early: MutableList<Reading>? = null
        fun add(id: String, label: String, group: String, value: String?, unit: String?, path: String,
                detail: String = "只读文件快照；时间为读取时刻", state: DataState = DataState.OK) {
            val key = "linux.$id"
            out[key] = Reading(key, label, group, value, unit, state, path, System.currentTimeMillis(), detail)
                .withRequestStart(startedNanos)
            early?.add(out.getValue(key))
            sectionCounts?.let { it[state.ordinal]++ }
        }
        fun section(id: String, label: String, group: String, path: String,
                    limit: Int = MAX_FILE_BYTES, block: (String) -> Unit) {
            if (!valid()) return
            val counts = if (diagnostic?.tracing == true) IntArray(DataState.entries.size) else null
            val traceId = if (counts == null) null else when (id) {
                "cpu", "mem", "vm", "load", "network", "io.mmcblk0", CPU_ONLINE_KEY,
                "cpu0.scaling_available_frequencies", "cpu0.time_in_state" -> "linux.source.$id"
                else -> when {
                    id.startsWith("raw.") -> "linux.source.raw"
                    id.startsWith("thermalType.") -> "linux.source.thermal.type"
                    id.startsWith("thermal.") -> "linux.source.thermal.temperature"
                    id.startsWith("cpu") -> "linux.source.cpu.policy"
                    else -> "linux.source.other"
                }
            }
            val sectionStarted = if (counts == null) 0L else SystemClock.elapsedRealtimeNanos()
            sectionCounts = counts
            early = if (id == "cpu" || id == "mem" || id == "vm" || id == "load") ArrayList() else null
            var readFailure: String? = null
            val request = if (traceId == null) null else "$path max_bytes=$limit"
            if (traceId != null) diagnostic?.field(traceId, ReadTracePhase.START, sectionStarted, request = request)
            try {
                val text = read(path, buffer, limit, valid)
                if (!valid()) return
                if (text.isEmpty()) add(id, label, group, null, null, path, "本次读取为空", DataState.UNAVAILABLE)
                else block(text)
                early?.takeIf { it.isNotEmpty() && valid() }?.let(progress)
            } catch (e: Exception) {
                ReadTrace.failure(e)
                readFailure = e.javaClass.simpleName
                val state = when (e) {
                    is SecurityException -> DataState.DENIED
                    is FileNotFoundException -> {
                        val existsAt = if (traceId == null) 0L else SystemClock.elapsedRealtimeNanos()
                        val existsId = traceId?.let { "$it.exists" }
                        if (existsId != null) diagnostic?.field(existsId, ReadTracePhase.START, existsAt, request = path)
                        val exists = try {
                            File(path).exists()
                        } catch (failure: SecurityException) {
                            ReadTrace.failure(failure)
                            null
                        }
                        if (existsId != null) diagnostic?.field(existsId, ReadTracePhase.FINISH, existsAt,
                            if (exists == null) DataState.DENIED else DataState.OK, request = path, response = exists?.toString())

                        DataState.UNAVAILABLE
                    }
                    is IllegalArgumentException -> DataState.INVALID
                    else -> DataState.ERROR
                }
                val detail = if (usesSu(path)) "系统 su 读取失败或未启用，未回退到普通读取"
                else if (e is FileNotFoundException) "FileNotFoundException；无法判定打开失败的原因"
                    else e.javaClass.simpleName + "；未变更权限"
                add(id, label, group, null, null, path, detail, state)
            } finally {
                sectionCounts = null
                early = null
                if (counts != null && traceId != null) {
                    if (valid()) {
                        val states = DataState.entries.filter { counts[it.ordinal] != 0 }.associateWith { counts[it.ordinal] }
                        val details = if (id == "mem") listOf("MemTotal", "MemAvailable").mapNotNull { key ->
                            out["linux.mem.$key"]?.takeIf { it.unit == "kB" }?.traceNumber()?.let { "result_${key}_kib" to it }
                        }.toMap() else emptyMap()
                        diagnostic?.field(traceId, ReadTracePhase.FINISH, sectionStarted, states.keys.singleOrNull(),
                            states, details, request = request, response = readFailure ?: projectedReadResponse(id, out, counts[DataState.OK.ordinal]))
                    } else diagnostic?.field(traceId, ReadTracePhase.CANCELLED, sectionStarted, request = request)
                }
            }
        }
        section("cpu", "CPU 统计", "CPU", "/proc/stat") { text ->
            val invalidTotals = HashSet<String>()
            val stats = LinuxMetrics.cpuStat(text, invalidTotals)
            val current = stats.cpus.filter { it.name == "cpu" || it.name.removePrefix("cpu").toIntOrNull() in 0..31 }
            for (cpu in current) {
                val percent = baseline[cpu.name]?.let { LinuxMetrics.busyPercent(it, cpu) }
                add("cpu.${cpu.name}.busy", "${cpu.name} 非空闲占比", "CPU",
                    percent?.let { String.format(Locale.US, "%.2f", it) }, "%", "/proc/stat",
                    if (percent == null) "需两次计数单调、列数一致的快照，请稍后刷新" else
                        "两次快照之间的计数差，iowait 计入空闲，不等同瞬时利用率",
                    if (percent == null) DataState.WAITING else DataState.OK)
                add("cpu.${cpu.name}.ticks", "${cpu.name} CPU 时间计数", "CPU", cpu.counters.joinToString(" "),
                    "USER_HZ 计数", "/proc/stat", "user nice system idle iowait irq softirq steal guest guest_nice；保留实际列数")
            }
            nextCpu = current.associateBy { it.name }
            fun total(key: String, label: String, value: Long?, instantaneous: Boolean = false) {
                val state = when {
                    key in invalidTotals -> DataState.INVALID
                    value == null -> DataState.UNAVAILABLE
                    else -> DataState.OK
                }
                val note = when {
                    state == DataState.INVALID -> "本次计数格式无效或出现重复行"
                    state == DataState.UNAVAILABLE -> "本次快照未提供该计数"
                    instantaneous -> "当前等待 I/O 完成的任务数，不是累计值"
                    else -> "所有 CPU 自启动以来的累计计数，非每秒速率"
                }
                add("cpu.stat.$key", label, "CPU", value?.toString(), if (instantaneous) "个" else "次",
                    "/proc/stat", note, state)
            }
            total("ctxt", "上下文切换", stats.contextSwitches)
            total("processes", "进程和线程创建", stats.processesCreated)
            total("intr", "中断处理", stats.interrupts)
            total("softirq", "软中断处理", stats.softInterrupts)
            total("procs_blocked", "等待 I/O 的任务", stats.blocked, instantaneous = true)
        }
        val meminfo = "/proc/meminfo"
        section("mem", "内存统计", "内存明细", meminfo) { text ->
            val availableKey = "MemAvailable"
            var malformedRows = 0
            var malformedAvailable = false
            val fields = LinuxMetrics.memory(text) { key ->
                malformedRows++
                if (key == availableKey) malformedAvailable = true
            }
            var reportedAvailable = false
            for (value in fields) {
                if (value.key == availableKey) {
                    reportedAvailable = true
                    if (malformedAvailable) continue
                }
                add("mem.${value.key}", value.key, "内存明细", value.value, value.unit, meminfo)
            }
            if (malformedAvailable || !reportedAvailable)
                add("mem.$availableKey", availableKey, "内存明细", null, null, meminfo,
                    if (malformedAvailable) "内核已报告该字段，但不是非负整数 kB" else "内核未提供该字段，不以 MemFree 代替",
                    if (malformedAvailable) DataState.INVALID else DataState.UNAVAILABLE)
            if (malformedRows > 0) add("mem", "内存统计", "内存明细", null, null, meminfo,
                "已跳过 $malformedRows 条格式异常的内存记录", DataState.INVALID)
        }
        val vm = "/proc/vmstat"
        section("vm", "虚拟内存事件", "内存明细", vm) { text ->
            val extraCounts = HashMap<String, Long?>()
            val events = LinuxMetrics.memoryEvents(text, extraCounts)
            fun event(key: String, label: String, count: Long?) {
                add("vm.$key", label, "内存明细", count?.toString(), "计数", vm,
                    if (count != null) "系统累计 $key，不代表当前内存压力或本应用用量" else if (key in extraCounts) "本次计数格式无效或出现重复行" else "内核未提供 $key",
                    if (count != null) DataState.OK else if (key in extraCounts) DataState.INVALID else DataState.UNAVAILABLE)
            }
            event("pgfault", "缺页事件", events.faults)
            event("pgmajfault", "主缺页事件", events.majorFaults)
            event("pswpin", "交换读入", events.swapIn)
            event("pswpout", "交换写出", events.swapOut)
            fun extraEvent(key: String, label: String, unit: String, meaning: String) {
                val amount = extraCounts[key]
                val state = when {
                    amount != null -> DataState.OK
                    key in extraCounts -> DataState.INVALID
                    else -> DataState.UNAVAILABLE
                }
                val note = when (state) {
                    DataState.OK -> meaning
                    DataState.INVALID -> "本次计数格式无效或出现重复行"
                    else -> "本次快照未提供该计数"
                }
                add("vm.$key", label, "内存明细", amount?.toString(), unit, vm, note, state)
            }
            val blockIoNote = "系统块 I/O 提交累计量，不代表完成量、交换页数或实时速率"
            extraEvent("pgpgin", "系统块 I/O 读入量", "KiB", blockIoNote)
            extraEvent("pgpgout", "系统块 I/O 写出量", "KiB", blockIoNote)
            extraEvent("allocstall", "全局直接回收次数", "次",
                "进入全局直接内存回收的累计次数，不代表阻塞时长、回收结果或当前内存压力")
            extraEvent("pgfree", "内核累计释放内存页", "页",
                "内核累计计入的释放页数，不是当前空闲页数、回收速率或本应用用量")
        }
        val disk = "/proc/diskstats"
        section("io.mmcblk0", "mmcblk0 整盘统计", "系统资源", disk) { text ->
            val stats = LinuxMetrics.mmcIo(text)
            if (stats == null) {
                add("io.mmcblk0", "mmcblk0 整盘统计", "系统资源", null, null, disk,
                    "统计表没有 mmcblk0 整盘行，未合计分区", DataState.UNAVAILABLE)
                return@section
            }
            fun io(key: String, label: String, count: Long, unit: String, detail: String = "整盘累计计数，非实时速率或单次延迟") =
                add("io.mmcblk0.$key", "mmcblk0 $label", "系统资源", count.toString(), unit, disk, detail)
            io("reads", "已完成读取", stats.reads, "次")
            io("readsMerged", "合并读取", stats.readsMerged, "次")
            io("sectorsRead", "读取扇区", stats.sectorsRead, "扇区")
            io("readMs", "读取耗时", stats.readMs, "ms")
            io("writes", "已完成写入", stats.writes, "次")
            io("writesMerged", "合并写入", stats.writesMerged, "次")
            io("sectorsWritten", "写入扇区", stats.sectorsWritten, "扇区")
            io("writeMs", "写入耗时", stats.writeMs, "ms")
            io("inFlight", "正在处理的 I/O", stats.inFlight, "项", "读取时正在处理的请求数，非累计值")
            io("busyMs", "I/O 活动时间", stats.busyMs, "ms")
            io("weightedMs", "加权 I/O 时间", stats.weightedMs, "ms")
        }
        section("load", "系统负载", "CPU", "/proc/loadavg") { text ->
            LinuxMetrics.load(text).forEach {
                val [label, note] = when (it.key) {
                    "runnable" -> "可运行任务数" to "内核当前运行或等待调度的任务数，不是 CPU 百分比"
                    "threads" -> "系统线程总数" to "内核当前线程总数，不含空闲线程，不是可运行任务数"
                    else -> "系统负载 ${it.key}" to "时段负载均值，不是 CPU 百分比"
                }
                add("load.${it.key}", label, "CPU", it.value, it.unit, "/proc/loadavg", note)
            }
        }
        section("network", "接口流量计数", "网络统计", "/proc/net/dev") { text ->
            var malformedRows = 0
            val counters = LinuxMetrics.network(text) { malformedRows++ }
            if (malformedRows > 0) add("network", "接口流量计数", "网络统计", null, null, "/proc/net/dev",
                "已跳过 $malformedRows 条格式异常的接口记录", DataState.INVALID)
            else if (counters.isEmpty()) add("network", "接口流量计数", "网络统计", null, null, "/proc/net/dev",
                "本次没有接口计数", DataState.UNAVAILABLE)
            val note = "当前接口的累计计数，不保证始于开机或跨接口重建连续；不读取报文、地址或通信内容"
            counters.forEach {
                val combined = when {
                    it.key.endsWith(".rx.dropped") -> "接收丢弃与接收遗漏之和"
                    it.key.endsWith(".rx.frame") -> "接收长度、溢出、CRC 和帧错误之和"
                    it.key.endsWith(".tx.carrier") -> "发送载波、中止、窗口和心跳错误之和"
                    else -> null
                }
                add("net.${it.key}", it.key, "网络统计", it.value, it.unit, "/proc/net/dev",
                    combined?.let { detail -> "$note；$detail" } ?: note)
            }
        }
        val onlinePath = CPU_ONLINE_PATH
        var online: List<IntRange>? = null
        section(CPU_ONLINE_KEY, "在线 CPU 列表", "CPU", onlinePath) { text ->
            online = LinuxMetrics.cpuList(text)
            add(CPU_ONLINE_KEY, "在线 CPU 列表", "CPU", text, null, onlinePath)
        }
        for (cpu in 0..3) {
            if (!valid()) return Snapshot(out, nextCpu)
            val base = "/sys/devices/system/cpu/cpu$cpu/"


            var active: Boolean? = null
            if (online?.any { cpu in it } == true) {
                active = true
                add("cpu$cpu.online", "CPU $cpu 在线状态（全局列表）", "CPU", "1", null, onlinePath,
                    "全局列表已确认在线，未读取本核心的 online 文件")
            } else section("cpu$cpu.online", "CPU $cpu 在线状态", "CPU", base + "online") {
                require(it == "0" || it == "1")
                active = it == "1"
                add("cpu$cpu.online", "CPU $cpu 在线状态", "CPU", it, null, base + "online")
            }
            for (attribute in frequencies) {
                val path = base + "cpufreq/" + attribute
                val currentFrequency = attribute.endsWith("_cur_freq")
                if (currentFrequency && active != true) {
                    add("cpu$cpu.$attribute", "CPU $cpu $attribute", "CPU", null, "kHz", path,
                        if (active == false) "本次 CPU 离线，不读取共享调频域的当前频率"
                        else "未确认本核心在线，不读取共享调频域的当前频率", DataState.UNAVAILABLE)
                    continue
                }
                section("cpu$cpu.$attribute", "CPU $cpu $attribute", "CPU", path) {
                    if (attribute == CPUFREQ_CPUINFO_CUR && it == "<unknown>") {
                        add("cpu$cpu.$attribute", "CPU $cpu $attribute", "CPU", null, "kHz", path,
                            "硬件未报告当前频率", DataState.UNAVAILABLE)
                        return@section
                    }
                    val khz = requireNotNull(it.toLongOrNull())
                    require(khz >= 0)
                    if (currentFrequency && khz == 0L) {
                        add("cpu$cpu.$attribute", "CPU $cpu $attribute", "CPU", null, "kHz", path,
                            "驱动未提供有效当前频率", DataState.UNAVAILABLE)
                    } else add("cpu$cpu.$attribute", "CPU $cpu $attribute", "CPU", it, "kHz", path,
                        if (attribute == CPUFREQ_SCALING_CUR) "驱动报告的请求频率，可能不等于硬件瞬时频率" else "CPUFreq 只读属性快照")
                }
            }
        }


        val available = "/sys/devices/system/cpu/cpu0/cpufreq/scaling_available_frequencies"
        section("cpu0.scaling_available_frequencies", "CPU 0 调频域可选频率", "CPU", available) { text ->
            val list = LinuxMetrics.cpuFrequencies(text)
            add("cpu0.scaling_available_frequencies", "CPU 0 调频域可选频率", "CPU",
                list.joinToString(", "), "kHz", available, "按驱动顺序列出，不代表当前频率")
        }
        val residency = "/sys/devices/system/cpu/cpu0/cpufreq/stats/time_in_state"
        section("cpu0.time_in_state", "CPU 0 调频域驻留统计", "CPU", residency) { text ->
            val ticks = LinuxMetrics.cpuTimeInState(text)
            add("cpu0.time_in_state", "CPU 0 调频域驻留统计", "CPU",
                ticks.entries.joinToString("；") { "${it.key} → ${it.value}" }, null, residency,
                "频率（kHz）→ 累计计数（USER_HZ），自统计开始或重置后累计，不是 CPU 占用率")
        }
        for ([alias, path] in rawPaths) section("raw.$alias", alias, "Tegra 与温度", path) {
            require(it.length <= 4096)
            add("raw.$alias", alias, "Tegra 与温度", it, "原值", path, "原固件 tegrastats/diag/init 记录的路径；未证实单位时不换算")
        }
        if (!valid()) return Snapshot(out, nextCpu)
        val root = File("/sys/class/thermal")
        var missing = DataState.UNAVAILABLE
        val directoryTrace = diagnostic?.takeIf { it.tracing }
        val directoryId = "linux.source.thermal.directory"
        val directoryStarted = if (directoryTrace == null) 0L else SystemClock.elapsedRealtimeNanos()
        directoryTrace?.field(directoryId, ReadTracePhase.START, directoryStarted)
        var directoryState = DataState.ERROR
        var zoneCount: Int? = null
        val zones = try {
            root.listFiles()?.asSequence()?.filter { it.name.matches(thermalZone) }?.take(32)?.toList().also {
                zoneCount = it?.size
                directoryState = if (it == null) DataState.UNAVAILABLE else DataState.OK
            }
        } catch (caught: SecurityException) {
            ReadTrace.failure(caught)
            missing = DataState.DENIED
            directoryState = DataState.DENIED
            null
        } finally {
            if (directoryTrace != null) {
                if (valid()) directoryTrace.field(directoryId, ReadTracePhase.FINISH, directoryStarted,
                    directoryState, request = root.path, response = zoneCount?.let { "standard_zone_count=$it" })
                else directoryTrace.field(directoryId, ReadTracePhase.CANCELLED, directoryStarted, request = root.path)
            }
        }
        if (zones.isNullOrEmpty()) {
            val note = when {
                missing == DataState.DENIED -> "无权列出标准温度区域"
                zones == null -> "未能列出温度区域目录，无法判断是否有标准温区"
                else -> "本次目录列表没有标准温区"
            }
            add("thermal", "标准温度区域", "Tegra 与温度", null, null, root.path, note, missing)
            add("thermalType", "温度区域名称", "Tegra 与温度", null, null, root.path, note, missing)
        }
        for (zone in zones.orEmpty()) {
            if (!valid()) break

            var name = zone.name
            val typePath = zone.path + "/type"
            val typeId = "thermalType.${zone.name}"
            val typeLabel = "${zone.name} 区域名称"
            section(typeId, typeLabel, "Tegra 与温度", typePath, 256) {
                require(it.none { ch -> ch < ' ' || ch == '\u007f' })
                name = it
                add(typeId, typeLabel, "Tegra 与温度", it, null, typePath, "内核区域名，不代表车内安装位置")
            }
            val path = zone.path + "/temp"
            section("thermal.${zone.name}", name, "Tegra 与温度", path) {
                val raw = requireNotNull(it.toLongOrNull())
                require(raw in -273150..2000000)
                add("thermal.${zone.name}", name, "Tegra 与温度", (raw / 1000.0).toString(), "°C", path,
                    "原始读数 $raw m°C，按标准 thermal_zone ABI 除以 1000，区域名称不保证对应车厢")
            }
        }
        add("gpu.scope", "GPU 统计范围", "Tegra 与温度", null, null, "原固件路径证据",
            "仅展示已识别 nvmap/内存控制器/AVP/VDE 统计；未确认 GPU 核心占用率的可读接口，不用这些值替代 GPU 利用率", DataState.UNSUPPORTED)
        return Snapshot(out, nextCpu)
    }


    private fun projectedReadResponse(id: String, rows: Map<String, Reading>, okFields: Int): String? {
        if (okFields == 0) return null
        fun value(key: String) = rows["linux.$key"]?.takeIf { it.state == DataState.OK }?.value
        fun summary(prefix: String, vararg keys: String): String? = buildString {
            for (key in keys) {
                val number = value("$prefix.$key") ?: continue
                if (number.toDoubleOrNull()?.isFinite() != true) continue
                if (isNotEmpty()) append(' ')
                append(key).append('=').append(number)
            }
        }.takeIf { it.isNotEmpty() }

        return when (id) {
            "cpu" -> listOfNotNull(value("cpu.cpu.ticks")?.let { "ticks=$it" },
                summary("cpu.stat", "ctxt", "processes", "intr", "softirq", "procs_blocked"))
                .joinToString(" ").takeIf { it.isNotEmpty() }
            "mem" -> summary("mem", "MemTotal", "MemAvailable", "MemFree", "Buffers", "Cached", "SwapTotal", "SwapFree")
            "vm" -> summary("vm", "pgfault", "pgmajfault", "pswpin", "pswpout", "pgpgin", "pgpgout", "allocstall")
            "io.mmcblk0" -> summary("io.mmcblk0", "reads", "readsMerged", "sectorsRead", "readMs", "writes",
                "writesMerged", "sectorsWritten", "writeMs", "inFlight", "busyMs", "weightedMs")
            "load" -> summary("load", "1m", "5m", "15m", "runnable", "threads")
            "network" -> {

                val totals = linkedMapOf<String, Long>()
                for ([key, row] in rows) {
                    if (!key.startsWith("linux.net.") || row.state != DataState.OK) continue
                    when (val metric = key.substringBeforeLast('.').substringAfterLast('.') + "." + key.substringAfterLast('.')) {
                        "rx.bytes", "tx.bytes", "rx.errors", "tx.errors" -> {
                            val n = row.value?.toULongOrNull() ?: continue
                            val total = totals[metric] ?: 0L

                            totals[metric] = if (total < 0L || n > (Long.MAX_VALUE - total).toULong()) -1L else total + n.toLong()
                        }
                    }
                }
                totals.entries.joinToString(" ") { [metric, total] ->
                    "$metric=${if (total < 0L) "overflow" else total.toString()}"
                }.ifEmpty { "parsed_fields=$okFields" }
            }
            CPU_ONLINE_KEY -> value(id)?.takeIf { it.isNotEmpty() && it.all { ch -> ch in '0'..'9' || ch == ',' || ch == '-' } }
            "cpu0.scaling_available_frequencies", "cpu0.time_in_state" -> value(id)
            else -> when {
                id.startsWith("thermal.") -> value(id)?.toDoubleOrNull()?.takeIf { it.isFinite() }?.toString()
                id.startsWith("cpu") || id.startsWith("raw.") -> value(id)?.toLongOrNull()?.toString()
                else -> value(id)?.toLongOrNull()?.toString() ?: "parsed_fields=$okFields"
            }
        }
    }

    private val rawPaths = linkedMapOf(
        "TMP411.remote_temp" to "/sys/bus/i2c/drivers/tmon-tmp411-sensor/4-004d/remote_temp",
        "陀螺仪.sysfs温度" to "/sys/devices/platform/spi_tegra.4/spi4.2/temp",
        "EMC.avg_activity" to "/sys/kernel/debug/tegra_actmon/emc/avg_activity",
        "AVP.avg_activity" to "/sys/kernel/debug/tegra_actmon/avp/avg_activity",
        "EMC.clock" to "/sys/kernel/debug/clock/emc/rate",
        "AVP.clock" to "/sys/kernel/debug/clock/avp.sclk/rate",
        "VDE.clock" to "/sys/kernel/debug/clock/vde/rate",
        "nvmap.generic.total_size" to "/sys/devices/platform/tegra-nvmap/misc/nvmap/heap-generic-0/total_size",
        "nvmap.generic.free_size" to "/sys/devices/platform/tegra-nvmap/misc/nvmap/heap-generic-0/free_size",
        "nvmap.generic.free_max" to "/sys/devices/platform/tegra-nvmap/misc/nvmap/heap-generic-0/free_max",
        "nvmap.iram.total_size" to "/sys/devices/platform/tegra-nvmap/misc/nvmap/heap-iram/total_size",
        "nvmap.iram.free_size" to "/sys/devices/platform/tegra-nvmap/misc/nvmap/heap-iram/free_size",
        "nvmap.iram.free_max" to "/sys/devices/platform/tegra-nvmap/misc/nvmap/heap-iram/free_max"
    )
}

@field:JvmSynthetic internal const val CPUFREQ_CPUINFO_CUR = "cpuinfo_cur_freq"
@field:JvmSynthetic internal const val CPUFREQ_SCALING_CUR = "scaling_cur_freq"
@field:JvmSynthetic internal const val CPUFREQ_SCALING_MIN = "scaling_min_freq"
@field:JvmSynthetic internal const val CPUFREQ_SCALING_MAX = "scaling_max_freq"
