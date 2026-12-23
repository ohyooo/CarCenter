
package com.ohyooo.my16ada.sdk.headunit

import com.ohyooo.my16ada.sdk.ReadTrace
import android.os.Parcel
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.audio.BluetoothListCounts
import com.ohyooo.my16ada.sdk.vehicle.TunerDecoder
import com.ohyooo.my16ada.sdk.vehicle.VehicleDecoder


internal const val ANDROID_BUNDLE_MAGIC = 0x4c444e42
private const val CAMERA_ERROR_NO_CONFIRMED_STATUS = -1


internal fun Parcel.need(bytes: Int) {
    require(bytes >= 0 && dataAvail() >= bytes) { "Truncated Parcel" }
}
@IgnorableReturnValue
internal fun Parcel.number(): Int { need(4); return readInt() }
private fun Parcel.real(): Float { need(4); return readFloat() }
private fun Parcel.longValue(): Long { need(8); return readLong() }
private fun Parcel.doubleValue(): Double { need(8); return readDouble() }
private fun Parcel.skip(bytes: Int) { need(bytes); setDataPosition(dataPosition()+bytes) }
@IgnorableReturnValue
internal fun Parcel.bool(): Boolean = when (number()) {
    0 -> false
    1 -> true
    else -> throw IllegalArgumentException("Unexpected boolean")
}
@IgnorableReturnValue
internal fun Parcel.string16(keep: Boolean = true): String? =
    boundedString16(keep)?.filter { it >= ' ' }


private fun Parcel.hiddenString16(): String? = boundedString16(false, "已遮罩")

@IgnorableReturnValue
private fun Parcel.boundedString16(keep: Boolean, redaction: String? = null): String? {
    val n = number()
    if (n == -1) return null
    require(n in 0..16384)
    val size = (2*n+5) and -4
    need(size)
    if (!keep) { skip(size); return redaction?.takeIf { n > 0 } }
    setDataPosition(dataPosition()-4)
    val s = requireNotNull(readString())
    require(s.length == n)
    return s
}
private fun Parcel.length(): Int = number().also { require(it in -1..128) }
private fun Parcel.vector(booleans: Boolean, n: Int = length()): String? {
    if (n == -1) return null
    return buildString {
        repeat(n) { i ->
            if (i != 0) append(',')
            if (booleans) append(this@vector.bool()) else append(this@vector.number())
        }
    }
}

private const val mediaPackage = "com.mitsubishielectric.ada.appservice.avapservice.data."
private val stationFields = arrayOf("tp", "hd", "frequency", "pch", "pty", "picode")
private val stationSubchannels = Array(7) { "hdptysps" + (it + 1) }


internal fun Parcel.readStation(reportPresence: Boolean, emit: (String, Any?) -> Unit) {
    require(boundedString16(true) == mediaPackage + "StationList")
    fun text() = if (reportPresence) hiddenString16() else string16(false)
    for (key in stationFields) emit(key, number())
    emit("psname", text())
    emit("hdpsstatus", number())
    emit("hdptymps", number())
    for (key in stationSubchannels) emit(key, number())
    emit("hdShortNameCharCode", number())
    emit("hdShortName", text())
}


