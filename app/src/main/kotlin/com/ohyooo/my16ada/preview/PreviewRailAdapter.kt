package com.ohyooo.my16ada.preview

import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ListView
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.PreviewRailChildBinding
import com.ohyooo.my16ada.databinding.PreviewRailItemBinding
import com.ohyooo.my16ada.preview.ReviewRoute.*

internal data class RailDestination(
    val route: ReviewRoute,
    val rowId: Int,
    val icon: Int,
    val label: Int,
    val children: List<RailDestination> = emptyList(),
)

private fun child(route: ReviewRoute, id: Int, label: Int) = RailDestination(route, id, 0, label)

internal val railDestinations: List<RailDestination> = listOf(
    RailDestination(DRIVING_OVERVIEW, R.id.rail_drive, R.drawable.shell_drive, R.string.shell_rail_driving),
    RailDestination(VEHICLE_OVERVIEW, R.id.rail_vehicle, R.drawable.shell_vehicle, R.string.shell_rail_vehicle, listOf(
        child(DRIVING_SIGNALS, R.id.rail_driving_signals, R.string.review_title_driving_signals),
        child(CLIMATE_STATUS, R.id.rail_climate, R.string.rail_climate),
        child(VEHICLE_MORE, R.id.rail_vehicle_more, R.string.rail_vehicle_more),
    )),
    RailDestination(TRIP_OVERVIEW, R.id.rail_trip, R.drawable.shell_trip, R.string.shell_rail_trip, listOf(
        child(TRIP_A_HISTORY, R.id.rail_trip_a, R.string.rail_trip_history),
        child(DRIVING_RECORD_HISTORY, R.id.rail_driving_records, R.string.review_title_driving_record_history),
        child(TRIP_MORE, R.id.rail_trip_more, R.string.rail_trip_more),
    )),
    RailDestination(FM_RADIO, R.id.rail_fm, R.drawable.shell_fm, R.string.shell_rail_fm, listOf(
        child(DIGITAL_RADIO, R.id.rail_digital_radio, R.string.rail_digital_radio),
        child(MEDIA_AUDIO, R.id.rail_media, R.string.rail_media),
        child(AUDIO_SETTINGS, R.id.rail_audio_settings, R.string.rail_audio_settings),
        child(AUDIO_MORE, R.id.rail_audio_more, R.string.rail_audio_more),
    )),
    RailDestination(CAMERA_OVERVIEW, R.id.rail_camera, R.drawable.shell_camera, R.string.rail_camera, listOf(
        child(CAMERA_PREVIEW, R.id.rail_parking_preview, R.string.rail_parking_preview),
        child(CAMERA_LINK_SETTINGS, R.id.rail_camera_link, R.string.rail_camera_link),
    )),
    RailDestination(HEAD_UNIT_INFORMATION, R.id.rail_head_unit, R.drawable.st_icon_display, R.string.rail_head_unit, listOf(
        child(NETWORK_AND_AUDIO, R.id.rail_network_projection, R.string.rail_network_projection),
        child(SYSTEM_RESOURCES, R.id.rail_resources, R.string.review_title_system_resources),
        child(HEAD_UNIT_MORE, R.id.rail_head_unit_more, R.string.rail_head_unit_more),
    )),
    RailDestination(SETTINGS, R.id.rail_settings, R.drawable.shell_settings, R.string.shell_rail_settings, listOf(
        child(VEHICLE_CONNECTION, R.id.rail_connection, R.string.review_title_vehicle_connection),
        child(STARTUP_AND_BACKGROUND, R.id.rail_background, R.string.rail_background),
    )),
)

