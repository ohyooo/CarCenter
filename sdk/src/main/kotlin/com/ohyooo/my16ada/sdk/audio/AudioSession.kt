
package com.ohyooo.my16ada.sdk.audio

import com.ohyooo.my16ada.sdk.transactLogged
import com.ohyooo.my16ada.sdk.ReadTrace
import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException
import android.os.SystemClock
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.My16Ada
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.headunit.Format
import com.ohyooo.my16ada.sdk.headunit.Query
import com.ohyooo.my16ada.sdk.headunit.VendorPayload
import com.ohyooo.my16ada.sdk.headunit.allows
import com.ohyooo.my16ada.sdk.headunit.bool
import com.ohyooo.my16ada.sdk.headunit.number
import com.ohyooo.my16ada.sdk.headunit.readStation
import com.ohyooo.my16ada.sdk.vehicle.TunerDecoder
import com.ohyooo.my16ada.sdk.vehicle.VehicleDecoder
import java.util.Collections
import java.util.EnumSet


internal class AudioLease(
    @get:JvmSynthetic val binder: IBinder,
    val descriptor: String,
    val events: AudioEvents? = null,
    val current: () -> Boolean
)

private const val FM = 0
private const val AM = 1
internal const val NO_INTERRUPT = 255
private const val MAX_SNAPSHOT_MS = 1500L

private const val AV_TX_READ_RADIO_STATUS = 29
private const val AV_TX_TUNE = 32
private const val AV_TX_REQUEST_RADIO_SIGNAL = 51
private const val AV_TX_REQUEST_RADIO_TEXT = 57
private const val AV_TX_READ_FM_PS = 79

private const val AV_TX_GET_AUDIO_LIST = 110
internal const val AV_LIST_CD_TRACKS = 0
internal const val AV_LIST_DAB_SERVICES = 5
private const val AV_LIST_RADIO_STATIONS = 6
private const val AV_LIST_PARAM_ENSEMBLE_ID = 11
private val radioQuery = Query(AV_TX_READ_RADIO_STATUS, "getRadioStatus", "收音机", Format.RADIO, emptyMap())
private val fmPsQuery = Query(AV_TX_READ_FM_PS, "getRadioSettings", "电台选项", Format.RADIO_OPTION,
    mapOf(0 to "FmRadio PS"))
private val mediaQuery = Query(109, "getDisplayData", "媒体", Format.MEDIA, emptyMap())

private data class Station(
    val band: Int, val frequency: Int, val ordinary: Boolean, val slot: Int?,
    val presets: AudioEvents.ListMarker?, val bank: DabLease.Bank?, val stations: AudioEvents.ListMarker?,
    val reception: RadioReception?, val hd: HdFrame?, val hdEpoch: Any?, val analogueEpoch: Any?,
    val psEpoch: Any?, val initialFm: Any?, val psReportedOn: Boolean
) {

    val canRequestText get() = ordinary && band == FM && frequency > 65535 &&
        TunerDecoder.displayableFrequency(band, frequency)
}
private data class ServiceInfo(
    val pi: Int, val hd: Boolean, val mask: Int, val tp: Boolean?, val ptyCode: Int?, val hdPty: Map<Int, Int>
)
private class StationCache(
    val analogue: List<AudioStation>, val hd: List<HdStation>, val lwCodes: List<Int> = emptyList()
)

private data class MainVolume(val level: Int, val max: Int, val muted: Boolean, val event: Any?)


private data class TunerRead(
    val radioStatus: TunerDecoder.RadioStatus? = null, val station: Station? = null,
    val dabStatus: TunerDecoder.DabStatus? = null, val dab: DabFrame? = null
)

private data class Snapshot(
    val type: Int, val tuner: TunerRead?, val media: MediaState?, val volume: MainVolume?,
    val disc: Int?, val connection: Any?, val trackEvent: Track?, val auxiliary: AudioEvents.Auxiliary?,
    val blocked: String?, val currentSource: Boolean, val cdList: Any?,
    val cdModeChange: Any?,
    val dabEvent: DabFrame?, val dabList: Any?, val dabEpoch: Any?, val transport: Any?,
    val ipod: IpodTrack?, private val drive: DabLease?, val cdReport: DabLease.DiscReport?
) {
    val station = tuner?.station
    val dab = tuner?.dab

    fun sameSession(events: AudioEvents?): Boolean = currentSource && events != null &&
        connection === events.connection && transport === events.transport

    fun currentAnalogue(events: AudioEvents?): Boolean = sameSession(events) &&
        station?.analogueEpoch != null && station.analogueEpoch === events?.radio?.analogueEpoch

    fun currentStep(events: AudioEvents?): Boolean = currentAnalogue(events) ||
        (sameSession(events) && station?.initialFm != null && station.initialFm === events?.beforeFirstRadio)

    fun currentPs(events: AudioEvents?): Boolean = currentAnalogue(events) &&
        station?.psEpoch != null && station.psEpoch === events?.psEpoch

    fun currentHd(events: AudioEvents?): Boolean {
        val radio = station ?: return false
        val event = events?.radio ?: return false
        return type == FM && sameSession(events) &&
            radio.hdEpoch != null && radio.hdEpoch === event.hdEpoch && radio.hd == event.hd &&
            SystemClock.elapsedRealtime() - event.receivedAt in 0L..AUDIO_TIMEOUT_MS
    }



    fun currentListTuner(events: AudioEvents?): Boolean {
        val radio = station ?: return false
        if (!radio.ordinary) return currentHd(events)
        return if (radio.band == LW || radio.analogueEpoch != null) currentAnalogue(events)
            else sameSession(events) && events?.radio == null
    }

    fun currentDab(events: AudioEvents?): Boolean =
        type == DAB && events != null && sameSession(events) &&
            dabList != null && dabList === events.dabList && dabEvent === events.dabEvent &&
            dab?.matches(dabEvent) == true


    fun currentDisc(events: AudioEvents?): Boolean =
        type == CD_DA && media?.track?.ordinaryPlayback == true && blocked == null &&
            disc == AUDIO_DISC_READY && events != null &&
            sameSession(events) && cdList != null && cdList === events.cdList &&
            cdModeChange === events.cdModeChange && trackEvent != null &&
            trackEvent === events.track && trackEvent == media.track && sameDrive()

    fun sameDrive() = cdReport === drive?.discReport() && cdReport?.conflicts(media?.track) != true

    val source get() = avSource(type)
}

internal fun avSource(type: Int): AudioSource? = when (type) {
    FM -> AudioSource.FM
    AM -> AudioSource.AM
    LW -> AudioSource.LW
    DAB -> AudioSource.DAB
    BT -> AudioSource.BLUETOOTH
    CD_DA -> AudioSource.CD
    DISC_DATA -> AudioSource.DISC_DATA
    USB_AUDIO -> AudioSource.USB
    AUX_AUDIO -> AudioSource.AUX
    IPOD -> AudioSource.IPOD
    27 -> AudioSource.PANDORA
    SXM -> AudioSource.SXM
    255 -> null
    else -> AudioSource.OTHER
}

