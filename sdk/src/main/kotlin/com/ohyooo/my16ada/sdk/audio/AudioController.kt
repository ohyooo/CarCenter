
package com.ohyooo.my16ada.sdk.audio

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.RemoteException
import android.os.SystemClock
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.FirmwareCompatibility
import com.ohyooo.my16ada.sdk.ReadTrace
import com.ohyooo.my16ada.sdk.ReadTraceBus
import com.ohyooo.my16ada.sdk.ReadTracePhase
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.headunit.HeadUnitProvider
import com.ohyooo.my16ada.sdk.vehicle.TunerDecoder
import com.ohyooo.my16ada.sdk.vehicle.VehicleDecoder
import com.ohyooo.my16ada.sdk.vehicle.VehicleProvider
import java.util.concurrent.CountDownLatch
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock


public enum class AudioCommand {
    FM, AM, BLUETOOTH, TUNE_DOWN, TUNE_UP, SEEK_DOWN, SEEK_UP,
    PAUSE, RESUME, NEXT_TRACK, PREVIOUS_TRACK, VOLUME_DOWN, VOLUME_UP, CD,
    SELECT_PRESET, SELECT_STATION, REQUEST_SIGNAL, AUX, REQUEST_STATION_NAME,
    REQUEST_RADIO_TEXT_A, REQUEST_RADIO_TEXT_B, SELECT_CD_TRACK,
    CD_REPEAT_TRACK, CD_SHUFFLE_ALL, CD_NORMAL, SELECT_DAB_PROGRAM, SELECT_HD_PROGRAM
}

internal val AudioCommand.directRequest: Boolean get() = when (this) {
    AudioCommand.TUNE_DOWN, AudioCommand.TUNE_UP, AudioCommand.REQUEST_SIGNAL,
    AudioCommand.REQUEST_STATION_NAME, AudioCommand.REQUEST_RADIO_TEXT_A,
    AudioCommand.REQUEST_RADIO_TEXT_B -> true
    else -> false
}

public enum class AudioSource {
    FM, AM, BLUETOOTH, OTHER, CD, USB, AUX, DAB, LW, DISC_DATA, IPOD, PANDORA, SXM;

    public companion object {

        public fun fromCode(type: Int): AudioSource? = if (type in 0..254) avSource(type) else null
    }
}

public enum class AudioPlayback { PLAYING, INACTIVE, FAST_FORWARD, REWIND }


public data class AudioPreset internal constructor(
    val number: Int, val frequencyKHz: Int, val multicast: Int = 0
)


public data class AudioStation internal constructor(
    val frequencyKHz: Int, internal val pi: Int,

    val tp: Boolean? = null, val ptyCode: Int? = null
)


public class CdTrack internal constructor(public val number: Int)


public enum class CdMode(internal val code: Int) { NORMAL(0), REPEAT_TRACK(1), SHUFFLE_ALL(4), SCAN(6) }


public enum class CdMedium(internal val info: Int) { CD_DA(3), CD_TEXT(5) }


