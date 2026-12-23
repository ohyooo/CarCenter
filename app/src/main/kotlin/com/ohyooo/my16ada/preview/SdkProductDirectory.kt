package com.ohyooo.my16ada.preview

import android.content.Context
import android.media.AudioManager
import android.hardware.Sensor
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.headunit.AndroidSection
import com.ohyooo.my16ada.sdk.vehicle.TunerDecoder


internal object SdkProductDirectory {
    private enum class Format { COUNT, REAL, PERCENT, TEXT, SWITCH, BOOLEAN, RANGE, GAUGE, DURATION, SPACE, RECEIPT }

    private data class Field(val id: String, val name: Int, val format: Format, val unit: String? = null)


    private fun scalar(id: String, format: Format, unit: String? = null) = Field(id, 0, format, unit)

    internal data class Section(val name: Int, val samples: List<DirectorySample>)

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
        Field("hu.av.13", R.string.directory_radio_power, Format.SWITCH),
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
    private val fields = (vehicle + trip + media + volume + connections + display + statistics + power + peripherals + database)
        .associateBy(Field::id)

    fun displayValue(context: Context, row: Reading): String? = fields[row.id]?.format(context, row)

    fun sections(context: Context, route: ReviewRoute, rows: Map<String, Reading>): List<Section> {
        fun section(name: Int, fields: List<Field>): Section = Section(name, fields.mapNotNull { field ->
            val own = rows[field.id]
            val fallback = when {
                field.id.startsWith("vehicle.eco.") && field.id != "vehicle.eco.connection" ->
                    listOfNotNull(rows["vehicle.eco.connection"], rows[field.id.substringBeforeLast('.')])
                field.id.startsWith("hu.sensor.") -> listOfNotNull(rows["hu.sensors.state"])
                field.id == "hu.av.13" -> listOfNotNull(rows["hu.av.state"])
                else -> AndroidSection.forPrefix(field.id)?.let { section ->
                    listOfNotNull(rows[section.stateId], rows[section.errorId])
                }.orEmpty()
            }
            val observed = fallback.firstOrNull { it.state == DataState.DENIED } ?: own
                ?: fallback.firstOrNull { it.state != DataState.OK && it.state != DataState.CACHED }
                ?: return@mapNotNull null
            val label = if (field.name != 0) context.getString(field.name)
                else own?.label?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val displayValue = field.format(context, observed)
            val state = when {
                observed.expired -> DataState.UNAVAILABLE
                observed.state in readable && field.format != Format.RECEIPT && displayValue == null ->
                    if (observed.value == null) DataState.UNAVAILABLE else DataState.INVALID
                else -> observed.state
            }
            DirectorySample(field.id, label, state, displayValue, observed.observedAtMillis, field.format == Format.RECEIPT)
        })
        val digital by lazy {
            Section(R.string.directory_digital_radio, listOfNotNull(
                TunerDecoder.latestDabCurrent(rows.values)?.let { dab ->

                    val khz = dab.frequencyKhz?.takeIf { dab.state in readable }
                    DirectorySample("digital-radio-current", context.getString(R.string.directory_dab_frequency),
                        dab.state, khz?.let { context.getString(R.string.directory_value_with_unit, it.toString(), "kHz") },
                        dab.observedAtMillis)
                }
            ))
        }
        return when (route) {
            VEHICLE_MORE -> listOf(section(R.string.directory_group_vehicle_services, vehicle), signals(context, rows))
            TRIP_MORE -> listOf(section(R.string.directory_group_trip_readings, trip))
            DIGITAL_RADIO -> listOf(digital)
            MEDIA_AUDIO -> listOf(section(R.string.directory_group_audio_sources, media))
            AUDIO_SETTINGS -> listOf(section(R.string.directory_audio_settings, volume))
            AUDIO_MORE -> listOf(digital, section(R.string.directory_group_audio_sources, media),
                section(R.string.directory_audio_settings, volume))
            HEAD_UNIT_MORE -> listOf(
                section(R.string.directory_group_connections, connections),
                section(R.string.directory_group_display, display),
                section(R.string.directory_group_statistics, statistics),
                section(R.string.directory_group_platform_power, power),
                section(R.string.directory_group_peripherals, peripherals),
                section(R.string.directory_group_database, database),
            )
            else -> emptyList()
        }
    }

    private fun signals(context: Context, rows: Map<String, Reading>): Section {
        val cards = liveSignalCards(rows, context)
        fun projected(id: String, title: Int, value: DriveValue?): DirectorySample? {
            val state = value?.state ?: return null
            return DirectorySample(id, context.getString(title), state,
                value.text?.let { text -> value.unit?.let { context.getString(R.string.directory_value_with_unit, text, it) } ?: text },
                value.time ?: 0L)
        }

        val readings = listOfNotNull(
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
        return Section(R.string.directory_group_vehicle_signals, readings)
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

internal data class DirectorySample(
    val id: String,
    val label: String,
    val state: DataState,
    val value: String?,
    val observedAtMillis: Long,
    val receipt: Boolean = false,
)