private val AudioCommand.isTuneStep get() =
    this == AudioCommand.TUNE_DOWN || this == AudioCommand.TUNE_UP

private val AudioCommand.textKind: Int? get() = when (this) {
    AudioCommand.REQUEST_STATION_NAME -> 0
    AudioCommand.REQUEST_RADIO_TEXT_A -> 1
    AudioCommand.REQUEST_RADIO_TEXT_B -> 2
    else -> null
}


internal class AudioSession(
    private val app: Context,
    private val av: AudioLease,
    private val vehicle: AudioLease?,
    private val unit: AudioLease?,
    private val digital: DabLease?,
    private val fmOnly: Boolean = false
) {
    private var previous: Snapshot? = null
    private var last: AudioStatus? = null

    private fun AudioStatus.canRead(list: RadioList?) = when (list) {
        RadioList.PRESETS -> canReadPresets
        RadioList.STATIONS -> canReadStations
        null -> true
    }

    fun accepts(command: AudioCommand?, request: AudioRequest): Boolean {
        val status = last ?: return false
        if (observationInvalidated() || command?.directRequest == false) return false
        if (command == AudioCommand.REQUEST_STATION_NAME && previous?.currentPs(av.events) != true) return false
        return status.canRead(request.list) && (command == null || command in status.available)
    }

    fun run(request: AudioRequest, command: AudioCommand?): AudioResult =
        Attempt(request).process(command)

    private fun currentPresets(station: Station): Boolean =
        station.presets != null && station.presets === av.events?.presetList &&
            station.bank != null && digital?.presets(station.presets) === station.bank



    fun observationInvalidated(): Boolean {
        val prior = previous ?: return true
        val status = last ?: return true
        if (!av.current() || prior.connection !== av.events?.connection ||
            prior.transport !== av.events?.transport) return true

        if (status.frequencyKHz != null && prior.station?.analogueEpoch != null &&
            !prior.currentAnalogue(av.events)) return true
        if (prior.station?.initialFm != null && !prior.currentStep(av.events)) return true
        val btTrack = status.source == AudioSource.BLUETOOTH && (status.trackNumber != null || status.trackCount != null)
        if (status.source == AudioSource.BLUETOOTH && status.playback != null &&
            prior.media?.sameBluetooth(av.events, btTrack) != true) return true
        if (status.usbValidUntilElapsedMillis != null && prior.media?.sameUsb(av.events) != true) return true
        if (status.source == AudioSource.IPOD && status.trackNumber != null &&
            (prior.ipod == null || prior.ipod !== av.events?.ipod)) return true
        if (prior.auxiliary != null && (unit == null || !unit.current() ||
            prior.auxiliary !== unit.events?.auxiliary)) return true
        val needsVehicle = status.available.isNotEmpty() || status.canShowRadioText || status.canShowStationNames ||
            status.canReadStations || status.canReadPresets || status.hdPrograms.isNotEmpty() ||
            btTrack || status.cdTracks.isNotEmpty() || status.usbValidUntilElapsedMillis != null || status.dabPrograms.isNotEmpty()
        return needsVehicle && vehicle?.current?.invoke() != true
    }


    fun beforeDelivery(result: AudioResult): AudioResult {
        val status = result.status ?: return result
        val prior = previous ?: return AudioResult(DataState.WAITING, "音响状态已变化，请刷新")
        val events = av.events
        if (status.usbValidUntilElapsedMillis != null && prior.media?.sameUsb(events) != true)
            return AudioResult(DataState.WAITING, "等待当前曲目通知")
        if (observationInvalidated())
            return AudioResult(DataState.WAITING, "音源、播放状态或服务已变化，请刷新")
        if (status.textReceipt?.superseded == true)
            return AudioResult(DataState.WAITING, "同频同类广播文字已更新，旧文字不再显示")
        val radio = prior.station
        val stationList = status.canReadStations || status.canReadPresets || status.hdPrograms.isNotEmpty()
        val disc = status.cdTracks.isNotEmpty()
        val dab = status.dabPrograms.isNotEmpty()
        if ((stationList && !prior.currentListTuner(events)) ||
            (status.canReadStations && (radio?.stations == null || radio.stations !== events?.stationList)) ||
            (status.canReadPresets && (radio == null || !currentPresets(radio))) ||
            (disc && !prior.currentDisc(events)) ||
            (status.source == AudioSource.CD && status.playback != null &&
                (!prior.sameDrive() || prior.trackEvent !== events?.track ||
                    prior.media?.displayEpoch !== events?.displayEpoch)) ||
            (status.dataDisc != null && prior.media?.displayEpoch !== events?.displayEpoch) ||
            (dab && (!prior.currentDab(events) ||
                (prior.dabEpoch != null && prior.dabEpoch !== digital?.current(prior.dab)?.epoch))))
            return AudioResult(DataState.WAITING, "当前媒体或列表已变化，请刷新")
        if ((status.tuner != null && !prior.currentAnalogue(events)) ||
            (AudioCommand.TUNE_UP in status.available && !prior.currentStep(events)))
            return AudioResult(DataState.WAITING, "原电台状态已变化，请刷新")
        if (status.source == AudioSource.CD && prior.currentDisc(events)) {
            val position = events?.cdPositionMs(prior.trackEvent) ?: return result
            return result.copy(status = status.copy(cdPositionEventMs = position))
        }
        if (status.source == AudioSource.IPOD && status.trackNumber != null) {
            val track = prior.ipod
            if (track == null || !prior.sameSession(events) || track !== events?.ipod)
                return AudioResult(DataState.WAITING, "iPod 音乐状态已变化，请刷新")
            return result.copy(status = status.copy(ipod = track.observation()))
        }
        if (!status.canShowRadioText) return result
        if (!prior.currentAnalogue(events))
            return AudioResult(DataState.WAITING, "原电台状态已变化，请刷新")
        if (!status.canShowStationNames || prior.currentPs(events)) return result
        if (status.programService != null)
            return AudioResult(DataState.WAITING, "台名显示许可已撤销，请刷新")
        val safe = status.copy(canShowStationNames = false, available = Collections.unmodifiableSet(
            status.available - AudioCommand.REQUEST_STATION_NAME))
        last = safe
        return result.copy(status = safe)
    }

    private inner class Attempt(val request: AudioRequest) {
        private val started = SystemClock.elapsedRealtime()
        private var priorRadio: AudioEvents.Radio? = null
        private var reception: AudioEvents.Reception? = null
        private var issuedAt = Long.MAX_VALUE

        private fun checkLive(link: AudioLease) {
            if (request.cancelled || request.expired || !link.current() || !link.binder.isBinderAlive)
                throw RemoteException()
            if (link.binder.interfaceDescriptor != link.descriptor) throw SecurityException()
        }

        private fun <T> AudioLease.call(
            code: Int, vararg args: Int, write: Boolean = false,
            ensemble: Int? = null, decode: (Parcel) -> T
        ): T {

            if (this === av) {
                when (code) {
                    AV_TX_TUNE -> require(write && args.size == 2 &&
                        (args[0] == FM || args[0] == AM || args[0] == LW) && args[1] in 0..1)
                    AV_TX_REQUEST_RADIO_SIGNAL -> require(write && args.isEmpty())
                    AV_TX_REQUEST_RADIO_TEXT -> require(write && args.size == 3 && args[0] == FM &&
                        args[1] == previous?.station?.frequency && args[2] in 0..2)
                    AV_TX_READ_FM_PS -> require(fmOnly && !write && request.list == null &&
                        args.size == 1 && args[0] == 0)

                    109 -> require(!write && args.size == 1 &&
                        (args[0] == DAB || args[0] == CD_DA || args[0] == DISC_DATA || args[0] == BT))
                    13, 24, 26, AV_TX_READ_RADIO_STATUS, 39, 66, 76, 96, AV_TX_GET_AUDIO_LIST, 164, 165, 186, 201, 208, 232 ->
                        require(!write)
                    else -> throw SecurityException()
                }
            } else if (write) throw SecurityException()
            checkLive(this)
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(descriptor)
                args.forEach { data.writeInt(it) }
                if (code == AV_TX_GET_AUDIO_LIST) {
                    require(this === av && args.size == 2)
                    when (args[0]) {
                        FM, AM, LW -> require(args[1] == AV_LIST_RADIO_STATIONS && request.list == RadioList.STATIONS)
                        CD_DA -> require(args[1] == AV_LIST_CD_TRACKS)
                        DAB -> require(args[1] == AV_LIST_DAB_SERVICES && ensemble != null && ensemble in 1..65534)
                        else -> throw SecurityException()
                    }
                    if (args[0] == DAB) data.writeMap(mapOf(AV_LIST_PARAM_ENSEMBLE_ID to ensemble.toString()))
                    else data.writeMap(null)
                }
                if (write || (code == AV_TX_GET_AUDIO_LIST && (args[0] == FM || args[0] == AM || args[0] == LW))) {
                    if (!app.allows(My16Ada.VEHICLE_RW)) throw SecurityException()
                    val car = vehicle ?: throw RemoteException()
                    checkLive(car)
                    if (write && (code == AV_TX_TUNE || code == AV_TX_REQUEST_RADIO_SIGNAL)) {
                        val active = previous ?: throw RemoteException()

                        if (code == AV_TX_REQUEST_RADIO_SIGNAL) {
                            if (active.type != FM && active.type != AM) throw RemoteException()
                        } else if (args[0] != active.type) throw RemoteException()
                        if (!permitted(car) || !canAddress(active)) throw RemoteException()
                        if (code == AV_TX_TUNE) {
                            if (!active.currentStep(av.events)) throw RemoteException()
                            priorRadio = av.events?.radio
                        }
                    }
                    checkLive(av)
                    if (SystemClock.elapsedRealtime() - started > MAX_SNAPSHOT_MS) throw RemoteException()
                    if (write) {
                        val valid = if (code == AV_TX_TUNE) previous?.currentStep(av.events)
                            else previous?.currentAnalogue(av.events)
                        if (valid != true) throw RemoteException()
                    }
                    if (code == AV_TX_REQUEST_RADIO_TEXT && args[2] == 0 && previous?.currentPs(av.events) != true)
                        throw RemoteException()
                    if (code == AV_TX_GET_AUDIO_LIST) {
                        val active = previous ?: throw RemoteException()
                        val prior = active.station ?: throw RemoteException()
                        if (request.list != RadioList.STATIONS || args[0] != prior.band ||
                            prior.stations == null || prior.stations !== av.events?.stationList ||
                            !active.currentListTuner(av.events)) throw RemoteException()
                    }
                    if (write) {
                        if (previous?.sameSession(av.events) != true) throw RemoteException()
                        request.claim()
                    }
                    if (code == AV_TX_REQUEST_RADIO_SIGNAL || code == AV_TX_REQUEST_RADIO_TEXT) {
                        val events = av.events ?: throw RemoteException()
                        val radio = previous?.station ?: throw RemoteException()
                        reception = AudioEvents.Reception(radio.band, radio.frequency, radio.slot,
                            radio.reception?.rds, if (code == AV_TX_REQUEST_RADIO_TEXT) args[2] else null)
                        events.reception = reception
                    }
                }

                if (request.cancelled || request.expired || !current()) throw RemoteException()
                if (write) {


                    issuedAt = SystemClock.elapsedRealtime()
                    reception?.issuedAt = issuedAt
                }
                val io = if (this === av && !write) request.takeIoObserver() else null
                if (io != null) {
                    io(request, AudioRefreshIo.CALLING)
                    if (request.cancelled || request.expired || !current()) throw RemoteException()
                }
                binder.transactLogged(descriptor, code, data, reply)
                io?.invoke(request, AudioRefreshIo.BINDER_RETURNED)
                require(reply.dataAvail() in 4..262144)
                reply.readException()
                val value = decode(reply)
                require(reply.dataAvail() == 0)
                checkLive(this)
                return value
            } finally {
                reply.recycle()
                data.recycle()
            }
        }

        private fun station(type: Int): TunerRead? = av.call(AV_TX_READ_RADIO_STATUS, type) { p ->

            val rows = VendorPayload("radio", "", "", av.descriptor).query(p, radioQuery, type)
            if (rows.singleOrNull()?.state == DataState.UNAVAILABLE) return@call null
            fun field(key: String): String {
                val id = "radio.$key"
                return requireNotNull(rows.firstOrNull { it.id == id }?.value)
            }
            val band = field("1").toInt()
            val frequency = field("2").toInt()

            if (band != type) return@call null
            val status = TunerDecoder.radioStatus(field("0").toInt()) ?: return@call null

            if (band == FM && status == TunerDecoder.RadioStatus.OFF && frequency == 0) return@call null
            if (status != TunerDecoder.RadioStatus.NORMAL || !noTunerInterrupt(::field) ||
                !TunerDecoder.displayableFrequency(type, frequency))
                return@call TunerRead(radioStatus = status)
            val memory = field("3").toInt()
            val count = if (band == FM) 12 else 6
            val channel = field("channel").toInt()
            val digitalCode = field("digital").toInt()
            val ordinary = field("area") == "false" && channel == 0 && digitalCode == 0
            val reception = if (type == FM || type == AM)
                RadioReception(field("flag.9") == "true", channel.takeIf { it in 1..8 },
                    RadioDigital.entries.firstOrNull { it.code == digitalCode }, channel.takeIf { it in 0..8 },
                    if (type == FM) fmRds(::field) else null, TunerDecoder.blend(field("blend").toInt()),
                    if (type == FM) field("indicator").toBooleanStrictOrNull() else null,
                    if (digitalCode in 1..3) field("hd.0").toBooleanStrictOrNull() else null,
                    field("pty").toIntOrNull()?.takeIf { digitalCode in 1..3 && it in 1..85 },
                    areaPresetIndicator = field("area").toBooleanStrictOrNull())
            else null
            val hd = if (type == FM && channel in 1..8) HdFrame.from(rows, "radio.") else null
            val stations = av.events?.stationList?.takeIf {
                it.band == band && (ordinary || hd != null) && field("hd.2") == "false"
            }
            val event = av.events?.radio
            val epoch = if (hd != null) event?.takeIf { it.hd == hd && it.slot == memory }?.hdEpoch else null

            val memoryKnown = ordinary || (epoch != null && hd != null && hd.pi in 1..65534)
            val slot = memory.takeIf { memoryKnown && it in 1..count }
            val presets = av.events?.presetList?.takeIf { it.band == band && memoryKnown && memory in 0..count }
            val plain = ordinary && memory in 0..count && field("flag.7") == "false" &&
                field("hd.0") == "false" && field("hd.2") == "false"
            val initialFm = if (fmOnly && band == FM && plain && event == null) av.events?.beforeFirstRadio else null
            val analogue = if (plain)
                event?.takeIf { it.band == band && it.frequency == frequency && it.slot == memory &&
                    it.piCode == reception?.rds?.piCode }?.analogueEpoch
            else null
            val bank = digital?.presets(presets)?.takeIf { list ->
                slot == null || list.entries.any {
                    it.number == slot && it.frequencyKHz == frequency && it.multicast == channel
                }
            }
            val psOn = band == FM && analogue != null && rows.any { it.id == "radio.ps" && it.value == "0" }
            val ps = if (psOn) av.events?.psEpoch else null
            TunerRead(status, Station(band, frequency, ordinary, slot, presets, bank, stations,
                reception, hd, epoch, analogue, ps, initialFm, psOn))
        }


        private fun dab(): TunerRead? = av.call(109, DAB) { p ->
            val rows = VendorPayload("media", "", "", av.descriptor, cached = true).query(p, mediaQuery, DAB)
            fun field(key: String) = rows.firstOrNull { it.id == "media.$key" }?.value
            if (field("type") != "14" || field("1") != "14") return@call null
            val status = field("0")?.toIntOrNull()?.let { TunerDecoder.dabStatus(it) } ?: return@call null
            TunerRead(dabStatus = status, dab = DabFrame.from(rows, "media."))
        }


        private fun readDabPrograms(state: Snapshot, started: Long): List<DabProgram> {
            val frame = state.dab ?: return emptyList()
            val service = frame.reception.service ?: return emptyList()
            if (!state.currentDab(av.events) || vehicle == null || !viewsAllowed() ||
                av.call(208, DAB) { it.number() } != 1 || av.call(39, DAB) { it.number() } != 0 ||
                SystemClock.elapsedRealtime() - started > MAX_SNAPSHOT_MS) return emptyList()
            val programs = try {
                av.call(AV_TX_GET_AUDIO_LIST, DAB, AV_LIST_DAB_SERVICES, ensemble = service.ensembleId) { it.dabPrograms(frame.reception) }
            } catch (caught: IllegalArgumentException) {
                ReadTrace.failure(caught)
                return emptyList()
            }
            return if (programs.isNotEmpty() && frame.matches(dab()?.dab) && viewsAllowed() && permitted(vehicle) &&
                av.call(76) { it.number() } == DAB && av.call(186) { it.number() } == NO_INTERRUPT &&
                state.currentDab(av.events) &&
                SystemClock.elapsedRealtime() - started <= MAX_SNAPSHOT_MS) programs else emptyList()
        }

        private fun readStations(station: Station): StationCache? {
            val events = av.events ?: return null
            if (station.stations == null || events.stationList !== station.stations) return null

            val services = LinkedHashMap<Int, ServiceInfo?>()
            val count = av.call(AV_TX_GET_AUDIO_LIST, station.band, AV_LIST_RADIO_STATIONS) { p ->
                val size = p.number()
                require(size in -1..128)
                repeat(size.coerceAtLeast(0)) {
                    require(p.bool() && p.number() == AV_LIST_RADIO_STATIONS && !p.bool() && !p.bool() && p.number() == 4)
                    var frequency = -1
                    var pi = -1
                    var hd = -1
                    var mask = -1
                    var tp: Boolean? = null
                    var ptyCode: Int? = null
                    val hdPty = LinkedHashMap<Int, Int>()
                    p.readStation(false) { key, value ->
                        when (key) {
                            "frequency" -> frequency = value as Int
                            "picode" -> pi = value as Int
                            "hd" -> hd = value as Int
                            "hdpsstatus" -> mask = value as Int
                            "tp" -> tp = when (value) { 0 -> false; 1 -> true; else -> null }
                            "pty" -> ptyCode = (value as Int).takeIf { it in 1..29 }
                            else -> if (hd == 1 && mask and 128 != 0 && value is Int && value in 1..85) {
                                val program = when {
                                    key == "hdptymps" -> 1
                                    key.startsWith("hdptysps") -> key.last() - '0' + 1
                                    else -> 0
                                }
                                if (program in 1..8 && mask and (1 shl (8 - program)) != 0)
                                    hdPty[program] = value
                            }
                        }
                    }
                    require(hd in 0..1 && pi in 0..65535 && mask in 0..255)

                    if (station.band == LW) {
                        if (frequency !in 1..65534) return@repeat
                    } else if (!TunerDecoder.displayableFrequency(station.band, frequency)) return@repeat
                    val fm = station.band == FM && hd == 0
                    val service = ServiceInfo(pi, hd == 1, mask, tp.takeIf { fm }, ptyCode.takeIf { fm }, hdPty)

                    if (!services.containsKey(frequency)) services[frequency] = service
                    else if (services[frequency] != service) services[frequency] = null
                }
                size
            }
            if (count < 0 || events.stationList !== station.stations) return null
            if (station.band == LW) {


                val codes = services.mapNotNull { [frequency, service] ->
                    frequency.takeIf { service != null && !service.hd && service.mask == 0 }
                }
                return StationCache(emptyList(), emptyList(), Collections.unmodifiableList(codes))
            }
            val ordinary = ArrayList<AudioStation>()
            val hd = ArrayList<HdStation>()
            for ([frequency, service] in services) {
                if (service == null) continue
                if (!service.hd) {
                    if (service.mask == 0)
                        ordinary.add(AudioStation(frequency, service.pi, service.tp, service.ptyCode))
                    continue
                }
                if (station.band != AM && (station.band != FM || frequency <= 65535)) continue

                val programs = if (service.mask and 128 == 0) emptyList() else
                    (1..8).filter { service.mask and (1 shl (8 - it)) != 0 }
                hd.add(HdStation(frequency, Collections.unmodifiableList(programs), service.pi,
                    Collections.unmodifiableMap(service.hdPty)))
            }
            return StationCache(Collections.unmodifiableList(ordinary), Collections.unmodifiableList(hd))
        }

        private fun snapshot(allowUsb: Boolean = false): Snapshot {
            val connection = av.events?.connection
            val transport = av.events?.transport
            val power = av.call(13) { it.bool() }
            val type = av.call(76) { it.number() }
            if (fmOnly && type != FM) {
                val reason = if (power) "当前音源不是 FM，请先在车机播放 FM" else "未确认音响电源开启"
                return Snapshot(type, null, null, null, null, connection, null, null, reason, false,
                    null, null, null, null, null, transport, null, null, null)
            }
            val cdList = if (type == CD_DA) av.events?.cdList else null
            val cdChange = if (type == CD_DA) av.events?.cdModeChange else null
            val drive = if (type == CD_DA) digital else null
            val cdReport = drive?.discReport()
            val dabEvent = if (type == DAB) av.events?.dabEvent else null
            val dabList = if (type == DAB) av.events?.dabList else null
            val tuner = when {
                !power -> null
                type == FM || type == AM || type == LW -> station(type)
                type == DAB -> dab()
                else -> null
            }
            val radio = tuner?.station
            val dab = tuner?.dab
            val dabEpoch = if (dab != null) digital?.current(dab)?.epoch else null
            val disc = if (power && (type == CD_DA || type == DISC_DATA)) av.call(96) { it.number() } else null
            val media = when {
                !power -> null
                type == BT && bluetoothReady() -> playback(type)
                type == USB_AUDIO && allowUsb -> passiveUsb()
                (type == CD_DA && disc == AUDIO_DISC_READY) ||
                    (type == DISC_DATA && disc == DATA_DISC_READY) -> playback(type)
                else -> null
            }.takeUnless { cdReport?.conflicts(it?.track) == true }


            val ipod = if (power && type == IPOD) av.events?.ipod?.takeIf { track ->
                val consistent = av.call(208, type) { it.number() } == 1 && av.call(39, type) { it.number() } == 0 &&
                    av.call(232) { it.number() } == 0
                if (!consistent) av.events.rejectIpod(track)
                consistent && av.events.ipod === track
            } else null
            val aux = if (power) auxiliary() else null
            val readOnlyMusic = media?.dataDisc?.transport == VehicleDecoder.DiscTransport.PLAYING || ipod != null
            val volume = when {
                fmOnly || !power -> null
                type == FM || type == AM || type == BT -> mainVolume(type)

                type == LW && radio != null || type == DAB && dab?.ordinary == true -> mainVolume(type)
                readOnlyMusic -> mainVolume(type)
                type == CD_DA && media?.track?.ordinaryPlayback == true ||
                    type == USB_AUDIO && media?.usbInfo?.mode == UsbMode.NORMAL ||
                    type == AUX_AUDIO && aux?.connected == true -> mainVolume(type)
                else -> null
            }
            val inactive = when {
                !power -> "未确认音响电源开启"
                av.call(186) { it.number() } != NO_INTERRUPT -> "音源中断中"
                av.call(76) { it.number() } != type -> "音源正在切换"
                connection !== av.events?.connection -> "设备或介质已变化，请刷新"
                transport !== av.events?.transport -> "播放状态已变化，请刷新"
                else -> null
            }
            val blocked = inactive ?: when (type) {
                DAB -> when {
                    dab == null -> "未确认当前数字电台"
                    !dab.ordinary -> "当前广播仅供读取"
                    else -> null
                }
                FM, AM, LW ->
                    if (radio == null) "未确认当前电台，频率和预设不可用" else null
                BT -> null
                CD_DA -> when (media?.playback) {
                    AudioPlayback.PLAYING -> if (media.track?.cdMode == CdMode.SCAN)
                        "音频 CD 曲目扫描回报，仅供查看" else null
                    AudioPlayback.INACTIVE -> "音频 CD 用户暂停回报，仅供查看"
                    else -> "未确认普通音频 CD 的播放状态"
                }
                DISC_DATA -> if (media?.dataDisc != null) "数据盘音乐仅供读取" else "未确认数据盘音乐的播放状态"
                IPOD -> if (ipod != null) "iPod 启动后曲目回报，未确认在播" else "未确认 iPod 曲目回报"
                USB_AUDIO -> if (media?.sameUsb(av.events) == true) null else "等待当前曲目通知"
                AUX_AUDIO -> when {
                    aux?.connected != true -> "未确认 AUX 音频连接"
                    av.call(208, type) { it.number() } != 1 || av.call(39, type) { it.number() } != 0 ->
                        "未确认 AUX 音频已就绪"
                    else -> null
                }
                27, SXM -> "仅识别已选音源，未确认播放状态"
                else -> "当前音源不支持操作"
            }

            return Snapshot(type, tuner, media, volume.takeIf { inactive == null && (blocked == null || readOnlyMusic) },
                disc, connection, av.events?.track, aux, blocked, inactive == null, cdList, cdChange,
                dabEvent, dabList, dabEpoch, transport, ipod, drive, cdReport)
        }

        private fun auxiliary(): AudioEvents.Auxiliary? {


            val link = unit ?: return null
            val events = link.events ?: return null
            val event = events.auxiliary ?: return null
            if (!link.current() || link.call(31, 12) { it.number() } != (if (event.connected) 1 else 0))
                return null
            if (event.connected && (link.call(31, 13) { it.number() } != 0 ||
                    av.call(201) { it.number() } != 0)) return null
            return event.takeIf { events.auxiliary === it }
        }



        private fun canAddress(state: Snapshot): Boolean {
            val type = state.type
            if (type != FM && type != AM && type != LW && type != DAB && type != CD_DA) return false
            return state.sameSession(av.events) && av.call(13) { it.bool() } && av.call(76) { it.number() } == type &&
                av.call(186) { it.number() } == NO_INTERRUPT && av.call(39, type) { it.number() } == 0 &&
                av.call(208, type) { it.number() } == 1 && state.sameSession(av.events)
        }

        private fun mainVolume(type: Int): MainVolume? {
            val marker = av.events?.volume

            if (av.call(165, 254) { it.number() } != 0 || av.call(165, type) { it.number() } != 0)
                return null
            val max = av.call(164, 0) { it.number() }
            val level = av.call(24, 0) { it.number() }
            if (max !in 1..40 || level !in 0..max) return null
            val muted = av.call(26) { it.bool() }
            if (marker !== av.events?.volume) return null
            return MainVolume(level, max, muted, marker)
        }

        private fun playback(type: Int): MediaState? {
            val event = av.events?.playback
            if (type == BT && event?.source != BT) return null
            if (av.call(208, type) { it.number() } != 1) {
                if (type == BT) av.events?.invalidateBluetooth()
                return null
            }
            val fromDisplay = type == CD_DA || type == DISC_DATA
            val displayEpoch = if (fromDisplay || type == BT) av.events?.displayEpoch else null
            val reportedTrack = if (type == BT) av.events?.bluetoothTrack else null
            val rows: List<Reading> = if (type == BT && reportedTrack == null) emptyList() else av.call(109, type) { p ->
                VendorPayload("media", "", "", av.descriptor, cached = true).query(p, mediaQuery, type)
            }
            val track = if (type == CD_DA) Track.from(rows) else null
            val dataDisc = if (type == DISC_DATA) musicDisc(rows) ?: return null else null
            val playback = if (type == CD_DA || type == DISC_DATA) {
                when (track?.transport ?: dataDisc?.transport) {
                    VehicleDecoder.DiscTransport.PLAYING -> {
                        if (track != null && track.ordinaryPlayback &&
                            av.call(66) { it.number() } != track.cdMode.code) return null
                        AudioPlayback.PLAYING
                    }
                    VehicleDecoder.DiscTransport.USER_PAUSE -> AudioPlayback.INACTIVE
                    else -> return null
                }
            } else {


                val reported = bluetoothPlayback(av.call(39, type) { it.number() })
                if (type != BT || reported == null || reported != event?.state) {
                    av.events?.invalidateBluetooth()
                    return null
                }
                reported
            }
            if (av.events?.playback !== event || (fromDisplay && av.events?.displayEpoch !== displayEpoch) ||
                (type == CD_DA && av.events?.track?.let { it != track } == true))
                return null
            val bluetooth = reportedTrack?.takeIf {
                displayEpoch === av.events?.displayEpoch && it === av.events?.bluetoothTrack &&
                    it == BluetoothTrack.from(rows)
            }
            return MediaState(type, playback, track, null, event, bluetooth, dataDisc, displayEpoch)
        }

        private fun bluetoothReady(): Boolean {
            val connected = try {
                app.allows(Manifest.permission.BLUETOOTH) &&

                    (@Suppress("DEPRECATION") BluetoothAdapter.getDefaultAdapter())?.getProfileConnectionState(BluetoothProfile.A2DP) ==
                        BluetoothProfile.STATE_CONNECTED
            } catch (caught: RuntimeException) {
                ReadTrace.failure(caught)
                false
            }
            if (!connected) av.events?.invalidateBluetooth()
            return connected
        }


        private fun permitted(link: AudioLease): Boolean {
            fun vehicleInfo(id: Int) = link.call(12, id) { it.number() }
            val gear = vehicleInfo(1)
            return (gear == 0 || gear == 2) && vehicleInfo(6) == 1 &&
                link.call(13, 5) { it.number() } == 0 && link.call(13, 6) { it.number() } == 0 &&
                vehicleInfo(8) == 0
        }



        private fun viewsAllowed() = vehicle?.call(13, 7) { it.number() } == 0

        private fun readCdTracks(state: Snapshot): List<CdTrack> {
            val current = state.media?.track ?: return emptyList()
            if (!state.currentDisc(av.events)) return emptyList()

            val tracks = av.call(AV_TX_GET_AUDIO_LIST, CD_DA, AV_LIST_CD_TRACKS) { it.cdTracks(current.count) }
            return if (vehicle != null && viewsAllowed() && permitted(vehicle) && state.currentDisc(av.events))
                tracks else emptyList()
        }



        private fun passiveUsb(): MediaState? {
            val events = av.events ?: return null
            val event = events.playback?.takeIf { it.source == USB_AUDIO } ?: return null
            val track = events.usbTrack ?: return null
            val epoch = events.displayEpoch ?: return null
            if (av.call(208, USB_AUDIO) { it.number() } != 1) return null
            val reported = when (av.call(39, USB_AUDIO) { it.number() }) {
                0, 2 -> AudioPlayback.PLAYING
                1 -> AudioPlayback.INACTIVE
                else -> return null
            }
            if (reported != event.state) return null
            return MediaState(USB_AUDIO, reported, null, track, event, null, null, epoch)
                .takeIf { it.sameUsb(events) }
        }

        private fun capabilities(state: Snapshot, started: Long, list: RadioList? = null): AudioStatus {
            val commands = EnumSet.noneOf(AudioCommand::class.java)
            val denied = when {
                state.blocked != null -> state.blocked
                !app.allows(My16Ada.VEHICLE_RW) -> "未获厂商权限，仅可读取"
                vehicle == null -> "车辆服务未连接，仅可读取"
                !permitted(vehicle) -> "驻车、车速或操作限制条件不满足"
                SystemClock.elapsedRealtime() - started > MAX_SNAPSHOT_MS -> "状态读取耗时过长，请刷新"
                else -> null
            }
            val bt = state.type == BT && state.sameSession(av.events) && bluetoothReady()
            val tunerBrowse = if (state.type == LW) state.currentAnalogue(av.events) &&
                (state.station?.stations != null || state.station?.bank != null) else state.station != null
            val browse = denied == null && (tunerBrowse ||
                state.currentDisc(av.events) || state.media?.sameUsb(av.events) == true ||
                (bt && state.media?.sameBluetooth(av.events, requireTrack = true) == true)) && viewsAllowed()
            val cdTracks = if (browse && state.type == CD_DA) readCdTracks(state) else emptyList()
            val programs = if (denied == null && state.type == DAB) readDabPrograms(state, started) else emptyList()
            val hdPrograms = if (browse && state.currentHd(av.events))
                state.station?.hd?.programs().orEmpty() else emptyList()
            var entries: List<AudioPreset> = emptyList()
            var readable = false
            var stations: List<AudioStation> = emptyList()
            var hdStations: List<HdStation> = emptyList()
            var lwCodes: List<Int> = emptyList()
            var stationsReadable = false
            val active = denied == null && canAddress(state)
            val reason = when {
                denied != null -> denied
                SystemClock.elapsedRealtime() - started > MAX_SNAPSHOT_MS -> "状态读取耗时过长，请刷新"
                state.type == DAB -> "当前数字广播仅供读取"
                state.type == CD_DA -> "CD 仅供查看，原厂切曲可能恢复播放"
                else -> {
                    if (state.station != null) {
                        val radio = state.station
                        val analogue = active && state.currentAnalogue(av.events)
                        if (active && state.currentStep(av.events)) {
                            commands.add(AudioCommand.TUNE_UP)
                            commands.add(AudioCommand.TUNE_DOWN)
                        }
                        if (radio.band != LW && analogue) {
                            commands.add(AudioCommand.REQUEST_SIGNAL)
                        }
                        val sameTuner = browse && state.currentListTuner(av.events)
                        readable = sameTuner && (radio.ordinary || hdPrograms.isNotEmpty()) && currentPresets(radio)
                        stationsReadable = sameTuner && radio.stations != null && radio.stations === av.events?.stationList &&
                            (radio.band != LW || analogue)
                        if (list == RadioList.PRESETS && readable) {
                            readable = viewsAllowed() && currentPresets(radio)
                            if (readable) entries = Collections.unmodifiableList(
                                requireNotNull(radio.bank).entries.map { it.copy() })
                        } else if (list == RadioList.STATIONS && stationsReadable) {
                            val cache = readStations(radio)
                            stationsReadable = cache != null && vehicle != null && viewsAllowed() && permitted(vehicle) &&
                                radio.stations === av.events?.stationList && state.currentListTuner(av.events) &&
                                SystemClock.elapsedRealtime() - started <= MAX_SNAPSHOT_MS
                            if (stationsReadable && cache != null) {
                                stations = cache.analogue
                                hdStations = cache.hd
                                lwCodes = cache.lwCodes
                            }
                        }
                    }
                    when {
                        state.type == LW && list == RadioList.PRESETS && readable -> "长波预设缓存仅供查看"
                        state.type == LW && list == RadioList.STATIONS && stationsReadable ->
                            "长波缓存仅供查看。按当前音源归类；原始记录未逐页标频段"
                        state.type == LW && AudioCommand.TUNE_UP in commands -> "长波仅限停车后单步调台"
                        state.type == LW -> "等待当前长波的普通播放状态"
                        state.station != null && !browse -> "查看受限，电台列表与文字不可用"
                        list == RadioList.PRESETS && entries.isNotEmpty() -> "预设缓存仅供查看"
                        list == RadioList.STATIONS && stationsReadable -> "电台缓存仅供查看"
                        state.station?.hd != null -> "当前 HD 节目列表仅供读取"
                        state.station != null && av.events == null -> "未登记音响回调，无法确认调频结果"
                        AudioCommand.TUNE_UP in commands -> "仅限停车后单步调频"
                        state.station != null && active && state.station.ordinary && av.events?.radio == null ->
                            "等待原厂电台通知，收到后请刷新音源"
                        state.station != null && AudioCommand.TUNE_UP !in commands -> "等待同源、普通播放的调谐器回读"
                        state.type == USB_AUDIO && !browse -> "查看受限，USB 曲目信息不可用"
                        state.type == USB_AUDIO -> "USB 曲目通知仅供查看"
                        state.station != null && !readable && !stationsReadable -> "等待当前波段的完整电台或预设列表"
                        list == RadioList.PRESETS -> "未取得完整可用的预设"
                        state.type == BT && !bt -> "蓝牙音频连接未确认"
                        state.type == BT -> "蓝牙音频已连接。原厂可能延迟执行，切源和播放控制不可用"
                        state.type == AUX_AUDIO -> "AUX 当前仅供读取，请在原车机切换音源"
                        else -> "仅限已安全停车后操作"
                    }
                }
            }
            val media = state.media.takeIf {
                when (state.type) {
                    BT -> bt && state.sameSession(av.events) && it?.sameBluetooth(av.events, requireTrack = false) == true &&
                        SystemClock.elapsedRealtime() - started <= MAX_SNAPSHOT_MS
                    CD_DA, DISC_DATA -> state.sameSession(av.events)
                    USB_AUDIO -> browse && state.sameSession(av.events) && it?.sameUsb(av.events) == true &&
                        SystemClock.elapsedRealtime() - started <= MAX_SNAPSHOT_MS
                    else -> true
                }
            }
            val current = state.currentSource && state.source != null && state.source != AudioSource.OTHER
            val ipod = state.ipod?.takeIf { state.sameSession(av.events) && it === av.events?.ipod }
            val usbInfo = media?.usbInfo.takeIf { current }


            val fresh = current && SystemClock.elapsedRealtime() - started <= MAX_SNAPSHOT_MS
            val btTrack = if (fresh && browse && media?.sameBluetooth(av.events, requireTrack = true) == true)
                media.bluetooth else null
            val volume = state.volume?.takeIf {
                fresh && state.sameSession(av.events) && it.event === av.events?.volume &&
                    (state.ipod == null || ipod != null)
            }
            val showText = fresh && state.type == FM && active && browse && state.station?.canRequestText == true &&
                viewsAllowed() && state.currentAnalogue(av.events)
            val showNames = when (state.type) {
                FM -> showText && state.currentPs(av.events)
                DAB -> fresh && programs.isNotEmpty() && state.currentDab(av.events)
                else -> false
            }
            if (showText) {
                if (showNames) commands.add(AudioCommand.REQUEST_STATION_NAME)
                commands.add(AudioCommand.REQUEST_RADIO_TEXT_A)
                commands.add(AudioCommand.REQUEST_RADIO_TEXT_B)
            }
            val station = state.station.takeIf { current }
            val detail = if (state.type == USB_AUDIO && browse && usbInfo == null) "等待当前曲目通知" else reason
            return AudioStatus(state.source, station?.frequency, Collections.unmodifiableSet(commands), detail,
                media?.playback,
                media?.track?.number ?: usbInfo?.displayed ?: btTrack?.number
                    ?: media?.dataDisc?.displayedTrack ?: ipod?.number,
                media?.track?.count ?: btTrack?.count,
                volume?.level, volume?.max, volume?.muted,
                station?.takeIf { it.ordinary || hdPrograms.isNotEmpty() }?.slot,
                entries, readable, stations, stationsReadable,
                auxConnected = state.auxiliary?.connected, currentSource = current,
                radio = station?.reception, dab = state.dab?.reception.takeIf { current },
                radioStatus = state.tuner?.radioStatus.takeIf { current },
                dabStatus = state.tuner?.dabStatus.takeIf { current },
                canShowStationNames = showNames, canShowRadioText = showText,
                dabPrograms = if (showNames) programs else emptyList(),
                hdPrograms = hdPrograms, hdStations = hdStations, lwStationCodes = lwCodes,
                usb = usbInfo?.let { UsbPlayback(null, it.durationMs, null, null, emptyList(), it.physicalFolderTrackNumber) },
                cdTracks = if (fresh && active && state.currentDisc(av.events)) cdTracks else emptyList(),
                cdMode = media?.track?.cdMode.takeIf { current },
                cdMedium = media?.track?.medium.takeIf { current }, dataDisc = media?.dataDisc,
                usbFileType = usbInfo?.fileType, usbMode = usbInfo?.mode,
                usbPortNumber = usbInfo?.port, usbTagFormat = usbInfo?.tagFormat,
                usbValidUntilElapsedMillis = usbInfo?.validUntil)
        }

        private fun result(state: Snapshot, status: AudioStatus): AudioResult {
            previous = state
            last = status
            return AudioResult(DataState.OK, status.detail, status)
        }

        private fun issue(command: AudioCommand, before: Snapshot): Boolean {
            val type = before.type
            if (!command.directRequest) return false
            if (type == CD_DA) return false
            if (before.connection !== av.events?.connection) return false
            return when (command) {


                AudioCommand.FM, AudioCommand.AM, AudioCommand.CD, AudioCommand.AUX,
                AudioCommand.BLUETOOTH, AudioCommand.SEEK_DOWN, AudioCommand.SEEK_UP,
                AudioCommand.PAUSE, AudioCommand.RESUME -> false
                AudioCommand.TUNE_DOWN, AudioCommand.TUNE_UP ->
                    (type == FM || type == AM || type == LW) && before.currentStep(av.events) &&
                        av.call(AV_TX_TUNE, type, if (command == AudioCommand.TUNE_UP) 0 else 1, write = true) { it.bool() }
                AudioCommand.CD_REPEAT_TRACK, AudioCommand.CD_SHUFFLE_ALL, AudioCommand.CD_NORMAL,
                AudioCommand.SELECT_PRESET, AudioCommand.SELECT_STATION, AudioCommand.SELECT_HD_PROGRAM,
                AudioCommand.SELECT_DAB_PROGRAM, AudioCommand.SELECT_CD_TRACK -> false

                AudioCommand.REQUEST_SIGNAL ->
                    (type == FM || type == AM) && av.call(AV_TX_REQUEST_RADIO_SIGNAL, write = true) { it.bool() }
                AudioCommand.REQUEST_STATION_NAME, AudioCommand.REQUEST_RADIO_TEXT_A,
                AudioCommand.REQUEST_RADIO_TEXT_B -> {
                    val radio = before.station ?: return false

                    val kind = command.textKind ?: return false
                    type == FM && radio.canRequestText && vehicle != null && permitted(vehicle) &&
                        canAddress(before) && viewsAllowed() && before.currentAnalogue(av.events) &&
                        av.call(AV_TX_REQUEST_RADIO_TEXT, FM, radio.frequency, kind, write = true) { it.bool() }
                }
                AudioCommand.NEXT_TRACK, AudioCommand.PREVIOUS_TRACK -> false

                AudioCommand.VOLUME_DOWN, AudioCommand.VOLUME_UP -> false
            }
        }

        private fun changed(command: AudioCommand, before: Snapshot, after: Snapshot): Boolean {
            if (after.blocked != null || before.connection !== after.connection) return false
            val old = before.station ?: return false
            val now = after.station ?: return false
            if (command == AudioCommand.REQUEST_SIGNAL || command.textKind != null) {
                val pending = reception ?: return false
                if (before.transport !== after.transport || old.analogueEpoch == null ||
                    old.analogueEpoch !== now.analogueEpoch || !after.currentAnalogue(av.events)) return false
                if (pending.textKind == 0 && (!before.currentPs(av.events) || !after.currentPs(av.events)))
                    return false
                return pending === av.events?.reception && pending.textKind == command.textKind &&
                    pending.response != null &&
                    old.band == now.band && now.ordinary && old.frequency == now.frequency &&
                    old.slot == now.slot && old.reception?.rds == now.reception?.rds
            }
            if (command.isTuneStep) {
                val event = av.events?.radio ?: return false
                if (!after.currentAnalogue(av.events) || (old.analogueEpoch == null && old.initialFm == null) ||
                    event === priorRadio || event.tunedAt <= issuedAt || event.band != now.band ||
                    now.band != old.band || event.frequency != now.frequency || old.frequency == now.frequency)
                    return false

                return before.transport === after.transport &&
                    (now.frequency > old.frequency) == (command == AudioCommand.TUNE_UP)
            }
            return false
        }

        fun process(command: AudioCommand?): AudioResult = try {
            perform(command)
        } finally {
            val events = av.events
            if (events != null && reception != null && events.reception === reception) events.reception = null
        }

        private fun refreshNarrowFmPs(state: Snapshot): Snapshot {
            val tuner = state.tuner ?: return state
            val station = tuner.station ?: return state
            val events = av.events ?: return state
            val car = vehicle


            val setting = try {
                if (state.type == FM && state.blocked == null && station.psReportedOn && state.currentAnalogue(events) &&
                    car != null && app.allows(My16Ada.VEHICLE_RW) && permitted(car) && viewsAllowed() &&
                    state.currentAnalogue(events) && SystemClock.elapsedRealtime() - started < MAX_SNAPSHOT_MS) {
                    av.call(AV_TX_READ_FM_PS, 0) { p ->
                        VendorPayload("hu.av.79.0", "", "", av.descriptor).query(p, fmPsQuery, 0).singleOrNull()
                    }
                } else null
            } catch (e: RemoteException) {
                ReadTrace.failure(e)
                null
            } catch (e: RuntimeException) {
                ReadTrace.failure(e)
                null
            }
            events.onPsSetting(setting.takeIf { state.currentAnalogue(events) })
            val epoch = events.psEpoch.takeIf { station.psReportedOn && state.currentAnalogue(events) }
            return state.copy(tuner = tuner.copy(station = station.copy(psEpoch = epoch)))
        }

        private fun perform(command: AudioCommand?): AudioResult {
            val statusRead = command == null && request.list == null
            val initial = snapshot(allowUsb = statusRead)
            val before = if (statusRead && fmOnly) refreshNarrowFmPs(initial) else initial
            if (request.list != null && (before != previous || !accepts(command, request)))
                return AudioResult(DataState.DENIED, "音源、频率或列表已变化，请刷新")


            if (command == null && before.station?.initialFm != null && before != snapshot())
                return AudioResult(DataState.WAITING, "两次 FM 读数不一致，请刷新音源")
            val status = capabilities(before, started, request.list)
            if (request.list != null && (before != snapshot() || !status.canRead(request.list)))
                return AudioResult(DataState.DENIED, "电台状态或许可已变化，请刷新")
            if (command == null) return result(before, status)
            if (request.list != null || before != previous || !accepts(command, request) ||
                command !in status.available || snapshot() != before)
                return AudioResult(DataState.DENIED, "状态或操作许可已变化，未执行，请刷新")
            val accepted = issue(command, before)
            request.recordVendorReply(accepted)
            if (!accepted) return AudioResult(DataState.DENIED, "操作条件已变化，未发送；请刷新")

            var matching: Snapshot? = null
            var response: AudioEvents.Reception.Response? = null
            val pending = reception
            for (delay in longArrayOf(80, 160, 260, 400, 600, 800, 300)) {
                if (!request.awaitReadback(delay)) break
                val observed = SystemClock.elapsedRealtime()
                if (pending != null && av.events?.reception !== pending) break
                val current = pending?.response
                if (pending != null && current == null) {
                    checkLive(av)
                    continue
                }
                val after = snapshot()
                val matches = changed(command, before, after)
                val earlier = matching


                val sameReadback = earlier != null && (after == earlier ||
                    command == AudioCommand.REQUEST_SIGNAL &&
                    after == earlier.copy(volume = earlier.volume?.copy(event = after.volume?.event)))
                if (matches && sameReadback && response === current) {
                    val statusAfter = capabilities(after, observed)
                    if (command.isTuneStep &&
                        (!canAddress(after) || !changed(command, before, after) ||
                            AudioCommand.TUNE_UP !in statusAfter.available)) break
                    if (pending == null) return result(after, statusAfter)
                    if (current != null && command in statusAfter.available && pending === av.events?.reception &&
                        current === pending.response) {
                        if (!changed(command, before, after) ||
                            (pending.textKind != null && (!statusAfter.canShowRadioText ||
                                current.receipt?.superseded != false)) ||
                            (pending.textKind == 0 && !statusAfter.canShowStationNames)) break
                        val confirmed = when (pending.textKind) {
                            null -> statusAfter.copy(tuner = current.signal)
                            0 -> statusAfter.copy(programService = current.text, textReceipt = current.receipt)
                            1 -> statusAfter.copy(radioTextA = current.text, textReceipt = current.receipt)
                            2 -> statusAfter.copy(radioTextB = current.text, textReceipt = current.receipt)
                            else -> break
                        }
                        return result(after, confirmed)
                    }
                    break
                }
                response = current
                matching = after.takeIf { matches }
            }
            return AudioResult(DataState.WAITING, "未收到相符的目标状态回读，请刷新")
        }
    }
}
