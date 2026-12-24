package com.ohyooo.my16ada.preview.directory

import android.content.Context
import android.hardware.Sensor
import android.media.AudioManager
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.preview.DriveValue
import com.ohyooo.my16ada.preview.ReviewRoute
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.preview.Signal
import com.ohyooo.my16ada.preview.climateConnection
import com.ohyooo.my16ada.preview.climateFan
import com.ohyooo.my16ada.preview.driveGearReport
import com.ohyooo.my16ada.preview.frequency
import com.ohyooo.my16ada.preview.latestDriveGear
import com.ohyooo.my16ada.preview.liveSignalCards
import com.ohyooo.my16ada.preview.setTemperature
import com.ohyooo.my16ada.preview.session.orderedRows
import com.ohyooo.my16ada.preview.whole
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.ReadingMatcher
import com.ohyooo.my16ada.sdk.headunit.AndroidSection
import com.ohyooo.my16ada.sdk.vehicle.TunerDecoder


internal object SdkProductDirectory {
    private enum class Format { COUNT, REAL, PERCENT, TEXT, SWITCH, BOOLEAN, AUDIO_ENABLE_FLAG, RANGE, GAUGE, DURATION, SPACE, RECEIPT }

    private data class Field(val id: String, val name: Int, val format: Format, val unit: String? = null) {
        val statusIds = when {
            id.startsWith("vehicle.eco.") && id != "vehicle.eco.connection" ->
                listOf("vehicle.eco.connection", id.substringBeforeLast('.'))
            id.startsWith("hu.sensor.") -> listOf("hu.sensors.state")
            id == "hu.av.13" -> listOf("hu.av.state")
            else -> AndroidSection.forPrefix(id)?.let { listOf(it.stateId, it.errorId) }.orEmpty()
        }
    }


    private fun scalar(id: String, format: Format, unit: String? = null) = Field(id, 0, format, unit)

    internal data class Section(val name: Int, val rows: List<DirectoryDisplay>)

