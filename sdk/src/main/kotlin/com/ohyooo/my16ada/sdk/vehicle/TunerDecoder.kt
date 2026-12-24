
package com.ohyooo.my16ada.sdk.vehicle

import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.Reading
import java.nio.charset.Charset
import java.util.EnumSet


public object TunerDecoder {
    public sealed class Frame


    private fun Reading.receivedAt() = callbackReceipt?.receivedAtElapsedMillis?.takeIf { it > 0L }
    private fun Long?.receivedAfter(previous: Long?): Boolean = this != null && previous != null && this > previous


    public enum class RadioStatus(public val code: Int) {
        OFF(0), NORMAL(1), MANUAL_UP(2), MANUAL_DOWN(3), SEEK_UP(4), SEEK_DOWN(5),
        AUTO_SELECT(7), PRESET_SCAN(8), SCAN_STOP(9), SCAN_UP(10), SCAN_DOWN(11),
        PRESET_CHANNEL_UP(12), PRESET_CHANNEL_DOWN(13), PI_SEEK_UP(15), PI_SEEK_DOWN(16),
        PTY_SEEK_UP(17), PTY_SEEK_DOWN(18), PTY_SCAN_UP(19), PTY_SCAN_DOWN(20),
        PTY_SEEK_COMPLETE_EXIST(21), PTY_SEEK_COMPLETE_NON_EXIST(22), PTY_SELECT(23), PTY_SCAN_STOP(24),
        TP_SEEK_UP(25), TP_SEEK_DOWN(26), SEQUENTIAL_TUNE_UP(27), SEQUENTIAL_TUNE_DOWN(28),
        STATION_SEEK_UP(29), STATION_SEEK_DOWN(30), STATION_SCAN(31), STATION_LIST_UPDATING(32)
    }

    public enum class DabStatus(public val code: Int) {
        OFF(0), NORMAL(1), SERVICE_SEEK_UP(19), SERVICE_SEEK_DOWN(20), LIST_SCAN(21),
        ENSEMBLE_UP(33), ENSEMBLE_DOWN(34), ENSEMBLE_SEEK_UP(35), ENSEMBLE_SEEK_DOWN(36),
        ENSEMBLE_SCAN(37), ALL_SERVICE_SCAN(53), SERVICE_LIST_UPDATE(58),
        DAB_DAB_LINK_SEARCH(74), DAB_FM_LINK_SEARCH(75), NO_SIGNAL(224), NO_SERVICE(225)
    }

    private val radioStates = RadioStatus.entries
    private val dabStates = DabStatus.entries
    public fun radioStatus(raw: Int): RadioStatus? = radioStates.firstOrNull { it.code == raw }
    public fun dabStatus(raw: Int): DabStatus? = dabStates.firstOrNull { it.code == raw }


    public fun displayableFrequency(band: Int, frequencyKHz: Int): Boolean = when (band) {

        0 -> frequencyKHz >= 20_000 && frequencyKHz % 10 == 0 && frequencyKHz / 10 in 1..65534
        1 -> frequencyKHz in 1..2000
        11 -> frequencyKHz in 1..300
        else -> false
    }

    public data class StationReading(
        val source: Int?, val frequencyKhz: Int?, val name: String?, val memory: Int?,
        val state: DataState, val observedAtMillis: Long, val hdSubchannel: Int? = null,
        val status: RadioStatus? = null, val interruptSource: Int? = null, val piCode: Int? = null,
        val digitalMode: Int? = null, val stereoIndicator: Boolean? = null,
        val noInterruptIndicator: Boolean = false,

        val announcedHdPrograms: Set<HdProgram>? = null,
        val receivedAtElapsedMillis: Long? = null
    ) {

        public val digitalAudio: Boolean? get() = digitalMode?.takeIf { it in 0..3 }?.let { it and 2 != 0 }
        public val digitalData: Boolean? get() = digitalMode?.takeIf { it in 0..3 }?.let { it and 1 != 0 }


        public fun matches(band: Int, frequencyKHz: Int, multicast: Int): Boolean =
            state == DataState.OK && status == RadioStatus.NORMAL && noInterruptIndicator && interruptSource == null &&
                (band == 0 || band == 1 || band == 11) && band == source &&
                frequencyKHz > 0 && frequencyKHz == frequencyKhz && multicast in 0..8 && multicast == hdSubchannel
    }

    public data class VicsReading(
        val level: Int?, val signalRaw: Int?, val state: DataState, val observedAtMillis: Long,
        val signalSubRaw: Int? = null
    ) {
        public val mainDb: Float? get() = signalRaw?.let { amFmSignalDb(it) }
        public val subDb: Float? get() = signalSubRaw?.let { amFmSignalDb(it) }
    }


    public enum class Antenna(public val display: String) { MAIN("M"), SUB("S"), PHASE_DIVERSITY("M+S") }
    public fun antenna(raw: Int): Antenna? = when (raw) {
        0 -> Antenna.MAIN
        1 -> Antenna.SUB
        2 -> Antenna.PHASE_DIVERSITY
        else -> null
    }
    public fun antennaPower(raw: Int): Boolean? = when (raw) { 0 -> false; 1 -> true; else -> null }


    public data class AmFmReception(
        val signalRaw: Int?, val signalSubRaw: Int?, val antenna: Antenna?, val antennaPowered: Boolean?,
        val rdsBerRaw: Int?, val hdSnrRaw: Int?, val vicsLevel: Int?, val vicsState: DataState,
        val state: DataState, val observedAtMillis: Long, val receivedAtElapsedMillis: Long? = null
    ) {
        public val mainDb: Float? get() = signalRaw?.let { amFmSignalDb(it) }
        public val subDb: Float? get() = signalSubRaw?.let { amFmSignalDb(it) }
    }


    public data class DabReceiverReading(
        val intensitySigned: Int?, val audioBerRaw: Int?, val ensembleListCount: Int?,
        val ensembleServiceCount: Int?, val allEnsembleServiceCount: Int?,
        val state: DataState, val observedAtMillis: Long, val allZero: Boolean,
        val piCodeRaw: Int? = null, val receivedAtElapsedMillis: Long? = null
    )

    private const val RECEIVER = ".dabTunerReceiveInfoData."
    private val dabReceptionKeys = setOf("", RECEIVER + "ElectricIntencity", RECEIVER + "AudioBER",
        RECEIVER + "BackSearchSetting", RECEIVER + "AudioType", RECEIVER + "EnsembleListNumber",
        RECEIVER + "EnsembleListServiceNumber", RECEIVER + "AllEnsembleListServiceNumber", RECEIVER + "PiCode")

    private const val CURRENT = ".radioDisplayData.current."
    private val stationKeys = setOf("", ".radioDisplayData", "${CURRENT}source", "${CURRENT}frequencyKhz",
        "${CURRENT}name", "${CURRENT}memory", "${CURRENT}hdSubchannel", "${CURRENT}status", "${CURRENT}interruptSource", "${CURRENT}piCode",
        "${CURRENT}interruptRequestRaw", "${CURRENT}digitalMode", "${CURRENT}flag.INDICATOR", "${CURRENT}flag.BALL_GAME",
        "${CURRENT}flag.MPS", "${CURRENT}flag.LIST_UPDATE", "${CURRENT}spsMask")
    private val receptionKeys = setOf("", ".vicsLevel", ".signalIntencity", ".signalIntencitySub",
        ".antType", ".antPower", ".rdsBer", ".snr")


    private fun latest(readings: Iterable<Reading>, av: String, nav: String?, keys: Set<String>): Map<String, Reading> {
        val selected = AudioCallbackRows()
        for (r in readings) {
            val prefix = when {
                r.id.startsWith(av) -> av
                nav != null && r.id.startsWith(nav) -> nav
                else -> continue
            }
            if (r.id.length > prefix.length && r.id[prefix.length] != '.') continue
            val key = r.id.substring(prefix.length)
            if (key !in keys) continue
            selected.accept(prefix, key, r)
        }
        return selected.rows
    }


