
package com.ohyooo.my16ada.sdk.audio

import android.os.Parcel
import android.os.SystemClock
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.My16Ada
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.headunit.bool
import com.ohyooo.my16ada.sdk.headunit.number
import com.ohyooo.my16ada.sdk.headunit.string16
import com.ohyooo.my16ada.sdk.vehicle.TunerDecoder
import com.ohyooo.my16ada.sdk.vehicle.VehicleDecoder
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal const val USB_AUDIO = 2
internal const val LW = 11
internal const val DAB = 14
internal const val CD_DA = 15

internal const val AUDIO_DISC_READY = 2
internal const val DISC_DATA = 16
internal const val DATA_DISC_READY = 5
internal const val DATA_DISC_INFO = 6
internal const val BT = 19
internal const val AUX_AUDIO = 37
internal const val IPOD = 40
internal const val SXM = 42

private const val RADIO_PREFIX = "hu.av.1.event.3."
private const val DISPLAY_PREFIX = "hu.av.1.event.15."


internal fun Reading.radioKey(): String =
    if (id.startsWith(DISPLAY_PREFIX) && id != DISPLAY_PREFIX + "type" && id != DISPLAY_PREFIX + "payloadPresent")
        id.replaceFirst(DISPLAY_PREFIX, RADIO_PREFIX) else id


internal fun Reading.interruptsRadio(key: String = id): Boolean = when (key) {
    "hu.av.1.event.3.0" -> value != "1"
    "hu.av.1.event.3.diag" -> value != "0"
    "hu.av.1.event.3.scan", "hu.av.1.event.3.flag.3", "hu.av.1.event.3.flag.5",
    "hu.av.1.event.3.flag.6", "hu.av.1.event.3.dab.2", "hu.av.1.event.3.dab.3",
    "hu.av.1.event.3.dab.4" -> value != "false"
    else -> false
}

private const val AV_DATA = "com.mitsubishielectric.ada.appservice.avapservice.data."
private val dabListVeto = listOf("parameter.mDabTaInterruptIndicator", "parameter.mDabDabLinkSetting",
    "parameter.mDabDabLinkStatus", "parameter.mDabFmLinkSetting", "parameter.mDabFmLinkIndicator",
    "parameter.mUpdateEnsList", "parameter.mUpdateSrvList")

internal fun Reading.interruptsDabList(key: String): Boolean = value != "false" &&
    key.startsWith(RADIO_PREFIX) && key.removePrefix(RADIO_PREFIX) in dabListVeto


internal inline fun fmRds(field: (String) -> String?): RdsInfo? {
    if (field("channel") != "0" || field("digital") != "0" ||
        field("area") != "false" || field("hd.0") != "false") return null
    val system = when (field("rds")) {
        "1" -> RdsSystem.RDS
        "2" -> RdsSystem.RBDS
        else -> return null
    }
    return RdsInfo(system, field("pi")?.toIntOrNull()?.takeIf { it in 1..65534 },
        field("pty")?.toIntOrNull()?.takeIf { it in 1..31 },
        field("flag.1")?.toBooleanStrictOrNull() ?: return null,
        field("flag.2")?.toBooleanStrictOrNull() ?: return null)
}


internal data class HdFrame(val frequency: Int, val multicast: Int, val pi: Int, val mask: Int) {
    fun programs(): List<HdProgram> = java.util.Collections.unmodifiableList(
        (1..8).filter { mask and (1 shl (it - 1)) != 0 }.map { HdProgram(it, pi) })

    companion object {

        fun mask(value: String?): Int? {
            val sps = value?.split(',') ?: return null
            if (sps.size != 7) return null
            var bits = 1
            for ([index, flag] in sps.withIndex()) when (flag) {
                "true" -> bits = bits or (2 shl index)
                "false" -> Unit
                else -> return null
            }
            return bits
        }


        fun from(rows: List<Reading>, prefix: String): HdFrame? {
            fun field(key: String): String? {
                val id = prefix + key
                return rows.firstOrNull { it.id == id }?.value
            }
            if (field("1") != "0" || field("digital") != "3" || field("flag.9") != "true" ||
                field("hdfm") != "true" || field("hd.3") != "true" || field("hd.2") != "false" ||
                field("hd.0") != "false" || field("area") != "false" || field("flag.7") != "false") return null
            val bits = mask(field("sps")) ?: return null
            val number = field("channel")?.toIntOrNull() ?: return null
            val frequency = field("2")?.toIntOrNull() ?: return null
            val pi = field("pi")?.toIntOrNull() ?: return null
            if (number !in 1..8 || bits and (1 shl (number - 1)) == 0 || pi !in 0..65535 ||
                frequency <= 65535 || frequency % 10 != 0 || frequency / 10 >= 65535) return null
            return HdFrame(frequency, number, pi, bits)
        }
    }
}


internal inline fun noTunerInterrupt(field: (String) -> String?): Boolean =
    field("scan") == "false" && field("diag") == "0" &&
        field("flag.3") == "false" && field("flag.5") == "false" && field("flag.6") == "false" &&
        field("dab.2") == "false" && field("dab.3") == "false" && field("dab.4") == "false"


internal data class DabFrame(val reception: DabReception, val ordinary: Boolean) {
    fun sameGroup(other: DabFrame?): Boolean = other != null && reception.service != null &&
        reception.channelId == other.reception.channelId && reception.frequencyKHz == other.reception.frequencyKHz &&
        reception.service.ensembleId == other.reception.service?.ensembleId

    fun matches(other: DabFrame?): Boolean = ordinary && other?.ordinary == true &&
        sameGroup(other) && reception.service == other.reception.service &&
        reception.ptyGroup == other.reception.ptyGroup && reception.presetNumber == other.reception.presetNumber

    companion object {
        fun from(rows: List<Reading>, prefix: String): DabFrame? {
            fun field(key: String): String? {
                val id = prefix + key
                return rows.firstOrNull { it.id == id }?.value
            }
            if (field("1") != "14" || field("0") != "1" ||
                !noTunerInterrupt(::field) || field("parameter.mDabTaInterruptIndicator") != "false" ||
                field("parameterClass") != AV_DATA + "DabInfo") return null
            val channel = field("parameter.mChId")?.toIntOrNull() ?: return null
            val frequency = TunerDecoder.dabFrequencyKHz(channel) ?: return null
            if (field("2")?.toIntOrNull() != frequency) return null
            val ensemble = field("parameter.mEnsembleId")?.toIntOrNull()
            val service = field("parameter.mServiceId")?.toIntOrNull()
            val component = field("parameter.mServiceComponentId")?.toIntOrNull()
            val identity = if (ensemble != null && ensemble in 1..65534 &&
                service != null && service in 1..65534 && component != null && component in 0..254)
                DabService(ensemble, service, component) else null
            val signal = field("parameter.mSignalLevel")?.toIntOrNull()?.takeIf { it in 0..254 }
            val ordinary = identity != null && field("hd.2") == "false" && dabListVeto.all { field(it) == "false" }


            val reception = if (identity == null) DabReception(channel, frequency, signal) else
                DabReception(channel, frequency, signal, identity,
                    range = field("parameter.mBandRange")?.toIntOrNull()?.let { TunerDecoder.dabRange(it) },
                    taEnabled = field("parameter.mDabTaSetting")?.toBooleanStrictOrNull(),
                    dabLinkEnabled = field("parameter.mDabDabLinkSetting")?.toBooleanStrictOrNull(),
                    fmLinkEnabled = field("parameter.mDabFmLinkSetting")?.toBooleanStrictOrNull(),
                    dabLinkActive = field("parameter.mDabDabLinkStatus")?.toBooleanStrictOrNull(),
                    fmLinkIndicator = field("parameter.mDabFmLinkIndicator")?.toBooleanStrictOrNull(),
                    presetNumber = field("3")?.toIntOrNull()?.takeIf { ordinary && it in 1..12 },
                    ptyGroup = field("parameter.mPtyGroupId")?.toIntOrNull()?.takeIf { ordinary && it in 0..29 })
            return DabFrame(reception, ordinary)
        }
    }
}


internal class DabLease(private val connected: () -> Boolean) {
    class Sample(val channel: Int, val service: DabService, val arrival: Long, val epoch: Any)



