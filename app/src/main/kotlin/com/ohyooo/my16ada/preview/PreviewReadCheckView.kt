package com.ohyooo.my16ada.preview

import android.content.Context
import android.text.format.DateFormat
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.DirectoryItemBinding
import com.ohyooo.my16ada.databinding.ScreenReadOnlyCheckBinding
import com.ohyooo.my16ada.preview.PreviewReadChecks.Filter
import com.ohyooo.my16ada.preview.PreviewReadChecks.Lane
import com.ohyooo.my16ada.preview.PreviewReadChecks.Outcome
import com.ohyooo.my16ada.preview.PreviewReadChecks.Row
import com.ohyooo.my16ada.sdk.DataState


internal class PreviewReadCheckView(private val dispatch: (PreviewAction) -> Unit) {
    private class Rows(private val inflater: LayoutInflater, private val selected: () -> Pair<Lane, String>?) : BaseAdapter() {
        var items: List<Row> = emptyList()
        override fun getCount(): Int = items.size
        override fun getItem(position: Int): Row = items[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val binding = convertView?.tag as? DirectoryItemBinding
                ?: DirectoryItemBinding.inflate(inflater, parent, false).also { it.root.tag = it }
            val row = getItem(position)
            binding.directoryRowTitle.text = row.label
            val context = binding.root.context
            val expanded = selected() == row.key
            binding.directoryRowNote.maxLines = if (expanded) Int.MAX_VALUE else 2
            binding.directoryRowNote.text = if (expanded) context.checkDetails(row) else
                context.getString(R.string.check_row_summary, context.getString(row.lane.title), context.checkValue(row))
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
    private var expanded: Pair<Lane, String>? = null
    private var lastOutcome: Outcome? = null

    fun render(root: View, state: ReadCheckUi): Unit = with(ScreenReadOnlyCheckBinding.bind(root)) {
        val context = root.context
        val report = state.report
        val newWindow = lastOutcome != Outcome.RUNNING && report?.outcome == Outcome.RUNNING
        lastOutcome = report?.outcome
        if (newWindow) {
            expanded = null
            devCheckFilters.check(R.id.dev_filter_new)
        }
        val rows = devCheckResults.adapter as? Rows ?: Rows(LayoutInflater.from(context)) { expanded }.also { adapter ->
            devCheckResults.adapter = adapter
            devCheckResults.setOnItemClickListener { _, _, position, _ ->
                val key = adapter.getItem(position).key
                expanded = if (expanded == key) null else key
                adapter.notifyDataSetChanged()
            }
            devStartReadCheck.setOnClickListener { dispatch(PreviewAction.ReadCheckClick) }
        }
        devStartReadCheck.isEnabled = state.canStart
        devCheckStatus.setDriveText(context.getText(report?.outcome?.label ?: if (state.active) {
            R.string.check_ready
        } else R.string.check_connect))
        devCheckedCategory.setDriveText(report?.let {
            context.getString(R.string.check_scope, context.getString(it.androidProgress.label), it.androidFields,
                context.getString(it.linuxProgress.label), it.linuxFields, it.vehicleFields, it.databaseFields, it.passiveCallbacks)
        } ?: context.getText(R.string.check_scope_initial))
        val summaries = report?.rows?.groupingBy(Row::filter)?.eachCount()
        for ((id, category) in categories) {
            val count = summaries?.get(category.first) ?: if (report == null || report.outcome == Outcome.RUNNING) null else 0
            val tab: View = devCheckFilters.findViewById(id)
            (tab as android.widget.TextView).setDriveText(
                context.getString(R.string.dev_live_tab, count?.toString() ?: context.getString(R.string.dev_live_placeholder),
                    context.getString(category.second)))
        }
        fun showFilteredRows() {
            val selected = categories[devCheckFilters.checkedRadioButtonId]?.first ?: Filter.NEW
            val visible = report?.rows?.filter { it.filter == selected }.orEmpty()
            if (rows.items != visible) {
                rows.items = visible
                rows.notifyDataSetChanged()
            }
            devCheckEmpty.visibility = if (visible.isEmpty()) View.VISIBLE else View.GONE
            devCheckEmpty.setDriveText(context.getText(if (report?.outcome == Outcome.RUNNING) R.string.check_waiting else R.string.check_no_match))
        }
        devCheckFilters.setOnCheckedChangeListener { _, _ -> showFilteredRows() }
        showFilteredRows()
    }
}

internal val Outcome.label: Int get() = when (this) {
    Outcome.RUNNING -> R.string.dev_check_in_progress
    Outcome.COMPLETE -> R.string.dev_check_end
    Outcome.TIMEOUT -> R.string.check_timeout
    Outcome.NOT_ACCEPTED -> R.string.check_not_accepted
    Outcome.CANCELLED -> R.string.check_cancelled
}

internal fun Context.checkValue(row: Row): String {
    val state = getString(if (row.state == DataState.OK && row.existing) R.string.check_existing else when (row.state) {
        DataState.OK -> R.string.dev_live_ok
        DataState.CACHED -> R.string.dev_live_cached
        DataState.WAITING -> R.string.dev_live_waiting
        DataState.UNAVAILABLE -> R.string.dev_live_missing
        DataState.DENIED -> R.string.dev_live_denied
        DataState.UNSUPPORTED -> R.string.dev_live_unsupported
        DataState.INVALID -> R.string.dev_live_invalid
        DataState.ERROR -> R.string.dev_live_error
    })
    val value = row.value ?: getString(R.string.dev_live_placeholder)
    val status = if (row.receipt) getString(R.string.check_row_summary, getString(R.string.check_receipt), state) else state
    return getString(R.string.directory_observation_at, value, status)
}

private fun Context.checkDetails(row: Row): String = buildString {
    append(checkValue(row))
    append('\n').append(getString(R.string.check_channel, row.id))
    if (row.source.isNotBlank()) append('\n').append(getString(R.string.check_source, row.source))
    if (row.time > 0L) append('\n').append(getString(R.string.check_observed, DateFormat.format("HH:mm:ss", row.time)))
    if (row.detail.isNotBlank()) append('\n').append(row.detail)
}
