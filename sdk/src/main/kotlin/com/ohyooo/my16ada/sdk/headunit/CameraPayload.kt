
package com.ohyooo.my16ada.sdk.headunit

import android.os.Parcel


internal fun cameraRequest(p: Parcel, code: Int, arg: Int?) {
    when (code) {
        4, 27 -> require(arg != null && arg in 0..2)
        6, 32, 48, 140 -> { require(arg == null); return }
        8 -> require(arg == 0 || arg == 2)
        11, 34 -> require(arg != null && arg in 0..4)
        13 -> require(arg != null && (arg in 0..4 || arg == 6))
        14 -> require(arg == 2)
        30 -> require(arg == 2 || arg == 3 || arg == 11)
        38 -> require(arg == 0)
        else -> error("Unsupported camera read")
    }
    p.writeInt(1)
    p.writeInt(arg)
    if (code == 4 || code == 27 || code == 30) {
        p.writeInt(1)
        p.writeInt(0)
    }
    if (code == 4) p.writeInt(0)
}

internal fun cameraDetail(code: Int, key: String, value: Any?): String = when {
    code == 13 && key == "cameraState" -> when (value) {
        0 -> "服务报告已连接，可能来自缓存或连接历史，供电状态未知"
        1 -> "服务报告无连接，可能是初始值，供电状态未知"
        else -> ""
    }
    code == 14 && key == "viewMode" -> when (value) {
        0 -> "转角相机缓存视角为普通，也可能是初始值"
        2 -> "转角相机缓存视角为俯视"
        else -> ""
    }
    code == 25 && key == "displayMode" -> when (value) {
        0 -> "AV 报告熄屏模式，摄像头供电状态未知"
        1 -> "AV 报告日间显示模式"
        2 -> "AV 报告夜间显示模式"
        else -> ""
    }
    code == 34 && key == "CAMERA_PARKING_SENSOR" -> when (value) {
        0 -> "驻车传感器布局为普通画面"
        1 -> "驻车传感器布局为分屏，也可能是默认值"
        else -> ""
    }
    code == 94 && key == "status" -> when (value) {
        0 -> "原厂报告视角设置成功，未附视角或请求标识"
        -1 -> "原厂报告视角设置失败，未附视角或请求标识"
        else -> ""
    }
    code == 108 && key == "viewMode" -> when (value) {
        0 -> "诊断请求普通视角，未确认切换"
        1 -> "诊断请求广角，未确认切换"
        2 -> "诊断请求俯视，未确认切换"
        else -> ""
    }
    code == 169 && key == "viewMode" -> when (value) {
        1 -> "转角相机调整参数对应普通视角，当前视角未知"
        2 -> "转角相机调整参数对应俯视，当前视角未知"
        else -> ""
    }
    else -> ""
}

private const val CAM_CLASSES = "com.mitsubishielectric.ada.appservice.camera."
private val rearLines = arrayOf("leftSide", "rearmost", "secondRear", "thirdRear", "fourthRear", "rightSide")
private val cornerLines = arrayOf("side", "frontMost", "secondFront", "thirdFront")
private val cameraKeys = setOf(
    "CAMERA_PARKING_SENSOR", "CORNER_CAMERA_AUTO_SWITCH", "CORNER_CAMERA_CROSS_TRAFFIC_AUTO_SWITCH",
    "CORNER_CAMERA_GUIDELINE_SHOW", "DIST_GUIDE_STATUS", "FRONT_CAMERA_AUTO_SWITCH", "LANEWATCH_DISPLAY_TIME",
    "LANEWATCH_GUIDE_LINE", "LANEWATCH_TURN_SW", "MVCPA_CUSTOMIZE_1", "MVCPA_CUSTOMIZE_5", "MVCPA_CUSTOMIZE_RESET",
    "MVCPA_DISP_STATUS", "MVCPA_PA_ACT", "MVCPA_PA_CUSTOMIZE_1", "MVCPA_PA_CUSTOMIZE_2", "MVCPA_PA_CUSTOMIZE_3",
    "MVCPA_VOICE_INFO", "MVCPA_VOICE_REQ", "MVC_TACE_GUIDE_STATUS", "REAR_WIDE_CAMERA_DYNAMIC", "REAR_WIDE_CAMERA_STATIC"
)


