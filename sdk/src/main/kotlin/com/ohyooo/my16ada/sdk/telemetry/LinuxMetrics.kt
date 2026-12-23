
package com.ohyooo.my16ada.sdk.telemetry


public object LinuxMetrics {
    private const val CPU_TOTAL_FIELDS = 8
    private val whitespace = Regex("\\s+")
    private val cpuName = Regex("cpu[0-9]*")
    private val cpuRange = Regex("([0-9]+)(?:-([0-9]+))?")
    private val interfaceName = Regex("[A-Za-z0-9_.-]{1,32}")
    private val loadDecimal = Regex("[0-9]+(?:\\.[0-9]+)?")
    public data class Value(val key: String, val value: String, val unit: String? = null)
    public data class Cpu(val name: String, val counters: List<Long>) {
        public val total: Long
            get() {
                val counters = counters.iterator()
                var total = 0L
                var fields = 0
                while (fields < CPU_TOTAL_FIELDS && counters.hasNext()) {
                    total += counters.next()
                    fields++
                }
                return total
            }
        public val idle: Long get() = counters[3] + (counters.getOrNull(4) ?: 0L)
    }


    internal fun cpuList(text: String): List<IntRange> {
        var previous = -1
        return text.trim().split(',').map { part ->
            val match = requireNotNull(cpuRange.matchEntire(part))
            val first = match.groupValues[1].toInt()
            val last = match.groups[2]?.value?.toInt() ?: first
            require(first > previous && last >= first)
            previous = last
            first..last
        }
    }

    private fun cpuFrequencyNumber(token: String): Long {
        require(token.all { it in '0'..'9' })
        return token.toLong()
    }


    public fun cpuFrequencies(text: String): List<Long> = text.trim().split(whitespace).map {
        cpuFrequencyNumber(it).also { khz -> require(khz > 0) }
    }


    public fun cpuTimeInState(text: String): Map<Long, Long> {
        val ticks = linkedMapOf<Long, Long>()
        for (line in text.lineSequence()) {
            if (line.isBlank()) continue
            val columns = line.trim().split(whitespace, limit = 3)
            require(columns.size == 2)
            val khz = cpuFrequencyNumber(columns[0])
            val count = cpuFrequencyNumber(columns[1])
            require(khz > 0 && count >= 0 && khz !in ticks)
            ticks[khz] = count
        }
        require(ticks.isNotEmpty())
        return ticks
    }

    public data class CpuStat(
        val cpus: List<Cpu>, val contextSwitches: Long?, val processesCreated: Long?,
        val blocked: Long?, val interrupts: Long?, val softInterrupts: Long?
    )

    public fun cpu(text: String): List<Cpu> = cpuStat(text).cpus


    public fun cpuStat(text: String): CpuStat = parseCpuStat(text, null, omitAmbiguousCpu = false)


    internal fun cpuStat(text: String, invalidTotals: MutableSet<String>?): CpuStat =
        parseCpuStat(text, invalidTotals, omitAmbiguousCpu = true)

    private fun parseCpuStat(text: String, invalidTotals: MutableSet<String>?, omitAmbiguousCpu: Boolean): CpuStat {
        val cpuRows = linkedMapOf<String, List<String>?>()
        val counts = HashMap<String, Long?>(5)
        for (line in text.lineSequence()) {
            val row = line.trim()
            if (row.startsWith("cpu")) {
                val tokens = row.split(whitespace)
                val name = tokens[0]
                if (!name.matches(cpuName)) continue
                if (name in cpuRows) {
                    require(omitAmbiguousCpu) { "Duplicate CPU row: $name" }

                    cpuRows[name] = null
                } else {
                    cpuRows[name] = tokens
                }
                continue
            }
            val key = row.takeWhile { !it.isWhitespace() }
            val hasColumns = when (key) {
                "intr", "softirq" -> true
                "ctxt", "processes", "procs_blocked" -> false
                else -> continue
            }

            var start = key.length
            while (start < row.length && row[start].isWhitespace()) start++
            var end = start
            while (end < row.length && row[end] in '0'..'9') end++
            val count = if (key in counts || start == end ||
                (end < row.length && (!hasColumns || !row[end].isWhitespace()))) null
                else row.substring(start, end).toLongOrNull()
            counts[key] = count
            if (count == null) invalidTotals?.add(key)
        }
        require(cpuRows.isNotEmpty())
        val cpus = cpuRows.mapNotNull { [name, tokens] ->

            if (tokens == null) return@mapNotNull null
            val values = tokens.drop(1).map { requireNotNull(it.toLongOrNull()) }
            require(values.size >= 4 && values.all { it >= 0L })
            var total = 0L
            for (i in 0 until minOf(values.size, CPU_TOTAL_FIELDS)) {
                val value = values[i]
                require(Long.MAX_VALUE - total >= value)
                total += value
            }
            Cpu(name, values)
        }
        return CpuStat(cpus, counts["ctxt"], counts["processes"], counts["procs_blocked"],
            counts["intr"], counts["softirq"])
    }


    public fun busyPercent(previous: Cpu, current: Cpu): Double? {
        require(previous.name == current.name)

        if (previous.counters.size != current.counters.size || current.counters.size < 4) return null
        if (previous.counters.indices.any { previous.counters[it] > current.counters[it] }) return null
        val total = current.total - previous.total
        val idle = current.idle - previous.idle
        if (total <= 0 || idle < 0 || idle > total) return null
        return (total - idle).toDouble() * 100.0 / total.toDouble()
    }

    public fun memory(text: String): List<Value> = memory(text, null)

