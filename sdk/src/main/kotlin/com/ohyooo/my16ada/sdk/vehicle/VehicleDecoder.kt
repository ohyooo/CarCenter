
package com.ohyooo.my16ada.sdk.vehicle

import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.Reading
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.ObjectStreamConstants.SC_SERIALIZABLE
import java.io.ObjectStreamConstants.STREAM_MAGIC
import java.io.ObjectStreamConstants.STREAM_VERSION
import java.io.ObjectStreamConstants.TC_CLASSDESC
import java.io.ObjectStreamConstants.TC_ENDBLOCKDATA
import java.io.ObjectStreamConstants.TC_NULL
import java.io.ObjectStreamConstants.TC_OBJECT
import java.util.EnumSet


internal class AudioCallbackRows {
    val rows = linkedMapOf<String, Reading>()
    private var first: Reading? = null
    private var channel = ""
    private var unordered = false

    private fun reject(row: Reading, state: DataState = when (row.state) {
        DataState.OK, DataState.CACHED -> DataState.UNAVAILABLE
        else -> row.state
    }) {
        rows.clear()
        rows[""] = row.copy(value = null, state = state)
    }

    fun accept(id: String, key: String, row: Reading) {
        if (unordered) return
        val receipt = row.callbackReceipt


        if (receipt == null || receipt.receivedAtElapsedMillis <= 0L) {
            unordered = true
            reject(row)
            return
        }
        val old = first
        val prior = old?.callbackReceipt
        val order = prior?.let { receipt.receivedAtElapsedMillis.compareTo(it.receivedAtElapsedMillis) } ?: 1
        if (order < 0 || (order == 0 && "" in rows)) return
        if (order > 0) {
            rows.clear()
            first = row
            channel = id
        } else if (old == null || receipt !== prior || id != channel || row.source != old.source) {
            reject(row, DataState.INVALID)
            return
        }

        if (!receipt.hasPayload || (row.state == DataState.OK &&
                (receipt.cacheOnly || receipt.registeredAtElapsedMillis <= 0L ||
                    receipt.receivedAtElapsedMillis < receipt.registeredAtElapsedMillis))) {
            reject(row)
        } else rows[key] = row
    }
}


public object VehicleDecoder {

    public fun climateTemperatureDisplay(raw: Int, halfStep: Int): String? = when {
        halfStep !in 0..1 -> null
        raw == 1 -> "Hi"
        raw == 2 -> "Lo"
        halfStep == 1 -> if (raw in 31..63) (raw / 2.0).toString() else null
        raw in 16..31 -> raw.toString()
        raw in 32..60 -> (raw + 26).toString()
        else -> null
    }


    public fun instantFuelGauge(raw: Int, unitCode: Int): Int? =
        if (unitCode in 0..3 && raw in 0..63) minOf(raw,21) else null


    public fun ecoUnit(ecoType: Int, unitCode: Int): String? = when (ecoType) {
        2, 5, 8, 17 -> when (unitCode) {
            0 -> "km/kg"
            1, 2 -> "mi/kg"
            3 -> "kg/100 km"
            else -> null
        }
        4, 7, 16 -> when (unitCode) {
            0 -> "km/kWh"
            1, 2 -> "mi/kWh"
            3 -> "kWh/100 km"
            else -> null
        }
        1, 3, 6, 9, 18 -> when (unitCode) {
            0 -> "km/L"
            1 -> "mpg (US)"
            2 -> "mpg (Imp)"
            3 -> "L/100 km"
            else -> null
        }
        else -> null
    }


    public fun instantFuelMaximum(raw: Int, ecoType: Int? = null): Int? = when (raw) {
        1 -> 10
        2 -> 12
        in 3..11 -> (raw - 1) * 10
        in 12..14 -> when (ecoType) {
            2, 5, 17, 18 -> (raw - 6) * 20
            else -> null
        }
        else -> null
    }


    public fun rangeUnit(code: Int): String? = when (code) {
        0 -> "km"; 1 -> "mi"; else -> null
    }

    public data class AudioMode(val source: Int, val sysComType: Int)


