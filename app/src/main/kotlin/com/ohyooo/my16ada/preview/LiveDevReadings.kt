package com.ohyooo.my16ada.preview

import android.content.Context
import android.view.View
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.ScreenSystemStatisticsBinding
import com.ohyooo.my16ada.preview.ReviewRoute.SYSTEM_STATISTICS
import com.ohyooo.my16ada.preview.ReviewRoute.SYSTEM_STATISTICS_ROOT_DISABLED
import com.ohyooo.my16ada.preview.directory.SdkProductDirectory
import com.ohyooo.my16ada.preview.ui.checkValue
import com.ohyooo.my16ada.sdk.DataState.CACHED
import com.ohyooo.my16ada.sdk.DataState.OK
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.telemetry.LinuxMetrics

internal fun bindLiveDev(
    root: View, state: PreviewUiState, index: SystemReadingIndex.Stats, dispatch: (PreviewAction) -> Unit,
): Unit = when (state.page) {
    SYSTEM_STATISTICS, SYSTEM_STATISTICS_ROOT_DISABLED -> {
        val binding = root.getTag(R.id.dev_stats_screen) as? ScreenSystemStatisticsBinding
            ?: ScreenSystemStatisticsBinding.bind(root).also {
                root.setTag(R.id.dev_stats_screen, it)
                it.devRefreshStats.setOnClickListener { dispatch(PreviewAction.StatisticsClick) }
            }
        binding.showPublishedStats(state, index)
    }
    else -> Unit
}

private val onlineMask = Regex("[0-9]+(?:-[0-9]+)?(?:,[0-9]+(?:-[0-9]+)?)*")
private val decimal = Regex("[0-9]+(?:\\.[0-9]+)?")
private val ordinary = listOf("hu.runtime.cpu", "hu.runtime.elapsed", "hu.ram.total",
    "hu.traffic.rxBytes", "hu.traffic.txBytes")

private fun Reading?.accepted(unit: String?): String? =
    this?.takeIf { !it.expired && (it.state == OK || it.state == CACHED) && it.unit == unit }
        ?.value?.takeIf { it.isNotEmpty() }

internal fun Reading?.whole(unit: String?): String? =
    accepted(unit)?.takeIf { raw -> raw.length <= 20 && raw.all { it in '0'..'9' } && raw.toULongOrNull() != null }

private fun Reading?.real(unit: String?, max: Double = Double.MAX_VALUE): String? = accepted(unit)?.takeIf { raw ->
    raw.length <= 20 && decimal.matches(raw) && raw.toDoubleOrNull()?.let { it in 0.0..max } == true
}

private fun ScreenSystemStatisticsBinding.showPublishedStats(state: PreviewUiState, index: SystemReadingIndex.Stats) {
    val context = root.context
    val dash = context.getString(R.string.dev_live_placeholder)
    val rows = state.readings.rows
    val allowed = state.settings.rootAllowed && state.page == SYSTEM_STATISTICS
    val stats = state.statistics?.takeIf { allowed && state.connection.active && it.enabled }
    val rootUnavailable = context.getString(if (allowed) R.string.check_stats_unavailable else R.string.check_stats_disabled)
    val linux = if (stats == null) emptyMap() else rows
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
    devRootSettingValue.setDriveText(context.getText(if (allowed) R.string.dev_root_allowed else R.string.check_stats_root_off))
    devRootCapabilityValue.setDriveText(context.getText(when {
        stats == null -> R.string.dev_root_unknown_sample
        stats.mounts != null || index.rootVerified -> R.string.check_stats_verified
        stats.running -> R.string.check_stats_reading
        index.rootSeen -> R.string.check_stats_failed
        else -> R.string.dev_root_unknown_sample
    }))
    devStatsExample.setDriveText(state.statistics?.outcomeLabel?.let {
        context.getString(R.string.check_stats_android_state, context.getString(it))
    } ?: context.getText(R.string.check_stats_public))
    devStatsOrdinaryValues.setDriveText(buildString {
        for (key in ordinary) {
            val row = rows[key] ?: continue
            if (isNotEmpty()) append('\n')
            append(context.getString(R.string.directory_label_value, row.label,
                context.checkValue(row.state, SdkProductDirectory.displayValue(context, row))))
        }
    }.ifBlank { dash })
    devStatsInterfacesValue.setDriveText(stats?.interfaces?.toString() ?: index.interfaceCount.takeIf { it > 0 }?.toString() ?: dash)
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
    val firstValue = first.real(null)
    val fifthValue = fifth.real(null)
    val fifteenthValue = fifteenth.real(null)
    devStatsLoadValue.setDriveText(if (firstValue == null && fifthValue == null && fifteenthValue == null) rootUnavailable
    else context.getString(R.string.dev_live_load_values, first.format(context, firstValue),
        fifth.format(context, fifthValue), fifteenth.format(context, fifteenthValue)))
    devStatsTasksValue.setDriveText(tasks.format(context, tasks.whole(null), missing = rootUnavailable))
    devRefreshStats.setDriveText(context.getText(if (stats?.running == true) R.string.check_stats_reading else R.string.check_stats_read))
    devRefreshStats.isEnabled = state.connection.active && state.statistics?.canStart == true && !state.statistics.running
}

private fun Reading?.format(
    context: Context, raw: String?, unit: String? = null, missing: String = context.getString(R.string.dev_live_placeholder),
): String {
    if (raw == null) return missing
    val value = if (unit == null) raw else context.getString(R.string.dev_live_number, raw, unit)
    return if (this?.state == CACHED) context.getString(R.string.dev_live_cached_value, value) else value
}
