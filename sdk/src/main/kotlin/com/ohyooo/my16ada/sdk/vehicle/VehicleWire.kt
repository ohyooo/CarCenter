
package com.ohyooo.my16ada.sdk.vehicle

import com.ohyooo.my16ada.sdk.BinderQuery

import android.os.Parcel
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.headunit.ANDROID_BUNDLE_MAGIC
import com.ohyooo.my16ada.sdk.headunit.BeaconPayload
import com.ohyooo.my16ada.sdk.honda.hondaLayouts
import com.ohyooo.my16ada.sdk.honda.notificationKeys
import java.nio.ByteBuffer

internal fun decodeCpuVersionBytes(bytes: ByteArray): String? =
    Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        .trim { it <= ' ' }
        .takeIf { it.isNotEmpty() }

internal class VehiclePlan(
    val key: String, val group: String, val component: String, val descriptor: String,
    val queries: List<VehicleQuery>, val watches: List<VehicleWatch>
) {
    val isNavigationChild: Boolean get() =
        component == "com.mitsubishielectric.ada.appservice.navigation.NavigationApService" &&
            descriptor.startsWith("com.honda.displayaudio.")
}
internal class VehicleQuery(
    override val tx: Int, val id: String, val label: String, val type: String, val arg: Int?
) : BinderQuery
internal class VehicleWatch(
    val add: Int, val remove: Int, val id: String, val label: String, val descriptor: String,
    val result: String, val args: IntArray, val events: Map<Int, VehicleEvent>
)
private fun parseFields(fields: String) = fields.split(',').filter { it.isNotEmpty() }.map {
    it.substringBefore('=') to it.substringAfter('=')
}

internal class VehicleEvent(val name: String, val fields: String, val oneway: Boolean) {
    val layout by lazy { parseFields(fields) }
}

private val busLayouts by lazy {
    listOf("BcanCommonData", "FcanCommonData").associateWith { parseFields(cpuSchemas.getValue(it)) }
}

internal val bcanKeys by lazy {
    busLayouts.getValue("BcanCommonData").map { "bcanCommonData.${it.first}" }
}

private val fcanKeys by lazy {
    busLayouts.getValue("FcanCommonData").map { "fcanCommonData.${it.first}" }
}

private val PhoneFrame.isFcan get() = id == 3216

internal fun busKeysForFrame(frame: PhoneFrame): List<String> = if (frame.isFcan) fcanKeys else bcanKeys

private val busVinKeys by lazy {
    receiveFields.getValue("vinnoFromCan") + bcanKeys
}

internal fun vinKeys(watchId: String, code: Int): List<String>? = when (watchId) {
    "vehicle.mitsubishi.58" -> if (code == 1) receiveFields.getValue("vinnoFromCan") else null
    "vehicle.cpu.229" -> if (code == 8) busVinKeys else null
    else -> null
}

internal val climateDisplayKeys: List<String> = vehicleSchemas.getValue("AirConditionerDisplayData").split(',')
    .map { "acState." + it.substringBefore('=') } + listOf("acState.fanDisplayLevel", "acState.acDisplayEnabled")

internal const val AC_STATE_SUFFIX = ".251231057"
private val climateSignalKeys = listOf("C_DRTEMP_AC", "C_ASTEMP_AC", "C_05TEMPSTEP_AC", "C_ACVARIATION")
internal val climateHeaderKeys = climateSignalKeys + listOf("driverSetDisplay", "passengerSetDisplay")


private val ecoBcanSignals = mapOf(
    ".318332752" to listOf("C_DISPLAY_UNIT", "C_DISPLAY_TRIPA"),
    ".318333008" to listOf("C_TRICOM1_UNIT", "C_TRICOM_INST_FUEL_TARGET_SEG", "C_TRICOM_INST_FUEL_MAX_SEG", "C_TRICOM_INST_FUEL_MAX_VALUE"),
    ".318333264" to listOf("C_TRICOM2_UNIT", "C_TRICOM_AVG_FUELA", "C_METER_ECO_TRIPA_OVERFLOW"),
    ".318333520" to listOf("C_TRICOM_RANGE_UNIT", "C_TRICOM_RANGE"),
    ".318335824" to listOf("C_TRICOM4_UNIT", "C_METER_ECO_AVG_FUEL_CURRENT", "C_METER_ECO_AVG_FUEL_1", "C_FUELCOMP_STATUS")
)
private val eng324Signals = listOf(
    "ENG_ENG_COOLANT_TEMP", "ENG_FUEL_USED", "ENG_OILPURESSUR_LAMP_METER_INT", "ENG_ALIVE_COUNTER_324", "ENG_CHECKSUM_324"
)

internal fun ecoSignalKeys(watchId: String, code: Int, suffix: String): List<String>? = when {
    code != 1 -> null
    watchId == "vehicle.air.14" -> ecoBcanSignals[suffix]
    watchId == "vehicle.air.16" && suffix == ".804" -> eng324Signals
    else -> null
}


internal class VehicleWire(private val p: Parcel, private val revealIdentifiers: Boolean) {
    private var phoneFrame: PhoneFrame? = null
    private var ecoSignals: List<String> = emptyList()
    private val out = linkedMapOf<String, String?>()
    private val types = mutableMapOf<String,String>()
    private val disconnected = mutableListOf<String>()
    private var valid = true
    internal var suffix = ""
        private set
    private var sensitive = false

    init { require(p.dataAvail() in 0..262144) }
    fun finish() = require(p.dataAvail() == 0)
    @IgnorableReturnValue
    fun int(): Int { require(p.dataAvail() >= 4); return p.readInt() }
    private fun bool(): Boolean = when (int()) {
        0 -> false
        1 -> true
        else -> error("Invalid flag")
    }
    private fun count(limit: Int): Int = int().also { require(it in -1..limit) }
    private fun string(): String? {
        val start = p.dataPosition()
        val n = count(4096)
        if (n < 0) return null
        require((n + 1) * 2 <= p.dataAvail())
        p.setDataPosition(start)
        return requireNotNull(p.readString()).also { require(it.length == n) }
    }
    private fun bytes(limit: Int = 4096): ByteArray? {
        val start = p.dataPosition()
        val n = count(limit)
        if (n < 0) return null
        require(n <= p.dataAvail())
        p.setDataPosition(start)
        return requireNotNull(p.createByteArray()).also { require(it.size == n) }
    }
    private fun field(name: String, value: Any?, type: String? = null) {
        val srcType = type ?: when (value) {
            is Boolean -> "Boolean"
            is Int -> "Int"
            is Long -> "Long"
            is Float -> "Float"
            is Double -> "Double"
            is String -> "String"
            else -> null
        }
        if (srcType != null) types[name] = srcType
        require(out.size < 4096 && !out.containsKey(name))
        out[name] = value?.toString()
    }

    private fun decimalBytes(data: ByteArray): String = buildString(data.size * 4) {
        for (i in data.indices) {
            if (i != 0) append(' ')
            append(data[i].toInt() and 255)
        }
    }
    private fun fmAnalogNotice(first: Boolean) {
        val display = out["radioDisplayData.DispType"]
        if (display == "1" || display == "16") return
        val prefix = "radioDisplayData.current."
        fun current(key: String) = out[prefix + key]

        val ordinary = !first && display == "0" && current("status") == TunerDecoder.RadioStatus.NORMAL.name &&
            current("bandRaw") == "1" && current("source") == "0" &&
            (current("frequencyKhz")?.toIntOrNull() ?: 0) > 0 && current("digitalMode") == "0" &&
            current("hdSubchannel") == "0" && current("blendMode") == "0" &&
            current("spsMask") == "0" && current("flag.MPS") == "false" &&
            current("flag.ALARM_INTERRUPT") == "false" &&
            current("diagnosticMode")?.let { it != "0" } != true
        val notice = if (!ordinary) null else when (current("interruptSource")) {
            "22" -> "TA"
            "24" -> "NEWS"
            else -> null
        }
        field(prefix + "analogNotice", notice, "String")
    }

