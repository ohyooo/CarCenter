package com.ohyooo.my16ada.preview.driving

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.BaseAdapter
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.DialogClearDrivingRecordsBinding
import com.ohyooo.my16ada.databinding.DialogExportDrivingRouteBinding
import com.ohyooo.my16ada.databinding.ScreenDrivingRecordDetailsBinding
import com.ohyooo.my16ada.databinding.ScreenDrivingRecordEventsBinding
import com.ohyooo.my16ada.databinding.ScreenDrivingRecordHistoryBinding
import com.ohyooo.my16ada.databinding.ScreenDrivingRecordPrivacyBinding
import com.ohyooo.my16ada.databinding.ScreenDrivingRecordRouteBinding
import com.ohyooo.my16ada.preview.DrivingRecord
import com.ohyooo.my16ada.preview.DrivingRecordCapture
import com.ohyooo.my16ada.preview.DrivingRecordStore
import com.ohyooo.my16ada.preview.MILLIS_PER_DAY
import com.ohyooo.my16ada.preview.RecordedFix
import com.ohyooo.my16ada.preview.ReviewCatalog
import com.ohyooo.my16ada.preview.ReviewGroup
import com.ohyooo.my16ada.preview.ReviewRoute
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.preview.setDriveText
import com.ohyooo.my16ada.preview.tripBinding
import com.ohyooo.my16ada.preview.ui.previewChoiceDialog
import com.ohyooo.my16ada.preview.ui.previewMessageDialog
import java.util.Date
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

