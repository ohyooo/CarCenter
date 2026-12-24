package com.ohyooo.my16ada.preview

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.preview.directory.SdkProductDirectory
import com.ohyooo.my16ada.preview.session.SessionRepository
import com.ohyooo.my16ada.sdk.CatalogCaller
import com.ohyooo.my16ada.sdk.CatalogEntry
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.HeadUnitCapability
import com.ohyooo.my16ada.sdk.Permission
import com.ohyooo.my16ada.sdk.ReadTrace
import com.ohyooo.my16ada.sdk.ReadTraceEvent
import com.ohyooo.my16ada.sdk.ReadTracePhase
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.ReadingMatcher
import com.ohyooo.my16ada.sdk.Subscription
import com.ohyooo.my16ada.sdk.boundedReadText
import com.ohyooo.my16ada.sdk.fromCpuMask
import com.ohyooo.my16ada.sdk.headunit.AndroidSection
import com.ohyooo.my16ada.sdk.isReceiptOnly
import com.ohyooo.my16ada.sdk.requiresSuTelemetry
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentLinkedQueue


internal class PreviewReadChecks(
    private val context: Context,
    private val live: SessionRepository,
    private val persist: (Long, List<String>) -> Unit,
    private val changed: () -> Unit,
) {
    enum class Outcome { RUNNING, COMPLETE, TIMEOUT, NOT_ACCEPTED, CANCELLED }
    enum class Filter { NEW, CACHED, EXISTING, PASSIVE, RECEIPT, UNREAD, ERROR, DENIED }
    enum class Lane(val title: Int) {
        ANDROID(R.string.check_android), LINUX(R.string.check_linux),
        VEHICLE_SNAPSHOT(R.string.check_existing_vehicle), DATABASE_SNAPSHOT(R.string.check_existing_database),
        PASSIVE(R.string.check_passive), SCOPE(R.string.check_not_requested),
    }
    enum class Progress(val label: Int) {
        WAITING(R.string.check_waiting_short), QUEUED(R.string.check_queued_short),
        SHARED(R.string.check_shared_short), READING(R.string.check_reading_short),
        RETURNED(R.string.check_returned_short), SHARED_RETURNED(R.string.check_shared_returned_short),
        NOT_SENT(R.string.check_receipt_not_sent), QUEUE_EXPIRED(R.string.check_queue_expired_short),
        TIMEOUT(R.string.check_timeout_short), CANCELLED(R.string.check_cancelled_short),
    }

    data class Row(
        val id: String,
        val label: String,
        val state: DataState,
        val value: String?,
        val time: Long,
        val source: String,
        val detail: String = "",
        val receipt: Boolean = false,
        val existing: Boolean = false,
        val lane: Lane = Lane.ANDROID,
        val logPhase: ReadTracePhase = if (lane == Lane.SCOPE) ReadTracePhase.NOT_SENT else ReadTracePhase.OBSERVED,
    ) {
        val key: Pair<Lane, String> get() = lane to id
        val filter: Filter get() = when {
            receipt -> Filter.RECEIPT
            lane == Lane.PASSIVE -> Filter.PASSIVE
            state == DataState.OK && existing -> Filter.EXISTING
            state == DataState.OK -> Filter.NEW
            state == DataState.CACHED -> Filter.CACHED
            state == DataState.INVALID || state == DataState.ERROR -> Filter.ERROR
            state == DataState.DENIED -> Filter.DENIED
            else -> Filter.UNREAD
        }
    }

    data class Report(
        val outcome: Outcome,
        val rows: List<Row>,
        val sections: List<AndroidSection>,
        val receipt: DataState?,
        val telemetryReceipt: DataState?,
        val passiveCallbacks: Int,
        val androidProgress: Progress,
        val linuxProgress: Progress,
        val androidFields: Int,
        val linuxFields: Int,
        val vehicleFields: Int,
        val databaseFields: Int,
        val runId: Long,
    ) {
        val groups: Map<Filter, List<Row>> by lazy(LazyThreadSafetyMode.NONE) { rows.groupBy(Row::filter) }
    }

    private class Request {
        var handle: Subscription? = null
        var phase: ReadTracePhase? = null
        var reply: DataState? = null
        var shared = false
        val terminal get() = phase == ReadTracePhase.NOT_SENT || phase == ReadTracePhase.TIMEOUT || phase == ReadTracePhase.CANCELLED
        fun progress(outcome: Outcome): Progress = when {
            reply != null -> if (shared) Progress.SHARED_RETURNED else Progress.RETURNED
            phase == ReadTracePhase.NOT_SENT -> Progress.NOT_SENT
            phase == ReadTracePhase.TIMEOUT -> Progress.TIMEOUT
            phase == ReadTracePhase.CANCELLED || outcome == Outcome.CANCELLED -> Progress.CANCELLED
            phase == ReadTracePhase.SHARED -> Progress.SHARED
            phase == ReadTracePhase.QUEUED && outcome != Outcome.RUNNING -> Progress.QUEUE_EXPIRED
            outcome != Outcome.RUNNING -> Progress.TIMEOUT
            phase == ReadTracePhase.START || phase == ReadTracePhase.FINISH -> Progress.READING
            phase == ReadTracePhase.QUEUED -> Progress.QUEUED
            else -> Progress.WAITING
        }
    }

    private class Run(
        val token: Long,
        val route: ReviewRoute,
        val entry: CatalogEntry?,
        val sections: List<AndroidSection>,
        val caller: CatalogCaller,
        val wall: Long,
        val window: ReadCheckWindow,
        val rootEnabled: Boolean,
    ) {
        val prefixes = entry?.let { ReadingMatcher(it.readingPrefixes) }
        val fieldFilter = entry?.channelFilter()
        val fields = linkedMapOf<String, Row>()
        val seenSections = mutableSetOf<AndroidSection>()
        val receipts = linkedMapOf<Pair<String, ReadTracePhase>, Row>()
        val existing = linkedMapOf<String, Row>()
        val passive = linkedMapOf<String, Row>()
        val traces = ConcurrentLinkedQueue<String>()
        val android = Request()
        val linux = Request()
        var androidSubmit = LongRange.EMPTY
        var linuxIssued = 0L
        var linuxWorkerStarted = 0L
        var linuxStamp: Long? = null
        var subscription: Subscription? = null
        var timeout: Runnable? = null
        var publication: Report? = null
        var revision = 0L
            private set
        var notification: Runnable? = null

        fun invalidatePublication() {
            publication = null
            revision++
        }
        val batch get() = route == READ_ONLY_CHECK

        fun <K> put(target: MutableMap<K, Row>, key: K, row: Row) {
            if (target[key] == row) return
            target[key] = row
            invalidatePublication()
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var sequence = 0L
    private var current: Run? = null
    private var batchResult: Report? = null
    private var entryResult: Pair<String, Report>? = null
    private var statisticsResult: Outcome? = null
    private val batchScope by lazy(LazyThreadSafetyMode.NONE) {
        val source = context.getString(Lane.SCOPE.title)
        val note = context.getString(R.string.check_receipt_not_sent)
        listOf(
            Row("scope.vendor", context.getString(R.string.check_scope_oem), DataState.UNAVAILABLE, null, 0L, source, note, lane = Lane.SCOPE),
            Row("scope.audio", context.getString(R.string.check_scope_audio), DataState.UNAVAILABLE, null, 0L, source, note, lane = Lane.SCOPE),
            Row("scope.operations", context.getString(R.string.check_scope_operations), DataState.UNAVAILABLE, null, 0L, source, note, lane = Lane.SCOPE),
        )
    }

    val inProgress: Boolean get() = current != null
    val canStart: Boolean get() = !inProgress && live.diagnosticCatalog != null
    val statisticsOutcome: Outcome? get() =
        if (current?.route in statisticsRoutes) Outcome.RUNNING else statisticsResult
    val batch: Report? get() = current?.takeIf(Run::batch)?.let { runningReport(it) } ?: batchResult
    fun entry(id: String): Report? = current?.takeIf { it.entry?.id == id }?.let { runningReport(it) }
        ?: entryResult?.takeIf { it.first == id }?.second

    fun startBatch() = start(READ_ONLY_CHECK, null, CHECK_SECTIONS, CatalogCaller.READ_CHECK)

    fun startStatistics(route: ReviewRoute) {
        if (route !in statisticsRoutes || !canStart || live.rootStats.running) return
        if (route == SYSTEM_STATISTICS && live.rootEnabled) {
            live.refreshRootTelemetry()
            live.rootStats.refresh()
        }
        start(route, null, listOf(AndroidSection.RUNTIME, AndroidSection.RAM, AndroidSection.TRAFFIC), CatalogCaller.SYSTEM_STATS)
    }

    fun startEntry(capability: HeadUnitCapability) {
        val section = manualSection(capability) ?: return
        start(INTERFACE_DETAILS, capability.meta, listOf(section), CatalogCaller.INTERFACE_DETAIL)
    }

    private fun start(route: ReviewRoute, entry: CatalogEntry?, sections: List<AndroidSection>, caller: CatalogCaller) {
        val catalog = live.diagnosticCatalog ?: return
        if (current != null || sections.isEmpty()) return
        val window = ReadCheckWindow(SystemClock.elapsedRealtimeNanos(), WINDOW_MS)
        val run = Run(++sequence, route, entry, sections, caller, System.currentTimeMillis(), window, live.rootEnabled)
        current = run
        when (route) {
            READ_ONLY_CHECK -> {
                batchResult = null
                live.forEachCurrentReading { row ->
                    val lane = snapshotLane(row) ?: return@forEachCurrentReading
                    if (!row.fromCpuMask()) run.existing[row.id] = describe(row, lane, batch = true, existing = true)
                }
            }
            INTERFACE_DETAILS -> entryResult = null
            in statisticsRoutes -> statisticsResult = null
            else -> Unit
        }
        val weak = WeakReference(this)
        val token = run.token
        val localTrace = run.traces.takeIf { run.batch }
        val trace = ReadTrace { event ->
            val linkedStart = event.id == ANDROID_SNAPSHOT && event.phase == ReadTracePhase.START
            if ((!event.sharedAndroidWorker || linkedStart) && window.openAt(event.recordedNanos))
                localTrace?.add(traceLine(event))

            if (event.id in TRACE_RECEIPTS) {
                val owner = weak.get()
                if (Looper.myLooper() == Looper.getMainLooper()) owner?.onTrace(token, event)
                else owner?.main?.post { weak.get()?.onTrace(token, event) }
            }

            ReadTrace.listener?.accept(event)
        }
        try {
            run.subscription = catalog.observeChanges(caller, false) { rows -> observe(run, rows) }
        } catch (e: RuntimeException) {
            run.traces.add("observer_error=${e.javaClass.simpleName}")
            run.android.phase = ReadTracePhase.NOT_SENT
            if (run.batch) run.linux.phase = ReadTracePhase.NOT_SENT
            finish(run, Outcome.NOT_ACCEPTED)
            return
        }
        if (current !== run) return
        fun submit(lane: Lane, request: Request, operation: () -> Subscription?) {
            try {
                request.handle = operation()
            } catch (e: RuntimeException) {
                run.traces.add("lane=$lane submission_error=${e.javaClass.simpleName}")
            }
            if (request.handle == null) {
                request.phase = ReadTracePhase.NOT_SENT
                run.invalidatePublication()
            }
        }
        submit(Lane.ANDROID, run.android) {


            if (run.batch) {
                val before = SystemClock.elapsedRealtimeNanos()
                catalog.readAndroidBefore(caller, window.deadlineMillis, trace).also { handle ->


                    if (handle != null) run.androidSubmit = (before + 1L) until SystemClock.elapsedRealtimeNanos()
                }
            } else catalog.readAndroidBefore(caller, window.deadlineMillis, trace, *sections.toTypedArray())
        }
        if (run.batch) submit(Lane.LINUX, run.linux) {
            run.linuxIssued = SystemClock.elapsedRealtimeNanos()
            catalog.readTelemetryBefore(caller, window.deadlineMillis, trace)
        }
        if (run.android.handle == null && (!run.batch || run.linux.handle == null)) {
            finish(run, Outcome.NOT_ACCEPTED)
            return
        }
        run.timeout = Runnable {
            val requests = if (run.batch) listOf(run.android, run.linux) else listOf(run.android)
            val unfinished = requests.any { it.reply == null && (!it.terminal || it.phase == ReadTracePhase.TIMEOUT) }
            val outcome = when {
                unfinished -> Outcome.TIMEOUT
                requests.none { it.reply != null } -> Outcome.NOT_ACCEPTED
                else -> Outcome.COMPLETE
            }
            finish(run, outcome)
        }.also { main.postDelayed(it, (window.deadlineMillis - SystemClock.elapsedRealtime()).coerceAtLeast(0L)) }
        cancelNotification(run)
        changed()
    }


    private fun notifyLater(run: Run, before: Long) {
        if (current !== run || run.revision == before || run.notification != null ||
            (!run.batch && run.entry == null)) return
        run.notification = Runnable {
            run.notification = null

            if (current === run && run.publication == null) changed()
        }.also { main.postDelayed(it, REDRAW_MS) }
    }

    private fun cancelNotification(run: Run) {
        run.notification?.let(main::removeCallbacks)
        run.notification = null
    }

    private fun onTrace(token: Long, event: ReadTraceEvent) {
        val run = current?.takeIf { it.token == token } ?: return
        if (!run.window.openAt(event.recordedNanos)) return


        if (event.sharedAndroidWorker && (!run.batch || event.id != ANDROID_SNAPSHOT || event.phase != ReadTracePhase.START)) return
        val before = run.revision
        val lane = if (event.id == LINUX_SNAPSHOT || event.id == LINUX_CATALOG) Lane.LINUX else Lane.ANDROID
        val request = if (lane == Lane.LINUX) run.linux else run.android
        val snapshot = event.id == ANDROID_SNAPSHOT || event.id == LINUX_SNAPSHOT
        if (snapshot && event.phase == ReadTracePhase.START) {
            if (lane == Lane.ANDROID) run.window.link(event.details["request_created_nanos"])
            else run.linuxWorkerStarted = event.startedNanos
        }
        if (snapshot && !request.terminal) {
            val previousProgress = request.progress(Outcome.RUNNING)
            if (event.sharedAndroidWorker || event.phase == ReadTracePhase.SHARED) request.shared = true

            if (request.phase != ReadTracePhase.SHARED || event.phase in TERMINAL_OR_FINISH || event.phase == ReadTracePhase.START)
                request.phase = event.phase
            if (previousProgress != request.progress(Outcome.RUNNING)) run.invalidatePublication()
        }

        if ((snapshot && event.phase in RECEIPTS) || (!snapshot && event.phase == ReadTracePhase.OBSERVED)) {
            val label = context.getString(when (event.phase) {
                ReadTracePhase.QUEUED -> R.string.check_receipt_queue
                ReadTracePhase.SHARED -> R.string.check_receipt_shared
                ReadTracePhase.NOT_SENT -> R.string.check_receipt_not_sent
                ReadTracePhase.TIMEOUT -> R.string.check_receipt_timeout
                ReadTracePhase.CANCELLED -> R.string.check_cancelled
                ReadTracePhase.FINISH -> R.string.check_receipt_return
                else -> R.string.check_receipt_accepted
            })
            run.put(run.receipts, event.id to event.phase, Row(event.id + "." + event.phase.name, label,
                event.state ?: DataState.WAITING, null, event.recordedAtMillis, context.getString(lane.title),
                event.response.orEmpty(), receipt = true, lane = lane, logPhase = event.phase))
        }
        notifyLater(run, before)
    }

    private fun observe(run: Run, batch: List<Reading>) {
        if (current !== run) return
        if (batch.isEmpty()) {
            finish(run, Outcome.CANCELLED)
            return
        }
        val now = SystemClock.elapsedRealtimeNanos()
        if (!run.window.openAt(now)) return
        val before = run.revision
        var androidReturned = false
        for (reading in batch) {

            if (reading.requiresSuTelemetry && (!run.rootEnabled || !live.rootEnabled) &&
                (reading.state == DataState.OK || reading.state == DataState.CACHED)) continue
            val id = reading.id
            if (run.batch && isPassive(reading, run.window.startMillis, now / NANOS_PER_MS)) {
                if (!reading.isReceiptOnly() && !reading.fromCpuMask())
                    run.put(run.passive, id, describe(reading, Lane.PASSIVE, batch = true, existing = true))
                continue
            }
            val lane = if (id.startsWith("linux.")) Lane.LINUX else Lane.ANDROID
            val stamp = reading.requestStartedNanos
            val matches = if (lane == Lane.ANDROID) {
                run.window.matches(stamp, now) || (run.batch && stamp in run.androidSubmit && stamp <= now &&
                    AndroidSection.forPrefix(id) == AndroidSection.RUNTIME)
            } else


                run.batch && run.linuxIssued > 0 && stamp in run.linuxIssued..run.linuxWorkerStarted &&
                    stamp <= now && (run.linuxStamp == null || run.linuxStamp == stamp)
            if (!matches) {
                if (reading.state == DataState.DENIED || reading.state == DataState.UNAVAILABLE) {

                    fun invalidate(rows: MutableMap<String, Row>) {
                        rows[id]?.let { run.put(rows, id, it.copy(state = reading.state, value = null, time = reading.observedAtMillis)) }
                    }
                    invalidate(run.fields)
                    invalidate(run.existing)
                    invalidate(run.passive)
                }
                continue
            }
            if (lane == Lane.LINUX) run.linuxStamp = stamp
            val receipt = id == ANDROID_SNAPSHOT || id == LINUX_RECEIPT
            if (receipt) {
                if (lane == Lane.ANDROID) {
                    if (run.android.reply != reading.state) run.invalidatePublication()
                    run.android.reply = reading.state
                    androidReturned = true
                } else {
                    if (run.linux.reply != reading.state) run.invalidatePublication()
                    run.linux.reply = reading.state
                }
                run.put(run.receipts, id to ReadTracePhase.OBSERVED, describe(reading, lane, run.batch))
                continue
            }
            if (reading.isReceiptOnly() || reading.fromCpuMask()) continue
            if (lane == Lane.ANDROID) {
                val section = AndroidSection.forPrefix(id) ?: continue
                if (section !in run.sections) continue
                if (run.prefixes?.matches(id) == false || run.fieldFilter?.invoke(id) == false) {
                    if (reading.state != DataState.DENIED || (id != section.stateId && id != section.errorId)) continue
                }
                run.seenSections.add(section)
            }
            run.put(run.fields, id, describe(reading, lane, run.batch))
        }

        if (androidReturned && !run.batch) finish(run, Outcome.COMPLETE)
        else notifyLater(run, before)
    }

    private fun describe(reading: Reading, lane: Lane, batch: Boolean, existing: Boolean = false): Row {
        val receipt = reading.isReceiptOnly()
        val state = when {
            reading.expired -> DataState.UNAVAILABLE
            !receipt && (reading.state == DataState.OK || reading.state == DataState.CACHED) &&
                reading.value.isNullOrBlank() -> DataState.UNAVAILABLE
            else -> reading.state
        }
        val value = if (receipt || (state != DataState.OK && state != DataState.CACHED)) null
            else SdkProductDirectory.displayValue(context, reading) ?: if (batch) safeSystemValue(reading) else null
        val detail = when {
            !batch -> boundedReadText(reading.detail).orEmpty()
            value == null && !receipt && (state == DataState.OK || state == DataState.CACHED) ->
                context.getString(R.string.check_value_omitted)
            else -> ""
        }

        val source = if (batch) context.getString(lane.title) else reading.source
        return Row(reading.id, reading.label, state, value, reading.observedAtMillis, source, detail, receipt, existing, lane)
    }

    fun leavePage() { current?.let { finish(it, Outcome.CANCELLED, notify = false) } }

    fun clear() {
        leavePage()
        batchResult = null
        entryResult = null
        statisticsResult = null
    }


    private fun runningReport(run: Run): Report =
        run.publication ?: report(run, Outcome.RUNNING).also { run.publication = it }

    private fun report(run: Run, outcome: Outcome): Report {
        val rows = ArrayList<Row>(run.fields.size + run.receipts.size + run.existing.size + run.passive.size +
            (if (outcome == Outcome.RUNNING) 0 else run.sections.size) + (if (run.batch) batchScope.size else 0))
        var androidFields = 0
        var linuxFields = 0
        for (row in run.fields.values) {
            rows.add(row)
            if (row.lane == Lane.ANDROID) androidFields++
            else if (row.lane == Lane.LINUX) linuxFields++
        }
        if (outcome != Outcome.RUNNING) for (section in run.sections) {
            if (section in run.seenSections) continue
            val state = run.android.reply?.takeIf { st -> st == DataState.DENIED || st == DataState.ERROR }
                ?: DataState.UNAVAILABLE
            val notSent = run.android.phase == ReadTracePhase.NOT_SENT
            rows.add(Row(section.stateId, section.key, state, null, 0L, context.getString(Lane.ANDROID.title),
                context.getString(if (notSent) R.string.check_receipt_not_sent else R.string.check_no_channel),
                logPhase = if (notSent) ReadTracePhase.NOT_SENT else ReadTracePhase.NO_RECEIPT))
        }
        rows.addAll(run.receipts.values)
        var vehicleFields = 0
        var databaseFields = 0
        for (row in run.existing.values) {
            rows.add(row)
            if (row.receipt) continue
            if (row.lane == Lane.VEHICLE_SNAPSHOT) vehicleFields++
            else if (row.lane == Lane.DATABASE_SNAPSHOT) databaseFields++
        }
        rows.addAll(run.passive.values)
        if (run.batch) rows.addAll(batchScope)
        return Report(outcome, rows,
            run.sections, run.android.reply, run.linux.reply, run.passive.size, run.android.progress(outcome), run.linux.progress(outcome),
            androidFields, linuxFields, vehicleFields, databaseFields, run.token)
    }

    private fun finish(run: Run, outcome: Outcome, notify: Boolean = true) {
        if (current !== run) return
        current = null
        cancelNotification(run)
        run.timeout?.let(main::removeCallbacks)
        for ((name, handle) in listOf("android" to run.android.handle, "linux" to run.linux.handle,
            "observer" to run.subscription)) {
            try { handle?.cancel() } catch (e: RuntimeException) {
                run.traces.add("cancel_${name}_error=${e.javaClass.simpleName}")
            }
        }
        if (run.batch) {
            val report = report(run, outcome)
            batchResult = report
            persist(run.wall, buildList {
                add("time_ms=${run.wall} caller=${run.caller} phase=START android_sections=${run.sections.joinToString(",") { it.key }} " +
                    "linux_scope=system_telemetry root_opted_in=${run.rootEnabled} oem_active_requests=false vehicle_commands=false")
                addAll(run.traces)
                for (row in report.rows) {
                    add("time_ms=${row.time.takeIf { it > 0L } ?: "not_observed"} interface=${safe(row.id)} " +
                        "phase=${row.logPhase} " +
                        "lane=${row.lane.name} receipt=${row.receipt} " +
                        "state=${row.state} source=\"${safe(row.source)}\" response=\"${safe(row.value)}\" detail=\"${safe(row.detail)}\"")
                }
                add("time_ms=${System.currentTimeMillis()} caller=${run.caller} phase=END result=$outcome " +
                    "android=${report.androidProgress} android_receipt=${report.receipt ?: "not_observed"} android_fields=${report.androidFields} " +
                    "linux=${report.linuxProgress} linux_receipt=${report.telemetryReceipt ?: "not_observed"} linux_fields=${report.linuxFields} " +
                    "vehicle_snapshot_fields=${report.vehicleFields} database_snapshot_fields=${report.databaseFields} " +
                    "passive_callback_channels=${report.passiveCallbacks} " +
                    "elapsed_ms=${(SystemClock.elapsedRealtime() - run.window.startMillis).coerceAtLeast(0L)}")
            })
        } else if (run.entry != null) entryResult = run.entry.id to report(run, outcome)
        else statisticsResult = outcome
        if (notify) changed()
    }

    companion object {
        private fun traceLine(event: ReadTraceEvent): String {
            val elapsed = if (event.startedNanos > 0 && event.recordedNanos >= event.startedNanos)
                ((event.recordedNanos - event.startedNanos) / NANOS_PER_MS).toString() else "not_observed"
            return "time_ms=${event.recordedAtMillis} interface=${safe(event.id)} phase=${event.phase} " +
                "state=${event.state ?: "not_observed"} elapsed_ms=$elapsed shared_worker=${event.sharedAndroidWorker} " +
                "request=\"${event.request ?: "—"}\" response=\"${event.response ?: "—"}\""
        }

        private fun safe(value: String?) = boundedReadText(value?.takeIf(String::isNotBlank)) ?: "—"
        private val statisticsRoutes = setOf(SYSTEM_STATISTICS, SYSTEM_STATISTICS_ROOT_DISABLED)
        private const val REDRAW_MS = 250L
        private const val WINDOW_MS = 5_000L
        private const val ANDROID_SNAPSHOT = "hu.snapshot.state"
        private const val ANDROID_CATALOG = "catalog.read.android"
        private const val LINUX_SNAPSHOT = "linux.snapshot"
        private const val LINUX_CATALOG = "catalog.read.linux"
        private const val LINUX_RECEIPT = "linux.connection"
        private const val NANOS_PER_MS = 1_000_000L
        private val TRACE_RECEIPTS = setOf(ANDROID_SNAPSHOT, ANDROID_CATALOG, LINUX_SNAPSHOT, LINUX_CATALOG)
        private val TERMINAL_OR_FINISH = setOf(ReadTracePhase.NOT_SENT, ReadTracePhase.TIMEOUT,
            ReadTracePhase.CANCELLED, ReadTracePhase.FINISH)
        private val RECEIPTS = TERMINAL_OR_FINISH + setOf(ReadTracePhase.QUEUED, ReadTracePhase.SHARED)
        private val manual = setOf(AndroidSection.RUNTIME, AndroidSection.RAM, AndroidSection.STORAGE, AndroidSection.UI)
        private val CHECK_SECTIONS = AndroidSection.entries.filterNot(AndroidSection::isAudioSection)
        private val SAFE_ANDROID_SCALARS = setOf(AndroidSection.RUNTIME, AndroidSection.SCREEN, AndroidSection.DISPLAY,
            AndroidSection.RAM, AndroidSection.STORAGE, AndroidSection.TRAFFIC, AndroidSection.POWER, AndroidSection.BATTERY)
        private val SAFE_LINUX_SCALARS = listOf("linux.cpu.", "linux.mem.", "linux.vm.", "linux.load.", "linux.io.", "linux.net.")

        private fun safeSystemValue(reading: Reading): String? {
            val value = reading.value?.takeIf { it.length <= 48 } ?: return null
            if (AndroidSection.forPrefix(reading.id) !in SAFE_ANDROID_SCALARS &&
                SAFE_LINUX_SCALARS.none { reading.id.startsWith(it) }) return null
            if (value != "true" && value != "false" && value.toDoubleOrNull()?.isFinite() != true) return null
            return listOfNotNull(value, reading.unit?.takeIf { it.length <= 20 }).joinToString(" ")
        }

        private fun snapshotLane(reading: Reading): Lane? = when {
            reading.id.startsWith("database.") -> Lane.DATABASE_SNAPSHOT
            reading.id.startsWith("vehicle.") || (reading.id.startsWith("hu.") && reading.id != ANDROID_SNAPSHOT &&
                AndroidSection.forPrefix(reading.id) == null) -> Lane.VEHICLE_SNAPSHOT
            else -> null
        }

        private fun isPassive(reading: Reading, windowStart: Long, now: Long): Boolean {
            if (reading.hasCallbackProof()) reading.callbackReceipt?.let {
                return it.registeredAtElapsedMillis in 1L..<windowStart && it.receivedAtElapsedMillis in (windowStart + 1)..now
            }
            return reading.sensorReceipt?.let {
                it.registeredAtElapsedMillis in 1L..<windowStart && it.receivedAtElapsedMillis in (windowStart + 1)..now
            } ?: false
        }

        fun manualSection(capability: HeadUnitCapability): AndroidSection? {
            val entry = capability.meta
            if (capability.permission != Permission.ALLOW || entry.kind != "AndroidAPI" ||
                entry.provider != "headunit" || entry.operation != "QUERY" || entry.requiredPermission.isNotBlank() ||
                !capability.hasPublicReadings || !entry.hasDirectReadings()) return null
            val section = entry.readingPrefixes.firstOrNull()?.let(AndroidSection::forPrefix)
            return section?.takeIf { it in manual && entry.readingPrefixes.all { prefix -> AndroidSection.forPrefix(prefix) == it } }
        }
    }
}


internal class ReadCheckWindow(private val clickedAt: Long, durationMillis: Long) {
    val startMillis = clickedAt / 1_000_000L
    val deadlineMillis = startMillis + durationMillis
    private val deadlineNanos = deadlineMillis * 1_000_000L
    private var requestStamp: Long? = null

    fun openAt(atNanos: Long): Boolean = atNanos in clickedAt until deadlineNanos

    fun link(stamp: Long?) {
        if (requestStamp == null && stamp != null && openAt(stamp)) requestStamp = stamp
    }

    fun matches(stamp: Long, observedAtNanos: Long): Boolean = stamp == requestStamp &&
        observedAtNanos >= stamp && openAt(observedAtNanos)
}
