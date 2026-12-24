package com.ohyooo.my16ada.preview

import android.os.SystemClock
import com.ohyooo.my16ada.preview.session.ConnectionPhase
import com.ohyooo.my16ada.preview.session.ReadingSnapshot
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.audio.AudioSource
import com.ohyooo.my16ada.sdk.isReceiptOnly
import com.ohyooo.my16ada.sdk.requiresSuTelemetry
import java.util.Collections


internal class LiveReadingStore {
    private val latest = LinkedHashMap<String, Reading>()
    private val retiredVehicleLinks = mutableMapOf<String, Reading>()
    private var pendingChangeIds: MutableSet<String>? = null
    private var clearedSincePublish = false
    private var liveVehicleRows = 0
    private var liveSystemRows = 0
    val activePhase: ConnectionPhase get() = when {
        liveVehicleRows > 0 -> ConnectionPhase.RECEIVING
        liveSystemRows > 0 -> ConnectionPhase.SYSTEM_ONLY
        else -> ConnectionPhase.WAITING
    }
    val rows: Map<String, Reading> get() = latest
    var revision: Long = 0L
        private set

    var fmSourceSinceElapsedMillis: Long? = null
        private set

    private var structureChanged = true

    fun snapshotRows(previous: Map<String, Reading>, changes: Set<String>?): Map<String, Reading> {
        if (latest.isEmpty()) return emptyMap()
        if (!structureChanged && previous is ReadingSnapshot && changes != null) {
            return previous.updated(latest, changes)
        }
        structureChanged = false
        return ReadingSnapshot(latest)
    }

    fun accept(batch: List<Reading>, rootSince: Long = 0L) {
        if (batch.isEmpty()) {
            clear()
            return
        }
        var changed = false
        var sourceObserved = false

        for (row in batch) {
            val prefix = row.id.vehicleLinkPrefix() ?: continue
            if (row.state == DataState.OK || row.state == DataState.CACHED || row.state == DataState.WAITING) {

                retiredVehicleLinks.remove(prefix)
            } else {
                retiredVehicleLinks[prefix] = row
                for (entry in latest.entries) {
                    if (!entry.key.startsWith(prefix) || entry.key == row.id) continue
                    val stale = entry.value.afterVehicleLinkLost(row)
                    if (stale !== entry.value) {
                        noteChange(entry.setValue(stale), stale)
                        changed = true
                    }
                }
            }
        }
        for (row in batch) {

            if (!row.requiresSuTelemetry || row.requestStartedNanos >= rootSince) {
                val prefix = if (retiredVehicleLinks.isEmpty()) null else row.id.vehiclePrefix()
                val failed = prefix?.let(retiredVehicleLinks::get)?.takeIf { it.id != row.id }
                val value = if (failed == null) row else row.afterVehicleLinkLost(failed)

                val previous = latest.put(row.id, value)
                if (previous !== value) {
                    noteChange(previous, value)
                    if (row.id == AV_SOURCE) sourceObserved = true
                    changed = true
                }
            } else if (row.value == null) {
                val removed = latest.remove(row.id) ?: continue
                noteChange(removed, null)
                changed = true
            }
        }



        if (sourceObserved && fmSourceSinceElapsedMillis == null && confirmedAudioSource(latest) == AudioSource.FM)
            fmSourceSinceElapsedMillis = SystemClock.elapsedRealtime()
        if (changed) revision++
    }

    private fun String.vehiclePrefix(): String? {
        if (!startsWith("vehicle.")) return null
        val end = indexOf('.', startIndex = "vehicle.".length)
        return if (end < 0) null else substring(0, end + 1)
    }


    private fun String.vehicleLinkPrefix(): String? =
        if (endsWith(".connection")) vehiclePrefix()?.takeIf { it.length + "connection".length == length }
        else null

    private fun Reading.afterVehicleLinkLost(link: Reading): Reading {
        if (link.state == DataState.DENIED || link.state == DataState.UNSUPPORTED) {
            return if (value != null || state == DataState.OK || state == DataState.CACHED || state == DataState.WAITING)
                copy(value = null, unit = null, state = link.state, observedAtMillis = link.observedAtMillis,
                    sampledAtMillis = null, valueType = null, detail = link.detail) else this
        }
        return when (state) {
            DataState.OK -> if (value == null || callbackReceipt?.hasPayload == false)
                copy(state = DataState.UNAVAILABLE, value = null, detail = link.detail)
                else copy(state = DataState.CACHED, detail = link.detail)
            DataState.WAITING -> copy(state = DataState.UNAVAILABLE, value = null, detail = link.detail)
            else -> this
        }
    }

    fun clearRoot() {
        var changed = false
        val rows = latest.values.iterator()
        while (rows.hasNext()) {
            val row = rows.next()
            if (!row.requiresSuTelemetry) continue
            rows.remove()
            noteChange(row, null)
            changed = true
        }
        if (changed) revision++
    }

    fun clear() {
        retiredVehicleLinks.clear()
        fmSourceSinceElapsedMillis = null
        if (latest.isEmpty()) return
        latest.clear()
        structureChanged = true
        liveVehicleRows = 0
        liveSystemRows = 0
        pendingChangeIds = null
        clearedSincePublish = true
        revision++
    }

    private fun noteChange(before: Reading?, after: Reading?) {
        val id = after?.id ?: requireNotNull(before).id
        if (isAudioSourceEvidence(id) && confirmedAudioSource(latest) != AudioSource.FM)
            fmSourceSinceElapsedMillis = null
        val wasLive = before.isLivePayload()
        if (wasLive != after.isLivePayload()) {
            val change = if (wasLive) -1 else 1
            when {
                id.startsWith("vehicle.") && id != "vehicle.firmware" -> liveVehicleRows += change
                id.startsWith("hu.") || id.startsWith("linux.") -> liveSystemRows += change
            }
        }
        if (before == null || after == null) structureChanged = true
        if (clearedSincePublish) return
        val ids = pendingChangeIds ?: HashSet<String>().also { pendingChangeIds = it }
        ids.add(id)
    }

    private fun Reading?.isLivePayload(): Boolean {
        if (this == null || state != DataState.OK || value == null || isReceiptOnly()) return false

        return !(id.startsWith("hu.") && id.endsWith(".state") &&
            id.indexOf('.', startIndex = "hu.".length) == id.length - ".state".length &&
            source.startsWith("com.mitsubishielectric.ada."))
    }


    fun takeChangedIds(): Set<String>? {
        val ids = pendingChangeIds
        pendingChangeIds = null
        if (clearedSincePublish) {
            clearedSincePublish = false
            return null
        }
        return ids?.let { Collections.unmodifiableSet(it) } ?: emptySet()
    }
}