    public fun latestStation(readings: Iterable<Reading>): StationReading? {
        val rows = latest(readings, "vehicle.cpu.215.callback.5", "vehicle.cpu.237.callback.2", stationKeys)
        val first = rows.values.firstOrNull() ?: return null
        val time = first.observedAtMillis
        val arrival = first.receivedAt()
        val error = rows[""] ?: rows[".radioDisplayData"]
        val marker = error ?: rows["${CURRENT}frequencyKhz"]
        val state = marker?.state ?: DataState.INVALID
        fun text(field: String) = rows[CURRENT + field]?.takeIf { it.state == state && it.source == marker?.source }?.value
        val khz = text("frequencyKhz")?.toIntOrNull()?.takeIf { it > 0 }
        val band = text("source")?.toIntOrNull()
        if (error != null || khz == null || band == null || !state.usable())
            return StationReading(null, null, null, null, if (state.usable()) DataState.INVALID else state, time,
                receivedAtElapsedMillis = arrival)
        val rawStatus = text("status")
        val status = radioStates.firstOrNull { it.name == rawStatus }
        val interrupt = text("interruptSource")?.toIntOrNull()
        val interruptRow = rows[CURRENT + "interruptSource"]
        val subchannel = text("hdSubchannel")?.toIntOrNull()?.takeIf { it in 0..8 }

        val pi = text("piCode")?.toIntOrNull()?.takeIf { band == 0 && status == RadioStatus.NORMAL && it in 1..65534 }

        val noInterrupt = text("interruptRequestRaw") == "0" && interruptRow?.let {
            it.state == DataState.UNAVAILABLE && it.value == null && it.source == marker?.source
        } == true
        val live = state == DataState.OK && status == RadioStatus.NORMAL && subchannel != null && noInterrupt
        val digital = if (live && (band == 0 || band == 1))
            text("digitalMode")?.toIntOrNull()?.takeIf { it in 0..3 } else null
        val stereo = if (live && band == 0) text("flag.INDICATOR")?.toBooleanStrictOrNull() else null

        val announced = if (live && band == 0 && digital != null && khz > 65535 && khz % 10 == 0 &&
            khz / 10 < 65535 && text("flag.LIST_UPDATE") == "false" &&
            (digital == 3 || text("flag.BALL_GAME") == "true")) {
            val mps = text("flag.MPS")?.toBooleanStrictOrNull()
            val sps = text("spsMask")?.toIntOrNull()?.takeIf { it in 0..127 }
            if (mps != null && sps != null) announcedPrograms(mps, sps) else null
        } else null
        return StationReading(band, khz, text("name"), text("memory")?.toIntOrNull(), state, time,
            subchannel, status, interrupt, pi, digital, stereo, noInterrupt, announced, arrival)
    }


    public fun latestAmFmReception(readings: Iterable<Reading>): AmFmReception? {
        val rows = latest(readings, "vehicle.cpu.215.callback.6", "vehicle.cpu.237.callback.3", receptionKeys)
        val marker = rows[""] ?: rows[".signalIntencity"]?.takeIf { it.state.usable() }
            ?: rows.values.firstOrNull { it.state.usable() } ?: rows.values.firstOrNull() ?: return null
        val state = if ("" in rows && marker.state.usable()) DataState.INVALID else marker.state
        fun raw(key: String) = rows[key]?.takeIf { state.usable() && it.state == state && it.source == marker.source }
            ?.value?.toIntOrNull()
        val level = raw(".vicsLevel")?.takeIf { it in 0..9 }
        val vics = rows[".vicsLevel"]
        val vicsState = when {
            !state.usable() || level != null -> state
            vics != null && vics.source == marker.source && !vics.state.usable() -> vics.state
            else -> DataState.INVALID
        }
        return AmFmReception(raw(".signalIntencity"), raw(".signalIntencitySub"),
            raw(".antType")?.let { antenna(it) }, raw(".antPower")?.let { antennaPower(it) },
            raw(".rdsBer"), raw(".snr"), level, vicsState, state, marker.observedAtMillis, marker.receivedAt())
    }


    public fun latestDabReception(readings: Iterable<Reading>): DabReceiverReading? {
        val rows = latest(readings, "vehicle.cpu.215.callback.32", null, dabReceptionKeys)
        val first = rows[""] ?: rows.values.firstOrNull() ?: return null
        fun empty(state: DataState, zero: Boolean = false) =
            DabReceiverReading(null, null, null, null, null, state, first.observedAtMillis, zero,
                receivedAtElapsedMillis = first.receivedAt())
        if (!first.state.usable()) return empty(first.state)
        if ("" in rows || rows.size != dabReceptionKeys.size - 1 ||
            rows.values.any { it.state != first.state || it.value?.toIntOrNull() == null })
            return empty(DataState.INVALID)


        if (rows.values.all { it.value == "0" }) return empty(DataState.CACHED, true)
        fun raw(key: String) = rows[RECEIVER + key]?.value?.toIntOrNull()
        fun count(key: String) = raw(key)?.takeIf { it >= 0 }
        return DabReceiverReading(raw("ElectricIntencity")?.let { dabIntensity(it) }, raw("AudioBER"),
            count("EnsembleListNumber"), count("EnsembleListServiceNumber"), count("AllEnsembleListServiceNumber"),
            first.state, first.observedAtMillis, false, raw("PiCode")?.takeIf { it in 0..65535 }, first.receivedAt())
    }


    public fun latestVicsLevel(readings: Iterable<Reading>): VicsReading? {
        val frame = latestAmFmReception(readings) ?: return null
        return VicsReading(frame.vicsLevel, frame.signalRaw, frame.vicsState, frame.observedAtMillis, frame.signalSubRaw)
    }


    public data class SxmReplayReading(
        val bufferDurationSeconds: Int?, val offsetSeconds: Int?, val bufferLimitSeconds: Int?,
        val trackDurationRaw: Int?, val trackOffsetRaw: Int?, val trackBufferRaw: Int?, val bufferTypeRaw: Int?,
        val state: DataState, val observedAtMillis: Long, val receivedAtElapsedMillis: Long?
    )

    private val sxmReplayKeys = setOf("", ".0", ".1", ".2", ".3", ".4", ".5", ".6")


    public fun latestSxmReplay(readings: Iterable<Reading>): SxmReplayReading? {
        val rows = latest(readings, "hu.av.137.event.4", null, sxmReplayKeys)
        val marker = rows[""] ?: rows.values.firstOrNull() ?: return null
        val arrival = marker.receivedAt()
        fun empty(state: DataState) =
            SxmReplayReading(null, null, null, null, null, null, null, state, marker.observedAtMillis, arrival)
        if (!marker.state.usable()) return empty(marker.state)
        if ("" in rows || rows.size != 7 || rows.values.any { it.state != marker.state })
            return empty(DataState.INVALID)
        val values = IntArray(7)
        for (i in values.indices) values[i] = rows[".$i"]?.value?.toIntOrNull() ?: return empty(DataState.INVALID)
        if (values.all { it == 0 }) return empty(DataState.UNAVAILABLE)


        return SxmReplayReading(values[0].takeIf { it >= 0 }, values[1].takeIf { it in -Int.MAX_VALUE..0 },
            values[5].takeIf { it > 0 }, values[2], values[3], values[4], values[6],
            marker.state, marker.observedAtMillis, arrival)
    }

    public enum class SxmBufferAlert { ALMOST_FULL, FULL }

    public data class SxmBufferAlertReading(
        val alert: SxmBufferAlert?, val raw: Int?, val state: DataState,
        val observedAtMillis: Long, val receivedAtElapsedMillis: Long?
    )

    private val sxmAlertKeys = setOf("", ".0")