internal class VendorPayload(private val id: String, private val label: String, private val group: String,
                             private val source: String, private val cached: Boolean = false,
                             private val showLocationDetails: Boolean = false, private val showMediaText: Boolean = false) {
    private val rows = ArrayList<Reading>()
    private fun value(key: String, title: String, v: Any?, unit: String? = null, detail: String = "",
                      invalid: Boolean = false, cachedValue: Boolean = false) {
        val fromCache = cached || cachedValue
        val missing = v == null || (v is String && v.isBlank())
        val bad = invalid || (v is Float && !v.isFinite()) || (v is Double && !v.isFinite())
        val state = when {
            bad -> DataState.INVALID
            missing -> DataState.UNAVAILABLE
            fromCache -> DataState.CACHED
            else -> DataState.OK
        }
        val text = when {
            bad -> "无效原值 $v"
            missing -> "服务未提供该字段"
            fromCache -> "原厂服务缓存，采样时间与有效性未保证"
            unit == null && v is Number -> "保留原厂数值，未换算"
            else -> ""
        }
        rows += Reading(if (key.isEmpty()) id else "$id.$key", if (title.isEmpty()) label else "$label · $title",
            group, if (missing || bad) null else v.toString(),unit,state,source,
            detail=listOf(text,detail).filter { it.isNotEmpty() }.joinToString("，"),valueType=v?.javaClass?.simpleName)
    }
    private fun unitValue(key: String, title: String, v: Any?, detail: String) =
        value(key, title, v, detail = detail)

    fun failure(state: DataState, note: String) = Reading(id,label,group,null,state=state,source=source,detail=note)

    fun query(p: Parcel, q: Query, arg: Int?): List<Reading> {
        when (q.format) {
            Format.EXTRA -> extra(p,q.method)
            Format.DEVICES, Format.ERROR_LIST, Format.BT_DEVICES, Format.MODELS, Format.AA_DEVICES -> typed(p,q.format.name)
            Format.MAIL_STATE -> value("","",p.number(),detail="按原厂支持状态映射的 SMS 或默认值，非邮件正文")
            Format.PRIVATE_COUNT,Format.TAG_COUNT -> {
                val count=p.number()
                require(count in -1..16384 && if (count<=0) p.dataAvail()==0 else p.dataAvail()>=count*4)
                p.skip(p.dataAvail())
                value("","",count.takeIf { it>=0 },detail="只读数组长度，跳过全部个人记录")
            }
            Format.PHONE_PRESENT -> {
                val n=p.number()
                require(n in -1..16384)
                if (n>=0) p.skip((n*2+5) and -4)
                value("","",n>0,detail="仅报告是否有号码，跳过原文")
            }
            Format.HFT_COUNT -> {
                val n=p.length()
                repeat(n.coerceAtLeast(0)) { p.string16(false) }
                value("","",n.takeIf { it>=0 })
            }
            Format.GRAMMAR_PATH -> value("","",p.string16()?.substringBeforeLast('/'),detail="仅语法目录，跳过文件名")
            Format.ALPHABET -> strings(p,"alphabet","索引")
            Format.STATIONS -> typed(p,q.format.name,requireNotNull(arg))
            Format.CALL_LIST,Format.MAIL_ACCOUNTS,Format.FOLDERS -> typed(p,q.format.name)
            Format.REMOTE -> if (p.bool()) bondedDevice(p) { k,v -> value(k,k,v) }
                else return listOf(failure(DataState.UNAVAILABLE,"服务未提供配对设备"))
            Format.APP_POLICY -> when (q.code) {
                1 -> value("","",p.string16())
                6 -> strings(p,"packages","包名")
                else -> {
                    val n=p.number()
                    value("","",n,invalid=n<0,detail="-1 未初始化或无数据，-2 未匹配")
                }
            }
            Format.CAM_DATA -> {
                val fields = cameraReply(p, q.code)
                if (q.code == 140) {
                    require(fields["status"] == CAMERA_ERROR_NO_CONFIRMED_STATUS)
                    for (key in fields.keys) value(key, key, null, detail = "原厂诊断回包未确认当前摄像故障状态")
                } else for ([k, v] in fields) {
                    value(k, k, v, detail = cameraDetail(q.code, k, v),
                        invalid = (k == "status" || k == "setting") && v is Int && v < 0)
                }
            }
            Format.WORD_MAP,Format.ACTIVITY -> {
                val endpoint = "hu.avspeech.${q.code}"
                val privateText = if (q.format == Format.WORD_MAP && (id == endpoint || id.startsWith("$endpoint."))) {
                    when {
                        q.code == 5 && q.method == "getSlotContext" ||
                        q.code == 6 && q.method == "getSxmSlotContext" ||
                        q.code == 23 && q.method == "getStationSlotContext" -> "path"
                        q.code == 12 && q.method == "getSpeechExample" ||
                        q.code == 19 && q.method == "getSxmSpeechExample" -> "example"
                        else -> null
                    }
                } else null
                val n=p.length()
                value("count","条目数",n.takeIf { it>=0 })
                repeat(n.coerceAtLeast(0)) { i ->
                    val key=if (q.format==Format.ACTIVITY) {
                        require(p.number()==0)
                        requireNotNull(p.string16()).also { require(it in listOf("className","packageName","ClassName","PackageName")) }
                    } else {
                        require(p.number()==1)
                        p.number().toString()
                    }
                    val tag=p.number()
                    require(tag==-1 || tag==0)
                    if (privateText != null) {
                        val title = if (privateText == "path") "上下文路径非空" else "词条例子非空"
                        value("${privateText}Present.$i", "$title $i", tag==0 && p.hiddenString16()!=null)
                    } else value(i.toString(),key,if (tag==0) p.string16() else null)
                }
            }
            Format.HARD_HISTORY,Format.ACC_HISTORY,Format.BUNDLES,Format.REPORTS,Format.APP_PHONES,Format.MIRROR_PHONES -> typed(p,q.format.name)
            Format.WIFI_DEVICES -> wifiDevices(p,
                id == "hu.wifi.16" && q.code == 16 && q.method == "getWifiSavedDeviceList")
            Format.SELECTED -> {
                require(p.length()==2)
                val keys=mutableSetOf("ListType","SelectedId")
                repeat(2) {
                    require(p.number()==0)
                    val key=requireNotNull(p.string16())
                    require(keys.remove(key) && p.number()==1)
                    value(key,key,p.number())
                }
            }
            Format.HFP -> {
                require(p.length()==2 && p.number()==1)
                value("state","连接状态",p.number())
                require(p.number()==0)
                value("address","设备地址",masked(p.string16()))
            }
            Format.WIFI -> wifi(p)
            Format.INTS,Format.BOOLS,Format.STRINGS -> {
                val n=p.length()
                value("size","数量",n.takeIf { it>=0 })
                val hidden = q.method == "getWallPaperUserDataList" ||
                    (!showLocationDetails && (q.method == "getPreferenceList" || q.method == "getDisplayNameList"))
                var present = 0
                repeat(n.coerceAtLeast(0)) { i ->
                    val v: Any?=when(q.format) {
                        Format.INTS -> p.number()
                        Format.BOOLS -> p.bool()
                        else -> if (hidden) p.hiddenString16() else p.string16()
                    }
                    if (v is String && v.isNotEmpty()) present++
                    value(i.toString(),"[$i]",v)
                }
                if (q.format == Format.STRINGS && n >= 0) value("presentCount","非空项数",present)
            }
            Format.INT, Format.TABLE, Format.BT_COUNT, Format.COLOR, Format.DICT, Format.LAST_INTENT, Format.RADIO_OPTION -> {
                val v = p.number()
                if (q.code == 23 && q.method == "isEnableContents" && arg != null && arg in q.args &&
                    id == "hu.external.23.$arg"
                ) {
                    require(p.dataAvail() == 0)
                    if (v == 0) return listOf(failure(DataState.UNAVAILABLE, "原码 0：正常不支持或原厂判定失败，无法区分"))
                    value("", "", v, invalid = v != 1, detail = "原厂软件支持判定，不代表内容正在显示")
                    return rows
                }
                if (id == "hu.display.19" && q.code == 19 && q.method == "getDisplayOffScreenStatus" && arg == null) {
                    require(p.dataAvail() == 0)
                    value("", "", v, cachedValue = true, invalid = v !in 0..1,
                        detail = "原厂服务保存的熄屏软件标志：1 为置位，0 为未置位（含进程初值）；不证明屏幕背光、供电或切换成功")
                    return rows
                }
                if (id == "hu.display.51" && q.code == 51 && q.method == "getInfoTopScreenStatus" && arg == null) {
                    require(p.dataAvail() == 0)

                    if (v == -1)
                        return listOf(failure(DataState.UNAVAILABLE, "原厂尚无记录的信息主屏页面项，或页面项已清空"))
                    value("", "", v, cachedValue = true,
                        detail = "原厂服务记录的页面项原码，不代表面板当前显示的画面")
                    return rows
                }
                if (id == "hu.acura.46" && q.code == 46 && q.method == "getCurrentTcuSignalStrength" && arg == null) {
                    require(p.dataAvail() == 0)
                    if (v == -1)
                        return listOf(failure(DataState.UNAVAILABLE, "原厂信号缓存尚无读数（原码 -1）"))
                    value("", "", v, cachedValue = true,
                        detail = "保存的上次 TCU 信号原码，不代表当前连接或信号强度")
                    return rows
                }
                val adjustTable = q.method == "getVolumeAdjustParameter" &&
                    (id == "hu.av.117" || id.startsWith("hu.av.117."))

                val defaultVolume = if (q.code == 188 && q.method == "getVolumeDefault" && id == "hu.av.188.$arg") {
                    when (arg) {
                        0, 7, 9, 11, 12, 13 -> 1
                        2, 3, 6 -> 12
                        5, 10, 18, 19 -> 6
                        else -> null
                    }
                } else null
                val displayTable = q.code == 106 &&
                    (id == "hu.av.106" || id.startsWith("hu.av.106."))
                val ampKind = q.code == 53 && q.method == "getExternalAmpKindStatus" && id == "hu.unit.53"
                val hftDisconnectFlow = q.method == "getBluetoothOperatingStatus" && id == "hu.hft.190" && arg == null
                val btCount = q.format == Format.BT_COUNT && BluetoothListCounts.isCountQuery(q.code) && id == "hu.av.${q.code}.$arg"
                val lastSourceIndex = q.code == 184 && q.method == "getLastSourceIndex" && id == "hu.av.184.$arg"
                val lastUsbType = q.code == 113 && q.method == "getLastUsbType" && id == "hu.av.113"
                val trickPlay = q.code == 66 && q.method == "getTrickPlay" && id == "hu.av.66"
                val sourceVolumeType = q.code == 165 && q.method == "getVolumeType" && arg != null && id == "hu.av.165.$arg"
                val lastPlaybackDevice = q.code == 142 && q.method == "getLastplayDeviceInfo" && id == "hu.av.142"
                val displayTempAlert = q.code == 8 && q.method == "getDisplayTempAlert" && id == "hu.alert.8"

                val note = when(q.method) {
                    "getCurrentPlayTime" -> if (q.code == 38 && id == "hu.av.38") {

                        if (v == -1) "当前音源未提供播放时间"
                        else "由当前音源对象报告，可能为起播偏移或上次采样；不确认是当前曲目或正在播放"
                    } else ""
                    "getLastRadioType" -> if (q.code == 52 && id == "hu.av.52")
                        "上次选择的波段，已记录不代表成功开始收音" else ""
                    "getLastScreenMode" -> if (q.code == 7 && id == "hu.av.7") {
                        if (v == 0) "上次屏幕模式原码或音源对象缺失时的回退，不代表当前画面"
                        else "上次屏幕模式缓存，不代表当前画面"
                    } else ""
                    "getLastUsbType" -> if (lastUsbType) {

                        when (v) {
                            -1 -> "未取得有效的上次 USB 类型"
                            9 -> "上次 USB 类型原码或初始默认值，不代表当前 USB 连接"
                            else -> "上次 USB 类型缓存，不是当前音源或连接状态"
                        }
                    } else ""
                    "getTrickPlay" -> if (trickPlay) {
                        val origin = "USB、外置光驱或 iPod 的播放模式缓存原码；不表示正在播放"
                        when (v) {
                            -1 -> "未取得适用音源的播放模式，原厂回退值 -1"
                            0 -> "$origin；USB 设置初值也为 0"
                            else -> origin
                        }
                    } else ""
                    "getVolumeType" -> if (sourceVolumeType) {

                        when (v) {
                            -1 -> "未取得该音源的音量类型，原厂回退值 -1"
                            0 -> "主音量类型原码；按所查音源分类，不表示当前音量或可调状态"
                            else -> "该音源的音量类型原码，不表示当前音量或可调状态"
                        }
                    } else ""
                    "getLastListMode" -> if (q.code == 203 && arg != null && id == "hu.av.203.$arg")
                        if (v == -1) "未取得该波段的列表设置"
                        else "该波段最近保存的列表模式，不代表当前显示页或已接收台数"
                        else ""
                    "getExternalAmpKindStatus" -> if (ampKind) {

                        if (v in 0..1) "原厂功放类型缓存，不代表已连接或正在输出"
                        else "未取得有效功放类型"
                    } else ""
                    "getLastplayDeviceInfo" -> if (lastPlaybackDevice) {
                        when {
                            v < 0 -> "未取得上次播放设备句柄，原值 $v"
                            v == 0 -> "原值 0 也可能是音源不适用或服务未就绪时的回退，不表示连接"
                            else -> "音源内部的临时逻辑或物理句柄，不确认设备仍连接"
                        }
                    } else ""
                    "getSurroundInfo" -> if (q.code == 144 && id == "hu.av.144") {
                        if (v == 0) "环绕缓存原码，0 也可能是组件未就绪，不确认关闭"
                        else "环绕缓存原码，不是多声道设置或实时输出"
                    } else ""
                    "getAudioListNum", "getAudioListNumPlusFilter" -> if (btCount) {
                        val origin = when (arg) {
                            0, 9 -> "蓝牙目录项缓存计数，0 和 9 同源，不保证来自当前设备"
                            41 -> "蓝牙上次路径变更回报的数值，不保证来自当前设备，也不能认定为目录深度"
                            else -> "蓝牙列表缓存原码"
                        }
                        if (v == 0) "$origin；零值也可能是缺少结果，不确认空列表"
                        else "$origin；不是当前曲目数"
                    } else ""
                    "getVolumeDefault" -> when {
                        defaultVolume == null -> ""
                        v != defaultVolume -> "与该音量类型的同版默认档不符，保留原码"
                        else -> "该音量类型的原厂默认档，不是在播音源或当前音量"
                    }
                    "getLastSource" -> if (id == "hu.av.5" && q.code == 5) {

                        when (v) {
                            0 -> "FM 原码或读设置失败回退，不能确认上次音源"
                            9 -> "未确定音源或无可用音源对象的回退，不能确认上次音源"
                            else -> "${sourceTypes[v] ?: "未映射音源码"}，上次音源报告，非当前播放"
                        }
                    } else sourceTypes[v] ?: "未映射音源码"
                    "getCurrentSource" -> if (id == "hu.av.76" && q.code == 76 && v == 255)
                        "音响关闭或未报告可用音源，不表示整机关机" else sourceTypes[v] ?: "未映射音源码"
                    "getInterruptSourceType" -> if (id == "hu.av.186" && q.code == 186) {

                        if (v == 255) "无当前插播项或服务未就绪，不能单凭此值确认无插播"
                        else "音频插播队列原码，非娱乐音源"
                    } else sourceTypes[v] ?: "未映射音源码"
                    "getBlendMode" -> if (q.code == 94 && id == "hu.av.94.$arg") {

                        val mode = TunerDecoder.blend(v)?.name ?: "未取得已定义档位"

                        if (v == 1) "共享混合设置原码 1 或 DAB 不支持此设置时的回退，不能据此判断已启用"
                        else "当前 Radio 对象的共享混合设置：$mode；不按参数区分波段，非实际接收"
                    } else ""
                    "getLastSourceIndex" -> if (lastSourceIndex) {
                        when (v) {
                            -1, 255 -> "未取得此历史槽的值"
                            0 -> "历史表 FM 原码或初始零值，不能确认实际播放过"
                            else -> "历史音源表原码，非当前播放"
                        }
                    } else ""
                    "getProcessingStatus" -> if (q.code == 208 && id == "hu.av.208.$arg") {

                        when (v) {
                            0 -> "等待应答或仍在启动，不表示正在播放"
                            1 -> "状态机处理中，不表示已有音频输出"
                            255 -> "无对应处理、非当前音源或未取得状态，不等于已停止"
                            else -> "未知的状态机原码"
                        }
                    } else ""
                    "getBluetoothOperatingStatus" -> if (hftDisconnectFlow) when (v) {
                        0 -> "原厂未报告断开或解除配对流程，不表示连接状态"
                        in 1..6 -> "原厂断开或解除配对流程的内部状态，不表示当前连接或供电"
                        else -> "不在同版原厂流程原码范围内"
                    } else ""
                    "getBluetoothPower" -> "1 关闭，2 开启"
                    "getScanMode" -> "20 不可连接，21 可连接，23 可发现"
                    "getDisplayTempAlert" -> if (displayTempAlert) {
                        if (v == 0) "显示屏温度告警缓存原码；初值和状态重置也为 0，不能确认当前无高温"
                        else "显示屏温度告警缓存原码，不是实测温度"
                    } else ""
                    "getVolumeAdjustParameter" -> if (adjustTable) {

                        if (v == 0) "调整表零值或设置组件未就绪回退，不是实时音量"
                        else "调整表原码，非实时音量或 dB"
                    } else ""
                    "getDisplayAdjustParameter" -> if (displayTable) {

                        if (v == -1) "有符号表值或服务未就绪回退，不能确认有效性"
                        else "显示调整表原码，不是当前显示状态"
                    } else ""
                    "getSpeedVolumeControl" -> if (id == "hu.av.20" || id.startsWith("hu.av.20."))
                        "随速音量缓存：" + speedVolumeLabel(v) else ""
                    "getLoudness" -> if (id == "hu.av.22" || id.startsWith("hu.av.22.")) {

                        "响度设置缓存：" + when (v) {
                            0 -> "关闭"
                            in 1..3 -> "$v 档"
                            else -> "未取得定义档位"
                        }
                    } else ""
                    else -> ""
                }
                val invalid = v == -1 && q.method in listOf("getCurrentSource","getVolume","getVolumeMax",
                    "getCurrentPlayTime","getPlayStatus","getUsbVendorId","getUsbProductId","getPhoneInformation",
                    "getSpeedVolumeControl","getLoudness","getLastListMode","getPlayingDeviceHandle","getTransmissionVolume","getVolumeDefault","getBlendMode",
                    "getWideMode","getVendorIdPerPort","getUsbDeviceConnectionSequence","getRadioSettings",
                    "getDisplayMode","getLastSource","getLastScreenMode","getLastRadioType","getDiscInsertInfo",
                    "getLastErrorCode","getDayNightStatus","getRealDisplayMode","getExternalDeviceConnectionStatus")

                value("","",v.takeUnless {
                    ((trickPlay || sourceVolumeType) && it == -1) || (lastPlaybackDevice && it < 0)
                },detail=note,
                    invalid=invalid || (adjustTable && v == -1) || (defaultVolume != null && v != defaultVolume) ||
                        (ampKind && v !in 0..1) || (lastSourceIndex && (v == -1 || v == 255)) ||
                        (lastUsbType && v == -1) || (hftDisconnectFlow && v !in 0..6),
                    cachedValue=ampKind || hftDisconnectFlow || displayTempAlert)
            }
            Format.BOOL, Format.AVRCP, Format.CONNECTED -> {
                val flag = p.bool()
                val note = when {
                    id == "hu.nav.61" && q.method == "isEnabled" ->
                        if (flag) "导航服务报告区域预设已启用，不表示已有预设"
                        else "区域预设关闭、导航端未连接或远端调用失败均可返回 false"
                    q.code == 13 && q.method == "getAudioPowerStatus" && id == "hu.av.13" ->
                        if (flag) "原厂软件音响开启标志，不证明设备供电或正在播放"
                        else "音响关闭或组件未就绪，不能据此确认音响已关闭"
                    q.code == 67 && q.method == "getCoverArtSettings" && arg != null && id == "hu.av.67.$arg" ->
                        if (flag) "封面显示偏好，不代表已有封面图片"
                        else "封面偏好关闭或音源对象不可用时的回退，不证明设置已关闭"
                    q.code==179 && q.method=="isVideoOn" -> "false 也可能表示 native 查询失败，无法与未激活区分"
                    q.code==185 && q.method=="getAudioInterruptEnableStatus" && id=="hu.av.185.$arg" ->
                        if (flag) "当前队列未拦截该类型，非插播类型也可返回真，不是操作授权"
                        else "当前队列拦截或服务未就绪，不代表关闭了插播设置"
                    q.method == "isWifiEnabled" && id == "hu.wifi.10" ->
                        if (flag) "原厂判定开启中，或平台已启用且原厂状态标志非零；不代表已连接"
                        else "原厂状态标志为零或平台状态未满足条件；不能确认 Wi-Fi 已关"
                    else -> ""
                }
                value("","",flag,detail=note)
            }
            Format.LONG -> {
                val v = p.longValue()
                val unit=when(q.method) {
                    "getAvailableSize" -> "B"
                    "getTimeForGpsSendTime" -> "ms"
                    else -> null
                }
                value("","",v,unit,invalid=v == -1L)
            }
            Format.STRING -> {
                val text = when (q.method) {
                    "getAdapterName", "getAutoConnectingDevice" -> p.hiddenString16()
                    "getConnectedBluetoothDeviceAddress", "getLocalBluetoothAddress",
                    "getAutoConnectPriorityDeviceAddress", "getCarPlaySerialNumber", "getVinCodeValue",
                    "getUnitId", "getAclDisconnectAddressForAndroidAuto" -> masked(p.string16())
                    else -> p.string16()
                }
                value("", "", text)
            }
            Format.NAV_SETTING -> {
                val status=p.number()
                if (status!=0) return listOf(failure(DataState.UNAVAILABLE,"服务返回 $status"))
                require(p.bool() && p.number()==0 && p.number()==1)
                value("","",p.number())
            }
            Format.SETTING -> {
                val status = p.number()
                if (status != 0) return listOf(failure(DataState.UNAVAILABLE,"服务返回 $status"))
                if (id == "hu.unit.33.16" && q.code == 33 && q.method == "getUnitInformation" && arg == 16) {

                    if (!p.bool() || p.number() != 16 || p.number() != 1)
                        return listOf(failure(DataState.INVALID, "能效显示配置不是同版整数回包"))
                    val mode = p.number()
                    if (p.number() != -1 || p.number() != -1 || p.dataAvail() != 0)
                        return listOf(failure(DataState.INVALID, "能效显示配置回包形态不符"))
                    val detail = when {
                        mode == 0 -> "原厂未配置该能效显示类型"
                        VehicleDecoder.ecoUnit(mode, 0) == null -> "未确认的配置原码，不据此推定单位"
                        else -> {
                            val origin = if (mode == 1) "行程电脑配置或服务初始默认值" else "原厂能效显示配置"
                            val units = (0..3).joinToString("、") { "$it 对应 ${VehicleDecoder.ecoUnit(mode, it)}" }
                            "$origin，单位码 $units"
                        }
                    }
                    value("", "能效显示配置原码", mode, detail = detail)
                    return rows
                }
                if (id == "hu.unit.33.71" && q.code == 33 && q.method == "getUnitInformation" && arg == 71) {

                    if (!p.bool() || p.number() != 71 || p.number() != 0)
                        return listOf(failure(DataState.UNAVAILABLE, "未提供字符串型中控屏设置路径"))
                    val length = p.number()
                    if (length == -1)
                        return listOf(failure(DataState.UNAVAILABLE, "未提供中控屏设置路径"))
                    require(length in 0..16384)
                    p.skip((length * 2 + 5) and -4)
                    if (p.number() != -1 || p.number() != -1 || p.dataAvail() != 0)
                        return listOf(failure(DataState.UNAVAILABLE, "中控屏设置路径回包形态不符"))
                    value("", "中控屏设置路径非空", length > 0, detail="不读取路径内容，不确认已装载的设置")
                    return rows
                }
                require(p.bool() && p.number() == arg)

                val raw: Any? = when (p.number()) {
                    -1 -> null
                    0 -> if (q.method == "getUserSetting" && arg == 4) p.hiddenString16() else p.string16()
                    1 -> p.number()
                    8 -> p.doubleValue()
                    else -> throw IllegalArgumentException("Unexpected SettingData type")
                }
                val icons=p.length()
                if (icons>=0) {
                    require(q.method=="getUserSetting" && (arg==19 || arg==112) && raw==null)
                    value("size","图标数量",icons)
                    repeat(icons) { i ->
                        val tag=p.number()
                        if (tag!=-1) {
                            require(tag==4 && p.string16()=="com.mitsubishielectric.ada.appservice.unitinfomanager.FunctionIconOrder")
                            value("icon.$i.id","图标 $i ID",p.number())
                            value("icon.$i.title","图标 $i 标题",p.string16())
                            p.string16(false)
                            for (key in listOf("container","screen","cellX","cellY","spanX","spanY","itemType","widget","shortcut","iconType"))
                                value("icon.$i.$key","图标 $i $key",p.number())
                            value("icon.$i.package","图标 $i 包名",p.string16())
                            value("icon.$i.resource","图标 $i 资源",p.string16())
                            p.string16(false)
                            value("icon.$i.displayMode","图标 $i 显示方式",p.string16())
                        }
                    }
                }
                val shortcuts=p.vector(false)
                if (icons<0) {
                    val data=when {
                        shortcuts!=null -> shortcuts
                        q.method=="getUserSetting" && arg in 44..48 && raw is String -> masked(raw)
                        else -> raw
                    }
                    value("","",data,detail="SettingData.type=$arg")
                } else require(shortcuts==null)
            }
            Format.CLOCK -> {
                val status=p.number()
                if (status != 0) return listOf(failure(DataState.UNAVAILABLE,"服务返回 $status"))
                require(p.number()==2)
                value("offset","用户偏移",p.longValue(),"ms")
                value("adjusted","剔除用户偏移后的时间",p.longValue(),"ms")
            }
            else -> {
                if (!p.bool()) return listOf(failure(DataState.UNAVAILABLE,"服务返回空对象"))
                when(q.format) {
                    Format.CALL_INFO -> callInfo(p,0)
                    Format.NAV_INTENT -> {
                        require(p.string16()=="android.content.Intent")
                        intentSummary(p,true)
                    }
                    Format.VIEW_ADJUST -> ints(p,listOf("优化","水平缩放","垂直缩放","水平起点","垂直起点"))
                    Format.CAM_DISPLAY -> ints(p,listOf("模式","类型","亮度","对比度","黑电平","色调","密度"))
                    Format.VIN_BYTES -> {
                        for (k in listOf("BCAN","initialMemory","additionalMemory")) {
                            val n=p.number()
                            val actual=p.number()
                            require(actual in -1..128)
                            value("$k.length","$k 声明字节数",n)
                            value("$k.size","$k 存储字节数",actual.takeIf { it>=0 })
                            if (actual>0) {
                                p.need((actual+3) and -4)
                                p.setDataPosition(p.dataPosition()-4)
                                val data=ByteArray(actual)
                                p.readByteArray(data)
                                val suffix=data.take(n.coerceIn(0,actual)).takeLast(4)
                                value("$k.suffix","$k 尾码",if (n>4 && suffix.all { it.toInt() in 32..126 })
                                    "••••"+suffix.map { it.toInt().toChar() }.joinToString("") else null)
                            }
                        }
                    }
                    Format.PRESETS -> {
                        val result = p.number()
                        value("result", "区域预设状态", result, detail = when {
                            result != 0 -> "原厂 AV 跳过非零状态的预设"
                            q.method == "getRadioAreaPresetInfo" -> "需核对各波段列表，远端异常或空回复也可能返回状态 0 的默认空对象"
                            else -> "导航预设通知，需核对各波段列表"
                        })
                        areaPresets(p, "AM", result)
                        areaPresets(p, "FM", result)
                    }
                    Format.PRESET_VERSION -> {
                        val version = p.string16()
                        value("", "", version, detail = if (version.isNullOrBlank())
                            "导航端空回复或调用异常也可能返回空版本" else "区域预设数据版本，不能证明列表可用")
                    }
                    Format.ACURA_LOC,Format.EMERGENCY_LOC -> {
                        require(showLocationDetails)
                        val lat=p.doubleValue()
                        val lon=p.doubleValue()

                        value("lat","纬度原值",lat.takeUnless { it == -99999.0 },invalid=lat != -99999.0 && lat !in -90.0..90.0)
                        value("lon","经度原值",lon.takeUnless { it == -99999.0 },invalid=lon != -99999.0 && lon !in -180.0..180.0)
                        value("code","地图编码",p.string16())
                        value("address","地址",p.string16())
                        if (q.format==Format.ACURA_LOC) value("time","时间原值",p.longValue())
                        value("speed","速度原值",p.real())
                        value("bearing","航向原值",p.real())
                        value("accuracy","精度原值",p.real())
                    }
                    Format.REPLACE -> {
                        val bytes=p.number()
                        require(bytes in 0..524288 && p.number()==ANDROID_BUNDLE_MAGIC && bytes==p.dataAvail())
                        require(p.number()==1 && p.number()==0)
                        val prefix="com.mitsubishielectric.ada.appservice.avapservice.voiceportal."
                        require(p.string16()==prefix+"REPLACE_INFO" && p.number()==4 && p.string16()==prefix+"data.ReplaceInfo")
                        val privateWords = id == "hu.avspeech.2" && q.code == 2 && q.method == "getReplaceInfo"
                        if (privateWords) {
                            val baseCount=p.number()
                            require(baseCount in -1..1024)
                            value("base.size","基础词条数",baseCount.takeIf { it>=0 })
                            var present=0
                            repeat(baseCount.coerceAtLeast(0)) { if (p.hiddenString16()!=null) present++ }
                            if (baseCount>=0) value("base.presentCount","非空基础词条数",present)
                        } else strings(p,"base","基础词")
                        val n=p.length()
                        value("count","替换条目",n.takeIf { it>=0 })
                        repeat(n.coerceAtLeast(0)) { i ->
                            require(p.number()==0)
                            if (privateWords) {
                                val keyPresent=p.hiddenString16()!=null
                                require(p.number()==0)
                                value("replaceKeyPresent.$i","替换键非空 $i",keyPresent)
                                value("replaceValuePresent.$i","替换词非空 $i",p.hiddenString16()!=null)
                            } else {
                                val name=p.string16()
                                require(p.number()==0)
                                value("replace.$i",name ?: "[$i]",p.string16())
                            }
                        }
                    }
                    Format.PHONE -> ints(p,listOf("类型","状态","附加信息"))
                    Format.PROTOCOL -> {
                        value("type","协议类型",p.number())
                        value("port","USB 端口",p.string16())
                        value("address","设备地址",masked(p.string16()))
                    }
                    Format.LAST_FUNCTION -> {
                        ints(p,listOf("上次连接","上次画面","上次音源"))
                        value("device","上次设备",masked(p.string16()))
                        value("port","上次端口",p.number())
                        value("auth","上次认证",p.number())
                    }
                    Format.LAST_RADIO -> {
                        value("keep","保持时间原值",p.number())
                        parameter(p, if (arg == 19) null else mediaPackage+"AvPlayRadioParameter")
                        require(p.string16()==null)
                        p.string16()?.let {
                            require(it=="android.bluetooth.BluetoothDevice")
                            value("device","蓝牙地址",masked(p.string16()))
                        }
                        value("select","选择类型",p.number())
                        require(p.number()==-1 && p.number()==-1)
                        value("loop","循环",p.bool())
                    }
                    Format.SOUND -> {
                        parameter(p, mediaPackage+"SoundSetting", "音效设置对象存在")
                        value("popup","音源弹窗",p.bool())


                        value("hd","HD 预留标志",p.bool(),detail="不代表当前 HD 状态")
                    }
                    Format.USB -> if (id == "hu.av.40" && q.code == 40 && q.method == "getLastUsbDeviceInfo") {
                        ints(p,listOf("厂商","产品"))

                        p.skip(4)
                        value("2","USB 序列号",null,detail="不读取或展示历史 USB 序列号")
                    } else ints(p,listOf("厂商","产品","设备"))
                    Format.MIRROR -> {

                        val status = p.number()
                        value("status", "连接状态", status.takeUnless { it == -1 },
                            detail = when (status) {
                                -1 -> "原厂未确认连接状态（原码 -1）"
                                2 -> "多个互联软件阶段共用，不确认已投屏或位于前台"
                                else -> ""
                            }, invalid = status != -1 && status !in 1..5)
                        value("address","蓝牙地址",masked(p.string16()))
                        value("audio","音频应用状态",p.number())
                    }
                    Format.DISPLAY -> ints(p,listOf("模式","类型","亮度","对比度","黑电平","色调","密度","照明级别"))
                    Format.DISC -> disc(p)
                    Format.DEVICE -> device(p,0)
                    Format.RADIO -> radio(p, arg.takeIf { q.code == 29 && q.method == "getRadioStatus" })
                    Format.MEDIA -> media(p, claimedType = arg)
                    Format.BRIGHTNESS -> ints(p,listOf("模式","类型","亮度"))
                    Format.ZONE -> { value("id","时区 ID",p.string16()); value("offset","时差原值",p.number()) }
                    Format.LOCATION -> {
                        value("direction","方向原值",p.number())
                        value("reliability","可信度原值",p.number())
                        if (showLocationDetails) {
                            value("longitude","经度原值",p.longValue())
                            value("latitude","纬度原值",p.longValue())
                        } else p.skip(16)
                        value("date","UTC 日期",p.string16())
                        value("time","UTC 时间",p.string16())
                        value("speed","速度原值",p.number())
                    }
                    Format.NAVI -> {
                        if (showLocationDetails) {
                            value("latitude","纬度原值",p.doubleValue())
                            value("longitude","经度原值",p.doubleValue())
                            value("mapCode","地图编码",p.string16())
                        } else {
                            p.skip(16)
                            p.string16(false)
                        }
                        p.number().let { value("accuracy","精度",it,invalid=it == -1) }
                        p.real().let { value("bearing","航向",it,invalid=it == -1f) }
                        p.real().let { value("speed","速度",it,invalid=it == -1f) }
                        value("time","时间原值",p.longValue())
                        p.number().let { value("road","道路属性",it,invalid=it == -1) }
                        value("height", "高度", p.doubleValue(), detail="-1.0 也可能为初始化值")
                        if (showLocationDetails) {
                            value("country","国家或地区",p.string16())
                            value("address","地址",p.string16())
                            value("subdivision","行政区",p.string16())
                        } else repeat(3) { p.string16(false) }
                        value("limit","限速原值",p.real())
                        value("lane","车道原值",p.number())
                        value("width","道路宽度原值",p.number())
                        if (showLocationDetails) {
                            value("stringExtra","扩展文本",p.string16())
                            value("intExtra","扩展整数",p.number())
                            value("floatExtra","扩展浮点数",p.real())
                            value("doubleExtra","扩展双精度数",p.doubleValue())
                        } else {
                            p.string16(false)
                            p.skip(16)
                        }
                    }
                    Format.CONFIG -> {
                        value("period","更新周期原值",p.number())
                        value("distance","更新距离原值",p.number())
                        value("version","地图版本",p.string16())
                        for ([i,n] in listOf("位置","时区","国家代码","地址","道路属性","行政区","地图代码").withIndex()) {
                            require(p.number() == 1)
                            value("support.$i","支持$n",p.bool())
                        }
                        value("extra","扩展类型",p.number())
                    }
                }
            }
        }
        require(p.dataAvail()==0)
        return rows
    }

    fun event(p: Parcel, event: Event, tcu: TcuDiagnosticStream? = null): List<Reading> {

        fun absentObject(detail: String): List<Reading> {
            require(p.dataAvail() == 0)
            return listOf(failure(DataState.UNAVAILABLE, detail))
        }
        when (event.layout) {
            "WALLPAPER_EDIT_REPORT" -> decodeUnitWallpaperEditReport(p, ::unitValue)
            "USB_ERROR_NOTICE" -> {
                val raw = p.number()
                value("0", "", raw)
                val notice = when (raw) {
                    0 -> "UNSUPPORTED_DEVICE"
                    1 -> "NO_RESPONSE"
                    2 -> "UNSUPPORTED_HUB"
                    3 -> "OVERCURRENT_ASSERTED"
                    4 -> "OVERCURRENT_CLEARED"
                    else -> null
                }
                value("errorNotice", "USB 原厂错误通知", notice, detail = when (raw) {
                    3, 4 -> "无端口编号的原厂过流标志变化通知，不代表所有端口的当前状态"
                    in 0..2 -> "本条原厂提示，不标识设备或端口"
                    else -> "未识别通知码；原码保留"
                })
            }
            "MENU_COLOR_VARIATION" -> decodeUnitMenuColorVariation(p, ::unitValue)
            "METER_COLOR_VARIATION" -> decodeUnitMeterColorVariation(p, ::unitValue)
            "BRIGHTNESS_BAR_NOTICE" -> {
                val raw = p.number()
                value("0", "", raw)
                value("barNotice", "亮度条软件通知", when (raw) {
                    0 -> "DISMISS"
                    1 -> "SHOW"
                    else -> null
                }, detail = "原厂发送的显示或撤下通知，不证明叠层已显示或亮度已改变", invalid = raw !in 0..1)
            }
            "DISPLAY_OFF_MODE_NOTICE" -> {
                val raw = p.number()
                value("0", "", raw)
                value("displayOffModeReported", "原厂报告熄屏模式", when (raw) {
                    0 -> false
                    1 -> true
                    else -> null
                }, detail = "本条界面模式通知，非屏幕电源或背光状态", invalid = raw !in 0..1)
            }
            "EXTRA" -> extra(p,event.method)
            "CAMERA_25","CAMERA_94","CAMERA_108","CAMERA_169" -> {
                val register=event.layout.substringAfter('_').toInt()
                for ([key, v] in cameraEvent(p, register, event.code))
                    value(key, key, v, detail = cameraDetail(register, key, v))
            }
            "MOTION_MENU" -> {
                value("motionMenu","按键数组",p.vector(true))
                value("detectStatus","检测状态",p.number())
                value("functionId","监听标识",p.number(),detail="登记时提供的回传值")
            }
            "VOICE_EVENT" -> {
                if (event.code==3) value("error","错误代码",p.number())
                val present=p.bool()
                if (present) p.skip(p.dataAvail())
                value("","",true,detail="仅报告事件到达，跳过快速拨号记录")
            }
            "HD_LIST","RDS_LIST" -> typed(p,event.layout)
            "HD_DATA","RDS_DATA","POI" -> {
                if (!p.bool()) return absentObject("回调返回空对象")
                when (event.layout) {
                    "HD_DATA" -> {
                        for (k in listOf("setPackets","receivePackets","droppedPackets","sentPacketsAdmin","receivePacketsAdmin","droppedPacketsAdmin"))
                            value(k,k,p.longValue())
                        value("status","状态",p.number())
                        value("frequency","频率原值",p.real())
                        value("dsqm","DSQM",p.real())
                        value("callSign","呼号",p.string16())
                        repeat(5) { value("afList"+(it+1),"AF "+(it+1),p.real()) }
                        value("lastTime","时间文本",p.string16())
                        value("serviceStatus","服务状态",p.number())
                    }
                    "RDS_DATA" -> {
                        value("frequency","频率原值",p.number())
                        value("callSign","呼号",p.string16())
                        for (k in listOf("signalStrengthSub","RDSBER","receiveStatus","TMCServiceStatus")) value(k,k,p.number())
                    }
                    else -> {
                        require(showLocationDetails)
                        value("messageComplete","消息完整标志",p.number())
                        for (k in listOf("name","street","city")) {
                            value("$k.length","$k 长度",p.number())
                            value(k,k,p.string16())
                        }
                        value("state","州或省",p.string16())
                        p.string16(false)
                        value("longitude","经度原值",p.number())
                        value("latitude","纬度原值",p.number())
                    }
                }
            }
            "SKIP_TEXT" -> {
                p.string16(false)
                value("","",true,detail="仅报告事件到达，不解析消息正文")
            }
            "CALL_INFO","VIN_BYTES","PRESETS","ACURA_LOC","EMERGENCY_LOC","LOCATION","NAVI","ZONE" ->
                return query(p,Query(event.code,event.method,event.label,Format.valueOf(event.layout),emptyMap()),null)
            "STRING" -> value("","",p.string16())
            "MASKED" -> value("","",masked(p.string16()))
            "FLOAT" -> value("","",p.real())
            "ARRAY_INT" -> value("","",p.vector(false))
            "USB_EVENT" -> {
                ints(p,listOf("USB 类型","USB 参数 1","USB 参数 2"))
                val present=p.bool()
                value("hasIntent","附带 Intent",present)
                if (present) intentSummary(p,false)
            }
            "AA_TURN" -> {
                ints(p,listOf("转向","事件","转角"))
                if (showLocationDetails) value("road","道路",p.string16()) else p.string16(false)
            }
            "GRAMMAR" -> {
                value("bt","蓝牙编号",masked(p.string16()))
                ints(p,listOf("语法类型","状态"))
            }
            "EMG_DEVICE" -> {
                value("type","设备类型",p.number())
                value("device","设备编号",masked(p.string16()))
                value("connected","连接",p.bool())
            }
            "BUS","SETTINGS" -> {
                if(event.layout=="BUS") value("frame","报文编号",p.number())
                if (p.bool()) {
                    val n=p.number()
                    require(n in 0..65536 && p.number()==ANDROID_BUNDLE_MAGIC)
                    p.need(n)
                    val target=p.dataPosition()+n
                    val count=p.number()
                    require(count in 0..96)
                    value("count","字段数",count)
                    repeat(count) {
                        require(p.number()==0)
                        val name=requireNotNull(p.string16())
                        require(name.length in 1..80 && name.all { ch -> ch=='_' || ch.isLetterOrDigit() })
                        require(p.number()==1)
                        value("field.$name",name,p.number())
                    }
                    require(p.dataPosition()==target)
                } else value("count","字段数",null)
                if(event.layout=="BUS") value("state","接收状态",p.number())
            }
            "APP_SEQUENCE","MIRROR_SEQUENCE","APP_PHONES","ERROR_LIST" -> typed(p,event.layout)
            "EXT_RADIO","EXT_MEDIA","EXT_SOUND" -> {
                if (event.layout=="EXT_SOUND") sound(p) else {
                    if (event.layout=="EXT_MEDIA") {
                        val type = p.number()
                        value("source","音源",type)
                        media(p,p.bool(),type)
                    } else if (p.bool()) radio(p)
                }
                value("requestor","请求方",p.number())
                value("operation","操作码",p.number())
            }
            "EXT_TEXT" -> radioText(p, external = true)
            "TCU_DIAG" -> {
                val stream = requireNotNull(tcu)
                if (!p.bool()) {
                    stream.reset()
                    require(p.dataAvail() == 0)
                    return listOf(failure(DataState.UNAVAILABLE, "回调未提供诊断对象"))
                }
                val type = p.number()
                val index = p.number()
                val total = p.number()
                val size = p.number()

                val errorIndicator = if (type == 0 && index == 0 && total == 0 && size == 0) {
                    val at = p.dataPosition()
                    val missingString = p.number() == -1
                    p.setDataPosition(at)
                    missingString
                } else false
                val text = p.boundedString16(type in 1..4 && index > 0 && total > 0)
                require(p.dataAvail() == 0)
                if (errorIndicator) {
                    stream.reset()
                    return listOf(failure(DataState.ERROR, "原厂报告 TCU 诊断失败（未提供细因）"))
                }
                if (type !in 1..4 || index == 0 || total == 0) {
                    stream.reset()
                    return listOf(if (index == 0 || total == 0)
                        failure(DataState.UNAVAILABLE, "原服务返回空分片序列")
                    else failure(DataState.UNSUPPORTED, "未登记的 TCU 诊断类型"))
                }
                val progress = stream.accept(type, index, total, size, text, android.os.SystemClock.elapsedRealtime())
                value("0", "类型", type, detail=when (type) {
                    1 -> "状态"; 2 -> "故障码"; 3 -> "电话信息"; else -> "日志"
                })
                value("1", "分片序号", index)
                value("2", "分片数", total)
                value("3", "长度", size, "B")
                if (progress == null) {
                    rows += failure(DataState.WAITING, "等待其余分片，已收 $index/$total").copy(id="$id.indicator")
                } else {
                    value("indicator", "分片接收", "顺序接收完毕", detail="同一订阅内按类型和序号统计，不显示诊断正文")
                    value("totalBytes", "合计长度", progress.bytes, "B")
                    value("tableRows", "分行后表格行数", progress.tableRows,
                        detail="含表头和内部空行；去掉尾部空行，完全空的字符串按一行")
                    value("nonEmptyRows", "非空行数", progress.nonEmptyRows)
                    value("maxColumns", "最大列数", progress.maxColumns)
                    value("dataRows", "非空数据行", progress.dataRows,
                        detail=if (type == 4) "日志首行为表头，不计入数据行" else "按原服务行分隔符统计")
                    value("rowsWithColumns", "达到显示列数的行", progress.rowsWithColumns,
                        detail="仅统计分隔符，空列也计入；不验证字段内容")
                }
            }
            "CUSTOMIZE" -> {
                val result = p.number()
                require(result in 0..1)
                if (!p.bool()) {
                    require(p.dataAvail() == 0)
                    return listOf(if (result == 0) failure(DataState.ERROR, "原厂未能返回内容列表")
                        else failure(DataState.UNAVAILABLE, "原厂回调未附列表对象"))
                }
                require(result == 1)
                val preset = p.number()
                val count = p.number()
                val limit = p.number()
                val slots = p.length()
                require(preset in 0..3 && count in 0..15 && (limit == 10 || limit == 15) && slots == count)
                p.skip(slots * 4)
                require(p.dataAvail() == 0)
                val note = "原厂列表回报，不表示实时显示或不可删除状态"
                value("0", "预设号", preset, detail = note)
                value("1", "内容数量", count, detail = note)
                value("2", "内容上限", limit, detail = note)
            }
            "STEERING","TCU","AV_ERROR","GUIDE","DEST","RT_RADIO","RT_DAB","RT_DEBUG" -> {
                if (!p.bool()) return absentObject("回调未提供对象")
                when (event.layout) {
                    "STEERING" -> ints(p,listOf("sourceFbDisp","contentId","interruptStatus","defaultContentIdRequest",
                        "iconRequest","interruptInfo","contentChangeSound","customTurnByTurnDisplay","audioAnswerBackAckRequest",
                        "popupAckRequest","hudDispRequest","popupAckContentId"))
                    "TCU" -> ints(p,listOf("TCU 状态","HFT 状态","TCU 模式"))
                    "AV_ERROR" -> ints(p,listOf("功放错误","DVD 错误","DTV 错误"))
                    "GUIDE" -> ints(p,listOf("引导点答复","引导点应答数","引导点重传","当前位置名称回复"))
                    "DEST" -> {
                        for (k in listOf("currentRoute","entryStatus","home","history","favorite","addNewFavorite","nearBy","mapUpdating")) {
                            value(k,k,p.bool())
                            if (k in listOf("home","history","favorite")) {
                                if (showLocationDetails) value("$k.name","$k 名称",p.string16()) else p.string16(false)
                            }
                        }
                        value("delete","删除路线操作名",p.string16())
                        value("preference","路线偏好操作名",p.string16())
                    }
                    "RT_RADIO" -> {
                        ints(p,listOf("band","frequency","intensityMain","intensitySub","antPower","antType","vicsIntensity","rdsBer","hdrSnr")) { i, raw ->
                            when (i) {
                                4 -> TunerDecoder.antennaPower(raw) != null
                                5 -> TunerDecoder.antenna(raw) != null
                                else -> true
                            }
                        }
                        value("version","软件版本",p.string16())
                        value("serial","序列号（遮罩）",p.hiddenString16())
                        for (k in listOf("destination","presetMax","hdEnable","radiotextEnable","afEnable")) value(k,k,p.number())
                    }
                    "RT_DAB" -> ints(p,listOf("chId","ensembleId","serviceId","recvLevel","intensity","audioBer","ensembleListNum",
                        "ensembleListServiceNum","allEnsembleListServiceNum","piCode")) { i, raw ->

                        i != 3 || raw in 0..254
                    }
                    "RT_DEBUG" -> {
                        value("length","调试信息长度",p.number())


                        value("title","标题",p.hiddenString16())
                        repeat(12) { i -> value("line.$i","行 "+(i+1),p.hiddenString16()) }
                    }
                }
            }
            "BYTES" -> {
                val n=p.number()
                require(n in -1..4096)
                if (n<0) value("","",null)
                else {
                    p.need((n+3) and -4)
                    p.setDataPosition(p.dataPosition()-4)
                    val bytes=ByteArray(n)
                    p.readByteArray(bytes)
                    value("size","长度",n,"B")
                    for (start in 0 until n step 64) {
                        val part=bytes.copyOfRange(start,minOf(n,start+64))
                        value("data."+(start/64),"版本字节 +$start",part.joinToString(" ") {
                            (it.toInt() and 255).toString(16).padStart(2,'0')
                        })
                    }
                }
            }
            "INT_STRING" -> {
                value("result","结果",p.number())
                value("text","说明",p.string16())
            }
            "SOUND" -> sound(p)
            "DEVICES","XM" -> typed(p,event.layout)
            "RADIO_TEXT" -> radioText(p, external = false)
            "DTV" -> if (p.bool()) flat(p,"DtvTunerInfo") else return absentObject("回调返回空对象")
            "MEDIA" -> {
                val type = p.number()
                value("source","事件音源",type)
                media(p,p.bool(),type)
            }
            "LIST" -> {
                val sourceType = p.number()
                val listType = p.number()
                val device = p.number()
                val status = p.number()
                value("0", "音源", sourceType, detail = sourceTypes[sourceType].orEmpty())
                value("1", "列表类型", listType, detail = ListLabels.types.getOrNull(listType).orEmpty())
                value("2", "设备", device, detail = if (device == 255) "未指定设备" else ListLabels.devices.getOrNull(device).orEmpty())
                value("3", "状态", status, detail = ListLabels.states.getOrNull(status).orEmpty())
                try {
                    listParameters(p, sourceType)
                } catch (caught: IllegalArgumentException) {
                    ReadTrace.failure(caught)

                    val remaining=p.dataAvail()
                    p.skip(remaining)
                    rows+=failure(DataState.UNSUPPORTED,"附加表存在未登记类型或超限，跳过余下 $remaining 字节")
                        .copy(id="$id.parameters.tail")
                }
            }
            "RADIO","DISPLAY" -> {
                if (!p.bool()) return absentObject("回调返回空对象")
                if (event.layout == "RADIO") radio(p)
                else ints(p,listOf("模式","类型","亮度","对比度","黑电平","色调","密度","照明级别"))
            }
            "" -> value("","",true,detail="无参数事件已到达")
            else -> if (event.method == "onRadioTunerStatusEvent") {
                require(event.layout == "IIII")
                val sourceType = p.number()
                val raw = p.number()
                value("0", "类型", sourceType)
                value("1", "主信号原值", raw)
                value("2", "天线电源", p.number())
                value("3", "天线类型", p.number())
                if (sourceType in 0..1) {
                    val db = TunerDecoder.amFmSignalDb(raw)
                    value("mainDb", "主信号", db, "dB", invalid = db == null)
                }
            } else primitiveEvent(p, event)
        }
        require(p.dataAvail()==0)
        return rows
    }

    private fun primitiveEvent(p: Parcel, event: Event) {
        if (id == "hu.unit.3.event.1" && event.code == 1 && event.method == "onNotifyDestination") {
            decodeUnitDestinationNotice(p, event.layout, ::unitValue)
            return
        }
        if (id == "hu.avspeech.16.event.1" && event.code == 1 && event.method == "onDictionaryStateChange") {
            require(event.layout == "III" && p.dataAvail() == 12)
            value("0", "词典类型原码", p.number())

            p.skip(4)
            value("2", "词典状态原码", p.number(), detail="未关联设备，不代表当前设备的词典状态")
            return
        }
        if (id == "hu.av.137.event.4" && event.code == 4 && event.method == "onXMTunerReplayTimeStatusEvent") {
            require(event.layout == "IIIIIII" && p.dataAvail() == 28)
            val values = IntArray(7) { p.number() }
            val absent = values.all { it == 0 }
            val labels = listOf("缓冲时长","相对广播偏移","曲目时长原码","曲目偏移原码","曲目缓冲原码","缓冲上限","缓冲类型原码")
            for ([i, raw] in values.withIndex()) {

                val timeField = i == 0 || i == 1 || i == 5
                val renderSeconds = !absent && when (i) {
                    0 -> raw >= 0
                    1 -> raw in -Int.MAX_VALUE..0
                    5 -> raw > 0
                    else -> false
                }
                value(i.toString(), labels[i], raw.takeUnless { absent }, unit=if (renderSeconds) "s" else null,
                    detail=when {
                        absent -> "七个原值均为零，不能与初始缓存区分"
                        timeField && !renderSeconds -> "原值超出已确认的时长或偏移范围，不解读为计时"
                        else -> "独立缓冲回报，不确认当前频道、曲目或播放"
                    })
            }
            return
        }
        if (event.code == 1 && event.method == "onAudioPowerEvent" &&
            (id == "hu.av.1.event.1" || id == "hu.av.3.event.1")) {
            require(event.layout == "Z" && p.dataAvail() == 4)
            value("0", "", p.bool(), detail = "原厂软件音响电源标志变更，非硬件供电或播放证明")
            return
        }
        if (id == "hu.av.1.event.2" && event.code == 2 && event.method == "onAudioStatusEvent") {
            require(event.layout == "III" && p.dataAvail() == 12)
            val source = p.number()
            val status = p.number()
            val reason = p.number()

            val detail = if (source == 19 && status == 1) when (reason) {
                0 -> "原厂蓝牙回报的停止和暂停共用此码，不能区分"
                255 -> "原厂播放异常会使用此组合，不据此判定暂停或断链"
                else -> ""
            } else ""
            value("0", "音源类型", source)
            value("1", "状态", status, detail = detail)
            value("2", "原因", reason)
            return
        }
        val names = when (event.method) {
            "onAudioStatusEvent" -> listOf("音源类型","状态","原因","请求方","操作码")
            "onCoverArtSettingsEvent" -> listOf("音源类型","请求开启封面（非执行结果）")
            "onNotifyExternalDeviceConnectionStatus" -> listOf("设备类型","连接状态")
            else -> emptyList()
        }
        if (id == "hu.unit.1.event.1" && event.code == 1 && event.method == "onNotifyUsbConnectionStatus") {
            require(event.layout == "IIII" && p.dataAvail() == 16)
            value("0", "参数 0", p.number())
            val status = p.number()
            value("1", "USB 外设通知状态原码", status, detail = when (status) {
                0 -> "原厂报告本条外设移除，不代表没有其他设备"
                1 -> "原厂报告本条外设连接，不代表端口就绪或当前设备清单"
                else -> "未知通知码，保留原码"
            })
            value("2", "参数 2", p.number())
            value("3", "参数 3", p.number())
            return
        }
        event.layout.forEachIndexed { i,t ->
            require(t == 'I' || t == 'Z')
            value(i.toString(), names.getOrNull(i) ?: if (event.layout.length == 1) "" else "参数 $i",
                if (t == 'Z') p.bool() else p.number())
        }
    }



    private fun radioText(p: Parcel, external: Boolean) {
        val frequency = p.number()
        val kind = p.number()
        value("0","频率原值",frequency,detail=if (frequency == 0) "频率未提供，不能关联当前台" else "")
        value("1",if (external) "类型" else "种类",kind,detail=when (kind) {
            0 -> "电台简称 PS"
            1 -> "广播文字 A"
            2 -> "广播文字 B"
            3 -> "DAB 动态文字"
            4 -> "电台名"
            5 -> "节目标题"
            6 -> "艺人"
            7 -> "专辑"
            8 -> "流派"
            else -> ""
        })
        value("text",if (external) "广播文字" else "文本",p.string16())
        if (external) return
        if (!p.bool()) return
        value("dls","DAB 标签对象",true)

        val slots = p.length()
        value("dls.slots","DAB 标签槽位数",slots.takeIf { it >= 0 })
        if (slots < 0) return
        require(p.length() == slots)
        var count = 0
        repeat(slots) { i ->
            val tag = p.number()
            if (tag == -1) return@repeat
            require(tag == 4 && p.boundedString16(true) == mediaPackage+"AvDabTagInfo")
            value("tag.$i.type","DAB 标签类型 $i",p.number())
            value("tag.$i.data","DAB 标签值 $i",p.string16())
            count++
        }
        value("dls.count","DAB 非空标签数",count)
    }


    private object ListLabels {
        val types = arrayOf(
            "曲目", "部分曲目", "文件夹", "预设",
            "DAB 集合", "DAB 服务", "电台", "音频流",
            "字幕", "播放列表", "数字电视预设", "数字电视自动预设",
            "歌曲", "专辑", "流派", "播客",
            "单集", "作曲者", "有声书", "Pandora 电台",
            "Pandora 流派", "Pandora 流派电台", "XM 频道", "XM 精选收藏标题",
            "XM 精选收藏", "XM 类别", "XM 赛事快讯", "XM 球队",
            "XM 联赛", "XM 路况天气", "章节", "艺人",
            "iTunes 标签", "部分专辑", "部分流派", "部分艺人",
            "部分作曲者", "部分播客", "部分单集", "部分有声书",
            "部分播放列表", "蓝牙音乐搜索", "正在播放", "搜索索引",
            "区域预设", "部分蓝牙音乐搜索", "iPod 电台", "部分iPod 电台"
        )
        val states = arrayOf("列表更新完成", "更新中", "增删项目", "播放列表变化", "清空完成", "传输完成", "iPod 电台列表变化")
        val devices = arrayOf("USB 1", "USB 2", "iPod USB", "iPod 蓝牙", "Pandora USB", "Pandora 蓝牙", "HDMI")
    }

    private fun listParameters(p: Parcel, sourceType: Int) {
        val count = p.length()

        value("parameters.present", "附加表存在", count >= 0)
        value("parameters.size", "附加字段数", count.takeIf { it >= 0 })
        if (count <= 0) return
        val seen = HashSet<Int>()
        repeat(count) { i ->
            require(p.number() == 1)
            val key = p.number()
            require(seen.add(key))
            value("parameters.$i.key", "列表参数 $i 编号", key)
            val type = p.number()
            require(type == -1 || type == 0)


            val v = when {
                type == -1 -> null
                key == 4 || key == 5 -> p.boundedString16(true)?.toIntOrNull()?.takeIf { it >= 0 }
                sourceType == 40 && (key == 49 || key == 50) -> ipodListEnum(p, key)
                else -> p.hiddenString16()
            }
            val title = when (key) {
                3 -> "设备类型"
                4 -> "列表偏移"
                5 -> "请求数量"
                6 -> "播放模式"
                7 -> "频率"
                10 -> "子频道"
                11 -> "集合编号"
                15 -> "频道编号"
                16 -> "HD 服务"
                18 -> "Pandora 排序方式"
                40 -> "方向"
                49 -> if (sourceType == 40) "iPod 索引类型" else "列表参数 $key"
                50 -> if (sourceType == 40) "iPod 请求方" else "列表参数 $key"
                51 -> "组播编号"
                53 -> "保留子文件夹标志"
                else -> "列表参数 $key"
            }
            value("parameters.$i", title, v, invalid = type == 0 && v == null && (key == 4 || key == 5))
        }
    }


    private fun ipodListEnum(p: Parcel, key: Int): String? {
        val length = p.number()
        p.setDataPosition(p.dataPosition() - 4)
        if (key == 49) {
            if (length != "SEARCHINDEX_LIST".length) return p.hiddenString16()
            return if (p.boundedString16(true) == "SEARCHINDEX_LIST") "字母索引" else "已遮罩"
        }
        if (length != 1 && length != 3) return p.hiddenString16()
        return when (p.boundedString16(true)) {
            "0" -> "音响应用"
            "1" -> "外部显示"
            "2" -> "语音入口应用"
            "3" -> "语音入口词典"
            "255" -> "未指定"
            else -> "已遮罩"
        }
    }

    private fun ints(p: Parcel, labels: List<String>, supported: ((Int, Int) -> Boolean)? = null) {
        labels.forEachIndexed { i, title ->
            val raw = p.number()
            if (supported?.invoke(i, raw) != false) value(i.toString(), title, raw)
            else value(i.toString(), title, null, detail="未定义或不支持的原码 $raw")
        }
    }


    private fun intentSummary(p: Parcel,nav: Boolean) {
        fun skipPart() {
            when (p.number()) {
                0 -> { p.string16(false); p.string16(false) }
                1,2 -> p.string16(false)
                else -> throw IllegalArgumentException("URI part")
            }
        }
        val action=p.string16()
        if (nav) require(action=="com.honda.displayaudio.navi.action.START_CURRENT_MAP" ||
            action=="com.honda.displayaudio.navi.action.START_NAVI_MAIN")
        value("action","动作",action)
        val uri=p.number()
        value("uriType","URI 类型",uri)
        when (uri) {
            0 -> Unit
            1 -> p.string16(false)
            2,3 -> { p.string16(false); repeat(if (uri==2) 2 else 4) { skipPart() } }
            else -> throw IllegalArgumentException("URI")
        }
        value("mime","MIME",p.string16())
        value("flags","标志",p.number())
        value("package","限定包",p.string16())
        p.string16()?.let {
            value("component.package","组件包名",it)
            value("component.class","组件类",p.string16())
        }
        if (p.bool()) for (k in listOf("left","top","right","bottom")) value("bounds.$k",k,p.number())
        val n=p.length()
        require(n>=0)
        value("categories","类别数",n)
        repeat(n) { value("category.$it","类别 $it",p.string16()) }
        val selector=p.bool()
        value("selector","嵌套选择器",selector)
        if (selector) { p.skip(p.dataAvail()); return }
        val clip=p.bool()
        value("clip","附带剪贴数据",clip)
        if (clip) { p.skip(p.dataAvail()); return }
        val size=p.number()
        value("extras","附加区长度",size.takeIf { it>=0 },"B")
        if (size!=-1) {
            require(size>=0 && p.number()==ANDROID_BUNDLE_MAGIC && size==p.dataAvail())
            p.skip(size)
        }
    }

    private fun extra(p: Parcel,method: String) {
        val values=supplementalPayload(method,p,showLocationDetails)
        if (values.isEmpty()) value("","",null)
        for ([key,v] in values) value(key,key,v)
    }

    private fun sound(p: Parcel) {
        val volumeType = p.number()
        value("0", "音量类型", volumeType)
        val type = p.number()

        value("1", "声音类型", type, detail = when (type) {
            0 -> "音量"
            1 -> "静音"
            2 -> "响度"
            3 -> "随速音量"
            4 -> "音效设置"
            5 -> "麦克风静音"
            6 -> "VST 静音"
            7 -> "音量类型切换"
            8 -> "环绕声信息"
            9 -> "电话静音"
            10 -> "静音中断"
            else -> ""
        })

        if (!p.bool()) {
            value("parameterPresent", "声音参数对象存在", false, detail = "回调未附参数对象")
            return
        }
        parameter(p, when (type) {
            0 -> mediaPackage+"VolumeRequest"
            1, 5, 6, 9 -> "java.lang.Boolean"

            10 -> if (volumeType == -1) "java.lang.Boolean" else null
            3, 8 -> "java.lang.Integer"
            4 -> mediaPackage+"SoundSetting"
            else -> null
        }, "声音参数对象存在", speedVolume = type == 3, interruptMute = type == 10 && volumeType == -1)
    }

    private fun speedVolumeLabel(raw: Int): String = when (VehicleDecoder.speedVolume(raw)) {
        VehicleDecoder.SpeedVolume.OFF -> "关闭"
        VehicleDecoder.SpeedVolume.LOW -> "低"
        VehicleDecoder.SpeedVolume.MEDIUM -> "中"
        VehicleDecoder.SpeedVolume.HIGH -> "高"
        null -> "未取得定义档位"
    }

    private fun parameter(p: Parcel, expected: String?, presenceTitle: String? = null,
                          speedVolume: Boolean = false, interruptMute: Boolean = false) {
        val name = p.boundedString16(true)
        if (presenceTitle != null) value("parameterPresent", presenceTitle, name != null,
            detail = if (name == null) "未附序列化参数" else "仅表示存在，不代表已解析或生效")
        if (name == null) return
        val size=p.number()
        require(size in 0..524288)
        p.need((size+3) and -4)
        if (name != expected) {
            p.skip((size+3) and -4)
            rows += failure(DataState.UNSUPPORTED,"数据类型与字段不符，已跳过 $size B").copy(id="$id.parameter")
            return
        }
        value("parameterClass","数据类型",name)
        if (size>65536) {
            p.skip((size+3) and -4)
            rows += failure(DataState.UNSUPPORTED,"忽略超大对象 $size B").copy(id="$id.parameter")
            return
        }
        p.setDataPosition(p.dataPosition()-4)
        val data=ByteArray(size)
        p.readByteArray(data)
        try {
            val dab = name == mediaPackage+"DabInfo"
            for ([k,v] in AvValues(data).decode(name)) {
                val title = when (k) {
                    "mBass" -> "低音"
                    "mMiddle" -> "中音"
                    "mTreble" -> "高音"
                    "mFader" -> "前后平衡"
                    "mBalance" -> "左右平衡"
                    "mWoofer" -> "低音炮"
                    "mMultiCh" -> "多声道"
                    else -> k
                }
                val dabName = dab && when (k) {
                    "mEnsembleName", "mServiceName", "mShortFormServiceName", "mShortFormEnsenmbleName" -> true
                    else -> false
                }
                if (dab && k == "mSignalLevel" && v is Int && v !in 0..254)
                    value("parameter.$k", title, null, detail="无可用 DAB 接收等级，原码 $v")
                else if (dabName) value("parameter.$k", title, (v as? String)?.takeIf { it.isNotBlank() }?.let { "已遮罩" })
                else value("parameter.$k", title, v)
                if (interruptMute && k == "value" && v is Boolean)
                    value("interruptMute", "左前中断静音回报", v, detail="不是全局静音状态或操作确认")
                if (speedVolume && k == "value" && v is Int) {

                    value("speedVolumeLevel", "随速音量档位", VehicleDecoder.speedVolume(v)?.name,
                        detail=speedVolumeLabel(v))
                }
            }
        } catch (caught: Exception) {
            ReadTrace.failure(caught)
            rows += failure(DataState.UNSUPPORTED,"未批准的序列化布局，已跳过 $size B").copy(id="$id.parameter")
        }
    }

    private fun areaPresets(p: Parcel, band: String, result: Int) {
        val count = p.number()
        val size = p.number()
        require(size in -1..1024)
        val mismatch = count < 0 || count != size.coerceAtLeast(0)
        value("$band.n", "$band 报告数", count, invalid = mismatch,
            detail = if (mismatch) "报告数与区域预设数组不符" else "导航区域预设，非当前接收台数")
        value("$band.size", "$band 数量", size.takeIf { it >= 0 })
        val readEntries = showLocationDetails && result == 0 && !mismatch && count > 0
        repeat(size.coerceAtLeast(0)) { i ->
            val line = p.boundedString16(readEntries)
            if (!readEntries) return@repeat
            val key = "$band.$i"
            val title = "$band 区域预设第 ${i + 1} 条"

            val parts = line?.trimEnd(',')?.split(',', limit = 6)?.takeIf { it.size >= 5 }
            val frequency = if (band == "AM") parts?.get(1)?.toIntOrNull()
                else parts?.get(1)?.toDoubleOrNull()?.let { it * 1000.0 }
                    ?.takeIf { it in 1.0..Int.MAX_VALUE.toDouble() }?.toInt()
            val strength = parts?.get(2)?.toDoubleOrNull()
            if (frequency == null || frequency <= 0 || strength == null || !strength.isFinite()) {
                value("$key.valid", "$title 格式有效", false, detail = "缺少必要列、频率无效或强度不是有限数值")
                return@repeat
            }
            value("$key.valid", "$title 格式有效", true)
            value(key, title, line?.filter { it >= ' ' })
            value("$key.frequencyKhz", "$title 频率", frequency, "kHz", detail = "原始列表顺序，原厂 AV 重排后才分配预设槽号")
            value("$key.strength", "$title 强度原值", strength, detail = "导航预设排序依据，非实测信号")
        }
    }

    private fun strings(p: Parcel,key: String,title: String) {
        val n=p.number()
        require(n in -1..1024)
        value("$key.size","$title 数量",n.takeIf { it>=0 })
        repeat(n.coerceAtLeast(0)) { i ->
            value("$key.$i","$title [$i]",p.string16())
        }
    }
    private fun masked(v: String?): String? = v?.takeIf { it.isNotBlank() }?.let {
        if (it.length>5) "••••"+it.takeLast(4) else "••••"
    }
    private fun wifiDevices(p: Parcel, countRegistered: Boolean) {
        val n=p.length()
        value("size","数量",n.takeIf { it>=0 })
        var registeredApEntries: Int? = 0.takeIf { countRegistered && n >= 0 }
        repeat(n.coerceAtLeast(0)) { i ->
            val tag=p.number()
            if (tag!=-1) {
                require(tag==4 && p.string16()=="com.mitsubishielectric.ada.appservice.wifi.WifiDeviceData")
                fun field(k: String,v: Any?)=value("$i.$k","设备 $i $k",v)
                val deviceType = p.number()
                field("deviceType",deviceType)
                field("connectingDevice",p.number())
                field("name",p.hiddenString16())
                for (key in listOf("apSecurityType","apRadioLevel","directRadioLevel","apStatus","directStatus",
                        "apNetId","directNetId")) field(key,p.number())
                val apRegistered = p.number()
                field("apRegistered",apRegistered)

                registeredApEntries = registeredApEntries?.takeIf { deviceType == 0 }?.let { count ->
                    when (apRegistered) {
                        1, 2 -> count + 1
                        -1, 0 -> count
                        else -> null
                    }
                }
                field("directRegistered",p.number())
                field("mac",masked(p.string16()))
                field("priority",p.number())
            } else registeredApEntries = null
        }
        registeredApEntries?.let {
            value("registeredApEntries","有登记标记的 AP 缓存条目数",it,
                detail="本次合并缓存的条目数，非保存网络总数、唯一设备数或联网状态",cachedValue=true)
        }
    }
    private fun callInfo(p: Parcel,i: Int) {
        value("$i.reference","槽 $i 编号",p.number())
        value("$i.status","槽 $i 状态",p.number())
        p.string16(false)
        p.string16(false)
        value("$i.emergency","槽 $i 紧急状态",p.number())
        p.string16(false)
        value("$i.start","槽 $i 起始时刻原值",p.longValue())
    }
    private fun bondedDevice(p: Parcel,field: (String,Any?)->Unit) {
        fun hiddenId() = "已遮罩".takeIf { !p.string16().isNullOrBlank() }
        field("address",hiddenId())
        field("name",p.hiddenString16())
        for (k in listOf("uuid","eirUuid")) {
            val len=p.length()
            field("$k.size",len.takeIf { it>=0 })
            repeat(len.coerceAtLeast(0)) { j ->
                p.boundedString16(true)?.let {
                    require(it=="android.os.ParcelUuid")
                    val uuid = java.util.UUID(p.longValue(),p.longValue())
                    field("$k.$j",if (uuid in BondedServices.allowed) uuid else "已遮罩")
                }
            }
        }
        field("bondState",p.number())
        p.skip(8)
        field("pairedTime","已遮罩")
        field("vendorId",hiddenId())
    }


    private object BondedServices {
        val allowed = arrayOf("1103","110a","110b","1108","1112","111e","111f").mapTo(HashSet<java.util.UUID>()) {
            java.util.UUID.fromString("0000$it-0000-1000-8000-00805f9b34fb")
        }
    }

    private inline fun presetFields(p: Parcel, field: (String, Any?) -> Unit) {
        require(p.boundedString16(true) == mediaPackage+"PresetChannel")
        field("number", p.number())
        field("frequency", p.number())
        field("strength", p.doubleValue())
        field("name", p.hiddenString16())
        field("nameSub", p.hiddenString16())
        field("ensembleId", p.number())
        field("serviceId", p.number())
        field("componentId", p.number())
        field("multicastNo", p.number())
        field("callSignType", p.number())
        field("callSign", p.hiddenString16())
        field("TP", p.bool())
        field("shortForm", p.hiddenString16())
    }

    private fun typed(p: Parcel,kind: String,stationSelector: Int? = null) {
        val areaPreset = stationSelector == 44 || stationSelector == 144
        val n=p.length()
        value("size","数量",n.takeIf { it>=0 }, detail = if (areaPreset)
            "原厂初始化 FM 12 槽、AM 6 槽，含未填充的位置" else "")
        repeat(n.coerceAtLeast(0)) { i ->
            if (p.bool()) {
                fun field(k: String,v: Any?)=value("$i.$k","[$i] $k",v)
                if (kind=="MAIL_ACCOUNTS" || kind=="FOLDERS") {
                    p.string16(false)
                    field("type",p.number())
                    if (kind=="FOLDERS") field("unread",p.number())
                } else if (kind=="HD_LIST") {
                    field("dsqm",p.real())
                    field("frequency",p.real())
                } else if (kind=="RDS_LIST") {
                    for (k in listOf("countryCode","extCountryCode","ltn","sid","ltnbe","encid","frequency","strength")) field(k,p.number())
                } else if (kind=="CALL_LIST") {
                    callInfo(p,i)
                } else if (kind=="STATIONS") {
                    val type=p.number()
                    val flag=p.bool()

                    require(type==stationSelector?.rem(100) && (type==6 || type==44) && !flag)
                    field("type",type)
                    field("flag", false)
                    field("termFlag",p.bool())
                    val tag=p.number()
                    if (tag == -1) {
                        field("item",null)
                        return@repeat
                    }
                    require(tag==4)
                    if (type==6) p.readStation(reportPresence = true, emit = ::field)
                    else presetFields(p) { k, v ->
                        when {
                            areaPreset && k == "frequency" && v is Int -> value("$i.$k", "[$i] 区域预设频率",
                                v, "kHz".takeIf { v > 0 }, detail = when {
                                    v == 0 -> "与原厂空槽初值相同"
                                    v > 0 -> "AV 已重排的预设槽位，非当前接收频率"
                                    else -> "预设频率未确认"
                                })
                            areaPreset && k == "strength" -> value("$i.$k", "[$i] 区域预设强度", v,
                                detail = "预设排序原值，空槽也可能为 0，非实测信号")
                            else -> field(k, v)
                        }
                    }
                } else if (kind=="APP_SEQUENCE" || kind=="MIRROR_SEQUENCE") {
                    field("id",p.number())
                    field("date",p.string16())
                    field("error",p.bool())
                    field("event",p.string16())
                    if (kind=="APP_SEQUENCE") {
                        field("parameter",p.string16())
                        field("dateInt",p.number())
                    } else {
                        val parameter=p.string16()
                        field("hasParameter",!parameter.isNullOrEmpty())


                        if (parameter!=null) for (match in Regex("""(?:^| )(enable|timeCheck|timeOut) = (true|false|-?[0-9]{1,12})(?= |$)""").findAll(parameter))
                            field(match.groupValues[1],match.groupValues[2])
                    }
                } else if (kind=="APP_PHONES" || kind=="MIRROR_PHONES") {
                    field("id",p.number())
                    field("date",p.string16())
                    field("maker",p.string16())
                    field("model",p.string16())
                    field("serial",p.hiddenString16())
                    if(kind=="APP_PHONES") for (k in listOf("dateInt","makerInt","modelInt")) field(k,p.number())
                } else if (kind=="HARD_HISTORY" || kind=="ACC_HISTORY") {
                    field("date",p.string16())
                    if (kind=="HARD_HISTORY") {
                        field("errorCode",p.number())
                        field("explanation",p.string16())
                        field("index",p.number())
                        field("errorInfo",p.string16())
                    } else {
                        field("acc",p.number())
                        field("index",p.number())
                    }
                } else if (kind=="REPORTS") {
                    field("date",p.longValue())
                    field("type",p.number())
                    field("retries",p.number())
                    field("phase",p.string16())
                    field("error",p.string16())
                } else if (kind=="BUNDLES") {
                    field("path",p.string16())
                    field("port",p.number())
                    field("name",p.string16())
                    strings(p,"$i.compatible","[$i] 兼容版本")
                    strings(p,"$i.parts","[$i] 兼容部件")
                    field("version",p.string16())
                    field("master",p.string16())
                    field("compatibleState",p.number())
                    field("selectState",p.number())
                } else if (kind=="ERROR_LIST") {
                    field("source",p.number())
                    field("error",p.number())
                    field("status",p.number())
                } else if (kind=="MODELS") {
                    field("modelCode",p.string16())
                    field("vehicleModel",p.string16())
                    field("comment",p.string16())
                } else if (kind=="BT_DEVICES") {
                    bondedDevice(p) { k,v -> field(k,v) }
                } else if (kind=="AA_DEVICES") {
                    field("serial",p.hiddenString16())
                    field("address",p.hiddenString16())
                    field("caution",p.number())
                    field("mode",p.number())
                    field("connectionFlag",p.number())
                    field("pairingName",p.hiddenString16())
                } else if (kind=="XM") {


                    value("titlePresent.$i","SXM 标题非空 $i",p.hiddenString16()!=null)
                    value("valuePresent.$i","SXM 内容非空 $i",p.hiddenString16()!=null)
                } else device(p,i)
            }
        }
    }
    private fun device(p: Parcel,i: Int) {
        val key="device.$i"
        val name="设备 "+(i+1)
        fun field(k: String,n: String,v: Any?)=value("$key.$k","$name $n",v)
        fun detail(k: String,n: String) {
            field("$k.media",n+"媒体设备号",p.number())
            field("$k.type",n+"类型",p.number())
            field("$k.status",n+"状态",p.number())
        }
        field("device","类别",p.number())
        field("id","内部编号",p.number())
        field("serial","序列号（遮罩）",p.hiddenString16())
        field("state","连接",p.number())
        p.string16()?.let { require(it==mediaPackage+"DeviceDetailInfo"); detail("physical","物理设备") }
        val n=p.length()
        require(n<=32)
        repeat(n.coerceAtLeast(0)) { j -> if (p.bool()) detail("logical.$j","逻辑设备 $j ") }
        field("transport","传输方式",p.number())
        field("name","设备名",p.hiddenString16())
        field("usb","USB 端口",p.number())
        field("ipod","iPod 播放目标",p.bool())
        field("authentication","认证状态",p.bool())
        field("local","本地音乐库状态",p.number())
        field("radio","广播数据库状态",p.number())
    }
    private fun wifi(p: Parcel) {
        val n=p.length()
        if (n<0) { value("","",null); return }
        require(n<=2)
        repeat(n) {
            require(p.number()==0)
            val k=p.string16()
            require(k=="WIFI_MODULE_MAC" || k=="WIFI_MODULE_IP")
            val tag=p.number()
            require(tag==0 || tag == -1)
            val v = when {
                tag == -1 -> null
                k == "WIFI_MODULE_MAC" -> masked(p.string16())
                else -> p.hiddenString16()
            }
            value(k, k, v)
        }
        if (n==0) value("","",null)
    }
    private fun radio(p: Parcel, requestedBand: Int? = null) {

        val status=p.number()
        val band=p.number()
        val frequency=p.number()
        val blank=status==0 && band==0 && frequency==0
        val radioBand=band==0 || band==1 || band==11
        val state=when {
            radioBand -> TunerDecoder.radioStatus(status)?.name
            band==14 -> TunerDecoder.dabStatus(status)?.name
            else -> null
        }
        value("0","状态",status,detail=if (blank) "状态、波段及频率均为零，可为默认值" else state.orEmpty())
        val passiveRadio = id == "hu.av.1.event.3" || id == "hu.av.3.event.3"
        value("1","波段",band.takeUnless { passiveRadio && blank },detail=when {
            passiveRadio && blank -> "状态、波段及频率均为零，未报告有效波段"
            !blank && (radioBand || band==14) -> sourceTypes[band].orEmpty()
            else -> ""
        })


        val frequencyReport = passiveRadio ||
            (requestedBand == band && id == "hu.av.29.$requestedBand")
        val normalFrequency = frequencyReport && radioBand && status == TunerDecoder.RadioStatus.NORMAL.code
        val frequencyUnit = if (normalFrequency && TunerDecoder.displayableFrequency(band,frequency)) "kHz" else null
        value("2", if (frequencyUnit != null) "频率" else "频率原码",
            frequency.takeUnless { frequencyReport && blank }, unit=frequencyUnit,
            invalid=normalFrequency && frequencyUnit == null)
        value("3","预设",p.number())
        value("indicator","立体声指示原值",p.bool(),detail="仅用于 FM 图标，不能确认实际声道")

        value("name","名称",p.hiddenString16())

        value("scan","扫描指示原值",p.bool(),detail="默认值为 false，不足以确认未扫描")
        value("text","电台文本指示原值",p.bool(),detail="默认值为 false，不代表没有广播文字")
        value("pty","PTY 组",p.number())
        listOf("iTune","TA","TP","TA 中断","新闻设置","新闻中断","警报中断","AF","REG","HD").forEachIndexed {
            i,n -> value("flag.$i",n,p.bool())
        }
        value("rds","RDS",p.number())
        parameter(p, mediaPackage+"DabInfo", "DAB 信息对象存在")
        value("channel","HD 子频道",p.number())
        val digital=p.number()
        val indicator=if (band in 0..1 && frequency>0 && status==TunerDecoder.RadioStatus.NORMAL.code)
            when (digital) {
                0 -> "无输出指示"
                1 -> "数据指示"
                2 -> "音频指示"
                3 -> "数据及音频指示"
                else -> ""
            } else ""
        value("digital","数字广播状态",digital,detail=indicator)

        val sports = p.bool()
        value("hd.0","体育模式指示原值",sports,detail="数字广播体育图标，不表示节目分类")
        value("hd.1","广播附图更新指示原值",p.bool(),
            detail="HD Artist Experience 更新提示，不证明图片已收到或艺人文字变化；未置位也不能判定无图")
        val updating = p.bool()
        value("hd.2","列表更新",updating)
        val mps = p.bool()
        value("hd.3","MPS",mps)
        val sps = p.vector(true)
        value("sps","SPS",sps)

        val programs = if (band == 0 && status == TunerDecoder.RadioStatus.NORMAL.code &&
            frequency > 65535 && frequency % 10 == 0 && frequency / 10 < 65535 &&
            !updating && digital in 0..3 && (digital == 3 || sports)) {
            sps?.split(',')?.takeIf { it.size == 7 }?.let { flags ->
                buildString {
                    if (mps) append("MPS")
                    flags.forEachIndexed { index, flag ->
                        if (flag == "true") {
                            if (isNotEmpty()) append('、')
                            append("SPS").append(index + 1)
                        }
                    }
                }.ifEmpty { "未置位" }
            }
        } else null
        value("hd.programs","FM HD 节目公告",programs,detail="仅为同帧指示位，不代表正在收听或可以切换")
        value("short","电台短名",p.hiddenString16())
        value("tag","标签状态",p.bool())
        listOf("电台","标题","艺人","专辑","风格").forEachIndexed { i,n -> value("psd.$i",n,p.hiddenString16()) }
        value("range","波段范围",p.number())
        value("ps","PS 设置",p.number())
        value("auto","自动接收",p.number())
        value("vics","VICS 更新",p.bool())
        value("tmc","RDS-TMC 更新",p.bool())


        fun references(key: String, title: String) {
            val size = p.length()
            value(key, title + "引用", p.vector(false, size))
            value("$key.size", title + "引用槽位数", size.takeIf { it >= 0 },
                detail="本次广播状态内的引用数量，不表示已获取图片")
        }
        references("art","封面")
        val count = p.length()
        value("artCount","ArtworkInfo 记录槽位数",count.takeIf { it >= 0 })
        var entries = 0
        repeat(count.coerceAtLeast(0)) { i ->
            if (p.bool()) {
                entries++
                for (k in listOf("mimeHash","band","frequency","multicastNo","dataType","lotId"))
                    value("art.$i.$k","封面 $i $k",p.number())
            } else value("art.$i","封面 $i",null)
        }
        value("art.entries","非空封面记录数",entries.takeIf { count >= 0 })
        references("image","主图")
        references("logo","台标")
        val blend = p.number()
        value("blend","混合模式",blend,detail=if (band in 0..1 && frequency>0 &&
            status==TunerDecoder.RadioStatus.NORMAL.code) TunerDecoder.blend(blend)?.name.orEmpty() else "")
        value("hdfm","HD FM",p.bool())
        value("hdam","HD AM",p.bool())
        value("area","区域预设标志",p.bool(),detail = if (band in 0..1)
            "AV 的区域预设显示开关，选项 25 为 0 时置位，不能确认导航端可用或列表已填充" else "")
        value("pi","PI 码",p.number())
        value("diag","广播诊断模式",p.number())
        listOf("支持波段切换","支持 DAB TA","DAB TA 中断","DAB 警报中断","DAB TP 中断").forEachIndexed {
            i,n -> value("dab.$i",n,p.bool())
        }
    }

    private fun media(p: Parcel, hasObject: Boolean = true, claimedType: Int? = null) {
        if (!hasObject) {
            value("payloadPresent","媒体数据对象存在",false,detail="服务未提供显示对象")
            return
        }
        val type=p.number()
        value("type","音源类型",type,detail=sourceTypes[type] ?: "")
        val tag=p.number()
        if (tag == -1) {
            value("payloadPresent","媒体数据对象存在",false,detail="显示对象未附媒体数据")
            return
        }
        require(tag==4)
        val expected=when(type) {
            0,1,11,14,21,22,23,24,83,84 -> "AvRadioStatus"
            2,10,19 -> "DataInfo"
            15,16,17,18 -> "DiscInfo"
            27,224,225 -> "PandoraInfo"
            35 -> "DtvInfo"
            40 -> "IpodInfo"
            42 -> "XmInfo"
            44 -> "CarPlayInfo"
            45 -> "AndroidAutoInfo"
            else -> throw IllegalArgumentException("Unknown DisplayData")
        }
        val className = p.boundedString16(true)

        val compatibleCarPlay = type == 44 && claimedType == 44 && className == mediaPackage+"IpodInfo"
        require(compatibleCarPlay || className == mediaPackage+expected)
        val cls = if (compatibleCarPlay) "IpodInfo" else expected
        val btDisplayEvent = type == 19 && (id == "hu.av.1.event.15" || id == "hu.av.3.event.15")
        if (btDisplayEvent) require(claimedType == type)
        when(cls) {
            "AvRadioStatus" -> radio(p)
            "IpodInfo","CarPlayInfo" -> apple(p,cls=="IpodInfo",compatibleCarPlay)
            "DiscInfo" -> disc(p)
            else -> if (!btDisplayEvent || !bluetoothBrowsingNotice(p))
                flat(p,cls,type,usbMusicMetadata=type==2 && claimedType==2)
        }
        value("payloadPresent","媒体数据对象存在",true,detail="仅表示对象存在，不表示正在播放")
    }

    private fun bluetoothBrowsingNotice(p: Parcel): Boolean {
        val start = p.dataPosition()
        var browsing = false


        for (entry in requireNotNull(mediaSchemas["DataInfo"])) {
            when {
                entry == "Boolean:UpdateBrowsingStatus" -> {
                    browsing = p.bool()
                    if (!browsing) {
                        p.setDataPosition(start)
                        return false
                    }
                }
                entry.startsWith("Int:") -> p.skip(4)
                entry.startsWith("String:") -> p.boundedString16(false)
                entry.startsWith("Boolean:") -> p.bool()
                else -> throw IllegalArgumentException("Unexpected DataInfo field")
            }
        }
        require(browsing)
        value("UpdateBrowsingStatus", "蓝牙浏览状态更新", true, detail = "仅浏览状态通知，不是新曲目回报")
        return true
    }


    private fun playbackMode(key: String, code: Int, apple: Boolean = false) {
        val known=if (apple) code==0 || code==1 || code==4 || code in 7..11 else code in 0..6
        value(key,"播放模式",code,detail=if (!known) "" else when (code) {
            0 -> "未指定特殊模式或已取消"
            1 -> "单曲重复"
            2 -> "文件夹重复"
            3 -> "文件夹随机"
            4 -> "全部随机"
            5 -> "曲目扫描"
            6 -> "文件夹扫描"
            7 -> "专辑随机"
            8 -> "曲目随机与单曲重复"
            9 -> "专辑随机与单曲重复"
            10 -> "全部重复"
            11 -> "全部随机与全部重复"
            else -> ""
        })
    }
    private fun disc(p: Parcel) {
        value("disc","光盘状态",p.number())
        val mediaInfo=p.number()
        value("info","介质信息",mediaInfo)
        playbackMode("mode",p.number())
        val sub=p.number()
        value("sub","光盘数据类型",sub)

        require(sub == 0 || sub in 15..17)
        if (sub != 0) {
            val kind=listOf("CddaInfo","DataInfo","DvdInfo")[sub-15]
            require(p.boundedString16(true)==mediaPackage+kind)
            flat(p,kind,discMediaInfo=mediaInfo)
        }
        value("discPayloadPresent", "光盘子对象存在", sub != 0)
        val channels = BooleanArray(6) { p.bool() }

        val channelNote = when {
            sub != 17 || (mediaInfo != 10 && mediaInfo != 15) -> "不确认此介质的声道配置"
            channels.none { it } -> "盘片声道位全零，可能是未初始化或未报告"
            else -> "盘片声道指示，不代表扬声器接线或当前输出"
        }
        listOf("中置","低音","左前","右前","左后","右后").forEachIndexed { i,name ->
            value("ch.$i", "$name 声道指示", channels[i], detail=channelNote)
        }
    }
    private fun flat(p: Parcel,kind: String, mediaType: Int? = null, discMediaInfo: Int? = null,
                     usbMusicMetadata: Boolean = false) {
        val schema=requireNotNull(mediaSchemas[kind])
        val projection = kind=="AndroidAutoInfo"
        var mediaState: Int? = null
        var repeatMedia: Boolean? = null
        for (entry in schema) {
            val name=entry.substringAfter(':')
            val title=when(name) {
                "TrackName" -> "曲目"
                "AlbumName" -> "专辑"
                "ArtistName" -> "艺人"
                "TrackNo" -> "曲目编号"
                "Duration","TotalPlaytime" -> "总时长原值"
                "CurrentPlayTime" -> "当前播放时间原值"
                "PlaylistName" -> "播放列表"
                "ChannelName" -> "频道名"
                "StationName" -> "电台名"
                "MediaState" -> "投屏媒体状态"
                "MediaSource" -> "媒体来源（遮罩）"
                "Shuffle" -> "随机播放"
                "Repeat" -> "重复"
                "RepeatOne" -> "单曲重复"
                "TitleName" -> "标题"
                "CaptionIndicator" -> "字幕指示"
                "CaptionType" -> "字幕类型"
                "Caption" -> "字幕状态原值"
                "CaptionCode" -> "字幕代码"
                "CaptionStreamMax" -> "字幕流上限"
                "CaptionstreamNo" -> "字幕流编号"
                "InitialCaptionLang" -> "初始字幕语言代码"
                "AudioStreamMax" -> "音轨上限"
                "AudioStreamNo" -> "音轨编号"
                "AudioLangCode" -> "音轨语言代码"
                "AudioStreamType" -> "音轨类型"
                "AudioAttr" -> "音频格式原码"
                "SamplingFrequency" -> "采样率原码"
                "SamplingBitRate" -> "采样位深原码"
                "InitialAudioLang" -> "初始音轨语言代码"
                else -> name
            }

            val favorite=kind=="XmInfo" && name.startsWith("SportsFlashFavarite")
            when(entry.substringBefore(':')) {
                "Int" -> if (favorite) {
                    p.skip(4)
                    value(name,title,"已遮罩")
                } else if (name=="Duration" && kind=="DataInfo" && (mediaType==2 || mediaType==10)) {

                    val duration=p.number()
                    if (duration>0) value(name,"总时长",duration,"ms")
                    else value(name,title,duration,detail="未取得有效媒体时长")
                } else if (kind=="CddaInfo" && (name=="TrackNo" || name=="TrackNum")) {

                    val raw=p.number()
                    value(name, if (name=="TrackNo") "光盘曲号" else "光盘曲数", raw.takeIf { it > 0 },
                        detail=if (raw <= 0) "未确认有效曲目，原值 $raw" else "")
                } else if (projection && name=="MediaState") {

                    val raw = p.number()
                    mediaState = raw.takeIf { it in 1..3 }
                    value(name, title, mediaState, detail = when (raw) {
                        1 -> "停止或初始缓存，不能确认实际播放状态"
                        2 -> "媒体来源最后报告播放，不代表车机当前音源"
                        3 -> "媒体来源最后报告暂停，不代表车机当前音源"
                        else -> "未识别的媒体状态原码 $raw"
                    }, cachedValue = true)
                } else if (projection && (name=="CurrentPlayTime" || name=="TotalPlaytime")) {

                    mediaTime(name, p.number(), "s", position = name=="CurrentPlayTime")
                } else if (kind=="DvdInfo" && dvdAudioField(p,name,title,discMediaInfo)) {

                } else if (usbMusicMetadata && kind=="DataInfo" && name=="ID3TagVersion") {

                    val raw=p.number()
                    val format=VehicleDecoder.id3Format(raw)
                    value(name,"ID3 标签格式原码",raw)
                    value("metadata.id3Format","ID3 标签格式",format?.name,detail=if (format == null)
                        "未取得已识别的格式，不能确认文件无标签" else "${format.label}，不代表文件的音频编码")
                } else if (kind=="DataInfo" && name=="AudioAttr" && (mediaType==2 || mediaType==10)) {
                    val raw=p.number()

                    val hint=if (raw==2 || raw==6 || raw==8) "仅按文件扩展名判断：" + VehicleDecoder.audioAttribute(raw)?.name else ""
                    value(name,title,raw,detail=hint)
                } else if (kind=="DataInfo" && name=="TrickPlay") playbackMode(name,p.number())
                else value(name,title,p.number())
                "String" -> value(name,title,if (projection) p.hiddenString16() else when (name) {
                    "TrackName", "AlbumName", "ArtistName", "StationName" ->
                        if (!showMediaText && (kind == "DataInfo" || kind == "CddaInfo" || kind == "PandoraInfo"))
                            p.hiddenString16() else p.string16()
                    "FileName", "FolderName", "DeviceName", "PlaylistName",
                    "ChGraphicFourImagePath", "ChGraphicBackImagePath",
                    "ChGraphicFourImageName", "ChGraphicBackImageName" -> p.hiddenString16()
                    else -> p.string16()
                })
                "Boolean" -> {
                    val raw = p.bool()
                    if (!projection) value(name,title,raw)
                    else {

                        val reported = mediaState == 2 || mediaState == 3
                        val note = if (reported) "来源最后上报的设置，不代表车机当前音源"
                            else "停止、初始或未知状态下无法确认设置"
                        value(name,title,raw.takeIf { reported },detail=note,cachedValue=true)
                        if (name=="Repeat") repeatMedia=raw
                        if (name=="RepeatOne") {
                            val repeat = repeatMedia

                            val mode = if (!reported || repeat == null) null else when {
                                raw -> "ONE"
                                repeat -> "REPEAT"
                                else -> "OFF"
                            }
                            value("repeatMode","重复模式",mode,detail=note,cachedValue=true)
                        }
                    }
                }
                "Long" -> value(name,title,p.longValue())
                "Masked" -> value(name,title,p.hiddenString16())
                "IntArray" -> if (favorite) {
                    val slots=p.length()
                    if (slots>0) p.skip(slots*4)
                    val label=if (name.endsWith("LeagueId")) "联赛" else "球队"
                    value("$name.slots","${label}编号槽位数",slots.takeIf { it>=0 },detail="非收藏数")
                } else value(name,title,p.vector(false))
                "BooleanArray" -> value(name,title,p.vector(true))
                "Parcelable" -> sports(p)
                else -> throw IllegalArgumentException("Unknown media type")
            }
        }
    }


    private fun dvdAudioField(p: Parcel, key: String, title: String, mediaInfo: Int?): Boolean {
        val allowed = when (key) {
            "AudioLangCode" -> mediaInfo == 10
            "AudioStreamType" -> mediaInfo == 15
            "AudioAttr", "SamplingFrequency", "SamplingBitRate", "AudioStreamNo", "AudioStreamMax" ->
                mediaInfo == 10 || mediaInfo == 15
            else -> return false
        }
        val raw = p.number()
        val note = when {
            !allowed -> "本介质无已确认的对应音轨字段，缓存原值 $raw"
            key == "AudioStreamType" -> "对象未序列化解码设备，仅保留原码，不确认声道"
            key == "AudioStreamMax" -> "原厂构造的指示原码，不代表音轨数量"
            else -> "DVD 显示对象缓存，非当前音轨确认"
        }
        value(key,title,raw.takeIf { allowed },detail=note,cachedValue=true)
        if (allowed) when (key) {
            "AudioAttr" -> value("audio.codec","音频编码",
                VehicleDecoder.audioAttribute(raw)?.takeUnless { it == VehicleDecoder.AudioAttribute.UNKNOWN }?.name,
                detail=note,cachedValue=true)
            "SamplingFrequency" -> value("audio.sampleRateHz","音频采样率",VehicleDecoder.discSampleRateHz(raw),"Hz",
                detail=note,cachedValue=true)
            "SamplingBitRate" -> value("audio.bitDepthBits","音频采样位深",VehicleDecoder.discBitDepth(raw),"bit",
                detail=note,cachedValue=true)
        }
        return true
    }

    private fun sports(p: Parcel) {
        val cls=p.boundedString16(true)
        value("sports.present","赛事信息对象存在",cls != null)
        if (cls == null) return
        require(cls==mediaPackage+"XmSportsFlashList")
        value("sports.channel","赛事频道编号",p.number())
        fun color(prefix: String) {
            for (k in listOf("red","green","blue")) value("sports.$prefix.$k","$prefix $k",p.number())
        }
        for (slot in listOf("channelLogo","backgroundImg")) {
            val imageClass=p.boundedString16(true)
            value("sports.$slot.present","$slot 存在",imageClass!=null)
            if (imageClass==null) continue
            require(imageClass==mediaPackage+"XmImageData")
            for (k in listOf("fileName","filePath")) value("sports.$slot.$k","$slot $k",p.hiddenString16())
            for (k in listOf("format","type")) value("sports.$slot.$k","$slot $k",p.number())
            val colorClass = p.boundedString16(true)
            value("sports.$slot.color.present","$slot 颜色对象存在",colorClass != null)
            if (colorClass != null) {
                require(colorClass == mediaPackage+"XmImageColor")
                color("$slot.color")
            }
            value("sports.$slot.lineSize","$slot lineSize",p.longValue())
            val count=p.length()
            value("sports.$slot.lineColors","$slot 颜色槽位数",count.takeIf { it>=0 })
            var entries = 0
            repeat(count.coerceAtLeast(0)) { i ->
                val tag=p.number()
                if (tag!=-1) {
                    require(tag==4 && p.boundedString16(true)==mediaPackage+"XmImageColor")
                    entries++
                    color("$slot.line.$i")
                }
            }
            value("sports.$slot.lineEntries","$slot 非空颜色记录数",entries.takeIf { count >= 0 })
        }
        listOf("赛事频道","主队","客队","联盟").forEachIndexed { i,n -> value("sports.$i",n,p.string16()) }
        value("sports.service","赛事服务号",p.number())
        value("sports.event","赛事事件号",p.longValue())
        for (k in listOf("leagueNameAbbrev","teamNameAbbrev","teamNickname","homeTeamNickname","awayTeamNickname"))
            value("sports.$k",k,p.string16())
    }
    private fun mediaTime(key: String, raw: Int, unit: String, position: Boolean) {

        val good = raw > 0 && raw < Int.MAX_VALUE
        value(key, if (position) "播放位置缓存" else "媒体时长", raw.takeIf { good }, unit,
            detail = when {
                !good -> "无法确认有效时间，保留原值 $raw，零也可能是初始值"
                position -> "可能沿用上一次曲目，不代表当前播放进度"
                else -> "媒体元数据，不表示正在播放"
            }, cachedValue = position)
    }

    private fun apple(p: Parcel,ipod: Boolean,compatibleCarPlay: Boolean) {
        value("status","状态",p.number(),cachedValue=compatibleCarPlay)
        fun pair(k: String,title: String) {
            value(k,title,if (!showMediaText || compatibleCarPlay || k=="list") p.hiddenString16() else p.string16())
            if (compatibleCarPlay) p.skip(4)
            else value("$k.no",title+"编号",p.number())
        }
        pair("track","曲目")
        pair("album","专辑")
        pair("artist","艺人")
        playbackMode("trick",p.number(),apple=true)
        val current = p.number()
        val total = p.number()
        if (compatibleCarPlay) {
            val note = "来源 44 的媒体缓存，单位未确认，不表示当前进度"
            value("current","播放位置缓存原码",current.takeIf { it > 0 },detail=note,cachedValue=true)
            value("total","时长缓存原码",total.takeIf { it > 0 },detail=note,cachedValue=true)
        } else if (ipod) {

            mediaTime("current", current, "ms", position = true)
            mediaTime("total", total, "ms", position = false)
        } else {
            value("current","当前播放时间原值",current)
            value("total","总时长原值",total)
        }
        pair("list","播放列表")
        pair("composer","作曲")
        pair("genre","流派")
        if (compatibleCarPlay) p.skip(8)
        else value("date","日期",p.longValue().takeUnless { it == -1L },"Unix ms")
        pair("podcast","播客")
        pair("author","作者")
        val category=p.number()
        value("category","对象类型",category,detail=when (category) {
            0 -> "曲目"
            1 -> "单集"
            2 -> "有声书"
            3 -> "广播"
            255 -> "其他或默认值"
            else -> ""
        })

        val playType = p.number()
        val selection = when {
            playType == 255 -> "未指定"
            !ipod || compatibleCarPlay -> ""
            else -> when (playType) {
                0 -> "曲目"
                7 -> "歌曲"
                9 -> "流派"
                10 -> "播客"
                11 -> "单集"
                12 -> "作曲者"
                13 -> "有声书"
                14 -> "艺人"
                21 -> "媒体设备"
                27 -> "播放列表曲目"
                else -> ""
            }
        }
        value("playType",if (ipod && !compatibleCarPlay) "上次选择类型" else "播放类型原码",playType,detail=selection)

        val params=p.length()
        val keys = if (params > 1) HashSet<Int>() else null
        repeat(params.coerceAtLeast(0)) { i ->
            val key=p.number()
            require(keys == null || keys.add(key))
            if (compatibleCarPlay) p.string16(false) else {
                value("param.$i.key","播放参数 $i 编号",key)
                value("param.$i.value","播放参数 $i 值",p.hiddenString16())
            }
        }
        value("params.present","播放参数表存在",params >= 0)
        value("params","播放参数数量",params.takeUnless { it == -1 })
        value("artwork","有封面",p.bool())
        if (ipod) value("change","封面改变",p.bool())
        value("station","电台名",if (!showMediaText || compatibleCarPlay) p.hiddenString16() else p.string16())
    }
}
