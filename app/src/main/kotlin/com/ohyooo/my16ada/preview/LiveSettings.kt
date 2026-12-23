package com.ohyooo.my16ada.preview

import com.ohyooo.my16ada.R
import android.bluetooth.BluetoothProfile
import android.hardware.Sensor
import android.media.AudioManager
import android.text.TextUtils
import android.view.View
import android.widget.TextView
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.databinding.ScreenDisplayAndFactoryServicesBinding
import com.ohyooo.my16ada.databinding.ScreenNetworkAndAudioBinding
import com.ohyooo.my16ada.databinding.ScreenSensorsAndPeripheralsBinding
import com.ohyooo.my16ada.databinding.ScreenSystemResourcesBinding
import com.ohyooo.my16ada.databinding.ScreenVehicleRecordsBinding
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.headunit.AndroidSection


internal fun bindLiveSettings(root: View, route: ReviewRoute, rows: Map<String, Reading>) {
    when (route) {
        NETWORK_AND_AUDIO -> with(root.settingsBinding(ScreenNetworkAndAudioBinding::bind)) {
            val reads = SettingsReadings(rows)
            stWifiOem.show(reads.vendor("hu.wifi.10", "hu.wifi.state")) { switchState(it) }
            stWifiAndroid.show(reads.android("hu.wifi.enabled")) { switchState(it) }
            stWifiLink.show(reads.android("hu.wifi.supplicant")) {

                when (it) {
                    "COMPLETED" -> context.getString(R.string.st_live_wifi_authenticated)
                    "ASSOCIATING", "ASSOCIATED", "FOUR_WAY_HANDSHAKE", "GROUP_HANDSHAKE", "AUTHENTICATING" ->
                        context.getString(R.string.st_live_connecting)
                    "DISCONNECTED" -> context.getString(R.string.st_live_disconnected)
                    else -> context.getString(R.string.st_live_unconfirmed)
                }
            }
            stBtPower.show(reads.android("hu.bt.enabled")) { switchState(it) }
            stHfpLink.show(reads.android("hu.bt.profile.${BluetoothProfile.HEADSET}")) {
                when (it.toIntOrNull()) {

                    BluetoothProfile.STATE_DISCONNECTED -> context.getString(R.string.st_live_unconfirmed)
                    BluetoothProfile.STATE_CONNECTING -> context.getString(R.string.st_live_connecting)
                    BluetoothProfile.STATE_CONNECTED -> context.getString(R.string.st_live_connected)
                    BluetoothProfile.STATE_DISCONNECTING -> context.getString(R.string.st_live_disconnecting)
                    else -> null
                }
            }
            stAudioPower.show(reads.vendor("hu.av.13", "hu.av.state")) { switchState(it) }
            val volume = reads.android("hu.audio.volume.${AudioManager.STREAM_MUSIC}")
            val limit = reads.android("hu.audio.max.${AudioManager.STREAM_MUSIC}")
            with(stStreamLevel) {
                updateSettingText(context.getString(R.string.st_live_pair,
                    present(volume) { nonNegativeInteger(it) }, present(limit) { nonNegativeInteger(it) }))
            }
            stStreamActive.show(reads.android("hu.audio.active")) { boolean(it) }
        }
        DISPLAY_AND_FACTORY_SERVICES -> with(root.settingsBinding(ScreenDisplayAndFactoryServicesBinding::bind)) {
            val reads = SettingsReadings(rows)
            stBacklight.show(reads.android("hu.ui.storedBrightness")) { nonNegativeInteger(it) }
            stSleepScreen.show(reads.vendor("hu.display.19", "hu.display.state")) {
                when (it) {
                    "0" -> context.getString(R.string.st_live_flag_clear)
                    "1" -> context.getString(R.string.st_live_flag_set)
                    else -> null
                }
            }

            stDisplayInput.show(reads.android("hu.input.sourceClasses")) { boundedLabel(it) }
            stHmiVersion.show(reads.vendor("hu.update.3", "hu.update.state")) { boundedLabel(it) }
            stClockFlag.show(reads.vendor("hu.clock.4", "hu.clock.state")) { boolean(it) }
            stOemUpdate.show(reads.vendor("hu.update.10", "hu.update.state")) { vendorCode(it) }
            stOemLog.show(reads.vendor("hu.log.3", "hu.log.state")) { vendorCode(it) }
        }
        SYSTEM_RESOURCES -> with(root.settingsBinding(ScreenSystemResourcesBinding::bind)) {
            val reads = SettingsReadings(rows)
            stUptime.show(reads.android("hu.runtime.elapsed")) { value ->
                value.toLongOrNull()?.takeIf { it >= 0L }?.let {
                    val minutes = it / 60_000
                    context.getString(R.string.st_live_duration, minutes / 60, minutes % 60)
                }
            }
            stSpace.show(reads.android("hu.storage.data.usable")) { value -> size(value, 1L shl 30, R.string.st_live_gib) }
            stTotalMem.show(reads.android("hu.ram.total")) { value -> size(value, 1L shl 20, R.string.st_live_mib) }
            stFreeMem.show(reads.android("hu.ram.avail")) { value -> size(value, 1L shl 20, R.string.st_live_mib) }
            stLowMem.show(reads.android("hu.ram.low")) { boolean(it) }
            stRxBytes.show(reads.android("hu.traffic.rxBytes")) { count(it, R.string.st_live_bytes) }
            stTxBytes.show(reads.android("hu.traffic.txBytes")) { count(it, R.string.st_live_bytes) }
            val zone = reads.firstThermalZone()
            stZoneName.show(zone?.let { rows["linux.thermalType.$it"] } ?: rows["linux.thermalType"]) { boundedLabel(it) }
            stZoneReading.show(zone?.let { rows["linux.thermal.$it"] } ?: rows["linux.thermal"]) { value ->
                value.takeIf { it.toDoubleOrNull()?.isFinite() == true }?.let {
                    context.getString(R.string.st_live_celsius, it)
                }
            }
        }
        SENSORS_AND_PERIPHERALS -> with(root.settingsBinding(ScreenSensorsAndPeripheralsBinding::bind)) {
            val reads = SettingsReadings(rows)
            val base = "hu.sensor.${Sensor.TYPE_ACCELEROMETER}"
            val denied = rows["hu.sensors.state"]?.takeIf { it.state == DataState.DENIED }
            val axes = (0..2).map { denied ?: rows["$base.$it"] ?: reads.failure("hu.sensors.state") }
            val axisLabels = listOf(R.string.st_live_axis_x, R.string.st_live_axis_y, R.string.st_live_axis_z)
            listOf(stXAxis, stYAxis, stZAxis).forEachIndexed { index, view ->
                view.updateSettingText(view.context.getString(
                    R.string.st_live_axis, view.context.getString(axisLabels[index]),
                    view.present(axes[index]) { value ->
                        value.takeIf { it.toFloatOrNull()?.isFinite() == true }?.let {
                            context.getString(R.string.st_live_acceleration, it)
                        }
                    }
                ))
            }
            val present = axes.count {
                it != null && (it.state == DataState.OK || it.state == DataState.CACHED) &&
                    it.value?.toFloatOrNull()?.isFinite() == true
            }
            stSensorStatus.updateSettingText(when {
                denied != null -> R.string.st_live_denied
                present == axes.size -> R.string.st_live_samples_present
                present > 0 -> R.string.st_live_partial_samples
                else -> R.string.st_live_no_sample
            })
            stUsbDevicesState.show(reads.android("hu.usb.count")) { count(it, R.string.st_live_usb_devices) }
        }
        VEHICLE_RECORDS -> with(root.settingsBinding(ScreenVehicleRecordsBinding::bind)) {
            val state = rows["database.connection"]?.state
            stDatabaseStatus.updateSettingText(when (state) {

                DataState.CACHED -> R.string.st_live_db_finished
                DataState.OK -> R.string.st_live_db_available
                else -> missingState(state)
            })
        }
        else -> Unit
    }
}