    private val vehicle = listOf(
        Field("vehicle.mitsubishi.connection", R.string.directory_vehicle_service, Format.RECEIPT),
        Field("vehicle.cpu.connection", R.string.directory_cpu_service, Format.RECEIPT),
        Field("vehicle.air.connection", R.string.directory_air_service, Format.RECEIPT),
    )
    private val trip = listOf(
        Field("vehicle.eco.connection", R.string.directory_eco_service, Format.RECEIPT),
        Field("vehicle.eco.4.DistanceToEmpty", R.string.directory_trip_range, Format.RANGE),
        Field("vehicle.eco.1.instantGaugeLevel", R.string.directory_instant_gauge, Format.GAUGE, "格"),
    )
    private val media = listOf(
        Field("hu.av.13", R.string.directory_audio_enable_flag, Format.AUDIO_ENABLE_FLAG),
        Field("hu.audio.active", R.string.directory_music_active, Format.BOOLEAN),
        scalar("hu.audio.a2dp", Format.BOOLEAN),
        scalar("hu.audio.wired", Format.BOOLEAN),
        scalar("hu.audio.wiredMic", Format.BOOLEAN),
        scalar("hu.audio.hdmiPlug", Format.BOOLEAN),
        scalar("hu.audio.analogDock", Format.BOOLEAN),
        scalar("hu.audio.digitalDock", Format.BOOLEAN),
        scalar("hu.audioCodecs.count", Format.COUNT),
    )
    private val volume = listOf(
        Field("hu.audio.volume.${AudioManager.STREAM_MUSIC}", R.string.directory_music_volume, Format.COUNT),
        Field("hu.audio.max.${AudioManager.STREAM_MUSIC}", R.string.directory_music_volume_max, Format.COUNT),
        scalar("hu.audio.sampleRate", Format.COUNT, "Hz"),
        scalar("hu.audio.framesPerBuffer", Format.COUNT, "帧"),
        scalar("hu.audioEffects.count", Format.COUNT),
    )
    private val connections = listOf(
        Field("hu.wifi.enabled", R.string.directory_wifi_state, Format.SWITCH),
        Field("hu.bt.enabled", R.string.directory_bt_state, Format.SWITCH),
        scalar("hu.networks.count", Format.COUNT),
    )
    private val display = listOf(
        Field("hu.ui.storedBrightness", R.string.directory_display_brightness, Format.COUNT),
        Field("hu.runtime.elapsed", R.string.directory_uptime, Format.DURATION, "ms"),
        scalar("hu.runtime.awake", Format.DURATION, "ms"),
        scalar("hu.screen.width", Format.COUNT, "px"),
        scalar("hu.screen.height", Format.COUNT, "px"),
        scalar("hu.screen.density", Format.COUNT, "dpi"),
        scalar("hu.displays.count", Format.COUNT),
        scalar("hu.build.model", Format.TEXT),
        scalar("hu.build.manufacturer", Format.TEXT),
        scalar("hu.build.release", Format.TEXT),
        scalar("hu.build.api", Format.COUNT),
        scalar("hu.features.count", Format.COUNT),
    )
    private val statistics = listOf(
        Field("hu.storage.data.usable", R.string.directory_storage_usable, Format.SPACE, "B"),
        scalar("hu.storage.data.total", Format.SPACE, "B"),
        scalar("hu.storage.system.usable", Format.SPACE, "B"),
        scalar("hu.storage.system.total", Format.SPACE, "B"),
        scalar("hu.storage.cache.usable", Format.SPACE, "B"),
        scalar("hu.storage.cache.total", Format.SPACE, "B"),
        Field("hu.ram.avail", R.string.directory_memory_available, Format.SPACE, "B"),
        Field("hu.ram.total", R.string.directory_memory_total, Format.SPACE, "B"),
        scalar("hu.ram.low", Format.BOOLEAN),
        scalar("hu.ram.threshold", Format.SPACE, "B"),
        scalar("hu.runtime.cpu", Format.COUNT),
        scalar("hu.runtime.heap", Format.SPACE, "B"),
        scalar("hu.runtime.heapTotal", Format.SPACE, "B"),
        scalar("hu.runtime.heapFree", Format.SPACE, "B"),
        Field("hu.traffic.rxBytes", R.string.directory_traffic_received, Format.COUNT, "B"),
        Field("hu.traffic.txBytes", R.string.directory_traffic_sent, Format.COUNT, "B"),
        scalar("hu.traffic.rxPackets", Format.COUNT, "包"),
        scalar("hu.traffic.txPackets", Format.COUNT, "包"),
    )
    private val power = listOf(
        scalar("hu.battery.present", Format.BOOLEAN),
        scalar("hu.battery.level", Format.PERCENT, "%"),
        scalar("hu.battery.voltage", Format.COUNT, "mV"),
        scalar("hu.battery.temp", Format.REAL, "°C"),
    )
    private val peripherals = listOf(
        Field("hu.usb.count", R.string.directory_usb_devices, Format.COUNT),
        scalar("hu.input.count", Format.COUNT),
        scalar("hu.sensor.count", Format.COUNT),
        scalar("hu.sensor.${Sensor.TYPE_LIGHT}.0", Format.REAL, "lx"),
        scalar("hu.sensor.${Sensor.TYPE_PRESSURE}.0", Format.REAL, "hPa"),
        scalar("hu.sensor.${Sensor.TYPE_RELATIVE_HUMIDITY}.0", Format.PERCENT, "%"),
        scalar("hu.sensor.${Sensor.TYPE_AMBIENT_TEMPERATURE}.0", Format.REAL, "°C"),
    ) + (0..2).flatMap { axis ->
        listOf(scalar("hu.sensor.${Sensor.TYPE_ACCELEROMETER}.$axis", Format.REAL, "m/s²"),
            scalar("hu.sensor.${Sensor.TYPE_GYROSCOPE}.$axis", Format.REAL, "rad/s"))
    }
    private val database = listOf(Field("database.connection", R.string.directory_database_status, Format.RECEIPT))
    private val fieldGroups = mapOf(
        R.string.directory_group_vehicle_services to vehicle,
        R.string.directory_group_trip_readings to trip,
        R.string.directory_group_audio_sources to media,
        R.string.directory_audio_settings to volume,
        R.string.directory_group_connections to connections,
        R.string.directory_group_display to display,
        R.string.directory_group_statistics to statistics,
        R.string.directory_group_platform_power to power,
        R.string.directory_group_peripherals to peripherals,
        R.string.directory_group_database to database,
    )
    private val fields = buildMap {
        for ((group, entries) in fieldGroups) for (field in entries) put(field.id, group to field)
    }
    private val routeGroups = mapOf(
        VEHICLE_MORE to listOf(R.string.directory_group_vehicle_services, R.string.directory_group_vehicle_signals),
        TRIP_MORE to listOf(R.string.directory_group_trip_readings),
        DIGITAL_RADIO to listOf(R.string.directory_digital_radio),
        MEDIA_AUDIO to listOf(R.string.directory_group_audio_sources),
        AUDIO_SETTINGS to listOf(R.string.directory_audio_settings),
        AUDIO_MORE to listOf(R.string.directory_digital_radio, R.string.directory_group_audio_sources,
            R.string.directory_audio_settings),
        HEAD_UNIT_MORE to listOf(R.string.directory_group_connections, R.string.directory_group_display,
            R.string.directory_group_statistics, R.string.directory_group_platform_power,
            R.string.directory_group_peripherals, R.string.directory_group_database),
    )

