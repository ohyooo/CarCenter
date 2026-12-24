package com.ohyooo.my16ada.preview.driving

import com.ohyooo.my16ada.R.string as Copy
import com.ohyooo.my16ada.preview.DriveValue
import com.ohyooo.my16ada.preview.driveLatest
import com.ohyooo.my16ada.preview.driveValue
import com.ohyooo.my16ada.preview.session.ReadingUi
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.Reading
import kotlin.math.abs

internal const val MOTION_FRAME = "vehicle.cpu.229.callback.6"
private const val SHIFT_FRAME = "vehicle.mitsubishi.3.callback.1"
internal const val DRIVE_MOTION_FRESH_MS = 1_000L

private val gearInputs = setOf(
    "$MOTION_FRAME.C_VSP", "$MOTION_FRAME.C_NE", MOTION_FRAME, "$MOTION_FRAME.bcanCommonData",
    "$MOTION_FRAME.bcanCommonData.BcanId", "$MOTION_FRAME.bcanCommonData.ReceiveState", "vehicle.cpu.229.subscription",
    "vehicle.cpu.connection", "vehicle.eco.1.instantGaugeLevel", "vehicle.eco.connection", "vehicle.mitsubishi.12.3",
    "$SHIFT_FRAME.status", SHIFT_FRAME, "vehicle.mitsubishi.3.subscription", "vehicle.mitsubishi.connection",
)

internal fun gearInputsChanged(previous: ReadingUi, next: ReadingUi): Boolean {
    if (previous === next) return false
    if (previous.epoch != next.epoch || previous.rows.isEmpty() != next.rows.isEmpty()) return true
    if (previous.rows === next.rows) return false
    val ids = next.delta?.takeIf { it.fromRevision == previous.revision }?.ids

    if (ids == null) return gearInputs.any { previous.rows[it] !== next.rows[it] }
    return if (ids.size < gearInputs.size) ids.any(gearInputs::contains) else gearInputs.any(ids::contains)
}

internal data class GearDebug(
    val enabled: Boolean,
    val speed: DriveValue,
    val rpm: DriveValue,
    val fuel: DriveValue,
    val status: Int,
    val gear: Int? = null,
    val redrawAt: Long? = null,
)


internal class PreviewGearEstimate {
    private var candidate: Candidate? = null

    fun clear() { candidate = null }