    public fun latestSxmBufferAlert(readings: Iterable<Reading>): SxmBufferAlertReading? {
        val rows = latest(readings, "hu.av.137.event.3", null, sxmAlertKeys)
        val marker = rows[""] ?: rows[".0"] ?: return null
        val raw = rows[".0"]?.value?.toIntOrNull()?.takeIf { "" !in rows && marker.state.usable() }
        val state = if (marker.state.usable() && (raw == null || raw !in 1..3)) DataState.INVALID else marker.state

        val alert = if (state == DataState.OK) when (raw) {
            1 -> SxmBufferAlert.ALMOST_FULL
            2 -> SxmBufferAlert.FULL
            else -> null
        } else null
        return SxmBufferAlertReading(alert, raw, state, marker.observedAtMillis, marker.receivedAt())
    }

    public enum class TextKind { RDS_PS, RDS_A, RDS_B, HD_STATION, HD_TITLE, HD_ARTIST, HD_ALBUM, HD_GENRE }


    private val textKinds = TextKind.entries
    public fun textKind(raw: Int): TextKind? = textKinds.getOrNull(raw)

    public data class RadioTextReading(
        val kind: TextKind?, val frequencyRaw: Int?, val text: String?, val state: DataState,
        val observedAtMillis: Long, val receivedAtElapsedMillis: Long? = null
    ) {

        public fun textForFm(station: StationReading?, frequencyKHz: Int, multicast: Int): String? {
            if (station == null || !station.matches(0, frequencyKHz, multicast) || multicast != 0 ||
                state != DataState.OK || !receivedAtElapsedMillis.receivedAfter(station.receivedAtElapsedMillis) ||
                (kind != TextKind.RDS_A && kind != TextKind.RDS_B)) return null
            val raw = frequencyRaw ?: return null
            return text?.takeIf { raw in 1..65535 && raw * 10 == frequencyKHz }
        }
    }

    public data class RadioPsReading(
        val frequencyRaw: Int?, val name: String?, val state: DataState, val observedAtMillis: Long,
        val receivedAtElapsedMillis: Long? = null
    ) {

        public fun nameForFm(frequencyKHz: Int): String? {
            val raw = frequencyRaw ?: return null
            return name?.takeIf { state == DataState.OK && raw in 1..65535 && raw * 10 == frequencyKHz }
        }
    }

    public data class DabNameReading(
        val channelId: Int?, val frequencyKhz: Int?, val ensembleId: Int?, val serviceId: Int?,
        val componentId: Int?, val name: String?, val state: DataState, val observedAtMillis: Long,
        val receivedAtElapsedMillis: Long? = null
    )


    public data class DabTextReading(
        val channelId: Int?, val frequencyKhz: Int?, val ensembleId: Int?, val serviceId: Int?,
        val componentId: Int?, val text: String?, val state: DataState, val observedAtMillis: Long,
        val receivedAtElapsedMillis: Long? = null
    )

    public data class DabCurrentReading(
        val status: DabStatus?, val channelId: Int?, val frequencyKhz: Int?, val ensembleId: Int?,
        val serviceId: Int?, val componentId: Int?, val state: DataState, val observedAtMillis: Long,
        val bandRaw: Int? = null, val presetNumber: Int? = null, val ptyGroup: Int? = null,
        val dabLinkActive: Boolean? = null, val fmLinkIndicator: Boolean? = null,
        val tpInterruptIndicator: Boolean? = null, val announcementIndicatorsClear: Boolean = false,
        val receivedAtElapsedMillis: Long? = null
    ) {

        public val linkIndicatorsClear: Boolean get() = state == DataState.OK && status == DabStatus.NORMAL &&
            dabLinkActive == false && fmLinkIndicator == false


        public val textIndicatorsClear: Boolean get() = linkIndicatorsClear && announcementIndicatorsClear


        private fun matches(channel: Int?, khz: Int?, ensemble: Int?, service: Int?, component: Int?): Boolean =
            channelId == channel && frequencyKhz == khz && ensembleId == ensemble &&
                serviceId == service && componentId == component


        public fun matchesService(channelId: Int, frequencyKHz: Int, ensembleId: Int, serviceId: Int, componentId: Int): Boolean =
            status == DabStatus.NORMAL && state == DataState.OK && dabFrequencyKHz(channelId) == frequencyKHz &&

                ensembleId in 1..65534 && serviceId in 1..65534 && componentId in 0..254 &&
                matches(channelId, frequencyKHz, ensembleId, serviceId, componentId)


        public fun nameFor(label: DabNameReading?, channelId: Int, frequencyKHz: Int, ensembleId: Int,
                    serviceId: Int, componentId: Int): String? {
            if (label == null || !textIndicatorsClear || label.state != DataState.OK ||
                !label.receivedAtElapsedMillis.receivedAfter(receivedAtElapsedMillis) ||
                !matchesService(channelId, frequencyKHz, ensembleId, serviceId, componentId) ||
                !matches(label.channelId, label.frequencyKhz, label.ensembleId, label.serviceId, label.componentId))
                return null
            return label.name?.takeIf { it.isNotBlank() }
        }


        public fun textFor(page: DabTextReading?, channelId: Int, frequencyKHz: Int, ensembleId: Int,
                    serviceId: Int, componentId: Int): String? {
            if (page == null || !textIndicatorsClear || page.state != DataState.OK ||
                !page.receivedAtElapsedMillis.receivedAfter(receivedAtElapsedMillis) ||
                !matchesService(channelId, frequencyKHz, ensembleId, serviceId, componentId) ||
                !matches(page.channelId, page.frequencyKhz, page.ensembleId, page.serviceId, page.componentId))
                return null
            return page.text?.takeIf { it.isNotBlank() }
        }
    }


    public data class RadioFeaturesReading(
        val features: Features?, val state: DataState, val observedAtMillis: Long,
        val receivedAtElapsedMillis: Long? = null
    )

    private const val RADIO_FEATURES = ".radioDisplayData.features."
    private val radioFeatureKeys = setOf("", "${RADIO_FEATURES}fmPresetMax", "${RADIO_FEATURES}amPresetMax",
        "${RADIO_FEATURES}lwPresetMax", "${RADIO_FEATURES}hdEnabled", "${RADIO_FEATURES}radioTextEnabled",
        "${RADIO_FEATURES}afEnabled")


    public fun latestRadioFeatures(readings: Iterable<Reading>): RadioFeaturesReading? {
        val rows = latest(readings, "vehicle.cpu.215.callback.5", "vehicle.cpu.237.callback.2", radioFeatureKeys)
        val marker = rows[""] ?: rows.values.firstOrNull() ?: return null
        fun read(key: String) = rows[RADIO_FEATURES + key]
            ?.takeIf { it.state == marker.state && it.source == marker.source }?.value
        fun capacity(key: String) = read(key)?.toIntOrNull()?.takeIf { it in 0..15 }
        fun flag(key: String): Boolean? = when (read(key)) { "true" -> true; "false" -> false; else -> null }
        val fm = capacity("fmPresetMax")
        val am = capacity("amPresetMax")
        val lw = capacity("lwPresetMax")
        val hd = flag("hdEnabled")
        val text = flag("radioTextEnabled")
        val af = flag("afEnabled")
        val features = if ("" !in rows && marker.state.usable() && fm != null && am != null && lw != null &&
            hd != null && text != null && af != null) Features(fm, am, lw, hd, text, af) else null
        val state = if (features == null && marker.state.usable()) DataState.INVALID else marker.state
        return RadioFeaturesReading(features, state, marker.observedAtMillis, marker.receivedAt())
    }


    public data class DabFeaturesReading(
        val features: DigitalFeatures?, val state: DataState, val observedAtMillis: Long,
        val receivedAtElapsedMillis: Long? = null
    )

