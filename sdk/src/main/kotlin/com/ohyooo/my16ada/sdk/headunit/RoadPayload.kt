
package com.ohyooo.my16ada.sdk.headunit


internal interface RoadInput {
    @IgnorableReturnValue
    fun int(): Int
    fun long(): Long
    fun double(): Double
    @IgnorableReturnValue
    fun text(keep: Boolean = true): String?
    fun bytes(): ByteArray?
}

internal data class RoadField(val name: String, val kind: String, val child: String = "")

internal class RoadPayload(private val input: RoadInput, private val locationDetails: Boolean) {
    private val result = LinkedHashMap<String, Any?>()
    private fun put(key: String, value: Any?) {
        require(result.size < 8192) { "Road payload field limit" }
        require(!result.containsKey(key)) { "Duplicate Road field" }
        result[key] = value
    }
    private fun present(): Boolean = when (input.int()) {
        0 -> false
        1 -> true
        else -> throw IllegalArgumentException("Invalid Road presence/boolean")
    }
    private fun length(): Int = input.int().also { require(it in -1..1024) { "Road array limit" } }
    private fun qualified(prefix: String, field: String) = if (prefix.isEmpty()) field else "$prefix.$field"
    private fun objectValue(type: String, prefix: String, depth: Int = 0, named: Boolean = false) {
        val hasObject = if (named) {
            val remoteName = input.text()
            if (remoteName == null) false else {
                require(remoteName == "com.mitsubishielectric.ada.appservice.roadtovehicle.data.$type") {
                    "Unexpected Road nested class"
                }
                true
            }
        } else present()
        if (hasObject) record(type, prefix, depth) else put(qualified(prefix, "present"), false)
    }
    private fun objects(type: String, prefix: String, depth: Int = 0) {
        val count = length()
        put(qualified(prefix, "count"), count.takeIf { it >= 0 })
        repeat(count.coerceAtLeast(0)) { index -> objectValue(type, qualified(prefix, index.toString()), depth + 1) }
    }
    private fun record(type: String, prefix: String, depth: Int) {
        require(depth <= 8) { "Road nesting limit" }
        val fields = requireNotNull(roadSchemas[type]) { "Unlisted Road schema" }
        for (field in fields) {
            val key = qualified(prefix, field.name)
            when (field.kind) {
                "int" -> put(key, input.int())
                "long" -> put(key, input.long())
                "double" -> put(key, input.double())
                "boolean" -> put(key, present())
                "string" -> {
                    val position = type == "DsssHistoryInfo" && field.name in setOf("mReceiptPosition", "mAttentionPosition", "mServiceOutPosition")
                    val keep = !position || locationDetails
                    val text = input.text(keep)
                    if (keep) put(key, text)
                }
                "object" -> objectValue(field.child, key, depth + 1, named = true)
                "array" -> objects(field.child, key, depth)
                "ints" -> {
                    val count = length()
                    put(qualified(key, "count"), count.takeIf { it >= 0 })
                    repeat(count.coerceAtLeast(0)) { put(qualified(key, it.toString()), input.int()) }
                }
                else -> throw IllegalArgumentException("Unlisted Road field kind")
            }
        }
    }
    fun decode(method: String): Map<String, Any?> {
        when (method) {
            "getEtcStatus", "getEtcCardInsertState", "getEtcConnectionDiagInfo", "getEtcGuidanceSetting",
            "getEtcConnectionState", "getBeaconConnectionState", "onEtcGuidanceInfoEvent", "onEtcStatusEvent",
            "onEtcCheckResult", "onEtcReceiverConnectStateChange",
            "onBeaconReceiverConnectStateChange", "onBeaconCheckResult" -> put("value", input.int())
            "onBeaconConnectionDiagInfo" -> {
                val diag = input.int()
                put("value", diag)
                BeaconPayload.diagnostic(diag, ::put)
            }
            "getEtcPeriodInfo", "onEtcPeriodInfo" -> put("value", input.long())
            "onDsssParametersSetComplete" -> put("value", present())
            "getEtcHistoryList" -> objects("EtcHistoryInfo", "history")
            "getEtcErrorList" -> objects("EtcErrorInfo", "errorHistory")
            "getDsssHistoryInfo" -> {
                objects("DsssHistoryInfo", "history")
                put("locationFieldsIncluded", locationDetails)
            }
            "getEtcUserInfo" -> objectValue("EtcUserInfo", "unit")
            "getDsssSettingMenuInfo" -> objectValue("DsssSettingMenuInfo", "setting")
            "getDsssParameters" -> objectValue("DsssParametersInfo", "parameter")
            "getBeaconReceiptTimeInfo" -> objectValue("BeaconReceiptTimeInfo", "receipt")
            "onEtcUsageCharge" -> objectValue("EtcChargeInfo", "charge")
            "onBeaconCollisionPreventionInfoEvent" -> objectValue("BeaconCollisionPreventionInfo", "beacon")
            "onBeaconSignalOversightPreventionInfoEvent" -> objectValue("BeaconSignalOversightPreventionInfo", "beacon")
            "onBeaconStopOversightPreventionInfoEvent" -> objectValue("BeaconStopOversightPreventionInfo", "beacon")
            "onBeaconCrossingCollisionPreventionInfoEvent" -> objectValue("BeaconCrossingCollisionPreventionInfo", "beacon")
            "onDataUpdated" -> {
                put("type", input.int())
                val bytes = input.bytes()
                val size = input.int()


                require(bytes != null && size == bytes.size) { "IBCN length differs from sender array" }
                put("declaredSize", size)
                put("arraySize", bytes.size)
                BeaconPayload.decode(bytes, ::put)

                if (!locationDetails && bytes.isNotEmpty()) put("rawMasked", true)
                if (locationDetails && bytes.isNotEmpty()) {
                    var index = 0
                    while (index < bytes.size) {
                        val end = minOf(index + 512, bytes.size)
                        val hex = StringBuilder((end - index) * 2)
                        for (i in index until end) {
                            val value = bytes[i].toInt() and 255
                            hex.append("0123456789abcdef"[value ushr 4]).append("0123456789abcdef"[value and 15])
                        }
                        put("rawHex.$index", hex.toString())
                        index = end
                    }
                }
            }
            else -> throw IllegalArgumentException("Unlisted Road method")
        }
        return result
    }
}


