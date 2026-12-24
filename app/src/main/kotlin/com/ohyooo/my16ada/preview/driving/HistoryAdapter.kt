package com.ohyooo.my16ada.preview.driving

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.BaseAdapter
import android.widget.ListView
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.ItemDrivingRecordBinding
import com.ohyooo.my16ada.preview.DrivingRecord

internal class RecordHistoryAnchor(val position: Int, val top: Int) {
    var waitingForLayout = false
}

internal var ListView.recordHistoryAnchor: RecordHistoryAnchor?
    get() = getTag(R.id.trip_record_list) as? RecordHistoryAnchor
    set(value) = setTag(R.id.trip_record_list, value)

internal class HistoryAdapter(
    private val activity: Activity,
    private val period: (DrivingRecord) -> String,
    private val duration: (Long) -> String,
) : BaseAdapter() {
    private var records: List<DrivingRecord> = emptyList()
    fun replace(value: List<DrivingRecord>) {
        if (records != value) { records = value; notifyDataSetChanged() }
    }

    override fun getCount(): Int = records.size
    override fun getItem(position: Int): DrivingRecord = records[position]
    override fun getItemId(position: Int): Long = records[position].id
    override fun hasStableIds(): Boolean = true
    override fun getView(position: Int, convert: View?, parent: ViewGroup): View {
        val row = convert?.tag as? ItemDrivingRecordBinding
            ?: ItemDrivingRecordBinding.inflate(activity.layoutInflater, parent, false).also { it.root.tag = it }
        val item = getItem(position)
        row.recordPeriod.text = period(item)
        row.recordSummary.text = activity.getString(R.string.record_list_summary, duration(item.durationMillis))
        return row.root
    }

    fun restorePosition(list: ListView) {
        val anchor = list.recordHistoryAnchor ?: return
        if (anchor.position !in 0 until list.count) {
            list.recordHistoryAnchor = null
            return
        }
        if (anchor.waitingForLayout) return
        anchor.waitingForLayout = true
        val observer = list.viewTreeObserver
        observer.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                (if (observer.isAlive) observer else list.viewTreeObserver).removeOnPreDrawListener(this)
                anchor.waitingForLayout = false
                if (list.recordHistoryAnchor !== anchor || records.isEmpty()) return true
                list.recordHistoryAnchor = null
                if (anchor.position !in 0 until list.count) return true
                list.setSelectionFromTop(anchor.position, anchor.top)
                return false
            }
        })
    }
}