public data class DataDisc(
    val displayedTrack: Int?, val fileCount: Int?, val folderCount: Int?, val mode: VehicleDecoder.DiscMode,

    val transport: VehicleDecoder.DiscTransport? = null
) {

    internal class Address(val file: Int, val folder: Int, val depth: Int, val hold: Boolean)
    private var address: Address? = null

    internal constructor(display: Int?, files: Int?, folders: Int?, mode: VehicleDecoder.DiscMode,
                         transport: VehicleDecoder.DiscTransport, address: Address?) :
        this(display, files, folders, mode, transport) {
        this.address = address
    }


    public fun matches(frame: VehicleDecoder.DataDiscPositionReading): Boolean =
        transport != null && transport == frame.transport && frame.positionMs?.let { it >= 0 } == true &&
            matchesIdentity(frame)


    public fun matchesIdentity(frame: VehicleDecoder.DataDiscPositionReading): Boolean {
        val id = address ?: return false

        val display = if (id.hold) frame.track else frame.alternateTrack
        return frame.state == DataState.OK &&
            (frame.drive == 20 || frame.drive == 27) && frame.mode == mode &&
            frame.track == id.file && frame.folder == id.folder && frame.folderLevel == id.depth &&
            fileCount != null && fileCount == frame.trackCount &&
            folderCount != null && folderCount == frame.folderCount &&
            displayedTrack != null && displayedTrack == display
    }

    internal fun conflicts(row: Reading): Boolean {
        if (row.state == DataState.INVALID) return true
        val code = row.value?.toIntOrNull()
        return when (row.id.substringAfterLast('.')) {
            "payloadPresent" -> row.value != "true"
            "type", "sub" -> code != DISC_DATA
            "info" -> code != DATA_DISC_INFO
            "disc" -> transport == null || audioDiscTransport(code) != transport
            "VideoWidth", "VideoHeight" -> code != 0
            "mode", "TrickPlay" -> code != mode.ordinal
            "DisplayTrackNo" -> code != (displayedTrack ?: 0)
            "FileNum" -> code != (fileCount ?: 0)
            "FolderNum" -> code != (folderCount ?: 0)
            "FileNo" -> address?.file?.let { it != code } == true
            "FolderNo", "CurrentFolderNo" -> address?.folder?.let { it != code } == true
            "FolderLevel" -> address?.depth?.let { it != code } == true
            "HoldSubFolder" -> address?.hold?.let { it != row.value?.toBooleanStrictOrNull() } == true
            else -> false
        }
    }
}


public data class TunerSignal(val intensity: Int, val antennaPower: Int, val antennaType: Int, val mainDb: Float)


public enum class RadioDigital(public val code: Int) { NONE(0), DATA(1), AUDIO(2), BOTH(3) }

public enum class RdsSystem(internal val code: Int) { RDS(1), RBDS(2) }


public data class RdsInfo(
    val system: RdsSystem, val piCode: Int?, val ptyCode: Int?, val ta: Boolean, val tp: Boolean
)

public data class RadioReception(
    val hdEnabled: Boolean, val hdMulticast: Int?, val digital: RadioDigital?,

    val multicastCode: Int? = hdMulticast,

    val rds: RdsInfo? = null,

    val blend: TunerDecoder.Blend? = null,

    val stereoIndicator: Boolean? = null,
    val sportsIndicator: Boolean? = null,

    val hdPtyCode: Int? = null,

    val areaPresetIndicator: Boolean? = null
)


public data class HdProgram internal constructor(val multicast: Int, internal val pi: Int)


public data class HdStation internal constructor(
    val frequencyKHz: Int, val multicasts: List<Int>, internal val pi: Int,

    val ptyByMulticast: Map<Int, Int> = emptyMap()
)


public data class DabService(val ensembleId: Int, val serviceId: Int, val componentId: Int)


public data class DabProgram internal constructor(val service: DabService, val name: String?) {
    private var reportedTp: Boolean? = null


    public val tpIndicator: Boolean? get() = reportedTp

    internal constructor(service: DabService, name: String?, tpIndicator: Boolean) : this(service, name) {
        reportedTp = tpIndicator
    }
}


public data class DabReception(
    val channelId: Int, val frequencyKHz: Int, val signalLevel: Int?, val service: DabService? = null,

    val range: TunerDecoder.DabRange? = null, val taEnabled: Boolean? = null,
    val dabLinkEnabled: Boolean? = null, val fmLinkEnabled: Boolean? = null,

    val dabLinkActive: Boolean? = null, val fmLinkIndicator: Boolean? = null,

    val presetNumber: Int? = null,

    val ptyGroup: Int? = null
)


public enum class UsbFileType { AAC, MP3, WMA }
public enum class UsbMode(internal val code: Int) {
    NORMAL(0), REPEAT_TRACK(1), REPEAT_FOLDER(2), SHUFFLE_FOLDER(3), SHUFFLE_ALL(4),
    SCAN_TRACK(5), SCAN_FOLDER(6)
}


public data class UsbSong internal constructor(val number: Int)


