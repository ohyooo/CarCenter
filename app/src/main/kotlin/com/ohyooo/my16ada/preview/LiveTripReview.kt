package com.ohyooo.my16ada.preview

import com.ohyooo.my16ada.R
import android.content.Context
import android.text.format.DateFormat
import android.view.View
import android.widget.TextView
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.databinding.ScreenTripADetailsBinding
import com.ohyooo.my16ada.databinding.ScreenTripAHistoryBinding
import com.ohyooo.my16ada.databinding.ScreenTripOverviewBinding
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.vehicle.VehicleDecoder
import java.util.Date

private const val ECO_CONNECTION = "vehicle.eco.connection"
internal const val TRIP_CURRENT = "vehicle.eco.3"
private const val TRIP_HISTORY = "vehicle.eco.5"
private const val RANGE = "vehicle.eco.4"
private const val INSTANT = "vehicle.eco.1"
private const val AVERAGE = "vehicle.eco.19"

internal fun bindLiveTrip(root: View, route: ReviewRoute, rows: Map<String, Reading>) {
    when (route) {
        TRIP_OVERVIEW -> root.tripBinding(ScreenTripOverviewBinding::bind).renderReadings(rows)
        TRIP_A_HISTORY -> root.tripBinding(ScreenTripAHistoryBinding::bind).renderReadings(rows)
        TRIP_A_DETAILS, SECOND_TRIP_A_RECORD, THIRD_TRIP_A_RECORD ->
            root.tripBinding(ScreenTripADetailsBinding::bind).renderReadings(rows, route)
        else -> Unit
    }
}

internal inline fun <reified T> View.tripBinding(create: (View) -> T): T =
    (getTag(R.id.trip_live_binding) as? T) ?: create(this).also { setTag(R.id.trip_live_binding, it) }

private fun ScreenTripOverviewBinding.renderReadings(rows: Map<String, Reading>) {
    val trip = rows.tripDistance(TRIP_CURRENT)
    renderMetric(tripOdoValue, tripOdoUnit, tripOdoState, trip.row, trip.text, trip.unit)

    val range = rows.ecoRow(RANGE, "DistanceToEmpty")
    val rangeUnit = range?.unit?.takeIf { it == "km" || it == "mi" }
    val rangeText = range.validNumber(0..2045)?.takeIf { rangeUnit != null }?.toString()
    renderMetric(tripRangeValue, tripRangeUnit, tripRangeState, range, rangeText, rangeUnit)

    val gauge = rows.ecoRow(INSTANT, "instantGaugeLevel")
    val gaugeText = gauge.validNumber(0..21)?.takeIf { gauge?.unit == "格" }?.toString()
    renderMetric(tripInstantValue, tripInstantUnit, tripInstantHint, gauge, gaugeText, gauge?.unit,
        noteFormat = R.string.trip_live_gauge_status)

    val bundled = rows.ecoRow(TRIP_CURRENT, "AverageFuelEfficiencyAInformation.AverageFuelEfficiencyA")
    val standalone = rows.ecoRow(AVERAGE, "AverageFuelEfficiencyA")
    val avg = bundled.takeIf { it.validNumber(0..2045) != null }
        ?: standalone.takeIf { it.validNumber(0..2045) != null } ?: bundled ?: standalone


    renderMetric(tripAverageValue, tripAverageUnit, tripAverageState, avg, null, null,
        noValue = if (avg.validNumber(0..2045) != null) R.string.trip_live_unit_unknown else null)
}

internal data class TripDistance(val row: Reading?, val tenths: Int? = null, val unit: String? = null) {
    val text: String? get() = tenths?.let { "${it / 10}.${it % 10}" }
}

internal fun Map<String, Reading>.tripDistance(prefix: String): TripDistance {
    val value = ecoRow(prefix, "TripInformation.TripMeter") ?: return TripDistance(null)
    val raw = value.validNumber(0..1_599_999) ?: return TripDistance(value)
    val unitRow = get("$prefix.TripInformation.TripMeterUnit")


    val unit = unitRow?.takeIf {
        it.state == value.state && it.source == value.source && it.source.isNotBlank() &&
            it.observedAtMillis > 0 && it.observedAtMillis == value.observedAtMillis
    }?.value?.toIntOrNull()?.let(VehicleDecoder::rangeUnit) ?: return TripDistance(value)
    return TripDistance(value, raw, unit)
}

private fun Map<String, Reading>.ecoRow(prefix: String, field: String): Reading? {

    val group = get(ECO_CONNECTION)?.takeIf { !it.state.readable() }
    val result = get(prefix)
    val leaf = get("$prefix.$field")


    return group ?: result?.takeIf { !it.state.readable() && it.state != DataState.UNAVAILABLE } ?: leaf ?: result
}

private fun DataState.readable() = this == DataState.OK || this == DataState.CACHED

private fun Reading?.validNumber(range: IntRange): Int? =
    this?.takeIf { it.state.readable() && it.observedAtMillis > 0 }?.value?.toIntOrNull()?.takeIf { it in range }