    public fun audioMode(mainSource: Int, detail: Int): AudioMode? {
        if (mainSource !in 0..255 || detail !in 0..255) return null
        val source = when (mainSource) {
            0 -> 9
            1 -> when (detail) {
                1 -> 0
                17 -> 1
                33 -> 11
                in 240..243 -> detail - 219
                else -> return null
            }
            18 -> 42
            19 -> when (detail) { 245 -> 83; 246 -> 84; else -> 14 }
            36 -> when (detail) { 1 -> 40; 2 -> 27; 3 -> 30; 5 -> 44; 6 -> 45; else -> 2 }
            38 -> when (detail) { 2 -> 27; 4 -> 40; else -> 19 }
            39 -> 38
            40 -> 39
            41 -> when (detail) { 1 -> 40; 2 -> 27; else -> 80 }
            49 -> if (detail == 1) 36 else 37
            50 -> 43
            128 -> when (detail) { 20 -> 15; 21 -> 35; 25 -> 42; 27 -> 17; else -> 20 }
            else -> return null
        }
        val sysComType = if (mainSource == 41 && detail in 1..2) 228 + detail else source
        return AudioMode(source, sysComType)
    }


    public data class AudioInput(
        val source: Int, val detail: Int, val detailExt: Int, val unitNumber: Int, val channelNumber: Int
    )
    public data class AudioInputs(val main: AudioInput, val second: AudioInput, val third: AudioInput) {
        public val mainMode: AudioMode? get() = audioMode(main.source, main.detail)
    }
    public data class AudioInputsReading(
        val inputs: AudioInputs?, val state: DataState, val observedAtMillis: Long, val receivedAtElapsedMillis: Long? = null
    )


    public fun latestAudioInputs(readings: Iterable<Reading>): AudioInputsReading? {
        val frame = audioFrame(readings, "vehicle.cpu.215.callback.2", "audioModeData") ?: return null
        if (!frame.state.usable()) return AudioInputsReading(null, frame.state, frame.at, frame.receivedAt)
        fun slot(prefix: String): AudioInput? {
            return AudioInput(
                frame.code(prefix + "Source") ?: return null, frame.code(prefix + "SourceDetail") ?: return null,
                frame.code(prefix + "SourceDetailExt") ?: return null, frame.code(prefix + "UnitNumber") ?: return null,
                frame.code(prefix + "ChannelNumber") ?: return null)
        }
        val main = slot("Main")
        val second = slot("Second")
        val third = slot("Third")
        if (main == null || second == null || third == null)
            return AudioInputsReading(null, DataState.INVALID, frame.at, frame.receivedAt)
        return AudioInputsReading(AudioInputs(main, second, third), frame.state, frame.at, frame.receivedAt)
    }


    public enum class Speaker(internal val bit: Int) {
        FRONT_LEFT(0), FRONT_TWEETER_LEFT(1), FRONT_CENTER(2), FRONT_RIGHT(3), FRONT_TWEETER_RIGHT(4),
        REAR_LEFT(15), REAR_TWEETER_LEFT(16), REAR_CENTER(9), REAR_RIGHT(5), REAR_TWEETER_RIGHT(6),
        REAR_LEFT_EXT(13), REAR_TWEETER_LEFT_EXT(14), REAR_CENTER_EXT(10),
        REAR_RIGHT_EXT(7), REAR_TWEETER_RIGHT_EXT(8), SUBWOOFER(11), SUBWOOFER_EXT(12),
        ROOF_LEFT(18), ROOF_RIGHT(17)
    }
    private val positions = Speaker.entries


    public fun reportedSpeakers(spKind1: Int, spKind2: Int, spKind3: Int): Set<Speaker>? {
        if (spKind1 !in -128..255 || spKind2 !in -128..255 || spKind3 !in -128..255) return null
        val bits = (spKind1 and 255) or ((spKind2 and 255) shl 8) or ((spKind3 and 7) shl 16)
        val speakers = EnumSet.noneOf(Speaker::class.java)
        for (speaker in positions) if (bits and (1 shl speaker.bit) != 0) speakers.add(speaker)
        return speakers
    }

    public enum class SpeedVolume { OFF, LOW, MEDIUM, HIGH }

    public enum class MultiChannelDecode { NONE, NEURAL }


    public data class Mixer(
        val volumeRaw: Int, val speedVolume: SpeedVolume?,
        val bass: Int?, val middle: Int?, val treble: Int?, val woofer: Int?,
        val fader: Int?, val balance: Int?, val multiChannelRaw: Int,
        val powerOnMute: Boolean?, val keyMute: Boolean?, val vstMute: Boolean?, val telephoneMute: Boolean?,
        val surroundRaw: Int? = null
    ) {
        public val multiChannelDecode: MultiChannelDecode? get() = multiChannelDecode(multiChannelRaw)
    }
    public data class MixerReading(
        val mixer: Mixer?, val state: DataState, val observedAtMillis: Long, val receivedAtElapsedMillis: Long? = null
    )