internal inline fun <reified T> View.settingsBinding(create: (View) -> T): T =
    (getTag(R.id.settings_live_binding) as? T) ?: create(this).also { setTag(R.id.settings_live_binding, it) }

private class SettingsReadings(private val rows: Map<String, Reading>) {
    fun android(id: String): Reading? {
        val section = AndroidSection.forPrefix(id)
        return field(id, section?.stateId, section?.errorId)
    }

    fun vendor(id: String, status: String): Reading? = field(id, status, null)

    fun failure(id: String): Reading? = rows[id]?.takeUnless { it.state == DataState.OK || it.state == DataState.CACHED }

    private fun field(id: String, status: String?, error: String?): Reading? {
        val statusFailure = status?.let(::failure)
        val errorFailure = error?.let(::failure)

        return when {
            statusFailure?.state == DataState.DENIED -> statusFailure
            errorFailure?.state == DataState.DENIED -> errorFailure
            else -> rows[id] ?: errorFailure ?: statusFailure
        }
    }

    fun firstThermalZone(): String? = rows.keys.asSequence()
        .filter { it.startsWith(THERMAL_PREFIX) }
        .mapNotNull { it.removePrefix(THERMAL_PREFIX).toIntOrNull()?.takeIf { n -> n >= 0 } }
        .minOrNull()?.let { "thermal_zone$it" }

