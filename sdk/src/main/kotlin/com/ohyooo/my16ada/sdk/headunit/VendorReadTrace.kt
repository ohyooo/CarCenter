
package com.ohyooo.my16ada.sdk.headunit

import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.ReadTraceBus
import com.ohyooo.my16ada.sdk.ReadTracePhase
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.reportDetails
import com.ohyooo.my16ada.sdk.traceNumber

internal fun queryTraceRequest(endpoint: String, q: Query, arg: Int?): String = when {
    endpoint == "display" && q.code == 19 && q.method == "getDisplayOffScreenStatus" &&
        q.format == Format.INT && arg == null -> "args=[]"
    endpoint == "unit" && q.code == 33 && q.method == "getUnitInformation" && q.format == Format.SETTING &&
        arg != null && (arg == 16 || arg == 71) && arg in q.args ->
        "present=1;selector=$arg;value=null;icons=null;shortcuts=null"
    arg != null && arg in q.args -> "format=${q.format} selector=$arg"
    else -> "format=${q.format} args=${if (arg == null) "[]" else "<redacted>"}"
}

internal fun queryTraceResponse(rows: List<Reading>, id: String, q: Query): String? {
    if (rows.isEmpty()) return null
    val row = rows.singleOrNull()?.takeIf {
        it.id == id && (it.state == DataState.OK || it.state == DataState.CACHED)
    } ?: return null
    if (row.value == "true" || row.value == "false") {
        val key = if (id == "hu.unit.33.71") "path_nonempty_derived" else "value"
        return "$key=${row.value}"
    }
    if (q.format == Format.INT) when (q.method) {
        "getVolume", "getVolumeMax", "getVolumeDefault", "getVolumeType", "getAudioPowerStatus",
        "getCurrentSource", "getSpeedVolumeControl", "getLoudness", "getPlayStatus", "getProcessingStatus",
        "getExternalAmpKindStatus", "getDisplayMode", "getDayNightStatus", "getLastErrorCode" ->
            return row.traceNumber()?.let { "value=$it" }
    }
    return when (id) {
        "hu.display.19" -> row.traceNumber()?.takeIf { it in 0L..1L }?.let { "mode_raw=$it" }
        "hu.unit.33.16" -> row.traceNumber()?.takeIf { it in 0L..9L || it in 16L..18L }
            ?.let { "mode_raw=$it" }
        else -> null
    }
}

internal fun traceReadObservation(id: String, carriesData: Boolean, rows: List<Reading>) {
    val trace = ReadTraceBus.trace ?: return
    val range = when (id) {
        "hu.unit.9.event.1" -> 0L..5L
        "hu.unit.70.event.1" -> 0L..3L
        "hu.display.24.event.1", "hu.display.49.event.1" -> 0L..1L
        else -> null
    }
    val counts = rows.groupingBy { it.state }.eachCount()
    val response = if (!carriesData) {
        "no_payload"
    } else if (range != null)
        rows.firstOrNull { it.id == "$id.0" }?.traceNumber()?.takeIf { it in range }?.let { "raw=$it" }
    else ReadTraceBus.summary(rows)
    trace.reportDetails(id, ReadTracePhase.OBSERVED, 0L, counts.keys.singleOrNull(), counts,
        request = "callback=$id", response = response ?: ReadTraceBus.summary(rows))
}