    private const val DAB_FEATURES = ".dab.features."
    private val dabFeatureKeys = setOf("", "${DAB_FEATURES}bandChange", "${DAB_FEATURES}trafficAnnouncement")


    public fun latestDabFeatures(readings: Iterable<Reading>): DabFeaturesReading? {
        val rows = latest(readings, "vehicle.cpu.215.callback.12", null, dabFeatureKeys)
        val marker = rows[""] ?: rows.values.firstOrNull() ?: return null
        fun flag(key: String): Boolean? = when (rows[DAB_FEATURES + key]
            ?.takeIf { it.state == marker.state && it.source == marker.source }?.value) {
            "true" -> true
            "false" -> false
            else -> null
        }
        val bandChange = flag("bandChange")
        val trafficAnnouncement = flag("trafficAnnouncement")
        val features = if ("" !in rows && marker.state.usable() && bandChange != null && trafficAnnouncement != null)
            DigitalFeatures(bandChange, trafficAnnouncement) else null
        val state = if (features == null && marker.state.usable()) DataState.INVALID else marker.state
        return DabFeaturesReading(features, state, marker.observedAtMillis, marker.receivedAt())
    }

    private const val DAB_CURRENT_PREFIX = "vehicle.cpu.215.callback.12"
    private const val DIGITAL = ".dab.current."
    private val digitalKeys = setOf("", "${DIGITAL}status", "${DIGITAL}source", "${DIGITAL}bandRaw", "${DIGITAL}channelId",
        "${DIGITAL}interruptSource", "${DIGITAL}frequencyKhz", "${DIGITAL}ensembleId", "${DIGITAL}serviceId",
        "${DIGITAL}componentId", "${DIGITAL}memory", "${DIGITAL}ptyGroup",
        "${DIGITAL}flag.DAB_LINK_ACTIVE", "${DIGITAL}flag.FM_LINK_ACTIVE", "${DIGITAL}flag.ALARM_INTERRUPT",
        "${DIGITAL}flag.TA_INTERRUPT", "${DIGITAL}flag.TP_INTERRUPT")


    public val dabCurrentReadingIds: Set<String> = java.util.Collections.unmodifiableSet(
        digitalKeys.mapTo(HashSet()) { DAB_CURRENT_PREFIX + it },
    )


    public fun latestDabCurrent(readings: Iterable<Reading>): DabCurrentReading? {
        val rows = latest(readings, DAB_CURRENT_PREFIX, null, digitalKeys)
        val first = rows.values.firstOrNull() ?: return null
        val at = first.observedAtMillis
        val arrival = first.receivedAt()
        val marker = rows[""] ?: rows["${DIGITAL}status"]
        val state = marker?.state ?: DataState.INVALID
        val status = dabStates.firstOrNull { it.name == marker?.value }
        fun field(key: String) = rows[DIGITAL + key]?.takeIf { it.state == state && it.source == marker?.source }?.value
        fun read(key: String) = field(key)?.toIntOrNull()
        val channel = read("channelId")
        val khz = read("frequencyKhz")
        val ensemble = read("ensembleId")
        val service = read("serviceId")
        val component = read("componentId")
        if ("" in rows || !state.usable() || status != DabStatus.NORMAL || read("source") != 14 ||
            read("interruptSource") != null ||
            channel == null || khz == null || khz != dabFrequencyKHz(channel) ||
            ensemble == null || ensemble !in 0..65535 || service == null || service !in 0..65535 ||
            component == null || component !in 0..255)
            return DabCurrentReading(status, null, null, null, null, null,
                if (state.usable()) DataState.UNAVAILABLE else state, at, receivedAtElapsedMillis = arrival)
        val dabLink = field("flag.DAB_LINK_ACTIVE")?.toBooleanStrictOrNull()
        val fmLink = field("flag.FM_LINK_ACTIVE")?.toBooleanStrictOrNull()

        val tp = field("flag.TP_INTERRUPT")?.toBooleanStrictOrNull()
        val announcementsClear = state == DataState.OK && tp == false &&
            field("flag.ALARM_INTERRUPT") == "false" && field("flag.TA_INTERRUPT") == "false"

        val pty = if (announcementsClear && dabLink == false && fmLink == false &&
            ensemble in 1..65534 && service in 1..65534 && component in 0..254)
            read("ptyGroup")?.takeIf { it in 0..29 } else null
        return DabCurrentReading(status, channel, khz, ensemble, service, component, state, at,
            read("bandRaw")?.takeIf { dabSource(it) == 14 }, read("memory")?.takeIf { it in 1..12 },
            pty, dabLink, fmLink, tp, announcementsClear, arrival)
    }

    private const val RADIO_TEXT = ".radioCharacterData."
    private const val DAB_TEXT = ".dabCharacterData."
    private val radioTextKeys = setOf("", ".radioCharacterData", "${RADIO_TEXT}Character",
        "${RADIO_TEXT}frequencyRaw", "${RADIO_TEXT}text")
    private val dabKeys = setOf("", ".dabCharacterData", "${DAB_TEXT}Type", "${DAB_TEXT}ChId",
        "${DAB_TEXT}EnsembleId", "${DAB_TEXT}ServiceId", "${DAB_TEXT}ServiceComponentId",
        "${DAB_TEXT}service.shortName", "${DAB_TEXT}service.name", "${DAB_TEXT}dynamicText")


    public fun latestRadioText(readings: Iterable<Reading>): RadioTextReading? {
        val rows = latest(readings, "vehicle.cpu.215.callback.7", null, radioTextKeys)
        val first = rows.values.firstOrNull() ?: return null
        val at = first.observedAtMillis
        val arrival = first.receivedAt()
        val error = rows[""] ?: rows[".radioCharacterData"]
        val type = rows["${RADIO_TEXT}Character"]
        val state = error?.state ?: type?.state ?: DataState.INVALID
        val kind = type?.value?.toIntOrNull()?.let { textKind(it) }
        fun read(key: String) = rows[RADIO_TEXT + key]?.takeIf { it.state == state && it.source == type?.source }?.value
        val raw = read("frequencyRaw")?.toIntOrNull()?.takeIf { it in 1..65535 }
        val text = read("text")?.takeIf { it.isNotBlank() }
        if (error != null || kind == null || !state.usable() || raw == null || text == null)
            return RadioTextReading(if (error == null) kind else null, null, null,
                if (state.usable()) DataState.UNAVAILABLE else state, at, arrival)
        return RadioTextReading(kind, raw, text, state, at, arrival)
    }


    public fun latestRadioPs(readings: Iterable<Reading>): RadioPsReading? {
        val row = latestRadioText(readings) ?: return null
        if (row.kind != null && row.kind != TextKind.RDS_PS) return null
        return RadioPsReading(row.frequencyRaw, row.text, row.state, row.observedAtMillis, row.receivedAtElapsedMillis)
    }


    public fun latestDabName(readings: Iterable<Reading>): DabNameReading? {
        val row = dabPage(readings, dynamic = false) ?: return null
        return DabNameReading(row.channelId, row.frequencyKhz, row.ensembleId, row.serviceId,
            row.componentId, row.text, row.state, row.observedAtMillis, row.receivedAtElapsedMillis)
    }

    public fun latestDabDynamicText(readings: Iterable<Reading>): DabTextReading? =
        dabPage(readings, dynamic = true)