private fun renderMetric(
    value: TextView, unit: TextView, note: TextView, row: Reading?, number: String?, suffix: String?,
    noValue: Int? = null, noteFormat: Int? = null,
) {
    val context = value.context
    value.updateText(number ?: context.getText(R.string.trip_dash))
    unit.updateText(if (number != null && suffix != null) suffix else "")
    val status = if (noValue != null) context.getText(noValue) else context.tripReadingStatus(row, number != null)
    note.updateText(if (noteFormat == null) status else context.getString(noteFormat, status))
    note.show(true)
}

private fun Map<String, Reading>.historyGate(): Reading? =
    get(ECO_CONNECTION)?.takeIf { !it.state.readable() }
        ?: get(TRIP_HISTORY)?.takeIf {
            it.state == DataState.DENIED || it.state == DataState.ERROR ||
                it.state == DataState.INVALID || it.state == DataState.UNSUPPORTED ||
                it.state == DataState.WAITING || it.state.readable() && it.value == "[]"
        }

private fun Map<String, Reading>.historyDistance(index: Int, gate: Reading?): TripDistance =
    gate?.let { TripDistance(it) } ?: tripDistance("$TRIP_HISTORY.$index")

private fun ScreenTripAHistoryBinding.renderReadings(rows: Map<String, Reading>) {
    val context = root.context
    val gate = rows.historyGate()
    fun render(index: Int, row: View, distance: TextView, note: TextView): Boolean {
        val item = rows.historyDistance(index, gate)
        val text = item.text
        val unit = item.unit
        val visible = text != null && unit != null
        row.show(visible)
        if (visible) {
            distance.updateText("$text $unit")
            note.updateText(context.tripReadingStatus(item.row, true))
        }
        return visible
    }
    val first = render(0, tripHistory1, tripHistory1Distance, tripHistory1State)
    val second = render(1, tripHistory2, tripHistory2Distance, tripHistory2State)
    val third = render(2, tripHistory3, tripHistory3Distance, tripHistory3State)
    tripHistoryDividerFirst.show(first && second)
    tripHistoryDividerSecond.show((first || second) && third)
    val any = first || second || third
    tripHistoryScroll.show(any)
    tripHistoryEmpty.show(!any)
    if (!any) {
        val entry = gate ?: rows[TRIP_HISTORY]
        val empty = entry?.state?.readable() == true && entry.value == "[]"
        tripHistoryEmpty.updateText(when {
            empty -> context.getText(R.string.trip_history_empty)
            entry?.state == DataState.DENIED || entry?.state == DataState.ERROR ||
                entry?.state == DataState.INVALID || entry?.state == DataState.UNSUPPORTED ->
                context.tripReadingStatus(entry, false)
            else -> context.getText(R.string.trip_live_history_unavailable)
        })
    }
}

private fun ScreenTripADetailsBinding.renderReadings(rows: Map<String, Reading>, route: ReviewRoute) {
    val context = root.context
    val index = when (route) {
        SECOND_TRIP_A_RECORD -> 1
        THIRD_TRIP_A_RECORD -> 2
        else -> 0
    }
    val item = rows.historyDistance(index, rows.historyGate())
    val distance = item.text
    val present = distance != null && item.unit != null
    tripRecordHeader.show(present)
    tripRecordFields.show(present)
    tripRecordGone.show(!present)
    if (present) {

        tripRecordNumber.updateText(context.getText(R.string.trip_live_history_record))
        tripRecordDate.updateText(context.getText(R.string.trip_live_history_no_date))
        tripRecordDistance.updateText("$distance ${item.unit}")
        tripRecordEconomy.updateText(context.getText(R.string.trip_dash))
        tripRecordStatus.updateText(context.tripReadingStatus(item.row, true))
        tripRecordStatus.show(true)
    } else {
        tripRecordGone.updateText(when (item.row?.state) {
            DataState.DENIED, DataState.ERROR, DataState.INVALID, DataState.UNSUPPORTED ->
                context.tripReadingStatus(item.row, false)
            else -> context.getText(R.string.trip_live_history_unavailable)
        })
    }
}

internal fun Context.tripReadingStatus(row: Reading?, hasValue: Boolean): CharSequence = when (row?.state) {
    DataState.OK -> getText(if (hasValue) R.string.trip_live_read else R.string.trip_no_read)
    DataState.CACHED -> if (hasValue) getString(R.string.trip_live_cache_time, tripReadAt(row.observedAtMillis))
        else getText(R.string.trip_no_read)
    DataState.DENIED -> getText(R.string.trip_live_denied)
    DataState.INVALID -> getText(R.string.trip_live_invalid)
    DataState.ERROR -> getText(R.string.trip_live_error)
    DataState.UNSUPPORTED -> getText(R.string.trip_live_unsupported)
    DataState.WAITING -> getText(R.string.trip_live_waiting)
    DataState.UNAVAILABLE, null -> getText(R.string.trip_no_read)
}

internal fun Context.tripReadAt(observedAtMillis: Long): String {
    val date = Date(observedAtMillis)
    return DateFormat.getDateFormat(this).format(date) + " " + DateFormat.getTimeFormat(this).format(date)
}

private fun TextView.updateText(value: CharSequence) {
    if (text != value) text = value
}

private fun View.show(show: Boolean) {
    val next = if (show) View.VISIBLE else View.GONE
    if (visibility != next) visibility = next
}
