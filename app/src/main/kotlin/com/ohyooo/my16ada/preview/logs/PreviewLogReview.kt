package com.ohyooo.my16ada.preview.logs

import android.content.Context
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.RadioButton
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.DialogChooseLogLevelBinding
import com.ohyooo.my16ada.databinding.DialogConfirmLogUploadBinding
import com.ohyooo.my16ada.databinding.DialogLogUploadFailureBinding
import com.ohyooo.my16ada.databinding.ScreenLogFilesBinding
import com.ohyooo.my16ada.databinding.ScreenLogOverviewBinding
import com.ohyooo.my16ada.databinding.ScreenLogUploadResultsBinding
import com.ohyooo.my16ada.preview.LocalServerEndpoints
import com.ohyooo.my16ada.preview.PreviewLogLevel
import com.ohyooo.my16ada.preview.ReviewRoute
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.preview.updateSettingText
import java.text.NumberFormat
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch


internal class PreviewLogReview(
    private val logs: PreviewLogs,
    private val navigate: (ReviewRoute) -> Unit,
) {
    private var visible: View? = null
    private val started get() = visible?.findViewTreeLifecycleOwner()?.lifecycle?.currentState
        ?.isAtLeast(Lifecycle.State.STARTED) == true
    private var redraw: (() -> Unit)? = null
    private val model = PreviewLogViewModel()
    private var collection: Job? = null
    private var cancelRead: (() -> Unit)? = null
    private var directory: List<PreviewLogFile>? = null
    private var choices = emptyList<String>()
    private var currentFile: PreviewLogFile? = null
    private var fileBinding: ScreenLogFilesBinding? = null
    private var selectedFailure: String? = null
    private var confirmation: PreviewUploadPlan? = null
    private var promptGeneration = 0L
    private var body: String? = null
    private var renderedControls: LogUiState? = null
    private var renderedSnapshot: PreviewLogSnapshot? = null
    private var renderedLevel: PreviewLogLevel? = null
    private var syncingDirectory = false

    fun show(view: View, page: ReviewRoute) {
        if (visible === view) { refresh(); return }
        if (visible != null) detach()
        if (page != LOG_OVERVIEW && page != LOG_FILES && page != LOG_UPLOAD_RESULTS) return
        visible = view
        redraw = when (page) {
            LOG_OVERVIEW -> overview(ScreenLogOverviewBinding.bind(view))
            LOG_FILES -> filePage(ScreenLogFilesBinding.bind(view).also { fileBinding = it })
            else -> resultPage(ScreenLogUploadResultsBinding.bind(view))
        }
        val pageOwner = requireNotNull(view.findViewTreeLifecycleOwner())
        collection = pageOwner.lifecycleScope.launch {
            pageOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                val unsubscribe = logs.listen(::refresh)
                try {
                    refresh()
                    model.state.collect { render() }
                } finally {
                    unsubscribe()
                    if (visible === view) releaseRead()
                }
            }
        }
    }

    fun detach() {
        collection?.cancel()
        collection = null
        releaseRead()
        fileBinding = null
        directory = null
        choices = emptyList()
        currentFile = null
        visible = null
        redraw = null
        selectedFailure = null
        cancelPendingPrompt()
        renderedSnapshot = null
        renderedLevel = null
    }

    private fun releaseRead() {
        cancelFileRead()
        body = null
        fileBinding?.devVisibleLogText?.text = null
        model.dispatch(LogIntent.InvalidateRead)
        renderedControls = null
    }

    private fun cancelFileRead() {
        cancelRead?.invoke()
        cancelRead = null
    }

    private fun refresh() {
        if (redraw == null || !started) return
        if (fileBinding != null) {
            syncingDirectory = true
            try { syncDirectory(logs.snapshot.files) } finally { syncingDirectory = false }
        }
        render()
    }

    private fun render() {
        if (syncingDirectory) return
        val draw = redraw ?: return
        val snapshot = logs.snapshot
        val level = logs.level
        val controls = model.state.value
        if (controls === renderedControls && snapshot === renderedSnapshot && level == renderedLevel) return
        draw()
        renderedControls = controls
        renderedSnapshot = snapshot
        renderedLevel = level
    }

    fun cancelPendingPrompt() {
        promptGeneration++
        confirmation = null
    }

    fun takeUploadPlan(route: ReviewRoute?): PreviewUploadPlan? {
        val plan = confirmation
        cancelPendingPrompt()
        return plan?.takeIf { route == (if (it.retry) RETRY_LOG_UPLOAD else CONFIRM_LOG_UPLOAD) }
    }

    fun back(): Boolean {
        if (!model.state.value.choosing || visible?.id != R.id.dev_file_screen) return false
        cancelPendingPrompt()
        model.dispatch(LogIntent.FinishSelection)
        return true
    }

    private fun overview(ui: ScreenLogOverviewBinding): () -> Unit {
        val context = ui.root.context
        var shown: PreviewLogSnapshot? = null
        var shownReports = model.state.value.reports
        var shownLevel: PreviewLogLevel? = null
        var data = emptyList<PreviewLogFile>()
        val sizeFormat = NumberFormat.getIntegerInstance()
        val adapter = LogRows<PreviewLogFile>(context) { context.logLabel(it, sizeFormat) }
        ui.devLogFiles.adapter = adapter
        ui.devLogGroups.check(if (model.state.value.reports) R.id.dev_group_check else R.id.dev_group_app)
        ui.devLogGroups.setOnCheckedChangeListener { _, checked -> model.dispatch(LogIntent.Category(checked == R.id.dev_group_check)) }
        ui.devLogFiles.setOnItemClickListener { _, _, index, _ ->
            val current = data.getOrNull(index) ?: return@setOnItemClickListener
            model.dispatch(LogIntent.Open(current.name))
            navigate(LOG_FILES)
        }
        ui.devUploadAllLogs.setOnClickListener {
            prepare(ui.root, logs.snapshot.files.mapTo(linkedSetOf()) { it.name }, retry = false)
        }
        return render@{
            val state = logs.snapshot
            val level = logs.level
            val reports = model.state.value.reports
            if (shown === state && shownReports == reports && shownLevel == level) return@render
            if (shown?.files !== state.files || shownReports != reports) {
                val next = state.files.filter { it.report == reports }
                if (next != data) {
                    data = next
                    adapter.replace(data)
                }
            }
            shown = state
            shownReports = reports
            shownLevel = level
            ui.devCurrentLogLevel.setTextIfChanged(level.name)
            ui.devFileCount.setTextIfChanged(if (state.initialized) context.getString(R.string.preview_log_rows_count, data.size)
                else context.getString(R.string.dev_live_placeholder))
            ui.devFilesEmpty.visibility = if (data.isEmpty() || state.issue != null) View.VISIBLE else View.GONE
            ui.devFilesEmpty.setTextIfChanged(state.issue ?: context.getString(if (state.initialized) R.string.dev_no_file
                else R.string.preview_log_loading_directory))
            ui.devUploadAllLogs.isEnabled = state.files.isNotEmpty() && !state.running
        }
    }

    private fun filePage(ui: ScreenLogFilesBinding): () -> Unit {
        val context = ui.root.context
        var scopedFile: PreviewLogFile? = null
        var scopedPage = 0
        var scopedText = ""
        var drawnChoices: List<String>? = null
        val sizeFormat = NumberFormat.getIntegerInstance()
        val adapter = LogRows<String>(context, multiple = true)
        ui.devFileChoices.adapter = adapter
        ui.devChooseFiles.setOnClickListener {
            model.dispatch(LogIntent.ToggleSelection(currentFile != null))
        }
        ui.devFileChoices.setOnItemClickListener { _, _, index, _ ->
            val name = choices.getOrNull(index) ?: return@setOnItemClickListener
            model.dispatch(LogIntent.Check(name, ui.devFileChoices.isItemChecked(index)))
        }
        ui.devLogPrev.setOnClickListener { model.dispatch(LogIntent.Previous)?.let(::read) }
        ui.devLogNext.setOnClickListener {
            currentFile?.let { file ->
                val intent = if (model.state.value.read === LogRead.Failed) LogIntent.RetryRead else LogIntent.Next(file.bytes)
                model.dispatch(intent)?.let(::read)
            }
        }
        ui.devViewBatch.setOnClickListener { navigate(LOG_UPLOAD_RESULTS) }
        ui.devUploadFile.setOnClickListener { prepare(ui.root, model.state.value.uploadNames(), retry = false) }
        return {
            val state = logs.snapshot
            val controls = model.state.value
            val selectionMode = controls.choosing
            val selected = controls.chosen
            val ready = controls.read is LogRead.Finished
            val failed = controls.read === LogRead.Failed
            if (selectionMode && drawnChoices !== choices) {
                adapter.replace(choices)
                ui.devFileChoices.clearChoices()
                choices.forEachIndexed { index, name -> ui.devFileChoices.setItemChecked(index, name in selected) }
                drawnChoices = choices
            } else if (!selectionMode) drawnChoices = null
            ui.devLogContentScroll.visibility = if (selectionMode) View.GONE else View.VISIBLE
            ui.devFileChoices.visibility = if (selectionMode) View.VISIBLE else View.GONE
            ui.devFileNav.visibility = if (selectionMode) View.GONE else View.VISIBLE
            val file = currentFile
            ui.devLogFileName.setTextIfChanged(file?.name ?: context.getString(R.string.dev_live_placeholder))
            if (file != null && (file != scopedFile || controls.cursor.number != scopedPage)) {
                scopedFile = file
                scopedPage = controls.cursor.number
                scopedText = context.getString(R.string.preview_log_position,
                    context.logDate(file.modified), context.logSize(file.bytes, sizeFormat), scopedPage)
            }
            ui.devLogFileScope.setTextIfChanged(if (file == null) state.issue ?: context.getString(R.string.preview_log_unreadable)
                else scopedText)
            ui.devChooseFiles.updateSettingText(if (selectionMode) R.string.preview_log_back_to_file else R.string.dev_choose_files)
            ui.devChooseFiles.isEnabled = state.files.isNotEmpty() || selectionMode
            val text = when {
                file == null -> context.getString(R.string.preview_log_unreadable)
                failed -> context.getString(R.string.preview_log_unreadable)
                !ready -> context.getString(R.string.preview_log_loading)
                else -> body ?: context.getString(R.string.preview_log_unreadable)
            }
            ui.devVisibleLogText.setTextIfChanged(text)
            ui.devLogPrev.isEnabled = (ready || failed) && file != null && controls.cursor.number > 1
            ui.devLogNext.isEnabled = (failed && file != null) || controls.nextOffset(file?.bytes ?: 0L) != null
            ui.devLogNext.updateSettingText(if (failed) R.string.preview_log_retry_read else R.string.preview_log_next)
            ui.devViewBatch.visibility = if (state.uploads.isNotEmpty()) View.VISIBLE else View.GONE
            val targetCount = if (selectionMode) selected.size
                else if (file != null) 1 else 0
            ui.devUploadFile.isEnabled = targetCount > 0 && !state.running
            ui.devUploadFile.setTextIfChanged(when {
                !selectionMode -> context.getString(R.string.dev_upload_file)
                targetCount == 0 -> context.getString(R.string.preview_log_select_none)
                else -> context.getString(R.string.preview_log_upload_selection, targetCount)
            })
        }
    }

    private fun syncDirectory(files: List<PreviewLogFile>) {
        if (files !== directory) {
            directory = files
            val names = files.map(PreviewLogFile::name)
            if (choices != names) choices = names
            val before = model.state.value
            val selected = files.firstOrNull { it.name == before.file }
            val next = selected ?: files.firstOrNull { it.report == before.reports }
            if (before.file != next?.name) cancelFileRead()
            if (before.file != next?.name || before.chosen.isNotEmpty()) {
                model.dispatch(LogIntent.Directory(names.toHashSet(), next?.name))
            }
            currentFile = next
            if (before.file != next?.name) body = null
        }
        if (currentFile != null && model.state.value.read === LogRead.Unrequested)
            model.dispatch(LogIntent.StartRead)?.let(::read)
    }

    private fun read(request: LogReadRequest) {
        cancelFileRead()
        body = null
        cancelRead = logs.read(request.file, request.offset) { page ->
            val active = model.state.value
            if (active.generation != request.generation || active.read !== LogRead.Loading || fileBinding == null ||
                !started) return@read
            cancelRead = null
            body = page?.text
            fileBinding?.devLogContentScroll?.scrollTo(0, 0)
            model.dispatch(LogIntent.ReadFinished(request.generation, page?.endOffset))
        }
    }

    private fun resultPage(ui: ScreenLogUploadResultsBinding): () -> Unit {
        val context = ui.root.context
        var items: List<PreviewUploadRow>? = null
        var recoverable = false
        val adapter = LogRows<PreviewUploadRow>(context) { row ->
            context.getString(R.string.preview_log_upload_detail, row.file.name, context.getString(row.status.label()))
        }
        ui.devUploadRows.adapter = adapter
        ui.devUploadRows.setOnItemClickListener { _, _, index, _ ->
            val row = items?.getOrNull(index)?.takeIf { it.failed } ?: return@setOnItemClickListener
            selectedFailure = row.file.name
            navigate(LOG_UPLOAD_FAILURE)
        }
        ui.devRetryFailed.setOnClickListener {
            prepare(ui.root, items.orEmpty().asSequence().filter(PreviewUploadRow::retryable).mapTo(linkedSetOf()) { it.file.name }, retry = true)
        }
        return {
            val snapshot = logs.snapshot
            val batch = snapshot.uploads
            if (batch !== items) {
                items = batch
                adapter.replace(batch)
                var success = 0
                var failed = 0
                var pending = 0
                recoverable = false
                for (row in batch) when (row.status) {
                    PreviewUploadStatus.DELETED -> success++
                    PreviewUploadStatus.FAILED, PreviewUploadStatus.DELETE_FAILED -> {
                        failed++
                        if (row.retryable) recoverable = true
                    }
                    PreviewUploadStatus.WAITING, PreviewUploadStatus.UPLOADING -> pending++
                }
                fun count(value: Int) = if (batch.isEmpty()) context.getString(R.string.dev_live_placeholder) else value.toString()
                ui.devUploadOkCount.setTextIfChanged(count(success))
                ui.devUploadBadCount.setTextIfChanged(count(failed))
                ui.devUploadPendingCount.setTextIfChanged(count(pending))
            }
            val summary = context.getString(when {
                batch.isEmpty() -> R.string.preview_log_no_batch
                snapshot.running -> R.string.preview_log_upload_running
                else -> R.string.preview_log_upload_done
            })
            ui.devBatchSummary.setTextIfChanged(snapshot.issue?.let { "$summary\n$it" } ?: summary)
            ui.devRetryFailed.visibility = if (recoverable) View.VISIBLE else View.GONE
            ui.devRetryFailed.isEnabled = recoverable && !snapshot.running
        }
    }

    private fun prepare(source: View, names: Set<String>, retry: Boolean, returningFromFailure: Boolean = false) {
        if (names.isEmpty()) return
        val generation = ++promptGeneration
        fun current() = promptGeneration == generation && visible === source && source.isShown &&
            source.windowVisibility == View.VISIBLE
        fun present(plan: PreviewUploadPlan?) {
            if (!current() || !source.hasWindowFocus()) return
            if (plan == null) {
                Toast.makeText(source.context, R.string.preview_log_request_unavailable, Toast.LENGTH_SHORT).show()
            } else {
                confirmation = plan

                try { navigate(if (retry) RETRY_LOG_UPLOAD else CONFIRM_LOG_UPLOAD) }
                finally { confirmation = null }
            }
        }
        logs.prepare(names, retry) prepared@{ plan ->
            if (!current()) return@prepared

            if (returningFromFailure && !source.hasWindowFocus()) source.postDelayed({ present(plan) }, 150L)
            else present(plan)
        }
    }

    fun bindModal(view: View, route: ReviewRoute, plan: PreviewUploadPlan?) {
        when (route) {
            CHOOSE_LOG_LEVEL -> with(DialogChooseLogLevelBinding.bind(view)) {
                val radio = dialogLogLevel
                for (i in 0 until radio.childCount) {
                    val option = radio.getChildAt(i) as? RadioButton ?: continue
                    if (option.text.toString() == logs.level.name) { radio.check(option.id); break }
                }
                dialogConfirm.isEnabled = radio.checkedRadioButtonId != View.NO_ID
            }
            CONFIRM_LOG_UPLOAD, RETRY_LOG_UPLOAD -> with(DialogConfirmLogUploadBinding.bind(view)) {
                view.setTag(R.id.dev_upload_all_logs, plan)
                dialogConfirm.isEnabled = plan != null && !logs.snapshot.running
                val count = plan?.files?.size ?: 0
                dialogFileCount.text = view.context.getString(R.string.preview_log_rows_count, count)
                dialogTotalSize.text = plan?.let { view.context.logSize(it.files.sumOf(PreviewLogFile::bytes)) }
                    ?: view.context.getString(R.string.dev_live_placeholder)
                val context = view.context
                dialogFiles.text = plan?.files?.joinToString("\n") { file ->
                    if (file.name in plan.deleteOnly) context.getString(R.string.preview_log_confirm_delete_row, file.name)
                    else context.getString(R.string.preview_log_confirm_upload_row, file.name, context.logSize(file.bytes))
                }.orEmpty()
                dialogNote.text = when {
                    plan == null -> context.getText(R.string.preview_log_no_plan)
                    plan.deleteOnly.size == count -> context.getText(R.string.preview_log_confirm_delete)
                    else -> {
                        val hosts = LocalServerEndpoints.hosts.map { "$it:${LocalServerEndpoints.PORT}" }
                        val note = context.getString(R.string.preview_log_confirm_upload, hosts.first(), hosts.last())
                        if (plan.includesUploadReport) "$note\n${context.getString(R.string.preview_log_confirm_report)}" else note
                    }
                }
            }
            LOG_UPLOAD_FAILURE -> with(DialogLogUploadFailureBinding.bind(view)) {
                val row = logs.snapshot.uploads.firstOrNull { it.file.name == selectedFailure && it.failed }
                selectedFailure = null
                view.setTag(R.id.dev_upload_all_logs, row?.file?.name)
                dialogConfirm.isEnabled = row?.retryable == true && !logs.snapshot.running
                if (row?.status == PreviewUploadStatus.DELETE_FAILED) dialogConfirm.setText(R.string.preview_log_retry_delete)
                dialogFilename.text = row?.file?.name ?: view.context.getString(R.string.dev_live_placeholder)
                dialogFailure.text = row?.detail ?: view.context.getString(R.string.dev_live_placeholder)
                dialogFailureTime.text = row?.let { view.context.logDate(it.finishedAt) }
                    ?: view.context.getString(R.string.dev_live_placeholder)
            }
            else -> Unit
        }
    }

    fun confirmModal(view: View, route: ReviewRoute): Boolean {
        when (route) {
            CHOOSE_LOG_LEVEL -> {
                val group = DialogChooseLogLevelBinding.bind(view).dialogLogLevel
                val selectedId = group.checkedRadioButtonId
                val radio: View? = if (selectedId == View.NO_ID) null else group.findViewById(selectedId)
                PreviewLogLevel.entries.firstOrNull { it.name == (radio as? RadioButton)?.text?.toString() }?.let(logs::setLevel)
            }
            CONFIRM_LOG_UPLOAD, RETRY_LOG_UPLOAD -> {
                val plan = view.getTag(R.id.dev_upload_all_logs) as? PreviewUploadPlan ?: return true
                view.setTag(R.id.dev_upload_all_logs, null)
                if (logs.snapshot.running) return true
                logs.upload(plan)
                model.dispatch(LogIntent.FinishSelection)
                navigate(LOG_UPLOAD_RESULTS)
            }
            LOG_UPLOAD_FAILURE -> {
                val name = view.getTag(R.id.dev_upload_all_logs) as? String ?: return true
                visible?.takeIf { it.id == R.id.dev_upload_screen }?.let {
                    prepare(it, setOf(name), retry = true, returningFromFailure = true)
                }
            }
            else -> return false
        }
        return true
    }

    private fun PreviewUploadStatus.label(): Int = when (this) {
        PreviewUploadStatus.WAITING -> R.string.preview_log_upload_waiting
        PreviewUploadStatus.UPLOADING -> R.string.preview_log_upload_sending
        PreviewUploadStatus.DELETED -> R.string.preview_log_upload_deleted
        PreviewUploadStatus.FAILED -> R.string.preview_log_upload_failed
        PreviewUploadStatus.DELETE_FAILED -> R.string.preview_log_delete_failed
    }
}