    private fun dabPage(readings: Iterable<Reading>, dynamic: Boolean): DabTextReading? {
        val rows = latest(readings, "vehicle.cpu.215.callback.14", null, dabKeys)
        val first = rows.values.firstOrNull() ?: return null
        val at = first.observedAtMillis
        val arrival = first.receivedAt()
        val error = rows[""] ?: rows[".dabCharacterData"]
        val type = rows["${DAB_TEXT}Type"]
        val state = error?.state ?: type?.state ?: DataState.INVALID
        val kind = type?.value?.toIntOrNull()
        if (error == null && (kind == 0 || kind == 1) && (kind == 1) != dynamic) return null
        fun read(key: String) = rows[DAB_TEXT + key]?.takeIf { it.state == state && it.source == type?.source }?.value
        val channel = read("ChId")?.toIntOrNull()
        val khz = channel?.let { dabFrequencyKHz(it) }
        val ensemble = read("EnsembleId")?.toIntOrNull()?.takeIf { it in 0..65535 }
        val service = read("ServiceId")?.toIntOrNull()?.takeIf { it in 0..65535 }
        val component = read("ServiceComponentId")?.toIntOrNull()?.takeIf { it in 0..255 }
        val text = if (dynamic) read("dynamicText") else read("service.shortName") ?: read("service.name")
        if (error != null || (kind != 0 && kind != 1) || !state.usable() || khz == null ||
            ensemble == null || service == null || component == null || text.isNullOrBlank())
            return DabTextReading(null, null, null, null, null, null,
                if (state.usable()) DataState.UNAVAILABLE else state, at, arrival)
        return DabTextReading(channel, khz, ensemble, service, component, text, state, at, arrival)
    }

    private fun DataState.usable() = this == DataState.OK || this == DataState.CACHED

    public data class Station(
        val memory: Int, val frequencyRaw: Int, val frequencyKhz: Int?, val name: String?,
        val hdSubchannel: Int, val callSignType: Int? = null, val callSign: String? = null
    )


    public enum class Blend { ANALOG, DIGITAL, AUTO }
    public fun blend(raw: Int): Blend? = when (raw) {
        0 -> Blend.ANALOG
        1 -> Blend.DIGITAL
        2 -> Blend.AUTO
        else -> null
    }


    public enum class HdProgram { NO_SIGNAL, MPS, SPS1, SPS2, SPS3, SPS4, SPS5, SPS6, SPS7 }
    private val programs = HdProgram.entries
    public fun hdProgram(code: Int): HdProgram? = programs.getOrNull(code)

    private fun announcedPrograms(mps: Boolean, spsMask: Int): Set<HdProgram> {
        val available = EnumSet.noneOf(HdProgram::class.java)
        if (mps) available.add(HdProgram.MPS)
        for (i in 0..6) if (spsMask and (1 shl (6 - i)) != 0) available.add(programs[i + 2])
        return available
    }

    public enum class RadioFlag {
        INDICATOR, TA, TP, TA_INTERRUPT, NEWS_SET, NEWS_INTERRUPT, ALARM_INTERRUPT, AF, REGIONAL,
        HD_FM, HD_AM, RDS, BALL_GAME, ARTIST_UPDATE, LIST_UPDATE, MPS, VICS_UPDATE
    }

    public data class Current(
        val bandRaw: Int, val source: Int?, val station: Station, val flags: Set<RadioFlag>,
        val ptyGroup: Int, val digitalMode: Int, val blendMode: Int, val spsMask: Int,
        val piCode: Int?, val diagnosticMode: Int?, val interruptRequestRaw: Int? = null
    ) : Frame() {

        public val hdEnabledIndicator: Boolean? get() = when (source) {
            0 -> RadioFlag.HD_FM in flags
            1 -> RadioFlag.HD_AM in flags
            else -> null
        }


        public val announcedPrograms: Set<HdProgram> get() = announcedPrograms(RadioFlag.MPS in flags, spsMask)

        public val digitalData: Boolean? get() = digitalMode.takeIf { it in 0..3 }?.let { it and 1 != 0 }
        public val digitalAudio: Boolean? get() = digitalMode.takeIf { it in 0..3 }?.let { it and 2 != 0 }
        public val blend: Blend? get() = blend(blendMode)
        public val digitalBlend: Boolean? get() = when (blend) {
            Blend.ANALOG -> false
            Blend.DIGITAL -> true
            else -> null
        }

        public val interruptSource: Int? get() = when {
            RadioFlag.ALARM_INTERRUPT in flags -> 23
            RadioFlag.TA_INTERRUPT in flags -> 22
            RadioFlag.NEWS_INTERRUPT in flags -> 24
            else -> null
        }
    }

    public data class Presets(val bandRaw: Int, val source: Int?, val page: Int, val stations: List<Station>) : Frame()
    public data class Features(
        val fmPresets: Int, val amPresets: Int, val lwPresets: Int,
        val hdEnabled: Boolean, val radioTextEnabled: Boolean, val afEnabled: Boolean
    ) : Frame()


    public enum class DabRange { BAND_III, L_BAND, BOTH }
    public fun dabRange(raw: Int): DabRange? = when (raw) {
        0 -> DabRange.BAND_III
        1 -> DabRange.L_BAND
        2 -> DabRange.BOTH
        else -> null
    }

    public enum class DabFlag {
        TA_SET, DAB_LINK_SET, DAB_LINK_ACTIVE, FM_LINK_SET, FM_LINK_ACTIVE,
        ENSEMBLE_UPDATE, SERVICE_UPDATE, ALARM_INTERRUPT, TA_INTERRUPT, TP_INTERRUPT
    }

    public data class Digital(
        val bandRaw: Int, val source: Int?, val memory: Int, val channelId: Int,
        val frequencyTableValue: Int?, val ensembleId: Int, val serviceId: Int,
        val componentId: Int, val ptyGroup: Int, val signalLevel: Int, val range: Int,
        val flags: Set<DabFlag>
    ) : Frame() {
        public val interruptSource: Int? get() = when {
            DabFlag.ALARM_INTERRUPT in flags -> 84
            DabFlag.TA_INTERRUPT in flags -> 83
            else -> null
        }

        public val rangeSetting: DabRange? get() = if (source == 14 && (bandRaw != 0 ||
            dabFrequencyKHz(channelId) != null)) dabRange(range) else null

        public val signalDb: Int? get() = signalLevel.takeIf { it in 0..254 }
    }

    public data class DigitalFeatures(val bandChange: Boolean, val trafficAnnouncement: Boolean) : Frame()

    public data class StationEntry(
        val frequencyRaw: Int, val memory: Int, val ptyGroup: Int, val piCode: Int, val name: String?,
        val tp: Boolean, val hd: Boolean, val hdPsStatus: Int, val mainPty: Int, val subPty: List<Int>,
        val hdShortNameCode: Int, val hdShortName: String?
    )
    public data class DabLabel(val code: Int, val name: String?, val shortMask: Int, val shortName: String?)
    public data class DabText(val ensemble: DabLabel?, val service: DabLabel?, val dynamicText: String?)
    public data class DabPreset(
        val memory: Int, val ensembleIdRaw: Int, val serviceIdRaw: Int, val componentId: Int, val label: DabLabel
    ) {

        public val avEnsembleId: Int get() = (ensembleIdRaw and 0xff00) + ensembleIdRaw.toByte().toInt()
        public val avServiceId: Int get() = (serviceIdRaw and 0xff00) + serviceIdRaw.toByte().toInt()
    }
    public data class DigitalPresets(
        val bandRaw: Int, val source: Int?, val page: Int, val stations: List<DabPreset>
    ) : Frame()
    public data class DabEntry(
        val number: Int, val channelId: Int, val ensembleId: Int, val label: DabLabel,
        val serviceId: Int? = null, val componentId: Int? = null, val memory: Int? = null,
        val ptyGroup: Int? = null, val tp: Boolean? = null
    )
    public enum class ArtworkKind { STATION_LOGO, PRIMARY_IMAGE }
    public enum class XhdrNotice { LOGO_REFERENCE, PRIMARY_REFERENCE, CLEAR_PRIMARY }
    private const val PRIMARY_HASH = -1102351050
    private const val LOGO_HASH = -641260234