    private fun tunerFeatures(prefix: String, digital: Boolean, frame: TunerDecoder.Frame?) {
        fun put(key: String, value: Any?) = field(prefix + "features." + key, value)
        if (digital) {
            val page = frame as? TunerDecoder.DigitalFeatures
            put("bandChange", page?.bandChange)
            put("trafficAnnouncement", page?.trafficAnnouncement)
        } else {
            val page = frame as? TunerDecoder.Features
            put("fmPresetMax", page?.fmPresets)
            put("amPresetMax", page?.amPresets)
            put("lwPresetMax", page?.lwPresets)
            put("hdEnabled", page?.hdEnabled)
            put("radioTextEnabled", page?.radioTextEnabled)
            put("afEnabled", page?.afEnabled)
        }
    }
    private fun tuner(prefix: String, displayType: Int, data: ByteArray?, digital: Boolean = false) {
        val frame = data?.let { if (digital) TunerDecoder.dab(displayType, it) else TunerDecoder.radio(displayType, it) }
        val group = when (frame) {
            is TunerDecoder.Presets -> "bank.${frame.bandRaw}."
            is TunerDecoder.DigitalPresets -> "bank.${frame.bandRaw}."
            else -> "current."
        }
        fun put(key: String, value: Any?) = field(prefix + group + key, value)
        fun station(key: String, s: TunerDecoder.Station?) {
            put(key + "memory", s?.memory)
            put(key + "frequencyRaw", s?.frequencyRaw)
            put(key + "frequencyKhz", s?.frequencyKhz)
            put(key + "name", s?.name)
            put(key + "hdSubchannel", s?.hdSubchannel)
            if (key.isNotEmpty()) {
                put(key + "callSignType", s?.callSignType)
                put(key + "callSign", s?.callSign)
            }
        }
        field(prefix + "decoded", frame != null)
        if (displayType == 16) return tunerFeatures(prefix, digital, frame)


        if (displayType == 0) {
            if (digital) {
                val status = out["status"]?.toIntOrNull()?.let { TunerDecoder.dabStatus(it) }
                put("status", status?.name)
                val page = when (status) {
                    null, TunerDecoder.DabStatus.OFF, TunerDecoder.DabStatus.NO_SIGNAL, TunerDecoder.DabStatus.NO_SERVICE -> null
                    else -> frame as? TunerDecoder.Digital
                }
                put("bandRaw", page?.bandRaw)
                put("source", page?.source)
                put("interruptSource", page?.interruptSource)
                put("memory", page?.memory)
                put("channelId", page?.channelId)
                put("frequencyTableValue", page?.frequencyTableValue)
                put("frequencyKhz", page?.channelId?.let { TunerDecoder.dabFrequencyKHz(it) })
                put("ensembleId", page?.ensembleId)
                put("serviceId", page?.serviceId)
                put("componentId", page?.componentId)
                put("ptyGroup", page?.ptyGroup)
                put("signalLevel", page?.signalLevel)
                put("dabSignalDb", page?.signalDb)
                put("range", page?.range)
                put("rangeSetting", page?.rangeSetting?.name)
                for (flag in TunerDecoder.DabFlag.entries) put("flag." + flag.name, page?.flags?.contains(flag))
            } else {
                val status = out[prefix + "Status"]?.toIntOrNull()?.let { TunerDecoder.radioStatus(it) }
                put("status", status?.name)
                val page = if (status == null || status == TunerDecoder.RadioStatus.OFF) null else frame as? TunerDecoder.Current
                put("bandRaw", page?.bandRaw)
                put("source", page?.source)
                put("interruptSource", page?.interruptSource)
                put("interruptRequestRaw", page?.interruptRequestRaw)
                station("", page?.station)
                put("ptyGroup", page?.ptyGroup)
                put("digitalMode", page?.digitalMode)
                put("digitalData", page?.digitalData)
                put("digitalAudio", page?.digitalAudio)
                put("hdEnabledIndicator", page?.takeIf {
                    val band = it.source
                    val frequency = it.station.frequencyKhz
                    status == TunerDecoder.RadioStatus.NORMAL && it.interruptRequestRaw == 0 &&
                        band != null && frequency != null && TunerDecoder.displayableFrequency(band, frequency)
                }?.hdEnabledIndicator)
                put("blendMode", page?.blendMode)
                put("blend", page?.blend?.name)
                put("digitalBlend", page?.digitalBlend)
                put("hdProgram", page?.station?.hdSubchannel?.let { TunerDecoder.hdProgram(it) }?.name)
                put("hdAnnounced", page?.announcedPrograms?.joinToString(", ", "[", "]") { it.name })
                put("spsMask", page?.spsMask)
                put("piCode", page?.piCode)
                put("diagnosticMode", page?.diagnosticMode)
                for (flag in TunerDecoder.RadioFlag.entries) put("flag." + flag.name, page?.flags?.contains(flag))
            }
            return
        }
        when (frame) {
            is TunerDecoder.Presets -> {
                put("bandRaw", frame.bandRaw)
                put("source", frame.source)
                put("page", frame.page)
                for (s in frame.stations) station("preset.${s.memory}.", s)
            }
            is TunerDecoder.DigitalPresets -> {
                put("bandRaw", frame.bandRaw)
                put("source", frame.source)
                put("page", frame.page)
                for (s in frame.stations) {
                    val key = "preset.${s.memory}."
                    put(key + "ensembleIdRaw", s.ensembleIdRaw)
                    put(key + "serviceIdRaw", s.serviceIdRaw)
                    put(key + "avEnsembleId", s.avEnsembleId)
                    put(key + "avServiceId", s.avServiceId)
                    put(key + "componentId", s.componentId)
                    dabLabel(prefix + group + key, s.label)
                }
            }
            else -> Unit
        }
    }

    private fun dabLabel(prefix: String, label: TunerDecoder.DabLabel?) {
        field(prefix + "code", label?.code)
        field(prefix + "name", label?.name)
        field(prefix + "shortMask", label?.shortMask)
        field(prefix + "shortName", label?.shortName)
    }

    private fun dtvPage(data: ByteArray?) {
        val status = requireNotNull(out["status"]).toInt()
        val type = requireNotNull(out["dispType"]).toInt()
        val frame = data?.let { TunerDecoder.dtvReception(status, type, it) }

        val display = data?.let { TunerDecoder.dtvDisplay(status, type, it) }
        val indicators = data?.let { TunerDecoder.dtvIndicators(status, type, it) }
        field("dtv.multiService", indicators?.multiService, "Boolean")
        field("dtv.multiAngle", indicators?.multiAngle, "Boolean")
        field("dtv.multiplexSound", indicators?.multiplexSound, "Boolean")
        field("dtv.segment", indicators?.segment, "Int")
        field("dtv.caption", indicators?.caption, "Int")
        field("dtv.channel", frame?.channel ?: display?.channel, "Int")
        field("dtv.tripleFigureChannel", display?.tripleFigureChannel, "Int")
        field("dtv.sensitivityRaw", display?.sensitivityRaw, "Int")
        field("dtv.sensitivityLevel", display?.sensitivityLevel, "Int")
        field("dtv.receivingModeIndicator", display?.receivingModeIndicator, "Int")
        field("dtv.audioModeRaw", display?.audioModeRaw, "Int")
        field("dtv.stereo", display?.stereo, "Boolean")
        field("dtv.surround", display?.surround, "Boolean")
        field("dtv.multiChannelIndicator", display?.multiChannelIndicator, "Int")
        field("dtv.locked", frame?.locked, "Boolean")
        field("dtv.lock1", frame?.lock1, "Boolean")
        field("dtv.lock2", frame?.lock2, "Boolean")
        field("dtv.tmccA", frame?.tmccA, "Int")
        field("dtv.tmccB", frame?.tmccB, "Int")
        field("dtv.tmccC", frame?.tmccC, "Int")
        field("dtv.perA", frame?.perA, "Int")
        field("dtv.perB", frame?.perB, "Int")
        field("dtv.perC", frame?.perC, "Int")
        field("dtv.cn1", frame?.cn1, "Int")
        field("dtv.cn2", frame?.cn2, "Int")
        field("dtv.agc1", frame?.agc1, "Int")
        field("dtv.agc2", frame?.agc2, "Int")
        field("dtv.ant1", frame?.ant1, "Int")
        field("dtv.ant2", frame?.ant2, "Int")
    }

