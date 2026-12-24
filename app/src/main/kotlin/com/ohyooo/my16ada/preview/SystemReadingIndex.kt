package com.ohyooo.my16ada.preview

import com.ohyooo.my16ada.preview.session.ReadingUi
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.requiresSuTelemetry


internal abstract class SystemReadingIndex {
    private var epoch = Long.MIN_VALUE
    private var revision = Long.MIN_VALUE
    protected abstract fun clear()
    protected abstract fun change(id: String, row: Reading?)

    fun update(reads: ReadingUi) {
        if (epoch == reads.epoch && revision == reads.revision) return
        val delta = reads.delta?.takeIf { epoch == reads.epoch && it.fromRevision == revision }
        if (delta == null) {
            clear()
            for ((id, row) in reads.rows) change(id, row)
        } else {
            for (id in delta.ids) change(id, reads.rows[id])
        }
        epoch = reads.epoch
        revision = reads.revision
    }

    class Thermal : SystemReadingIndex() {
        private val zones = HashMap<String, Int>()
        private var first: Int? = null
        val zone: String? get() = first?.let { "thermal_zone$it" }

        override fun clear() { zones.clear(); first = null }

        override fun change(id: String, row: Reading?) {
            if (!id.startsWith(PREFIX)) return
            if (row == null) {
                val removed = zones.remove(id) ?: return
                if (removed == first) first = zones.values.minOrNull()
            } else if (id !in zones) {
                val index = id.substring(PREFIX.length).toIntOrNull()?.takeIf { it >= 0 } ?: return
                zones[id] = index
                first = first?.let { minOf(it, index) } ?: index
            }
        }

        private companion object { const val PREFIX = "linux.thermal.thermal_zone" }
    }

    class Stats : SystemReadingIndex() {
        private val interfaces = HashSet<String>()
        private val rootRows = HashSet<String>()
        private val verifiedRows = HashSet<String>()
        val interfaceCount: Int get() = interfaces.size
        val rootSeen: Boolean get() = rootRows.isNotEmpty()
        val rootVerified: Boolean get() = verifiedRows.isNotEmpty()

        override fun clear() { interfaces.clear(); rootRows.clear(); verifiedRows.clear() }

        override fun change(id: String, row: Reading?) {
            if (!id.startsWith("linux.")) return
            if (id.startsWith("linux.net.") && id.endsWith(".rx.bytes")) {
                if (row?.state == DataState.OK && row.whole("B") != null) interfaces.add(id) else interfaces.remove(id)
            }
            if (row != null && row.requiresSuTelemetry) {
                rootRows.add(id)
                if (!row.expired && row.state == DataState.OK && row.value != null) verifiedRows.add(id) else verifiedRows.remove(id)
            } else {
                rootRows.remove(id)
                verifiedRows.remove(id)
            }
        }
    }
}