    public data class ArtworkPage(
        val page: Int, val total: Int, val bandRaw: Int, val source: Int?, val frequencyRaw: Int,
        val frequencyKhz: Int?, val subchannel: Int, val dataType: Int, val lotId: Int, val payloadBytes: Int
    ) {
        public val kind: ArtworkKind? get() = when (dataType) {
            0 -> ArtworkKind.STATION_LOGO
            1 -> ArtworkKind.PRIMARY_IMAGE
            else -> null
        }
    }

    public data class Xhdr(val mimeHash: Int, val parameterId: Int, val data: Int, val artworkReference: Boolean) {

        public val notice: XhdrNotice? get() = when (mimeHash) {
            0 -> XhdrNotice.CLEAR_PRIMARY
            PRIMARY_HASH, LOGO_HASH -> when (parameterId) {
                0 -> if (mimeHash == PRIMARY_HASH) XhdrNotice.PRIMARY_REFERENCE else XhdrNotice.LOGO_REFERENCE
                1, 2 -> XhdrNotice.CLEAR_PRIMARY
                else -> null
            }
            else -> null
        }
    }



    public fun radio(displayType: Int, data: ByteArray): Frame? = with(data) {
        when (displayType) {
            0 -> {
                if (size < 25) return@with null
                val band = source(u(1))
                val raw = be16(2)
                val station = Station(u(0) and 15, raw, khz(band, raw, false), rds(13), u(4) ushr 4)
                val flags = EnumSet.noneOf(RadioFlag::class.java)
                if (bit(5, 4)) flags.add(RadioFlag.INDICATOR)
                if (bit(21, 5)) flags.add(RadioFlag.TA)
                if (bit(6, 1)) flags.add(RadioFlag.TP)

                val interruptRaw = u(4) and 15
                when (interruptRaw) {
                    1 -> flags.add(RadioFlag.NEWS_INTERRUPT)
                    2 -> flags.add(RadioFlag.TA_INTERRUPT)
                    3 -> flags.add(RadioFlag.ALARM_INTERRUPT)
                }
                if (bit(22, 7)) flags.add(RadioFlag.NEWS_SET)
                if (bit(21, 7)) flags.add(RadioFlag.AF)
                if (bit(21, 6)) flags.add(RadioFlag.REGIONAL)
                if (bit(24, 6)) flags.add(RadioFlag.HD_FM)
                if (bit(24, 7)) flags.add(RadioFlag.HD_AM)
                if (bit(6, 0)) flags.add(RadioFlag.RDS)
                if (bit(6, 4)) flags.add(RadioFlag.BALL_GAME)
                if (bit(22, 2)) flags.add(RadioFlag.ARTIST_UPDATE)
                if (bit(22, 0)) flags.add(RadioFlag.LIST_UPDATE)
                if (bit(23, 7)) flags.add(RadioFlag.MPS)
                if (bit(22, 5)) flags.add(RadioFlag.VICS_UPDATE)
                Current(u(1), band, station, flags, u(7), u(6) ushr 5 and 3, u(24) ushr 4 and 3,
                    u(23) and 127, if (size >= 27) be16(25) else null, getOrNull(27)?.toInt(), interruptRaw)
            }
            1 -> {

                if (size < 66) return@with null
                val page = u(0) and 15
                if (page !in 0..1) return@with null
                val band = source(u(13))
                val slots = List(6) { i ->
                    val raw = be16(1 + 2 * i)
                    val packed = u(63 + i / 2)
                    val hd = if (i % 2 == 0) packed ushr 4 else packed and 15
                    val ext = 66 + 14 * i
                    Station(1 + page * 6 + i, raw, khz(band, raw, true),
                        if (bit(14, i)) rds(15 + 8 * i) else null, hd,
                        if (size >= 150) u(ext) else null, if (size >= 150) callSign(ext) else null)
                }
                Presets(u(13), band, page, slots)
            }
            16 -> if (size >= 5) Features(u(0) ushr 4, u(1) ushr 4, u(2) ushr 4,
                bit(4, 2), bit(3, 6), bit(4, 4)) else null
            else -> null
        }
    }


    public fun dabFrequencyKHz(channelId: Int): Int? = dabTable.getOrNull(channelId)?.takeIf { it > 0 }


    public fun dab(displayType: Int, data: ByteArray): Frame? = with(data) {
        when (displayType) {
            0 -> {
                if (size < 14) return@with null
                val flags = EnumSet.noneOf(DabFlag::class.java)
                if (bit(12, 7)) flags.add(DabFlag.TA_SET)
                if (bit(12, 5)) flags.add(DabFlag.DAB_LINK_SET)
                if (bit(10, 7)) flags.add(DabFlag.DAB_LINK_ACTIVE)
                if (bit(12, 6)) flags.add(DabFlag.FM_LINK_SET)
                if (bit(10, 5)) flags.add(DabFlag.FM_LINK_ACTIVE)
                if (bit(13, 1)) flags.add(DabFlag.ENSEMBLE_UPDATE)
                if (bit(13, 0)) flags.add(DabFlag.SERVICE_UPDATE)
                if (bit(10, 1)) flags.add(DabFlag.ALARM_INTERRUPT)
                else if (bit(10, 2)) flags.add(DabFlag.TA_INTERRUPT)
                if (bit(10, 3)) flags.add(DabFlag.TP_INTERRUPT)
                val band = u(0)
                Digital(band, dabSource(band), u(1), u(2), dabTable.getOrNull(u(2)), be16(3), be16(5),
                    u(7), u(8), u(9), u(11), flags)
            }
            1 -> {
                if (size < 158) return@with null
                val page = u(0) and 15
                if (page !in 0..1) return@with null
                DigitalPresets(u(1), dabSource(u(1)), page, List(6) { i ->
                    val a = 2 + 26 * i

                    DabPreset(1 + page * 6 + i, be16(a + 1), be16(a + 3), u(a + 5), dabLabel(a + 7))
                })
            }
            16 -> if (size >= 3) DigitalFeatures(bit(1, 3), bit(2, 4)) else null
            else -> null
        }
    }


    public fun stationList(bandRaw: Int, listDataSize: Int, data: ByteArray?): List<StationEntry>? {
        if (bandRaw == 0) return emptyList()
        if (data == null || listDataSize !in 0..minOf(190, data.size) || listDataSize % 38 != 0) return null
        return with(data) {
            List(listDataSize / 38) { i ->
                val a = i * 38
                StationEntry(be16(a + 1), u(a + 3), u(a + 4), be16(a + 5), rds(a + 8),
                    bit(a, 7), bit(a, 6), u(a + 16), u(a + 17), List(7) { u(a + 18 + it) },
                    u(a + 25), text(a + 26, 12, Charsets.UTF_8))
            }
        }
    }


    public fun radioText(kind: Int, code: Int, length: Int, data: ByteArray): String? {
        if (length !in 1..minOf(240, data.size)) return null
        if (kind in 0..2) return data.rds(0, length)

        if (kind !in 3..7 || data[0] == 0.toByte()) return null
        val charset = when (code) {
            0 -> Charsets.US_ASCII
            1 -> if (Charset.isSupported("GB18030")) Charset.forName("GB18030") else return null
            2 -> Charsets.UTF_8
            3 -> Charsets.UTF_16LE
            4 -> Charsets.UTF_16BE
            5 -> Charsets.ISO_8859_1
            6 -> Charsets.UTF_16
            else -> return null
        }
        return data.text(0, length, charset)
    }


    public fun dabList(listType: Int, listDataSize: Int, data: ByteArray): List<DabEntry>? = with(data) {
        val width = when (listType) { 1 -> 24; 2 -> 30; else -> return@with null }
        if (listDataSize !in 0..minOf(192, size) || listDataSize % width != 0) return@with null
        List(listDataSize / width) { i ->
            val a = i * width
            if (listType == 1) DabEntry(u(a + 1), u(a + 2), be16(a + 3), dabLabel(a + 5))
            else DabEntry(be16(a + 1), u(a + 3), be16(a + 4), dabLabel(a + 11),
                be16(a + 6), u(a + 8), u(a + 9), u(a + 10), bit(a, 6))
        }
    }

