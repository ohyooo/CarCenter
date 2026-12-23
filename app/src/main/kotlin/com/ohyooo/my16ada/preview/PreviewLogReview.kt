package com.ohyooo.my16ada.preview

import android.content.Context
import android.text.format.DateFormat
import android.view.View
import android.widget.ArrayAdapter
import android.widget.RadioButton
import android.widget.Toast
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.DialogChooseLogLevelBinding
import com.ohyooo.my16ada.databinding.DialogConfirmLogUploadBinding
import com.ohyooo.my16ada.databinding.DialogLogUploadFailureBinding
import com.ohyooo.my16ada.databinding.ScreenLogFilesBinding
import com.ohyooo.my16ada.databinding.ScreenLogOverviewBinding
import com.ohyooo.my16ada.databinding.ScreenLogUploadResultsBinding
import com.ohyooo.my16ada.preview.ReviewRoute.*
import java.text.NumberFormat


internal class PreviewLogReview(private val logs: PreviewLogs, private val navigate: (ReviewRoute) -> Unit) {
    private var visible: View? = null
    private var redraw: (() -> Unit)? = null
    private var reports = false
    private var selectedFile: String? = null
    private var selectedFailure: String? = null
    private var selectionMode = false
    private val selected = linkedSetOf<String>()
    private var confirmation: PreviewUploadPlan? = null
    private var offsets = mutableListOf(0L)
    private var nextOffset: Long? = null
    private var displayed: PreviewLogPage? = null
    private var inFlightRead = 0L
    private var ready = false

    fun show(view: View, page: ReviewRoute) {
        if (visible === view) { refresh(); return }
        visible = view
        confirmation = null
        redraw = when (page) {
            LOG_OVERVIEW -> overview(ScreenLogOverviewBinding.bind(view))
            LOG_FILES -> filePage(ScreenLogFilesBinding.bind(view))
            LOG_UPLOAD_RESULTS -> resultPage(ScreenLogUploadResultsBinding.bind(view))
            else -> null
        }
        refresh()
    }

    fun refresh() { redraw?.invoke() }

    fun back(): Boolean {
        if (!selectionMode || visible?.id != R.id.dev_file_screen) return false
        selectionMode = false
        selected.clear()
        refresh()
        return true
    }

    private fun overview(ui: ScreenLogOverviewBinding): () -> Unit {
        val context = ui.root.context
        var identity = emptyList<String>()
        var captions = emptyList<String>()
        val adapter = LogRows<String>(context)
        ui.devLogFiles.adapter = adapter
        ui.devLogGroups.check(if (reports) R.id.dev_group_check else R.id.dev_group_app)
        ui.devLogGroups.setOnCheckedChangeListener { _, checked -> reports = checked == R.id.dev_group_check; refresh() }
        ui.devLogFiles.setOnItemClickListener { _, _, index, _ ->
            val current = identity.getOrNull(index) ?: return@setOnItemClickListener
            selectFile(current)
            navigate(LOG_FILES)
        }
        ui.devUploadAllLogs.setOnClickListener {
            prepare(ui.root, logs.snapshot.files.mapTo(linkedSetOf()) { it.name }, retry = false)
        }
        return {
            val state = logs.snapshot
            val data = state.files.filter { it.report == reports }
            val content = data.map(context::logLabel)
            identity = data.map(PreviewLogFile::name)
            if (captions != content) {
                captions = content
                adapter.replace(content)
            }
            ui.devCurrentLogLevel.setTextIfChanged(logs.level.name)
            ui.devFileCount.setTextIfChanged(if (state.initialized) context.getString(R.string.preview_log_rows_count, data.size)
                else context.getString(R.string.dev_live_placeholder))
            ui.devFilesEmpty.visibility = if (data.isEmpty() || state.issue != null) View.VISIBLE else View.GONE
            ui.devFilesEmpty.setTextIfChanged(state.issue ?: context.getString(if (state.initialized) R.string.dev_no_file
                else R.string.preview_log_loading_directory))
            ui.devUploadAllLogs.isEnabled = state.files.isNotEmpty() && !state.running
        }
    }

    private fun selectFile(name: String) {
        selectedFile = name
        selectionMode = false
        selected.clear()
        offsets = mutableListOf(0L)
        nextOffset = null
        displayed = null
        ready = false
        inFlightRead++
    }