    class Bank(val band: Int, val entries: List<AudioPreset>, val first: Long, val last: Long)
    private class Half(val registration: Long, val arrival: Long, val entries: List<AudioPreset>)
    private var firstPage: Half? = null
    private val stateLock = ReentrantLock()
    private var bank: Bank? = null
    private var matched: AudioEvents.ListMarker? = null
    private var lastRadioArrival = 0L

    fun acceptRadio(rows: List<Reading>, arrival: Long): Unit = stateLock.withLock {
        val half = firstPage
        val previous = bank
        firstPage = null
        bank = null
        if (arrival <= lastRadioArrival) return
        lastRadioArrival = arrival
        val receipt = rows.firstOrNull()?.callbackReceipt ?: return
        val registration = receipt.registeredAtElapsedMillis
        if (receipt.cacheOnly || !receipt.hasPayload || receipt.receivedAtElapsedMillis != arrival ||
            registration !in 1L until arrival || rows.any { it.callbackReceipt !== receipt }) return
        val prefix = "vehicle.cpu.215.callback.5.radioDisplayData."
        fun value(key: String): String? {
            val id = prefix + key
            return rows.firstOrNull { it.id == id && it.state == DataState.OK }?.value
        }
        if (value("decoded") != "true") return
        when (value("DispType")) {
            "0", "16" -> {
                if (value("DispType") == "0") {
                    val source = value("current.source")?.toIntOrNull() ?: return
                    if (source != (previous?.band ?: 0)) return
                }
                firstPage = half
                bank = previous
                return
            }
            "1" -> Unit
            else -> return
        }
        matched = null


        val rawBand = rows.singleOrNull { it.id.startsWith(prefix + "bank.") && it.id.endsWith(".bandRaw") }
            ?.value?.toIntOrNull() ?: return
        val band = when (rawBand) {
            1 -> 0
            65 -> 1
            81 -> LW
            else -> return
        }
        val root = "bank.$rawBand."
        if (value(root + "bandRaw")?.toIntOrNull() != rawBand ||
            value(root + "source")?.toIntOrNull() != band) return
        val page = value(root + "page")?.toIntOrNull() ?: return
        if (page != 0 && (page != 1 || band != 0)) return
        val entries = ArrayList<AudioPreset>(6)
        repeat(6) { i ->
            val slot = 1 + page * 6 + i
            val key = root + "preset.$slot."
            if (value(key + "memory")?.toIntOrNull() != slot) return
            val raw = value(key + "frequencyRaw")?.toIntOrNull() ?: return
            val khz = value(key + "frequencyKhz")?.toIntOrNull() ?: return
            val multicast = value(key + "hdSubchannel")?.toIntOrNull() ?: return
            if (raw !in 0..65535 || khz != raw * (if (band == 0) 10 else 1) || multicast !in 0..15) return

            if (TunerDecoder.displayableFrequency(band, khz) &&
                (multicast == 0 || (band != LW && multicast in 1..8)))
                entries.add(AudioPreset(slot, khz, multicast))
        }
        if (band == 1 || band == LW) bank = Bank(band, entries, arrival, arrival)
        else if (page == 0) firstPage = Half(registration, arrival, entries)
        else if (half != null && half.registration == registration && arrival - half.arrival in 1L..AUDIO_TIMEOUT_MS)
            bank = Bank(band, half.entries + entries, half.arrival, arrival)
    }



    fun presets(marker: AudioEvents.ListMarker?): Bank? = stateLock.withLock {
        val list = bank ?: return null
        if (marker == null || marker.band != list.band || list.entries.isEmpty() || !connected() ||
            (matched != null && matched !== marker) ||
            marker.at - list.last !in -1000L..1000L ||
            (list.band == 0 && (marker.firstAt ?: return null) - list.first !in -1000L..1000L)) return null
        matched = marker
        return list
    }

    @Volatile private var latest: Sample? = null
    private var lastArrival = 0L

    fun accept(rows: List<Reading>, arrival: Long): Unit = stateLock.withLock {
        val prior = latest
        latest = null
        if (arrival <= lastArrival) return
        lastArrival = arrival
        val receipt = rows.firstOrNull()?.callbackReceipt ?: return
        if (receipt.cacheOnly || !receipt.hasPayload || receipt.receivedAtElapsedMillis != arrival ||
            receipt.registeredAtElapsedMillis !in 1L until arrival || rows.any { it.callbackReceipt !== receipt }) return
        val prefix = "vehicle.cpu.215.callback.12."
        fun field(key: String): String? {
            val id = prefix + key
            return rows.firstOrNull { it.id == id && it.state == DataState.OK }?.value
        }
        when (field("dispType")) {
            "1", "16" -> { latest = prior; return }
            "0" -> Unit
            else -> return
        }
        if (field("dab.current.bandRaw") != "161" || TunerDecoder.DabFlag.entries.any {
                it != TunerDecoder.DabFlag.TA_SET && field("dab.current.flag." + it.name) != "false"
            }) return
        val raw = TunerDecoder.latestDabCurrent(rows) ?: return
        if (raw.state != DataState.OK || raw.status != TunerDecoder.DabStatus.NORMAL) return
        val channel = raw.channelId ?: return
        val service = DabService(raw.ensembleId ?: return, raw.serviceId ?: return, raw.componentId ?: return)
        val same = prior != null && prior.service == service && prior.channel == channel &&
            arrival - prior.arrival <= AUDIO_TIMEOUT_MS
        latest = Sample(channel, service, arrival, if (same) prior.epoch else Any())
    }

    fun current(frame: DabFrame?): Sample? = latest?.takeIf {
        frame?.ordinary == true && frame.reception.channelId == it.channel && frame.reception.service == it.service &&
            SystemClock.elapsedRealtime() - it.arrival in 0L..AUDIO_TIMEOUT_MS && connected()
    }



    class DiscReport(val frame: VehicleDecoder.CdPositionReading?) {
        fun conflicts(track: Track?): Boolean =
            frame == null || track == null || frame.track != track.number ||
                frame.trackCount != track.count || frame.mediaCode != track.medium.info ||
                frame.transport != track.transport ||
                (frame.mode != null && frame.mode.ordinal != track.cdMode.code)
    }

    private val unavailable = DiscReport(null)
    private var lastDiscArrival = 0L
    @Volatile private var latestDisc: DiscReport? = null
    fun discReport(): DiscReport? = latestDisc?.let { if (connected()) it else unavailable }

    fun acceptDisc(rows: List<Reading>, arrival: Long): Unit = stateLock.withLock {
        val receipt = rows.firstOrNull()?.callbackReceipt
        if (arrival <= lastDiscArrival || receipt == null || receipt.cacheOnly || !receipt.hasPayload ||
            receipt.receivedAtElapsedMillis != arrival || receipt.registeredAtElapsedMillis !in 1L until arrival ||
            rows.any { it.callbackReceipt !== receipt }) {
            lastDiscArrival = maxOf(lastDiscArrival, arrival)
            latestDisc = DiscReport(null)
            return
        }
        lastDiscArrival = arrival
        fun code(id: String) = rows.firstOrNull {
            it.id == "vehicle.cpu.215.callback.10.$id" && it.state == DataState.OK
        }?.value?.toIntOrNull()
        val previous = latestDisc
        val old = previous?.frame
        val page = code("dispType")

        if (page != null && page != 0 && code("status") == 3) return
        val current = if (page == 0) VehicleDecoder.latestCdPosition(rows)?.takeIf {
            it.state == DataState.OK && (it.drive == 20 || it.drive == 27) &&
                (it.transport == VehicleDecoder.DiscTransport.PLAYING ||
                    it.transport == VehicleDecoder.DiscTransport.USER_PAUSE)
        } else null
        if (current != null && old != null && current.drive == old.drive &&
            current.track == old.track && current.trackCount == old.trackCount &&
            current.mediaCode == old.mediaCode && current.transport == old.transport &&
            current.mode == old.mode) return
        latestDisc = DiscReport(current)
    }
}

private fun String?.broadcastText(limit: Int): String? = this?.takeIf { value ->
    value.length in 1..limit && value.isNotBlank() && value.none {
        it.isISOControl() || it == '\uFFFD' || it.category == CharCategory.FORMAT ||
            it.category == CharCategory.SURROGATE || it == '\u2028' || it == '\u2029'
    }
}?.trim()


