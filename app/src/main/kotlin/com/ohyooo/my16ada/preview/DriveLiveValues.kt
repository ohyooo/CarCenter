package com.ohyooo.my16ada.preview

import android.content.Context
import android.text.format.DateFormat
import android.view.View
import android.widget.TextView
import com.ohyooo.my16ada.R.string as Copy
import com.ohyooo.my16ada.preview.driving.GearDebug
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.Reading

private const val VEHICLE = "vehicle.mitsubishi"
private const val AIR = "vehicle.air"
private const val CPU = "vehicle.cpu.229"
private const val TURN_FRAME = "$CPU.callback.156"
private const val LIVE_CVT = "$CPU.callback.152"
private const val DRIVER_TEMPERATURE_FRAME = "$AIR.14.callback.1.251231057"

internal const val DRIVE_GEAR = "$VEHICLE.100.callback.1.gear"
internal const val DRIVE_GEAR_TYPE = "$VEHICLE.12.3"
internal const val DRIVE_SHIFT = "$VEHICLE.3.callback.1.status"
internal const val DRIVE_SET_TEMPERATURE = "$DRIVER_TEMPERATURE_FRAME.driverSetDisplay"
internal const val DRIVE_CABIN_TEMPERATURE = "$CPU.callback.1.CAN_DATA_INCARTEMP"
internal const val DRIVE_VOLTAGE_REPORT = "$VEHICLE.91.callback.1.voltage"
internal const val DRIVE_VOLTAGE_WINDOW = "$VEHICLE.93"
internal const val DRIVE_BOARD_TEMPERATURE = "hu.unit.8.event.1"
internal const val DRIVE_ILLUMINATION = "$VEHICLE.89.callback.1.status"


internal data class DriveValue(
    val state: DataState?,
    val text: String? = null,
    val unit: String? = null,
    val noteId: Int = 0,
    val time: Long? = null,
    val sourceTime: Boolean = false,
) {
    fun current(context: Context): CharSequence =
        if (state == DataState.OK && text != null) text else context.getText(Copy.drive_dash)

    fun annotation(context: Context, missing: Int = Copy.drive_not_read): CharSequence = when (state) {
        null -> context.getText(if (noteId == 0) missing else noteId)
        DataState.OK -> if (noteId == 0) context.getText(Copy.drive_live_observed) else context.getText(noteId)
        DataState.CACHED -> {
            val stamp = time
            if (text == null || stamp == null) context.getText(Copy.drive_live_cache_unavailable)
            else {
                val value = if (unit == null) text else context.getString(Copy.drive_live_value_unit, text, unit)
                val timestamp = DateFormat.format("yyyy-MM-dd HH:mm", stamp)
                val template = when {
                    sourceTime && noteId != 0 -> Copy.drive_live_cache_sample_with_note
                    sourceTime -> Copy.drive_live_cache_sample
                    noteId != 0 -> Copy.drive_live_cache_read_with_note
                    else -> Copy.drive_live_cache_read
                }
                if (noteId == 0) context.getString(template, value, timestamp)
                else context.getString(template, value, timestamp, context.getText(noteId))
            }
        }
        DataState.WAITING -> context.getText(Copy.drive_waiting)
        DataState.UNAVAILABLE -> context.getText(if (noteId == 0) Copy.drive_live_unavailable else noteId)
        DataState.DENIED -> context.getText(Copy.drive_live_denied)
        DataState.UNSUPPORTED -> context.getText(Copy.drive_live_unsupported)
        DataState.INVALID -> context.getText(Copy.drive_live_invalid)
        DataState.ERROR -> context.getText(Copy.drive_live_error)
    }
}

internal fun TextView.setDriveText(value: CharSequence) {
    if (text != value) text = value
}

internal fun TextView.setDriveUnit(unit: String?) {
    visibility = if (unit == null) View.GONE else View.VISIBLE
    if (unit != null) setDriveText(unit)
}

internal fun TextView.setDriveValue(value: DriveValue, unit: TextView, note: TextView, missing: Int = Copy.drive_not_read) {
    setDriveText(value.current(context))
    unit.setDriveUnit(value.unit.takeIf { value.state == DataState.OK && value.text != null })
    note.setDriveText(value.annotation(context, missing))
}


internal fun Map<String, Reading>.driveLatest(id: String, vararg statusIds: String): Reading? {
    var chosen = this[id]
    for (key in statusIds) {
        val status = this[key] ?: continue
        if (status.state == DataState.OK || status.state == DataState.CACHED) continue
        if (chosen == null || status.observedAtMillis >= chosen.observedAtMillis) chosen = status
    }
    return chosen
}