    private fun discAudio(data: ByteArray?) {
        val display = requireNotNull(out["dispType"]).toInt()
        val drive = requireNotNull(out["type"]).toInt()
        val status = requireNotNull(out["status"]).toInt()
        val transport = VehicleDecoder.discTransport(drive, status)
        if (display == 11 || display == 0 || transport?.stableMusicPage != true) {
            val folder = data?.let { VehicleDecoder.discFolder(drive, status, display, it) }
            field("disc.directory.number", folder?.number, "Int")
            field("disc.directory.level", folder?.level, "Int")
            field("disc.directory.parent", folder?.parent, "Int")
            field("disc.directory.firstTrack", folder?.firstTrack, "Int")
            field("disc.directory.trackCount", folder?.trackCount, "Int")
        }
        if (display != 0 && transport?.stableMusicPage == true) return
        field("disc.transport", transport?.name, "String")
        field("disc.drive", drive, "Int")
        val info = data?.let { VehicleDecoder.discAudio(drive, status, display, it) }
        val dvd = if (info == null && data != null) VehicleDecoder.dvdAudio(drive, status, display, data) else null
        val channels = info?.channels ?: dvd?.channels
        field("disc.source", info?.source)
        field("disc.mediaCode", info?.mediaCode ?: dvd?.mediaCode)
        field("disc.dvd.streamNumberRaw", dvd?.streamNumberRaw, "Int")
        field("disc.dvd.languageRaw", dvd?.languageRaw, "Int")
        field("disc.dvd.attributeRaw", dvd?.attributeRaw, "Int")
        field("disc.dvd.attribute", dvd?.attribute?.name, "String")
        field("disc.dvd.sampleRateRaw", dvd?.sampleRateRaw, "Int")
        field("disc.dvd.sampleRateHz", dvd?.sampleRateHz, "Int")
        field("disc.dvd.bitDepthRaw", dvd?.bitDepthRaw, "Int")
        field("disc.dvd.bitDepth", dvd?.bitDepth, "Int")
        field("disc.positionMs", info?.positionMs)
        field("disc.track", info?.track)
        field("disc.trackCount", info?.trackCount)
        field("disc.alternateTrack", info?.alternateTrack, "Int")
        field("disc.folder", info?.folder)
        field("disc.folderCount", info?.folderCount)
        field("disc.trickPlay", info?.trickPlay)
        field("disc.mode", info?.mode?.name, "String")
        field("disc.folderLevel", info?.folderLevel, "Int")
        field("disc.channels.frontLeft", channels?.frontLeft, "Boolean")
        field("disc.channels.frontRight", channels?.frontRight, "Boolean")
        field("disc.channels.rearLeft", channels?.rearLeft, "Boolean")
        field("disc.channels.rearRight", channels?.rearRight, "Boolean")
        field("disc.channels.center", channels?.center, "Boolean")
        field("disc.channels.woofer", channels?.woofer, "Boolean")
    }

    private fun radioArtwork(data: ByteArray?) {
        val page = data?.let { TunerDecoder.artworkPage(it) }
        field("artwork.page", page?.page)
        field("artwork.total", page?.total)
        field("artwork.bandRaw", page?.bandRaw)
        field("artwork.source", page?.source)
        field("artwork.frequencyRaw", page?.frequencyRaw)
        field("artwork.frequencyKhz", page?.frequencyKhz)
        field("artwork.subchannel", page?.subchannel)
        field("artwork.dataType", page?.dataType)
        field("artwork.kind", page?.kind?.name, "String")
        field("artwork.lotId", page?.lotId)
        field("artwork.payloadBytes", page?.payloadBytes)
    }


    private fun tunerMetadata(prefix: String, type: String, key: String, data: ByteArray?) {
        fun number(part: String) = requireNotNull(out[prefix + part]).toInt()
        when (type) {
            "RadioTmcServiceListData" -> {
                val stations = data?.let { TunerDecoder.tmcStations(number("Result"), number("StationNum"), it) }
                field(prefix + "stationCount", stations?.size, "Int")

                val list = stations?.takeIf { it.isNotEmpty() }
                field(prefix + "stations.countryCode", list?.joinToString(" ") { it.countryCode.toString() })
                field(prefix + "stations.locationTable", list?.joinToString(" ") { it.locationTable.toString() })
                field(prefix + "stations.encodedTable", list?.joinToString(" ") { it.encodedTable?.toString() ?: "-" })
                field(prefix + "stations.serviceId", list?.joinToString(" ") { it.serviceId.toString() })
                field(prefix + "stations.encryptionId", list?.joinToString(" ") { it.encryptionId.toString() })
                field(prefix + "stations.frequencyRaw", list?.joinToString(" ") { it.frequencyRaw.toString() })
            }
            "RadioTmcInfoData" -> {
                val groups = data?.let { TunerDecoder.tmcGroups(number("GroupDataNum"), it) }
                field(prefix + "groupCount", groups?.size, "Int")
                field(prefix + "groupsABCD", groups?.takeIf { it.isNotEmpty() }?.joinToString("; ") {
                    "${it.a} ${it.b} ${it.c} ${it.d}"
                })
            }
            "HdTmcStatusData", "HdTmcStationInfoData" -> {
                field(prefix + "stationName", data?.let {
                    TunerDecoder.hdTmcCallSign(number("CallSignKind"), number("CallSignCharCode"), it)
                }, "String")
            }
            "RadioCharacterData" -> if (key == "Frequency") {
                field(prefix + "frequencyRaw", data?.takeIf { it.size == 2 }?.let {
                    ((it[0].toInt() and 255) shl 8) or (it[1].toInt() and 255)
                })
            } else {
                val kind = out[prefix + "Character"]?.toIntOrNull()
                val text = if (kind == null || data == null) null else
                    TunerDecoder.radioText(kind, number("CharacterCode"), number("DataLength"), data)
                field(prefix + "textKind", kind?.let { TunerDecoder.textKind(it) }?.name, "String")
                field(prefix + "text", text, "String")
            }
            "StationListData" -> {
                val band = out[prefix + "Band"]?.toIntOrNull()
                val entries = band?.let { TunerDecoder.stationList(it, number("ListDataSize"), data) }
                field(prefix + "listCleared", band?.let { it == 0 }, "Boolean")
                field(prefix + "entryCount", entries?.size)
                repeat(5) { i ->
                    val e = entries?.getOrNull(i)
                    val p = prefix + "entry.$i."
                    field(p + "frequencyRaw", e?.frequencyRaw)
                    field(p + "memory", e?.memory)
                    field(p + "tp", e?.tp)
                    field(p + "hd", e?.hd)
                    field(p + "ptyGroup", e?.ptyGroup)
                    field(p + "piCode", e?.piCode)
                    field(p + "name", e?.name)
                    field(p + "hdPsStatus", e?.hdPsStatus)
                    field(p + "mainPty", e?.mainPty)
                    field(p + "subPty", e?.subPty?.joinToString(" "))
                    field(p + "hdShortNameCode", e?.hdShortNameCode)
                    field(p + "hdShortName", e?.hdShortName)
                }
            }
            "DabCharacterData" -> {
                val text = data?.let { TunerDecoder.dabText(number("Type"), it) }


                field(prefix + "frequencyKhz", text?.let { TunerDecoder.dabFrequencyKHz(number("ChId")) }, "Int")
                dabLabel(prefix + "ensemble.", text?.ensemble)
                dabLabel(prefix + "service.", text?.service)
                field(prefix + "dynamicText", text?.dynamicText, "String")
            }
            "DabListData" -> {
                val kind = out["listType"]?.toIntOrNull() ?: return
                if (kind !in 1..2) return
                val entries = data?.let { TunerDecoder.dabList(kind, number("ListDataSize"), it) }
                val list = prefix + if (kind == 1) "ensemble." else "service."

                field(list + "bandRaw", out[prefix + "Band"]?.toIntOrNull(), "Int")
                field(list + "entryCount", entries?.size)
                field(list + "page", out[prefix + "CurrentPage"]?.toIntOrNull(), "Int")
                field(list + "end", out[prefix + "ListEnd"]?.toIntOrNull(), "Int")
                repeat(if (kind == 1) 8 else 6) { i ->
                    val e = entries?.getOrNull(i)
                    val p = list + "entry.$i."
                    field(p + "number", e?.number)
                    field(p + "channelId", e?.channelId)
                    field(p + "frequencyKhz", e?.channelId?.let { TunerDecoder.dabFrequencyKHz(it) }, "Int")
                    field(p + "ensembleId", e?.ensembleId)
                    if (kind == 2) {
                        field(p + "serviceId", e?.serviceId)
                        field(p + "componentId", e?.componentId)
                        field(p + "memory", e?.memory)
                        field(p + "ptyGroup", e?.ptyGroup)
                        field(p + "tp", e?.tp)
                    }
                    dabLabel(p, e?.label)
                }
            }
        }
    }
    fun navActive(): Boolean {
        if (!bool()) return false
        record("", "TimeZoneInfo", false)
        return true
    }
    private fun array(name: String, type: String, names: List<String>? = null, clearNamed: Boolean = false) {
        val n = count(512)
        if (n == -1) {
            if (clearNamed && names != null) names.forEach { field("$name.$it", null, "Int") }
            else field(name, null)
            return
        }
        if (names != null) require(names.size == n)
        if (n == 0) field(name,"[]")
        repeat(n) {
            val child = names?.get(it) ?: it.toString()
            field(if (name.isEmpty()) child else "$name.$child", if (type == "[]Z") bool() else int())
        }
    }

    private fun bundle(name: String, allowed: Collection<String>) {
        if (!bool()) { field(name, null); valid = false; return }
        val size = count(65536)
        if (size <= 0) { field(name,null); valid = false; return }
        require(int() == ANDROID_BUNDLE_MAGIC && size <= p.dataAvail())
        val end = p.dataPosition() + size
        val n = count(256)
        require(n >= 0)
        if (n == 0) { field(name,null); valid = false }
        repeat(n) {

            require(int() == 0)
            val key = requireNotNull(string())
            require(key in allowed && int() == 1)
            val raw = int()
            field(key, if (sensitive && key.startsWith("C_VINBYTE")) "已遮罩" else raw, "Int")
        }
        require(p.dataPosition() == end)
    }