internal fun Parcel.dabPrograms(current: DabReception): List<DabProgram> {
    val count = number()
    require(count in -1..128)
    if (count <= 0) return emptyList()
    val expected = requireNotNull(current.service)
    val numbers = HashSet<Int>()
    val programs = LinkedHashMap<DabService, DabProgram>()
    repeat(count) {
        require(bool() && number() == AV_LIST_DAB_SERVICES && !bool() && !bool() && number() == 4)
        val type = AV_DATA + "AvServiceInfo"
        val start = dataPosition()
        require(number() == type.length)
        setDataPosition(start)
        require(string16() == type && !bool())
        val index = number()
        require(index in 0..65534 && numbers.add(index) && number() == current.channelId)
        val identity = DabService(number(), number(), number())
        require(identity.ensembleId == expected.ensembleId && identity.serviceId in 1..65534 &&
            identity.componentId in 0..254 && identity !in programs)
        require(number() in 0..255 && number() in 0..255)
        val name = string16().broadcastText(16)
        require(number() == 2)
        number()
        val tpIndicator = bool()
        programs[identity] = DabProgram(identity, name, tpIndicator)
    }
    return if (expected in programs) java.util.Collections.unmodifiableList(ArrayList(programs.values))
        else emptyList()
}



internal fun isNonMainVolumeEvent(watch: Int, rows: List<Reading>): Boolean {
    if ((watch != 1 && watch != 3) || rows.any { it.state != DataState.OK }) return false
    fun field(key: String): String? {
        val id = "hu.av.$watch.event.5.$key"
        return rows.singleOrNull { it.id == id }?.value
    }
    val channel = field("0")?.toIntOrNull() ?: return false
    return field("1") == "0" && (channel in 1..14 || channel in 16..20) &&
        field("parameterPresent") == "true" && field("parameterClass") == AV_DATA + "VolumeRequest" &&
        field("parameter.mVolumeType")?.toIntOrNull() == channel &&
        field("parameter.mType")?.toIntOrNull() != null && field("parameter.mVolume")?.toIntOrNull() != null &&
        field("parameter.mReqestor")?.toIntOrNull() != null
}


internal class AudioEvents {
    private val stateLock = ReentrantLock()
    class Playback(val source: Int, val state: AudioPlayback)
    class ListMarker(val band: Int, val at: Long, val firstAt: Long? = null)
    @Volatile private var fmPageAt: Long? = null
    private class CdDisplay(val track: Track, val at: Long)
    private class CdPosition(val track: Track, val list: ListMarker, val ms: Int, val time: Long)
    private var lastPositionArrival = 0L
    class Radio(val band: Int, val frequency: Int, val slot: Int, val hd: HdFrame?,
                val piCode: Int?, analogue: Boolean, previous: Radio?, val receivedAt: Long) {

        private val repeated: Boolean = analogue && previous != null && previous.analogueEpoch != null &&
            previous.band == band && previous.frequency == frequency && previous.slot == slot

        val analogueEpoch: Any? = when {
            !analogue -> null
            repeated && previous?.piCode == piCode -> previous?.analogueEpoch
            else -> Any()
        }
        val tunedAt: Long = if (repeated) previous?.tunedAt ?: receivedAt else receivedAt

        val hdEpoch: Any? = when {
            hd == null -> null
            previous != null && previous.hd == hd && previous.slot == slot &&
                receivedAt - previous.receivedAt in 0L..AUDIO_TIMEOUT_MS -> previous.hdEpoch
            else -> Any()
        }
    }
    class Reception(val band: Int, val frequency: Int, val slot: Int?, val rds: RdsInfo?, val textKind: Int?) {
        private val stateLock = ReentrantLock()
        class Response(val signal: TunerSignal? = null, val text: String? = null,
                       val receipt: BroadcastTextReceipt? = null)
        @Volatile var issuedAt = Long.MAX_VALUE
        @Volatile var response: Response? = null
            private set
        private var lastArrival = 0L

        @IgnorableReturnValue
        fun observe(arrival: Long, value: Response?): Boolean = stateLock.withLock {
            if (arrival <= issuedAt || arrival <= lastArrival) return false

            if (textKind != null && lastArrival != 0L) {
                response = null
                return false
            }
            lastArrival = arrival
            response = value
            return true
        }
    }
    class Auxiliary(val connected: Boolean)

    @Volatile var auxiliary: Auxiliary? = null
        private set


    fun acceptAuxiliary(rows: List<Reading>) {
        when (rows.firstOrNull()?.value) {
            "12" -> auxiliary = when (rows.getOrNull(1)?.value) {
                "1" -> Auxiliary(true)
                "0" -> Auxiliary(false)
                else -> null
            }
            "13" -> auxiliary = null
        }
    }

    @Volatile var dabEvent: DabFrame? = null
        private set
    @Volatile var dabList: Any? = null
        private set
    @Volatile var presetList: ListMarker? = null
        private set
    @Volatile var stationList: ListMarker? = null
        private set
    @Volatile private var cdPosition: CdPosition? = null
    @Volatile var cdModeChange: Any? = null
        private set
    @Volatile var cdList: ListMarker? = null
        private set

    @Volatile var beforeFirstRadio: Any? = Any()
        private set
    @Volatile var radio: Radio? = null
        private set
    @Volatile var reception: Reception? = null


    @Volatile private var psEnabled = false
    @Volatile private var psReceipt: Any? = null
    val psEpoch: Any? get() = if (psEnabled) psReceipt else null

    fun onPsSetting(row: Reading?): Unit = stateLock.withLock {
        psEnabled = row?.id == "hu.av.79.0" && row.state == DataState.OK && row.value == "0"
        if (!psEnabled) observePs(false)
    }

    private fun observePs(visible: Boolean): Unit = stateLock.withLock {
        if (!visible) {
            psReceipt = null
            if (reception?.textKind == 0) reception = null
        } else if (psReceipt == null) psReceipt = Any()
    }

    @Volatile var transport: Any = Any()
        private set
    @Volatile var connection: Any = Any()
        private set
    @Volatile var playback: Playback? = null
        private set
    @Volatile private var cdDisplay: CdDisplay? = null
    val track: Track? get() = cdDisplay?.track
    @Volatile private var usbReport: UsbTrack? = null
    val usbTrack: UsbTrack? get() = usbReport?.takeIf { it.fresh }
    @Volatile var bluetoothTrack: BluetoothTrack? = null
        private set
    private var playerArrival = 0L
    private var playerRegistration: Long? = null
    private var playerSource: Int? = null
    private var bluetoothCutoff = 0L


    fun invalidateBluetooth(): Unit = stateLock.withLock {
        bluetoothCutoff = SystemClock.elapsedRealtime()
        bluetoothTrack = null
        if (playerSource == BT) {
            playback = null
            playerSource = null
        }
    }

    fun rejectIpod(observed: IpodTrack): Unit = stateLock.withLock {
        if (ipod !== observed) return
        playerArrival = SystemClock.elapsedRealtime()
        playerSource = null
        ipod = null
    }



    private fun observePlayer(code: Int, rows: List<Reading>?, next: Playback? = null): Unit = stateLock.withLock {
        if (code == 16 && rows?.firstOrNull()?.value?.toIntOrNull() != playerSource) return
        if (code == 2 || rows == null) {
            playback = next


            playerSource = if (rows != null && rows.size == 3 && rows[0].value == "40" &&
                rows[1].value == "0" && (rows[2].value == "0" || rows[2].value == "254"))
                IPOD else next?.source?.takeIf { it == BT || it == USB_AUDIO }
        }
        val source = playerSource
        val at = rows?.audioArrival()
        val previous = if (source == BT) maxOf(bluetoothCutoff, playerArrival) else playerArrival
        playerArrival = maxOf(playerArrival, at ?: SystemClock.elapsedRealtime())
        usbReport = null
        bluetoothTrack = null
        ipod = null
        if (rows == null || at == null || at <= previous) {
            playerRegistration = null
            playerSource = null
            if (source == BT) playback = null
            return
        }
        val registration = rows.first().callbackReceipt?.registeredAtElapsedMillis ?: return
        if (code == 2) {
            playerRegistration = registration.takeIf { source != null }
        } else if (code == 15 && source != null) {
            if (registration != playerRegistration || rows.first().value?.toIntOrNull() != source ||
                rows.number("type") != source) {
                playerRegistration = null
                playerSource = null
                if (source == BT) playback = null
            } else if (source == IPOD) {
                ipod = IpodTrack.from(rows, at)
            } else if (source == USB_AUDIO) {
                usbReport = UsbTrack.from(rows, at)?.takeIf { it.fresh }
            } else {
                bluetoothTrack = BluetoothTrack.from(rows)
            }
        }
    }