public data class UsbPlayback(

    val positionMs: Int?,

    val durationMs: Int?,
    val previousTrackNumber: Int? = null,
    val nextTrackNumber: Int? = null,
    val tracks: List<UsbSong> = emptyList(),

    val physicalFolderTrackNumber: Int? = null
)

public enum class IpodRepeat { TRACK, ALL }
public enum class IpodShuffle { TRACKS, ALBUMS }


public data class IpodPlayback(
    val durationMs: Int?,

    val positionEventMs: Int?,
    val repeat: IpodRepeat?,
    val shuffle: IpodShuffle?,

    val cachedArtworkPresent: Boolean? = null
)


public class BroadcastTextReceipt internal constructor(private val frequency: Int, private val at: Long) {
    @Volatile public var superseded: Boolean = false
        private set

    internal fun observe(frequency: Int, arrival: Long) {

        if (this.frequency == frequency && arrival >= at) superseded = true
    }
}


public data class AudioStatus(
    val source: AudioSource?,
    val frequencyKHz: Int?,
    val available: Set<AudioCommand>,
    val detail: String,

    val playback: AudioPlayback? = null,

    val trackNumber: Int? = null,
    val trackCount: Int? = null,
    val volume: Int? = null,
    val volumeMax: Int? = null,
    val muted: Boolean? = null,
    val currentPreset: Int? = null,
    val presets: List<AudioPreset> = emptyList(),
    val canReadPresets: Boolean = false,
    val stations: List<AudioStation> = emptyList(),
    val canReadStations: Boolean = false,
    val tuner: TunerSignal? = null,
    val auxConnected: Boolean? = null,

    val programService: String? = null,

    val currentSource: Boolean = false,
    val radio: RadioReception? = null,
    val dab: DabReception? = null,
    val usb: UsbPlayback? = null,

    val radioTextA: String? = null,
    val radioTextB: String? = null,
    val cdTracks: List<CdTrack> = emptyList(),
    val cdMode: CdMode? = null,

    val cdPositionEventMs: Int? = null,
    val usbFileType: UsbFileType? = null,
    val usbMode: UsbMode? = null,

    val dabPrograms: List<DabProgram> = emptyList(),

    val hdPrograms: List<HdProgram> = emptyList(),

    val presetValidUntilElapsedMillis: Long? = null,

    val hdStations: List<HdStation> = emptyList(),
    val cdMedium: CdMedium? = null,
    val dataDisc: DataDisc? = null,

    val canShowStationNames: Boolean = false,

    val canShowRadioText: Boolean = false,

    val ipod: IpodPlayback? = null,

    val lwStationCodes: List<Int> = emptyList(),

    val usbPortNumber: Int? = null,

    val textReceipt: BroadcastTextReceipt? = null,

    val radioStatus: TunerDecoder.RadioStatus? = null,

    val dabStatus: TunerDecoder.DabStatus? = null,

    val usbTagFormat: VehicleDecoder.Id3Format? = null,

    val usbValidUntilElapsedMillis: Long? = null
) {
    private val hasTunerReport: Boolean
        get() = radioStatus != null || dabStatus != null || frequencyKHz != null || dab != null


    public fun matchesInput(inputs: VehicleDecoder.AudioInputs): Boolean? {
        if (!currentSource || source == null || source == AudioSource.OTHER) return null

        if ((source == AudioSource.CD || source == AudioSource.DISC_DATA) && inputs.main.source == 128)
            return when (inputs.main.detail) {
                21, 25 -> false
                else -> null
            }
        val active = inputs.mainMode?.source ?: return null
        return avSource(active) == source
    }


    public fun invalidatedBy(row: Reading): Boolean = if (source == AudioSource.IPOD &&
        row.id.startsWith("hu.av.1.event.15.")) {
        true
    } else if (source == AudioSource.USB && row.id.startsWith("hu.av.1.event.15.")) {


        val deadline = usbValidUntilElapsedMillis
        deadline == null || SystemClock.elapsedRealtime() >= deadline ||
            row.callbackReceipt?.receivedAtElapsedMillis != deadline - AUDIO_TIMEOUT_MS
    } else if (source == AudioSource.DISC_DATA && row.id.startsWith("hu.av.1.event.15.")) {
        dataDisc?.conflicts(row) != false
    } else when (val key = if (hasTunerReport) row.radioKey() else row.id) {
        "hu.av.state" -> row.state != DataState.OK

        "hu.av.13" -> row.state != DataState.CACHED || row.value != "true"
        "hu.av.3.event.1" -> row.state != DataState.UNAVAILABLE
        "hu.av.3.event.1.0" -> row.state != DataState.OK || row.value != "true"
        "hu.av.76" -> row.state != DataState.OK || row.value?.toIntOrNull()?.let(::avSource) != source
        "hu.av.186" -> row.state != DataState.OK || row.value?.toIntOrNull() != NO_INTERRUPT
        "hu.av.24.0" -> volume != null && row.value?.toIntOrNull() != volume
        "hu.av.164.0" -> volumeMax != null && row.value?.toIntOrNull() != volumeMax
        "hu.av.26" -> muted != null && row.value != muted.toString()

        "hu.av.1.event.5.0", "hu.av.1.event.5.parameter.mVolume" -> volume != null
        "hu.av.1.event.1.0", "hu.av.1.event.2.0", "hu.av.1.event.10.0", "hu.av.1.event.11.0" -> true
        "hu.av.1.event.3" -> hasTunerReport
        "hu.av.1.event.3.0" -> hasTunerReport &&
            row.value?.toIntOrNull() != (radioStatus?.code ?: dabStatus?.code ?: 1)
        "hu.av.79.0", "hu.av.1.event.3.ps", "hu.av.1.event.15.ps" ->
            source == AudioSource.FM && canShowStationNames && (row.state != DataState.OK || row.value != "0")
        "hu.av.1.event.3.1" -> when (source) {
            AudioSource.FM -> row.value != "0"
            AudioSource.AM -> row.value != "1"
            AudioSource.LW -> row.value != "11"
            AudioSource.DAB -> row.value != "14"
            else -> false
        }
        "hu.av.1.event.3.2" -> (frequencyKHz ?: dab?.frequencyKHz)?.let { row.value?.toIntOrNull() != it } ?: false
        "hu.av.1.event.3.3" -> when {
            frequencyKHz != null -> row.value?.toIntOrNull()?.takeIf { it > 0 } != currentPreset
            dab?.presetNumber != null -> row.value?.toIntOrNull() != dab.presetNumber
            else -> false
        }
        "hu.av.1.event.3.channel" -> if (source == AudioSource.LW) row.value != "0" else
            radio != null && row.value?.toIntOrNull()?.takeIf { it in 0..8 } != radio.multicastCode
        "hu.av.1.event.3.digital" -> if (source == AudioSource.LW) row.value != "0" else
            radio != null && row.value?.toIntOrNull() != radio.digital?.code
        "hu.av.1.event.3.flag.9" -> radio != null && row.value != radio.hdEnabled.toString()
        "hu.av.1.event.3.blend" -> radio != null &&
            row.value?.toIntOrNull()?.let { TunerDecoder.blend(it) } != radio.blend
        "hu.av.1.event.3.parameter.mChId" -> dab != null && row.value?.toIntOrNull() != dab.channelId
        "hu.av.1.event.3.parameter.mPtyGroupId" -> dab?.ptyGroup != null &&
            row.value?.toIntOrNull() != dab.ptyGroup
        "hu.av.1.event.3.parameterPresent" -> dab?.service != null && row.value != "true"
        "hu.av.1.event.3.parameter.mBandRange" -> dab?.service != null &&
            row.value?.toIntOrNull()?.let { TunerDecoder.dabRange(it) } != dab.range
        "hu.av.1.event.3.parameter.mDabTaInterruptIndicator" -> dab != null && row.value != "false"
        "hu.av.1.event.3.parameter.mDabTaSetting" -> dab?.service != null &&
            row.value?.toBooleanStrictOrNull() != dab.taEnabled
        "hu.av.1.event.3.parameter.mDabDabLinkSetting" -> dab?.service != null &&
            row.value?.toBooleanStrictOrNull() != dab.dabLinkEnabled
        "hu.av.1.event.3.parameter.mDabDabLinkStatus" -> dab?.service != null &&
            row.value?.toBooleanStrictOrNull() != dab.dabLinkActive
        "hu.av.1.event.3.parameter.mDabFmLinkSetting" -> dab?.service != null &&
            row.value?.toBooleanStrictOrNull() != dab.fmLinkEnabled
        "hu.av.1.event.3.parameter.mDabFmLinkIndicator" -> dab?.service != null &&
            row.value?.toBooleanStrictOrNull() != dab.fmLinkIndicator
        "hu.av.1.event.3.parameter.mEnsembleId" -> dab != null && row.value?.toIntOrNull() != dab.service?.ensembleId
        "hu.av.1.event.3.parameter.mServiceId" -> dab != null && row.value?.toIntOrNull() != dab.service?.serviceId
        "hu.av.1.event.3.parameter.mServiceComponentId" -> dab != null && row.value?.toIntOrNull() != dab.service?.componentId
        "hu.av.1.event.3.hd.2" -> (canReadStations || dabPrograms.isNotEmpty() || hdPrograms.isNotEmpty() ||
            AudioCommand.TUNE_UP in available) && row.value != "false"
        "hu.av.1.event.3.hd.3", "hu.av.1.event.3.hdfm" -> hdPrograms.isNotEmpty() && row.value != "true"
        "hu.av.1.event.3.area" -> radio?.areaPresetIndicator?.let {
            row.state != DataState.OK || row.value?.toBooleanStrictOrNull() != it
        } == true || (hdPrograms.isNotEmpty() || AudioCommand.TUNE_UP in available) && row.value != "false"
        "hu.av.1.event.3.flag.7", "hu.av.1.event.3.hd.0" ->
            (hdPrograms.isNotEmpty() || AudioCommand.TUNE_UP in available) && row.value != "false"
        "hu.av.1.event.3.pi" -> (hdPrograms.isNotEmpty() && row.value?.toIntOrNull() != hdPrograms.first().pi) ||
            (radio?.rds != null && row.value?.toIntOrNull()?.takeIf { it in 1..65534 } != radio.rds.piCode)
        "hu.av.1.event.3.rds" -> source == AudioSource.FM && radio?.digital == RadioDigital.NONE &&
            radio.multicastCode == 0 && row.value?.toIntOrNull()?.takeIf { it == 1 || it == 2 } != radio.rds?.system?.code
        "hu.av.1.event.3.pty" -> when {
            radio?.rds != null -> row.value?.toIntOrNull()?.takeIf { it in 1..31 } != radio.rds.ptyCode
            radio?.hdPtyCode != null -> row.value?.toIntOrNull() != radio.hdPtyCode
            else -> false
        }
        "hu.av.1.event.3.flag.1" -> radio?.rds != null && row.value != radio.rds.ta.toString()
        "hu.av.1.event.3.flag.2" -> radio?.rds != null && row.value != radio.rds.tp.toString()
        "hu.av.1.event.3.sps" -> hdPrograms.isNotEmpty() &&
            HdFrame.mask(row.value) != hdPrograms.fold(0) { bits, item -> bits or (1 shl (item.multicast - 1)) }
        "hu.av.1.event.15.FileNo" -> source == AudioSource.BLUETOOTH && row.value?.toIntOrNull() != (trackNumber ?: 0)
        "hu.av.1.event.15.FileNum" -> source == AudioSource.BLUETOOTH && row.value?.toIntOrNull() != (trackCount ?: 0)
        "hu.av.39.19" -> source == AudioSource.BLUETOOTH && playback != null &&
            bluetoothPlayback(row.value?.toIntOrNull()) != playback
        "hu.av.208.19" -> source == AudioSource.BLUETOOTH && playback != null && row.value != "1"
        "hu.av.232", "hu.av.39.40" -> source == AudioSource.IPOD && row.value != "0"
        "hu.av.208.40" -> source == AudioSource.IPOD && row.value != "1"
        "hu.av.1.event.16.0" -> (source == AudioSource.IPOD && row.value == "40") ||
            (source == AudioSource.CD && row.value == "15") ||
            (source == AudioSource.DAB && row.value == "14") || (source == AudioSource.USB && row.value == "2")
        "hu.av.1.event.16.1" -> (source == AudioSource.CD && row.value == "0") ||
            (canReadPresets && row.value == "3") || (canReadStations && row.value == "6")
        "hu.av.1.event.15", "hu.av.1.event.15.payloadPresent" ->
            (row.id.endsWith(".15") || row.value != "true") &&
                (source == AudioSource.CD || source == AudioSource.BLUETOOTH ||
                    source == AudioSource.DISC_DATA || source == AudioSource.USB || source == AudioSource.DAB ||
                    source == AudioSource.IPOD || hasTunerReport)
        "hu.av.1.event.15.type" -> (source == AudioSource.BLUETOOTH && row.value?.toIntOrNull() != BT) ||
            (source == AudioSource.CD && row.value?.toIntOrNull() != CD_DA)
        "hu.av.1.event.15.disc" -> source == AudioSource.CD && when (playback) {
            AudioPlayback.PLAYING -> row.value != "3"
            AudioPlayback.INACTIVE -> row.value != "4"
            else -> true
        }
        "hu.av.96" -> (source == AudioSource.CD && row.value?.toIntOrNull() != AUDIO_DISC_READY) ||
            (source == AudioSource.DISC_DATA && row.value?.toIntOrNull() != DATA_DISC_READY)
        "hu.av.1.event.15.info" -> source == AudioSource.CD && row.value?.toIntOrNull() != cdMedium?.info
        "hu.av.1.event.15.sub" -> source == AudioSource.CD && row.value?.toIntOrNull() != CD_DA
        "hu.av.1.event.15.mode", "hu.av.66" -> source == AudioSource.CD && row.value?.toIntOrNull() != cdMode?.code
        "hu.av.1.event.15.TrackNo" -> source == AudioSource.CD && row.value?.toIntOrNull() != trackNumber
        "hu.av.1.event.15.TrackNum" -> source == AudioSource.CD && row.value?.toIntOrNull() != trackCount
        "hu.av.1.event.15.UpdateBrowsingStatus", "hu.av.3.event.15.UpdateBrowsingStatus" ->
            source == AudioSource.BLUETOOTH && row.value != "false"
        else -> row.id.startsWith("hu.av.131.event.1.") ||
            (row.state == DataState.INVALID && row.id.startsWith("hu.av.1.event.")) ||
            (dabPrograms.isNotEmpty() && row.interruptsDabList(key)) ||
            ((frequencyKHz != null || dab != null) && row.interruptsRadio(key))
    }
}