    private fun record(name: String, type: String, presence: Boolean = true, clearMissing: Boolean = false) {
        val prefix = if (name.isEmpty()) "" else "$name."
        val schema = hondaLayouts[type] ?: vehicleSchemas[type] ?: cpuSchemas.getValue(type)
        if (presence && !bool()) {
            val clearFields = clearMissing || when (type) {
                "InstantFuelEfficiencyInformation", "AverageFuelEfficiencyInformation",
                "DistanceToEmptyInformation", "FcDistanceToEmptyInformation",
                "EvDistanceToEmptyInformation", "EnergyFlowInformation", "HydrogenInformation",
                "AirConditionerDisplayData",
                "AudioInterruptData", "RadioPresetMemoryData",
                "RadioTmcServiceListData", "RadioTmcInfoData", "HdTmcStatusData", "HdTmcStationInfoData",
                "RadioCharacterData", "StationListData", "DabCharacterData", "DabListData",
                "RadioDisplayData", "AudioModeData", "AudioStatusData", "DabTunerReceiveInfoData" -> true
                else -> type in hondaLayouts
            }
            if (!clearFields) field(name, null) else {
                for (entry in schema.split(',')) {
                    val key = entry.substringBefore('=')
                    val path = prefix + key
                    if (entry.endsWith("=HondaNotifications")) notificationKeys.forEach { field("$path.$it",null) }
                    else field(path,null)
                    if (entry.endsWith("=ByteArray")) tunerMetadata(prefix, type, key, null)
                }
                if (type == "RadioDisplayData") {
                    tuner(prefix, 0, null)
                    tunerFeatures(prefix, false, null)
                }
                audioFields(prefix, type)
            }
            return
        }
        for ([key, format] in busLayouts[type] ?: parseFields(schema)) {
            val dest = prefix + key
            when (format) {
                "Int" -> field(dest, int())
                "Float" -> { require(p.dataAvail() >= 4); field(dest,p.readFloat().also { require(it.isFinite()) }) }
                "Double" -> { require(p.dataAvail() >= 8); field(dest,p.readDouble().also { require(it.isFinite()) }) }
                "HondaNotifications" -> array(dest,"[]Z",notificationKeys)
                "Byte" -> {
                    val raw = int().toByte().toInt()
                    if (key == "ConnectionStatus" && raw == 0) disconnected.add(prefix)
                    field(dest, raw, "Byte")
                }
                "String" -> field(dest, string())
                "ByteArray" -> {
                    val data = bytes()
                    if (key == "CommandData") continue
                    tunerMetadata(prefix, type, key, data)
                    if (type == "RadioDisplayData" && key == "DispData") {
                        tuner(prefix, requireNotNull(out[prefix + "DispType"]).toInt(), data)
                    }
                    if (type == "BcanCommonData" || type == "FcanCommonData") {
                        val busId = out.getValue(prefix + if (type == "BcanCommonData") "BcanId" else "FcanId")!!.toInt()
                        val state = out.getValue(prefix+"ReceiveState")!!.toInt()
                        require(data == null || data.size == 8)
                        if (busId == 385376848 && !revealIdentifiers) sensitive = true
                        phoneFrame?.let { phoneData(it, prefix, busId, state, data) }
                        val parser = parserForReceiveId(busId)
                        val isBcan = type == "BcanCommonData"
                        if (parser != null && (busId > 8191) == isBcan) {
                            val result = data?.let { VehicleDecoder.decode(parser,it,state) }
                            for (signal in receiveFields.getValue(parser)) {
                                val raw = result?.get(signal)
                                val hidden = sensitive && signal.startsWith("C_VINBYTE")
                                field(signal,when {
                                    raw == null || signal == "C_VSP" && raw == -1 -> null
                                    hidden -> "已遮罩"
                                    else -> raw
                                }, "Int")
                            }
                        }
                    }
                    field(dest, when {
                        data == null -> null
                        sensitive -> "已遮罩 · ${data.size} B"
                        else -> decimalBytes(data)
                    }, "ByteArray")
                }
                "IntArray" -> array(dest, "[]I")
                "BooleanArray" -> array(dest, "[]Z")
                "Parcelable" -> {
                    val cls = string()
                    if (cls == null) field(dest,null)
                    else {
                        require(cls == "com.mitsubishielectric.ada.appservice.vehiclecoordination.$key")
                        record(dest, key, false)
                    }
                }
                "List" -> {
                    val n = count(5)
                    if (n <= 0) field(dest,null)
                    repeat(n.coerceAtLeast(0)) {
                        require(int() == 21 && string() == VehicleDecoder.ECO_ROW)
                        val [fuel, score] = VehicleDecoder.ecoRow(requireNotNull(bytes()))
                        field("$dest.$it.EcoFuel",fuel.takeUnless { v -> v == -1 })
                        field("$dest.$it.EcoScore",score.takeUnless { v -> v == -1 })
                    }
                }
                else -> error("Unknown parcel field")
            }
        }
        audioFields(prefix, type)
    }

    private fun audioFields(prefix: String, type: String) {
        if (type == "AudioModeData") {

            val allZero = if (out[prefix + "MainSource"] == null) null else out.values.all { it == "0" }
            field(prefix + "allZero", allZero, "Boolean")
            val mode = if (allZero != false) null else out[prefix + "MainSource"]?.let {
                VehicleDecoder.audioMode(it.toInt(), requireNotNull(out[prefix + "MainSourceDetail"]).toInt())
            }
            field(prefix + "avSource", mode?.source, "Int")
            field(prefix + "sysComType", mode?.sysComType, "Int")
        } else if (type == "HdTmcStatusData" || type == "HdTmcStationInfoData") {
            val state = out[prefix + "HdTmcStatus"]?.let { TunerDecoder.hdTmcReceiver(it.toInt()) }
            field(prefix + "navigationCode", state?.navigationCode, "Int")
            field(prefix + "displayCode", state?.displayCode, "Int")
            field(prefix + "frequencyMhz", out[prefix + "Frequency"]?.let { TunerDecoder.hdTmcFrequencyMhz(it.toInt()) }, "Float")
            field(prefix + "qualityRatio", out[prefix + "Dsqm"]?.let { TunerDecoder.hdTmcQualityRatio(it.toInt()) }, "Float")
            if (type == "HdTmcStationInfoData") for (i in 1..5) {
                val af = out[prefix + "AfList" + i]?.let { TunerDecoder.hdTmcFrequencyMhz(it.toInt()) }
                field(prefix + "alternative.$i.frequencyMhz", af, "Float")
            }
        } else if (type == "DabTunerReceiveInfoData") {
            val raw = out[prefix + "ElectricIntencity"]?.toInt()
            val allZero = if (raw == null) null else out.values.all { it == "0" }
            field(prefix + "allZero", allZero, "Boolean")
            field(prefix + "intensitySigned", raw?.takeIf { allZero == false }?.let { TunerDecoder.dabIntensity(it) }, "Int")
        } else if (type == "AudioStatusData") {

            val allZero = if (out[prefix + "Status"] == null) null else out.values.all { it == "0" }
            field(prefix + "allZero", allZero, "Boolean")
            fun setting(key: String) = if (allZero == false) out[prefix + key]?.toInt() else null
            val svc = setting("VspLevel")?.let { VehicleDecoder.speedVolume(it) }
            val decoder = setting("MulchChannelDecode")?.let { VehicleDecoder.multiChannelDecode(it) }
            field(prefix + "speedVolume", svc?.name, "String")
            field(prefix + "multiChannelDecode", decoder?.name, "String")

            for (key in listOf("PowerOnMute", "KeyMute", "VstMute", "TeleMute")) {
                val flag = when (setting(key)) { 1 -> true; 0 -> false; else -> null }
                field(prefix + key + "Active", flag, "Boolean")
            }
        }
    }

    private fun typed(type: String) {
        val n = count(if (type == "TripAInformationPackage") 3 else 512)
        if (n <= 0) { field("",if (n == 0) "[]" else null); return }
        repeat(n) { record(it.toString(), type) }
    }