    @Volatile var displayEpoch: Any? = null
        private set
    @Volatile var ipod: IpodTrack? = null
        private set
    @Volatile var volume: Any? = null
        private set



    private fun observePosition(rows: List<Reading>): Unit = stateLock.withLock {
        val arrival = rows.audioArrival() ?: return
        if (arrival < lastPositionArrival) return
        val ms = if (arrival > lastPositionArrival) rows.singleOrNull()?.value?.toIntOrNull() else null
        lastPositionArrival = arrival
        ipod?.observePosition(ms, arrival)
        val display = cdDisplay
        val list = cdList
        cdPosition = if (display != null && list != null && arrival > display.at && arrival > list.at &&
            display.track.ordinaryPlayback &&
            ms != null && ms >= 0 && ms % 1000 == 0)
            CdPosition(display.track, list, ms, arrival) else null
    }


    fun cdPositionMs(observed: Track?): Int? = cdPosition?.takeIf {
        it.track === observed && it.track === track && it.list === cdList &&
            SystemClock.elapsedRealtime() - it.time in 0L..2500L
    }?.ms

    private val speed = SoundSlot<VehicleDecoder.SpeedVolume>()
    private val settings = SoundSlot<SoundSettings>()
    private val surround = SoundSlot<Int>()
    private val keyMute = SoundSlot<Boolean>()

    private fun clearSound(): Unit = stateLock.withLock {
        val now = SystemClock.elapsedRealtime()
        speed.record(now, null, null)
        settings.record(now, null, null)
        surround.record(now, null, null)
        keyMute.record(now, null, null)
    }



    fun onSoundChange(watch: Int, rows: List<Reading>?): Unit = stateLock.withLock {
        if (watch != 1 && watch != 3) return
        if (rows == null) return clearSound()
        val at = rows.audioArrival() ?: return clearSound()
        val prefix = "hu.av.$watch.event.5."
        fun field(key: String): String? {
            val id = prefix + key
            return rows.firstOrNull { it.id == id }?.value
        }
        val kind = field("1")?.toIntOrNull() ?: return clearSound()
        val channel = field("0")?.toIntOrNull() ?: return clearSound()
        val expected = when (kind) {

            0, 7 -> {
                if (kind == 7 || !isNonMainVolumeEvent(watch, rows)) keyMute.record(at, null, null)
                return
            }
            1 -> "java.lang.Boolean"
            3, 8 -> "java.lang.Integer"
            4 -> AV_DATA + "SoundSetting"
            else -> return
        }
        val volumeType = channel.takeIf { type ->
            (type == 0 || type == 11 || type == 12) && field("parameterPresent") == "true" &&
                field("parameterClass") == expected && rows.all { it.state == DataState.OK } &&
                (watch == 1 || (field("requestor") == "0" && field("operation") == "0"))
        }
        fun level(key: String) = field("parameter.$key")?.toIntOrNull()
        when (kind) {
            1 -> keyMute.record(at, volumeType?.takeIf { it == 0 }, field("parameter.value")?.toBooleanStrictOrNull())
            3 -> speed.record(at, volumeType, level("value")?.let { VehicleDecoder.speedVolume(it) })
            4 -> settings.record(at, volumeType, soundFields(null, ::level)?.takeIf {
                it.bass in -6..6 && it.middle in -6..6 && it.treble in -6..6 && it.woofer in -6..6 &&
                    it.fader in -9..9 && it.balance in -9..9 && VehicleDecoder.multiChannelDecode(it.multiChannel) != null
            })
            8 -> surround.record(at, volumeType, level("value"))
        }
    }

    fun soundChanges(since: Long): SoundChanges? = stateLock.withLock {
        val svc = speed.after(since)
        val sound = settings.after(since)
        val code = surround.after(since)
        val mute = keyMute.after(since)
        return if (svc == null && sound == null && code == null && mute == null) null
            else SoundChanges(svc, sound, code, mute)
    }



    private var tunerArrival = 0L
    private var tunerStatusAt = 0L
    private var tunerRegistration = 0L
    private var lastStart: Int? = null

    private fun clearTuner() {
        beforeFirstRadio = null
        radio = null
        observePs(false)
        reception = null
        dabEvent = null
        dabList = null
    }



    @IgnorableReturnValue
    private fun newerTunerNotice(rows: List<Reading>, status: Boolean = false): Long? {
        val arrival = rows.audioArrival()
        if (arrival == null) {
            tunerArrival = maxOf(tunerArrival, SystemClock.elapsedRealtime())
            clearTuner()
            return null
        }
        val registered = rows.first().callbackReceipt?.registeredAtElapsedMillis ?: return null
        if (registered < tunerRegistration || arrival <= (if (status) tunerStatusAt else tunerArrival)) return null
        if (registered != tunerRegistration) {
            if (tunerRegistration != 0L) {
                clearTuner()
                presetList = null
                fmPageAt = null
                stationList = null
                lastStart = null
            }
            tunerRegistration = registered
        }
        if (status) tunerStatusAt = arrival
        tunerArrival = maxOf(tunerArrival, arrival)
        return arrival
    }


    fun invalidate(): Unit = stateLock.withLock {
        tunerArrival = maxOf(tunerArrival, SystemClock.elapsedRealtime())
        tunerStatusAt = tunerArrival
        lastStart = null
        clearTuner()
        clearSound()
        cdDisplay = null
        observePlayer(0, null)
        displayEpoch = null
        volume = null
        presetList = null
        fmPageAt = null
        stationList = null
        cdList = null
        cdPosition = null
        cdModeChange = null
        auxiliary = null
        connection = Any()
        transport = Any()
    }



    private fun observeRadio(rows: List<Reading>, displayOnly: Boolean) {
        beforeFirstRadio = null
        val prefix = if (displayOnly) DISPLAY_PREFIX else RADIO_PREFIX
        fun field(key: String): String? {
            val id = prefix + key
            return rows.firstOrNull { it.id == id }?.value
        }
        val arrival = newerTunerNotice(rows)
        val band = field("1")?.toIntOrNull()
        if (!displayOnly && lastStart != null && band != lastStart) return clearTuner()
        val publish = !displayOnly && arrival != null
        val frequency = field("2")?.toIntOrNull()
        val slot = field("3")?.toIntOrNull()
        val frame = if (band == DAB) DabFrame.from(rows, prefix) else null
        val previous = dabEvent
        if (frame?.ordinary != true || (previous != null && !frame.sameGroup(previous))) dabList = null
        if (frame?.matches(previous) != true) dabEvent = if (publish) frame else null

        val rds = if (band == 0) fmRds(::field) else null
        val old = radio
        if (field("0") == "1" && band != null && frequency != null && slot != null &&
            (band == DAB || TunerDecoder.displayableFrequency(band, frequency)) &&
            rows.none { it.interruptsRadio(if (displayOnly) it.radioKey() else it.id) }) {
            val analogue = (band == 0 || band == 1 || band == LW) && field("channel") == "0" &&
                field("digital") == "0" && field("area") == "false" && field("flag.7") == "false" &&
                field("hd.0") == "false" && field("hd.2") == "false"
            val hd = if (band == 0) HdFrame.from(rows, prefix) else null
            if (!displayOnly && arrival != null) {
                radio = Radio(band, frequency, slot, hd, rds?.piCode, analogue, old, arrival)
            } else if (old != null && (old.band != band || old.frequency != frequency ||
                    old.slot != slot || old.hd != hd || old.piCode != rds?.piCode ||
                    (old.analogueEpoch != null) != analogue)) radio = null
        } else radio = null
        val ps = band == 0 && radio?.analogueEpoch != null && field("ps") == "0"
        if (publish || !ps) observePs(ps)
        val pending = reception ?: return
        if (radio == null || pending.band != band || pending.frequency != frequency ||
            pending.slot != slot?.takeIf { it > 0 } || field("channel") != "0" ||
            field("digital") != "0" || field("area") != "false" ||
            (band == 0 && pending.rds != rds)) reception = null
    }



