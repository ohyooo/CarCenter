package com.ohyooo.my16ada.preview

import android.content.Context
import android.view.View
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.ScreenSystemStatisticsBinding
import com.ohyooo.my16ada.preview.ReviewRoute.SYSTEM_STATISTICS
import com.ohyooo.my16ada.preview.ReviewRoute.SYSTEM_STATISTICS_ROOT_DISABLED
import com.ohyooo.my16ada.sdk.DataState.CACHED
import com.ohyooo.my16ada.sdk.DataState.OK
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.requiresSuTelemetry
import com.ohyooo.my16ada.sdk.telemetry.LinuxMetrics

internal fun bindLiveDev(
    root: View, state: PreviewUiState, dispatch: (PreviewAction) -> Unit,
): Unit = when (state.page) {
    SYSTEM_STATISTICS, SYSTEM_STATISTICS_ROOT_DISABLED ->
        ScreenSystemStatisticsBinding.bind(root).showPublishedStats(state, dispatch)
    else -> Unit
}

private val onlineMask = Regex("[0-9]+(?:-[0-9]+)?(?:,[0-9]+(?:-[0-9]+)?)*")
private val decimal = Regex("[0-9]+(?:\\.[0-9]+)?")
private val ordinary = listOf("hu.runtime.cpu", "hu.runtime.elapsed", "hu.ram.total",
    "hu.traffic.rxBytes", "hu.traffic.txBytes")

private fun Reading?.accepted(unit: String?): String? =
    this?.takeIf { !it.expired && (it.state == OK || it.state == CACHED) && it.unit == unit }
        ?.value?.takeIf { it.isNotEmpty() }

private fun Reading?.whole(unit: String?): String? =
    accepted(unit)?.takeIf { raw -> raw.length <= 20 && raw.all { it in '0'..'9' } && raw.toULongOrNull() != null }

private fun Reading?.real(unit: String?, max: Double = Double.MAX_VALUE): String? = accepted(unit)?.takeIf { raw ->
    raw.length <= 20 && decimal.matches(raw) && raw.toDoubleOrNull()?.let { it in 0.0..max } == true
}

private fun ScreenSystemStatisticsBinding.showPublishedStats(
    state: PreviewUiState, dispatch: (PreviewAction) -> Unit,
) {
    val context = root.context
    val dash = context.getString(R.string.dev_live_placeholder)
    val rows = state.readings.rows
    val allowed = state.settings.rootAllowed && state.page == SYSTEM_STATISTICS
    val stats = state.statistics?.takeIf { allowed && state.connection.active && it.enabled }
    val rootUnavailable = context.getString(if (allowed) R.string.check_stats_unavailable else R.string.check_stats_disabled)
    val linux = if (stats == null) emptyMap() else rows
    val networkInterfaces = rows.values.count { row ->
        row.id.startsWith("linux.net.") && row.id.endsWith(".rx.bytes") && row.state == OK && row.whole("B") != null
    }
    val online = linux["linux.cpu.online"]
    val ticks = linux["linux.cpu.cpu.ticks"]
    val busy = linux["linux.cpu.cpu.busy"]
    val mem = rows["hu.ram.avail"]
    val first = linux["linux.load.1m"]
    val fifth = linux["linux.load.5m"]
    val fifteenth = linux["linux.load.15m"]
    val tasks = linux["linux.load.runnable"]

    fun rootValue(key: String, unit: String): String {
        val row = linux[key]
        return row.format(context, row.whole(unit), unit, rootUnavailable)
    }
    devRootSettingValue.setText(if (allowed) R.string.dev_root_allowed else R.string.check_stats_root_off)
    devRootCapabilityValue.setText(when {
        stats == null -> R.string.dev_root_unknown_sample
        stats.mounts != null || linux.values.any {
            it.requiresSuTelemetry && !it.expired && it.state == OK && it.value != null
        } -> R.string.check_stats_verified
        stats.running -> R.string.check_stats_reading
        linux.values.any { it.requiresSuTelemetry } -> R.string.check_stats_failed
        else -> R.string.dev_root_unknown_sample
    })
    devStatsExample.setDriveText(state.statistics?.outcomeLabel?.let {
        context.getString(R.string.check_stats_android_state, context.getString(it))
    } ?: context.getText(R.string.check_stats_public))
    devStatsOrdinaryValues.setDriveText(ordinary.mapNotNull(rows::get).joinToString("\n") { row ->
        context.getString(R.string.directory_label_value, row.label,
            context.checkValue(PreviewReadChecks.Row(row.id, row.label, row.state,
                SdkProductDirectory.displayValue(context, row), row.observedAtMillis, row.source)))
    }.ifBlank { dash })
    devStatsInterfacesValue.setDriveText(stats?.interfaces?.toString() ?: networkInterfaces.takeIf { it > 0 }?.toString() ?: dash)
    devStatsMountsValue.setDriveText(stats?.mounts?.toString() ?: rootUnavailable)
    devStatsOnlineValue.setDriveText(online.format(context,
        online.accepted(null)?.takeIf { it.length <= 64 && onlineMask.matches(it) }, missing = rootUnavailable))
    devStatsVmValue.setDriveText(rootValue("linux.vm.pgfault", "计数"))
    devStatsDiskValue.setDriveText(rootValue("linux.io.mmcblk0.reads", "次"))
    val totalTicks = ticks.accepted("USER_HZ 计数")?.takeIf { it.length <= 232 }?.let { value ->
        runCatching { LinuxMetrics.cpu("cpu $value").single().total.toString() }.getOrNull()
    }
    devStatsTicksValue.setDriveText(ticks.format(context, totalTicks, "USER_HZ", rootUnavailable))
    devStatsBusyValue.setDriveText(busy.format(context, busy.real("%", 100.0), "%", rootUnavailable))
    devStatsMemValue.setDriveText(mem.format(context, mem?.let { SdkProductDirectory.displayValue(context, it) }))
    devStatsLoadValue.setDriveText(if (first.real(null) == null && fifth.real(null) == null &&
        fifteenth.real(null) == null) rootUnavailable else context.getString(R.string.dev_live_load_values,
        first.format(context, first.real(null)), fifth.format(context, fifth.real(null)), fifteenth.format(context, fifteenth.real(null))))
    devStatsTasksValue.setDriveText(tasks.format(context, tasks.whole(null), missing = rootUnavailable))
    devRefreshStats.setText(if (stats?.running == true) R.string.check_stats_reading else R.string.check_stats_read)
    devRefreshStats.isEnabled = state.connection.active && state.statistics?.canStart == true && !state.statistics.running
    devRefreshStats.setOnClickListener { dispatch(PreviewAction.StatisticsClick) }
}

private fun Reading?.format(
    context: Context, raw: String?, unit: String? = null, missing: String = context.getString(R.string.dev_live_placeholder),
): String {
    if (raw == null) return missing
    val value = if (unit == null) raw else context.getString(R.string.dev_live_number, raw, unit)
    return if (this?.state == CACHED) context.getString(R.string.dev_live_cached_value, value) else value
}