    public fun multiChannelDecode(raw: Int): MultiChannelDecode? = when (raw) {
        0 -> MultiChannelDecode.NONE
        1 -> MultiChannelDecode.NEURAL
        else -> null
    }

    public fun speedVolume(raw: Int): SpeedVolume? = when (raw) {
        0 -> SpeedVolume.OFF
        1 -> SpeedVolume.LOW
        2 -> SpeedVolume.MEDIUM
        3 -> SpeedVolume.HIGH
        else -> null
    }

    private fun DataState.usable() = this == DataState.OK || this == DataState.CACHED

    private class AudioFrame(private val rows: Map<String, Reading>, val at: Long, markerKey: String) {
        private val marker = rows[""] ?: rows[markerKey]

        val receivedAt = (marker ?: rows.values.firstOrNull())?.callbackReceipt?.receivedAtElapsedMillis?.takeIf { it > 0L }
        val state: DataState = when {
            marker == null -> DataState.INVALID
            !marker.state.usable() -> marker.state
            "" in rows || (markerKey == "allZero" && marker.value != "false") -> DataState.UNAVAILABLE
            else -> marker.state
        }

        fun reading(key: String): Reading? = rows[key]?.takeIf { it.state == state }

        fun text(key: String): String? = reading(key)?.value

        fun code(key: String): Int? = text(key)?.toIntOrNull()

        fun hasNonzeroCode(): Boolean = rows.values.any { row ->
            row.state == state && row.value?.toIntOrNull()?.let { it != 0 } == true
        }
    }

    private fun audioFrame(readings: Iterable<Reading>, eventId: String, field: String? = null,
                           markerKey: String = "allZero", keys: Set<String>? = null): AudioFrame? {
        val id = if (field == null) eventId else "$eventId.$field"
        val prefix = "$id."
        val selected = AudioCallbackRows()
        for (row in readings) {
            val key = when {
                row.id == eventId || row.id == id -> ""
                row.id.startsWith(prefix) -> row.id.substring(prefix.length)
                else -> continue
            }
            if (key.isEmpty() || keys == null || key in keys) selected.accept(eventId, key, row)
        }
        val at = selected.rows.values.firstOrNull()?.observedAtMillis ?: return null
        return AudioFrame(selected.rows, at, markerKey)
    }

    public data class AudioInterruptReading(
        val frontLeftMute: Boolean?, val state: DataState, val observedAtMillis: Long,
        val receivedAtElapsedMillis: Long? = null
    )


    public fun latestAudioInterrupt(readings: Iterable<Reading>): AudioInterruptReading? {
        val frame = audioFrame(readings, "vehicle.cpu.215.callback.1", "audioInterruptData", "FlMute")
            ?: return null
        if (frame.state != DataState.OK) return AudioInterruptReading(null, frame.state, frame.at, frame.receivedAt)
        val mute = when (frame.code("FlMute")) {
            0 -> false
            1 -> true
            else -> return AudioInterruptReading(null, DataState.INVALID, frame.at, frame.receivedAt)
        }

        if (!frame.hasNonzeroCode()) return AudioInterruptReading(null, DataState.UNAVAILABLE, frame.at, frame.receivedAt)
        return AudioInterruptReading(mute, frame.state, frame.at, frame.receivedAt)
    }


    public fun latestMixer(readings: Iterable<Reading>): MixerReading? {
        val frame = audioFrame(readings, "vehicle.cpu.215.callback.3", "audioStatusData") ?: return null
        val state = frame.state
        val at = frame.at
        if (!state.usable()) return MixerReading(null, state, at, frame.receivedAt)
        fun code(key: String) = frame.code(key)

        fun level(key: String, limit: Int) = code(key)?.takeIf { it in -limit..limit }
        fun mute(key: String) = when (code(key)) { 0 -> false; 1 -> true; else -> null }
        val volume = code("VolumeLevel") ?: return MixerReading(null, DataState.INVALID, at, frame.receivedAt)
        val multi = code("MulchChannelDecode") ?: return MixerReading(null, DataState.INVALID, at, frame.receivedAt)
        val mixer = Mixer(volume, code("VspLevel")?.let { speedVolume(it) },
            level("BassLevel", 6), level("MidLevel", 6), level("TrebleLevel", 6), level("SubwooferLevel", 6),
            level("FaderLevel", 9), level("BalanceLevel", 9), multi,
            mute("PowerOnMute"), mute("KeyMute"), mute("VstMute"), mute("TeleMute"),
            code("SurroundInformation"))
        return MixerReading(mixer, state, at, frame.receivedAt)
    }