    fun groupNames(route: ReviewRoute): List<Int> = routeGroups[route].orEmpty()

    private val compositeMatchers = mapOf(
        R.string.directory_group_vehicle_signals to ReadingMatcher(
            listOf("vehicle.mitsubishi", "vehicle.cpu.connection", "vehicle.cpu.229", "vehicle.air")),
        R.string.directory_digital_radio to ReadingMatcher(listOf("vehicle.cpu.215.callback.12")),
    )


    fun readingFilter(route: ReviewRoute): ((String) -> Boolean)? {
        val origin = when (route) {
            VEHICLE_MORE_DETAIL -> VEHICLE_MORE
            TRIP_MORE_DETAIL -> TRIP_MORE
            AUDIO_MORE_DETAIL -> AUDIO_MORE
            HEAD_UNIT_MORE_DETAIL -> HEAD_UNIT_MORE
            else -> route
        }
        val groups = routeGroups[origin] ?: return null
        val ids = buildSet {
            for (group in groups) for (field in fieldGroups[group].orEmpty()) {
                add(field.id)
                addAll(field.statusIds)
            }
        }
        val composites = groups.mapNotNull(compositeMatchers::get)
        return { id -> id in ids || composites.any { it.matches(id) } }
    }


    fun watchesSample(id: String, changedId: String): Boolean? =
        fields[id]?.second?.let { field -> changedId == field.id || changedId in field.statusIds }

    fun displayValue(context: Context, row: Reading): String? = fields[row.id]?.second?.format(context, row)

    fun audioEnableFlag(context: Context, value: String): String? = when (value) {
        "true" -> context.getString(R.string.directory_audio_enable_flag_set)
        "false" -> context.getString(R.string.directory_audio_enable_flag_unset)
        else -> null
    }


    internal class Projection {
        private class Cached(val observed: Reading, val sample: DirectorySample)
        private val formatted = mutableMapOf<String, Cached>()

        fun sections(context: Context, route: ReviewRoute, rows: Map<String, Reading>): List<Section> =
            groupNames(route).map { name ->
                Section(name, when (name) {
                    R.string.directory_group_vehicle_signals -> signals(context, rows).map(DirectorySample::display)
                    R.string.directory_digital_radio -> listOfNotNull(digital(context, rows)?.display)
                    else -> fieldGroups.getValue(name).mapNotNull { sample(context, it, rows)?.display }
                })
            }

        fun sample(context: Context, route: ReviewRoute, id: String, rows: Map<String, Reading>): DirectorySample? {
            val names = groupNames(route)
            fields[id]?.let { (group, field) ->
                if (group in names) return sample(context, field, rows)
            }
            if (id == "digital-radio-current" && R.string.directory_digital_radio in names) return digital(context, rows)
            return if (R.string.directory_group_vehicle_signals in names) signals(context, rows).firstOrNull { it.display.id == id }
            else null
        }

        private fun sample(context: Context, field: Field, rows: Map<String, Reading>): DirectorySample? {
            val own = rows[field.id]
            var observed = own
            for (id in field.statusIds) {
                val fallback = rows[id] ?: continue
                if (fallback.state == DataState.DENIED) {
                    observed = fallback
                    break
                }
                if (observed == null && fallback.state !in readable) observed = fallback
            }
            val label = if (field.name == 0) own?.label?.takeIf(String::isNotBlank) else null
            if (observed == null || (field.name == 0 && label == null)) {
                formatted.remove(field.id)
                return null
            }
            val last = formatted[field.id]
            if (last != null && (label == null || last.sample.display.label == label)) {
                val previous = last.observed
                if (previous === observed) return last.sample

                if (previous.id == observed.id && previous.state == observed.state &&
                    previous.expired == observed.expired && previous.value == observed.value && previous.unit == observed.unit) {
                    val result = last.sample.copy(observedAtMillis = observed.observedAtMillis)
                    formatted[field.id] = Cached(observed, result)
                    return result
                }
            }
            val displayValue = field.format(context, observed)
            val state = when {
                observed.expired -> DataState.UNAVAILABLE
                observed.state in readable && field.format != Format.RECEIPT && displayValue == null ->
                    if (observed.value == null) DataState.UNAVAILABLE else DataState.INVALID
                else -> observed.state
            }
            val result = DirectorySample(field.id, label ?: context.getString(field.name), state, displayValue,
                observed.observedAtMillis, field.format == Format.RECEIPT)
            formatted[field.id] = Cached(observed, result)
            return result
        }
    }

