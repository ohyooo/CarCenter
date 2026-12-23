
package com.ohyooo.my16ada.sdk

import android.os.SystemClock

public enum class ReadTracePhase { START, FINISH, NOT_SENT, QUEUED, SHARED, TIMEOUT, CANCELLED, OBSERVED, NO_RECEIPT }

public data class ReadTraceEvent(
    val id: String,
    val phase: ReadTracePhase,
    val startedNanos: Long,
    val recordedNanos: Long,
    val recordedAtMillis: Long,
    val state: DataState?,
    val counts: Map<DataState, Int>
) {

    public var details: Map<String, Long> = emptyMap()
        internal set

    public var request: String? = null
        internal set
    public var response: String? = null
        internal set
    public var caller: CatalogCaller? = null
        internal set
    public var catalogGroup: String? = null
        internal set
    public var catalogInvocation: Long? = null
        internal set

    public var androidBatchStartedNanos: Long = 0L
        internal set

    public var sharedAndroidWorker: Boolean = false
        internal set
}


public fun interface ReadTrace {
    public fun accept(event: ReadTraceEvent)

    public companion object {

        @Volatile public var listener: ReadTrace? = null


        public fun failure(error: Throwable) {
            val sink = ReadTraceBus.trace ?: return
            if (error is java.util.concurrent.CancellationException) return
            val frame = error.stackTrace.firstOrNull { it.className.startsWith("com.ohyooo.my16ada.") || it.className.startsWith("com.ohyooo.broker.") }
            val site = frame?.let { "${it.fileName}:${it.lineNumber} ${it.methodName}" } ?: "external"
            val cause = generateSequence(error) { it.cause }.take(6).last()
            sink.reportDetails("exception", ReadTracePhase.OBSERVED, 0L, DataState.ERROR,
                request = site, response = error.javaClass.name +
                    if (cause === error) "" else " cause=${cause.javaClass.name}")
        }
    }

    public fun report(id: String, phase: ReadTracePhase, startedNanos: Long, state: DataState? = null,
        counts: Map<DataState, Int> = emptyMap()) {
        reportDetails(id, phase, startedNanos, state, counts)
    }
}

internal fun ReadTrace.reportDetails(id: String, phase: ReadTracePhase, startedNanos: Long, state: DataState? = null,
    counts: Map<DataState, Int> = emptyMap(), details: Map<String, Long> = emptyMap(),
    request: String? = null, response: String? = null,
    androidBatchStartedNanos: Long = 0L, sharedAndroidWorker: Boolean = false) {
    val event = ReadTraceEvent(id, phase, startedNanos, SystemClock.elapsedRealtimeNanos(),
        System.currentTimeMillis(), state, counts).also {
        it.details = details
        it.androidBatchStartedNanos = androidBatchStartedNanos
        it.sharedAndroidWorker = sharedAndroidWorker
        it.request = boundedReadText(request ?: if (details.isEmpty()) id else "$id $details")
        it.response = boundedReadText(response ?: when {
            phase == ReadTracePhase.START -> null
            counts.isNotEmpty() -> counts.toString()
            else -> state?.name ?: phase.name
        })
    }
    try {
        accept(event)
    } catch (error: RuntimeException) {

        android.util.Log.e("MY16ADA", "Trace observer failed: ${error.javaClass.name}")
    }
}

private const val READ_TEXT_LIMIT = 128

public fun boundedReadText(text: String?): String? {
    text ?: return null

    var prefix = 0
    while (prefix < text.length && prefix < READ_TEXT_LIMIT) {
        val c = text[prefix]
        if (c !in ' '..'~' || c == '"' || c == '\\') break
        prefix++
    }
    if (prefix == text.length) return text
    if (prefix == READ_TEXT_LIMIT) return text.substring(0, prefix - 1) + '…'
    val out = StringBuilder(minOf(text.length, READ_TEXT_LIMIT))
    if (prefix > 0) out.append(text, 0, prefix)
    var at = prefix
    var lastToken = (prefix - 1).coerceAtLeast(0)
    while (at < text.length) {
        val code = Character.codePointAt(text, at)
        val width = Character.charCount(code)
        val token = when (code) {
            9 -> "\\t"
            10 -> "\\n"
            13 -> "\\r"
            34 -> "\\\""
            92 -> "\\\\"
            else -> if (code !in 32..126 && (Character.isISOControl(code) || code in 0xD800..0xDFFF ||
                code == 0x2028 || code == 0x2029 || Character.getType(code) == Character.FORMAT.toInt())) {
                text.substring(at, at + width).map {
                    "\\u" + it.code.toString(16).padStart(4, '0')
                }.joinToString("")
            } else null
        }
        if (out.length + (token?.length ?: width) > READ_TEXT_LIMIT) {
            if (out.length == READ_TEXT_LIMIT) out.setLength(lastToken)
            return out.append('…').toString()
        }
        lastToken = out.length
        if (token == null) out.appendCodePoint(code) else out.append(token)
        at += width
    }
    return out.toString()
}