internal object BeaconPayload {

    fun diagnostic(diag: Int, put: (String, Any?) -> Unit) {
        require(diag in 0..255)
        for (bit in 0..7) put("diagBit.$bit", diag ushr bit and 1)
        put("diagFailureMask", diag and 0x1f)
        put("diagFailureCondition", (diag and 0x1f) != 0)
        put("diagRule", "连接诊断期间低 5 位任一置位符合 DSSS 历史判定码 2（系统停止）的记录条件，不能确认写入结果或当前状态")
    }


    fun cpuFragment(totalSize: Int, sendBlock: Int, totalBlock: Int, data: ByteArray,
                    put: (String, Any?) -> Unit) {
        val standalone = totalBlock in 0..1 && sendBlock == totalBlock && totalSize == data.size &&
            data.size in 2..65535
        put("standaloneBlock", standalone)
        if (!standalone) return
        val index = data[0].toInt() and 127
        val last = data[0].toInt() and 128 != 0
        put("messagePart", index)
        put("messageEnd", last)
        if (index != 1) return
        val type = data[1].toInt() and 255
        put("firstMessageType", type)
        if (!last) return
        when (type) {
            17 -> {

                val model = "JLT50J"
                if (data.size < 5 + model.length) return
                val match = model.indices.all { data[5 + it].toInt() == model[it].code }
                put("receiverTypeCandidate", if (match) 0 else 1)
                put("payloadSemantics", "按本帧推算后续转发的接收器类型，原服务初值也是 0，不能确认服务已采用该帧")
            }
            81 -> {
                put("messageType", type)
                put("forwardingBytesPresent", data.size >= 4)
                put("payloadSemantics", "原服务只取类型和随后两字节，末字节由服务补零，CPU 原帧不能确认转发结果")
            }
            80, 82, 83, 129 -> decode(data.copyOfRange(1, data.size), put)
        }
    }



