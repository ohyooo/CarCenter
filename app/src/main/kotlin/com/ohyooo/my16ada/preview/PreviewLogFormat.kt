package com.ohyooo.my16ada.preview

import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.ReadTraceEvent
import com.ohyooo.my16ada.sdk.ReadTracePhase
import com.ohyooo.my16ada.sdk.boundedReadText

internal enum class PreviewLogLevel { TRACE, DEBUG, INFO, WARN, ERROR }

private val logLabel = Regex("[a-zA-Z0-9_.-]{1,160}")
private val vinLike = Regex("(?<![A-Z0-9])(?=[A-HJ-NPR-Z0-9]{17}(?![A-Z0-9]))[A-HJ-NPR-Z0-9]{11}[0-9]{6}", RegexOption.IGNORE_CASE)
private val vinLabeled = Regex("""(?i)(\bvin\s*[=:]\s*["']?)([A-HJ-NPR-Z0-9]{17})(?![A-Z0-9])""")
private val privateLabel = Regex(
    """(?i)(?<![A-Za-z])(?:password|passwd|secret|private[_ -]?key|api[_ -]?key|access[_ -]?token|refresh[_ -]?token|credentials?|authorization|phone[_ -]?number|imei|imsi|mac[_ -]?address|bluetooth[_ -]?address|ssid|latitude|longitude)\s*[=:]|\bbearer\s+\S+"""
)


internal fun redactPreviewLog(text: String): String =
    if (privateLabel.containsMatchIn(text)) "[受保护字段]"
    else vinLike.replace(vinLabeled.replace(text) { it.groupValues[1] + it.groupValues[2].take(8) + "*********" }) {
        it.value.take(8) + "*********"
    }

private fun traceText(value: String?): String? = boundedReadText(value?.let(::redactPreviewLog))

private fun DataState?.severe(): Boolean = this == DataState.ERROR || this == DataState.INVALID || this == DataState.DENIED

internal fun traceLevel(event: ReadTraceEvent): PreviewLogLevel = when {
    event.phase == ReadTracePhase.TIMEOUT || event.state.severe() || event.counts.keys.any { it.severe() } -> PreviewLogLevel.ERROR
    event.phase == ReadTracePhase.NOT_SENT || event.phase == ReadTracePhase.NO_RECEIPT ||
        event.state == DataState.UNAVAILABLE || event.state == DataState.UNSUPPORTED -> PreviewLogLevel.WARN
    event.phase == ReadTracePhase.FINISH || event.phase == ReadTracePhase.CANCELLED ||
        event.phase == ReadTracePhase.OBSERVED -> PreviewLogLevel.INFO
    event.phase == ReadTracePhase.QUEUED || event.phase == ReadTracePhase.SHARED -> PreviewLogLevel.TRACE
    else -> PreviewLogLevel.DEBUG
}

internal fun traceLine(event: ReadTraceEvent): String = buildString {
    append("interface=").append(event.id.takeIf(logLabel::matches) ?: "unknown")
    append(" phase=").append(event.phase.name)
    if (event.startedNanos > 0) {
        append(" call=").append(event.startedNanos)
        if (event.phase != ReadTracePhase.START) append(" elapsed_ms=")
            .append((event.recordedNanos - event.startedNanos).coerceAtLeast(0L) / 1_000_000L)
    }
    event.state?.let { append(" state=").append(it.name) }
    event.caller?.let { append(" caller=").append(it.name) }
    event.catalogGroup?.takeIf(logLabel::matches)?.let { append(" catalog_group=").append(it) }
    event.catalogInvocation?.let { append(" catalog_call=").append(it) }
    if (event.androidBatchStartedNanos > 0) append(" android_batch=").append(event.androidBatchStartedNanos)
    if (event.sharedAndroidWorker) append(" android_worker=shared")
    if (event.counts.isNotEmpty()) append(" result_counts=").append(event.counts.entries.joinToString(",") { "${it.key.name}:${it.value}" })
    event.details.entries.asSequence().filter { logLabel.matches(it.key) }.take(16).forEach { (name, value) ->
        append(' ').append(name).append('=').append(value)
    }
    traceText(event.request)?.let { append(" request=\"").append(it).append('"') }
    traceText(event.response)?.let { append(" response=\"").append(it).append('"') }
}
