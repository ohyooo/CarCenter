package com.ohyooo.my16ada.preview

import com.ohyooo.my16ada.R
import android.graphics.Rect
import android.util.DisplayMetrics
import android.view.LayoutInflater
import android.view.View
import android.widget.ListView
import android.widget.TextView
import kotlin.math.roundToInt


internal fun navigationRail(preview: PreviewActivity): ListView {
    val rail: View? = preview.findViewById(R.id.navigation_rail)
    return checkNotNull(rail as? ListView) { "The navigation rail is not a ListView" }
}

internal fun verifyRailAdapterBinding(list: ListView) {
    val adapter = checkNotNull(list.adapter as? PreviewRailAdapter) { "Missing the real navigation adapter" }
    check(adapter.hasStableIds() && adapter.count == railDestinations.size) { "Unexpected rail items or unstable IDs" }
    check(list.onItemClickListener != null) { "No listener for navigation rows" }
    val ids = mutableSetOf<Long>()
    railDestinations.forEachIndexed { position, destination ->
        check(adapter.getItem(position) == destination && adapter.getItemId(position) == destination.rowId.toLong()) {
            "Navigation row $position does not match ${destination.route}"
        }
        check(ids.add(adapter.getItemId(position))) { "Duplicate navigation row ID at $position" }
    }

    val selected = railDestinations.first()
    val other = railDestinations.first { it.route != selected.route }
    val selectedRow = adapter.getView(0, null, list)
    verifyBoundRow(selectedRow, selected, selected = true)

    val otherPosition = railDestinations.indexOf(other)
    val reused = adapter.getView(otherPosition, selectedRow, list)
    check(reused === selectedRow) { "Rail adapter discarded a reusable row" }
    verifyBoundRow(reused, other, selected = false)
    check(!reused.isClickable && !reused.hasFocusable()) { "A row may intercept ListView item clicks" }

    val selectedAgain = adapter.getView(0, reused, list)
    check(selectedAgain === reused) { "Rail adapter discarded a reusable unselected row" }
    verifyBoundRow(selectedAgain, selected, selected = true)
}

internal fun verifyRailSelection(list: ListView, route: ReviewRoute, requireVisible: Boolean = false) {
    val adapter = checkNotNull(list.adapter as? PreviewRailAdapter)
    val selected = adapter.activePosition()
    check(selected >= 0) { "No rail item for $route" }
    check(adapter.getItem(selected).route == route || adapter.parentAt(selected)?.route == route) {
        "Selected rail item does not represent $route"
    }
    val offset = selected - list.firstVisiblePosition
    val attached = if (offset in 0 until list.childCount) list.getChildAt(offset) else null
    check(!requireVisible || attached != null) { "Selected rail item is not visible for $route" }

    val bound = attached ?: adapter.getView(selected, null, list)
    verifyBoundRow(bound, adapter.getItem(selected), selected = true)
    for (i in 0 until list.childCount) {
        val position = list.firstVisiblePosition + i
        if (position in 0 until adapter.count) {
            verifyBoundRow(list.getChildAt(i), adapter.getItem(position), selected = position == selected)
        }
    }
}

internal fun verifyRailExpansion(list: ListView, expanded: RailDestination?) {
    val adapter = checkNotNull(list.adapter as? PreviewRailAdapter)
    check(adapter.expanded == expanded?.route)
    val visible = railDestinations.flatMap {
        if (it.route == expanded?.route) listOf(it) + it.children else listOf(it)
    }
    check((0 until adapter.count).map(adapter::getItem) == visible)
    check(visible.map(RailDestination::rowId).toSet().size == visible.size)
    if (expanded == null || expanded.children.size < 2) return
    val first = adapter.positionOf(expanded.children[0].rowId)
    val second = adapter.positionOf(expanded.children[1].rowId)
    val row = adapter.getView(first, null, list)
    val reused = adapter.getView(second, row, list)
    check(reused === row && !reused.isClickable && !reused.hasFocusable()) {
        "Expanded rows must reuse one native click/focus target"
    }
    verifyBoundRow(reused, expanded.children[1], selected = second == adapter.activePosition())
}

internal fun verifyCollapsedRailViewport(list: ListView) {
    val panel = DisplayMetrics()
    checkNotNull(list.display).getRealMetrics(panel)
    if (list.resources.configuration.fontScale > 1f || panel.heightPixels / panel.density < 480f) return
    check(list.firstVisiblePosition == 0 && list.childCount == railDestinations.size) {
        "Seven collapsed roots must fit at the default font size"
    }
    val visible = Rect()
    for (offset in 0 until list.childCount) {
        val row = list.getChildAt(offset)
        check(row.getLocalVisibleRect(visible) && visible.top == 0 && visible.bottom == row.height) {
            "Navigation root $offset is partially outside the default viewport"
        }
    }
}

internal fun verifyRailOverflowFixture(parent: ListView) {
    val extra = ReviewCatalog.pages.asSequence()
        .filter { it.id == it.base && it.parent != null && !ReviewCatalog.isDialog(it) }
        .filter { it.id !in ReviewCatalog.rootIds }
        .take(railDestinations.size)
        .map { page ->
            RailDestination(page.id, View.generateViewId(), railDestinations.first().icon, page.title)
        }
        .toList()
    check(extra.size == railDestinations.size) { "Not enough distinct test-only destinations" }
    val fixtures = railDestinations + extra
    val list = ListView(parent.context)
    val adapter = PreviewRailAdapter(LayoutInflater.from(parent.context), fixtures)
    list.adapter = adapter

    val width = parent.width.coerceAtLeast(1)
    val height = (FIXTURE_VIEWPORT_DP * parent.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)
    fun layoutFixture() {
        list.forceLayout()
        list.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        list.layout(0, 0, width, height)
    }

    val last = fixtures.last()

    adapter.select(list, last.route)
    layoutFixture()
    check(list.firstVisiblePosition == 0 && list.childCount > 0 && list.lastVisiblePosition < fixtures.lastIndex) {
        "The fixture must overflow its viewport, not bind every item at once"
    }

    list.setSelectionFromTop(fixtures.lastIndex, 0)
    layoutFixture()

    check(list.firstVisiblePosition > 0 && list.lastVisiblePosition == fixtures.lastIndex) {
        "A longer menu cannot reach its last item"
    }
    val position = fixtures.lastIndex - list.firstVisiblePosition
    val row = checkNotNull(list.getChildAt(position)) { "The last menu item was not bound after scrolling" }
    verifyBoundRow(row, last, selected = true)
}

private fun verifyBoundRow(row: View, destination: RailDestination, selected: Boolean) {
    val label: TextView = checkNotNull(row.findViewById(R.id.label))
    val marker: View? = row.findViewById(R.id.marker)
    check(label.text.toString() == row.resources.getString(destination.label)) {
        "Reused row shows the wrong label for ${destination.route}"
    }
    label.layout?.let { lines ->
        check((0 until lines.lineCount).none { lines.getEllipsisCount(it) > 0 } &&
            lines.getLineEnd(lines.lineCount - 1) == label.length()) {
            "Navigation label is clipped for ${destination.route}"
        }
    }
    check(row.id == destination.rowId) { "Reused navigation row kept an old ID" }
    check(marker != null && row.isActivated == selected && (marker.visibility == View.VISIBLE) == selected) {
        "Incorrect rail selection state for ${destination.route}"
    }
}

private const val FIXTURE_VIEWPORT_DP = 200