public enum class AudioRefreshIo { CALLING, BINDER_RETURNED }

public data class AudioResult(val state: DataState, val detail: String, val status: AudioStatus? = null)


public class AudioController internal constructor(private val app: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var live = false
    private var head: HeadUnitProvider? = null
    private var vehicle: VehicleProvider? = null
    private var ready: AudioSession? = null
    private var pending: AudioRequest? = null
    private var listener: ((AudioResult) -> Unit)? = null
    private var refreshIoListener: ((AudioRefreshIo) -> Unit)? = null
    private val timeout = Runnable { pending?.let { finish(it, null, it.timeout()) } }

    internal fun start(headUnit: HeadUnitProvider?, vehicleInfo: VehicleProvider?) {
        stop()
        live = true
        head = headUnit
        vehicle = vehicleInfo
    }

    internal fun stop() {
        cancelPending()
        live = false
        head = null
        vehicle = null
    }


    public fun refresh(callback: (AudioResult) -> Unit): Boolean = submit(null, callback)


    public fun refresh(onIo: (AudioRefreshIo) -> Unit, callback: (AudioResult) -> Unit): Boolean =
        submit(null, callback, onIo = onIo)


    public fun soundChanges(sinceElapsedMillis: Long): SoundChanges? {
        check(Looper.myLooper() === main.looper)
        if (!live || sinceElapsedMillis < 0) return null
        val lease = head?.audioLease() ?: return null
        val changes = lease.events?.soundChanges(sinceElapsedMillis) ?: return null
        return changes.takeIf { lease.current() }
    }


    public fun refreshPresets(callback: (AudioResult) -> Unit): Boolean = submit(null, callback, RadioList.PRESETS)


    public fun selectPreset(preset: AudioPreset, callback: (AudioResult) -> Unit): Boolean = rejected("selectPreset", "disabled")


    public fun refreshStations(callback: (AudioResult) -> Unit): Boolean = submit(null, callback, RadioList.STATIONS)


    public fun selectStation(station: AudioStation, callback: (AudioResult) -> Unit): Boolean = rejected("selectStation", "disabled")


    public fun selectHdProgram(program: HdProgram, callback: (AudioResult) -> Unit): Boolean = rejected("selectHdProgram", "disabled")


    public fun selectDabProgram(program: DabProgram, callback: (AudioResult) -> Unit): Boolean = rejected("selectDabProgram", "disabled")


    public fun selectCdTrack(track: CdTrack, callback: (AudioResult) -> Unit): Boolean = rejected("selectCdTrack", "disabled")


    public fun execute(command: AudioCommand, callback: (AudioResult) -> Unit): Boolean = submit(command, callback)


    public fun observationInvalidated(): Boolean {
        check(Looper.myLooper() === main.looper)
        return ready?.observationInvalidated() != false
    }


    public fun cancelPending() {
        check(Looper.myLooper() === main.looper)
        pending?.let {
            it.traceEnd(ReadTracePhase.CANCELLED, null)
            it.cancel()
        }
        main.removeCallbacks(timeout)
        ready = null
        pending = null
        listener = null
        refreshIoListener = null
    }

    private fun postRefreshIo(request: AudioRequest, phase: AudioRefreshIo) {
        main.post {
            if (pending === request && !request.cancelled && !request.expired) refreshIoListener?.invoke(phase)
        }
    }

    private fun rejected(action: String, reason: String): Boolean {
        ReadTraceBus.report("audio.$action", ReadTracePhase.NOT_SENT, 0L, DataState.UNAVAILABLE,
            request = action, response = reason)
        return false
    }

    private fun submit(
        command: AudioCommand?, callback: (AudioResult) -> Unit, list: RadioList? = null,
        onIo: ((AudioRefreshIo) -> Unit)? = null
    ): Boolean {
        check(Looper.myLooper() === main.looper)
        val action = command?.name ?: list?.name ?: "refresh"
        if (!live) return rejected(action, "closed")
        if (pending != null) return rejected(action, "busy")
        if (command?.directRequest == false) return rejected(action, "not_direct")
        val request = AudioRequest(list, if (onIo == null) null else ::postRefreshIo)
        val session = if (command == null && list == null) {
            head?.audioLease()?.let {
                AudioSession(app, it, vehicle?.audioLease(), head?.auxiliaryLease(), vehicle?.dabLease(),
                    fmOnly = head?.fmOnly == true)
            }
        } else ready?.takeIf { it.accepts(command, request) } ?: return rejected(action, "refresh_required")
        ready = null
        pending = request
        request.traceStart(action)
        listener = callback
        refreshIoListener = onIo
        main.postDelayed(timeout, AUDIO_TIMEOUT_MS)
        try {
            worker.execute {
                val result = try {
                    when {
                        !FirmwareCompatibility.vendorSupported -> AudioResult(DataState.UNSUPPORTED, "固件不匹配")
                        session == null -> AudioResult(DataState.UNAVAILABLE, "原厂音响服务未连接")
                        else -> session.run(request, command)
                    }
                } catch (e: Exception) {
                    ReadTrace.failure(e)
                    when {
                        request.issued -> AudioResult(DataState.WAITING, "请求结果未确认，请刷新，SDK 不重发")
                        e is SecurityException -> AudioResult(DataState.DENIED, "音响权限不足或服务身份不符")
                        e is RemoteException -> AudioResult(DataState.UNAVAILABLE, "原厂服务连接失效")
                        e is IllegalArgumentException -> AudioResult(DataState.INVALID, "音响服务返回格式异常")
                        else -> AudioResult(DataState.ERROR, "音响服务读取失败")
                    }
                }
                if (!request.cancelled) main.post { finish(request, session, result) }
            }
        } catch (caught: RejectedExecutionException) {
            ReadTrace.failure(caught)
            request.traceEnd(ReadTracePhase.NOT_SENT, DataState.ERROR)
            cancelPending()
            return false
        }
        return true
    }

    private fun finish(request: AudioRequest, session: AudioSession?, result: AudioResult) {
        if (pending !== request) return
        val callback = listener
        val checked = if (request.expired) result else session?.beforeDelivery(result) ?: result
        val expired = request.expired
        val observed = if (expired) request.timeout() else checked
        request.traceEnd(if (expired) ReadTracePhase.TIMEOUT else ReadTracePhase.FINISH,
            if (request.vendorReply == false) DataState.DENIED else observed.state)
        cancelPending()

        if (observed.state == DataState.OK && observed.status != null) ready = session
        val delivered = when (request.vendorReply) {
            false -> AudioResult(DataState.DENIED, "原厂服务返回拒绝；未确认设备动作，SDK 不重发")
            true -> if (observed.state == DataState.OK) observed else
                observed.copy(detail = "原厂服务已受理，但设备动作未确认。${observed.detail}")
            null -> observed
        }
        callback?.invoke(delivered)
    }

    private companion object {

        val worker = ThreadPoolExecutor(0, 1, 5, TimeUnit.SECONDS, SynchronousQueue(),
            { task -> Thread(task, "MY16ADA-Audio").apply { isDaemon = true } })
    }
}

