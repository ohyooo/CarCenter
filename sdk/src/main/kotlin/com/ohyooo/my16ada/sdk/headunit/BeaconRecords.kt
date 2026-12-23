
package com.ohyooo.my16ada.sdk.headunit


internal class BeaconRecords(private var budget: Int, private val put: (String, Any?) -> Unit) {
    private var records = 0
    private var continuedRecords = 0
    private var shortLayouts = 0
    private var unknownKinds = 0

    fun decode(data: ByteArray, parts: List<IntRange>) {
        val status = collect(data, parts)
        put("dsss.recordCount", records)
        put("dsss.continuedCount", continuedRecords)
        put("dsss.shortLayoutCount", shortLayouts)
        put("dsss.unknownKindCount", unknownKinds)
        put("dsss.framing", status)
    }

    private fun collect(data: ByteArray, parts: List<IntRange>): String {
        fun u(at: Int) = data[at].toInt() and 255
        var pending: ByteArray? = null
        var written = 0
        for (range in parts) {
            var at = range.first
            val end = range.last + 1
            val previous = pending
            if (previous != null) {

                if (end - at <= 3 || previous[0] != data[at] ||
                    (previous[1].toInt() and 240) != (u(at + 1) and 240)) return "INVALID_CONTINUATION"
                val isFinal = u(at + 2) >= 128
                at += 3
                val n = minOf(end - at, previous.size - written)
                if (isFinal != (written + n == previous.size)) return "INCONSISTENT_LENGTH"
                data.copyInto(previous, written, at, at + n)
                written += n
                if (!isFinal) continue
                record(previous, 0, previous.size, true)
                pending = null
                at += n
            }
            while (at < end) {
                if (budget <= 0) return "FIELD_LIMIT"
                if (end - at < 6) return "SHORT_HEADER"
                val span = 6 + (u(at + 4) shl 8) + u(at + 5)
                val isFinal = u(at + 2) >= 128
                if (span > end - at) {
                    if (isFinal || span > data.size) return "SHORT_RECORD"
                    written = end - at
                    pending = ByteArray(span).also { data.copyInto(it, 0, at, end) }
                    break
                }

                if (!isFinal && span != end - at) return "AMBIGUOUS_BOUNDARY"
                record(data, at, span, false)
                at += span
            }
        }
        return when {
            budget < 0 -> "FIELD_LIMIT"
            pending != null -> "MISSING_CONTINUATION"
            else -> "FRAMED"
        }
    }