private class LogRows<T : Any>(context: Context, multiple: Boolean = false, private val label: (T) -> String = { it.toString() })
    : BaseAdapter() {
    private val inflater = LayoutInflater.from(context)
    private val layout = if (multiple) R.layout.preview_log_check_row else R.layout.preview_index_row
    private var rows = emptyList<T>()

    override fun getCount(): Int = rows.size
    override fun getItem(position: Int): T = rows[position]
    override fun getItemId(position: Int): Long = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView as? TextView ?: inflater.inflate(layout, parent, false) as TextView
        val row = getItem(position)
        if (view.tag != row) {
            view.tag = row
            view.setTextIfChanged(label(row))
        }
        return view
    }

    fun replace(rows: List<T>) {
        if (this.rows === rows) return
        this.rows = rows
        notifyDataSetChanged()
    }
}

private fun TextView.setTextIfChanged(value: String) { if (!TextUtils.equals(text, value)) text = value }
private fun Context.logDate(at: Long) = DateFormat.format("yyyy-MM-dd HH:mm:ss", at).toString()
private fun Context.logSize(bytes: Long, format: NumberFormat = NumberFormat.getIntegerInstance()) =
    getString(R.string.preview_log_size, format.format(bytes))
private fun Context.logLabel(file: PreviewLogFile, format: NumberFormat) =
    getString(R.string.preview_log_file_row, file.name, logDate(file.modified), logSize(file.bytes, format))