    private fun filePage(ui: ScreenLogFilesBinding): () -> Unit {
        val context = ui.root.context
        if (selectedFile == null) logs.snapshot.files.firstOrNull { it.report == reports }?.let { selectFile(it.name) }
        var choices = emptyList<String>()
        var choiceWasVisible = false
        val adapter = LogRows<String>(context, multiple = true)
        ui.devFileChoices.adapter = adapter
        ui.devChooseFiles.setOnClickListener {
            selectionMode = !selectionMode
            selected.clear()
            if (selectionMode) selectedFile?.let(selected::add)
            refresh()
        }
        ui.devFileChoices.setOnItemClickListener { _, _, index, _ ->
            val name = choices.getOrNull(index) ?: return@setOnItemClickListener
            if (ui.devFileChoices.isItemChecked(index)) selected.add(name) else selected.remove(name)
            refresh()
        }
        ui.devLogPrev.setOnClickListener {
            if (offsets.size > 1) { offsets.removeAt(offsets.lastIndex); readPage(ui); refresh() }
        }
        ui.devLogNext.setOnClickListener {
            nextOffset?.let { next -> offsets.add(next); readPage(ui); refresh() }
        }
        ui.devViewBatch.setOnClickListener { navigate(LOG_UPLOAD_RESULTS) }
        ui.devUploadFile.setOnClickListener { prepare(ui.root, selectedForUpload(), retry = false) }
        if (!ready) readPage(ui)
        return {
            val state = logs.snapshot
            val current = state.files.firstOrNull { it.name == selectedFile }
            val present = state.files.map(PreviewLogFile::name)
            if (present != choices || !choiceWasVisible && selectionMode) {
                choices = present
                selected.retainAll(choices.toSet())
                adapter.replace(choices)
                ui.devFileChoices.clearChoices()
                choices.forEachIndexed { index, name -> ui.devFileChoices.setItemChecked(index, name in selected) }
            }
            choiceWasVisible = selectionMode
            ui.devLogContentScroll.visibility = if (selectionMode) View.GONE else View.VISIBLE
            ui.devFileChoices.visibility = if (selectionMode) View.VISIBLE else View.GONE
            ui.devFileNav.visibility = if (selectionMode) View.GONE else View.VISIBLE
            ui.devLogFileName.setTextIfChanged(current?.name ?: context.getString(R.string.dev_live_placeholder))
            ui.devLogFileScope.setTextIfChanged(if (current == null) state.issue ?: context.getString(R.string.preview_log_unreadable)
                else context.getString(R.string.preview_log_position, context.logDate(current.modified), context.logSize(current.bytes), offsets.size))
            ui.devChooseFiles.setText(if (selectionMode) R.string.preview_log_back_to_file else R.string.dev_choose_files)
            ui.devChooseFiles.isEnabled = state.files.isNotEmpty() || selectionMode
            val body = when {
                current == null -> context.getString(R.string.preview_log_unreadable)
                !ready -> context.getString(R.string.preview_log_loading)
                else -> displayed?.text ?: context.getString(R.string.preview_log_unreadable)
            }
            ui.devVisibleLogText.setTextIfChanged(body)
            ui.devLogPrev.isEnabled = ready && current != null && offsets.size > 1
            ui.devLogNext.isEnabled = ready && current != null && nextOffset != null
            ui.devViewBatch.visibility = if (state.uploads.isNotEmpty()) View.VISIBLE else View.GONE
            val targets = selectedForUpload().intersect(present.toSet())
            ui.devUploadFile.isEnabled = targets.isNotEmpty() && !state.running
            ui.devUploadFile.setTextIfChanged(when {
                !selectionMode -> context.getString(R.string.dev_upload_file)
                targets.isEmpty() -> context.getString(R.string.preview_log_select_none)
                else -> context.getString(R.string.preview_log_upload_selection, targets.size)
            })
        }
    }

    private fun readPage(ui: ScreenLogFilesBinding) {
        val name = selectedFile ?: return
        val ticket = ++inFlightRead
        ready = false
        nextOffset = null
        logs.read(name, offsets.last()) { page ->
            if (ticket != inFlightRead || selectedFile != name) return@read
            displayed = page
            ready = true
            nextOffset = page?.next
            if (visible === ui.root) {
                ui.devLogContentScroll.scrollTo(0, 0)
                refresh()
            }
        }
    }

    private fun selectedForUpload(): Set<String> = if (selectionMode) selected.toSet() else setOfNotNull(selectedFile)

