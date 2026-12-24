package com.ohyooo.my16ada.sdk

import java.util.Collections
import java.util.TreeSet


internal class SessionReadings {
    private val positions = HashMap<String, Int>()
    private val latest = ArrayList<Reading>()
    var denied = 0
        private set
    private var capabilityChannels: TreeSet<String>? = null
    private var published: List<Reading>? = null

    val size get() = latest.size

    operator fun get(id: String): Reading? = positions[id]?.let { latest[it] }

    fun put(row: Reading) {
        val index = positions[row.id]
        if (index == null) {
            positions[row.id] = latest.size
            latest.add(row)
            capabilityChannels?.add(row.id)
        } else if (latest.set(index, row).state == DataState.DENIED) denied--
        if (row.state == DataState.DENIED) denied++
        published = null
    }

    fun clear(): Boolean {
        val changed = latest.isNotEmpty()
        latest.clear()
        positions.clear()
        denied = 0
        capabilityChannels = null
        published = null
        return changed
    }

    fun snapshot(): List<Reading> {
        return published ?: Collections.unmodifiableList(ArrayList(latest)).also { published = it }
    }

    fun matching(matcher: ReadingMatcher): List<Reading> =
        Collections.unmodifiableList(latest.filter { matcher.matches(it.id) })

    fun direct(entry: CatalogEntry): List<Reading> {
        val fields = DirectFields(entry)
        return Collections.unmodifiableList(latest.filter { fields.contains(it.id) && it.isDirectValue() })
    }

    fun capabilities(entry: CatalogEntry): List<Reading> {
        val keys = capabilityChannels ?: TreeSet(positions.keys).also { capabilityChannels = it }
        val fields = DirectFields(entry)
        val rows = linkedMapOf<String, Reading>()
        fun include(id: String) {
            val row = latest[positions[id] ?: return]
            if (fields.contains(id) && row.isDirectValue()) rows[id] = row
        }
        for (prefix in entry.readingPrefixes) {
            include(prefix)
            val descendants = "$prefix."
            for (id in keys.tailSet(descendants)) {
                if (!id.startsWith(descendants)) break
                include(id)
            }
        }
        return Collections.unmodifiableList(rows.values.toList())
    }
}

internal class DirectFields(entry: CatalogEntry) {
    private val matcher = ReadingMatcher(entry.readingPrefixes)
    private val filter = entry.channelFilter()
    fun contains(id: String) = matcher.matches(id) && filter?.invoke(id) != false
}

internal fun Reading.isDirectValue() = !isReceiptOnly() && !fromCpuMask()
