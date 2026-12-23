package com.ohyooo.my16ada.preview

import com.ohyooo.my16ada.R
import android.graphics.Rect
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import com.ohyooo.my16ada.preview.ReviewRoute.*
import kotlin.math.abs
import kotlin.math.roundToInt

internal val typographyReviewRoutes: Set<ReviewRoute> = setOf(
    DRIVING_OVERVIEW, DRIVING_CONNECTING, DRIVING_DISTANCE_INTERRUPTED,
    DRIVING_TEMPERATURE_FALLBACK, DRIVING_TEMPERATURES_UNAVAILABLE,
    TRIP_OVERVIEW, TRIP_VALUES_UNAVAILABLE, DRIVING_RECORD_HISTORY,
    FM_RADIO, FM_FREQUENCY_CACHED, FM_READ_ONLY, FM_OTHER_AUDIO_SOURCE,
)

internal fun verifyTypographyReview(root: View, route: ReviewRoute) {
    when (route) {
        DRIVING_OVERVIEW, DRIVING_CONNECTING, DRIVING_DISTANCE_INTERRUPTED -> {
            verifyReadout(root, R.id.drive_distance_heading, R.id.drive_session_distance,
                R.id.drive_session_distance_unit, R.id.drive_session_distance_note)
            verifyReadout(root, R.id.drive_elapsed_heading, R.id.drive_session_elapsed,
                R.id.drive_session_elapsed_unit, R.id.drive_session_elapsed_note)
            verifyReadout(root, R.id.drive_gear_heading, R.id.drive_live_gear, null, R.id.drive_gear_reason)
            verifyEmptyReadings(root, R.string.drive_dash, R.id.drive_session_distance, R.id.drive_session_elapsed, R.id.drive_live_gear)
            if (route == DRIVING_OVERVIEW) {
                check(!root.required(R.id.drive_trend_plot).isShown) { "A live trend cannot appear without readings and a known unit" }
            }
        }
        DRIVING_TEMPERATURE_FALLBACK, DRIVING_TEMPERATURES_UNAVAILABLE -> {
            check(root.required(R.id.drive_climate_fallback).isShown) { "Temperature fallback is missing" }
            check(!root.required(R.id.drive_trend_plot).isShown) { "Fallback must not display a second fuel trend" }
            verifyEmptyReadings(root, R.string.drive_dash, R.id.drive_fallback_cabin, R.id.drive_fallback_setting)
        }
        TRIP_OVERVIEW, TRIP_VALUES_UNAVAILABLE -> {
            verifyTripViewport(root)
            verifyTripTabs(root, records = false)
            verifyEmptyReadings(root, R.string.trip_dash, R.id.trip_odo_value, R.id.trip_range_value,
                R.id.trip_instant_value, R.id.trip_average_value)
            if (route == TRIP_OVERVIEW) verifyTripAtDesignSize(root)
        }
        DRIVING_RECORD_HISTORY -> verifyTripTabs(root, records = true)
        FM_RADIO, FM_FREQUENCY_CACHED, FM_READ_ONLY, FM_OTHER_AUDIO_SOURCE ->
            verifyEmptyReadings(root, R.string.trip_dash, R.id.fm_frequency)
        else -> Unit
    }
}

internal fun verifyTripTabs(root: View, records: Boolean) {
    val factory = root.requiredText(R.id.trip_factory_tab)
    val recording = root.requiredText(R.id.trip_record_tab)
    check(factory.isSelected == !records && recording.isSelected == records) { "Trip tab selection does not match its page" }
    verifyFixedControl(root, factory, requireOnScreen = true)
    verifyFixedControl(root, recording, requireOnScreen = true)
}

internal fun pressTripNavigation(root: View, id: Int) {
    val control = root.requiredText(id)
    verifyFixedControl(root, control, requireOnScreen = true)
    check(control.isEnabled && control.performClick()) { "Trip navigation unavailable: " + control.resourceName() }
}

private fun verifyTripAtDesignSize(root: View) {

    val page = LayoutInflater.from(root.context).inflate(R.layout.screen_trip_overview, null, false)
    val w = page.dp(TRIP_WIDTH_DP)
    val h = page.dp(TRIP_HEIGHT_DP)
    page.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
    page.layout(0, 0, w, h)
    verifyTripViewport(page)
}