    public fun dabText(type: Int, data: ByteArray): DabText? = when (type) {
        0 -> if (data.size >= 39) DabText(data.dabLabel(1), data.dabLabel(20), null) else null
        1 -> if (data.size >= 129) DabText(null, null, data.dabString(0, 128)) else null
        else -> null
    }


    public enum class ReceptionIssue(public val mask: Int, public val code: Int, public val title: String) {
        DAB_SCAN(4, 3, "DAB 扫描"), DAB_UPDATE(2, 49, "DAB 台表更新"), DAB_SEEK(1, 50, "DAB 寻台"),
        RADIO_SEEK(128, 4, "收音机寻台"), RADIO_SCAN(64, 5, "收音机扫描"), RADIO_UPDATE(32, 48, "收音机台表更新")
    }
    private val dabIssues = listOf(ReceptionIssue.DAB_SCAN, ReceptionIssue.DAB_UPDATE, ReceptionIssue.DAB_SEEK)
    private val radioIssues = listOf(ReceptionIssue.RADIO_SEEK, ReceptionIssue.RADIO_SCAN, ReceptionIssue.RADIO_UPDATE)


    public fun dabErrors(result: Int): List<ReceptionIssue>? =
        if (result in -128..255) dabIssues.filter { result and it.mask != 0 } else null
    public fun radioErrors(result: Int): List<ReceptionIssue>? =
        if (result in -128..255) radioIssues.filter { result and it.mask != 0 } else null

    public fun dabError(result: Int): Int? = dabErrors(result)?.let { it.firstOrNull()?.code ?: 0 }
    public fun radioError(result: Int): Int? = radioErrors(result)?.let { it.firstOrNull()?.code ?: 0 }


    public data class ReceptionResult(
        val issues: List<ReceptionIssue>?, val state: DataState, val observedAtMillis: Long,
        val receivedAtElapsedMillis: Long? = null
    )

    private val resultKeys = setOf("", ".result", ".avErrorCode", ".avErrorBits")


    public fun latestDabResult(readings: Iterable<Reading>): ReceptionResult? =
        latestResult(readings, "vehicle.cpu.215.callback.13", true)

    public fun latestRadioResult(readings: Iterable<Reading>): ReceptionResult? =
        latestResult(readings, "vehicle.cpu.215.callback.16", false)

    private fun latestResult(readings: Iterable<Reading>, channel: String, dab: Boolean): ReceptionResult? {
        val rows = latest(readings, channel, null, resultKeys)
        val marker = rows[""] ?: rows[".result"] ?: rows.values.firstOrNull() ?: return null
        val raw = rows[".result"]?.value?.toIntOrNull()
        val errors = if (raw == null || "" in rows || !marker.state.usable()) null
            else if (dab) dabErrors(raw) else radioErrors(raw)
        val state = if (errors == null && marker.state.usable()) DataState.INVALID else marker.state
        return ReceptionResult(errors, state, marker.observedAtMillis, marker.receivedAt())
    }


    public fun artworkPage(data: ByteArray): ArtworkPage? = with(data) {
        if (size < 25) return@with null
        val end = be16(0) + 2
        if (end !in 25..size || u(2) !in 1..u(3) || u(3) > 127) return@with null
        val band = source(u(4))
        val raw = be16(5)
        ArtworkPage(u(2), u(3), u(4), band, raw, khz(band, raw, true), u(7) ushr 4,
            u(22), be16(23), end - 25)
    }

    public fun xhdr(data: ByteArray): Xhdr? = with(data) {
        if (size < 10) return@with null
        val hash = (be16(2) shl 16) or be16(4)
        val artwork = u(6) == 0 && (hash == PRIMARY_HASH || hash == LOGO_HASH)
        Xhdr(hash, u(6), be16(8), artwork)
    }


    public fun tagFieldsPresent(data: ByteArray): Boolean? {
        if (data.size < 114) return null
        for (offset in intArrayOf(25, 44, 111)) {
            when (data.u(offset)) {
                0 -> if (data.u(offset + 1) == 0) return false
                1 -> if (data.be16(offset + 1) == 0) return false
                else -> return null
            }
        }
        return true
    }


    public fun tunerSoftware(data: ByteArray, serialPresent: Boolean, destination: Int): String? {
        if (!serialPresent || destination !in 0..254 || data.size !in 1..4096 || data[0].toInt() == 0) return null
        return data.text(0, data.size, Charsets.US_ASCII)
    }

    public data class TmcStation(
        val countryCode: Int, val locationTable: Int, val encodedTable: Int?, val serviceId: Int,
        val encryptionId: Int, val frequencyRaw: Int
    )
    public data class TmcGroup(val a: Int, val b: Int, val c: Int, val d: Int)
    public data class HdTmcPage(val current: Int, val total: Int, val payloadBytes: Int)
    public data class HdTmcService(val frequencyMhz: Float?, val qualityRatio: Float)
    public data class HdTmcReceiver(val navigationCode: Int, val displayCode: Int)


    public fun tmcStations(result: Int, count: Int, data: ByteArray): List<TmcStation>? = with(data) {
        if (result != 1 || size != 210 || count !in 0..14) return@with null
        List(count) { i ->
            val n = i * 15
            val table = this[n + 1].toInt()
            val encryptionId = this[n + 3].toInt()
            TmcStation(u(n) ushr 4, if (encryptionId == 1) 0 else table, table.takeIf { encryptionId == 1 },
                this[n + 2].toInt(), encryptionId, be16(n + 5))
        }
    }


    public fun tmcGroups(count: Int, data: ByteArray): List<TmcGroup>? = with(data) {
        if (size != 64 || count !in 0..8) return@with null
        List(count) { i ->
            val n = i * 8
            TmcGroup(be16(n), be16(n + 2), be16(n + 4), be16(n + 6))
        }
    }


    public fun hdTmcPage(data: ByteArray): HdTmcPage? = with(data) {
        if (size < 7) return@with null
        val length = be16(0)
        val current = this[2].toInt()
        val total = this[3].toInt()
        if (length !in 5..(size - 2) || current !in 1..total) return@with null
        HdTmcPage(current, total, length - 5)
    }

    public fun tmcProgramName(data: ByteArray): String? =
        if (data.size in 1..4096) data.text(0, data.size, Charsets.UTF_8) else null


    public fun hdTmcReceiver(raw: Int): HdTmcReceiver? = when (raw) {
        0 -> HdTmcReceiver(2, 1)
        1 -> HdTmcReceiver(4, 3)
        2 -> HdTmcReceiver(3, 2)
        else -> null
    }

    public fun hdTmcFrequencyMhz(raw: Int): Float? = if (raw in 1..65535) raw / 100f else null
    public fun hdTmcQualityRatio(dsqm: Int): Float? = if (dsqm in 0..65535) dsqm / 65535f else null

    public fun hdTmcServices(count: Int, data: ByteArray): List<HdTmcService>? = with(data) {
        if (size > 4096 || count !in 0..(size / 4)) return@with null
        List(count) { i ->
            val n = i * 4
            HdTmcService(hdTmcFrequencyMhz(be16(n)), be16(n + 2) / 65535f)
        }
    }


    public fun hdTmcCallSign(kind: Int, code: Int, data: ByteArray): String? = with(data) {
        if (size != 12) return@with null
        val n = when (kind) { 0 -> 8; 1 -> 12; else -> return@with null }
        when (code) {
            0 -> text(0, n, Charsets.ISO_8859_1)
            1 -> text(0, n, Charsets.UTF_16)
            255 -> buildString(n * 5) {
                val hex = "0123456789abcdef"
                for (i in 0 until n) {
                    if (i > 0) append(' ')
                    val value = data.u(i)
                    append("0x").append(hex[value ushr 4]).append(hex[value and 15])
                }
            }
            else -> null
        }
    }