    private val textReceipts = arrayOfNulls<BroadcastTextReceipt>(3)

    private fun observeText(rows: List<Reading>): Unit = stateLock.withLock {
        val prefix = "hu.av.1.event.8."
        if (rows.size < 2 || rows[0].id != prefix + "0" || rows[1].id != prefix + "1") return
        val frequency = rows[0].value?.toIntOrNull() ?: return
        val kind = rows[1].value?.toIntOrNull()?.takeIf { it in textReceipts.indices } ?: return
        val arrival = rows.audioArrival() ?: return
        textReceipts[kind]?.observe(frequency, arrival)


        val pending = reception ?: return
        if (pending.frequency != frequency || pending.textKind != kind) return
        val text = if (rows.size == 3 && rows[2].id == prefix + "text")
            rows[2].value.broadcastText(64) else null
        val response = text?.let {
            Reception.Response(text = it, receipt = BroadcastTextReceipt(frequency, arrival))
        }
        if (pending.observe(arrival, response)) textReceipts[kind] = response?.receipt
    }


    fun accept(watch: Int, code: Int, rows: List<Reading>): Unit = stateLock.withLock {
        when {
            (watch == 131 && code == 1) || (watch == 1 && (code == 1 || code == 10 || code == 11)) -> {
                invalidate()
            }
            watch == 1 && code == 2 -> {

                transport = Any()
                volume = Any()
                keyMute.record(rows.audioArrival() ?: SystemClock.elapsedRealtime(), null, null)
                reception = null

                val source = rows.firstOrNull()?.value?.toIntOrNull() ?: -1
                val started = rows.getOrNull(1)?.value == "0" && rows.getOrNull(2)?.value == "0"
                if (newerTunerNotice(rows, status = true) != null) {
                    lastStart = source.takeIf { started ||
                        (rows.getOrNull(1)?.value == "0" && rows.getOrNull(2)?.value == "254") }
                }
                if (!started || source != DAB) {
                    dabEvent = null
                    dabList = null
                }
                if (!started || source != radio?.band) radio = null
                if (radio == null) observePs(false)
                if (!started || source != presetList?.band) presetList = null
                if (!started || source != 0) fmPageAt = null
                if (!started || source != stationList?.band) stationList = null

                val status = rows.getOrNull(1)?.value
                val cdChange = source == CD_DA && rows.getOrNull(2)?.value == "0" && (status == "9" || status == "10")
                cdPosition = null
                displayEpoch = null
                if (cdChange || !started || source != CD_DA) cdDisplay = null
                cdModeChange = if (cdChange) Any() else null
                if (!cdChange && (!started || source != CD_DA)) cdList = null
                val next = if (rows.size == 3 && (source == BT || source == USB_AUDIO || source == AUX_AUDIO) &&
                    rows[2].value == "0") {
                    when (rows[1].value) {
                        "0" -> Playback(source, AudioPlayback.PLAYING)
                        "1" -> Playback(source, AudioPlayback.INACTIVE)
                        "2" -> if (source == USB_AUDIO) Playback(source, AudioPlayback.PLAYING) else null
                        "4" -> if (source == BT) Playback(source, AudioPlayback.FAST_FORWARD) else null
                        "5" -> if (source == BT) Playback(source, AudioPlayback.REWIND) else null
                        else -> null
                    }
                } else null
                observePlayer(2, rows, next)
            }
            watch == 1 && code == 3 -> observeRadio(rows, displayOnly = false)
            watch == 1 && code == 4 -> observePosition(rows)

            watch == 1 && code == 5 -> {
                volume = Any()
                onSoundChange(1, rows)
            }
            watch == 1 && code == 7 -> {
                val pending = reception?.takeIf { it.textKind == null } ?: return
                val arrival = rows.audioArrival() ?: return
                val band = rows.getOrNull(0)?.value?.toIntOrNull()
                val intensity = rows.getOrNull(1)?.value?.toIntOrNull()
                val power = rows.getOrNull(2)?.value?.toIntOrNull()
                val antenna = rows.getOrNull(3)?.value?.toIntOrNull()
                val db = rows.firstOrNull { it.id.endsWith(".mainDb") }?.value?.toFloatOrNull()
                pending.observe(arrival, if (band == pending.band && intensity != null && intensity in -32768..65535 &&
                    power != null && antenna != null && db != null && db.isFinite())
                    Reception.Response(signal = TunerSignal(intensity, power, antenna, db)) else null)
            }
            watch == 1 && code == 8 -> observeText(rows)
            watch == 1 && code == 15 -> {
                val source = rows.firstOrNull()?.value?.toIntOrNull()
                val present = rows.any { it.id.endsWith(".payloadPresent") && it.value == "true" }
                if (present && rows.any { it.id == DISPLAY_PREFIX + "1" }) {
                    observeRadio(rows, displayOnly = true)
                } else {
                    if (!present || dabEvent != null) {
                        newerTunerNotice(rows)
                        clearTuner()
                    } else dabList = null
                }
                cdPosition = null
                val next = if (source == CD_DA) Track.from(rows) else null
                if (next == null || !next.ordinaryPlayback ||
                    (track != null && (track?.medium != next.medium || track?.ordinaryPlayback != true)))
                    cdList = null
                cdDisplay = if (next != null) rows.audioArrival()?.let { CdDisplay(next, it) } else null
                displayEpoch = Any()
                observePlayer(15, rows)
            }
            watch == 1 && code == 16 -> {

                val band = rows.firstOrNull()?.value?.toIntOrNull() ?: -1
                if (band == USB_AUDIO || band == IPOD) observePlayer(16, rows)

                val plain = rows.getOrNull(2)?.value == "255" &&
                    rows.any { it.id == "hu.av.1.event.16.parameters.present" &&
                        it.state == DataState.OK && it.value == "false" } &&
                    rows.none { it.id.endsWith(".parameters.tail") }
                val complete = plain && rows.getOrNull(3)?.value == "0"
                val arrival = rows.audioArrival()
                val marker = if (complete && arrival != null && (band in 0..1 || band == LW))
                    ListMarker(band, arrival) else null
                when (rows.getOrNull(1)?.value) {
                    "0" -> cdList = if (band == CD_DA && complete && arrival != null &&
                        track?.ordinaryPlayback != false) ListMarker(band, arrival) else null
                    "3" -> {
                        val first = fmPageAt
                        fmPageAt = if (plain && band == 0 && rows.getOrNull(3)?.value == "1") arrival else null
                        presetList = when {
                            marker == null -> null
                            band == 1 || band == LW -> marker
                            first != null && marker.at - first in 1L..AUDIO_TIMEOUT_MS ->
                                ListMarker(band, marker.at, first)
                            else -> null
                        }
                    }
                    "4" -> if (band == DAB) dabList = null
                    "5" -> dabList = if (band == DAB && complete) Any() else null
                    "6" -> stationList = marker
                }
            }
        }
    }
}

private fun List<Reading>.number(key: String) =
    firstOrNull { it.id.endsWith(".$key") }?.value?.toIntOrNull()


internal class IpodTrack private constructor(
    val number: Int, private val durationMs: Int?, private val mode: Int?, private val receivedAt: Long,
    private val cachedArtworkPresent: Boolean?
) {
    private class Position(val ms: Int, val at: Long)
    @Volatile private var position: Position? = null


    fun observePosition(ms: Int?, arrival: Long) {
        position = if (durationMs != null && ms != null && ms in 0..durationMs && arrival > receivedAt)
            Position(ms, arrival) else null
    }

    fun observation(): IpodPlayback {
        val recent = position?.takeIf { SystemClock.elapsedRealtime() - it.at in 0L..2500L }

        val repeat = when (mode) {
            1, 8, 9 -> IpodRepeat.TRACK
            10, 11 -> IpodRepeat.ALL
            else -> null
        }
        val shuffle = when (mode) {
            4, 8, 11 -> IpodShuffle.TRACKS
            7, 9 -> IpodShuffle.ALBUMS
            else -> null
        }
        return IpodPlayback(durationMs, recent?.ms, repeat, shuffle, cachedArtworkPresent)
    }

    companion object {
        fun from(rows: List<Reading>, arrival: Long): IpodTrack? {
            if (rows.none { it.id == "hu.av.1.event.15.payloadPresent" && it.value == "true" }) return null
            if (rows.number("category") != 0 || rows.number("status") != 0) return null
            val index = rows.number("track.no")?.takeIf { it in 0 until Int.MAX_VALUE } ?: return null


            var song = false
            for (row in rows) {
                if (!row.id.startsWith("hu.av.1.event.15.param.") || !row.id.endsWith(".key")) continue
                when (row.value?.toIntOrNull() ?: return null) {
                    in 19..23, 25 -> song = true
                    24, 26, 54 -> return null
                }
            }
            if (!song) return null
            val duration = rows.number("total")?.takeIf { it in 1 until Int.MAX_VALUE }
            val artwork = rows.firstOrNull { it.id == "hu.av.1.event.15.artwork" && it.state == DataState.OK }
                ?.value?.toBooleanStrictOrNull()
            return IpodTrack(index + 1, duration, rows.number("trick"), arrival, artwork)
        }
    }
}