internal class PreviewRailAdapter(
    private val inflater: LayoutInflater,
    private val destinations: List<RailDestination> = railDestinations,
) : BaseAdapter() {
    private data class Row(val item: RailDestination, val parent: RailDestination? = null)

    var expanded: ReviewRoute? = null
        private set
    private var visible = destinations.map { Row(it) }
    private var selectedGroup: ReviewRoute? = null
    private var selectedPath: List<ReviewRoute> = emptyList()
    private var selectedId = View.NO_ID
    private val context = inflater.context
    @Suppress("DEPRECATION")
    private val activeColor = context.resources.getColor(R.color.md_theme_onPrimaryContainer)
    @Suppress("DEPRECATION")
    private val idleColor = context.resources.getColor(R.color.md_theme_onSurfaceVariant)

    override fun getCount(): Int = visible.size
    override fun getItem(position: Int): RailDestination = visible[position].item
    override fun getItemId(position: Int): Long = getItem(position).rowId.toLong()
    override fun hasStableIds(): Boolean = true
    override fun getViewTypeCount(): Int = 2
    override fun getItemViewType(position: Int): Int = if (visible[position].parent == null) 0 else 1

    fun parentAt(position: Int): RailDestination? = visible[position].parent
    fun positionOf(rowId: Int): Int = visible.indexOfFirst { it.item.rowId == rowId }
    fun activePosition(): Int = positionOf(selectedId)

    fun setExpanded(list: ListView?, route: ReviewRoute?) {
        val group = destinations.firstOrNull { it.route == route && it.children.isNotEmpty() }?.route
        if (group == expanded) return
        val anchor = list?.getChildAt(0)

        val anchorId = anchor?.id ?: View.NO_ID
        val anchorParent = visible.firstOrNull { it.item.rowId == anchorId }?.parent?.rowId ?: View.NO_ID
        val top = anchor?.top ?: 0
        expanded = group
        visible = buildList {
            destinations.forEach { destination ->
                add(Row(destination))
                if (destination.route == group) destination.children.forEach { add(Row(it, destination)) }
            }
        }
        selectedId = findSelectedId()
        notifyDataSetChanged()
        val position = positionOf(anchorId).takeIf { it >= 0 } ?: positionOf(anchorParent)
        if (list != null && position >= 0) list.setSelectionFromTop(position, top)
    }

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val item = getItem(position)
        val active = item.rowId == selectedId
        return if (getItemViewType(position) == 0) {
            val row = convertView?.tag as? PreviewRailItemBinding
                ?: PreviewRailItemBinding.inflate(inflater, parent, false).also { it.root.tag = it }
            row.root.id = item.rowId
            row.icon.setImageResource(item.icon)
            val branch = item.children.isNotEmpty()
            row.disclosure.visibility = if (branch) View.VISIBLE else View.GONE
            row.disclosure.setText(if (expanded == item.route) R.string.rail_collapse_glyph else R.string.rail_expand_glyph)
            bindLook(row.root, row.label, row.marker, item, active)
            row.icon.setColorFilter(if (active) activeColor else idleColor)
            row.disclosure.setTextColor(if (active) activeColor else idleColor)
            row.root
        } else {
            val row = convertView?.tag as? PreviewRailChildBinding
                ?: PreviewRailChildBinding.inflate(inflater, parent, false).also { it.root.tag = it }
            row.root.id = item.rowId
            bindLook(row.root, row.label, row.marker, item, active)
            row.root
        }
    }

    fun select(list: ListView, group: ReviewRoute, path: List<ReviewRoute> = listOf(group)) {
        val navigationChanged = group != selectedGroup || path != selectedPath
        val previous = selectedId
        selectedGroup = group
        selectedPath = path
        selectedId = findSelectedId()
        val first = list.firstVisiblePosition
        if (previous != selectedId) for (index in 0 until list.childCount) {
            val view = list.getChildAt(index)
            if (view.id != previous && view.id != selectedId) continue
            val item = visible.getOrNull(first + index)?.item?.takeIf { it.rowId == view.id } ?: continue
            val active = view.id == selectedId
            when (val row = view.tag) {
                is PreviewRailItemBinding -> {
                    bindLook(view, row.label, row.marker, item, active)
                    row.icon.setColorFilter(if (active) activeColor else idleColor)
                    row.disclosure.setTextColor(if (active) activeColor else idleColor)
                }
                is PreviewRailChildBinding -> bindLook(view, row.label, row.marker, item, active)
            }
        }
        val position = activePosition()
        if ((navigationChanged || previous != selectedId) && position >= 0 &&
            list.childCount > 0 && position !in first..list.lastVisiblePosition) {
            list.smoothScrollToPosition(position)
        }
    }

    private fun findSelectedId(): Int {
        val root = destinations.firstOrNull { it.route == selectedGroup } ?: return View.NO_ID
        if (expanded == root.route) {
            for (destination in selectedPath) {
                root.children.firstOrNull { it.route == destination }?.let { return it.rowId }
            }
        }
        return root.rowId
    }

    private fun bindLook(
        view: View, label: android.widget.TextView, marker: View, item: RailDestination, active: Boolean,
    ) {

        view.isActivated = active
        label.isActivated = active
        label.setText(item.label)
        label.setTypeface(Typeface.DEFAULT, if (active) Typeface.BOLD else Typeface.NORMAL)
        marker.visibility = if (active) View.VISIBLE else View.INVISIBLE
        val name = context.getText(item.label)
        val title = if (active) context.getString(R.string.shell_rail_current, name) else name
        view.contentDescription = if (item.children.isEmpty()) title else context.getString(
            if (expanded == item.route) R.string.rail_expanded else R.string.rail_collapsed, title,
        )
    }
}
