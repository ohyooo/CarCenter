package com.ohyooo.my16ada.preview.session

import com.ohyooo.my16ada.sdk.PermissionState
import com.ohyooo.my16ada.sdk.Reading

internal enum class ConnectionPhase { OFFLINE, CONNECTING, FAILED, LOCATION_ACCESS_LOST, WAITING, SYSTEM_ONLY, RECEIVING }

internal data class ConnectionUi(val phase: ConnectionPhase = ConnectionPhase.OFFLINE) {
    val connecting: Boolean get() = phase == ConnectionPhase.CONNECTING
    val active: Boolean get() = when (phase) {
        ConnectionPhase.WAITING, ConnectionPhase.SYSTEM_ONLY, ConnectionPhase.RECEIVING -> true
        else -> false
    }
}


internal class ReadingDelta(val fromRevision: Long, val ids: Set<String>)


internal class ReadingUi(
    val epoch: Long = 0L,
    val revision: Long = 0L,
    val rows: Map<String, Reading> = emptyMap(),
    val permissions: Map<String, PermissionState> = emptyMap(),
    val delta: ReadingDelta? = null,
    val fmSourceSinceElapsedMillis: Long? = null,
) {

    fun permission(name: String): PermissionState? = permissions[name]
}

internal data class SessionFrame(
    val connection: ConnectionUi = ConnectionUi(),
    val readings: ReadingUi = ReadingUi(),
    val recorderFailed: Boolean = false,
)