    public fun latestMixerLoudness(readings: Iterable<Reading>): Reading? {
        val frame = audioFrame(readings, "vehicle.cpu.215.callback.3", "audioStatusData") ?: return null
        if (!frame.state.usable() || frame.code("VolumeLevel") == null || frame.code("MulchChannelDecode") == null) return null
        return frame.reading("LoudnessLevel")?.takeIf { it.value?.toIntOrNull() != null }
    }

    public data class SpeakerReading(
        val positions: Set<Speaker>?, val state: DataState, val observedAtMillis: Long, val receivedAtElapsedMillis: Long? = null
    )


    public fun latestSpeakers(readings: Iterable<Reading>): SpeakerReading? {
        val frame = audioFrame(readings, "vehicle.cpu.215.callback.23", markerKey = "spKind1") ?: return null
        if (!frame.state.usable()) return SpeakerReading(null, frame.state, frame.at, frame.receivedAt)
        val a = frame.code("spKind1")
        val b = frame.code("spKind2")
        val c = frame.code("spKind3")
        val result = if (a != null && b != null && c != null) reportedSpeakers(a, b, c) else null
        return SpeakerReading(result, if (result == null) DataState.INVALID else frame.state, frame.at, frame.receivedAt)
    }

    public data class UsbEq(val codec: String?, val bitRateKbps: Int?)
    public data class UsbEqReading(
        val eq: UsbEq?, val state: DataState, val observedAtMillis: Long, val receivedAtElapsedMillis: Long? = null
    )


    public fun latestUsbEq(readings: Iterable<Reading>): UsbEqReading? {
        val frame = audioFrame(readings, "vehicle.cpu.215.callback.45", markerKey = "type") ?: return null
        if (!frame.state.usable()) return UsbEqReading(null, frame.state, frame.at, frame.receivedAt)
        val type = frame.code("type")
        val codec = frame.code("codec")
        val rate = frame.code("bitRate")
        if (type == null || codec == null || rate == null) return UsbEqReading(null, DataState.INVALID, frame.at, frame.receivedAt)
        val eq = usbEq(type, codec, rate)?.takeIf { it.codec != null || it.bitRateKbps != null }
        return UsbEqReading(eq, if (eq == null) DataState.UNAVAILABLE else frame.state, frame.at, frame.receivedAt)
    }


    public fun usbEq(type: Int, codec: Int, bitRate: Int): UsbEq? {
        if (type != 1) return null

        val name = when (codec) { 1 -> "AAC"; 2 -> "MP3"; 3 -> "WMA"; 5 -> "WAV"; else -> null }
        return UsbEq(name, bitRate.takeIf { it in 1..65534 && it != 65 })
    }


    public fun discStreamType(audioType: Int, decodeDevInfo: Int): Int? =
        if (decodeDevInfo == 2 && audioType in 0..255) audioType and 3 else null


    public enum class DiscMode { OFF, REPEAT_TRACK, REPEAT_FOLDER, RANDOM_FOLDER, RANDOM_ALL, SCAN_TRACK, SCAN_FOLDER }
    private val discModes = DiscMode.entries

    public enum class DiscTransport {
        OFF, SEARCHING, PLAYING, USER_PAUSE, FORWARD, BACKWARD, PROGRAM_PLAY, PROGRAM_UPDATE,
        STOPPED, LOADING, EJECTING, EJECTED, RELOADING, READING, RETRY_EJECT,
        INTERNAL_PAUSE, RESUMABLE_STOP, DATABASE_UPDATE, ERROR;


        internal val stableMusicPage: Boolean get() = when (this) {
            PLAYING, USER_PAUSE, FORWARD, BACKWARD, PROGRAM_PLAY, STOPPED, INTERNAL_PAUSE, RESUMABLE_STOP -> true
            else -> false
        }
    }


    public fun discTransport(drive: Int, status: Int): DiscTransport? {
        if (drive != 20 && drive != 27) return null
        return when (status) {
            0 -> DiscTransport.OFF
            2, 20, 34 -> DiscTransport.SEARCHING
            3 -> DiscTransport.PLAYING
            4 -> DiscTransport.USER_PAUSE
            5 -> DiscTransport.FORWARD
            6 -> DiscTransport.BACKWARD
            7 -> DiscTransport.PROGRAM_PLAY
            in 8..11 -> DiscTransport.PROGRAM_UPDATE
            12, 44 -> DiscTransport.STOPPED
            16 -> DiscTransport.LOADING
            17 -> DiscTransport.EJECTING
            18 -> DiscTransport.EJECTED
            19 -> DiscTransport.RELOADING
            21, 48 -> DiscTransport.READING
            28 -> if (drive == 20) DiscTransport.RETRY_EJECT else null
            29 -> DiscTransport.RETRY_EJECT
            31 -> if (drive == 20) DiscTransport.DATABASE_UPDATE else null
            36 -> DiscTransport.INTERNAL_PAUSE
            60 -> DiscTransport.RESUMABLE_STOP
            in 224..255 -> DiscTransport.ERROR
            else -> null
        }
    }