internal fun <T> readTraceResponse(value: T, format: ((T) -> String?)?): String? {
    if (format == null) return when (value) {
        null -> "null"
        is Boolean -> value.toString()
        else -> null
    }
    return try { format(value) } catch (error: RuntimeException) {
        ReadTrace.failure(error)

        null
    }
}

internal fun Reading.traceNumber(): Long? =
    if (state == DataState.OK || state == DataState.CACHED) value?.toLongOrNull() else null

internal object ReadTraceBus {
    private val scoped = ThreadLocal<ReadTrace>()
    val trace: ReadTrace? get() = scoped.get() ?: ReadTrace.listener

    fun <T> withTrace(observer: ReadTrace?, action: () -> T): T {
        if (observer == null) return action()
        val previous = scoped.get()
        scoped.set(observer)
        return try { action() } finally {
            if (previous == null) scoped.remove() else scoped.set(previous)
        }
    }


    private val numericFields = setOf("angle", "voltage", "pulse", "fanDisplayLevel", "bcanStatus",
        "temperatureShift", "width", "height", "rssi", "linkSpeed", "brightness", "level", "volume")

    private fun Reading.traceField(index: Int): String {
        val key = id.substringAfterLast('.')
        val name = if (key in numericFields) key else "#$index"
        val content = when {
            value == null -> "null"
            value == "true" || value == "false" -> value
            key in numericFields && value.toDoubleOrNull()?.isFinite() == true -> value
            valueType in scalarTypes -> valueType
            else -> "present"
        }
        return "$name=$content/${state.name}"
    }

    private val scalarTypes = setOf("Int", "Long", "Float", "Double", "Boolean", "String")

    fun summary(rows: List<Reading>): String = buildString {
        append("fields=").append(rows.size)
        for ([index, row] in rows.withIndex()) {
            if (length >= READ_TEXT_LIMIT) break
            append(' ').append(row.traceField(index))
        }
    }

    fun finish(sink: ReadTrace, id: String, started: Long, rows: List<Reading>?, failure: DataState = DataState.ERROR,
        request: String? = null, response: String? = null) {
        val counts = rows?.groupingBy { it.state }?.eachCount().orEmpty()
        val state = when {
            rows == null -> failure
            rows.isEmpty() -> DataState.UNAVAILABLE
            else -> counts.keys.singleOrNull()
        }
        val details = if (id == "vehicle.honda.9") rows?.singleOrNull()?.traceNumber()
            ?.let { mapOf("result_display_raw" to it) }.orEmpty() else emptyMap()
        val result = response ?: rows?.let { summary(it) }
        sink.reportDetails(id, ReadTracePhase.FINISH, started, state, counts, details, request, result)
    }

    inline fun rows(id: String, classify: (Exception) -> DataState,
        parameters: Map<String, Long> = emptyMap(), request: String? = null,
        noinline response: ((List<Reading>) -> String?)? = null, execute: () -> List<Reading>): List<Reading> {
        val sink = trace ?: return execute()
        val started = SystemClock.elapsedRealtimeNanos()
        sink.reportDetails(id, ReadTracePhase.START, started, details = parameters, request = request)
        var rows: List<Reading>? = null
        var failure = DataState.ERROR
        try {
            return execute().also { rows = it }
        } catch (error: Exception) {
            failure = classify(error)
            throw error
        } finally {
            finish(sink, id, started, rows, failure, request, rows?.let { readTraceResponse(it, response) })
        }
    }

    inline fun <T> value(id: String, state: (T) -> DataState, classify: (Exception) -> DataState,
        parameters: Map<String, Long> = emptyMap(), request: String? = null,
        noinline response: ((T) -> String?)? = null, observer: ReadTrace? = trace, execute: () -> T): T {
        val sink = observer ?: return execute()
        val started = SystemClock.elapsedRealtimeNanos()
        sink.reportDetails(id, ReadTracePhase.START, started, details = parameters, request = request)
        var result = DataState.ERROR
        var content: String? = null
        try {
            return execute().also {
                result = state(it)
                content = readTraceResponse(it, response)
            }
        } catch (error: Exception) {
            result = classify(error)
            content = error.javaClass.name
            throw error
        } finally {
            sink.reportDetails(id, ReadTracePhase.FINISH, started, result, request = request, response = content)
        }
    }

    fun report(id: String, phase: ReadTracePhase, startedNanos: Long, state: DataState? = null,
        counts: Map<DataState, Int> = emptyMap(), request: String? = null, response: String? = null) {
        trace?.reportDetails(id, phase, startedNanos, state, counts, request = request, response = response)
    }
}