internal fun Reading?.driveValue(noteId: Int = 0, parse: (String) -> String? = { it }): DriveValue {
    if (this == null) return DriveValue(null)
    if (state != DataState.OK && state != DataState.CACHED) return DriveValue(state)
    val value = value?.takeIf { it.isNotBlank() }?.let(parse)
        ?: return DriveValue(DataState.INVALID)
    return DriveValue(state, value, unit, noteId,
        time = (sampledAtMillis ?: observedAtMillis).takeIf { it > 0 },
        sourceTime = sampledAtMillis != null)
}

internal fun Reading?.driveRaw(noteId: Int = Copy.drive_live_raw): DriveValue =
    driveValue(noteId) { it.takeIf { raw -> raw.toIntOrNull()?.let { n -> n >= 0 } == true } }

internal fun driveGearReport(rows: Map<String, Reading>): Reading? =
    rows.driveLatest(DRIVE_GEAR, "$VEHICLE.100.callback.1", "$VEHICLE.100.subscription", "$VEHICLE.connection")


internal fun Reading?.reportsAutomaticGearType(): Boolean =
    this != null && (state == DataState.OK || state == DataState.CACHED) &&
        (value == "AT (2)" || value == "CVT (3)" || value == "DCT (4)")

private fun Map<String, Reading>.reportsAutomaticGearType(): Boolean =
    driveLatest(DRIVE_GEAR_TYPE, "$VEHICLE.connection").reportsAutomaticGearType()

internal fun latestDriveGear(rows: Map<String, Reading>): DriveValue {
    val gear = driveGearReport(rows).driveValue(Copy.drive_live_gear_callback) {
        when (it) {
            "P (1)" -> "P"
            "R (2)" -> "R"
            "N (4)" -> "N"
            "D (8)" -> "D"
            else -> null
        }
    }
    if (gear.text == null || rows.reportsAutomaticGearType()) return gear

    return gear.copy(state = DataState.UNAVAILABLE, text = null, noteId = Copy.drive_live_gear_type_unconfirmed)
}


internal fun overviewGear(rows: Map<String, Reading>, context: Context): DriveValue {
    val gear = latestDriveGear(rows)
    if (gear.state == DataState.OK && gear.text != null) return gear
    val shift = rows.shiftPosition(context, requireCallbackProof = true).takeIf { it.text != null }
    return shift?.takeIf { it.state == DataState.OK || gear.text == null } ?: gear
}

internal fun setTemperature(rows: Map<String, Reading>): DriveValue {
    val setting = rows.driveLatest(DRIVE_SET_TEMPERATURE, DRIVER_TEMPERATURE_FRAME, "$AIR.14.callback.1",
        "$AIR.14.subscription", "$AIR.connection")
    if (setting == null || (setting.state != DataState.OK && setting.state != DataState.CACHED)) return setting.driveValue()
    val receipt = setting.callbackReceipt
    val result = rows["$DRIVER_TEMPERATURE_FRAME.result"]

    return if (receipt != null && receipt.hasPayload && result != null && result.callbackReceipt === receipt &&
        result.state == setting.state && result.value == "0" && result.source == setting.source &&
        (setting.state == DataState.CACHED || setting.hasCallbackProof())) setting.decodedTemperatureSetting()
    else DriveValue(null, noteId = Copy.drive_live_setting_unproven)
}

internal fun Reading.decodedTemperatureSetting(): DriveValue {
    val setting = driveValue { value ->
        value.takeIf { it == "Hi" || it == "Lo" || it.toDoubleOrNull()?.isFinite() == true }
    }
    val value = setting.text ?: return setting
    val level = value == "Hi" || value == "Lo"
    val unit = setting.unit.takeIf { !level && (it == "°C" || it == "°F") }
    return setting.copy(unit = unit, noteId = when {
        level || unit != null -> Copy.drive_live_temperature_setting
        else -> Copy.drive_live_temperature_scale_unknown
    })
}

internal fun cabinTemperature(rows: Map<String, Reading>): DriveValue {
    val raw = rows.driveLatest(DRIVE_CABIN_TEMPERATURE, "$CPU.callback.1", "vehicle.cpu.connection")

    return if (raw?.value != null && (raw.state == DataState.OK || raw.state == DataState.CACHED))
        DriveValue(null, noteId = Copy.drive_live_cabin_scale_unknown) else raw.driveValue()
}

internal fun climateFan(rows: Map<String, Reading>): DriveValue =
    rows.driveLatest("$AIR.21.callback.1.acState.fanDisplayLevel", "$AIR.21.callback.1", "$AIR.21.subscription",
        "$AIR.connection").driveValue(Copy.drive_live_fan_scale) { raw ->
        raw.takeIf { raw.toIntOrNull()?.let { n -> n in 0..7 } == true }
    }