    public data class OpticalTransportReading(
        val drive: Int?, val transport: DiscTransport?, val state: DataState,
        val observedAtMillis: Long, val receivedAtElapsedMillis: Long?,

        val unsupportedDiscReported: Boolean = false
    ) {

        public val isNonPlayingReport: Boolean get() = state == DataState.OK && when (transport) {
            DiscTransport.OFF, DiscTransport.STOPPED, DiscTransport.LOADING, DiscTransport.EJECTING,
            DiscTransport.EJECTED, DiscTransport.RELOADING, DiscTransport.READING, DiscTransport.RETRY_EJECT,
            DiscTransport.RESUMABLE_STOP, DiscTransport.ERROR -> true
            else -> false
        }
    }


    private const val STATUS_CD_UNSUPPORTED_DISC = 244
    private const val CD_TRANSPORT_DRIVE = 20
    private val opticalTransportKeys = setOf("type", "status", "dispType")


    public fun latestOpticalTransport(readings: Iterable<Reading>): OpticalTransportReading? {
        val frame = audioFrame(readings, "vehicle.cpu.215.callback.10", markerKey = "status", keys = opticalTransportKeys)
            ?: return null
        val display = frame.code("dispType")
        if (display != null && display != 0) return null
        val drive = frame.code("type")?.takeIf { it == CD_TRANSPORT_DRIVE || it == 27 }
        val code = frame.code("status")
        val transport = if (display == 0 && drive != null && code != null) discTransport(drive, code) else null
        val state = if (frame.state.usable() && transport == null) DataState.INVALID else frame.state
        val unsupported = state == DataState.OK && display == 0 && drive == CD_TRANSPORT_DRIVE &&
            code == STATUS_CD_UNSUPPORTED_DISC
        return OpticalTransportReading(drive, transport, state, frame.at, frame.receivedAt, unsupported)
    }


    public data class DiscChannels(
        val frontLeft: Boolean, val frontRight: Boolean, val rearLeft: Boolean, val rearRight: Boolean,
        val center: Boolean?, val woofer: Boolean?
    )

    private fun ByteArray.discChannels(full: Boolean): DiscChannels {
        fun flag(mask: Int) = u(21) and mask != 0
        return DiscChannels(flag(32), flag(16), flag(8), flag(4),
            if (full) flag(128) else null, if (full) flag(64) else null)
    }


    public enum class AudioAttribute { UNKNOWN, DOLBY, MP3, LPCM_PCM, DTS, PACKED_PCM, WMA, CDDA, AAC }
    private val attributes = AudioAttribute.entries
    public fun audioAttribute(raw: Int): AudioAttribute? = attributes.getOrNull(raw)


    public enum class Id3Format(public val label: String) {
        ID3_V1_0("ID3v1.0"), ID3_V1_1("ID3v1.1"), ID3_V2_2("ID3v2.2"),
        ID3_V2_3("ID3v2.3"), ID3_V2_4("ID3v2.4")
    }


    public fun id3Format(raw: Int): Id3Format? = when (raw) {
        16 -> Id3Format.ID3_V1_0
        17 -> Id3Format.ID3_V1_1
        18 -> Id3Format.ID3_V2_2
        19 -> Id3Format.ID3_V2_3
        20 -> Id3Format.ID3_V2_4
        else -> null
    }

    public fun discSampleRateHz(raw: Int): Int? = when (raw) {
        1 -> 44100; 2 -> 48000; 3 -> 88200; 4 -> 96000; 5 -> 176400; 6 -> 192000
        else -> null
    }
    public fun discBitDepth(raw: Int): Int? = when (raw) {
        1 -> 16; 2 -> 20; 3 -> 24; else -> null
    }

    public data class DvdAudio(
        val mediaCode: Int, val streamNumberRaw: Int, val languageRaw: Int?, val attributeRaw: Int,
        val sampleRateRaw: Int, val bitDepthRaw: Int, val channels: DiscChannels
    ) {
        public val attribute: AudioAttribute? get() = audioAttribute(attributeRaw)
        public val sampleRateHz: Int? get() = discSampleRateHz(sampleRateRaw)
        public val bitDepth: Int? get() = discBitDepth(bitDepthRaw)
    }