internal class DrivingRecordReview(
    private val activity: Activity,
    private val navigate: (ReviewRoute) -> Unit,
    private val historyModel: RecordHistoryViewModel,
) {
    private val store = DrivingRecordStore(activity)
    private var selectedRecord: DrivingRecord? = null
    private val selectedId: Long? get() = historyModel.state.value.selectedId
    private var items: List<DrivingRecord> = emptyList()

    init {

        historyModel.dispatch(RecordHistoryIntent.Release)
    }

    private var historyAdapter: HistoryAdapter? = null
    private val main = Handler(Looper.getMainLooper())
    private var historyLimit = PAGE_SIZE
    private var hasMore = false
    private var reviewing = false
    private var historyGeneration = 0L
    private var expiresAt = Long.MAX_VALUE
    private val expire = Runnable {
        releaseHistory()
        prepareAttachedPage()
    }
    private var closed = false
    private var loadedRouteId: Long? = null
    private var loadingRouteId: Long? = null
    private var routeLoadGeneration = 0L
    private var trackPermission = false
    private var trackParked = false
    private var routeError = false
    private var points: List<RecordedFix> = emptyList()
    private var routeHasGap = false
    @Volatile private var exportConsent: Any? = null
    private var foreground = false
    private val clockChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_TIME_CHANGED && foreground && capture.retentionDays > 0) {
                val wasReviewing = reviewing
                releaseHistory()
                if (wasReviewing) prepareAttachedPage() else pruneHistory()
            }
        }
    }
    private var playback: ValueAnimator? = null
    private var playbackSurface: ScreenDrivingRecordRouteBinding? = null
    private var pointIndex = 0
    private var optionDialog: Dialog? = null
    private var recorderFailed = false
    private var version = 0L
    private var renderedVersion = -1L
    private var renderedHistory: RecordHistoryUiState? = null
    private class RecordPage(val root: View, val route: ReviewRoute) {
        val owner = requireNotNull(root.findViewTreeLifecycleOwner())
        val started get() = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    }
    private var attached: RecordPage? = null
    private var collection: Job? = null
    private var paintQueued = false
    private val paint = Runnable {
        paintQueued = false
        renderAttached()
    }

    val capture = DrivingRecordCapture(activity, store, { saved ->
        if (!closed) {
            if (saved) reload() else {
                toast(R.string.record_not_saved)
                rerender()
            }
        }
    }, ::rerender)

    fun foreground(active: Boolean) {
        if (foreground == active) return
        ownerChanged()
        foreground = active
        if (active) {

            activity.registerReceiver(clockChanged, IntentFilter(Intent.ACTION_TIME_CHANGED))
            if (capture.retentionDays > 0) pruneHistory()
        } else {
            activity.unregisterReceiver(clockChanged)
            optionDialog?.dismiss()
            optionDialog = null
            releaseHistory()
        }
        capture.foreground(active)

        if (!active) renderAttached()
    }

    private fun pruneHistory() {
        store.pruneExpired(capture.retentionDays) {
            if (!closed && it.isFailure) toast(R.string.record_history_error)
        }
    }

    fun session(active: Boolean) {
        clearRoute()
        ownerChanged()
        capture.session(active)
    }

    fun updateRecorderFailure(failed: Boolean) {
        if (recorderFailed == failed) return
        recorderFailed = failed
        ownerChanged()
    }

    fun saveSelection(): Long = selectedId ?: 0L
    fun restoreSelection(id: Long) {
        val restored = id.takeIf { it > 0 }
        selectedRecord = restored?.let { key -> items.firstOrNull { it.id == key } }
        historyModel.dispatch(RecordHistoryIntent.Select(restored))
    }

    private fun select(record: DrivingRecord?) {
        selectedRecord = record
        historyModel.dispatch(RecordHistoryIntent.Select(record?.id))
    }

    fun close() {
        if (closed) return
        detach()
        foreground(false)
        session(false)
        closed = true
        store.close()
    }

    private fun isRecordPage(route: ReviewRoute): Boolean =
        ReviewCatalog.byId[route]?.let { ReviewCatalog.byId[it.base]?.group } == ReviewGroup.RECORD

    fun attach(root: View, route: ReviewRoute) {
        if (attached?.root === root && attached?.route == route) {
            preparePage(route)
            return
        }
        detach()
        if (!isRecordPage(route)) {
            preparePage(route)
            return
        }

        val history = historyModel.state.value
        if (history.result == RecordHistoryResult.FAILED && history.read == RecordHistoryRead.IDLE) releaseHistory()

        val needAll = route == DRIVING_RECORD_PRIVACY && reviewing
        val page = RecordPage(root, route)
        attached = page
        preparePage(route)
        if (needAll) reload()
        collection = page.owner.lifecycleScope.launch {
            page.owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                historyModel.state.collect {
                    if (attached === page) requestPaint()
                }
            }
        }
    }

    fun leavePage(next: ReviewRoute? = null) {
        if (attached != null) detach()
        optionDialog?.dismiss()
        optionDialog = null
        if (!reviewing) return
        if (foreground && next != null && isRecordPage(next) && System.currentTimeMillis() < expiresAt) {


            clearRoute()
        } else releaseHistory()
    }

    private fun detach() {
        collection?.cancel()
        collection = null
        main.removeCallbacks(paint)
        paintQueued = false
        attached = null
        renderedHistory = null
        clearHistoryAdapter()
    }

    private fun prepareAttachedPage() {
        attached?.takeIf { it.root.parent != null }?.let { preparePage(it.route) }
    }

    fun preparePage(route: ReviewRoute) {
        if (closed) return
        if (route != DRIVING_RECORD_HISTORY) clearHistoryAdapter()
        if (route != DRIVING_RECORD_ROUTE && (loadedRouteId != null || loadingRouteId != null)) {
            clearRoute()
            ownerChanged()
        }
        val visible = foreground && isRecordPage(route)
        if (!visible) {
            if (reviewing) releaseHistory()
            return
        }
        if (System.currentTimeMillis() >= expiresAt) releaseHistory()
        reviewing = true
        if (historyModel.state.value.needsInitialRead) reload()
        if (route != DRIVING_RECORD_ROUTE) return

        val granted = capture.permissionGranted()
        val parked = capture.parked
        if (trackPermission != granted || trackParked != parked) {
            trackPermission = granted
            trackParked = parked
            ownerChanged()
        }
        val record = selectedRecord
        if (!parked || !granted || record == null || System.currentTimeMillis() >= deadline(record)) {
            if (loadedRouteId != null || loadingRouteId != null) {
                clearRoute()
                ownerChanged()
            }
            return
        }
        val id = record.id
        if (record.pointCount <= 0 || id == loadedRouteId || id == loadingRouteId) return

        val generation = ++routeLoadGeneration
        loadingRouteId = id
        ownerChanged()
        store.points(id, capture.retentionDays) {
            if (closed || generation != routeLoadGeneration) return@points
            loadingRouteId = null
            if (id == selectedId && mayReadTrack(selectedRecord)) {
                loadedRouteId = id
                routeError = it.isFailure
                points = it.getOrDefault(emptyList())
                routeHasGap = (1 until points.size).any { index -> points[index].newSegment }
                pointIndex = 0
            }
            rerender()
        }
    }

    private fun requestPaint() {
        if (paintQueued || closed || attached?.started != true) return
        paintQueued = true
        main.post(paint)
    }

    private fun renderAttached() {
        val page = attached ?: return
        if (closed || page.root.parent == null || !page.started) return
        val state = historyModel.state.value
        val previous = renderedHistory
        val sameSummary = renderedVersion == version && previous != null &&
            previous.selectedId == state.selectedId && previous.result == state.result &&
            previous.read == state.read &&
            previous.summaryRevision == state.summaryRevision
        renderedHistory = state
        if (sameSummary) {

            if (previous.playing != state.playing && page.route == DRIVING_RECORD_ROUTE) {
                playbackSurface?.let { renderPlaybackLabel(it, state) }
            }
            return
        }
        renderedVersion = version
        val root = page.root
        when (page.route) {
            DRIVING_RECORD_HISTORY -> history(root.tripBinding(ScreenDrivingRecordHistoryBinding::bind), state)
            DRIVING_RECORD_DETAILS -> details(root.tripBinding(ScreenDrivingRecordDetailsBinding::bind), selectedRecord, state)
            SECOND_DRIVING_RECORD, THIRD_DRIVING_RECORD ->
                details(root.tripBinding(ScreenDrivingRecordDetailsBinding::bind), null, state)
            DRIVING_RECORD_EVENTS -> gear(root.tripBinding(ScreenDrivingRecordEventsBinding::bind), state)
            DRIVING_RECORD_ROUTE -> route(root.tripBinding(ScreenDrivingRecordRouteBinding::bind), state)
            DRIVING_RECORD_PRIVACY -> privacy(root.tripBinding(ScreenDrivingRecordPrivacyBinding::bind), state)

            DRIVING_RECORD_METRICS -> Unit
            else -> Unit
        }
    }

    fun prepareModal(root: View, page: ReviewRoute) {
        when (page) {
            CLEAR_DRIVING_RECORDS -> {
                val ui = DialogClearDrivingRecordsBinding.bind(root)
                val list = items
                ui.recordDeleteList.adapter = object : BaseAdapter() {
                    override fun getCount() = list.size
                    override fun getItem(position: Int) = list[position]
                    override fun getItemId(position: Int) = list[position].id
                    override fun hasStableIds() = true
                    override fun getView(position: Int, convert: View?, parent: ViewGroup): View {
                        val row = convert as? TextView ?: activity.layoutInflater.inflate(
                            android.R.layout.simple_list_item_multiple_choice, parent, false) as TextView
                        row.text = period(list[position])
                        return row
                    }
                }
                ui.dialogSelectedRecords.setText(if (list.isEmpty()) R.string.record_history_empty else R.string.record_delete_choose)
                ui.dialogConfirm.isEnabled = false
                ui.recordDeleteList.setOnItemClickListener { _, _, _, _ ->
                    ui.dialogConfirm.isEnabled = ui.recordDeleteList.checkedItemCount > 0
                }
            }
            EXPORT_DRIVING_ROUTE -> {
                val ui = DialogExportDrivingRouteBinding.bind(root)
                val item = selectedRecord
                val canExport = item != null && mayReadTrack(item) && item.pointCount > 0 &&
                    item.id == loadedRouteId && points.isNotEmpty()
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
                val selected = ui.recordDeleteList.checkedItemIds.toSet()
                if (selected.isEmpty()) return
                store.delete(selected) {
                    if (closed) return@delete
                    it.onSuccess { count ->
                        if (selectedId?.let(selected::contains) == true) { clearRoute(); select(null) }
                        if (foreground) Toast.makeText(activity,
                            activity.getString(R.string.record_delete_done, count), Toast.LENGTH_SHORT).show()
                        reload()
                    }.onFailure { toast(R.string.record_delete_failed) }
                }
            }
            EXPORT_DRIVING_ROUTE -> {
                val id = root.tag as? Long ?: return
                val ui = DialogExportDrivingRouteBinding.bind(root)
                val item = selectedRecord?.takeIf { it.id == id && id == loadedRouteId } ?: return
                if (!ui.recordExportLocal.isChecked || !mayReadTrack(item) || points.isEmpty() || exportConsent != null) return
                val cutoff = deadline(item)
                val consent = Any()
                exportConsent = consent
                store.export(id, capture.retentionDays, points.size, canExport = {

                    capture.permissionGranted() && capture.parked &&
                        System.currentTimeMillis() < cutoff && exportConsent === consent
                }) {
                    if (closed || exportConsent !== consent) return@export
                    exportConsent = null
                    it.onSuccess { file ->
                        if (mayReadTrack(item)) {
                            optionDialog = previewMessageDialog(activity,
                                activity.getString(R.string.record_export_saved, file.path),
                                positive = android.R.string.ok,
                                negative = R.string.record_share,
                                onSecondary = {
                                    if (loadedRouteId == id && mayReadTrack(item)) shareRoute(activity, file)
                                    else toast(R.string.record_share_unavailable)
                                },
                            ).apply { show() }
                        }
                    }.onFailure { if (mayReadTrack(item)) toast(R.string.record_export_failed) }
                }
            }
            else -> Unit
        }
    }

    private fun summaryMessage(state: RecordHistoryUiState, available: Int): Int = when {
        state.read != RecordHistoryRead.IDLE || state.result == RecordHistoryResult.UNREAD -> R.string.record_loading
        state.result == RecordHistoryResult.FAILED -> R.string.record_history_error
        else -> available
    }

    private fun history(ui: ScreenDrivingRecordHistoryBinding, state: RecordHistoryUiState) {
        ui.tripRecordSaveError.visibility = if (capture.lastSaveFailed) View.VISIBLE else View.GONE
        ui.tripRecordConsumerError.visibility = if (recorderFailed) View.VISIBLE else View.GONE
        ui.tripRecordList.emptyView = ui.tripRecordHistoryEmpty
        val result = state.result
        ui.tripRecordHistoryEmpty.setText(summaryMessage(state, R.string.record_history_empty))
        val adapter = ui.tripRecordList.adapter as? HistoryAdapter ?: HistoryAdapter(activity, ::period, ::duration).also {
            ui.tripRecordList.adapter = it
        }
        historyAdapter = adapter
        adapter.replace(items)
        ui.tripRecordMore.visibility = if (hasMore) View.VISIBLE else View.GONE
        ui.tripRecordMore.isEnabled = state.read == RecordHistoryRead.IDLE
        ui.tripRecordMore.setOnClickListener {
            if (hasMore && historyModel.state.value.read == RecordHistoryRead.IDLE) {
                applyHistoryEffect(historyModel.dispatch(RecordHistoryIntent.Refresh), append = true)
            }
        }
        if (result != RecordHistoryResult.UNREAD) adapter.restorePosition(ui.tripRecordList)
        ui.tripRecordList.setOnItemClickListener { _, _, position, _ ->
            clearRoute()
            val record = adapter.getItem(position)
            selectedRecord = record
            if (historyModel.dispatch(RecordHistoryIntent.OpenRecord(record.id)) == RecordHistoryEffect.OpenDetails) {
                navigate(DRIVING_RECORD_DETAILS)
            }
        }
    }

    private fun details(ui: ScreenDrivingRecordDetailsBinding, record: DrivingRecord?, state: RecordHistoryUiState) {
        ui.tripDriveDate.text = record?.let(::period) ?: activity.getText(R.string.trip_drive1_date)
        ui.tripDriveCompleteness.setText(if (record != null) R.string.record_partial else R.string.trip_record_state)
        ui.tripDurationValue.text = record?.let { duration(it.durationMillis) } ?: activity.getText(R.string.trip_dash)
        ui.tripDurationUnit.visibility = View.GONE
        ui.tripDriveDistanceUnit.visibility = View.GONE
        ui.tripDriveConsumptionUnit.visibility = View.GONE
        ui.tripRecordValidationNotice.setText(if (record != null) R.string.record_no_duration else
            summaryMessage(state, R.string.record_detail_empty))
        ui.tripBehaviour.isEnabled = false
        ui.tripBehaviourArrow.visibility = View.GONE
        val gear = record?.gearReports?.let { it > 0 } == true
        ui.tripShifts.isEnabled = gear
        ui.tripShiftsArrow.visibility = if (gear) View.VISIBLE else View.GONE
        ui.tripShiftsDetail.setText(when {
            gear -> R.string.record_gear_seen
            record == null -> R.string.trip_dash
            else -> R.string.record_gear_unknown
        })
        val route = record?.pointCount?.let { it > 0 } == true
        ui.tripRoute.isEnabled = route
        ui.tripRouteArrow.visibility = if (route) View.VISIBLE else View.GONE
        if (!route) ui.tripRouteDetail.setText(if (record == null) R.string.trip_dash else R.string.trip_route_empty)
        else ui.tripRouteDetail.text = activity.getString(R.string.record_track_count, record.pointCount)
    }

    private fun gear(ui: ScreenDrivingRecordEventsBinding, state: RecordHistoryUiState) {
        val record = selectedRecord
        val value = record?.lastGear
        val time = record?.lastGearAt
        if (record != null && value != null && time != null && record.gearReports > 0) {
            ui.tripRecordGearProof.text = activity.getString(R.string.record_gear_actual, value, clock(time), record.gearReports)
        } else ui.tripRecordGearProof.setText(if (record == null) summaryMessage(state, R.string.record_detail_empty)
            else R.string.record_gear_unknown)
    }

    private fun privacy(ui: ScreenDrivingRecordPrivacyBinding, state: RecordHistoryUiState) {
        ui.tripRecordConsumerError.visibility = if (recorderFailed) View.VISIBLE else View.GONE
        ui.tripStatistics.setOnCheckedChangeListener(null)
        ui.tripStatistics.isChecked = capture.statsEnabled
        ui.tripStatistics.setOnCheckedChangeListener { _, checked ->
            applyPrivacyIntent(RecordHistoryIntent.StatisticsChanged(checked))
        }
        ui.tripGps.setOnCheckedChangeListener(null)
        ui.tripGps.isChecked = capture.gpsEnabled
        ui.tripGps.isEnabled = capture.canStartGps
        ui.tripGpsState.text = if (capture.gpsEnabled)
            activity.getString(R.string.record_gps_remaining, activity.getText(capture.gpsStatus), capture.remainingFixes)
        else activity.getText(capture.gpsStatus)
        ui.tripGps.setOnCheckedChangeListener { _, checked ->
            applyPrivacyIntent(RecordHistoryIntent.GpsRequested(checked), ui)
        }
        val index = DAYS.indexOf(capture.retentionDays).coerceAtLeast(0)
        ui.tripRecordRetentionValue.setText(DAY_LABELS[index])
        ui.tripRecordRetention.setOnClickListener { retention(index) }
        ui.tripDeleteRecords.isEnabled = items.isNotEmpty() && !hasMore && state.read == RecordHistoryRead.IDLE
        ui.tripRecordDeleteStatus.setText(if (capture.lastSaveFailed) R.string.record_not_saved else
            summaryMessage(state, if (items.isEmpty()) R.string.record_history_empty else R.string.trip_delete_note))
    }

    private fun applyPrivacyIntent(intent: RecordHistoryIntent, surface: ScreenDrivingRecordPrivacyBinding? = null) {
        when (val effect = historyModel.dispatch(intent)) {
            is RecordHistoryEffect.ChangeStatistics -> capture.setStats(effect.enabled)
            RecordHistoryEffect.ConfirmGps -> {
                val ui = surface ?: return
                ui.tripGps.setOnCheckedChangeListener(null)
                ui.tripGps.isChecked = false
                optionDialog?.dismiss()
                optionDialog = previewMessageDialog(activity, activity.getText(R.string.record_gps_on_message),
                    title = R.string.record_gps_on_title, negative = android.R.string.cancel,
                    onConfirm = { applyPrivacyIntent(RecordHistoryIntent.GpsConfirmed) }, onCancel = ::rerender).apply { show() }
            }
            RecordHistoryEffect.StopGps -> capture.stopGps()
            RecordHistoryEffect.StartGps -> capture.startGps()
            is RecordHistoryEffect.ConfirmRetention -> {
                optionDialog = previewMessageDialog(activity, activity.getText(R.string.record_retention_note),
                    title = R.string.trip_retention, negative = android.R.string.cancel, onConfirm = {
                        applyPrivacyIntent(RecordHistoryIntent.RetentionConfirmed(effect.days))
                    }).apply { show() }
            }
            is RecordHistoryEffect.ChangeRetention -> {

                releaseHistory()
                capture.setRetention(effect.days)
                if (!reviewing && capture.retentionDays > 0) pruneHistory()
            }
            else -> Unit
        }
    }

    private fun retention(initial: Int) {
        optionDialog?.dismiss()
        optionDialog = previewChoiceDialog(activity, R.string.trip_retention,
            DAY_LABELS.map(activity::getText), selected = initial) { selected ->
            applyPrivacyIntent(RecordHistoryIntent.RetentionSelected(DAYS[initial], DAYS[selected]))
        }.apply { show() }
    }

    private fun route(ui: ScreenDrivingRecordRouteBinding, state: RecordHistoryUiState) {
        val record = selectedRecord
        val allowed = foreground && trackParked && capture.parked && trackPermission &&
            record != null && System.currentTimeMillis() < deadline(record)
        val fixes = points.takeIf { allowed && record.id == loadedRouteId }.orEmpty()
        ui.tripRecordPlot.readings(fixes)
        ui.tripRecordPlot.visibility = if (fixes.isNotEmpty()) View.VISIBLE else View.GONE
        ui.tripRouteEmpty.visibility = if (fixes.isEmpty()) View.VISIBLE else View.GONE
        ui.tripRouteEmpty.setText(when {
            !capture.parked -> R.string.record_track_parked
            record?.pointCount?.let { it > 0 } == true && !trackPermission -> R.string.record_track_permission
            record == null -> summaryMessage(state, R.string.record_detail_empty)
            loadingRouteId != null -> R.string.record_loading
            routeError -> R.string.record_track_error
            else -> R.string.trip_route_empty
        })
        ui.tripRecordRouteDate.text = if (fixes.isNotEmpty()) activity.getString(R.string.record_track_count, fixes.size)
            else activity.getText(R.string.trip_route_date)
        ui.tripRecordGapStatus.setText(when {
            fixes.isEmpty() -> R.string.trip_break
            routeHasGap -> R.string.record_track_gap
            else -> R.string.record_track_no_gap
        })
        ui.tripExport.isEnabled = fixes.isNotEmpty()
        ui.tripPlayback.isEnabled = fixes.size > 1
        if (fixes.isEmpty()) {
            ui.tripPlayback.setText(R.string.trip_play)
            ui.tripPlaybackProgress.setText(R.string.trip_dash_timeline)
            ui.tripRouteProgress.progress = 0
        } else {
            renderPlaybackLabel(ui, state)
            if (!state.playing) showPoint(ui, fixes, pointIndex)
        }
        ui.tripPlayback.setOnClickListener {
            when (historyModel.dispatch(RecordHistoryIntent.TogglePlayback)) {
                RecordHistoryEffect.PausePlayback -> stopPlayback()
                RecordHistoryEffect.StartPlayback -> if (mayReadTrack(record) && fixes.size > 1) play(ui, fixes) else Unit
                else -> Unit
            }
        }
        playbackSurface = ui
        if (ui.root.getTag(R.id.trip_record_plot) == null) {
            ui.root.setTag(R.id.trip_record_plot, true)
            ui.root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) = Unit
                override fun onViewDetachedFromWindow(view: View) {
                    if (playbackSurface?.root === view) {
                        clearRoute()
                        ownerChanged()
                    }
                }
            })
        }
    }

    private fun renderPlaybackLabel(ui: ScreenDrivingRecordRouteBinding, state: RecordHistoryUiState) {
        ui.tripPlayback.setText(if (state.playing) R.string.record_track_pause else R.string.trip_play)
    }

    private fun play(ui: ScreenDrivingRecordRouteBinding, fixes: List<RecordedFix>) {
        if (pointIndex >= fixes.lastIndex) showPoint(ui, fixes, 0)
        val begin = fixes[pointIndex].offsetMillis
        val end = fixes.last().offsetMillis
        playback = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ((end - begin) / 10).coerceIn(1_000L, 120_000L)
            interpolator = LinearInterpolator()
            addUpdateListener {
                if (!mayReadTrack(selectedRecord)) {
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
        }

        historyModel.dispatch(RecordHistoryIntent.PlaybackChanged(true))
        playback?.start()
    }

    private fun showPoint(ui: ScreenDrivingRecordRouteBinding, fixes: List<RecordedFix>, index: Int) {
        pointIndex = index.coerceIn(fixes.indices)
        ui.tripRecordPlot.position(pointIndex)
        val max = fixes.lastIndex.coerceAtLeast(1)
        if (ui.tripRouteProgress.max != max) ui.tripRouteProgress.max = max
        ui.tripRouteProgress.progress = pointIndex
        val format = DateFormat.getTimeFormat(activity)
        ui.tripPlaybackProgress.setDriveText(activity.getString(R.string.record_track_time,
            format.format(Date(fixes.first().timeMillis)), format.format(Date(fixes[pointIndex].timeMillis)),
            format.format(Date(fixes.last().timeMillis))))
    }

    private fun stopPlayback() {
        playback?.cancel()
        playback = null
        historyModel.dispatch(RecordHistoryIntent.PlaybackChanged(false))
    }

    private fun clearRoute() {
        exportConsent = null
        stopPlayback()
        playbackSurface?.tripPlayback?.setOnClickListener(null)
        playbackSurface?.tripRecordPlot?.readings(emptyList())
        playbackSurface = null
        loadedRouteId = null
        loadingRouteId = null
        routeLoadGeneration++
        routeError = false
        points = emptyList()
        routeHasGap = false
        pointIndex = 0
    }

    private fun mayReadTrack(record: DrivingRecord?): Boolean =
        foreground && capture.parked && record != null &&
            System.currentTimeMillis() < deadline(record) && capture.permissionGranted()

    private fun deadline(record: DrivingRecord): Long = capture.retentionDays.let { days ->
        if (days > 0) record.endedAt + days * MILLIS_PER_DAY + 1 else Long.MAX_VALUE
    }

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
        items = emptyList()
        hasMore = false
        historyLimit = PAGE_SIZE
        selectedRecord = null
        clearRoute()
        historyModel.dispatch(RecordHistoryIntent.Release)
    }

    private fun reload() {
        if (reviewing) applyHistoryEffect(historyModel.dispatch(RecordHistoryIntent.Refresh))
    }

    private fun applyHistoryEffect(effect: RecordHistoryEffect?, append: Boolean = false) {
        if (effect != RecordHistoryEffect.ReadSummaries) return
        val request = historyGeneration
        val days = capture.retentionDays
        val before = if (append) items.lastOrNull()?.id else null
        val limit = when {
            attached?.route == DRIVING_RECORD_PRIVACY -> null
            append -> PAGE_SIZE
            else -> historyLimit
        }
        val requestedId = selectedId
        store.history(days, limit, requestedId, before) {
            if (closed || request != historyGeneration) return@history
            val result = it.getOrNull()
            if (before != null && System.currentTimeMillis() >= expiresAt) {
                releaseHistory()
                prepareAttachedPage()
                return@history
            }
            if (before != null && result == null) {
                toast(R.string.record_history_error)
                applyHistoryEffect(historyModel.dispatch(RecordHistoryIntent.ReadFinished(false, true)))
                return@history
            }
            items = if (before == null) result?.items.orEmpty() else items + requireNotNull(result).items
            if (before != null) historyLimit = items.size.coerceAtLeast(PAGE_SIZE)
            hasMore = result?.more == true
            val id = selectedId
            val previous = selectedRecord
            selectedRecord = if (id == requestedId) result?.selected else items.firstOrNull { row -> row.id == id }
            if (previous != null && selectedRecord != null && previous.pointCount != selectedRecord?.pointCount) clearRoute()
            val missingSummary = id != null && selectedRecord == null
            main.removeCallbacks(expire)
            val oldest = if (days > 0) {
                listOfNotNull(items.minOfOrNull { record -> record.endedAt }, selectedRecord?.endedAt).minOrNull()
            } else null
            expiresAt = oldest?.let { it + days * MILLIS_PER_DAY + 1 } ?: Long.MAX_VALUE
            if (expiresAt != Long.MAX_VALUE) {
                main.postDelayed(expire, (expiresAt - System.currentTimeMillis()).coerceAtLeast(1L))
            }
            if (missingSummary) clearRoute()

            val stillSelected = !it.isSuccess || !missingSummary
            val followUp = historyModel.dispatch(RecordHistoryIntent.ReadFinished(it.isSuccess, stillSelected))

            prepareAttachedPage()
            if (!closed && request == historyGeneration) applyHistoryEffect(followUp)
        }
    }

    private fun rerender() {
        if (closed) return
        prepareAttachedPage()
        ownerChanged()
    }


    private fun ownerChanged() {
        version++
        requestPaint()
    }

    private fun toast(res: Int) {
        if (foreground) Toast.makeText(activity, res, Toast.LENGTH_SHORT).show()
    }

    private fun period(record: DrivingRecord): String {
        val date = DateFormat.getDateFormat(activity)
        val time = DateFormat.getTimeFormat(activity)
        return activity.getString(R.string.record_period, clock(record.beganAt, date, time), clock(record.endedAt, date, time))
    }

    private fun clock(millis: Long, date: java.text.DateFormat = DateFormat.getDateFormat(activity),
                      time: java.text.DateFormat = DateFormat.getTimeFormat(activity)): String =
        Date(millis).let { date.format(it) + " " + time.format(it) }

    private fun duration(millis: Long): String {
        val seconds = millis / 1000
        return activity.getString(R.string.record_duration, seconds / 3600, seconds / 60 % 60, seconds % 60)
    }

    private companion object {
        const val PAGE_SIZE = 50
        val DAYS = intArrayOf(0, 7, 30)
        val DAY_LABELS = intArrayOf(R.string.record_retention_forever, R.string.record_retention_seven, R.string.record_retention_thirty)
    }
}