private fun verifyTripViewport(root: View) {
    val tabs = root.required(R.id.trip_overview_tabs).boundsWithin(root)
    val scroll = root.required(R.id.trip_overview_scroll)
    check(scroll is ScrollView && scroll.height > 0) { "Trip readings need a scrollable content viewport" }

    val history = root.requiredText(R.id.trip_open_history)
    val body = scroll.boundsWithin(root)
    val footer = history.boundsWithin(root)
    check(tabs.top >= 0 && tabs.bottom <= body.top && body.bottom <= footer.top && footer.bottom <= root.height) {
        "Trip tabs, scroll viewport or history action exceed the page or overlap"
    }
    verifyFixedControl(root, root.requiredText(R.id.trip_factory_tab), requireOnScreen = false)
    verifyFixedControl(root, root.requiredText(R.id.trip_record_tab), requireOnScreen = false)
    verifyFixedControl(root, history, requireOnScreen = false)
}

private fun verifyFixedControl(root: View, control: TextView, requireOnScreen: Boolean) {
    val rect = control.boundsWithin(root)
    val target = control.dp(MIN_TARGET_DP)
    check(rect.width() >= target && rect.height() >= target && rect.left >= 0 && rect.top >= 0 &&
        rect.right <= root.width && rect.bottom <= root.height) {
        "Incomplete target " + control.resourceName()
    }
    if (requireOnScreen) verifyFullyVisible(control)
    verifyTextFits(control)
}

private fun verifyReadout(root: View, headingId: Int, valueId: Int, unitId: Int?, noteId: Int) {
    val heading = root.requiredText(headingId)
    val value = root.requiredText(valueId)
    val note = root.requiredText(noteId)
    val unit = unitId?.let(root::requiredText)?.takeIf { it.isShown && it.text.isNotBlank() }

    verifyFullyVisible(heading)
    verifyTextFits(heading)
    if (!value.isShown || value.text.isBlank()) {
        if (note.isShown && note.text.isNotBlank()) {
            verifyFullyVisible(note)
            verifyTextFits(note)
        }
        return
    }
    verifyFullyVisible(value)
    verifyTextFits(value)
    val middle = value.boundsWithin(root)
    if (unit != null) {
        verifyFullyVisible(unit)
        verifyTextFits(unit)
        val unitRect = unit.boundsWithin(root)
        check(unitRect.left >= middle.right || middle.left >= unitRect.right) { "Main value and unit overlap" }
        check(abs((middle.top + value.baseline) - (unitRect.top + unit.baseline)) <= 1) {
            "Value and unit are not baseline-aligned: " + value.resourceName()
        }
        middle.union(unitRect)
    }
    check(heading.boundsWithin(root).bottom <= middle.top) { "Heading overlaps " + value.resourceName() }
    if (note.isShown && note.text.isNotBlank()) {
        verifyFullyVisible(note)
        verifyTextFits(note)
        check(middle.bottom <= note.boundsWithin(root).top) { "Explanation overlaps " + value.resourceName() }
    }
}

private fun verifyEmptyReadings(root: View, placeholderId: Int, vararg values: Int) {
    val placeholder = root.resources.getString(placeholderId)
    for (id in values) {
        val view = root.requiredText(id)
        val text = view.text.toString().trim()
        check(!view.isShown || text.isEmpty() || text == placeholder) {
            "Offline value is not a placeholder: " + view.resourceName()
        }
    }
}

private fun verifyTextFits(view: TextView) {
    val text = checkNotNull(view.layout) { "The label was not laid out: " + view.resourceName() }
    val available = view.height - view.compoundPaddingTop - view.compoundPaddingBottom
    check(text.lineCount > 0 && text.getLineBottom(text.lineCount - 1) <= available + 1 &&
        (0 until text.lineCount).all { text.getEllipsisCount(it) == 0 }) {
        "Label clipped or truncated: " + view.resourceName()
    }
}

private fun verifyFullyVisible(view: View) {
    val visible = Rect()
    check(view.isShown && view.width > 0 && view.height > 0 && view.getGlobalVisibleRect(visible) &&
        visible.width() == view.width && visible.height() == view.height) {
        "Clipped required content: " + view.resourceName()
    }
}

private fun View.required(id: Int): View {
    val child: View? = findViewById(id)
    return checkNotNull(child) { "Missing " + resources.getResourceEntryName(id) }
}

private fun View.requiredText(id: Int): TextView =
    checkNotNull(required(id) as? TextView) { "Not a text view: " + resources.getResourceEntryName(id) }

private fun View.boundsWithin(root: View): Rect = Rect(0, 0, width, height).also { rectangle ->
    checkNotNull(root as? ViewGroup).offsetDescendantRectToMyCoords(this, rectangle)
}

private fun View.dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()
private fun View.resourceName(): String = resources.getResourceEntryName(id)

private const val TRIP_WIDTH_DP = 664
private const val TRIP_HEIGHT_DP = 388
private const val MIN_TARGET_DP = 56
