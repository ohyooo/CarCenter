package com.ohyooo.my16ada.preview.ui

import android.content.Context
import android.text.format.DateFormat
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.TextView
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.DirectoryItemBinding
import com.ohyooo.my16ada.databinding.ScreenReadOnlyCheckBinding
import com.ohyooo.my16ada.preview.PreviewAction
import com.ohyooo.my16ada.preview.PreviewReadChecks.Filter
import com.ohyooo.my16ada.preview.PreviewReadChecks.Outcome
import com.ohyooo.my16ada.preview.PreviewReadChecks.Row
import com.ohyooo.my16ada.preview.ReadCheckControls
import com.ohyooo.my16ada.preview.ReadCheckUi
import com.ohyooo.my16ada.preview.setDriveText
import com.ohyooo.my16ada.sdk.DataState


internal class PreviewReadCheckView(private val dispatch: (PreviewAction) -> Unit) {
    private class PaintedRow(val layout: DirectoryItemBinding) {
        var row: Row? = null
        var expanded = false
    }

    private class Rows(private val inflater: LayoutInflater) : BaseAdapter() {
        var items: List<Row> = emptyList()
        var rendered: ReadCheckUi? = null
        var controls: ReadCheckControls? = null
        override fun getCount(): Int = items.size
        override fun getItem(position: Int): Row = items[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val painted = convertView?.tag as? PaintedRow
                ?: PaintedRow(DirectoryItemBinding.inflate(inflater, parent, false)).also { it.layout.root.tag = it }
            val binding = painted.layout
            val row = getItem(position)
            val key = controls?.expanded
            val expanded = key != null && key.first == row.lane && key.second == row.id
            if (painted.row === row && painted.expanded == expanded) return binding.root
            painted.row = row
            painted.expanded = expanded
            binding.directoryRowTitle.setDriveText(row.label)
            val context = binding.root.context
            binding.directoryRowNote.maxLines = if (expanded) Int.MAX_VALUE else 2
            binding.directoryRowNote.setDriveText(if (expanded) context.checkDetails(row) else
                context.getString(R.string.check_row_summary, context.getString(row.lane.title), context.checkValue(row)))
            return binding.root
        }
    }

    private val categories = mapOf(
        R.id.dev_filter_new to (Filter.NEW to R.string.check_new),
        R.id.dev_filter_cache to (Filter.CACHED to R.string.check_cached),
        R.id.dev_filter_existing to (Filter.EXISTING to R.string.check_existing),
        R.id.dev_filter_passive to (Filter.PASSIVE to R.string.check_passive_tab),
        R.id.dev_filter_receipt to (Filter.RECEIPT to R.string.check_receipt),
        R.id.dev_filter_unread to (Filter.UNREAD to R.string.check_unread),
        R.id.dev_filter_error to (Filter.ERROR to R.string.check_error),
        R.id.dev_filter_denied to (Filter.DENIED to R.string.check_denied),
    )

    private fun binding(root: View): ScreenReadOnlyCheckBinding =
        (root.getTag(R.id.dev_check_screen) as? ScreenReadOnlyCheckBinding)
            ?: ScreenReadOnlyCheckBinding.bind(root).also { root.setTag(R.id.dev_check_screen, it) }