    private fun decorate(id: String, raw: String): String {
        val code = raw.toIntOrNull() ?: return raw
        val desc = when {
            id == "vehicle.mitsubishi.12.9" || id == "vehicle.mitsubishi.100" ->
                mapOf(1 to "P", 2 to "R", 4 to "N", 8 to "D")[code]
            id == "vehicle.mitsubishi.12.3" || id == "vehicle.mitsubishi.49" ->
                listOf("MT","AMT","AT","CVT","DCT").getOrNull(code)
            id == "vehicle.mitsubishi.12.1" || id == "vehicle.mitsubishi.3" ->
                listOf("P","R","N","其他").getOrNull(code)
            id == "vehicle.mitsubishi.12.5" || id == "vehicle.mitsubishi.5" ->
                mapOf(0 to "P", 3 to "其他")[code]
            id == "vehicle.honda.7" -> listOf("日间或初始化默认","夜间").getOrNull(code)
            id == "vehicle.honda.3" || id == "vehicle.honda.4" -> listOf("停止","行驶").getOrNull(code)
            id == "vehicle.air.12" -> listOf("无","左","右").getOrNull(code)
            id == "vehicle.air.7" -> listOf("自动","关闭","调试").getOrNull(code)
            id.startsWith("vehicle.mitsubishi.13.") || id.startsWith("vehicle.mitsubishi.1.") ->
                listOf("未限制","限制中").getOrNull(code)
            else -> null
        }
        return desc?.let { "$it ($raw)" } ?: raw
    }
    fun query(plan: VehiclePlan, q: VehicleQuery): List<Reading> {
        sensitive = !revealIdentifiers && q.id in setOf("vehicle.honda.5","vehicle.honda.6","vehicle.honda.14.1")
        when (q.type) {
            "String" -> field("", string()?.takeIf { it.isNotEmpty() }?.let {
                if (!sensitive) it else if (it.length <= 4) "已遮罩" else "••••"+it.takeLast(4)
            })
            "Z" -> field("",bool())
            "J" -> {
                require(p.dataAvail() >= 8)
                val time = p.readLong()
                if (plan.key == "htele" && time == 0L) valid = false
                field("", time)
            }
            "HondaIntList" -> {
                val size = count(128)
                field("", if (size < 0) null else List(size) { int() }.joinToString(", ", "[", "]"), "IntArray")
            }
            "I", "B" -> {
                val value = if (q.type == "B") int().toByte().toInt() else int()
                if (value == -1 && ((plan.key == "mitsubishi" && q.id != "vehicle.mitsubishi.12.4") ||
                    plan.key == "drive" || q.tx == 35)) valid = false
                field("", decorate(q.id, value.toString()), if (q.type == "I") "Int" else "Byte")
            }
            "[]B" -> {
                require(q.id == "vehicle.cpu.152.0.0")
                field("", bytes()?.let(::decodeCpuVersionBytes), "ByteArray")
            }
            "[]Z" -> array("",q.type,listOf("0","1","2","3"))
            "[]I" -> array("",q.type,listOf("右","左"))
            "[]AirConditionerCommandList","[]TripAInformationPackage" -> typed(q.type.drop(2))
            else -> record("", q.type, clearMissing =
                q.id == "vehicle.eco.7" || q.id == "vehicle.eco.9" || q.id == "vehicle.eco.19")
        }
        finish()
        if (q.id == "vehicle.eco.7") {
            val score = out["EcoScore"]?.toIntOrNull()?.takeIf { it in 0..255 }

            val displayLevel = if (out["ConnectionStatus"] == "1" && score != null) {
                if (score == 0) 0 else minOf(10, score / 10 + 1)
            } else null
            field("ecoRatingDisplayLevel", displayLevel, "Int")
        }
        if (q.id == "vehicle.eco.1") {
            val level = if (out["ConnectionStatus"] == "1") VehicleDecoder.instantFuelGauge(
                requireNotNull(out["InstantFuelEfficiency"]).toInt(),
                requireNotNull(out["InstantFuelEfficiencyUnit"]).toInt()) else null
            field("instantGaugeLevel", level, "Int")
        }
        if (plan.key == "hmodel" && out[""] == "-1") valid = false
        return readings(q.id,if (revealIdentifiers) q.label.removeSuffix("（遮罩）") else q.label,plan.group,plan.descriptor+" #"+q.tx,
            "服务缓存，时间为读取时刻，未标定项保留原值",DataState.CACHED)
    }
    private fun phoneData(frame: PhoneFrame, prefix: String, busId: Int, state: Int, data: ByteArray?) {
        require(busId == frame.id && frame.isFcan == (prefix == "fcanCommonData."))
        val length = requireNotNull(out[prefix + "DataLength"]).toInt()
        require(length in 0..8)
        for (key in frame.fields.keys) {
            val name = "CAN_DATA_$key"
            val raw = if (state == 3 && data != null && coordinationFields.getValue(name).last < length * 8)
                VehicleDecoder.coordination(name, data) else null
            field(name, raw, "Int")
        }
    }

    private fun averageDisplay(raw: Int, unitKey: String): String? {
        val code = out[unitKey]?.toIntOrNull() ?: return null
        if (raw !in 0..2045 || code !in 0..3) return null
        return "平均能效 ${raw / 10.0}（同包单位码 $code，按机型配置换算单位）"
    }


    private fun busConversion(key: String, raw: Int): String? {
        fun unitKey(cpu: String, signal: String) = if (phoneFrame == null) signal else cpu
        fun distanceUnit(cpu: String, signal: String) =
            out[unitKey(cpu, signal)]?.toIntOrNull()?.let { VehicleDecoder.rangeUnit(it) }
        return when (key) {
            "CAN_DATA_INCARTEMP" -> "原厂车内温度传参 ${raw - 30}（未确认温标）"
            "CAN_DATA_ACTEMP_DR", "CAN_DATA_ACTEMP_AS" ->
                "原厂设温传参 ${if (raw >= 32) raw + 26 else raw}（未确认温标）"
            "CAN_DATA_TRIP_A", "C_DISPLAY_TRIPA" ->
                distanceUnit("CAN_DATA_TRIP_A_UNIT", "C_DISPLAY_UNIT")?.let { "行程 A ${raw / 10.0} $it" }

            "CAN_DATA_DISPLAY_TRIPB" -> out["CAN_DATA_TRIP_A_UNIT"]?.toIntOrNull()?.let { VehicleDecoder.rangeUnit(it) }
                ?.let { "行程 B 原厂传参 ${raw / 10.0} $it（未确认有效上限）" }
            "CAN_DATA_DISTANCE_TO_EMPTY", "C_TRICOM_RANGE" ->
                distanceUnit("CAN_DATA_DISTANCE_TO_EMPTY_UNIT", "C_TRICOM_RANGE_UNIT")?.let { "续航 $raw $it" }
            "CAN_DATA_AVERAGE_FUEL_A", "CAN_DATA_TRICOM_AVG_FUELB", "C_TRICOM_AVG_FUELA" ->
                averageDisplay(raw, unitKey("CAN_DATA_AVERAGE_FUEL_UNIT_A", "C_TRICOM2_UNIT"))
            "CAN_DATA_AVERAGE_FUEL", "CAN_DATA_PRE_AVERAGE_FUEL", "C_METER_ECO_AVG_FUEL_CURRENT", "C_METER_ECO_AVG_FUEL_1" ->
                averageDisplay(raw, unitKey("CAN_DATA_AVERAGE_FUEL_UNIT", "C_TRICOM4_UNIT"))
            "CAN_DATA_INSTANT_FUEL", "C_TRICOM_INST_FUEL_TARGET_SEG" ->
                out[unitKey("CAN_DATA_INSTANT_FUEL_UNIT", "C_TRICOM1_UNIT")]?.toIntOrNull()
                    ?.let { VehicleDecoder.instantFuelGauge(raw, it) }?.let { "瞬时能效表 $it 格" }
            else -> null
        }
    }


    private fun tripConversion(key: String, raw: Int): String? {
        val field = key.substringAfterLast('.')
        val prefix = key.removeSuffix(field)
        if (out[prefix + "ConnectionStatus"] != "1") return null
        return when (field) {
            "TripA", "TripMeter" -> {
                val code = out[key + "Unit"]?.toIntOrNull() ?: return null
                val unit = VehicleDecoder.rangeUnit(code) ?: return null
                if (field == "TripA") {
                    if (raw in 0..99999) "行程 A 表显分量 ${raw / 10.0} $unit" else null
                } else {
                    val trip = out[prefix + "TripA"]?.toIntOrNull() ?: return null
                    val fuel = prefix.removeSuffix("TripInformation.") + "AverageFuelEfficiencyAInformation."
                    val count = out[fuel + "TripAOverflowCount"]?.toIntOrNull() ?: return null
                    if (out[fuel + "ConnectionStatus"] != "1" || out[prefix + "TripAUnit"] != code.toString() ||
                        trip !in 0..99999 || count !in 0..15 || raw != trip + count * 100000) return null
                    "行程 A 累计 ${raw / 10.0} $unit（含 $count 次溢出）"
                }
            }
            "TripAUnit", "TripMeterUnit" -> VehicleDecoder.rangeUnit(raw)?.let { "里程单位 $it" }
            "AverageFuelEfficiencyA" -> averageDisplay(raw, key + "Unit")
            "AverageFuelEfficiencyAUnit" -> if (raw in 0..3) "能效单位码，按机型配置解释" else null
            "TripAOverflowCount" -> if (raw in 0..15) "行程 A 里程溢出计数" else null
            else -> null
        }
    }