private fun cameraSettings(p: Parcel, out: MutableMap<String, Any?>) {
    val bytes = p.number()
    require(bytes in 0..8192 && p.number() == ANDROID_BUNDLE_MAGIC && bytes == p.dataAvail())
    if (bytes == 0) {
        out["settings.count"] = 0
        return
    }
    val count = p.number()
    require(count in 0..cameraKeys.size)
    out["settings.count"] = count
    repeat(count) {
        require(p.number() == 0)
        val key = requireNotNull(p.string16())
        require(key in cameraKeys && key !in out && p.number() == 1)
        out[key] = p.number()
    }
}

internal fun cameraReply(p: Parcel, code: Int): Map<String, Any?> {
    val out = linkedMapOf<String, Any?>()
    val result = p.number()

    out[if (code == 30) "setting" else "status"] = result
    if (result < 0 && code != 140) {

        p.setDataPosition(p.dataSize())
        return out
    }
    fun named(type: String): Boolean {
        val actual = p.string16() ?: return false
        require(actual == type)
        return true
    }
    fun point(key: String, present: Boolean) {
        out["$key.x"] = if (present) p.number() else null
        out["$key.y"] = if (present) p.number() else null
    }
    fun lines(corner: Boolean, present: Boolean) {
        for (key in if (corner) cornerLines else rearLines) {
            val count = if (present) p.number() else -1
            require(count in -1..128)
            out["$key.count"] = count.takeIf { it >= 0 }
            for (index in 0 until count) point("$key.$index", p.bool())
        }
    }
    fun scalar(key: String) { out[key] = if (p.bool()) p.number() else null }
    when (code) {
        4 -> {
            scalar("guidelineMode")
            lines(false, p.bool())
        }
        6 -> {
            val present = p.bool()
            point("cautionPoint", present && named("android.graphics.Point"))
            out["cautionHeight"] = if (present) p.number() else null
        }
        8 -> lines(true, p.bool())
        11 -> point("startPoint", p.bool())
        13 -> scalar("cameraState")
        14 -> scalar("viewMode")
        27 -> point("guidelinePoint", p.bool() && named("android.graphics.Point"))
        30 -> Unit
        32 -> {
            val present = p.bool()
            out["dynamicToStatic"] = if (present) p.number() else null
            out["staticToDynamic"] = if (present) p.number() else null
        }
        34 -> if (p.bool()) cameraSettings(p, out) else out["settings.count"] = null
        38, 48 -> {
            val present = p.bool()
            out["guidelineMode"] = if (present && named(CAM_CLASSES + "GuidelineMode")) p.number() else null
            val adjustment = if (code == 48) "CornerCameraGuidelineAdjust" else "RearWideCameraGuidelineAdjust"
            lines(code == 48, present && named(CAM_CLASSES + adjustment))
        }
        140 -> {

            scalar("raw.cameraId")
            scalar("raw.cameraError")
        }
        else -> error("Unsupported camera reply")
    }
    require(p.dataAvail() == 0)
    return out
}


internal fun cameraEvent(p: Parcel, register: Int, code: Int): Map<String, Any?> {
    require(code == 1)
    val out = linkedMapOf<String, Any?>()
    when (register) {
        25 -> out["displayMode"] = p.number()
        94 -> out["status"] = p.number()
        108 -> out["viewMode"] = p.number()
        169 -> {
            out["responseCode"] = p.number()
            out["reg"] = p.number()
            out["viewMode"] = p.number()
            val present = p.bool()
            for (key in arrayOf("optimize", "horizontalZoom", "verticalZoom", "horizontalPoint", "verticalPoint")) {
                out[key] = if (present) p.number() else null
            }
        }
        else -> error("Unsupported camera listener")
    }
    require(p.dataAvail() == 0)
    return out
}
