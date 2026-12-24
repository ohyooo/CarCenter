package com.ohyooo.my16ada.preview.logs

import com.ohyooo.my16ada.preview.BaseViewModel


internal class LogCursor private constructor(val offset: Long, val number: Int, val previous: LogCursor?) {
    fun next(offset: Long) = LogCursor(offset, number + 1, this)

    companion object { val first = LogCursor(0L, 1, null) }
}

internal sealed interface LogRead {
    data object Unrequested : LogRead
    data object Loading : LogRead
    data object Failed : LogRead
    data class Finished(val endOffset: Long) : LogRead
}

internal data class LogUiState(
    val reports: Boolean = false,
    val file: String? = null,
    val choosing: Boolean = false,
    val chosen: Set<String> = emptySet(),
    val cursor: LogCursor = LogCursor.first,
    val generation: Long = 0,
    val read: LogRead = LogRead.Unrequested,
) {
    fun nextOffset(fileBytes: Long): Long? = (read as? LogRead.Finished)?.endOffset?.takeIf { it < fileBytes }
    fun uploadNames(): Set<String> = if (choosing) chosen else setOfNotNull(file)
}

internal data class LogReadRequest(val file: String, val offset: Long, val generation: Long)

internal sealed interface LogIntent {
    data class Category(val reports: Boolean) : LogIntent
    data class Open(val name: String) : LogIntent
    data class ToggleSelection(val filePresent: Boolean) : LogIntent
    data object FinishSelection : LogIntent
    data class Check(val name: String, val checked: Boolean) : LogIntent
    data class Directory(val names: Set<String>, val firstInCategory: String?) : LogIntent
    data object Previous : LogIntent
    data class Next(val fileBytes: Long) : LogIntent
    data object StartRead : LogIntent
    data object RetryRead : LogIntent
    data class ReadFinished(val generation: Long, val endOffset: Long?) : LogIntent
    data object InvalidateRead : LogIntent
}


internal class PreviewLogViewModel : BaseViewModel<LogUiState>(LogUiState()) {
    @IgnorableReturnValue
    fun dispatch(intent: LogIntent): LogReadRequest? {
        val s = state.value
        val next = when (intent) {
            is LogIntent.Category -> if (s.reports == intent.reports) s else s.copy(reports = intent.reports)
            is LogIntent.Open -> s.selectFile(intent.name).finishSelection()
            is LogIntent.ToggleSelection -> if (s.choosing) s.finishSelection()
                else s.copy(choosing = true, chosen = if (intent.filePresent) setOfNotNull(s.file) else emptySet())
            LogIntent.FinishSelection -> s.finishSelection()
            is LogIntent.Check -> if (!s.choosing || (intent.name in s.chosen) == intent.checked) s
                else s.copy(chosen = if (intent.checked) s.chosen + intent.name else s.chosen - intent.name)
            is LogIntent.Directory -> {
                val selected = s.file?.takeIf(intent.names::contains) ?: intent.firstInCategory
                val current = if (selected != s.file) s.selectFile(selected) else s
                if (current.chosen.all(intent.names::contains)) current else current.copy(chosen = current.chosen.intersect(intent.names))
            }
            LogIntent.Previous -> s.cursor.previous?.takeIf { s.read is LogRead.Finished || s.read === LogRead.Failed }
                ?.let { s.at(it) } ?: s
            is LogIntent.Next -> s.nextOffset(intent.fileBytes)?.let { s.at(s.cursor.next(it)) } ?: s
            LogIntent.StartRead -> if (s.file != null && s.read === LogRead.Unrequested)
                s.at(s.cursor) else s
            LogIntent.RetryRead -> if (s.file != null && s.read === LogRead.Failed) s.at(s.cursor) else s
            is LogIntent.ReadFinished -> if (s.generation == intent.generation && s.read === LogRead.Loading)
                s.copy(read = intent.endOffset?.let { LogRead.Finished(it) } ?: LogRead.Failed) else s
            LogIntent.InvalidateRead -> s.invalidate()
        }
        if (next === s) return null
        setState(next)
        return if (next.read === LogRead.Loading && next.generation != s.generation)
            LogReadRequest(requireNotNull(next.file), next.cursor.offset, next.generation) else null
    }

    private fun LogUiState.selectFile(name: String?) = copy(file = name, cursor = LogCursor.first,
        generation = generation + 1, read = LogRead.Unrequested)
    private fun LogUiState.at(position: LogCursor) = copy(cursor = position, generation = generation + 1, read = LogRead.Loading)
    private fun LogUiState.invalidate() = if (read === LogRead.Unrequested) this
        else copy(generation = generation + 1, read = LogRead.Unrequested)
    private fun LogUiState.finishSelection() = if (!choosing) this else copy(choosing = false, chosen = emptySet())
}
