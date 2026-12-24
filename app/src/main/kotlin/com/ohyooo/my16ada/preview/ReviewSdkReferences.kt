package com.ohyooo.my16ada.preview

import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.preview.directory.SdkProductDirectory
import com.ohyooo.my16ada.sdk.CatalogMeasurement
import com.ohyooo.my16ada.sdk.ReadingMatcher


internal enum class SdkReference(vararg val readingPrefixes: String) {
    VEHICLE_SIGNALS("vehicle.cpu.229", "vehicle.mitsubishi.100.callback.1", "vehicle.mitsubishi.103",
        "vehicle.mitsubishi.3.callback.1", "vehicle.mitsubishi.5.callback.1", "vehicle.mitsubishi.14.callback.1",
        "vehicle.mitsubishi.12.6", "vehicle.mitsubishi.12.8", "vehicle.mitsubishi.52", "vehicle.mitsubishi.96",
        "vehicle.mitsubishi.89.callback.1", "vehicle.mitsubishi.12.0", "vehicle.mitsubishi.connection"),
    CLIMATE("vehicle.air.14", "vehicle.air.21", "vehicle.air.32", "vehicle.air.3", "vehicle.air.connection"),
    CAMERA_STATUS("hu.camera", "hu.unit.31", "vehicle.cpu.229.callback.156"),
    POWER("vehicle.mitsubishi.91", "vehicle.mitsubishi.93", "hu.unit.8.event.1"),
    TRIP_COMPUTER("vehicle.eco"),
    FM_STATUS("hu.av.1.event.3", "hu.av.1.event.15", "hu.av.76", "vehicle.cpu.215.callback.12"),
    LOCATION("gps", "hu.gps"),
    NETWORK_AUDIO("hu.wifi", "hu.bt", "hu.audio", "hu.av.13"),
    LOCAL_CONNECTION_DETAILS,
    DISPLAY("hu.ui", "hu.input", "hu.display", "hu.update", "hu.clock", "hu.log"),
    SYSTEM_RESOURCES("hu.ram", "hu.storage", "hu.runtime", "linux.vm", "linux.io.mmcblk0", "hu.traffic", "linux.thermal", "linux.thermalType"),
    SENSORS("hu.sensor", "hu.sensors.state", "hu.usb.count"),
    DATABASE_STATUS("database.connection"),
    SNAPSHOT_STATUS("hu.snapshot.state", "linux.connection"),
    CATALOG,
}