    private fun resultPage(ui: ScreenLogUploadResultsBinding): () -> Unit {
        val context = ui.root.context
        var items = emptyList<PreviewUploadRow>()
        val adapter = LogRows<String>(context)
        ui.devUploadRows.adapter = adapter
        ui.devUploadRows.setOnItemClickListener { _, _, index, _ ->
            val row = items.getOrNull(index)?.takeIf { it.retryable } ?: return@setOnItemClickListener
            selectedFailure = row.file.name
            navigate(LOG_UPLOAD_FAILURE)
        }
        ui.devRetryFailed.setOnClickListener {
            prepare(ui.root, items.filter(PreviewUploadRow::retryable).mapTo(linkedSetOf()) { it.file.name }, retry = true)
        }
        return {
            val snapshot = logs.snapshot
            val batch = snapshot.uploads
            if (batch != items) {
                items = batch
                adapter.replace(batch.map { row -> context.getString(R.string.preview_log_upload_detail,
                    row.file.name, context.getString(row.status.label())) })
            }
            fun count(matches: (PreviewUploadRow) -> Boolean) = if (batch.isEmpty()) context.getString(R.string.dev_live_placeholder)
                else batch.count(matches).toString()
            ui.devUploadOkCount.setTextIfChanged(count { it.status == PreviewUploadStatus.DELETED })
            ui.devUploadBadCount.setTextIfChanged(count { it.retryable })
            ui.devUploadPendingCount.setTextIfChanged(count { it.status == PreviewUploadStatus.WAITING ||
                it.status == PreviewUploadStatus.UPLOADING })
            val summary = context.getString(when {
                batch.isEmpty() -> R.string.preview_log_no_batch
                snapshot.running -> R.string.preview_log_upload_running
                else -> R.string.preview_log_upload_done
            })
            ui.devBatchSummary.setTextIfChanged(snapshot.issue?.let { "$summary\n$it" } ?: summary)
            val recoverable = batch.any(PreviewUploadRow::retryable)
            ui.devRetryFailed.visibility = if (recoverable) View.VISIBLE else View.GONE
            ui.devRetryFailed.isEnabled = recoverable && !snapshot.running
        }
    }

    private fun prepare(source: View, names: Set<String>, retry: Boolean) {
        if (names.isEmpty()) return
        logs.prepare(names, retry) prepared@{ plan ->
            if (visible !== source || !source.isShown) return@prepared
            if (plan == null) {
                Toast.makeText(source.context, R.string.preview_log_request_unavailable, Toast.LENGTH_SHORT).show()
            } else {
                confirmation = plan
                navigate(if (retry) RETRY_LOG_UPLOAD else CONFIRM_LOG_UPLOAD)
            }
        }
    }

    fun bindModal(view: View, route: ReviewRoute) {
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
                val plan = confirmation.also { confirmation = null }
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
                val row = logs.snapshot.uploads.firstOrNull { it.file.name == selectedFailure && it.retryable }
                selectedFailure = null
                view.setTag(R.id.dev_upload_all_logs, row?.file?.name)
                dialogConfirm.isEnabled = row != null && !logs.snapshot.running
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
                if (logs.snapshot.running) return true
                logs.upload(plan)
                selectionMode = false
                selected.clear()
                navigate(LOG_UPLOAD_RESULTS)
            }
            LOG_UPLOAD_FAILURE -> {
                val name = view.getTag(R.id.dev_upload_all_logs) as? String ?: return true
                visible?.takeIf { it.id == R.id.dev_upload_screen }?.let { prepare(it, setOf(name), retry = true) }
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

private class LogRows<T>(context: Context, multiple: Boolean = false) : ArrayAdapter<T>(context,
    if (multiple) R.layout.preview_log_check_row else R.layout.preview_index_row, android.R.id.text1) {
    fun replace(rows: List<T>) {
        setNotifyOnChange(false)
        clear()
        addAll(rows)
        notifyDataSetChanged()
    }
}

private fun android.widget.TextView.setTextIfChanged(value: String) { if (text.toString() != value) text = value }
private fun Context.logDate(at: Long) = DateFormat.format("yyyy-MM-dd HH:mm:ss", at).toString()
private fun Context.logSize(bytes: Long) = getString(R.string.preview_log_size, NumberFormat.getIntegerInstance().format(bytes))
private fun Context.logLabel(file: PreviewLogFile) = getString(R.string.preview_log_file_row, file.name, logDate(file.modified), logSize(file.bytes))
