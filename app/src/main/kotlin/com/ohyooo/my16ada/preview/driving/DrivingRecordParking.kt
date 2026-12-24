package com.ohyooo.my16ada.preview.driving

import android.os.Handler
import android.os.SystemClock
import com.ohyooo.my16ada.preview.driveLatest
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.Reading


internal class DrivingRecordParking(private val main: Handler, private val changed: () -> Unit) {
    private val reports = mutableMapOf<String, Reading>()
    private var connected = false
    private var visibleSince = Long.MAX_VALUE
    private var announced = false
    @Volatile private var validUntil = 0L
    val confirmed: Boolean get() = SystemClock.elapsedRealtime() < validUntil
    private val expiry = object : Runnable {
        override fun run() {
            val remaining = validUntil - SystemClock.elapsedRealtime()
            if (remaining > 0) main.postDelayed(this, remaining) else update(0)
        }
    }

    fun session(active: Boolean) {
        connected = active
        reports.clear()
        update(0)
    }

    fun foreground(active: Boolean) {
        visibleSince = if (active) SystemClock.elapsedRealtime() else Long.MAX_VALUE
        update(0)
    }

    fun observe(rows: List<Reading>) {
        if (!connected) return
        var relevant = false

        var vetoed: MutableList<String>? = null
        for (row in rows) {
            val prefix = VETOES[row.id] ?: continue
            if (!row.readable()) {
                val invalidated = vetoed ?: ArrayList<String>().also { vetoed = it }
                invalidated.add(prefix)
            }
        }
        val invalidated = vetoed
        if (invalidated != null) reports.keys.removeAll { id -> invalidated.any { id.startsWith(it) } }
        for (row in rows) {
            val id = row.id
            if (id !in CHANNELS || (id !in VETOES && invalidated?.any { id.startsWith(it) } == true)) continue
            reports[id] = row
            relevant = true
        }
        if (!relevant) return

        val now = SystemClock.elapsedRealtime()
        if (announced && now >= validUntil) update(0)
        val brake = reports["$BRAKE.callback.1.status"]
        val brakeAt = brake?.callbackReceipt?.receivedAtElapsedMillis


        val speedAt = confirmedDriveSpeed(reports, now)?.takeIf { it.value == "0" }?.callbackReceipt?.receivedAtElapsedMillis
        if (reports["vehicle.cpu.connection"]?.readable() != true ||
            reports["vehicle.mitsubishi.connection"]?.readable() != true ||
            brake?.state != DataState.OK || brake.value != "1" || !brake.hasCallbackProof() ||
            brakeAt == null || brakeAt <= visibleSince || speedAt == null || speedAt < brakeAt ||
            !unrestricted(6) || !unrestricted(7)) update(0)
        else update(speedAt + DRIVE_MOTION_FRESH_MS)
    }

    private fun unrestricted(category: Int): Boolean {
        val id = "vehicle.mitsubishi.1.$category"
        val queried = reports["vehicle.mitsubishi.13.$category"]

        if (queried?.readable() == true && queried.value == "限制中 (1)") return false
        val status = reports.driveLatest("$id.callback.1.status", "$id.callback.1", "$id.subscription") ?: queried
        return status?.readable() == true && status.value == "未限制 (0)"
    }

    private fun Reading.readable() = state == DataState.OK || state == DataState.CACHED

    private fun update(until: Long) {
        val now = SystemClock.elapsedRealtime()
        validUntil = until
        val next = until > now
        if (next == announced) return
        announced = next
        main.removeCallbacks(expiry)
        if (next) main.postDelayed(expiry, (until - now).coerceAtLeast(1L))
        changed()
    }

    private companion object {
        const val BRAKE = "vehicle.mitsubishi.75"
        val VETOES = buildMap {
            put("vehicle.mitsubishi.connection", "vehicle.mitsubishi.")
            put("vehicle.cpu.connection", "vehicle.cpu.")
            for (id in listOf("vehicle.cpu.229.subscription", MOTION_FRAME, "$MOTION_FRAME.bcanCommonData"))
                put(id, "$MOTION_FRAME.")
            for (watch in listOf(BRAKE, "vehicle.mitsubishi.1.6", "vehicle.mitsubishi.1.7")) {
                put("$watch.subscription", "$watch.callback.")
                put("$watch.callback.1", "$watch.callback.")
            }
        }
        val CHANNELS = VETOES.keys + setOf(
            "$MOTION_FRAME.C_VSP", "$MOTION_FRAME.bcanCommonData.BcanId", "$MOTION_FRAME.bcanCommonData.ReceiveState",
            "$BRAKE.callback.1.status", "vehicle.mitsubishi.1.6.callback.1.status", "vehicle.mitsubishi.1.7.callback.1.status",
            "vehicle.mitsubishi.13.6", "vehicle.mitsubishi.13.7",
        )
    }
}
