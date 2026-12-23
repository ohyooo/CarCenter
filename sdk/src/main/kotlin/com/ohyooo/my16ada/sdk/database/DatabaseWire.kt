
package com.ohyooo.my16ada.sdk.database

import android.os.Parcel
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.Reading


internal class DatabaseWire(private val data: Parcel, private val plan: DbPlan, private val q: DbQuery,
    private val args: IntArray, private val reveal: Boolean, showAudioDetails: Boolean = false) {
    private val music = plan.key == "Av" && q.type == "AudioContentsData"
    private val showTrack = music && showAudioDetails && q.tx == 6 && q.selector == "TRACK" && args.size == 1
    private val output = ArrayList<Reading>()
    private val phones = linkedSetOf<Int>()
    private val devices = linkedMapOf<Int,String>()
    private val source = plan.descriptor+" #"+q.tx+" "+q.name
    private val observation = System.currentTimeMillis()
    private val base = q.prefix(plan)
    private val prefix = when (q.selector) {
        "TRACK","GUIDE","ML","PHONE_DIAG","PHONE_APP" -> base+"."+args.single()
        else -> base
    }
    private val fields get() = q.fields
    private fun available(n: Int) { require(n >= 0 && n <= data.dataAvail()) }
    private fun int(): Int { available(4); return data.readInt() }
    private fun long(): Long { available(8); return data.readLong() }
    private fun double(): Double { available(8); return data.readDouble() }


    @IgnorableReturnValue
    private fun string(skip: Boolean = false): String? {
        val start = data.dataPosition()
        val n = int()
        if (n == -1) return null
        require(n in 0..262144)
        val bytes = ((n+1)*2+3) and -4
        available(bytes)
        val end = data.dataPosition()+bytes
        if (skip) { data.setDataPosition(end); return null }
        data.setDataPosition(start)
        val value = data.readString()
        require(value != null && value.length == n && data.dataPosition() == end)
        return value
    }
    private fun array(kind: String, bluetooth: Boolean = false): String? {
        val start = data.dataPosition()
        val n = int()
        if (n == -1) return null
        if (kind == "ByteArray") {
            require(n in 0..524288)
            available((n+3) and -4)
            data.setDataPosition(start)
            val bytes = data.createByteArray()
            require(bytes != null && bytes.size == n)
            val hex = "0123456789abcdef"
            val out = StringBuilder(n*2)
            for (b in bytes) {
                val v = b.toInt() and 255
                out.append(hex[v ushr 4]).append(hex[v and 15])
            }
            return out.toString()
        }
        require(n in 0..16384)
        available(n * (if (kind == "DoubleArray") 8 else 4))
        return (0 until n).joinToString(prefix="[",postfix="]") {
            when (kind) {
                "IntArray" -> int().toString()
                "DoubleArray" -> double().toString()
                "StringArray" -> string()?.let { s ->
                    if (bluetooth) {
                        val key = s.replace(":","")
                        if (key.length == 12 && key.all { ch -> ch in "0123456789abcdefABCDEF" } &&
                            key != "000000000000" && !key.equals("FFFFFFFFFFFF",true)) devices[it] = key
                    }
                    "\""+s.replace("\\","\\\\").replace("\"","\\\"")+"\"" } ?: "null"
                else -> error("Unsupported database array")
            }
        }
    }
    private fun primitive(kind: String) = when(kind) {
        "Int" -> int().toString()
        "Long" -> long().toString()
        "Double" -> double().toString()
        "String" -> string()
        else -> array(kind)
    }
    private fun add(id: String, label: String, value: String?, type: String,
                    note: String = "", masked: Boolean = false, failed: Boolean = false) {
        require(output.size < 16384)
        val hidden = masked && !reveal && !value.isNullOrEmpty()
        output += Reading(id, label, plan.group, if (hidden) "••••" else value,
            state = when {
                failed -> DataState.ERROR
                value == null -> DataState.UNAVAILABLE
                else -> DataState.CACHED
            }, source = source, observedAtMillis = observation,
            detail = when {
                !hidden -> note
                note.isEmpty() -> "本地设备标识已遮罩"
                else -> "$note · 本地设备标识已遮罩"
            }, valueType = type)
    }
    private fun scalar() {
        val result = if (q.type == "I") int().toLong() else long()
        val error = q.name != "getErrorCode" && result < 0
        val note = when {
            q.name == "getErrorCode" -> "服务最近错误码，其他客户端可覆盖"
            error -> "服务返回错误码"
            q.name == "getRebootInfo" -> "固定位置的重启信息代码"
            else -> "持久化记录或计数，可能是服务默认值"
        }
        add(prefix, q.name, result.toString(), if (q.type == "I") "Int" else "Long", note, failed = error)
    }


    private fun musicRecord(index: Int, row: String) {
        val label = if (q.selector == "TRACK") "指定音轨 " + args.single() + " · " else "音轨列表 [$index] "
        fun caption(name: String) = label + when (name) {
            "mId" -> "ID"
            "mType" -> "类型"
            "mTrackNo" -> "曲号"
            "mFilePath" -> "路径"
            "mTitle" -> "标题"
            "mDetail" -> "详情"
            else -> name
        }
        var verified = false
        for ([name, kind] in fields) {
            if (kind == "Int") {
                val number = int()
                if (name == "mTrackNo" && q.selector == "TRACK") {
                    require(number == args.single())
                    verified = true
                }
                val note = if (verified && !showTrack && name == "mTrackNo")
                    "本次未选择显示音轨路径、标题和详情" else ""
                add("$row.$name", caption(name), number.toString(), kind, note)
                continue
            }
            require(kind == "String")
            if (!showTrack || !verified || (name != "mFilePath" && name != "mTitle" && name != "mDetail")) {
                string(skip = true)
                continue
            }


            val pos = data.dataPosition()
            val oversized = int() > 2048
            data.setDataPosition(pos)
            add("$row.$name", caption(name), string(skip = oversized), kind,
                if (oversized) "超过 2048 个字符，仅跳过此字段" else "")
        }
    }
    private fun record(index: Int) {
        val marker = int()
        require(marker == 0 || marker == 1)
        val field = if (q.selector == "FIELDS") plan.fields.getValue(args[index]) else null
        val row = if (field != null) "$prefix.${field.code}" else "$prefix.row.$index"
        if (marker == 0) {
            add(row, field?.label ?: q.name, null, q.type, "服务返回空记录")
            return
        }
        if (music) return musicRecord(index, row)
        if (field != null) {
            val fields = q.fields
            require(fields.first().first == "mDataType" && fields.first().second == "Int")
            require(int() == field.code)
            for (i in 1 until fields.size) {
                val [name, kind] = fields[i]
                val value = if (plan.key == "Emergency" && field.code == 17 && name == field.name) {
                    require(kind == "StringArray")
                    array(kind,bluetooth=true)
                } else primitive(kind)
                if (name != field.name) continue
                val note = when {
                    plan.key == "Camera" && q.tx == 2 && field.code == 1 -> when (value) {
                        "0" -> "原厂按广角加载，NOR 读取失败也会返回 0"
                        "1" -> "原厂按普通视角加载"
                        "2" -> "原厂按广角加载，广角和俯视均可回写为 2"
                        "3" -> "原厂按俯视加载"
                        else -> "视角码未知，原厂默认按广角加载"
                    } + "，当前视角未知"
                    kind == "ByteArray" -> "服务保存值或初始值 · 十六进制"
                    else -> "服务保存值或初始值"
                }
                add(row, field.label, value, kind, "DataType=${field.code} · $note", field.privateId)
            }
            return
        }
        for ([name,kind] in fields) {


            if (name == "mHdcpAuthenticationInfo") {
                require(kind == "Long")
                available(8)
                data.setDataPosition(data.dataPosition()+8)
                continue
            }
            if (kind == "String" && name in listOf("mMailAccount","mUri","mIntent","mParamInfo")) {
                string(skip = true)
                continue
            }
            val value = primitive(kind)
            if (plan.key == "PhoneCoordination" && q.tx == 21 && name == "mSerialNum" &&
                value != null && value.length in 1..128 && value.all { it in '!'..'~' }) devices[index] = value
            if (plan.key == "PhoneCoordination" && (q.tx == 7 || q.tx == 13) && name == "mSmartphoneNumber")
                value?.toIntOrNull()?.takeIf { it != 0 }?.let { phones.add(it) }
            if (q.selector == "GUIDE" && name == "mIndex") require(value?.toIntOrNull() == args.single())
            if (name == "mSmartphoneNumber" && q.selector in listOf("ML","PHONE_DIAG","PHONE_APP"))
                require(value?.toIntOrNull() == args.single())
            val hide = name.startsWith("mSerial") || name in listOf("mMacAddress","mBluetoothId",
                "mBluetoothAddress","mUniqueDeviceName","mDeviceName","mBluetoothPairingName","mName")
            add("$row.$name", "${q.type} [$index] ${name.removePrefix("m")}", value, kind,
                if (kind == "ByteArray") "十六进制" else "", hide)
        }
    }
    fun decode(seen: DbSources): List<Reading> {
        if (q.shape == "VALUE") scalar()
        else if (q.shape == "OBJECT") record(0)
        else {
            val count = int()
            require(count in -1..4096)
            if (q.selector == "FIELDS" && count >= 0) require(count == args.size)
            if (q.selector == "GUIDE") require(count <= 1)
            if (q.selector == "LOG" && args.single() > 0) require(count <= args.single())
            if (q.selector == "FIELDS" && count == -1) {
                for (code in args) add("$prefix.$code",plan.fields.getValue(code).label,null,q.type,"服务未返回记录数组")
            } else if (q.selector != "FIELDS") {
                val note = when {
                    count < 0 -> "服务返回 null"
                    music -> "列表按原顺序显示 ID、类型和曲号；SDK 只向已明确开启音轨详情的指定曲号提供文字"
                    q.selector == "LOG" && count > 0 && count == args.single() -> "已达读取上限，原表可能有更多记录"
                    else -> "服务返回的数组长度，记录按原排列顺序展示"
                }
                add("$prefix.count", "${q.name} 记录数", count.takeIf { it >= 0 }?.toString(),"Int",note)
            }
            if (count > 0) {
                available(count*4)
                repeat(count) { record(it) }
            }
        }
        require(data.dataAvail() == 0)

        if (devices.isNotEmpty()) {
            require(devices.size <= 128)
            (if (plan.key == "Emergency") seen.bluetooth else seen.serials).putAll(devices)
        }
        if (phones.isNotEmpty()) {
            require(phones.size <= 128)
            (if (q.tx == 7) seen.diag else seen.app).addAll(phones)
        }
        return output
    }
}