internal class ReviewDataSources private constructor(
    val sdk: Set<SdkReference>,
    val appOwned: Boolean,
    val measurement: CatalogMeasurement? = null,
) {

    private val matcher by lazy {
        ReadingMatcher(sdk.flatMap { it.readingPrefixes.asList() })
    }

    fun acceptsReading(id: String): Boolean = matcher.matches(id)

    companion object {
        private val app = ReviewDataSources(emptySet(), appOwned = true)

        private fun sdk(vararg inputs: SdkReference) =
            ReviewDataSources(inputs.toSet(), appOwned = false)

        private fun mixed(vararg inputs: SdkReference) =
            ReviewDataSources(inputs.toSet(), appOwned = true)

        private val driving = sdk(SdkReference.VEHICLE_SIGNALS, SdkReference.CLIMATE, SdkReference.TRIP_COMPUTER)
        private val signals = sdk(SdkReference.VEHICLE_SIGNALS)
        private val climate = sdk(SdkReference.CLIMATE)
        private val power = sdk(SdkReference.POWER)
        private val trip = mixed(SdkReference.TRIP_COMPUTER)
        private val fm = sdk(SdkReference.FM_STATUS)
        private val location = mixed(SdkReference.LOCATION)
        private val resources = sdk(SdkReference.SYSTEM_RESOURCES)
        private val catalog = sdk(SdkReference.CATALOG)
        private val snapshot = mixed(SdkReference.SNAPSHOT_STATUS)
        private val voltageMeasurement = ReviewDataSources(setOf(SdkReference.POWER), appOwned = true,
            measurement = CatalogMeasurement.IG_VOLTAGE)
        private val boardTemperatureMeasurement = ReviewDataSources(emptySet(), appOwned = true,
            measurement = CatalogMeasurement.MAIN_BOARD_TEMPERATURE)

        private val screens = mapOf(
            DRIVING_OVERVIEW to driving,
            VEHICLE_OVERVIEW to driving,
            DRIVING_SIGNALS to signals,
            CLIMATE_STATUS to climate,
            POWER_AND_TEMPERATURES to power,
            LIGHTING_AND_PARKING to signals,
            CAMERA_OVERVIEW to mixed(SdkReference.CAMERA_STATUS),
            CAMERA_PREVIEW to mixed(SdkReference.CAMERA_STATUS),
            TRIP_OVERVIEW to trip,
            TRIP_A_HISTORY to trip,
            TRIP_A_DETAILS to trip,
            FM_RADIO to fm,
            DIGITAL_RADIO to sdk(SdkReference.FM_STATUS),
            MEDIA_AUDIO to sdk(SdkReference.NETWORK_AUDIO),
            AUDIO_SETTINGS to sdk(SdkReference.NETWORK_AUDIO),
            VEHICLE_MORE to sdk(SdkReference.VEHICLE_SIGNALS, SdkReference.CLIMATE),
            VEHICLE_MORE_DETAIL to sdk(SdkReference.VEHICLE_SIGNALS, SdkReference.CLIMATE),
            TRIP_MORE to trip,
            TRIP_MORE_DETAIL to trip,
            AUDIO_MORE to sdk(SdkReference.FM_STATUS, SdkReference.NETWORK_AUDIO),
            AUDIO_MORE_DETAIL to sdk(SdkReference.FM_STATUS, SdkReference.NETWORK_AUDIO),
            HEAD_UNIT_MORE to sdk(SdkReference.NETWORK_AUDIO, SdkReference.DISPLAY, SdkReference.SYSTEM_RESOURCES,
                SdkReference.SENSORS, SdkReference.DATABASE_STATUS),
            HEAD_UNIT_MORE_DETAIL to sdk(SdkReference.NETWORK_AUDIO, SdkReference.DISPLAY, SdkReference.SYSTEM_RESOURCES,
                SdkReference.SENSORS, SdkReference.DATABASE_STATUS),
            SETTINGS to app,
            CAMERA_LINK_SETTINGS to app,
            VEHICLE_CONNECTION to snapshot,
            STARTUP_AND_BACKGROUND to app,
            PERMISSIONS_AND_LOCATION to location,
            LOCATION_DETAILS to location,
            HEAD_UNIT_INFORMATION to sdk(SdkReference.DISPLAY, SdkReference.SYSTEM_RESOURCES, SdkReference.DATABASE_STATUS),
            APP_UPDATE to app,
            NETWORK_AND_AUDIO to sdk(SdkReference.NETWORK_AUDIO),
            WIFI_DETAILS to sdk(SdkReference.LOCAL_CONNECTION_DETAILS),
            BLUETOOTH_DETAILS to sdk(SdkReference.LOCAL_CONNECTION_DETAILS),
            DISPLAY_AND_FACTORY_SERVICES to mixed(SdkReference.DISPLAY),
            SYSTEM_RESOURCES to resources,
            SENSORS_AND_PERIPHERALS to sdk(SdkReference.SENSORS),
            VEHICLE_RECORDS to mixed(SdkReference.DATABASE_STATUS),
            AUTHORIZED_VEHICLE_RECORDS to mixed(SdkReference.DATABASE_STATUS),
            DEVELOPER_TOOLS to app,
            READ_ONLY_CHECK to mixed(SdkReference.CATALOG, SdkReference.SNAPSHOT_STATUS),
            INTERFACE_CATALOG to catalog,
            INTERFACE_DETAILS to catalog,
            LOG_OVERVIEW to app,
            LOG_FILES to app,
            LOG_UPLOAD_RESULTS to app,
            SYSTEM_STATISTICS to resources,
            DRIVING_RECORD_HISTORY to app,
            DRIVING_RECORD_DETAILS to app,
            DRIVING_RECORD_METRICS to app,
            DRIVING_RECORD_EVENTS to app,
            DRIVING_RECORD_ROUTE to app,
            DRIVING_RECORD_PRIVACY to app,
            DISCONNECT_VEHICLE to app,
            MEASURE_BATTERY_VOLTAGE to voltageMeasurement,
            STEP_FM_UP to app,
            CHOOSE_BACKGROUND_RETENTION to app,
            ENABLE_ROOT_PERMISSION to app,
            CONFIRM_APP_UPDATE to app,
            CHOOSE_LOG_LEVEL to app,
            CONFIRM_LOG_UPLOAD to app,
            LOG_UPLOAD_FAILURE to app,
            CONFIRM_EXIT to app,
            EXPORT_DRIVING_ROUTE to app,
            CLEAR_DRIVING_RECORDS to app,
        )

        fun forRoute(id: ReviewRoute, base: ReviewRoute): ReviewDataSources = when (id) {

            MEASURE_BATTERY_TEMPERATURE -> boardTemperatureMeasurement
            else -> screens.getValue(base)
        }
    }
}