    fun update(rows: Map<String, Reading>, enabled: Boolean, now: Long): GearDebug {
        val speed = motionReading(rows, "C_VSP", "km/h", 0..254, now)
        val rpm = motionReading(rows, "C_NE", "rpm", 0..16_382, now)
        val fuel = rows.driveLatest("vehicle.eco.1.instantGaugeLevel", "vehicle.eco.connection")
            .driveValue { it.takeIf { raw -> raw.toIntOrNull()?.let { level -> level in 0..21 } == true } }
            .let { if (it.unit == "格" || it.text == null) it else DriveValue(DataState.UNAVAILABLE) }
        val speedReceipt = speed.live?.callbackReceipt
        val rpmReceipt = rpm.live?.callbackReceipt
        val expires = listOfNotNull(speedReceipt, rpmReceipt).minOfOrNull { it.receivedAtElapsedMillis + DRIVE_MOTION_FRESH_MS }
        val debug = GearDebug(enabled, speed.value, rpm.value, fuel, Copy.drive_gear_debug_waiting, redrawAt = expires)
        val type = rows.driveLatest("vehicle.mitsubishi.12.3", "vehicle.mitsubishi.connection")
        val shift = rows.driveLatest("$SHIFT_FRAME.status", SHIFT_FRAME, "vehicle.mitsubishi.3.subscription",
            "vehicle.mitsubishi.connection")
        val reverse = shift?.value == "R (1)" && (shift.state == DataState.OK || shift.state == DataState.CACHED)
        val kmh = speed.live?.value?.toIntOrNull()
        val engine = rpm.live?.value?.toIntOrNull()
        val issue = when {
            !enabled -> Copy.drive_gear_debug_off
            reverse -> Copy.drive_gear_debug_reverse
            rows.isEmpty() -> Copy.drive_gear_debug_waiting
            type?.value != "MT (0)" || type.state != DataState.OK && type.state != DataState.CACHED ->
                Copy.drive_gear_debug_mt_only
            speedReceipt == null || speedReceipt !== rpmReceipt || kmh == null || engine == null ->
                Copy.drive_gear_debug_waiting
            shift?.value != "其他 (3)" || shift.state != DataState.OK || !shift.hasCallbackProof() ->
                Copy.drive_gear_debug_shift_unknown
            kmh < 5 || engine < 750 -> Copy.drive_gear_debug_low_speed
            else -> null
        }
        if (issue != null) {
            clear()
            return debug.copy(status = issue)
        }

        val ratio = checkNotNull(engine).toDouble() / checkNotNull(kmh)
        val index = RPM_PER_KMH.indexOfFirst { abs(ratio / it - 1.0) <= 0.07 }
        if (index < 0) {
            clear()
            return debug.copy(status = Copy.drive_gear_debug_mismatch)
        }
        val gear = index + 1
        val received = checkNotNull(speedReceipt).receivedAtElapsedMillis
        val last = candidate
        val match = when {
            last == null || last.gear != gear || received - last.lastAt !in 0L until DRIVE_MOTION_FRESH_MS ||
                abs(ratio / last.firstRatio - 1.0) > 0.05 -> Candidate(gear, ratio, received, received, 1)
            received == last.lastAt -> last
            else -> last.copy(lastAt = received, count = minOf(last.count + 1, 3))
        }
        candidate = match
        return if (match.count >= 3 && received - match.firstAt >= 500L)
            debug.copy(gear = gear, status = Copy.drive_gear_debug_reference)
        else debug.copy(status = Copy.drive_gear_debug_stabilizing)
    }

    private data class Candidate(val gear: Int, val firstRatio: Double, val firstAt: Long, val lastAt: Long, val count: Int)

    private companion object {

        val RPM_PER_KMH = intArrayOf(5, 15, 25, 45, 55, 65).map { 1_500.0 / it }
    }
}

internal fun confirmedDriveSpeed(rows: Map<String, Reading>, now: Long): Reading? =
    motionReading(rows, "C_VSP", "km/h", 0..254, now).live

private data class MotionReading(val value: DriveValue, val live: Reading? = null)

private fun motionReading(rows: Map<String, Reading>, field: String, unit: String, range: IntRange, now: Long): MotionReading {
    val reading = rows.driveLatest("$MOTION_FRAME.$field", MOTION_FRAME, "$MOTION_FRAME.bcanCommonData",
        "vehicle.cpu.229.subscription", "vehicle.cpu.connection")
    val value = reading.driveValue { raw -> raw.toIntOrNull()?.takeIf { it in range }?.toString() }
    if (value.text == null || reading == null) return MotionReading(value)



    val frame = rows["$MOTION_FRAME.bcanCommonData.BcanId"]
    val state = rows["$MOTION_FRAME.bcanCommonData.ReceiveState"]
    val receipt = reading.callbackReceipt
    if (receipt == null || !reading.hasCallbackProof() || frame?.value != "318263376" || state?.value != "3" ||
        frame.callbackReceipt !== receipt || state.callbackReceipt !== receipt || frame.state != reading.state ||
        state.state != reading.state) return MotionReading(DriveValue(DataState.INVALID))
    val fresh = reading.state == DataState.OK && now - receipt.receivedAtElapsedMillis in 0L until DRIVE_MOTION_FRESH_MS
    return MotionReading(value.copy(state = if (fresh) DataState.OK else DataState.CACHED, unit = unit),
        reading.takeIf { fresh })
}