    private fun ByteArray.dtvChannel(offset: Int): Int? {
        val tens = u(offset) ushr 4
        val units = u(offset) and 15
        return (tens * 10 + units).takeIf { tens < 10 && units < 10 && it > 0 }
    }

    public data class DtvDisplay(
        val channel: Int, val tripleFigureChannel: Int?, val sensitivityRaw: Int,
        val sensitivityLevel: Int?, val receivingModeIndicator: Int, val audioModeRaw: Int,
        val stereo: Boolean?, val surround: Boolean?, val multiChannelIndicator: Int?
    )


    public fun dtvDisplay(status: Int, displayType: Int, data: ByteArray): DtvDisplay? = with(data) {
        if (status != 1 || displayType != 0 || size !in 11..4096) return@with null
        val channel = dtvChannel(2) ?: return@with null
        val hundreds = u(3) ushr 4
        val tens = u(3) and 15
        val units = u(4) ushr 4
        val virtual = (100 * hundreds + 10 * tens + units).takeIf {
            hundreds < 10 && tens < 10 && units < 10 && it > 0
        }
        val raw = u(8) ushr 4
        val audio = u(9) ushr 4
        val known = audio.takeIf { it in 2..6 }
        DtvDisplay(channel, virtual, raw, if (raw == 15) null else minOf(raw, 3),
            if ((u(8) and 15) == 2) 1 else 0, audio, known?.let { it == 5 }, known?.let { it == 6 },
            known?.let { if (it <= 4) it - 1 else 0 })
    }

    public data class DtvIndicators(
        val multiService: Boolean, val multiAngle: Boolean, val multiplexSound: Boolean,
        val segment: Int, val caption: Int
    )


    public fun dtvIndicators(status: Int, displayType: Int, data: ByteArray): DtvIndicators? = with(data) {
        if (status != 1 || displayType != 1 || size !in 41..4096) return@with null
        DtvIndicators(bit(39, 6), bit(39, 2), bit(39, 5), u(38) ushr 2 and 3, u(38) ushr 4 and 3)
    }

    public data class DtvReception(
        val channel: Int, val locked: Boolean, val lock1: Boolean, val lock2: Boolean,
        val tmccA: Int, val tmccB: Int, val tmccC: Int,
        val perA: Int, val perB: Int, val perC: Int,
        val cn1: Int, val cn2: Int, val agc1: Int, val agc2: Int,
        val ant1: Int?, val ant2: Int?
    )


    public fun dtvReception(status: Int, displayType: Int, data: ByteArray): DtvReception? = with(data) {
        if (status != 1 || displayType != 224 || size !in 25..4096) return@with null
        val channel = dtvChannel(0) ?: return@with null

        val locked = bit(2, 0)
        DtvReception(channel, locked, locked && bit(2, 1), locked && bit(2, 2),
            be16(4), be16(6), be16(8), be16(10), be16(12), be16(14),
            be16(16), be16(18), be16(20), be16(22),
            (u(24) and 3).takeIf { it < 3 }, (u(24) ushr 2 and 3).takeIf { it < 3 })
    }


    public fun amFmSignalDb(raw: Int): Float? =
        if (raw in -32768..65535) raw.toShort().toInt() / 10f else null


    public fun dabIntensity(raw: Int): Int? =
        if (raw in -128..255) raw.toByte().toInt() else null


    public fun vicsLevel(sensitivity: Int): Int? = when (sensitivity) {
        !in 0..255 -> null
        in 7..14 -> 1
        in 15..22 -> 2
        in 23..30 -> 3
        in 31..38 -> 4
        in 39..45 -> 5
        in 46..53 -> 6
        in 54..61 -> 7
        in 62..69 -> 8
        in 70..127 -> 9
        else -> 0
    }

    private fun source(code: Int) = when (code) {
        1 -> 0
        65 -> 1
        81 -> 11
        in 240..243 -> code - 219
        else -> null
    }

    private fun dabSource(code: Int) = if (code == 0 || code == 161 || code == 162) 14 else null

    private fun khz(band: Int?, raw: Int, preset: Boolean): Int? = when (band) {
        0 -> raw * 10
        1, 11 -> raw
        22 -> if (preset) null else raw * 10
        else -> null
    }

    private fun ByteArray.u(i: Int) = this[i].toInt() and 255
    private fun ByteArray.be16(i: Int) = (u(i) shl 8) or u(i + 1)
    private fun ByteArray.bit(i: Int, index: Int) = u(i) and (1 shl index) != 0


    private const val RDS = "¤áàéèíìóòúùÑÇŞß¡Ĳâäêëîïôöûüñçşğıĳªα©‰Ğěňőπ€£$←↑→↓º¹²³±İńűμ¿÷°¼½¾§ÁÀÉÈÍÌÓÒÚÙŘČŠŽĐĿÂÄÊËÎÏÔÖÛÜřčšžđŀÃÅÆŒŷÝÕØÞŊŔĆŚŹŦðãåæœŵýõøþŋŕćśźŧ"
    private fun ByteArray.rds(offset: Int, count: Int = 8): String? {
        val name = StringBuilder(count)
        for (i in offset until offset + count) {
            val code = u(i)
            name.append(when (code) {
                36 -> RDS[0]
                in 32..126 -> code.toChar()
                in 128..254 -> RDS[code - 127]
                else -> ' '
            })
        }
        return name.toString().trimEnd().takeIf { it.isNotBlank() }
    }

    private fun ByteArray.dabString(codeOffset: Int, length: Int): String? = when (u(codeOffset)) {
        0 -> rds(codeOffset + 1, length)
        6 -> text(codeOffset + 1, length, Charsets.UTF_16BE)
        15 -> text(codeOffset + 1, length, Charsets.UTF_8)
        else -> text(codeOffset + 1, length, Charsets.US_ASCII)
    }

    private fun ByteArray.dabLabel(offset: Int): DabLabel {
        val name = dabString(offset, 16)
        val mask = be16(offset + 17)
        val shortName = name?.filterIndexed { i, _ -> i < 16 && mask and (1 shl (15 - i)) != 0 }
            ?.takeIf { it.isNotBlank() && it.none { c -> c in '\uD800'..'\uDFFF' } }
        return DabLabel(u(offset), name, mask, shortName)
    }

    private fun ByteArray.text(offset: Int, length: Int, charset: Charset): String? {
        val text = String(this, offset, length, charset).substringBefore('\u0000')
        if (text.any { it == '\uFFFD' || it.isISOControl() || it in '\u202A'..'\u202E' ||
                it in '\u2066'..'\u2069' || it == '\u2028' || it == '\u2029' }) return null
        return text.trimEnd().takeIf { it.isNotBlank() }
    }


    private fun ByteArray.callSign(offset: Int): String? {
        val length = when (u(offset)) { 0 -> 9; 1 -> 12; else -> return null }
        val charset = when (u(offset + 1)) {
            0 -> Charsets.ISO_8859_1
            1 -> Charsets.UTF_16
            else -> return null
        }
        return text(offset + 2, length, charset)
    }


    private val dabTable = intArrayOf(
        0, 174928, 176640, 178352, 180064, 181936, 183648, 185360, 187072,
        188928, 190640, 192352, 194064, 195936, 197648, 199360, 201072, 202928,
        204640, 206352, 208064, 209936, 210096, 211648, 213360, 215072, 216928,
        217088, 218640, 220352, 222064, 223936, 224096, 225648, 227360, 229072,
        230784, 232496, 234208, 235776, 237488, 239200, 1459600, 1454672, 1456384,
        1458096, 1459808, 1461520, 1463232, 1464944, 1466656, 1468368, 1470080, 1471792,
        1473504, 1475216, 1476928, 1478640, 1480352, 1482064, 1483776, 1485488, 1487200,
        1488912, 1490624
    )
}
