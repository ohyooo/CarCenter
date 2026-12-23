
package com.ohyooo.my16ada.sdk.headunit

import android.os.Parcel


private val unitDestinationCodes = arrayOf(
    "KA", "KJ", "KU", "KQ", "KH", "KL", "KC", "KX", "FO", "KD", "ID", "KZ",
    "KS", "MA", "IN", "PH", "VT", "KUB", "KUC", "KE", "KG", "TR", "KR", "KM",
    "KP", "KPA", "KK", "KKC", "KYG", "KYA", "KYE", "KN", "PA", "KPP", "KY", "KB"
)

internal typealias UnitFieldSink = (String, String, Any?, String) -> Unit

internal fun decodeUnitWallpaperEditReport(p: Parcel, emit: UnitFieldSink) {
    val raw = p.number()
    emit("0", "", raw, "")
    val report = when (raw) {
        0 -> "REPORTED_COMPLETE"
        1 -> "REPORTED_ERROR"
        else -> null
    }
    if (report != null) emit("editReport", "壁纸编辑器结果通知", report,
        "原厂编辑器报告，不指明操作或文件，不证明壁纸已应用")
}

internal fun decodeUnitMenuColorVariation(p: Parcel, emit: UnitFieldSink) {
    val raw = p.number()
    emit("0", "", raw, "")
    val theme = when (raw) {
        0, 5 -> "BLUE"
        1 -> "RED"
        2 -> "AMBER"
        3 -> "VIOLET"
        4 -> "BLUE_GREEN"
        else -> null
    }
    emit("menuTheme", "中控菜单配色", theme,
        if (theme == null) "原码未对应已知菜单主题" else "原厂中控菜单配色通知，不代表实际显示颜色")
}

internal fun decodeUnitMeterColorVariation(p: Parcel, emit: UnitFieldSink) {
    val raw = p.number()
    emit("0", "", raw, "")
    val scheme = when (raw) {
        0 -> "RED"
        1 -> "BLUE"
        2 -> "BLUE_VARIANT"
        3 -> "AMBER"
        else -> null
    }
    emit("colorScheme", "仪表配色方案", scheme,
        when {
            raw == 2 -> "原厂纯蓝与蓝绿共用码；仅为配色设置通知"
            scheme != null -> "原厂配色设置通知，不代表实际显示颜色"
            else -> "未识别配色码；原码保留"
        })
}

internal fun decodeUnitDestinationNotice(p: Parcel, layout: String, emit: UnitFieldSink) {
    require(layout == "I" && p.dataAvail() == 4)
    val raw = p.number()
    emit("0", "目标市场代码", raw, unitDestinationCodes.getOrNull(raw)
        ?.let { "原厂目标市场配置代号：$it；不是当前位置" }
        ?: "未识别的原厂目标市场配置代码")
}