internal const val AUDIO_TIMEOUT_MS = 5000L

internal enum class RadioList { PRESETS, STATIONS }

internal class AudioRequest(val list: RadioList?,
    private var io: ((AudioRequest, AudioRefreshIo) -> Unit)? = null
) {

    private var action: String? = null
    private var started = 0L
    fun traceStart(name: String) {
        action = name
        started = SystemClock.elapsedRealtimeNanos()
        ReadTraceBus.report("audio.$name", ReadTracePhase.START, started, request = name)
    }

    fun traceEnd(phase: ReadTracePhase, state: DataState?) {
        val name = action ?: return
        action = null
        ReadTraceBus.report("audio.$name", phase, started, state, request = name,
            response = "issued=$issued vendor_reply=$vendorReply result=${state ?: phase}")
    }


    fun takeIoObserver() = io.also { io = null }
    private val deadline = SystemClock.elapsedRealtime() + AUDIO_TIMEOUT_MS
    private val cancellation = CountDownLatch(1)
    private val stateLock = ReentrantLock()
    val cancelled: Boolean get() = cancellation.count == 0L
    @Volatile var issued = false
        private set

    @Volatile var vendorReply: Boolean? = null
        private set
    fun recordVendorReply(accepted: Boolean): Unit = stateLock.withLock {
        if (issued && !cancelled && !expired) vendorReply = accepted
    }
    val expired: Boolean get() = SystemClock.elapsedRealtime() >= deadline

    fun awaitReadback(delay: Long): Boolean {
        val remaining = deadline - SystemClock.elapsedRealtime()
        return remaining > 0 && !cancellation.await(minOf(delay, remaining), TimeUnit.MILLISECONDS) && !expired
    }

    fun claim(): Unit = stateLock.withLock {
        check(!cancelled && !expired && !issued)
        issued = true
    }
    fun cancel(): Unit = stateLock.withLock { cancellation.countDown() }
    fun timeout(): AudioResult = stateLock.withLock {
        cancel()
        return if (issued) AudioResult(DataState.WAITING, "请求超时，是否送达或执行未确认，SDK 不重发")
            else AudioResult(DataState.UNAVAILABLE, "读取超时，未发送操作")
    }
}