    fun event(plan: VehiclePlan, w: VehicleWatch, code: Int, event: VehicleEvent, isFirst: (String) -> Boolean): List<Reading> {
        phoneFrame = if (w.id == "vehicle.cpu.229") phoneFrames[code] else null
        val vinFields = vinKeys(w.id, code)
        sensitive = !revealIdentifiers && (vinFields != null || plan.key == "mitsubishi" && (w.add == 65 || w.add == 68))

        val checkPayloadSize = event.name == "onDataUpdated" && (plan.key == "hbcn" || plan.key == "hfmm")
        var payloadSize = -1
        var beacon: ByteArray? = null
        var tunerSoftware: ByteArray? = null
        var serialPresent = false
        if (event.fields.isEmpty()) field("","已收到无参数事件","Unit")
        val busStatus = event.name == "notifyBcanStatus" || event.name == "notifyFcanStatus"
        for ([name, type] in event.layout) {
            when (type) {
                "I" -> {
                    val raw = int()
                    if (checkPayloadSize && name == "length") require(payloadSize >= 0 && raw == payloadSize)
                    if (name == "type" && busStatus ||
                        name == "id" && event.name == "notifySensorValue") suffix = ".$raw"
                    if ((name == "result" && busStatus && raw != 0) ||
                        (name == "gear" && raw == -1)) valid = false
                    field(name, decorate(w.id,raw.toString()), "Int")
                    if (event.name == "onSpeakerConnectInfo" && name == "spKind3") {
                        val reported = VehicleDecoder.reportedSpeakers(
                            requireNotNull(out["spKind1"]).toInt(), requireNotNull(out["spKind2"]).toInt(), raw)
                        field("speakers.reportedCount", reported?.size, "Int")
                        field("speakers.positions", reported?.joinToString(", ", "[", "]") { it.name }, "String")
                    }
                    if (event.name == "onTunerVersionInfo" && name == "destination") {
                        val software = tunerSoftware?.let { TunerDecoder.tunerSoftware(it, serialPresent, raw) }
                        field("tuner.software", software, "String")
                        field("tuner.destination", raw.takeIf { software != null }, "Int")
                    }
                    if (event.name == "onTunerReceiveInfo") when (name) {
                        "vicsReceiveSensitivity" -> field("vicsLevel", TunerDecoder.vicsLevel(raw), "Int")
                        "signalIntencity" -> field("amFmMainDb", TunerDecoder.amFmSignalDb(raw), "Float")
                        "signalIntencitySub" -> field("amFmSubDb", TunerDecoder.amFmSignalDb(raw), "Float")
                        "antType" -> field("tuner", TunerDecoder.antenna(raw)?.display, "String")
                        "antPower" -> field("antennaPowered", TunerDecoder.antennaPower(raw), "Boolean")
                    }
                    if (event.name == "onRadioResult" || event.name == "onDabResult") {
                        val issues = if (event.name == "onRadioResult") TunerDecoder.radioErrors(raw)
                            else TunerDecoder.dabErrors(raw)
                        field("avErrorCode", issues?.let { it.firstOrNull()?.code ?: 0 }, "Int")
                        field("avErrorBits", issues?.joinToString("、") { it.title }?.ifEmpty { "未报告已知错误位" }, "String")
                    }
                    if (event.name == "onVstMuteStatus") field("vstMuteEnabled", raw != 0)
                    if (event.name == "onEqChangeInfo" && name == "bitRate") {
                        val eq = VehicleDecoder.usbEq(requireNotNull(out["type"]).toInt(), requireNotNull(out["codec"]).toInt(), raw)
                        field("usbEq.codec", eq?.codec, "String")
                        field("usbEq.bitRateKbps", eq?.bitRateKbps, "Int")
                    }
                    if (event.name == "onAudioStateTransferData" && name == "decodeDevInfo")
                        field("disc.audioStreamType", VehicleDecoder.discStreamType(requireNotNull(out["audioType"]).toInt(), raw), "Int")
                }
                "Z" -> {
                    val raw = bool()
                    if (name.endsWith("canStatus",ignoreCase=true) && !raw) valid=false
                    field(name,raw)
                }
                "J" -> { require(p.dataAvail() >= 8); field(name,p.readLong()) }
                "D" -> { require(p.dataAvail() >= 8); field(name,p.readDouble().also { require(it.isFinite()) }) }
                "F" -> { require(p.dataAvail() >= 4); field(name,p.readFloat().also { require(it.isFinite()) }) }
                "[]B" -> field(name,bytes(when {
                    checkPayloadSize || event.name == "onBeaconReceiveData" -> 65536
                    event.name == "onRadioArtistExperience" -> 65537
                    else -> 4096
                }).also { bytes ->
                    when (event.name) {
                        "onDabDisplayData" -> tuner("dab.", requireNotNull(out["dispType"]).toInt(), bytes, digital = true)
                        "onExternalDtvTunerDisplayData" -> dtvPage(bytes)
                        "onExternalDiskDriveDisplayData" -> discAudio(bytes)
                        "onRadioArtistExperience" -> radioArtwork(bytes)
                        "onRadioItunesTagging" -> field("tagFieldsPresent", bytes?.let { TunerDecoder.tagFieldsPresent(it) })
                        "onTunerVersionInfo" -> when (name) {
                            "swVersion" -> tunerSoftware = bytes
                            "serialNumber" -> serialPresent = bytes?.firstOrNull()?.toInt()?.let { it != 0 } == true
                            else -> Unit
                        }
                        "onRadioVicsRticInfo" -> {

                            field("pageBlocks22", bytes?.size?.div(22), "Int")
                            field("pageRemainder", bytes?.size?.rem(22), "Int")
                        }
                        "onRadioHdTmc" -> {
                            val page = bytes?.let { TunerDecoder.hdTmcPage(it) }
                            field("hdTmc.page", page?.current, "Int")
                            field("hdTmc.total", page?.total, "Int")
                            field("hdTmc.payloadBytes", page?.payloadBytes, "Int")
                        }
                        "onRdsTmcStatus" -> field("programName", bytes?.let { TunerDecoder.tmcProgramName(it) }, "String")
                        "onHdTmcServiceList" -> {
                            val entries = bytes?.let { TunerDecoder.hdTmcServices(requireNotNull(out["serviceNum"]).toInt(), it) }
                            field("hdTmc.serviceCount", entries?.size, "Int")
                            val list = entries?.takeIf { it.isNotEmpty() }
                            field("hdTmc.services.frequencyMhz", list?.joinToString(" ") { it.frequencyMhz?.toString() ?: "-" })
                            field("hdTmc.services.qualityRatio", list?.joinToString(" ") { it.qualityRatio.toString() })
                        }
                        "onHdRadioXhdrData" -> {
                            val xhdr = bytes?.let { TunerDecoder.xhdr(it) }
                            field("xhdr.mimeHash", xhdr?.mimeHash)
                            field("xhdr.parameterId", xhdr?.parameterId)
                            field("xhdr.data", xhdr?.data)
                            field("xhdr.notice", xhdr?.notice?.name, "String")
                            field("xhdr.artworkReference", xhdr?.artworkReference)
                        }
                        else -> Unit
                    }
                }?.let { data ->
                    if (checkPayloadSize && name == "bytes") {
                        payloadSize = data.size
                        if (plan.key == "hbcn") beacon = data
                    }
                    val beaconFragment = event.name == "onBeaconReceiveData" && name == "receivedData"
                    if (beaconFragment) {
                        field("fragmentBytes", data.size)
                        BeaconPayload.cpuFragment(requireNotNull(out["totalSize"]).toInt(),
                            requireNotNull(out["sendBlock"]).toInt(), requireNotNull(out["totalBlock"]).toInt(),
                            data) { key, value -> field(key, value) }
                    }
                    if (event.name == "onRadioArtistExperience") "广播图片分片 · ${data.size} B"
                    else if (event.name == "onRadioHdTmc") "HD 广播分片 · ${data.size} B"
                    else if (event.name == "onExternalDiskDriveDisplayData" || event.name == "onExternalDtvTunerDisplayData" ||
                        event.name == "onRadioItunesTagging" ||
                        beacon != null || beaconFragment || sensitive || name == "atCode" || name == "serialNumber" && (event.name == "onTunerVersionInfo" || !revealIdentifiers) ||
                        event.name.contains("LogInfo") || event.name.contains("Debug") || event.name == "onEtcReceiveData")
                        "已遮罩 · ${data.size} B"
                    else decimalBytes(data)
                }, "ByteArray")
                "[]I" -> array(name,type,when (event.name) {
                    "onNotifyMicuBcmInformation" -> listOf("canId")+receiveFields.getValue("micuBcmFromCan")
                    "updateTricon3" -> listOf("RangeUnit","Range")
                    "updateMetPhone1" -> listOf("EvDistanceToEmptyKm","EvDistanceToEmptyMile")
                    "updateTriconPhew" -> listOf("RangeTotal")
                    else -> null
                }, clearNamed = plan.key == "eco")
                "Bundle" -> bundle(name,when (event.name) {
                    "onNotifyParkSensInformation" -> receiveFields.getValue("parksensFromCan")
                    "onNotifyParkSens2Information" -> receiveFields.getValue("parksens2FromCan")
                    "onNotifyVinNo" -> receiveFields.getValue("vinnoFromCan")
                    else -> coordinationKeys
                })
                "List" -> typed("CustomizeSettingData")
                else -> record(name,type)
            }
        }
        finish()

        if (vinFields != null) {
            for (key in vinFields) if (key !in out) field(key, null)
        }
        phoneFrame?.let { require(if (it.isFcan) "fcanCommonData.FcanId" in out else "bcanCommonData.BcanId" in out) }
        if (busStatus) {
            ecoSignals = ecoSignalKeys(w.id, code, suffix).orEmpty()
            for (key in ecoSignals) if (key !in out) field(key, null, "Int")
        }
        beacon?.let { BeaconPayload.decode(it) { key, value -> field(key, value) } }

        val first = isFirst(code.toString()+suffix) && w.id != "vehicle.mitsubishi.91"
        if (w.id == "vehicle.air.14" && code == 1 && suffix == AC_STATE_SUFFIX) {

            for (key in climateSignalKeys) if (key !in out) field(key, null, "Int")
            val variation = out["C_ACVARIATION"]
            val step = out["C_05TEMPSTEP_AC"]?.toIntOrNull()
            fun temperature(key: String): String? {
                if (!valid || step == null || out["result"] != "0") return null
                return out[key]?.toIntOrNull()?.let { VehicleDecoder.climateTemperatureDisplay(it, step) }
            }
            field("driverSetDisplay", if (variation == "1" || variation == "2") temperature("C_DRTEMP_AC") else null, "String")
            field("passengerSetDisplay", if (variation == "2") temperature("C_ASTEMP_AC") else null, "String")
        }
        if (w.id == "vehicle.air.21" && code == 1 && event.name == "notifyAcDisplayData") {
            val connected = out["acState.ConnectionStatus"] == "1"

            val fan = if (connected) out["acState.FanAirVolume"]?.toIntOrNull()?.takeIf { it in 0..7 } else null
            val enabled = if (connected) when (out["acState.AcStatus"]) {
                "1" -> false
                "2" -> true
                else -> null
            } else null
            field("acState.fanDisplayLevel", fan, "Int")
            field("acState.acDisplayEnabled", enabled, "Boolean")
        }
        if (w.id == "vehicle.cpu.215" && code == 5 && event.name == "onRadioDisplayData") fmAnalogNotice(first)
        val ambiguousDab = event.name == "onDabTunerReceiveInfo" && out["dabTunerReceiveInfoData.allZero"] == "true"
        val defaultAudio = event.name == "onAudioStatus" && out["audioStatusData.allZero"] == "true" ||
            event.name == "onAudioMode" && out["audioModeData.allZero"] == "true"
        return readings(w.id+".callback."+code+suffix,w.label+" · "+event.name,plan.group,w.descriptor+" #"+code,
            when {
                ambiguousDab -> "全零，无法确认是否为初始缓存"
                defaultAudio -> "整帧与音响默认值相同，不能确认当前音源或设置"
                first -> "首个回调可能是缓存回放，时间为接收时刻"
                else -> "回调接收时刻，未标定项保留原值"
            }, if (first || defaultAudio || ambiguousDab) DataState.CACHED else DataState.OK)
    }
    private fun readings(id: String,label: String,group: String,source: String,detail: String,state: DataState): List<Reading> {
        val observed = System.currentTimeMillis()

        val rangeKey = when (id) {
            "vehicle.eco.4" -> "DistanceToEmpty"
            "vehicle.eco.15.callback.1" -> "data.Range"
            else -> null
        }
        val rangeUnit = when (id) {
            "vehicle.eco.4" -> if (out["ConnectionStatus"] == "1") out["DistanceToEmptyUnit"] else null
            "vehicle.eco.15.callback.1" -> if (valid) out["data.RangeUnit"] else null
            else -> null
        }?.toIntOrNull()?.let { VehicleDecoder.rangeUnit(it) }

        val connected = out["ConnectionStatus"] == "1"
        val instant = id == "vehicle.eco.1"
        val instantContext = instant && connected && out["InstantFuelEfficiencyUnit"]?.toIntOrNull()?.let { it in 0..3 } == true
        val average = id == "vehicle.eco.2"
        val averageContext = average && connected && out["FuelCompStatus"] == "0" &&
            out["AverageFuelEfficiencyUnit"]?.toIntOrNull()?.let { it in 0..3 } == true
        val climateSwitch = id == "vehicle.air.34.0" || id == "vehicle.air.34.1"
        val climate = id == "vehicle.air.21.callback.1"
        val climateConnected = climate && out["acState.ConnectionStatus"] == "1"
        val trip = id == "vehicle.eco.3" || id == "vehicle.eco.5" || id == "vehicle.eco.19"
        return out.map { [key, raw] ->
            val invalidClimate = climate && !climateConnected && key in climateDisplayKeys && key != "acState.ConnectionStatus"
            val tripField = trip && key.isNotEmpty() && !key.endsWith("ConnectionStatus")
            val tripNote = if (tripField) raw?.toIntOrNull()?.let { tripConversion(key, it) } else null
            val invalidTrip = tripField && tripNote == null
            val ecoScore = id == "vehicle.eco.7" && key == "EcoScore"
            val ecoRating = id == "vehicle.eco.7" && key == "ecoRatingDisplayLevel"
            val fuelConsumption = id == "vehicle.eco.9" && key == "FuelConsumption" ||
                key == "CAN_DATA_FUEL_CONSUMPTION" && phoneFrame?.isFcan == true ||
                key == "ENG_FUEL_USED" && key in ecoSignals
            val invalidEco = (instant && key != "ConnectionStatus" && (!instantContext || when (key) {
                "InstantFuelEfficiency" -> raw?.toIntOrNull()?.let { it in 0..63 } != true
                "FuelMaxValue" -> raw?.toIntOrNull()?.let { it in 0..15 } != true
                else -> false
            })) ||
                (average && key == "AverageFuelEfficiencyUnit" && !averageContext) ||
                (id == "vehicle.eco.4" && key == "DistanceToEmptyUnit" && rangeUnit == null) ||
                (id == "vehicle.eco.7" && key != "ConnectionStatus" && !connected) ||
                (ecoScore && raw?.toIntOrNull()?.let { it in 0..255 } != true) ||
                (fuelConsumption && (id == "vehicle.eco.9" && !connected || raw?.toIntOrNull()?.let { it in 0..65535 } != true))
            val fuelCellRange = id == "vehicle.eco.17" && key == "DistanceToEmptyTotal"
            val hydrogenGauge = id == "vehicle.eco.21" && key == "HydrogenRemain"

            val invalidFuelCell = when {
                fuelCellRange -> !connected || raw?.toIntOrNull()?.let { it in 0..2045 } != true
                hydrogenGauge -> !connected || raw == "-1"
                else -> false
            }
            val avgFuel = average && (key == "AverageFuelEfficiency" || key == "PreviousAverageFuelEfficiency")
            val dabStrength = id == "vehicle.cpu.215.callback.32" && key == "dabTunerReceiveInfoData.intensitySigned"
            val dabLevel = id == "vehicle.cpu.215.callback.12" && key == "dab.current.signalLevel"
            val dabLevelCompatibility = id == "vehicle.cpu.215.callback.12" && key == "dab.current.dabSignalDb"
            val unit = if (id == "vehicle.htele.13") "ms" else when (key.substringAfterLast('.')) {
                "DistanceToEmpty", "Range" -> if (key == rangeKey) rangeUnit else null
                "instantGaugeLevel" -> "格"
                "EvDistanceToEmptyKm" -> "km"
                "EvDistanceToEmptyMile" -> "mi"
                "uptimemillis", "positionMs" -> "ms"
                "frequencyKhz" -> "kHz"
                "frequencyMhz" -> "MHz"
                "bitRateKbps" -> "kb/s"
                "sampleRateHz" -> "Hz"
                "bitDepth" -> "bit"
                "amFmMainDb", "amFmSubDb" -> "dB"
                "intensitySigned" -> "dBm".takeIf { dabStrength }
                "minSec", "maxSec" -> if (key.startsWith("dsss.")) "s" else null
                else -> null
            }
            val disconnectedData = disconnected.any { key.startsWith(it) && !key.endsWith("ConnectionStatus") }
            val invalidGroup = !valid && key !in setOf("result","type","canStatus","bcanStatus","id")

            val invalidClimateSwitch = climateSwitch && raw != null && raw != "0" && raw != "1"

            val invalidPulse = key == "pulse" &&
                (id == "vehicle.mitsubishi.98.callback.1" || id == "vehicle.cpu.229.callback.184") &&
                raw?.toLongOrNull()?.let { it in 0L..0xffff_ffffL } != true
            val igVoltage = id == "vehicle.mitsubishi.91.callback.1" && key == "voltage"
            val batteryVoltage = key == "voltage" &&
                (id == "vehicle.mitsubishi.98.callback.1" || id == "vehicle.cpu.229.callback.184")
            val invalidVoltage = (igVoltage || batteryVoltage) && raw != null && raw.toIntOrNull()?.let { it in 0..65535 } != true
            val unavailableClimate = id == "vehicle.air.32.callback.1" && key == "climate" && out["bcanStatus"] != "true"
            val cpuLabel = phoneFrame?.fields?.get(key.removePrefix("CAN_DATA_"))
            val busValue = if (cpuLabel != null || key in ecoSignals) raw?.toIntOrNull() else null
            val invalidBus = busValue != null && when (key) {
                "CAN_DATA_TRIP_A", "C_DISPLAY_TRIPA" -> busValue !in 0..99999
                "CAN_DATA_DISTANCE_TO_EMPTY", "CAN_DATA_AVERAGE_FUEL_A", "CAN_DATA_TRICOM_AVG_FUELB",
                "C_TRICOM_RANGE", "C_TRICOM_AVG_FUELA" -> busValue !in 0..2045
                "CAN_DATA_AVERAGE_FUEL", "CAN_DATA_PRE_AVERAGE_FUEL" ->
                    out["CAN_DATA_FUEL_COMP"] != "0" || busValue !in 0..2045
                "CAN_DATA_AVERAGE_FUEL_UNIT" -> out["CAN_DATA_FUEL_COMP"] != "0"
                "C_METER_ECO_AVG_FUEL_CURRENT", "C_METER_ECO_AVG_FUEL_1" ->
                    out["C_FUELCOMP_STATUS"] != "0" || busValue !in 0..2045
                "C_TRICOM4_UNIT" -> out["C_FUELCOMP_STATUS"] != "0" || busValue !in 0..3
                "C_TRICOM1_UNIT", "C_TRICOM2_UNIT" -> busValue !in 0..3
                "C_TRICOM_INST_FUEL_TARGET_SEG" -> busValue !in 0..63
                "C_TRICOM_INST_FUEL_MAX_VALUE" -> busValue !in 0..15 || out["C_TRICOM1_UNIT"]?.toIntOrNull()?.let { it in 0..3 } != true
                "C_METER_ECO_TRIPA_OVERFLOW" -> busValue !in 0..15
                "C_DISPLAY_UNIT", "C_TRICOM_RANGE_UNIT" -> busValue !in 0..1
                "CAN_DATA_INCARTEMP" -> busValue !in 0..115
                else -> false
            }
            val absent = raw == null || invalidBus || invalidGroup || disconnectedData || invalidClimate || invalidTrip ||
                unavailableClimate ||
                invalidEco || invalidFuelCell || (climateSwitch && raw != "1") ||
                (dabLevel && raw == "255") ||
                (avgFuel && (!averageContext || raw.toIntOrNull()?.let { it !in 0..2045 } != false)) ||
                key == rangeKey && (raw.toInt() !in 0..2045 || rangeUnit == null) ||
                raw == "-1" && when (id) {
                    "vehicle.mitsubishi.103" -> true
                    "vehicle.eco.17", "vehicle.eco.18", "vehicle.eco.20" -> key != "ConnectionStatus"
                    else -> false
                }
            val status = when {
                invalidClimateSwitch || invalidPulse || invalidVoltage -> DataState.INVALID
                absent -> DataState.UNAVAILABLE
                else -> state
            }
            val note = when {
                invalidPulse -> "$detail · 脉冲计数超出无符号 32 位范围"
                invalidVoltage -> "$detail · 电压原码超出无符号 16 位范围"
                igVoltage && !absent -> "$detail · IG 电压原码，单位未知，广播不含请求编号"
                batteryVoltage && !absent -> "$detail · 脉冲同帧电池电压原码，单位未知，与单次 IG 请求独立"
                climateSwitch && raw == "0" -> "$detail · 原码 0：关闭或未取得有效状态，无法区分"
                invalidClimateSwitch -> "$detail · 超出原厂 0/1 范围，原始返回 $raw"
                climateSwitch && raw == "1" -> "$detail · 服务设定判定为开启，非硬件实际运行状态"
                unavailableClimate && raw != null -> "$detail · 同包有效标志未置位，原始返回 $raw"
                absent && raw != null -> "$detail · 无有效样本，原始返回 $raw"
                fuelConsumption && raw != null -> "$detail · 原厂燃料消耗传参 ${raw.toInt() / 10.0}（未确认量纲）"
                busValue != null -> busConversion(key, busValue)?.let { "$detail · $it" } ?: detail
                key == rangeKey && raw != null && raw.toInt() > 1610 -> "$detail · 原厂续航表盘显示上限 1610 $rangeUnit"
                key == "driverSetDisplay" || key == "passengerSetDisplay" ->
                    "$detail · 按同帧空调配置和步进位换算，显示设定值，非车内实测温度"
                climate && (key == "acState.DrSettingTemperature" || key == "acState.AsSettingTemperature") ->
                    "$detail · 此回调不含步进位，设温显示值见 B-CAN 251231057"
                id == "vehicle.honda.9" && raw == "0" -> "$detail · 原厂缓存为熄屏模式，非硬件显示回读"
                id == "vehicle.honda.9" && raw == "1" -> "$detail · 非熄屏模式或初始化默认，不证明屏幕点亮"
                climate && key == "acState.fanDisplayLevel" -> "$detail · 原厂风量显示档 0–7，非风扇真实转速"
                climate && key == "acState.acDisplayEnabled" -> "$detail · 原厂空调按钮显示状态，非压缩机实际运行"

                climate && key == "acState.AcMode" && !absent -> "$detail · " + when (raw) {
                    "1", "6", "7" -> "原厂界面不高亮模式图标，不表示无模式"
                    "2" -> "原厂界面高亮内部模式图标 4"
                    "3" -> "原厂界面高亮内部模式图标 2"
                    "4" -> "原厂界面高亮内部模式图标 3"
                    "5" -> "原厂界面高亮内部模式图标 1"
                    else -> "此原码没有已确认的原厂界面分支"
                } + "，不代表实际气流方向"
                climate && key == "acState.FanAirVolume" && raw == "15" -> "$detail · 原厂默认风量图标，不表示风量为零"
                ecoRating -> "$detail · 原厂节能评分显示档 0–10，非百分比或燃料消耗量"
                tripNote != null -> "$detail · $tripNote"
                fuelCellRange -> "$detail · 燃料电池续航原码；本回包无单位"
                hydrogenGauge -> "$detail · 仪表余氢分格原码，非百分比、质量或压力"
                id == "vehicle.eco.20" && key == "HighBattSocRemain" -> "$detail · 仪表电量格原码，非百分比"
                avgFuel && raw != null -> averageDisplay(raw.toInt(), "AverageFuelEfficiencyUnit")?.let { "$detail · $it" } ?: detail
                dabStrength -> "$detail · 原厂调谐器强度尺度，不绑定当前服务"
                dabLevel || dabLevelCompatibility -> "$detail · 原厂接收等级原值，未注明单位"
                else -> detail
            }
            val displayKey = when {
                cpuLabel != null -> "CPU 原帧 · $cpuLabel 原码"
                key == "driverSetDisplay" -> "驾驶席设温显示值"
                key == "passengerSetDisplay" -> "副驾驶席设温显示值"
                climate && key == "acState.fanDisplayLevel" -> "空调风量显示档"
                climate && key == "acState.acDisplayEnabled" -> "空调开关显示状态"
                climate && key == "acState.FanAirVolume" -> "风量原码（非档位）"
                climate && key == "acState.AcStatus" -> "空调按钮原码"
                climate && key == "acState.AcMode" -> "模式图标原码"
                climate && key == "acState.DrSettingTemperature" -> "驾驶席设定温度原码"
                climate && key == "acState.AsSettingTemperature" -> "副驾驶席设定温度原码"
                ecoRating -> "节能评分显示档"
                dabStrength -> "DAB 调谐器强度"
                dabLevelCompatibility -> "DAB 接收等级原值"
                else -> key
            }
            Reading(if (key.isEmpty()) id else "$id.$key", if (key.isEmpty()) label else "$label · $displayKey",
                group,if (absent || invalidPulse || invalidVoltage) null else raw,unit,status,source,observed,note,valueType=types[key])
        }
    }
}
