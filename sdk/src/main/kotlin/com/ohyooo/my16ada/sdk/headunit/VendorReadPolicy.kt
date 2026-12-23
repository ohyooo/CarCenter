
package com.ohyooo.my16ada.sdk.headunit

import com.ohyooo.my16ada.sdk.audio.BluetoothListCounts










private val avSnapshots = setOf(
    5, 7, 13, 20, 22, 26, 52, 63, 66, 67, 71, 94, 96, 97, 113, 133, BluetoothListCounts.COUNT_QUERY, BluetoothListCounts.FILTERED_COUNT_QUERY, 142, 144, 147, 169,
    184, 203, 220, 222, 225, 227, 228, 229, 232
)
private val cachedQueryFormats = setOf(
    Format.NAVI, Format.ZONE, Format.LOCATION, Format.CONFIG, Format.RADIO, Format.MEDIA,
    Format.EXTRA, Format.ACURA_LOC, Format.EMERGENCY_LOC, Format.MIRROR_PHONES,
    Format.APP_PHONES, Format.REPORTS, Format.ACC_HISTORY, Format.HARD_HISTORY,
    Format.PRESETS, Format.PRESET_VERSION, Format.STATIONS, Format.SOUND
)
private val locationEvents = setOf("LOCATION", "NAVI", "ACURA_LOC", "EMERGENCY_LOC", "POI")
private val mixedEvents = setOf("PRESETS", "AA_TURN", "DEST")

internal fun Watch.needsLocation() = events.any { it.layout in locationEvents }

internal fun Query.needsLocation(arg: Int?) = when (format) {
    Format.ACURA_LOC, Format.EMERGENCY_LOC, Format.LOCATION, Format.NAVI -> true
    else -> method == "getUnitInformation" && (arg == 215 || arg == 216)
}

internal fun Query.includesLocation() = format == Format.PRESETS || method == "getPreferenceList" ||
    method == "getDisplayNameList" || method == "getDsssHistoryInfo"



private val cachedLayouts = setOf("POI", "NAVI", "LOCATION", "ZONE", "ACURA_LOC",
    "EMERGENCY_LOC", "PRESETS", "DTV", "RT_RADIO", "RT_DAB", "RT_DEBUG")

internal fun Event.includesLocation() = layout in mixedEvents ||
    (layout == "EXTRA" && method == "onDataUpdated")

internal val Event.cached: Boolean get() = layout in cachedLayouts




internal fun Query.isAdjustmentTable(endpoint: String) = endpoint == "av" && args.isNotEmpty() &&
    ((code == 106 && format == Format.COLOR) || (code == 117 && format == Format.TABLE))

internal fun Query.isCached(endpoint: String) =
    format in cachedQueryFormats || isAdjustmentTable(endpoint) ||
        (endpoint == "av" && code in avSnapshots) ||
        (endpoint == "avspeech" && (code == 1 || code == 20 || code == 22))
