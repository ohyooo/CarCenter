
package com.ohyooo.my16ada.sdk

import java.util.concurrent.atomic.AtomicLong


public enum class CatalogCaller {
    SDK_CLIENT, MAIN_SCREEN_REFRESH, READ_CHECK, PERMISSIONS_PANEL,
    CONNECT, RESUME, DISCONNECT, STOP_ACTIVITY, DASHBOARD_OBSERVER, AUDIO_OBSERVER, LEGACY_UNKNOWN,
    MANUAL_MEASUREMENT, MANUAL_CAMERA, TURN_CAMERA, AUDIO_SCREEN, AUDIO_COMMAND, LOCATION_DETAILS,
    INTERFACE_DETAIL, SYSTEM_STATS, CONNECTION_DETAILS
}

internal class CatalogAudit(
    private val caller: CatalogCaller,
    private val group: String,
    private val request: String? = null,
    downstream: ReadTrace? = ReadTraceBus.trace
) {
    private val invocation = next.incrementAndGet()
    val trace: ReadTrace? = downstream?.let { sink ->
        ReadTrace { event ->

            sink.accept(event.copy().also {
                it.details = event.details
                it.request = event.request
                it.response = event.response
                it.androidBatchStartedNanos = event.androidBatchStartedNanos
                it.sharedAndroidWorker = event.sharedAndroidWorker
                if (!event.sharedAndroidWorker) {
                    it.caller = caller
                    it.catalogGroup = group
                    it.catalogInvocation = invocation
                }
            })
        }
    }

    fun <T> run(accepted: (T) -> Boolean, action: (ReadTrace?) -> T): T {
        val outcome = try {
            ReadTraceBus.withTrace(trace) { action(trace) }
        } catch (error: RuntimeException) {
            trace?.reportDetails(group, ReadTracePhase.OBSERVED, 0L, DataState.ERROR,
                request = request, response = error.javaClass.simpleName)
            throw error
        }
        val didAccept = accepted(outcome)
        trace?.reportDetails(group, if (didAccept) ReadTracePhase.OBSERVED else ReadTracePhase.NOT_SENT, 0L,
            request = request, response = if (didAccept) "accepted" else "not_sent")
        return outcome
    }

    private companion object {
        val next = AtomicLong()
    }
}