    public fun dvdAudio(drive: Int, status: Int, displayType: Int, data: ByteArray): DvdAudio? = with(data) {
        if (drive != 27 || displayType != 0 || size !in 23..4096 ||
            discTransport(drive, status)?.stableMusicPage != true) return@with null
        val media = u(1) ushr 4
        if (media != 10 && media != 15) return@with null
        DvdAudio(media, u(11) ushr 4, if (media == 10) u(11) and 15 else null,
            u(13) ushr 4, u(13) and 15, u(14) ushr 4, discChannels(true))
    }

    public data class DiscAudio(
        val source: Int, val mediaCode: Int, val positionMs: Int?, val track: Int?, val trackCount: Int?,
        val folder: Int?, val folderCount: Int?, val trickPlay: Int?,
        val folderLevel: Int? = null, val channels: DiscChannels? = null, val alternateTrack: Int? = null
    ) {
        public val mode: DiscMode? get() = trickPlay?.let { discModes.getOrNull(it) }
    }


    private fun ByteArray.digits(offset: Int, hundreds: Boolean, filler: Int): Int? {
        val h = if (hundreds) u(offset - 1) and 15 else filler
        val t = u(offset) ushr 4
        val n = u(offset) and 15
        if (h >= filler && t >= filler && n >= filler) return null
        fun digit(value: Int) = if (value < filler) value else 0
        return digit(h) * 100 + digit(t) * 10 + digit(n)
    }

    public data class DiscFolder(
        val number: Int, val level: Int?, val parent: Int?, val firstTrack: Int?, val trackCount: Int?
    )


    public fun discFolder(drive: Int, status: Int, displayType: Int, data: ByteArray): DiscFolder? = with(data) {
        if (displayType != 11 || size !in 9..4096 || discTransport(drive, status)?.stableMusicPage != true)
            return@with null
        val number = digits(1, true, 15) ?: return@with null
        val parent = digits(4, true, 15)?.let { if (it == 255) 0 else it }
        DiscFolder(number, digits(2, false, 15), parent, digits(6, true, 15), digits(8, true, 15))
    }

    public data class CdPositionReading(
        val positionMs: Int?, val track: Int?, val trackCount: Int?, val mediaCode: Int?,
        val state: DataState, val observedAtMillis: Long, val transport: DiscTransport? = null,
        val mode: DiscMode? = null, val channels: DiscChannels? = null, val drive: Int? = null,
        val receivedAtElapsedMillis: Long? = null
    )

    private val cdPositionKeys = setOf("transport", "source", "drive", "mediaCode", "positionMs",
        "track", "trackCount", "mode") + listOf("channels.frontLeft", "channels.frontRight",
        "channels.rearLeft", "channels.rearRight")


    public fun latestCdPosition(readings: Iterable<Reading>): CdPositionReading? {
        val frame = audioFrame(readings, "vehicle.cpu.215.callback.10", "disc", "transport", cdPositionKeys)
            ?: return null
        fun empty(state: DataState = DataState.UNAVAILABLE) =
            CdPositionReading(null, null, null, null, state, frame.at, receivedAtElapsedMillis = frame.receivedAt)
        if (!frame.state.usable()) return empty(frame.state)
        val transport = when (frame.text("transport")) {
            DiscTransport.PLAYING.name -> DiscTransport.PLAYING
            DiscTransport.USER_PAUSE.name -> DiscTransport.USER_PAUSE
            else -> return empty()
        }
        val media = frame.code("mediaCode")
        if (frame.code("source") != 15 || (media != 3 && media != 5)) return empty()
        val count = frame.code("trackCount")?.takeIf { it in 1..99 } ?: return empty()
        val track = frame.code("track")?.takeIf { it in 1..count } ?: return empty()
        val drive = frame.code("drive")?.takeIf { it == 20 || it == 27 } ?: return empty()
        val position = frame.code("positionMs")?.takeIf { it >= 0 }


        if (transport == DiscTransport.PLAYING && position == null) return empty()
        val mode = discModes.firstOrNull { it.name == frame.text("mode") }
        return CdPositionReading(position, track, count, media, frame.state, frame.at, transport, mode,
            frame.discChannels(drive, full = false), drive, frame.receivedAt)
    }