internal fun ReviewPage.renderReadingFilter(): ((String) -> Boolean)? = SdkProductDirectory.readingFilter(base) ?: when (base) {
    TRIP_OVERVIEW, TRIP_A_HISTORY, TRIP_A_DETAILS,
    DISPLAY_AND_FACTORY_SERVICES, VEHICLE_RECORDS -> dataSources::acceptsReading
    else -> customRenderPrefixes().takeIf { it.isNotEmpty() }?.let { ReadingMatcher(it)::matches }
}

private fun ReviewPage.customRenderPrefixes(): List<String> = when (base) {
    DRIVING_OVERVIEW -> listOf("vehicle.mitsubishi.100", "vehicle.mitsubishi.12.3", "vehicle.mitsubishi.3",
        "vehicle.mitsubishi.connection", "vehicle.air.14", "vehicle.air.connection",
        "vehicle.cpu.229.callback.1", "vehicle.cpu.connection")
    DRIVING_SIGNALS ->
        listOf("vehicle.mitsubishi", "vehicle.cpu.connection", "vehicle.cpu.229", "vehicle.air")
    CLIMATE_STATUS -> listOf("vehicle.air", "vehicle.cpu.229.callback.1", "vehicle.cpu.connection")
    POWER_AND_TEMPERATURES -> listOf("vehicle.mitsubishi.connection", "vehicle.mitsubishi.91",
        "vehicle.mitsubishi.93", "hu.unit.8")
    LIGHTING_AND_PARKING -> listOf("vehicle.mitsubishi.connection", "vehicle.mitsubishi.89",
        "vehicle.mitsubishi.52", "vehicle.mitsubishi.96")
    NETWORK_AND_AUDIO -> listOf("hu.wifi", "hu.bt", "hu.av.13", "hu.av.state", "hu.audio")
    SYSTEM_RESOURCES -> listOf("hu.runtime", "hu.storage", "hu.ram", "hu.traffic", "linux.thermal", "linux.thermalType")
    SENSORS_AND_PERIPHERALS -> listOf("hu.sensor", "hu.sensors", "hu.usb")
    SYSTEM_STATISTICS -> listOf("hu.runtime.cpu", "hu.runtime.elapsed", "hu.ram.total", "hu.ram.avail",
        "hu.traffic.rxBytes", "hu.traffic.txBytes", "linux")
    else -> emptyList()
}