    fun decode(data: ByteArray, put: (String, Any?) -> Unit) {
        require(data.isNotEmpty()) { "IBCN forwarded frame has no message type" }
        require(data.size <= 65536) { "IBCN payload limit" }
        fun u(at: Int) = data[at].toInt() and 255
        val message = u(0)
        put("messageType", message)
        when (message) {
            81 -> {
                put("fixedFrameValid", data.size == 4 && u(3) == 0)
                put("payloadSemantics", "原服务启动 5 秒接收计时并清理标记的预警缓存，固定转发 4 字节，最后一字节置零。中间两字节含义未确认")
            }
            129 -> {
                put("payloadSemantics", "原服务仅在连接诊断标志有效时转发，单独的 CPU 原帧不能确认转发结果")
                put("diagBytePresent", data.size > 4)
                if (data.size > 4) {
                    val diag = u(4)
                    put("diagInfo", diag)
                    diagnostic(diag, put)
                }
            }
            80 -> {
                put("payloadSemantics", "mType 为 2 时按原道路协同服务的分段头解析。时间和内部编号保留原码")
                if (data.size <= 4) return
                val kind = u(4)
                put("mType", kind)
                if (kind != 2) return


                var at = 6
                var count = 0
                val safetyParts = mutableMapOf<Int, IntRange>()
                val records = mutableListOf<IntRange>()
                var lastSegment = false
                var framing = "MISSING_END"
                var payloadBytes = 0
                var info24Count = 0
                var info30OfferTime: Int? = null
                var info32Count = 0
                var duplicateId = false
                var endId = 0
                while (at + 5 <= data.size) {
                    val prefix = "segment.$count."
                    val info = u(at) and 63
                    val over = u(at+3) ushr 7
                    val id = u(at+3) and 127
                    val size = u(at+4)
                    val start = at+5
                    val full = size in 1..123 && start+size <= data.size
                    put(prefix+"infoType", info)
                    put(prefix+"offerTime", u(at+1))
                    put(prefix+"overFlag", over)
                    put(prefix+"overFlagId", id)
                    put(prefix+"dataSize", size)
                    put(prefix+"dataOffset", start)
                    put(prefix+"complete", full)
                    count++
                    if (!full) {
                        framing = if (size !in 1..123) "INVALID_SIZE" else "SHORT_PAYLOAD"
                        break
                    }
                    payloadBytes += size
                    when (info) {
                        24 -> info24Count++
                        30 -> info30OfferTime = u(at+1)
                        32 -> {
                            info32Count++
                            if (safetyParts.put(id, start until start+size) != null) duplicateId = true
                            if (over == 1) endId = id
                        }
                        55 -> records.add(start until start+size)
                    }
                    if (over == 1) {
                        lastSegment = true
                        framing = "END_SEEN"
                        break
                    }
                    at += 128
                }
                if (framing == "MISSING_END" && (count == 0 || at < data.size)) framing = "SHORT_HEADER"
                put("segmentCount", count)
                put("segmentsComplete", lastSegment)
                put("segmentFraming", framing)
                put("segmentPayloadBytes", payloadBytes)
                put("info24Count", info24Count)
                if (info30OfferTime != null) put("info30OfferTime", info30OfferTime)
                put("info32Count", info32Count)
                put("info55Count", records.size)
                if (records.isNotEmpty()) {

                    BeaconRecords(4096 - 40 - 7 * count, put).decode(data, records)
                }
                if (info32Count > 0) {


                    val state = when {
                        duplicateId -> "DUPLICATE_ID"
                        0 in safetyParts -> "ZERO_ID"
                        endId == 0 -> "MISSING_END"
                        safetyParts.keys.any { it > endId } -> "OUT_OF_RANGE"
                        safetyParts.size != endId -> "MISSING_ID"
                        else -> {

                            val first = safetyParts.getValue(1)
                            val second = if (first.last > first.first) first.first+1 else safetyParts[2]?.first
                            if (second == null) "SHORT_PAYLOAD" else {
                                put("safetyOperationSupportInformation", u(second) ushr 6)
                                "FRAMED"
                            }
                        }
                    }
                    put("info32Framing", state)
                }
            }
            82, 83 -> {
                put("bodySize", data.size - 1)

                put("payloadSemantics", if (message == 83)
                    "原服务启动 5 秒接收计时并清理标记的预警缓存，正文按原样转发，内部字段未确认"
                else "原服务直接转发正文，不启动该接收计时，内部字段未确认")
            }
            else -> put("payloadSemantics", "此类型不在已复核的原服务分发分支内，未对未知正文作语义解释")
        }
    }
}