    public data class DataDiscPositionReading(
        val drive: Int?, val positionMs: Int?, val track: Int?, val trackCount: Int?,
        val folder: Int?, val folderCount: Int?, val alternateTrack: Int?, val folderLevel: Int?,
        val mode: DiscMode?, val channels: DiscChannels?, val state: DataState, val observedAtMillis: Long,
        val receivedAtElapsedMillis: Long? = null, val transport: DiscTransport? = null
    )

    private val discChannelKeys = listOf("frontLeft", "frontRight", "rearLeft", "rearRight", "center", "woofer")
        .map { "channels.$it" }

    private fun AudioFrame.discChannels(drive: Int?, full: Boolean): DiscChannels? {
        if (drive != 27) return null
        val flags = discChannelKeys.take(if (full) 6 else 4).map { text(it)?.toBooleanStrictOrNull() }
        if (flags.any { it == null } || flags.none { it == true }) return null
        return DiscChannels(flags[0] == true, flags[1] == true, flags[2] == true, flags[3] == true,
            flags.getOrNull(4), flags.getOrNull(5))
    }

    private val dataDiscPositionKeys = setOf("drive", "transport", "source", "mediaCode", "positionMs",
        "track", "trackCount", "folder", "folderCount", "alternateTrack", "folderLevel", "mode") + discChannelKeys


    public fun latestDataDiscPosition(readings: Iterable<Reading>): DataDiscPositionReading? {
        val frame = audioFrame(readings, "vehicle.cpu.215.callback.10", "disc", "transport", dataDiscPositionKeys)
            ?: return null
        fun empty(state: DataState = DataState.UNAVAILABLE) =
            DataDiscPositionReading(null, null, null, null, null, null, null, null, null, null, state, frame.at, frame.receivedAt)
        if (frame.state != DataState.OK) return empty(frame.state)
        val drive = frame.code("drive")?.takeIf { it == 20 || it == 27 } ?: return empty()
        if (frame.code("source") != 16 || frame.code("mediaCode") != 6) return empty()

        val transport = when (frame.text("transport")) {
            DiscTransport.PLAYING.name -> DiscTransport.PLAYING
            DiscTransport.USER_PAUSE.name -> DiscTransport.USER_PAUSE
            else -> return empty()
        }
        val position = frame.code("positionMs")?.takeIf { it >= 0 }
        val track = frame.code("track")?.takeIf { it in 1..999 } ?: return empty()
        val trackCount = frame.code("trackCount")?.takeIf { it in 1..999 } ?: return empty()
        val folder = frame.code("folder")?.takeIf { it in 0..999 } ?: return empty()
        val folderCount = frame.code("folderCount")?.takeIf { it in 0..999 } ?: return empty()
        val alternate = frame.code("alternateTrack")?.takeIf { it in 1..999 }
        val depth = frame.code("folderLevel")?.takeIf { it in 0..28 }
        val mode = discModes.firstOrNull { it.name == frame.text("mode") }
        return DataDiscPositionReading(drive, position, track, trackCount, folder, folderCount, alternate, depth,
            mode, frame.discChannels(drive, full = true), frame.state, frame.at, frame.receivedAt, transport)
    }


    public fun discAudio(drive: Int, status: Int, displayType: Int, data: ByteArray): DiscAudio? = with(data) {
        if (displayType != 0 || size < 2 || discTransport(drive, status)?.stableMusicPage != true) return@with null
        val media = u(1) ushr 4
        val source = when (media) { 3, 4, 5, 13 -> 15; 6 -> 16; else -> return@with null }
        if (size < (if (source == 16) 24 else if (drive == 20) 23 else 22)) return@with null

        val hasHours = u(1) and 2 != 0
        val hours = if (hasHours) digits(2, false, 14) else 0
        val minutes = digits(3, !hasHours, 14)
        val seconds = digits(4, false, 14)
        val position = if (hours != null && minutes != null && seconds != null &&
            (!hasHours || minutes < 60) && seconds < 60) (hours * 3600 + minutes * 60 + seconds) * 1000 else null


        val cdFlag = drive == 20 && u(22) and 1 != 0
        val mode = when (u(20)) {
            0 -> if (cdFlag) 2 else 1
            16, 19 -> 0
            17 -> if (cdFlag) 3 else 4
            18 -> 6
            64 -> if (drive == 27) 2 else null
            65 -> if (drive == 27) 3 else null
            66 -> if (drive == 27) 5 else null
            else -> null
        }
        val filler = if (source == 15) 10 else 15

        val depth = if (source != 16 || u(23) == 255) null else {
            val hi = u(23) ushr 4
            val lo = u(23) and 15
            (if (hi < 15) hi else 0) + (if (lo < 15) lo else 0)
        }
        val channels = if (drive == 27) discChannels(source == 16) else null

        val track = digits(8, true, filler)?.takeIf { if (source == 15) it in 1..99 else it > 0 }

        val alternate = if (source == 16) digits(10, true, 15)?.takeIf { it in 1..999 } else null
        DiscAudio(source, media, position, track, digits(18, true, filler),
            if (source == 16) digits(6, true, 15) else null,
            if (source == 16) digits(16, true, 15) else null, mode, depth, channels, alternate)
    }