    internal fun memory(text: String, onMalformedRow: ((String?) -> Unit)?): List<Value> {
        val rows = linkedMapOf<String, Value?>()
        for (line in text.lineSequence()) {
            if (line.isBlank()) continue
            val colon = line.indexOf(':')
            val key = if (colon > 0) line.substring(0, colon) else null
            if (key != null && key in rows) {

                if (rows[key] != null) {
                    requireNotNull(onMalformedRow).invoke(key)
                    rows[key] = null
                }
                continue
            }
            val tokens = if (key != null) line.substring(colon + 1).trim().split(whitespace) else emptyList()
            val number = tokens.firstOrNull()?.toLongOrNull()
            if (key == null || tokens.size !in 1..2 || number == null || number < 0L ||
                ((key == "MemTotal" || key == "MemFree" || key == "MemAvailable") &&
                    (tokens.getOrNull(1) != "kB" || tokens[0].any { it !in '0'..'9' }))) {
                requireNotNull(onMalformedRow).invoke(key)
                if (key != null) rows[key] = null
                continue
            }
            rows[key] = Value(key, tokens[0], tokens.getOrNull(1))
        }
        return rows.values.filterNotNull()
    }

    public data class MemoryEvents(val faults: Long?, val majorFaults: Long?, val swapIn: Long?, val swapOut: Long?)


    public fun memoryEvents(text: String): MemoryEvents = memoryEvents(text, null)

    internal fun memoryEvents(text: String, extraCounts: MutableMap<String, Long?>?): MemoryEvents {
        val counts = HashMap<String, Long?>(4)
        for (line in text.lineSequence()) {
            val key = line.takeWhile { !it.isWhitespace() }
            when (key) {
                "pgfault", "pgmajfault", "pswpin", "pswpout" -> {
                    val token = line.substring(key.length).trim()
                    counts[key] = if (key in counts || token.any { it !in '0'..'9' }) null else token.toLongOrNull()
                    extraCounts?.put(key, counts[key])
                }
                "pgpgin", "pgpgout", "allocstall", "pgfree" -> {
                    if (extraCounts == null) continue
                    val token = line.substring(key.length).trim()
                    extraCounts[key] = if (key in extraCounts || token.any { it !in '0'..'9' }) null
                        else token.toLongOrNull()
                }
            }
        }
        return MemoryEvents(counts["pgfault"], counts["pgmajfault"], counts["pswpin"], counts["pswpout"])
    }

    public data class DiskIo(
        val reads: Long, val readsMerged: Long, val sectorsRead: Long, val readMs: Long,
        val writes: Long, val writesMerged: Long, val sectorsWritten: Long, val writeMs: Long,
        val inFlight: Long, val busyMs: Long, val weightedMs: Long
    )


    public fun mmcIo(text: String): DiskIo? {
        var result: DiskIo? = null
        for (line in text.lineSequence()) {
            if ("mmcblk0" !in line) continue
            val cols = line.trim().split(whitespace, limit = 15)
            if (cols.getOrNull(2) != "mmcblk0") continue
            require(result == null && cols.size >= 14 && cols[0].toInt() >= 0 && cols[1].toInt() >= 0)

            fun n(field: Int) = cols[field + 2].toLong().also { require(it >= 0) }
            result = DiskIo(n(1), n(2), n(3), n(4), n(5), n(6), n(7), n(8), n(9), n(10), n(11))
        }
        return result
    }

    public fun load(text: String): List<Value> {
        val t = text.trim().split(whitespace)
        require(t.size >= 4)
        val result = arrayListOf<Value>()
        listOf("1m", "5m", "15m").forEachIndexed { i, key ->
            require(loadDecimal.matches(t[i]))
            val value = requireNotNull(t[i].toDoubleOrNull())
            require(value.isFinite() && value >= 0)
            result.add(Value(key, t[i]))
        }
        val tasks = t[3].split('/')
        require(tasks.size == 2 && tasks.all { field ->
            field.all { it in '0'..'9' } && field.toLongOrNull() != null
        })
        result.add(Value("runnable", tasks[0]))
        result.add(Value("threads", tasks[1]))
        return result
    }

    public fun network(text: String): List<Value> = network(text, null)

    internal fun network(text: String, onMalformedRow: (() -> Unit)?): List<Value> {
        val names = listOf("rx.bytes", "rx.packets", "rx.errors", "rx.dropped", "rx.fifo", "rx.frame", "rx.compressed", "rx.multicast",
            "tx.bytes", "tx.packets", "tx.errors", "tx.dropped", "tx.fifo", "tx.collisions", "tx.carrier", "tx.compressed")
        val rows = linkedMapOf<String, List<String>?>()
        fun malformed() {
            require(onMalformedRow != null)
            onMalformedRow()
        }
        text.lineSequence().forEach { line ->
            val colon = line.indexOf(':')
            if (colon < 0) {
                val row = line.trimStart()

                if (row.isNotEmpty() && !row.startsWith("Inter-|") && !row.startsWith("face |")) {
                    onMalformedRow?.invoke()
                }
                return@forEach
            }
            val name = line.substring(0, colon).trim()
            if (!name.matches(interfaceName)) {
                malformed()
                return@forEach
            }
            if (name in rows) {

                if (rows[name] != null) {
                    malformed()
                    rows[name] = null
                }
                return@forEach
            }
            val values = line.substring(colon + 1).trim().split(whitespace)
            val valid = values.size == names.size &&
                values.all { field -> field.all { it in '0'..'9' } && field.toULongOrNull() != null }
            if (!valid) {
                malformed()
                rows[name] = null
                return@forEach
            }
            rows[name] = values
        }

        val out = arrayListOf<Value>()
        for ([name, values] in rows) {
            if (values == null) continue
            names.forEachIndexed { index, key ->
                out.add(Value("$name.$key", values[index], if (key.endsWith("bytes")) "B" else "计数"))
            }
        }
        return out
    }
}
