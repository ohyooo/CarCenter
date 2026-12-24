package com.ohyooo.my16ada.preview.driving

import com.ohyooo.my16ada.preview.BaseViewModel

internal enum class RecordHistoryResult { UNREAD, AVAILABLE, FAILED }
internal enum class RecordHistoryRead { IDLE, READING, READING_WITH_REFRESH_QUEUED }

internal data class RecordHistoryUiState(
    val selectedId: Long? = null,
    val result: RecordHistoryResult = RecordHistoryResult.UNREAD,
    val read: RecordHistoryRead = RecordHistoryRead.IDLE,

    val summaryRevision: Long = 0L,

    val playing: Boolean = false,
) {
    val needsInitialRead: Boolean get() = result == RecordHistoryResult.UNREAD && read == RecordHistoryRead.IDLE
}

internal sealed interface RecordHistoryIntent {
    data class Select(val id: Long?) : RecordHistoryIntent
    data class OpenRecord(val id: Long) : RecordHistoryIntent
    data object TogglePlayback : RecordHistoryIntent
    data class PlaybackChanged(val running: Boolean) : RecordHistoryIntent
    data class StatisticsChanged(val enabled: Boolean) : RecordHistoryIntent
    data class GpsRequested(val enabled: Boolean) : RecordHistoryIntent
    data object GpsConfirmed : RecordHistoryIntent
    data class RetentionSelected(val currentDays: Int, val selectedDays: Int) : RecordHistoryIntent
    data class RetentionConfirmed(val days: Int) : RecordHistoryIntent
    data object Refresh : RecordHistoryIntent
    data class ReadFinished(val success: Boolean, val selectedIdStillExists: Boolean) : RecordHistoryIntent
    data object Release : RecordHistoryIntent
}

internal sealed interface RecordHistoryEffect {
    data object ReadSummaries : RecordHistoryEffect
    data object OpenDetails : RecordHistoryEffect
    data object StartPlayback : RecordHistoryEffect
    data object PausePlayback : RecordHistoryEffect
    data class ChangeStatistics(val enabled: Boolean) : RecordHistoryEffect
    data object ConfirmGps : RecordHistoryEffect
    data object StartGps : RecordHistoryEffect
    data object StopGps : RecordHistoryEffect
    data class ConfirmRetention(val days: Int) : RecordHistoryEffect
    data class ChangeRetention(val days: Int) : RecordHistoryEffect
}

internal class RecordHistoryViewModel : BaseViewModel<RecordHistoryUiState>(RecordHistoryUiState()) {

    @IgnorableReturnValue
    fun dispatch(intent: RecordHistoryIntent): RecordHistoryEffect? {
        val old = state.value
        val next = when (intent) {
            is RecordHistoryIntent.Select -> old.copy(selectedId = intent.id)
            is RecordHistoryIntent.OpenRecord -> {
                setState(old.copy(selectedId = intent.id))
                return RecordHistoryEffect.OpenDetails
            }
            RecordHistoryIntent.TogglePlayback -> return if (old.playing)
                RecordHistoryEffect.PausePlayback else RecordHistoryEffect.StartPlayback
            is RecordHistoryIntent.PlaybackChanged -> old.copy(playing = intent.running)
            is RecordHistoryIntent.StatisticsChanged -> return RecordHistoryEffect.ChangeStatistics(intent.enabled)
            is RecordHistoryIntent.GpsRequested -> return if (intent.enabled)
                RecordHistoryEffect.ConfirmGps else RecordHistoryEffect.StopGps
            RecordHistoryIntent.GpsConfirmed -> return RecordHistoryEffect.StartGps
            is RecordHistoryIntent.RetentionSelected -> return if (intent.currentDays != intent.selectedDays)
                RecordHistoryEffect.ConfirmRetention(intent.selectedDays) else null
            is RecordHistoryIntent.RetentionConfirmed -> return RecordHistoryEffect.ChangeRetention(intent.days)
            RecordHistoryIntent.Release -> RecordHistoryUiState(selectedId = old.selectedId, summaryRevision = old.summaryRevision + 1)
            RecordHistoryIntent.Refresh -> old.copy(read = if (old.read == RecordHistoryRead.IDLE)
                RecordHistoryRead.READING else RecordHistoryRead.READING_WITH_REFRESH_QUEUED)
            is RecordHistoryIntent.ReadFinished -> {
                if (old.read == RecordHistoryRead.IDLE) return null
                old.copy(
                    selectedId = old.selectedId.takeIf { intent.selectedIdStillExists },
                    summaryRevision = old.summaryRevision + 1,
                    result = if (intent.success) RecordHistoryResult.AVAILABLE else RecordHistoryResult.FAILED,
                    read = if (old.read == RecordHistoryRead.READING_WITH_REFRESH_QUEUED)
                        RecordHistoryRead.READING else RecordHistoryRead.IDLE,
                )
            }
        }
        setState(next)
        return if (next.read == RecordHistoryRead.READING &&
            (intent == RecordHistoryIntent.Refresh || intent is RecordHistoryIntent.ReadFinished))
            RecordHistoryEffect.ReadSummaries else null
    }
}