    private companion object {
        const val THERMAL_PREFIX = "linux.thermal.thermal_zone"
    }
}

private fun TextView.show(row: Reading?, format: TextView.(String) -> String? = { it }) {
    updateSettingText(present(row, format))
}

internal fun TextView.updateSettingText(value: CharSequence) {
    if (!TextUtils.equals(text, value)) text = value
}

internal fun TextView.updateSettingText(label: Int) = updateSettingText(resources.getText(label))

private fun TextView.present(row: Reading?, format: TextView.(String) -> String?): String {
    if (row == null || (row.state != DataState.OK && row.state != DataState.CACHED)) {
        return context.getString(missingState(row?.state))
    }
    val raw = row.value?.takeIf { it.isNotBlank() } ?: return context.getString(R.string.st_live_unavailable)
    val text = format(raw) ?: return context.getString(R.string.st_live_invalid)
    return if (row.state == DataState.CACHED) context.getString(R.string.st_live_cached, text) else text
}

private fun missingState(state: DataState?): Int = when (state) {
    null -> R.string.st_placeholder
    DataState.OK, DataState.CACHED, DataState.UNAVAILABLE -> R.string.st_live_unavailable
    DataState.WAITING -> R.string.st_live_waiting
    DataState.DENIED -> R.string.st_live_denied
    DataState.UNSUPPORTED -> R.string.st_live_unsupported
    DataState.INVALID -> R.string.st_live_invalid
    DataState.ERROR -> R.string.st_live_error
}

private fun TextView.switchState(value: String): String? = when (value) {
    "true" -> context.getString(R.string.st_live_on)
    "false" -> context.getString(R.string.st_live_off)
    else -> null
}

private fun TextView.boolean(value: String): String? = when (value) {
    "true" -> context.getString(R.string.st_live_yes)
    "false" -> context.getString(R.string.st_live_no)
    else -> null
}

private fun TextView.vendorCode(value: String): String? = value.toIntOrNull()?.let {
    context.getString(R.string.st_live_oem_code, it)
}

private fun TextView.size(value: String, divisor: Long, format: Int): String? =
    value.toLongOrNull()?.takeIf { it >= 0L }?.let { context.getString(format, it.toDouble() / divisor) }

private fun TextView.count(value: String, format: Int): String? =
    value.toLongOrNull()?.takeIf { it >= 0L }?.let { context.getString(format, it) }

private fun nonNegativeInteger(text: String): String? = text.toIntOrNull()?.takeIf { it >= 0 }?.toString()

private fun boundedLabel(text: String): String? =
    text.takeIf { it.length <= 80 && it.none(Char::isISOControl) }
