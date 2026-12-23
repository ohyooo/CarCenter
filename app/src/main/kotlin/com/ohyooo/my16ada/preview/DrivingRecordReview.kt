package com.ohyooo.my16ada.preview

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.DialogClearDrivingRecordsBinding
import com.ohyooo.my16ada.databinding.DialogExportDrivingRouteBinding
import com.ohyooo.my16ada.databinding.ItemDrivingRecordBinding
import com.ohyooo.my16ada.databinding.ScreenDrivingRecordDetailsBinding
import com.ohyooo.my16ada.databinding.ScreenDrivingRecordEventsBinding
import com.ohyooo.my16ada.databinding.ScreenDrivingRecordHistoryBinding
import com.ohyooo.my16ada.databinding.ScreenDrivingRecordPrivacyBinding
import com.ohyooo.my16ada.databinding.ScreenDrivingRecordRouteBinding
import com.ohyooo.my16ada.preview.ReviewRoute.*
import java.util.Date

internal class DrivingRecordReview(
    private val activity: Activity,
    private val navigate: (ReviewRoute) -> Unit,
    private val changed: () -> Unit,
) {
    private val store = DrivingRecordStore(activity)
    private var items: List<DrivingRecord> = emptyList()
    private var historyAdapter: HistoryAdapter? = null
    private val main = Handler(Looper.getMainLooper())
    private var reviewing = false
    private var historyGeneration = 0L
    private var expiresAt = Long.MAX_VALUE
    private val expire = Runnable {
        releaseHistory()
        rerender()
    }
    private var loaded = false
    private var failed = false
    private var loading = false
    private var reloadAfter = false
    private var closed = false
    private var selectedId: Long? = null
    private var loadedRouteId: Long? = null
    private var loadingRouteId: Long? = null
    private var routeLoadGeneration = 0L
    private var trackPermission = false
    private var routeError = false
    private var points: List<RecordedFix> = emptyList()
    private var driving = false
    private var foreground = false
    private var playback: ValueAnimator? = null
    private var playbackSurface: ScreenDrivingRecordRouteBinding? = null
    private var pointIndex = 0
    private var optionDialog: Dialog? = null
    private var version = 0L
    private var renderedVersion = -1L
    private var latestRoot: View? = null

    val capture = DrivingRecordCapture(activity, store, { saved ->
        if (!closed) {
            if (saved) reload() else {
                toast(R.string.record_not_saved)
                rerender()
            }
        }
    }, ::rerender)

    fun foreground(active: Boolean) {
        if (foreground != active) version++
        foreground = active
        if (active && capture.retentionDays > 0) {
            store.pruneExpired(capture.retentionDays) {
                if (!closed && it.isFailure) toast(R.string.record_history_error)
            }
        } else if (!active) {
            optionDialog?.dismiss()
            optionDialog = null
            releaseHistory()
        }
        capture.foreground(active)
    }

    fun session(active: Boolean) {
        if (driving != active) version++
        driving = active
        if (active) clearRoute()
        capture.session(active)
    }

    fun saveSelection(): Long = selectedId ?: 0L
    fun restoreSelection(id: Long) { selectedId = id.takeIf { it > 0 } }

    fun close() {
        if (closed) return
        foreground(false)
        session(false)
        closed = true
        store.close()
    }

    fun preparePage(route: ReviewRoute) {
        if (closed) return
        if (route != DRIVING_RECORD_HISTORY) clearHistoryAdapter()
        if (route != DRIVING_RECORD_ROUTE && (loadedRouteId != null || loadingRouteId != null)) {
            clearRoute()
            version++
        }
        val visible = foreground && ReviewCatalog.byId[route]?.let { ReviewCatalog.byId[it.base]?.group } == ReviewGroup.RECORD
        if (!visible) {
            if (reviewing) releaseHistory()
            return
        }
        if (System.currentTimeMillis() >= expiresAt) releaseHistory()
        reviewing = true
        if (!loaded && !loading && !failed) reload()
        if (route != DRIVING_RECORD_ROUTE) return

        if (driving) return
        val granted = capture.permissionGranted()
        if (trackPermission != granted) {
            trackPermission = granted
            version++
        }
        if (!granted) {
            if (loadedRouteId != null || loadingRouteId != null) {
                clearRoute()
                version++
            }
            return
        }
        val record = selected() ?: return
        val id = record.id
        if (record.pointCount <= 0 || id == loadedRouteId || id == loadingRouteId) return

        val generation = ++routeLoadGeneration
        loadingRouteId = id
        version++
        store.points(id, capture.retentionDays) {
            if (closed || generation != routeLoadGeneration) return@points
            loadingRouteId = null
            if (id == selectedId && mayReadTrack()) {
                loadedRouteId = id
                routeError = it.isFailure
                points = it.getOrDefault(emptyList())
                pointIndex = 0
            }
            rerender()
        }
    }

    fun render(root: View, route: ReviewRoute) {
        if (latestRoot === root && renderedVersion == version) return
        latestRoot = root
        renderedVersion = version
        when (route) {
            DRIVING_RECORD_HISTORY -> history(ScreenDrivingRecordHistoryBinding.bind(root))
            DRIVING_RECORD_DETAILS -> details(ScreenDrivingRecordDetailsBinding.bind(root), selected())
            SECOND_DRIVING_RECORD, THIRD_DRIVING_RECORD ->
                details(ScreenDrivingRecordDetailsBinding.bind(root), null)
            DRIVING_RECORD_EVENTS -> gear(ScreenDrivingRecordEventsBinding.bind(root))
            DRIVING_RECORD_ROUTE -> route(ScreenDrivingRecordRouteBinding.bind(root))
            DRIVING_RECORD_PRIVACY -> privacy(ScreenDrivingRecordPrivacyBinding.bind(root))

            DRIVING_RECORD_METRICS -> Unit
            else -> Unit
        }
    }

    fun prepareModal(root: View, page: ReviewRoute) {
        when (page) {
            CLEAR_DRIVING_RECORDS -> {
                val ui = DialogClearDrivingRecordsBinding.bind(root)
                val list = items
                root.tag = list
                ui.recordDeleteList.adapter = ArrayAdapter(activity, android.R.layout.simple_list_item_multiple_choice,
                    list.map { period(it) })
                ui.dialogSelectedRecords.setText(if (list.isEmpty()) R.string.record_history_empty else R.string.record_delete_choose)
                ui.dialogConfirm.isEnabled = false
                ui.recordDeleteList.setOnItemClickListener { _, _, _, _ ->
                    ui.dialogConfirm.isEnabled = ui.recordDeleteList.checkedItemCount > 0
                }
            }
            EXPORT_DRIVING_ROUTE -> {
                val ui = DialogExportDrivingRouteBinding.bind(root)
                val item = selected()
                val canExport = mayReadTrack() && item != null && item.pointCount > 0 && item.id == loadedRouteId && points.isNotEmpty()
                root.tag = if (canExport) item.id else null
                if (item != null) ui.dialogPeriod.text = period(item)
                if (canExport) ui.dialogPoints.text = activity.getString(R.string.record_track_count, points.size)
                ui.dialogDestination.text = activity.getString(R.string.record_export_destination, store.exportDirectory().path)
                ui.recordExportLocal.isEnabled = canExport
                ui.dialogConfirm.isEnabled = false
                ui.recordExportLocal.setOnCheckedChangeListener { _, checked -> ui.dialogConfirm.isEnabled = canExport && checked }
            }
            else -> Unit
        }
    }

    fun confirmModal(root: View, route: ReviewRoute) {
        when (route) {
            CLEAR_DRIVING_RECORDS -> {
                val ui = DialogClearDrivingRecordsBinding.bind(root)
                val snapshot = root.tag as? List<*> ?: return
                val selected = snapshot.mapIndexedNotNull { index, value ->
                    (value as? DrivingRecord)?.id?.takeIf { ui.recordDeleteList.isItemChecked(index) }
                }.toSet()
                if (selected.isEmpty()) return
                store.delete(selected) {
                    if (closed) return@delete
                    it.onSuccess { count ->
                        if (selectedId?.let(selected::contains) == true) { selectedId = null; clearRoute() }
                        if (foreground) Toast.makeText(activity,
                            activity.getString(R.string.record_delete_done, count), Toast.LENGTH_SHORT).show()
                        reload()
                    }.onFailure { toast(R.string.record_delete_failed) }
                }
            }
            EXPORT_DRIVING_ROUTE -> {
                val id = root.tag as? Long ?: return
                val ui = DialogExportDrivingRouteBinding.bind(root)
                if (!ui.recordExportLocal.isChecked || id != selectedId || !mayReadTrack()) return
                store.export(id, capture.retentionDays, capture::permissionGranted) {
                    if (closed) return@export
                    it.onSuccess { file ->
                        if (foreground) previewMessageDialog(activity,
                            activity.getString(R.string.record_export_saved, file.path)).show()
                    }.onFailure { toast(R.string.record_export_failed) }
                }
            }
            else -> Unit
        }
    }

    private fun history(ui: ScreenDrivingRecordHistoryBinding) {
        ui.tripRecordSaveError.visibility = if (capture.lastSaveFailed) View.VISIBLE else View.GONE
        ui.tripRecordList.emptyView = ui.tripRecordHistoryEmpty
        ui.tripRecordHistoryEmpty.setText(when {
            failed -> R.string.record_history_error
            !loaded -> R.string.record_loading
            else -> R.string.record_history_empty
        })
        val adapter = ui.tripRecordList.adapter as? HistoryAdapter ?: HistoryAdapter().also {
            ui.tripRecordList.adapter = it
        }
        historyAdapter = adapter
        adapter.replace(items)
        ui.tripRecordList.setOnItemClickListener { _, _, position, _ ->
            selectedId = adapter.getItem(position).id
            clearRoute()
            rerender()
            navigate(DRIVING_RECORD_DETAILS)
        }
    }

    private fun details(ui: ScreenDrivingRecordDetailsBinding, record: DrivingRecord?) {
        ui.tripDriveDate.text = record?.let(::period) ?: activity.getText(R.string.trip_drive1_date)
        ui.tripDriveCompleteness.setText(if (record != null) R.string.record_partial else R.string.trip_record_state)
        ui.tripDurationValue.text = record?.let { duration(it.durationMillis) } ?: activity.getText(R.string.trip_dash)
        ui.tripDurationUnit.visibility = View.GONE
        ui.tripDriveDistanceUnit.visibility = View.GONE
        ui.tripDriveConsumptionUnit.visibility = View.GONE
        ui.tripRecordValidationNotice.setText(if (record != null) R.string.record_no_duration else R.string.record_detail_empty)
        ui.tripBehaviour.isEnabled = false
        ui.tripBehaviourArrow.visibility = View.GONE
        val gear = record?.gearReports?.let { it > 0 } == true
        ui.tripShifts.isEnabled = gear
        ui.tripShiftsArrow.visibility = if (gear) View.VISIBLE else View.GONE
        ui.tripShiftsDetail.setText(if (gear) R.string.record_gear_seen else R.string.record_gear_unknown)
        val route = record?.pointCount?.let { it > 0 } == true
        ui.tripRoute.isEnabled = route
        ui.tripRouteArrow.visibility = if (route) View.VISIBLE else View.GONE
        if (!route) ui.tripRouteDetail.setText(R.string.trip_route_empty)
        else ui.tripRouteDetail.text = activity.getString(R.string.record_track_count, record.pointCount)
    }

    private fun gear(ui: ScreenDrivingRecordEventsBinding) {
        val record = selected()
        val value = record?.lastGear
        val time = record?.lastGearAt
        if (record != null && value != null && time != null && record.gearReports > 0) {
            ui.tripRecordGearProof.text = activity.getString(R.string.record_gear_actual, value, clock(time), record.gearReports)
        } else ui.tripRecordGearProof.setText(R.string.record_gear_unknown)
    }

    private fun privacy(ui: ScreenDrivingRecordPrivacyBinding) {
        ui.tripStatistics.setOnCheckedChangeListener(null)
        ui.tripStatistics.isChecked = capture.statsEnabled
        ui.tripStatistics.setOnCheckedChangeListener { _, checked -> capture.setStats(checked) }
        ui.tripGps.setOnCheckedChangeListener(null)
        ui.tripGps.isChecked = capture.gpsEnabled
        ui.tripGps.isEnabled = capture.canStartGps
        ui.tripGpsState.setText(capture.gpsStatus)
        ui.tripGps.setOnCheckedChangeListener { _, checked ->
            if (!checked) capture.stopGps()
            else {
                ui.tripGps.setOnCheckedChangeListener(null)
                ui.tripGps.isChecked = false
                optionDialog?.dismiss()
                optionDialog = previewMessageDialog(activity, activity.getText(R.string.record_gps_on_message),
                    title = R.string.record_gps_on_title, negative = android.R.string.cancel,
                    onConfirm = { capture.startGps() }, onCancel = ::rerender).apply { show() }
            }
        }
        val index = DAYS.indexOf(capture.retentionDays).coerceAtLeast(0)
        ui.tripRecordRetentionValue.setText(DAY_LABELS[index])
        ui.tripRecordRetention.setOnClickListener { retention(index) }
        ui.tripDeleteRecords.isEnabled = items.isNotEmpty()
        ui.tripRecordDeleteStatus.setText(when {
            capture.lastSaveFailed -> R.string.record_not_saved
            failed -> R.string.record_history_error
            items.isEmpty() -> R.string.record_history_empty
            else -> R.string.trip_delete_note
        })
    }

    private fun retention(initial: Int) {
        optionDialog?.dismiss()
        optionDialog = previewChoiceDialog(activity, R.string.trip_retention,
            DAY_LABELS.map(activity::getText), selected = initial) { selected ->
            if (selected != initial) {
                optionDialog = previewMessageDialog(activity, activity.getText(R.string.record_retention_note),
                    title = R.string.trip_retention, negative = android.R.string.cancel, onConfirm = {
                        capture.setRetention(DAYS[selected])
                        reload()
                    }).apply { show() }
            }
        }.apply { show() }
    }

    private fun route(ui: ScreenDrivingRecordRouteBinding) {
        val record = selected()
        val allowed = foreground && !driving && trackPermission
        val fixes = points.takeIf { allowed && record?.id == loadedRouteId }.orEmpty()
        ui.tripRecordPlot.readings(fixes)
        ui.tripRecordPlot.visibility = if (fixes.isNotEmpty()) View.VISIBLE else View.GONE
        ui.tripRouteEmpty.visibility = if (fixes.isEmpty()) View.VISIBLE else View.GONE
        ui.tripRouteEmpty.setText(when {
            driving -> R.string.record_track_parked
            record?.pointCount?.let { it > 0 } == true && !trackPermission -> R.string.record_track_permission
            loadingRouteId != null -> R.string.record_loading
            routeError -> R.string.record_track_error
            else -> R.string.trip_route_empty
        })
        ui.tripRecordRouteDate.text = if (fixes.isNotEmpty()) activity.getString(R.string.record_track_count, fixes.size)
            else activity.getText(R.string.trip_route_date)
        ui.tripRecordGapStatus.setText(when {
            fixes.isEmpty() -> R.string.trip_break
            fixes.drop(1).any(RecordedFix::newSegment) -> R.string.record_track_gap
            else -> R.string.record_track_no_gap
        })
        ui.tripExport.isEnabled = fixes.isNotEmpty()
        ui.tripPlayback.isEnabled = fixes.size > 1
        if (fixes.isEmpty()) {
            ui.tripPlayback.setText(R.string.trip_play)
            ui.tripPlaybackProgress.setText(R.string.trip_dash_timeline)
            ui.tripRouteProgress.progress = 0
        } else if (playback == null) showPoint(ui, fixes, pointIndex)
        ui.tripPlayback.setOnClickListener {
            if (playback != null) stopPlayback()
            else if (mayReadTrack() && fixes.size > 1) play(ui, fixes)
        }
        playbackSurface = ui
        if (ui.root.getTag(R.id.trip_record_plot) == null) {
            ui.root.setTag(R.id.trip_record_plot, true)
            ui.root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) = Unit
                override fun onViewDetachedFromWindow(view: View) {
                    if (playbackSurface?.root === view) {
                        clearRoute()
                        version++
                    }
                }
            })
        }
    }

    private fun play(ui: ScreenDrivingRecordRouteBinding, fixes: List<RecordedFix>) {
        if (pointIndex >= fixes.lastIndex) showPoint(ui, fixes, 0)
        val begin = fixes[pointIndex].offsetMillis
        val end = fixes.last().offsetMillis
        ui.tripPlayback.setText(R.string.record_track_pause)
        playback = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ((end - begin) / 10).coerceIn(1_000L, 120_000L)
            interpolator = LinearInterpolator()
            addUpdateListener {
                if (!mayReadTrack()) {
                    clearRoute()
                    rerender()
                    return@addUpdateListener
                }
                val offset = begin + ((end - begin) * (it.animatedValue as Float)).toLong()
                val position = fixes.binarySearchBy(offset, selector = RecordedFix::offsetMillis)
                val next = (if (position >= 0) position else -position - 2).coerceAtLeast(0)
                if (next != pointIndex) showPoint(ui, fixes, next)
                if (offset >= end) stopPlayback()
            }
        }.also { it.start() }
    }

    private fun showPoint(ui: ScreenDrivingRecordRouteBinding, fixes: List<RecordedFix>, index: Int) {
        pointIndex = index.coerceIn(fixes.indices)
        ui.tripRecordPlot.position(pointIndex)
        ui.tripRouteProgress.max = fixes.lastIndex.coerceAtLeast(1)
        ui.tripRouteProgress.progress = pointIndex
        ui.tripPlaybackProgress.text = activity.getString(R.string.record_track_time, shortTime(fixes.first().timeMillis),
            shortTime(fixes[pointIndex].timeMillis), shortTime(fixes.last().timeMillis))
    }

    private fun stopPlayback() {
        playback?.cancel()
        playback = null
        playbackSurface?.tripPlayback?.setText(R.string.trip_play)
    }

    private fun clearRoute() {
        stopPlayback()
        playbackSurface?.tripPlayback?.setOnClickListener(null)
        playbackSurface?.tripRecordPlot?.readings(emptyList())
        playbackSurface = null
        loadedRouteId = null
        loadingRouteId = null
        routeLoadGeneration++
        routeError = false
        points = emptyList()
        pointIndex = 0
    }

    private fun mayReadTrack() = foreground && !driving && capture.permissionGranted()
    private fun selected() = items.firstOrNull { it.id == selectedId }

    private fun clearHistoryAdapter() {
        historyAdapter?.replace(emptyList())
        historyAdapter = null
    }

    private fun releaseHistory() {
        clearHistoryAdapter()
        main.removeCallbacks(expire)
        expiresAt = Long.MAX_VALUE
        reviewing = false
        historyGeneration++
        loading = false
        reloadAfter = false
        loaded = false
        failed = false
        items = emptyList()
        latestRoot = null
        clearRoute()
        version++
    }

    private fun reload() {
        if (!reviewing) return
        if (loading) { reloadAfter = true; return }
        loading = true
        val request = historyGeneration
        val days = capture.retentionDays
        store.all(days) {
            if (closed || request != historyGeneration) return@all
            loading = false
            loaded = true
            failed = it.isFailure
            items = it.getOrDefault(emptyList())
            main.removeCallbacks(expire)
            val oldest = items.minOfOrNull { record -> record.endedAt }
            expiresAt = if (days > 0 && oldest != null) oldest + days * MILLIS_PER_DAY + 1 else Long.MAX_VALUE
            if (expiresAt != Long.MAX_VALUE) {
                main.postDelayed(expire, (expiresAt - System.currentTimeMillis()).coerceAtLeast(1L))
            }
            if (selectedId != null && selected() == null) { selectedId = null; clearRoute() }
            rerender()
            if (reloadAfter) { reloadAfter = false; reload() }
        }
    }

    private fun rerender() {
        if (closed) return
        version++
        changed()
    }

    private fun toast(res: Int) {
        if (foreground) Toast.makeText(activity, res, Toast.LENGTH_SHORT).show()
    }

    private fun period(record: DrivingRecord): String =
        activity.getString(R.string.record_period, clock(record.beganAt), clock(record.endedAt))

    private fun clock(millis: Long): String = Date(millis).let {
        DateFormat.getDateFormat(activity).format(it) + " " + DateFormat.getTimeFormat(activity).format(it)
    }

    private fun shortTime(millis: Long): String = DateFormat.getTimeFormat(activity).format(Date(millis))

    private fun duration(millis: Long): String {
        val seconds = millis / 1000
        return activity.getString(R.string.record_duration, seconds / 3600, seconds / 60 % 60, seconds % 60)
    }

    private inner class HistoryAdapter : BaseAdapter() {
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
    }

    private companion object {
        val DAYS = intArrayOf(0, 7, 30)
        val DAY_LABELS = intArrayOf(R.string.record_retention_forever, R.string.record_retention_seven, R.string.record_retention_thirty)
    }
}