    public data class Frame(
        val bus: String, val receiveId: Int, val state: Int, val method: Int,
        val format: Int, val length: Int, val group: Int?, val data: ByteArray
    ) {
        override fun equals(other: Any?): Boolean = other is Frame &&
            bus == other.bus && receiveId == other.receiveId && state == other.state &&
            method == other.method && format == other.format && length == other.length &&
            group == other.group && data.contentEquals(other.data)

        override fun hashCode(): Int {
            var result = bus.hashCode()
            result = 31 * result + receiveId
            result = 31 * result + state
            result = 31 * result + method
            result = 31 * result + format
            result = 31 * result + length
            result = 31 * result + group.hashCode()
            return 31 * result + data.contentHashCode()
        }

        public val parser: String? get() = parserForReceiveId(receiveId)?.takeIf {
            (bus == "B-CAN" && receiveId > 8191) || (bus == "F-CAN" && receiveId <= 8191)
        }


        public fun fields(): Map<String, Int>? = parser?.let { decode(it, data, state) }
    }

    public val parsers: Set<String> get() = receiveFields.keys.toSet()
    public val coordinationNames: Set<String> get() = coordinationFields.keys.toSet()


    public fun decode(parser: String, data: ByteArray, receiveState: Int): Map<String, Int> {
        require(data.size == 8 && receiveState in 0..15)
        return parseReceive(parser, IntArray(8) { data.u(it) }, receiveState)
    }


    public fun coordination(field: String, data: ByteArray): Int {
        require(data.size == 8)
        val range = requireNotNull(coordinationFields[field]) { "Unknown coordination field" }
        var value = 0
        for (bit in range) value = (value shl 1) or ((data.u(bit / 8) ushr (7 - bit % 8)) and 1)
        return value
    }

    private fun ByteArray.u(i: Int) = this[i].toInt() and 255

    public fun bcan(payload: ByteArray): Frame = with(payload) {
        require(size >= 17) { "Truncated B-CAN record" }
        val id = ((u(5) and 31) shl 24) or (u(6) shl 16) or (u(7) shl 8) or u(8)
        Frame("B-CAN", id, u(1) ushr 4, u(1) and 15, u(5) ushr 7, u(4), null, copyOfRange(9, 17))
    }


    public fun fcan(payload: ByteArray): List<Frame> = with(payload) {
        require(size >= 2) { "Missing F-CAN header" }
        val count = u(1)
        require(count <= (size - 2) / 11) { "Truncated F-CAN record list" }
        List(count) { i ->
            val k = 2 + i * 11
            val id = ((u(k) and 31) shl 8) or u(k + 1)
            val meta = u(k + 2)
            Frame("F-CAN", id, meta ushr 6, (meta ushr 4) and 3, u(k) ushr 7,
                meta and 15, u(0), copyOfRange(k + 3, k + 11))
        }
    }

    internal const val ECO_ROW = "com.mitsubishielectric.ada.appservice.vehiclecoordination.data.VehicleCoordinationDataPer5minutes"


    internal fun ecoRow(bytes: ByteArray): Pair<Int, Int> = DataInputStream(ByteArrayInputStream(bytes)).use {
        require(it.readUnsignedShort() == (STREAM_MAGIC.toInt() and 0xffff) &&
            it.readUnsignedShort() == STREAM_VERSION.toInt())
        require(it.readUnsignedShort() == ((TC_OBJECT.toInt() shl 8) or TC_CLASSDESC.toInt()) &&
            it.readUTF() == ECO_ROW)
        require(it.readLong() == 6785828438775332698L && it.readUnsignedByte() == SC_SERIALIZABLE.toInt())
        require(it.readUnsignedShort() == 2)
        require(it.readUnsignedByte().toChar() == 'I' && it.readUTF() == "mEcoFuel")
        require(it.readUnsignedByte().toChar() == 'I' && it.readUTF() == "mEcoScore")
        require(it.readUnsignedShort() == ((TC_ENDBLOCKDATA.toInt() shl 8) or TC_NULL.toInt()) && it.available() == 8)
        it.readInt() to it.readInt()
    }
}