    private fun digital(context: Context, rows: Map<String, Reading>): DirectorySample? {
        val dab = TunerDecoder.latestDabCurrent(rows.orderedRows(TunerDecoder.dabCurrentReadingIds)) ?: return null

        val khz = dab.frequencyKhz?.takeIf { dab.state in readable }
        return DirectorySample("digital-radio-current", context.getString(R.string.directory_dab_frequency),
            dab.state, khz?.let { context.getString(R.string.directory_value_with_unit, it.toString(), "kHz") },
            dab.observedAtMillis)
    }

    private fun signals(context: Context, rows: Map<String, Reading>): List<DirectorySample> {
        val cards = liveSignalCards(rows, context)
        fun projected(id: String, title: Int, value: DriveValue?): DirectorySample? {
            val state = value?.state ?: return null
            return DirectorySample(id, context.getString(title), state,
                value.text?.let { text -> value.unit?.let { context.getString(R.string.directory_value_with_unit, text, it) } ?: text },
                value.time ?: 0L)
        }

        return listOfNotNull(
            projected("gear", R.string.directory_car_gear, latestDriveGear(rows)),
            driveGearReport(rows)?.let { report ->
                DirectorySample("gear-report", context.getString(R.string.drive_live_gear_raw_report),
                    report.state, report.value, report.observedAtMillis)
            },
            projected("shift", Signal.SHIFT.title, cards.values[Signal.SHIFT]),
            projected("park", Signal.PARK_POSITION.title, cards.values[Signal.PARK_POSITION]),
            projected("reverse", Signal.REVERSE.title, cards.values[Signal.REVERSE]),
            projected("turn-left", R.string.directory_turn_left, cards.left),
            projected("turn-right", R.string.directory_turn_right, cards.right),
            projected("climate-set", R.string.drive_set_temp, setTemperature(rows)),
            projected("climate-fan", R.string.drive_fan, climateFan(rows)),
            projected("climate-link", R.string.directory_climate_link, climateConnection(rows, context)),
        )
    }

    private fun Field.format(context: Context, row: Reading): String? {
        if (row.expired || row.state !in readable || row.id != id) return null
        val value = row.value ?: return null
        return when (format) {
            Format.RECEIPT -> null
            Format.SWITCH, Format.BOOLEAN -> when (value) {
                "true" -> context.getString(if (format == Format.SWITCH) R.string.st_live_on else R.string.st_live_yes)
                "false" -> context.getString(if (format == Format.SWITCH) R.string.st_live_off else R.string.st_live_no)
                else -> null
            }
            Format.AUDIO_ENABLE_FLAG -> audioEnableFlag(context, value)
            Format.TEXT -> value.takeIf { it.isNotBlank() && it.length <= 80 && it.none(Char::isISOControl) }
            Format.COUNT -> value.takeIf {
                row.unit == unit && it.length in 1..20 && it.all { c -> c in '0'..'9' } && it.toULongOrNull() != null
            }?.let { withUnit(context, it) }
            Format.REAL, Format.PERCENT -> value.takeIf {
                row.unit == unit && it.length <= 32 &&
                    it.toDoubleOrNull()?.let { n -> n.isFinite() && (format != Format.PERCENT || n in 0.0..100.0) } == true
            }?.let { withUnit(context, it) }
            Format.SPACE -> value.toLongOrNull()?.takeIf { row.unit == "B" && it >= 0L }
                ?.let { android.text.format.Formatter.formatFileSize(context, it) }
            Format.DURATION -> value.toLongOrNull()?.takeIf { row.unit == "ms" && it >= 0L }?.let {
                val minutes = it / 60_000
                context.getString(R.string.st_live_duration, minutes / 60, minutes % 60)
            }
            Format.GAUGE -> value.toIntOrNull()?.takeIf { row.unit == unit && it in 0..21 }
                ?.let { withUnit(context, it.toString()) }
            Format.RANGE -> value.toIntOrNull()?.takeIf { it in 0..2045 && (row.unit == "km" || row.unit == "mi") }?.let {
                context.getString(R.string.directory_value_with_unit, it.toString(), requireNotNull(row.unit))
            }
        }
    }

    private fun Field.withUnit(context: Context, text: String): String =
        if (unit == null) text else context.getString(R.string.directory_value_with_unit, text, unit)

    private val readable = setOf(DataState.OK, DataState.CACHED)
}


internal data class DirectoryDisplay(
    val id: String,
    val label: String,
    val state: DataState,
    val value: String?,
    val receipt: Boolean = false,
)

internal data class DirectorySample(val display: DirectoryDisplay, val observedAtMillis: Long) {
    constructor(id: String, label: String, state: DataState, value: String?, observedAtMillis: Long, receipt: Boolean = false) :
        this(DirectoryDisplay(id, label, state, value, receipt), observedAtMillis)
}
