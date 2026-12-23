
package com.ohyooo.my16ada.sdk.headunit

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock


internal class TcuDiagnosticStream {
    data class Progress(
        val bytes: Int, val nonEmptyRows: Int, val maxColumns: Int, val dataRows: Int, val rowsWithColumns: Int,
        val tableRows: Int
    )

    private class Series(val total: Int, type: Int) {


        private val displayColumns = if (type == 4) 3 else 2
        private var headerPending = type == 4
        private var physicalRows = 0
        var tableRows = 0
            private set
        var dataRows = 0
        var rowsWithColumns = 0
        var last = 0
        var receivedAt = 0L
        var bytes = 0
        var rows = 0
        var columns = 1
        var maxColumns = 0
        var pendingCr = false
        var hasContent = false



        fun consume(text: String, size: Int, lastFragment: Boolean) {
            var encoded = 0
            var highSurrogate = false
            for (c in text) {

                encoded += when {
                    highSurrogate -> {
                        require(c in '\uDC00'..'\uDFFF')
                        highSurrogate = false
                        4
                    }
                    c < '\u0080' -> 1
                    c < '\u0800' -> 2
                    c in '\uD800'..'\uDBFF' -> { highSurrogate = true; 0 }
                    else -> { require(c !in '\uDC00'..'\uDFFF' && c != '\uFFFD'); 3 }
                }
                if (pendingCr) {
                    pendingCr = false
                    if (c == '\n') {
                        endRow()
                        continue
                    }
                    hasContent = true
                }
                if (c == '\r') pendingCr = true else {
                    hasContent = true
                    if (c == '\t') columns++
                }
            }
            require(!highSurrogate && encoded == size)
            bytes += size
            if (lastFragment) {
                endRow()

                if (bytes == 0) tableRows = 1
            }
        }

        private fun endRow() {
            physicalRows++
            if (hasContent || pendingCr) {

                tableRows = physicalRows
                rows++
                maxColumns = maxOf(maxColumns, columns)
                if (!headerPending) {
                    dataRows++
                    if (columns >= displayColumns) rowsWithColumns++
                }
            }
            headerPending = false
            hasContent = false
            columns = 1
        }
    }

    private val series = arrayOfNulls<Series>(4)
    private val stateLock = ReentrantLock()

    fun reset() = stateLock.withLock { series.fill(null) }



    fun accept(type: Int, index: Int, total: Int, size: Int, text: String?, now: Long): Progress? = stateLock.withLock {
        require(type in 1..4)
        val slot = type - 1
        val previous = series[slot]
        series[slot] = null
        require(index in 1..total && total <= 127 && size in 0..32767 && text != null)
        val current = if (index == 1) Series(total, type) else {

            require(previous != null && previous.total == total && previous.last + 1 == index &&
                now - previous.receivedAt in 0L..30_000L)
            previous
        }
        current.consume(text, size, index == total)
        if (index == total) return Progress(current.bytes, current.rows, current.maxColumns,
            current.dataRows, current.rowsWithColumns, current.tableRows)
        current.last = index
        current.receivedAt = now
        series[slot] = current
        return null
    }
}