    fun render(root: View, state: ReadCheckUi, controls: ReadCheckControls): Unit = with(binding(root)) {
        val context = root.context
        val report = state.report
        val rows = devCheckResults.adapter as? Rows ?: Rows(LayoutInflater.from(context)).also { adapter ->
            devCheckResults.adapter = adapter
            devCheckResults.setOnItemClickListener { _, _, position, _ ->
                dispatch(PreviewAction.ReadCheckRowClicked(adapter.getItem(position).key))
            }
            devStartReadCheck.setOnClickListener { dispatch(PreviewAction.ReadCheckClick) }
            devCheckFilters.setOnCheckedChangeListener { _, checked ->
                val filter = categories[checked]?.first ?: return@setOnCheckedChangeListener
                if (adapter.controls?.filter != filter) dispatch(PreviewAction.ReadCheckFilterSelected(filter))
            }
        }
        val previous = rows.rendered
        val previousControls = rows.controls
        val sameReport = previous != null && previous.report === report
        if (previous != null && sameReport && previous.active == state.active && previous.canStart == state.canStart &&
            previousControls == controls) return@with
        rows.rendered = state
        rows.controls = controls
        if (previousControls?.filter != controls.filter) {
            val checked = categories.entries.firstOrNull { it.value.first == controls.filter }?.key ?: R.id.dev_filter_new
            if (devCheckFilters.checkedRadioButtonId != checked) devCheckFilters.check(checked)
        }
        devStartReadCheck.isEnabled = state.canStart
        devCheckStatus.setDriveText(context.getText(report?.outcome?.label ?: if (state.active) {
            R.string.check_ready
        } else R.string.check_connect))
        if (!sameReport) {
            devCheckedCategory.setDriveText(report?.let {
                context.getString(R.string.check_scope, context.getString(it.androidProgress.label), it.androidFields,
                    context.getString(it.linuxProgress.label), it.linuxFields, it.vehicleFields, it.databaseFields, it.passiveCallbacks)
            } ?: context.getText(R.string.check_scope_initial))
            val regroup = previous?.report?.rows !== report?.rows
            val done = report != null && report.outcome != Outcome.RUNNING
            val priorDone = previous?.report?.let { it.outcome != Outcome.RUNNING } == true
            if (previous == null || regroup || done != priorDone) for ((id, category) in categories) {
                val count = report?.groups?.get(category.first)?.size ?: if (done) 0 else null
                val tab: TextView = devCheckFilters.findViewById(id)
                tab.setDriveText(context.getString(R.string.dev_live_tab,
                    count?.toString() ?: context.getString(R.string.dev_live_placeholder), context.getString(category.second)))
            }
        }
        val visible = report?.groups?.get(controls.filter).orEmpty()
        if (rows.items != visible || previousControls?.expanded != controls.expanded) {
            rows.items = visible
            rows.notifyDataSetChanged()
        }
        devCheckEmpty.visibility = if (visible.isEmpty()) View.VISIBLE else View.GONE
        devCheckEmpty.setDriveText(root.context.getText(if (report?.outcome == Outcome.RUNNING)
            R.string.check_waiting else R.string.check_no_match))
    }
}

internal val Outcome.label: Int get() = when (this) {
    Outcome.RUNNING -> R.string.dev_check_in_progress
    Outcome.COMPLETE -> R.string.dev_check_end
    Outcome.TIMEOUT -> R.string.check_timeout
    Outcome.NOT_ACCEPTED -> R.string.check_not_accepted
    Outcome.CANCELLED -> R.string.check_cancelled
}

internal fun Context.checkValue(row: Row): String = checkValue(row.state, row.value, row.receipt, row.existing)

internal fun Context.checkValue(
    state: DataState, display: String?, receipt: Boolean = false, existing: Boolean = false,
): String {
    val label = getString(if (state == DataState.OK && existing) R.string.check_existing else when (state) {
        DataState.OK -> R.string.dev_live_ok
        DataState.CACHED -> R.string.dev_live_cached
        DataState.WAITING -> R.string.dev_live_waiting
        DataState.UNAVAILABLE -> R.string.dev_live_missing
        DataState.DENIED -> R.string.dev_live_denied
        DataState.UNSUPPORTED -> R.string.dev_live_unsupported
        DataState.INVALID -> R.string.dev_live_invalid
        DataState.ERROR -> R.string.dev_live_error
    })
    val value = display ?: getString(R.string.dev_live_placeholder)
    val status = if (receipt) getString(R.string.check_row_summary, getString(R.string.check_receipt), label) else label
    return getString(R.string.directory_observation_at, value, status)
}

private fun Context.checkDetails(row: Row): String = buildString {
    append(checkValue(row))
    append('\n').append(getString(R.string.check_channel, row.id))
    if (row.source.isNotBlank()) append('\n').append(getString(R.string.check_source, row.source))
    if (row.time > 0L) append('\n').append(getString(R.string.check_observed, DateFormat.format("HH:mm:ss", row.time)))
    if (row.detail.isNotBlank()) append('\n').append(row.detail)
}