internal fun bluetoothPlayback(code: Int?): AudioPlayback? = when (code) {
    0 -> AudioPlayback.PLAYING
    1 -> AudioPlayback.INACTIVE
    4 -> AudioPlayback.FAST_FORWARD
    5 -> AudioPlayback.REWIND
    else -> null
}

internal data class BluetoothTrack(val number: Int?, val count: Int?) {
    companion object {
        fun from(rows: List<Reading>): BluetoothTrack? {

            if (rows.number("type") != BT ||
                rows.firstOrNull { it.id.endsWith(".UpdateBrowsingStatus") }?.value != "false") return null
            val number = rows.number("FileNo") ?: return null
            val count = rows.number("FileNum") ?: return null
            if (number < 0 || count < 0 || (count > 0 && number > count) || (number == 0 && count == 0)) return null
            return BluetoothTrack(number.takeIf { it > 0 }, count.takeIf { it > 0 })
        }
    }
}


internal fun audioDiscTransport(status: Int?) = when (status) {
    3 -> VehicleDecoder.DiscTransport.PLAYING
    4 -> VehicleDecoder.DiscTransport.USER_PAUSE
    else -> null
}


internal fun musicDisc(rows: List<Reading>): DataDisc? {
    if (rows.number("type") != DISC_DATA || rows.number("sub") != DISC_DATA ||
        rows.number("info") != DATA_DISC_INFO ||
        rows.number("VideoWidth") != 0 || rows.number("VideoHeight") != 0) return null
    val transport = audioDiscTransport(rows.number("disc")) ?: return null
    val code = rows.number("mode") ?: return null
    if (rows.number("TrickPlay") != code) return null
    val mode = VehicleDecoder.DiscMode.entries.getOrNull(code) ?: return null

    fun positive(key: String) = rows.number(key)?.takeIf { it in 1..999 }
    val file = positive("FileNo")
    val folder = positive("FolderNo")?.takeIf { it == rows.number("CurrentFolderNo") }
    val depth = rows.number("FolderLevel")?.takeIf { it in 0..28 }
    val hold = rows.firstOrNull { it.id.endsWith(".HoldSubFolder") }?.value?.toBooleanStrictOrNull()
    val address = if (file != null && folder != null && depth != null && hold != null)
        DataDisc.Address(file, folder, depth, hold) else null
    return DataDisc(positive("DisplayTrackNo"), positive("FileNum"), positive("FolderNum"), mode, transport, address)
}

internal data class Track(
    val number: Int, val count: Int, val cdMode: CdMode, val medium: CdMedium,
    val transport: VehicleDecoder.DiscTransport
) {

    val ordinaryPlayback: Boolean
        get() = transport == VehicleDecoder.DiscTransport.PLAYING && cdMode != CdMode.SCAN

    companion object {
        fun from(rows: List<Reading>): Track? {
            if (rows.number("type") != CD_DA || rows.number("sub") != CD_DA) return null
            val transport = audioDiscTransport(rows.number("disc")) ?: return null
            val info = rows.number("info")
            val medium = CdMedium.entries.firstOrNull { it.info == info } ?: return null
            val code = rows.number("mode")
            val mode = CdMode.entries.firstOrNull { it.code == code } ?: return null
            val number = rows.number("TrackNo") ?: return null
            val count = rows.number("TrackNum") ?: return null
            if (count !in 1..99 || number !in 1..count) return null
            return Track(number, count, mode, medium, transport)
        }
    }
}

private const val AV_TRACK = AV_DATA + "AvTrack"


private fun Parcel.cdTrackNumber(): Int? {
    require(bool() && number() == AV_LIST_CD_TRACKS && !bool() && !bool() && number() == 4)
    val start = dataPosition()
    require(number() == AV_TRACK.length)
    setDataPosition(start)
    require(string16() == AV_TRACK)
    val track = number()
    val directory = number()
    val type = number()
    string16(keep = false)
    return track.takeIf { type == CD_DA && directory == 0 }
}

internal fun Parcel.cdTracks(expected: Int): List<CdTrack> {
    val count = number()
    require(count in -1..99)
    if (count <= 0) return emptyList()
    var complete = count == expected
    repeat(count) { if (cdTrackNumber() != it + 1) complete = false }
    return if (complete) java.util.Collections.unmodifiableList(List(count) { CdTrack(it + 1) }) else emptyList()
}


private const val USB_TRACK_INDEX_MASK = 0x0fff_ffff


internal class UsbTrack private constructor(
    val port: Int, val displayed: Int, val durationMs: Int?, val mode: UsbMode,
    val fileType: UsbFileType?, val tagFormat: VehicleDecoder.Id3Format?, val physicalFolderTrackNumber: Int?,
    private val receivedAt: Long
) {
    val validUntil = receivedAt + AUDIO_TIMEOUT_MS
    val fresh get() = SystemClock.elapsedRealtime() in receivedAt until validUntil

    companion object {
        fun from(rows: List<Reading>, at: Long): UsbTrack? {
            if (rows.firstOrNull()?.id != "hu.av.1.event.15.source" ||
                rows.number("source") != USB_AUDIO || rows.number("type") != USB_AUDIO ||
                rows.none { it.id == "hu.av.1.event.15.payloadPresent" && it.value == "true" } ||
                rows.number("VideoWidth") != 0 || rows.number("VideoHeight") != 0) return null
            val rawMode = rows.number("TrickPlay") ?: return null
            val mode = UsbMode.entries.firstOrNull { it.code == rawMode } ?: return null
            val format = when (rows.number("AudioAttr")) {
                2 -> UsbFileType.MP3
                6 -> UsbFileType.WMA
                8 -> UsbFileType.AAC
                else -> null
            }
            val port = rows.number("UsbPortNumber") ?: return null
            val file = rows.number("FileNo") ?: return null
            val folder = rows.number("FolderNo") ?: return null
            val displayed = rows.number("DisplayTrackNo") ?: return null
            if (port !in 1..2 || (file ushr 28) != port - 1 || (folder ushr 28) != port - 1 ||
                displayed !in 1..0x10000000) return null
            val duration = rows.number("Duration")?.takeIf { it > 0 }
            val hold = rows.firstOrNull { it.id.endsWith(".HoldSubFolder") }?.value?.toBooleanStrictOrNull()
            if (hold == null || rows.number("CurrentFolderNo") != folder ||
                rows.firstOrNull { it.id.endsWith(".UpdateBrowsingStatus") }?.value != "false") return null
            val tag = rows.number("ID3TagVersion")?.let { VehicleDecoder.id3Format(it) }

            val relative = rows.singleOrNull { it.id == "hu.av.1.event.15.RelativeTrackNo" }
                ?.takeIf { it.state == DataState.OK }?.value?.toIntOrNull()
                ?.takeIf { it in 0..(file and USB_TRACK_INDEX_MASK) }?.plus(1)
            return UsbTrack(port, displayed, duration, mode, format, tag, relative, at)
        }
    }
}

