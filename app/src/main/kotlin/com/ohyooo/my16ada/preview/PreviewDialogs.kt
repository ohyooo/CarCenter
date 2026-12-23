package com.ohyooo.my16ada.preview

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.ActivityPreviewBinding
import com.ohyooo.my16ada.databinding.DialogChooseBackgroundRetentionBinding
import com.ohyooo.my16ada.databinding.DialogConfirmLogUploadBinding
import com.ohyooo.my16ada.databinding.DialogConfirmationBinding
import com.ohyooo.my16ada.databinding.DialogPreviewCatalogBinding
import com.ohyooo.my16ada.preview.ReviewRoute.*
import kotlin.math.roundToInt

internal const val REVIEW_LAYOUT_PREFERENCES = "layout_review"
internal const val REVIEW_DARK_THEME = "dark"


internal class PreviewDialogs(
    private val activity: Activity,
    private val ui: ActivityPreviewBinding,
    private val state: () -> PreviewUiState,
    private val send: (PreviewAction) -> Unit,
    private val audioReview: PreviewAudioReview,
    private val logReview: PreviewLogReview,
    private val drivingRecords: DrivingRecordReview,
    private val openFromCatalog: (ReviewPage) -> Unit,
    private val showUpdatePage: () -> Unit,
    private val dispatch: (String) -> Unit,
) {
    private var dialog: Dialog? = null
    private var body: BoundPage? = null
    private var catalogGroup = ReviewGroup.ALL
    private var pendingRestore: Runnable? = null

    var modalRoute: ReviewRoute? = null
        private set
    val isShowing: Boolean get() = dialog?.isShowing == true
    val content: View? get() = dialog?.takeIf { it.isShowing }?.findViewById(android.R.id.content)

    fun render(state: PreviewUiState) {
        if (isShowing) body?.render?.invoke(state)
    }

    fun restore(state: Bundle) {
        catalogGroup = ReviewGroup.entries.firstOrNull { it.name == state.getString(GROUP) } ?: ReviewGroup.ALL
        val requested = restorableModal(ReviewCatalog.routeNamed(state.getString(MODAL)))?.let(ReviewCatalog.byId::get)
        val openPicker = state.getBoolean(CATALOG)
        if (!openPicker && requested == null) return
        val task = Runnable {
            pendingRestore = null
            if (openPicker) showCatalog() else requested?.let { showModal(it) }
        }
        pendingRestore = task
        ui.root.post(task)
    }

    fun save(state: Bundle) {
        state.putBoolean(CATALOG, dialog != null && modalRoute == null)
        state.putString(GROUP, catalogGroup.name)
        state.putString(MODAL, restorableModal(modalRoute)?.name)
    }


    private fun restorableModal(route: ReviewRoute?): ReviewRoute? = when (route) {
        CHOOSE_BACKGROUND_RETENTION, ENABLE_ROOT_PERMISSION, CHOOSE_LOG_LEVEL, CONFIRM_EXIT -> route
        else -> null
    }

    fun dismissShowing(): Boolean {
        val shown = dialog?.takeIf { it.isShowing } ?: return false
        shown.dismiss()
        return true
    }

    fun close() {
        pendingRestore?.let { ui.root.removeCallbacks(it) }
        pendingRestore = null
        dialog?.dismiss()
        dialog = null
        body = null
        modalRoute = null
    }

    fun showCatalog() {
        val layout = DialogPreviewCatalogBinding.inflate(activity.layoutInflater)
        val picker = Dialog(activity).apply { requestWindowFeature(Window.FEATURE_NO_TITLE) }
        val groups = ReviewGroup.entries.toList()
        layout.group.adapter = rowAdapter(groups.map { activity.getString(it.label) })
        var choices = emptyList<ReviewPage>()
        fun refresh(index: Int) {
            catalogGroup = groups[index]
            choices = ReviewCatalog.pages.filter { it.inMenu && (catalogGroup == ReviewGroup.ALL || catalogGroup == it.group) }
            layout.pages.adapter = rowAdapter(choices.map { activity.getString(it.title) })
        }
        layout.group.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, position: Int, id: Long) { refresh(position) }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        val selected = groups.indexOf(catalogGroup)
        refresh(selected)
        layout.group.setSelection(selected)
        layout.pages.onItemClickListener = AdapterView.OnItemClickListener { _, _, i, _ ->
            picker.dismiss()
            openFromCatalog(choices[i])
        }
        val prefs = activity.getSharedPreferences(REVIEW_LAYOUT_PREFERENCES, Context.MODE_PRIVATE)
        val dark = prefs.getBoolean(REVIEW_DARK_THEME, true)
        layout.palette.setText(if (dark) R.string.shell_switch_light else R.string.shell_switch_dark)
        layout.palette.setOnClickListener {
            prefs.edit().putBoolean(REVIEW_DARK_THEME, !dark).apply()
            activity.recreate()
        }
        layout.close.setOnClickListener { picker.dismiss() }
        show(picker, BoundPage(layout.root), 640, 424, null)
    }

    private fun rowAdapter(items: List<String>): ArrayAdapter<String> =
        ArrayAdapter(activity, R.layout.preview_index_row, android.R.id.text1, items)

    fun showModal(page: ReviewPage, startupOffer: Boolean = false) {
        val updateOffer = if (page.base == CONFIRM_APP_UPDATE) state().update.pendingOffer else null
        val pageBody = bindModalBody(page, updateOffer)
        val view = pageBody.root
        val modal = Dialog(activity).apply { requestWindowFeature(Window.FEATURE_NO_TITLE) }
        var confirmedUpdate = false
        wireTags(view) { tag ->
            when (tag) {
                "back" -> modal.dismiss()
                "confirm" -> {
                    if (page.base == STEP_FM_UP) audioReview.confirmTune(page.id, view.hasWindowFocus())
                    confirmedUpdate = page.base == CONFIRM_APP_UPDATE && updateOffer != null
                    modal.dismiss()
                    if (page.base == CONFIRM_APP_UPDATE) {
                        if (updateOffer != null) {
                            showUpdatePage()
                            send(PreviewAction.DownloadConfirmed(updateOffer))
                        }
                    } else if (page.base != STEP_FM_UP) confirmModal(page, view)
                }
                else -> { modal.dismiss(); dispatch(tag) }
            }
        }
        val long = page.base in LONG_DIALOGS
        show(modal, pageBody, if (long) 608 else 560, if (long) 400 else 288, page.id) {
            if (startupOffer && !confirmedUpdate && updateOffer != null) send(PreviewAction.OfferDismissed(updateOffer))
        }
    }

    private fun bindModalBody(page: ReviewPage, offer: UpdateOffer?): BoundPage {
        val view = activity.layoutInflater.inflate(page.layout, ui.content, false)
        if (page.layout == R.layout.dialog_confirmation) bindConfirmationDialog(view, page.id)
        if (page.id == RETRY_LOG_UPLOAD) DialogConfirmLogUploadBinding.bind(view).dialogTitle
            .setText(R.string.dialog_confirm_log_upload_title_retry)
        if (page.base == STEP_FM_UP) with(DialogConfirmationBinding.bind(view)) {
            audioReview.tuneContext(page.id)?.let { current ->
                dialogMessage.text = activity.getString(R.string.audio_tune_confirmation_context, current, dialogMessage.text)
            }
            dialogConfirm.filterTouchesWhenObscured = true
        }

        logReview.bindModal(view, page.id)
        drivingRecords.prepareModal(view, page.id)
        if (page.base == CHOOSE_BACKGROUND_RETENTION) with(DialogChooseBackgroundRetentionBinding.bind(view)) {
            state().settings.retention?.let { dialogRetention.check(it.optionId) }
            dialogConfirm.isEnabled = dialogRetention.checkedRadioButtonId != View.NO_ID
            dialogRetention.setOnCheckedChangeListener { _, id -> dialogConfirm.isEnabled = id != View.NO_ID }
        }
        if (page.base != CONFIRM_APP_UPDATE) return BoundPage(view)
        val layout = DialogConfirmationBinding.bind(view)
        with(layout) {
            dialogDetailPrimary.visibility = if (offer == null) View.GONE else View.VISIBLE
            if (offer != null) dialogDetailPrimary.text = activity.getString(R.string.st_update_version, offer.versionCode)
            dialogDetailSecondary.visibility = View.GONE
            if (UpdateInstaller.usesLegacyFileUri) dialogMessage.setText(R.string.st_update_modal_legacy)
            dialogConfirm.isEnabled = offer != null
            dialogConfirm.filterTouchesWhenObscured = true
        }

        return BoundPage(view, render = {
            layout.dialogConfirm.isEnabled = offer != null && it.update.pendingOffer === offer
        })
    }

    private fun confirmModal(page: ReviewPage, view: View) {
        if (logReview.confirmModal(view, page.id)) return
        if (page.base == EXPORT_DRIVING_ROUTE || page.base == CLEAR_DRIVING_RECORDS) {
            drivingRecords.confirmModal(view, page.base)
            return
        }
        when (page.base) {
            DISCONNECT_VEHICLE -> send(PreviewAction.DisconnectConfirmed)
            MEASURE_BATTERY_VOLTAGE -> send(PreviewAction.MeasurementConfirmed(page.dataSources.measurement))
            ENABLE_ROOT_PERMISSION -> send(PreviewAction.RootConfirmed)
            CHOOSE_BACKGROUND_RETENTION -> {
                val checked = DialogChooseBackgroundRetentionBinding.bind(view).dialogRetention.checkedRadioButtonId
                BackgroundRetention.entries.firstOrNull { it.optionId == checked }?.let { send(PreviewAction.RetentionSelected(it)) }
            }
            CONFIRM_EXIT -> send(PreviewAction.ExitConfirmed)
            else -> Toast.makeText(view.context, R.string.shell_local_only, Toast.LENGTH_SHORT).show()
        }
    }


    @Suppress("DEPRECATION")
    private fun show(windowDialog: Dialog, pageBody: BoundPage, width: Int, height: Int, route: ReviewRoute?,
        afterDismiss: () -> Unit = {}) {
        dialog?.dismiss()
        dialog = windowDialog
        body = pageBody
        modalRoute = route
        windowDialog.setContentView(pageBody.root)
        windowDialog.setCanceledOnTouchOutside(false)
        windowDialog.setOnDismissListener {
            if (dialog === windowDialog) {
                dialog = null
                body = null
                modalRoute = null
            }
            afterDismiss()
            if (route == STEP_FM_UP || route == STEP_FM_DOWN) audioReview.clearTuneConsent()
        }
        val window = requireNotNull(windowDialog.window)
        window.setBackgroundDrawableResource(android.R.color.transparent)
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN or WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setDimAmount(0.60f)
        windowDialog.show()
        val availableWidth = ui.root.width.takeIf { it > 0 } ?: activity.resources.displayMetrics.widthPixels
        val availableHeight = ui.root.height.takeIf { it > 0 } ?: activity.resources.displayMetrics.heightPixels
        window.setLayout(minOf(dp(width), (availableWidth - dp(16)).coerceAtLeast(1)),
            minOf(dp(height), (availableHeight - dp(16)).coerceAtLeast(1)))
    }

    private fun wireTags(view: View, click: (String) -> Unit) {
        (view.tag as? String)?.let { tag -> view.setOnClickListener { click(tag) } }
        if (view is ViewGroup) for (i in 0 until view.childCount) wireTags(view.getChildAt(i), click)
    }

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).roundToInt()

    private companion object {
        const val MODAL = "modal"
        const val GROUP = "group"
        const val CATALOG = "catalog"
        val LONG_DIALOGS = setOf(CHOOSE_BACKGROUND_RETENTION, CHOOSE_LOG_LEVEL, CONFIRM_LOG_UPLOAD, LOG_UPLOAD_FAILURE, CLEAR_DRIVING_RECORDS)
    }
}
