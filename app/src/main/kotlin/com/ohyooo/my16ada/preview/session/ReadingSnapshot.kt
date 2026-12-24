package com.ohyooo.my16ada.preview.session

import com.ohyooo.my16ada.sdk.Reading
import java.util.AbstractMap.SimpleImmutableEntry
import java.util.Collections


internal class ReadingSnapshot private constructor(
    private val positions: Map<String, Int>,
    private val blocks: Array<Array<Reading>>,
) : AbstractMap<String, Reading>() {
    constructor(source: LinkedHashMap<String, Reading>) : this(
        source.keys.withIndex().associate { it.value to it.index },
        source.values.chunked(BLOCK_SIZE) { it.toTypedArray() }.toTypedArray(),
    )

    private companion object {
        const val BLOCK_SIZE = 64
    }

    private val rows = object : AbstractList<Reading>() {
        override val size get() = positions.size
        override fun get(index: Int) = blocks[index / BLOCK_SIZE][index % BLOCK_SIZE]
    }

    fun updated(source: Map<String, Reading>, changes: Set<String>): ReadingSnapshot {
        if (changes.isEmpty()) return this
        val next = blocks.copyOf()
        for (id in changes) {
            val index = positions.getValue(id)
            val block = index / BLOCK_SIZE
            if (next[block] === blocks[block]) next[block] = blocks[block].copyOf()
            next[block][index % BLOCK_SIZE] = source.getValue(id)
        }
        return ReadingSnapshot(positions, next)
    }


    fun orderedRows(ids: Set<String>): List<Reading> =
        ids.mapNotNull(positions::get).sorted().map { rows[it] }

    override val size get() = rows.size
    override fun get(key: String): Reading? = positions[key]?.let { rows[it] }
    override fun containsKey(key: String) = positions.containsKey(key)
    override val keys: Set<String> get() = Collections.unmodifiableSet(positions.keys)
    override val values: Collection<Reading> get() = rows
    override val entries: Set<Map.Entry<String, Reading>> = object : AbstractSet<Map.Entry<String, Reading>>() {
        override val size get() = rows.size
        override fun iterator() = object : Iterator<Map.Entry<String, Reading>> {
            private val items = rows.iterator()
            override fun hasNext() = items.hasNext()
            override fun next() = items.next().let { SimpleImmutableEntry(it.id, it) }
        }
    }
}

internal fun Map<String, Reading>.orderedRows(ids: Set<String>): List<Reading> =
    if (this is ReadingSnapshot) orderedRows(ids) else values.filter { it.id in ids }