internal fun climateConnection(rows: Map<String, Reading>, context: Context): DriveValue =
    rows.driveLatest("$AIR.3", "$AIR.connection").driveValue { raw ->
        when (raw) {
            "true" -> context.getString(Copy.drive_live_connected)
            "false" -> context.getString(Copy.drive_live_disconnected)
            else -> null
        }
    }

internal data class LiveSignalCards(
    val values: Map<Signal, DriveValue>,
    val left: DriveValue,
    val right: DriveValue,
    val gearDebug: GearDebug?,
)

private fun Map<String, Reading>.shiftPosition(context: Context, requireCallbackProof: Boolean = false): DriveValue {
    val row = driveLatest(DRIVE_SHIFT, "$VEHICLE.3.callback.1", "$VEHICLE.3.subscription",
        "$VEHICLE.connection")
    if (requireCallbackProof && row?.hasCallbackProof() != true) return DriveValue(null)
    return row.driveValue(Copy.drive_live_shift_callback) { value ->
        when (value) {
            "R (1)" -> "R"
            "其他 (3)" -> context.getString(Copy.drive_live_other_position)
            "P (0)" -> if (reportsAutomaticGearType()) "P" else context.getString(Copy.drive_live_shift_code, 0)
            "N (2)" -> if (reportsAutomaticGearType()) "N" else context.getString(Copy.drive_live_shift_code, 2)
            else -> if (requireCallbackProof) null
                else value.toIntOrNull()?.let { context.getString(Copy.drive_live_shift_code, it) }
        }
    }
}

internal fun liveSignalCards(rows: Map<String, Reading>, context: Context, gearDebug: GearDebug? = null): LiveSignalCards {
    val parkPosition = rows.driveLatest("$VEHICLE.5.callback.1.status", "$VEHICLE.5.callback.1", "$VEHICLE.5.subscription",
        "$VEHICLE.connection").driveValue { value ->
        when (value) {
            "P (0)" -> context.getString(Copy.drive_live_yes)
            "其他 (3)" -> context.getString(Copy.drive_live_no)
            else -> null
        }
    }
    val left = turnSignal(rows, context, left = true)
    val right = turnSignal(rows, context, left = false)
    val motionSpeed = gearDebug?.speed
    val serviceSpeed = rows.driveLatest("$VEHICLE.12.8", "$VEHICLE.connection").driveValue { raw ->
        raw.toIntOrNull()?.takeIf { it in 0..254 }?.toString()
    }.copy(unit = "km/h")

    val speed = motionSpeed?.takeIf { it.text != null } ?: serviceSpeed.takeIf { it.text != null }
        ?: motionSpeed?.takeIf { it.state != null } ?: serviceSpeed
    val values = mapOf(
        Signal.SHIFT to rows.shiftPosition(context),
        Signal.WHEEL_SPEED to DriveValue(null, noteId = Copy.drive_live_wheel_unconfirmed),
        Signal.PARK_POSITION to parkPosition,
        Signal.REVERSE to independentReverse(rows, context),
        Signal.SPEED to speed,
        Signal.IGNITION to rows.driveLatest("$VEHICLE.14.callback.1.status", "$VEHICLE.14.callback.1",
            "$VEHICLE.14.subscription", "$VEHICLE.connection").driveRaw(Copy.drive_live_ignition_raw),
        Signal.PARK_BRAKE to rows.driveLatest("$VEHICLE.12.6", "$VEHICLE.connection").driveRaw(),
    )
    return LiveSignalCards(values, left, right, gearDebug)
}

private fun independentReverse(rows: Map<String, Reading>, context: Context): DriveValue {
    val type = rows.driveLatest(DRIVE_GEAR_TYPE, "$VEHICLE.connection")
    if (type?.value != "CVT (3)" || type.state != DataState.OK && type.state != DataState.CACHED) {
        val shift = rows.driveLatest(DRIVE_SHIFT, "$VEHICLE.3.callback.1", "$VEHICLE.3.subscription", "$VEHICLE.connection")
        if (shift == null || shift.state != DataState.OK && shift.state != DataState.CACHED) return shift.driveValue()
        if (!shift.hasCallbackProof()) return DriveValue(DataState.UNAVAILABLE)
        return shift.driveValue(Copy.drive_live_shift_callback) { raw ->
            when (raw) {
                "R (1)" -> context.getString(Copy.drive_live_yes)
                "其他 (3)" -> context.getString(Copy.drive_live_no)
                else -> null
            }
        }
    }

    val bit = rows.driveLatest("$LIVE_CVT.CVT_SHFT_IN_REVERSE", LIVE_CVT, "$LIVE_CVT.fcanCommonData", "vehicle.cpu.connection")
        ?: return DriveValue(null)
    if (bit.state != DataState.OK && bit.state != DataState.CACHED) return bit.driveValue()
    if (!frameContains(rows, LIVE_CVT, "1604", bit)) return DriveValue(DataState.INVALID)
    return bit.driveValue { value ->
        when (value) {
            "1" -> context.getString(Copy.drive_live_yes)
            "0" -> context.getString(Copy.drive_live_no)
            else -> null
        }
    }
}