internal data class MediaState(
    val source: Int,
    val playback: AudioPlayback?,
    val track: Track?,
    val usbInfo: UsbTrack?,
    private val statusEvent: AudioEvents.Playback?,
    val bluetooth: BluetoothTrack?,
    val dataDisc: DataDisc?,
    val displayEpoch: Any?
) {
    fun sameBluetooth(events: AudioEvents?, requireTrack: Boolean): Boolean =
        events != null && source == BT && statusEvent?.source == BT &&
            statusEvent === events.playback && statusEvent.state == playback &&
            (!requireTrack || (bluetooth != null && bluetooth === events.bluetoothTrack &&
                displayEpoch != null && displayEpoch === events.displayEpoch))

    fun sameUsb(events: AudioEvents?): Boolean =
        events != null && source == USB_AUDIO && usbInfo != null && usbInfo === events.usbTrack &&
            displayEpoch != null && displayEpoch === events.displayEpoch &&
            statusEvent?.source == USB_AUDIO && statusEvent === events.playback && statusEvent.state == playback
}


public data class RadioPreferences(
    val programService: Boolean?, val trafficAnnouncements: Boolean?, val news: Boolean?,
    val alternativeFrequency: Boolean?, val regional: Boolean?, val amHd: Boolean?,
    val fmHd: Boolean?, val blend: TunerDecoder.Blend?, val splitMode: Boolean?,

    val lastFrequencyCode: Int? = null
) {
    public enum class ListMode { PRESET, STATION, ENSEMBLE, CHANNEL, CATEGORY }

    public companion object {
        private fun analogueBand(source: AudioSource) = when (source) {
            AudioSource.FM -> 0
            AudioSource.AM -> 1
            AudioSource.LW -> LW
            else -> null
        }

        private fun savedCode(sdk: My16Ada, id: String): Int? {
            if (!sdk.isRunning || sdk.reading("hu.av.state")?.state != DataState.OK) return null
            return sdk.reading(id)?.takeIf { it.state == DataState.CACHED }?.value?.toIntOrNull()
        }


        public fun lastBand(sdk: My16Ada): AudioSource? =
            savedCode(sdk, "hu.av.52")?.let { avSource(it) }?.takeIf { analogueBand(it) != null }


        public fun listMode(sdk: My16Ada, source: AudioSource): ListMode? {
            val tuner = when (source) {
                AudioSource.DAB -> DAB
                AudioSource.SXM -> SXM
                else -> analogueBand(source) ?: return null
            }
            val raw = savedCode(sdk, "hu.av.203.$tuner") ?: return null

            return when (tuner) {
                0 -> when (raw) { 2 -> ListMode.PRESET; 3 -> ListMode.STATION; else -> null }
                1, LW -> when (raw) { 4 -> ListMode.PRESET; 5 -> ListMode.STATION; else -> null }
                DAB -> when (raw) { 0 -> ListMode.PRESET; 1 -> ListMode.ENSEMBLE; else -> null }
                SXM -> when (raw) {
                    6 -> ListMode.PRESET
                    7 -> ListMode.CHANNEL
                    8 -> ListMode.CATEGORY
                    else -> null
                }
                else -> null
            }
        }


        public fun from(sdk: My16Ada, source: AudioSource): RadioPreferences? {
            val tuner = analogueBand(source) ?: return null
            if (!sdk.isRunning || sdk.reading("hu.av.state")?.state != DataState.OK) return null
            fun value(key: Int) = sdk.reading("hu.av.79.${tuner * 100 + key}")
                ?.takeIf { it.state == DataState.OK }?.value?.toIntOrNull()


            fun enabled(key: Int) = when (value(key)) { 0 -> true; 1 -> false; else -> null }
            return RadioPreferences(enabled(0), enabled(1), enabled(2), enabled(3), enabled(4),
                enabled(14), enabled(15), value(16)?.let { TunerDecoder.blend(it) }, enabled(20),
                storedFrequency(sdk, tuner))
        }


        private fun storedFrequency(sdk: My16Ada, tuner: Int): Int? {
            val id = "hu.av.9.$tuner"
            val type = sdk.reading("$id.parameterClass") ?: return null
            if (type.state != DataState.OK || type.value != AV_DATA + "AvPlayRadioParameter" ||
                sdk.reading("$id.parameter")?.state == DataState.UNSUPPORTED) return null
            fun number(name: String) = sdk.reading("$id.parameter.$name")
                ?.takeIf { it.state == DataState.OK && it.source == type.source }?.value?.toIntOrNull()
            if (number("mBandType") != tuner) return null
            return number("mFrequency")?.takeIf { it > 0 }
        }
    }
}


public enum class UsbCoverArtPreference {
    REPORTED_ENABLED, DISABLED_OR_FALLBACK;

    public companion object {

        public fun from(sdk: My16Ada): UsbCoverArtPreference? {
            if (!sdk.isRunning || sdk.reading("hu.av.state")?.state != DataState.OK) return null
            val row = sdk.reading("hu.av.67.$USB_AUDIO")?.takeIf { it.state == DataState.CACHED } ?: return null
            return when (row.value?.toBooleanStrictOrNull()) {
                true -> REPORTED_ENABLED
                false -> DISABLED_OR_FALLBACK
                null -> null
            }
        }
    }
}

private fun Reading.audioArrival(): Long? {
    val receipt = callbackReceipt ?: return null
    if (state != DataState.OK || !receipt.hasPayload || receipt.cacheOnly ||
        receipt.registeredAtElapsedMillis <= 0 || receipt.receivedAtElapsedMillis <= receipt.registeredAtElapsedMillis)
        return null
    return receipt.receivedAtElapsedMillis
}

private fun List<Reading>.audioArrival(): Long? {
    val first = firstOrNull() ?: return null
    val arrival = first.audioArrival() ?: return null
    return arrival.takeIf { all { it.callbackReceipt === first.callbackReceipt } }
}


public enum class AudioError(public val code: Int, public val title: String) {
    DAB_SCAN(TunerDecoder.ReceptionIssue.DAB_SCAN),
    DAB_UPDATE(TunerDecoder.ReceptionIssue.DAB_UPDATE),
    DAB_SEEK(TunerDecoder.ReceptionIssue.DAB_SEEK),
    RADIO_SCAN(TunerDecoder.ReceptionIssue.RADIO_SCAN),
    RADIO_UPDATE(TunerDecoder.ReceptionIssue.RADIO_UPDATE),
    RADIO_SEEK(TunerDecoder.ReceptionIssue.RADIO_SEEK),
    PLAYBACK(18, "播放失败"), FORMAT(32, "不支持的格式"), DEVICE(33, "不支持的设备"),
    SIGNAL(39, "未收到信号"), ANTENNA(40, "检查天线"), OFF_AIR(42, "停播"),
    COMMUNICATION(46, "设备通信异常"), TUNER(51, "检查调谐器"), CHANNEL(52, "频道不可用");

    constructor(issue: TunerDecoder.ReceptionIssue) : this(issue.code, issue.title)

    public companion object {
        private val byCode = entries.associateBy { it.code }


        public fun from(row: Reading): AudioError? {
            when (row.id) {
                "hu.av.97" -> if (row.state != DataState.CACHED) return null
                "hu.av.1.event.11.0" -> if (row.audioArrival() == null) return null
                else -> return null
            }
            return byCode[row.value?.toIntOrNull() ?: return null]
        }


        public fun last(sdk: My16Ada): AudioError? {
            if (!sdk.isRunning || sdk.reading("hu.av.state")?.state != DataState.OK) return null
            return from(sdk.reading("hu.av.97") ?: return null)
        }


        public fun lastEvent(sdk: My16Ada, sinceElapsedMillis: Long): AudioError? {
            if (sinceElapsedMillis < 0 || !sdk.isRunning ||
                sdk.reading("hu.av.state")?.state != DataState.OK) return null
            val row = sdk.reading("hu.av.1.event.11.0") ?: return null
            if ((row.audioArrival() ?: return null) <= sinceElapsedMillis) return null
            val failed = sdk.reading("hu.av.1.event.11")
            if (failed != null && failed.observedAtMillis >= row.observedAtMillis) return null
            return from(row)
        }
    }
}


private fun My16Ada.avRecord(key: String): Reading? =
    reading(key)?.takeUnless { it.state == DataState.UNAVAILABLE && it.value == null }


