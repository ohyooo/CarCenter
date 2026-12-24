package com.ohyooo.my16ada.preview

import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.os.Bundle
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.ActivityPreviewBinding
import com.ohyooo.my16ada.databinding.DialogChooseBackgroundRetentionBinding
import com.ohyooo.my16ada.databinding.DialogConfirmLogUploadBinding
import com.ohyooo.my16ada.databinding.DialogConfirmationBinding
import com.ohyooo.my16ada.databinding.DialogPreviewCatalogBinding
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.preview.driving.DrivingRecordReview
import com.ohyooo.my16ada.preview.logs.PreviewLogReview
import com.ohyooo.my16ada.preview.logs.PreviewUploadPlan
import com.ohyooo.my16ada.preview.ui.BoundPage
import com.ohyooo.my16ada.preview.update.UpdateOfferUi
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

internal const val REVIEW_LAYOUT_PREFERENCES = "layout_review"
internal const val REVIEW_DARK_THEME = "dark"


internal class PreviewDialogs(
    private val activity: PreviewActivity,
    private val ui: ActivityPreviewBinding,
    private val state: () -> PreviewUiState,
    private val send: (PreviewAction) -> Unit,
    private val audioReview: PreviewAudioReview,
    private val logReview: PreviewLogReview,
    private val drivingRecords: DrivingRecordReview,
    private val showUpdatePage: () -> Unit,
) {
    private var dialog: Dialog? = null
    private var body: BoundPage? = null
    private var catalogGroup = ReviewGroup.ALL
    private var cancelled: (() -> Unit)? = null

    var modalRoute: ReviewRoute? = null
        private set
    val isShowing: Boolean get() = dialog?.isShowing == true
    val content: View? get() = dialog?.takeIf { it.isShowing }?.findViewById(android.R.id.content)

    fun render(state: PreviewUiState) {
        if (isShowing) body?.render?.invoke(state)
    }

    fun restore(state: Bundle) {
        catalogGroup = ReviewGroup.entries.firstOrNull { it.name == state.getString(GROUP) } ?: ReviewGroup.ALL
    }

    fun save(state: Bundle) {
        state.putString(GROUP, catalogGroup.name)
    }

    fun showCatalog() = open(null)

    fun showModal(page: ReviewPage) = open(page.id)

    private fun open(route: ReviewRoute?) {
        val manager = activity.supportFragmentManager
        if (manager.isStateSaved || activity.isFinishing) return
        PreviewDialogFragment().apply {
            arguments = Bundle().apply { putString(MODAL, route?.name) }
        }.showNow(manager, "previewDialog")
    }

    fun create(route: ReviewRoute?): Dialog {
        val uploadPlan = logReview.takeUploadPlan(route)
        dialog?.dismiss()
        cancelled = null
        return if (route == null) catalog() else modal(ReviewCatalog.byId.getValue(route), uploadPlan)
    }

    fun cancel(window: DialogInterface) {
        if (dialog === window) cancelled?.invoke()
    }

    fun dismissShowing(): Boolean {
        val shown = dialog?.takeIf { it.isShowing } ?: return false
        shown.cancel()
        return true
    }

    fun close() {
        logReview.cancelPendingPrompt()
        dialog?.dismiss()
        dialog = null
        body = null
        modalRoute = null
    }

    private fun catalog(): Dialog {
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
            choices.getOrNull(i)?.let {
                picker.dismiss()
                send(PreviewAction.Navigate(NavigationIntent.Review(it.id)))
            }
        }
        val prefs = activity.getSharedPreferences(REVIEW_LAYOUT_PREFERENCES, Context.MODE_PRIVATE)
        val dark = prefs.getBoolean(REVIEW_DARK_THEME, true)
        layout.palette.setText(if (dark) R.string.shell_switch_light else R.string.shell_switch_dark)
        layout.palette.setOnClickListener {
            prefs.edit().putBoolean(REVIEW_DARK_THEME, !dark).apply()
            activity.recreate()
        }
        layout.close.setOnClickListener { picker.dismiss() }
        return prepare(picker, BoundPage(layout.root), null)
    }

    private fun rowAdapter(items: List<String>): ArrayAdapter<String> =
        ArrayAdapter(activity, R.layout.preview_index_row, android.R.id.text1, items)

    private fun modal(page: ReviewPage, uploadPlan: PreviewUploadPlan?): Dialog {
        val updateOffer = if (page.base == CONFIRM_APP_UPDATE) state().update.pendingOffer else null
        val pageBody = bindModalBody(page, updateOffer, uploadPlan)
        val view = pageBody.root
        val modal = Dialog(activity).apply { requestWindowFeature(Window.FEATURE_NO_TITLE) }
        if (updateOffer != null) cancelled = { send(PreviewAction.OfferDismissed(updateOffer.ticket)) }
        view.findViewById<View>(R.id.dialog_cancel)?.setOnClickListener {
            if (dialog === modal && modal.isShowing) send(PreviewAction.Back)
        }
        view.findViewById<View>(R.id.dialog_confirm)?.setOnClickListener { button ->
            if (dialog !== modal || !modal.isShowing || !button.isEnabled) return@setOnClickListener
            when (page.base) {
                STEP_FM_UP -> {
                    audioReview.confirmTune(page.id, view.hasWindowFocus())
                    modal.dismiss()
                }
                CONFIRM_APP_UPDATE -> {
                    modal.dismiss()
                    if (updateOffer != null && state().update.pendingOffer?.ticket == updateOffer.ticket) {
                        showUpdatePage()
                        send(PreviewAction.DownloadConfirmed(updateOffer.ticket))
                    }
                }
                else -> confirmModal(page, view, modal)
            }
        }
        return prepare(modal, pageBody, page.id)
    }

    private fun bindModalBody(page: ReviewPage, offer: UpdateOfferUi?, uploadPlan: PreviewUploadPlan?): BoundPage {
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

        logReview.bindModal(view, page.id, uploadPlan)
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
            layout.dialogConfirm.isEnabled = offer != null && it.update.pendingOffer?.ticket == offer.ticket
        })
    }

    private fun confirmModal(page: ReviewPage, view: View, modal: Dialog) {
        val action = when (page.base) {
            DISCONNECT_VEHICLE -> PreviewAction.DisconnectConfirmed
            MEASURE_BATTERY_VOLTAGE -> PreviewAction.MeasurementConfirmed(page.dataSources.measurement)
            ENABLE_ROOT_PERMISSION -> PreviewAction.RootConfirmed
            CHOOSE_BACKGROUND_RETENTION -> {
                val checked = DialogChooseBackgroundRetentionBinding.bind(view).dialogRetention.checkedRadioButtonId
                BackgroundRetention.entries.firstOrNull { it.optionId == checked }?.let { PreviewAction.RetentionSelected(it) }
            }
            CONFIRM_EXIT -> PreviewAction.ExitConfirmed
            else -> PreviewAction.LocalDialogConfirmed(page.id)
        }
        if (action !is PreviewAction.LocalDialogConfirmed) modal.dismiss()
        action?.let(send)
    }


    fun confirmLocalDialog(route: ReviewRoute) {
        val shown = dialog?.takeIf { it.isShowing && modalRoute == route } ?: return
        val view = body?.root ?: return
        if (view.findViewById<View>(R.id.dialog_confirm)?.isEnabled != true) return
        shown.dismiss()
        if (logReview.confirmModal(view, route)) return
        val base = ReviewCatalog.byId.getValue(route).base
        if (base == EXPORT_DRIVING_ROUTE || base == CLEAR_DRIVING_RECORDS) drivingRecords.confirmModal(view, base)
        else Toast.makeText(view.context, R.string.shell_local_only, Toast.LENGTH_SHORT).show()
    }


    @Suppress("DEPRECATION")
    private fun prepare(windowDialog: Dialog, pageBody: BoundPage, route: ReviewRoute?): Dialog {
        dialog = windowDialog
        body = pageBody
        modalRoute = route
        pageBody.root.isSaveFromParentEnabled = false
        windowDialog.setContentView(pageBody.root)
        windowDialog.setCanceledOnTouchOutside(false)
        val window = requireNotNull(windowDialog.window)
        window.setBackgroundDrawableResource(android.R.color.transparent)
        window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN or WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setDimAmount(0.60f)
        return windowDialog
    }

    fun dismissed(window: DialogInterface, route: ReviewRoute?) {
        if (dialog === window) {
            dialog = null
            body = null
            modalRoute = null
            cancelled = null
        }
        if (route == STEP_FM_UP || route == STEP_FM_DOWN) audioReview.clearTuneConsent()
    }

    fun resize(window: Window, route: ReviewRoute?) {
        val long = route?.let { ReviewCatalog.byId.getValue(it).base } in LONG_DIALOGS
        val width = if (route == null) 640 else if (long) 608 else 560
        val height = if (route == null) 424 else if (long) 400 else 288
        val availableWidth = ui.root.width.takeIf { it > 0 } ?: activity.resources.displayMetrics.widthPixels
        val availableHeight = ui.root.height.takeIf { it > 0 } ?: activity.resources.displayMetrics.heightPixels
        window.setLayout(minOf(dp(width), (availableWidth - dp(16)).coerceAtLeast(1)),
            minOf(dp(height), (availableHeight - dp(16)).coerceAtLeast(1)))
    }

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).roundToInt()

    private companion object {
        const val GROUP = "group"
        val LONG_DIALOGS = setOf(CHOOSE_BACKGROUND_RETENTION, CHOOSE_LOG_LEVEL, CONFIRM_LOG_UPLOAD, LOG_UPLOAD_FAILURE, CLEAR_DRIVING_RECORDS)
    }
}

private const val MODAL = "modal"

internal class PreviewDialogFragment : DialogFragment() {
    private val host get() = requireActivity() as PreviewActivity
    private val route get() = ReviewCatalog.routeNamed(requireArguments().getString(MODAL))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (savedInstanceState != null && route != null &&
            route !in setOf(CHOOSE_BACKGROUND_RETENTION, ENABLE_ROOT_PERMISSION, CHOOSE_LOG_LEVEL, CONFIRM_EXIT)
        ) {
            showsDialog = false
            return
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                host.viewModel.state.collect { host.dialogs.render(it) }
            }
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog = host.dialogs.create(route)

    override fun onStart() {
        super.onStart()
        if (!showsDialog) dismiss() else host.dialogs.resize(requireNotNull(requireDialog().window), route)
    }

    override fun onCancel(dialog: DialogInterface) {
        host.dialogs.cancel(dialog)
        super.onCancel(dialog)
    }

    override fun onDismiss(dialog: DialogInterface) {
        (activity as? PreviewActivity)?.dialogs?.dismissed(dialog, route)
        super.onDismiss(dialog)
    }
}