private fun turnSignal(rows: Map<String, Reading>, context: Context, left: Boolean): DriveValue {
    val field = if (left) "METER_TURN_SIGNAL_L_TURN" else "METER_TURN_SIGNAL_R_TURN"
    val report = rows.driveLatest("$TURN_FRAME.$field", TURN_FRAME, "$TURN_FRAME.fcanCommonData", "vehicle.cpu.connection")
    val chosen = if (report != null) {
        when {
            report.state != DataState.OK && report.state != DataState.CACHED -> report
            frameContains(rows, TURN_FRAME, "3224", report) -> report
            else -> return DriveValue(DataState.INVALID)
        }
    } else {
        val queryField = if (left) "左" else "右"
        rows.driveLatest("$VEHICLE.103.$queryField", "$VEHICLE.103", "$VEHICLE.connection")
    }
    return chosen.driveValue(Copy.drive_live_turn_observed) { raw ->
        when (raw) {
            "0" -> context.getString(Copy.drive_live_off)
            "1" -> context.getString(Copy.drive_live_on)
            else -> null
        }
    }
}

private fun frameContains(rows: Map<String, Reading>, key: String, frameId: String, reading: Reading): Boolean {
    val frame = rows["$key.fcanCommonData.FcanId"] ?: return false
    val state = rows["$key.fcanCommonData.ReceiveState"] ?: return false
    val receipt = reading.callbackReceipt ?: return false
    return reading.hasCallbackProof() && frame.value == frameId && state.value == "3" &&
        frame.state == reading.state && state.state == reading.state &&
        frame.callbackReceipt === receipt && state.callbackReceipt === receipt
}

internal data class ParkingReport(val state: DataState?, val zones: Int = 0, val time: Long? = null)

internal fun selectedParkingReport(rows: Map<String, Reading>): ParkingReport {
    var newest: Reading? = null
    var prefix: String? = null
    for (channel in PARKING_CHANNELS) {
        for (zone in PARKING_ZONES) {
            val value = rows["$channel.$zone"] ?: continue
            if (newest == null || value.observedAtMillis > newest.observedAtMillis) {
                newest = value
                prefix = channel
            }
        }
    }
    val report = newest
    val channel = prefix
    val status = rows.driveLatest("$VEHICLE.connection", "$VEHICLE.52.subscription", "$VEHICLE.96.subscription",
        "$VEHICLE.52.callback.1", "$VEHICLE.96.callback.1")
    if (status != null && status.state != DataState.OK && status.state != DataState.CACHED &&
        (report == null || status.observedAtMillis >= report.observedAtMillis)) return ParkingReport(status.state)
    if (report == null || channel == null) return ParkingReport(null)
    if (report.state != DataState.OK && report.state != DataState.CACHED) return ParkingReport(report.state)
    val receipt = report.callbackReceipt ?: return ParkingReport(DataState.INVALID)
    if (!report.hasCallbackProof()) return ParkingReport(DataState.INVALID)
    val count = PARKING_ZONES.count { zone ->
        val row = rows["$channel.$zone"]
        row != null && row.callbackReceipt === receipt && row.state == report.state &&
            row.value?.toIntOrNull()?.let { it in 0..15 } == true
    }
    return if (count == 0) ParkingReport(DataState.INVALID)
        else ParkingReport(report.state, count, report.observedAtMillis.takeIf { it > 0 })
}

private val PARKING_CHANNELS = listOf("$VEHICLE.52.callback.1", "$VEHICLE.96.callback.1")
private val PARKING_ZONES = listOf("C_DIST_FRONT_LEFT", "C_DIST_FRONT_RIGHT", "C_DIST_FRONT_CENTER",
    "C_DIST_FRONT_C_LEFT", "C_DIST_FRONT_C_RIGHT", "C_DIST_REAR_LEFT", "C_DIST_REAR_RIGHT",
    "C_DIST_REAR_CENTER", "C_DIST_REAR_C_LEFT", "C_DIST_REAR_C_RIGHT")