public data class AudioPowerReport(val enabled: Boolean, val observedAtMillis: Long, val fromEvent: Boolean) {
    public companion object {

        public fun from(sdk: My16Ada): AudioPowerReport? {
            if (!sdk.isRunning || sdk.reading("hu.av.state")?.state != DataState.OK ||
                sdk.avRecord("hu.av.1.event.1") != null || sdk.avRecord("hu.av.3.event.1") != null) return null
            val primary = sdk.avRecord("hu.av.1.event.1.0")
            val cache = sdk.reading("hu.av.13")?.takeIf { it.state == DataState.CACHED }
            val row = primary ?: cache ?: return null
            val enabled = row.value?.toBooleanStrictOrNull() ?: return null
            val at = if (primary == null) 0L else primary.audioArrival() ?: return null
            if (cache != null && cache.value != row.value) return null
            val external = sdk.avRecord("hu.av.3.event.1.0")
            if (external != null && (external.audioArrival() ?: return null) >= at &&
                external.value != row.value) return null
            return AudioPowerReport(enabled, row.observedAtMillis, primary != null)
        }
    }
}


public data class DiscInsertion(val state: State, val observedAtMillis: Long, val fromEvent: Boolean) {
    public enum class State {
        EMPTY, LOADING, READING, EJECTING, RETRY_EJECT, EJECTED, RELOADING,
        UNIDENTIFIED, CD_GROUP, DATA_GROUP, OTHER
    }

    public companion object {

        public fun from(sdk: My16Ada): DiscInsertion? {
            if (!sdk.isRunning || sdk.reading("hu.av.state")?.state != DataState.OK) return null


            if (sdk.avRecord("hu.av.1.event.10") != null) return null
            val event = sdk.avRecord("hu.av.1.event.10.0")
            val row = if (event != null) {
                if (event.audioArrival() == null) return null
                event
            } else sdk.reading("hu.av.96")?.takeIf { it.state == DataState.CACHED } ?: return null
            val state = when (row.value?.toIntOrNull()) {
                32 -> State.EMPTY
                33 -> State.LOADING
                34 -> State.READING
                35 -> State.EJECTING
                36 -> State.RETRY_EJECT
                37 -> State.EJECTED
                38 -> State.RELOADING
                1 -> State.UNIDENTIFIED

                AUDIO_DISC_READY, 3, 4, 12 -> State.CD_GROUP
                DATA_DISC_READY -> State.DATA_GROUP
                6, 7, 8, 9, 10, 11, 13, 14 -> State.OTHER
                else -> return null
            }
            return DiscInsertion(state, row.observedAtMillis, row === event)
        }
    }
}


public data class BluetoothAudioFeatures(
    val groupNavigationReported: Boolean?, val browsingReported: Boolean?
) {
    public companion object {

        public fun from(sdk: My16Ada): BluetoothAudioFeatures? {
            fun value(id: String) = sdk.reading(id)?.takeIf { it.state == DataState.OK }?.value

            if (value("hu.bt.profile.2") != "2" ||
                sdk.reading("hu.av.13")?.takeIf { it.state == DataState.CACHED }?.value != "true" ||
                AudioPowerReport.from(sdk)?.enabled != true ||
                value("hu.av.76")?.toIntOrNull() != BT || value("hu.av.186")?.toIntOrNull() != NO_INTERRUPT) return null
            fun flag(kind: Int) = when (value("hu.av.108.$kind")) {
                "true" -> true
                "false" -> false
                else -> null
            }


            if (flag(3) != true) return null
            val group = flag(0) ?: return null
            val lists = flag(1)?.takeIf { it == flag(2) } ?: return null
            return BluetoothAudioFeatures(group, lists)
        }
    }
}

public enum class AmplifierKind { NORMAL, PREMIUM }


public data class AudioHardware(
    val usb1: Boolean?, val usb2: Boolean?, val tuner: Boolean?, val dab: Boolean?,
    val drive: Boolean?, val aux: Boolean?, val amplifier: Boolean?, val amplifierKind: AmplifierKind?,
    val centerSpeaker: Boolean?, val subwoofer: Boolean?
) {
    public companion object {

        public fun from(sdk: My16Ada): AudioHardware? {
            if (!sdk.isRunning || sdk.reading("hu.unit.state")?.state != DataState.OK) return null


            fun observed(id: String) = sdk.reading(id)?.observedAtMillis ?: Long.MIN_VALUE
            val devices = maxOf(observed("hu.unit.2.event.1"), observed("hu.unit.2.event.1.0"),
                observed("hu.unit.2.event.1.1"))
            val kind = maxOf(observed("hu.unit.5.event.1"), observed("hu.unit.5.event.1.0"))
            fun report(id: String, after: Long): Boolean? {
                val query = sdk.reading(id) ?: return null
                if (query.state != DataState.OK || query.observedAtMillis <= after) return null
                return when (query.value) { "0" -> false; "1" -> true; else -> null }
            }
            fun connected(device: Int) = report("hu.unit.31.$device", if (device == 5) maxOf(kind, devices) else devices)
            val amp = when (report("hu.unit.53", kind)) {
                false -> AmplifierKind.NORMAL
                true -> AmplifierKind.PREMIUM
                null -> null
            }

            return AudioHardware(connected(0), connected(1), connected(4), connected(24), connected(11),
                connected(12), if (amp == AmplifierKind.PREMIUM) connected(5) else null, amp,
                connected(29), connected(30))
        }
    }
}


public data class SoundChange<T : Any>(
    val value: T, val receivedAtElapsedMillis: Long, val volumeType: Int
)


public data class SoundChanges(
    val speedVolume: SoundChange<VehicleDecoder.SpeedVolume>?,
    val settings: SoundChange<SoundSettings>?,
    val surroundRaw: SoundChange<Int>?,

    val keyMute: SoundChange<Boolean>? = null
)

private class SoundSlot<T : Any> {
    private var latest = 0L
    private var change: SoundChange<T>? = null

    fun record(at: Long, type: Int?, value: T?) {
        if (at < latest) return
        val next = if (type != null && value != null) SoundChange(value, at, type) else null
        if (at == latest) {
            if (change != next) change = null
            return
        }
        latest = at
        change = next
    }

    fun after(since: Long) = change?.takeIf { it.receivedAtElapsedMillis > since }
}

private inline fun soundFields(popup: Boolean?, level: (String) -> Int?): SoundSettings? {
    return SoundSettings(
        level("mBass") ?: return null, level("mMiddle") ?: return null, level("mTreble") ?: return null,
        level("mFader") ?: return null, level("mBalance") ?: return null, level("mWoofer") ?: return null,
        level("mMultiCh") ?: return null, popup
    )
}


public data class SoundSettings(
    val bass: Int, val middle: Int, val treble: Int,
    val fader: Int, val balance: Int, val woofer: Int, val multiChannel: Int,

    val sourcePopup: Boolean? = null
) {
    public companion object {


        private fun cachedLevel(sdk: My16Ada, id: String): Int? {
            if (!sdk.isRunning || sdk.reading("hu.av.state")?.state != DataState.OK) return null
            return sdk.reading(id)?.takeIf { it.state == DataState.CACHED }
                ?.value?.toIntOrNull()?.takeIf { it in 0..3 }
        }


        public fun speedVolumeSetting(sdk: My16Ada): VehicleDecoder.SpeedVolume? =
            cachedLevel(sdk, "hu.av.20.0")?.let { VehicleDecoder.speedVolume(it) }


        public fun loudnessCode(sdk: My16Ada): Int? = cachedLevel(sdk, "hu.av.22.0")


        public fun from(sdk: My16Ada): SoundSettings? {
            if (!sdk.isRunning || sdk.reading("hu.av.state")?.state != DataState.OK) return null
            val header = sdk.reading("hu.av.11.0.parameterClass") ?: return null
            if (header.state != DataState.CACHED ||
                header.value != "com.mitsubishielectric.ada.appservice.avapservice.data.SoundSetting") return null
            fun field(key: String) = sdk.reading("hu.av.11.0.$key")
                ?.takeIf { it.state == header.state && it.source == header.source }?.value

            if (sdk.reading("hu.av.11.0.parameter")?.state == DataState.UNSUPPORTED) return null
            if (field("parameterPresent") != "true" || field("hd")?.toBooleanStrictOrNull() == null) return null
            val popup = field("popup")?.toBooleanStrictOrNull() ?: return null
            return soundFields(popup) { key -> field("parameter.$key")?.toIntOrNull() }
        }
    }
}