    private fun record(data: ByteArray, at: Int, size: Int, continued: Boolean) {
        val prefix = "dsss.${records++}."
        fun u(i: Int) = data[at + i].toInt() and 255
        fun tenths(i: Int) = ((u(i) shl 8) + u(i + 1)) / 10.0
        fun emit(key: String, value: Any) {
            if (budget-- > 0) put(prefix + key, value)
        }
        fun truncated() {
            shortLayouts++
            emit("shortLayout", true)
        }
        if (continued) continuedRecords++
        val id = u(0)
        emit("identifier", id)
        emit("serviceNumber", u(1) ushr 4)
        emit("firstFrameFlag", u(2) ushr 7)
        emit("continued", continued)
        emit("bodySize", size - 6)
        when (id) {
            1 -> {
                if (size < 16) return truncated()
                val heads = u(15)
                emit("beaconHeadCount", heads)
                val first = 28 + 12 * heads
                if (first > size) return truncated()
                val roads = u(first - 2)
                val count = u(first - 1)
                emit("roadInfoCount", roads)
                emit("serviceCount", count)
                if (first + count * 3 > size) return truncated()
                repeat(count) { i ->
                    val offset = first + i * 3
                    emit("service.$i.number", u(offset))
                    emit("service.$i.type", u(offset + 1) and 127)
                    emit("service.$i.state", u(offset + 1) ushr 7)
                    if (roads != 0) emit("service.$i.roadInfoNumber", u(offset + 2))
                }
            }
            2 -> {
                if (size < 7) return truncated()
                val category = u(6) and 1
                emit("category", category)
                if (category == 0) {
                    if (size < 14) return truncated()
                    emit("distanceToCrossing", tenths(12))
                    if (size <= 22) return
                    val count = u(22)
                    emit("crossingRouteCount", count)
                    var offset = 23
                    repeat(count) { i ->
                        if (budget < 0) return
                        if (offset + 4 > size) return truncated()
                        val route = "route.$i."
                        val stops = u(offset + 2)
                        val detailed = u(offset + 3) >= 128
                        emit(route + "number", u(offset))
                        emit(route + "stopLineCount", stops)
                        emit(route + "detailed", detailed)
                        offset += 4
                        if (!detailed) return@repeat

                        offset += 2 * stops
                        if (offset >= size) return truncated()
                        val starts = u(offset++)
                        emit(route + "startLineCount", starts)
                        offset += starts
                        if (offset >= size) return truncated()
                        val nodes = u(offset++)
                        emit(route + "nodeCount", nodes)
                        var extendedNodes = 0
                        var inLinks = 0
                        var outLinks = 0
                        repeat(nodes) {
                            if (offset + 2 > size) return truncated()
                            val extended = u(offset + 1) >= 128
                            if (extended) extendedNodes++
                            offset += if (extended) 10 else 2
                            if (offset >= size) return truncated()
                            val incoming = u(offset++)
                            offset += 10 * incoming
                            if (offset >= size) return truncated()
                            val outgoing = u(offset++)
                            offset += 3 * outgoing
                            if (offset > size) return truncated()
                            inLinks += incoming
                            outLinks += outgoing
                        }

                        emit(route + "extendedNodeCount", extendedNodes)
                        emit(route + "inLinkCount", inLinks)
                        emit(route + "outLinkCount", outLinks)
                    }
                }
            }
            3 -> {
                if (size < 9) return truncated()
                val n = u(8)
                val countOffset = 9 + (n + 1) / 2
                if (countOffset >= size) return truncated()
                emit("signalNumberCount", n)
                repeat(n) { i ->
                    val pair = u(9 + i / 2)
                    emit("signalNumber.$i", if (i % 2 == 0) pair ushr 4 else pair and 15)
                }
                val count = u(countOffset)
                emit("signalCount", count)
                var offset = countOffset + 1
                repeat(count) { i ->
                    if (offset >= size) return truncated()
                    val row = u(offset++)
                    val colors = row and 15
                    if (offset + colors * 6 > size) return truncated()
                    emit("signal.$i.number", row ushr 4)
                    emit("signal.$i.colorCount", colors)
                    repeat(colors) { j ->
                        if (budget < 0) return
                        val color = "signal.$i.color.$j."
                        emit(color + "state", u(offset))
                        emit(color + "blueDirection", u(offset + 1))
                        emit(color + "minSec", tenths(offset + 2))
                        emit(color + "maxSec", tenths(offset + 4))
                        offset += 6
                    }
                }
            }
            4, 6 -> {
                if (size < 7) return truncated()
                val count = u(6)
                emit("stopLineCount", count)
                var offset = 7
                repeat(count) { i ->
                    if (offset + 6 > size) return truncated()
                    val carry = id == 4 && u(offset) >= 128
                    val absolute = u(offset + 5) >= 128
                    val width = 6 + (if (carry) 4 else 0) + (if (absolute) 8 else 0)
                    if (offset + width > size) return truncated()
                    emit("stopLine.$i.laneNumber", if (id == 4) u(offset) and 127 else u(offset))
                    emit("stopLine.$i.laneCount", u(offset + 1))
                    emit("stopLine.$i.roadDistance", tenths(offset + 2))
                    offset += width
                }
            }
            5 -> {
                if (size < 13) return truncated()
                emit("restrictionType", (u(6) shl 1) + (u(7) ushr 7))
                emit("restrictionVehicleType", u(9))
                emit("criterionCount", u(12))
                val countOffset = 13 + u(12) * 2
                if (countOffset >= size) return truncated()
                val count = u(countOffset)
                emit("intervalCount", count)
                if (countOffset + 1 + count * 13 > size) return truncated()
                fun time(prefix: String, raw: Int) {

                    emit(prefix + "TimeCode", ((raw ushr 4) and 7) * 10 + (raw and 15))
                    emit(prefix + "HalfHour", raw >= 128)
                }
                repeat(count) { i ->
                    if (budget < 0) return
                    val offset = countOffset + 1 + 13 * i
                    emit("interval.$i.dayType", u(offset))
                    emit("interval.$i.dayOfWeek", u(offset + 1))
                    emit("interval.$i.day", u(offset + 2))
                    time("interval.$i.start", u(offset + 11))
                    time("interval.$i.end", u(offset + 12))
                }
            }
            8 -> {
                if (size < 13) return truncated()
                emit("supportDataDivision", u(6))
                emit("slowDownLine", tenths(7))
                emit("slowDownSpeedRaw", u(9))
                emit("detectionAreaCount", u(12))
            }
            9 -> {
                if (size < 7) return truncated()
                emit("detectionAreaInfoCount", u(6))
            }
            else -> {
                unknownKinds++
                emit("unknownIdentifier", true)
            }
        }
    }
}
