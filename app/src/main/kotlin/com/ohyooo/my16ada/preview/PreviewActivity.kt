package com.ohyooo.my16ada.preview

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.addCallback
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.ActivityPreviewBinding
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.preview.directory.SdkDirectoryReview
import com.ohyooo.my16ada.preview.driving.DrivingRecordReview
import com.ohyooo.my16ada.preview.driving.RecordHistoryViewModel
import com.ohyooo.my16ada.preview.logs.PreviewLogReview
import com.ohyooo.my16ada.preview.logs.PreviewLogs
import com.ohyooo.my16ada.preview.session.SessionRepository
import com.ohyooo.my16ada.preview.ui.DeveloperPageRenderer
import com.ohyooo.my16ada.preview.ui.PreviewPageRenderer
import com.ohyooo.my16ada.preview.ui.PreviewPageSources
import com.ohyooo.my16ada.preview.ui.PreviewPresenter
import com.ohyooo.my16ada.preview.ui.PreviewReadCheckView
import com.ohyooo.my16ada.preview.ui.PreviewSnapshotSource
import com.ohyooo.my16ada.preview.ui.SettingsPageRenderer
import com.ohyooo.my16ada.preview.update.PreviewUpdate
import com.ohyooo.my16ada.preview.update.UpdateUi
import com.ohyooo.my16ada.sdk.CatalogCaller


@Volatile internal var reviewFontScaleForDeviceTest: Float? = null
@Volatile internal var previewOfflineForDeviceTest: Boolean = false


public class PreviewActivity : FragmentActivity() {
    private lateinit var ui: ActivityPreviewBinding
    internal lateinit var navigation: PreviewNavigation
        private set
    internal lateinit var viewModel: PreviewViewModel
        private set
    private val current: ReviewPage get() = navigation.current
    internal val attachedPage: ReviewPage?
        get() = if (!destroyed && ::navigation.isInitialized && navigation.currentContent?.parent != null) current else null
    private val drivingRecords by lazy {
        DrivingRecordReview(this, ::navigate,
            ViewModelProvider(this)[RecordHistoryViewModel::class.java])
    }
    private val live by lazy { SessionRepository.get(applicationContext) }
    private val sessionObserver by lazy {
        SessionRepository.Observer(
            changed = ::onLiveChanged,
            statsChanged = { if (attachedPage?.base == SYSTEM_STATISTICS) publishUi() },
            recordReadings = drivingRecords.capture::observe,
            recordSession = drivingRecords::session,
            recordFailed = { if (foreground) Toast.makeText(this, R.string.record_consumer_failed, Toast.LENGTH_SHORT).show() },
            settingsChanged = ::onSettingsSaved,
            expired = ::expireBackgroundSession,
        )
    }
    private val sources by lazy { PreviewPageSources(this, live, audioReview, ::publishUi) }
    private val camera get() = sources.camera
    private val location get() = sources.location
    private val audioReview by lazy { PreviewAudioReview(this, live, ::invalidatePage, ::navigate) }
    private val readChecks by lazy {
        PreviewReadChecks(applicationContext, live, { at, lines -> previewLogs.persistCheck(at, lines) }, ::invalidatePage)
    }
    private val readCheckSurface by lazy { PreviewReadCheckView(::dispatch) }
    private val sdkDirectory by lazy { SdkDirectoryReview(::navigate, ::invalidatePage, readChecks) }
    private val previewLogs by lazy { PreviewLogs.Session.get(applicationContext) }
    private val logReview by lazy { PreviewLogReview(previewLogs, ::navigate) }
    private var clearLiveViewsOnResume = false
    private val settings get() = live.settings
    private val update by lazy { PreviewUpdate.obtain(this, viewModel) }
    private val presenter: PreviewPresenter by lazy {
        PreviewPresenter(this, ui.root, live, sessionObserver, drivingRecords,
            PreviewSnapshotSource(live, settings, location, camera, readChecks))
    }
    private val pageRenderer by lazy {
        PreviewPageRenderer(
            navigate = ::navigate,
            dispatch = ::dispatch,
            settings = SettingsPageRenderer(
                ::dispatch, location,
            ),
            developer = DeveloperPageRenderer(readCheckSurface, ::dispatch),
            directory = sdkDirectory,
            renderCamera = camera::renderOverview,
            renderAudio = audioReview::render,
        )
    }
    internal val dialogs by lazy {
        PreviewDialogs(
            activity = this, ui = ui, state = { viewModel.state.value }, send = ::dispatch, audioReview = audioReview,
            logReview = logReview, drivingRecords = drivingRecords,
            showUpdatePage = { if (current.id != APP_UPDATE) navigate(APP_UPDATE) },
        )
    }
    internal var foreground = false
        private set
    private var destroyed = false
    private var backgroundInstaller = false
    private lateinit var startup: PreviewStartup

    protected override fun attachBaseContext(newBase: Context): Unit {
        val dark = newBase.getSharedPreferences(REVIEW_LAYOUT_PREFERENCES, Context.MODE_PRIVATE).getBoolean(REVIEW_DARK_THEME, true)
        val mode = if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        val override = Configuration(newBase.resources.configuration).apply {
            orientation = Configuration.ORIENTATION_LANDSCAPE
            reviewFontScaleForDeviceTest?.let { fontScale = it }
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
        }
        super.attachBaseContext(newBase.createConfigurationContext(override))
    }

    protected override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel = ViewModelProvider(this, PreviewViewModel.Factory)[PreviewViewModel::class.java]
        @Suppress("DEPRECATION")
        val recreation = lastCustomNonConfigurationInstance as? RecreationUi
        if (savedInstanceState == null && recreation == null) live.prepareFreshLaunch()
        ui = ActivityPreviewBinding.inflate(layoutInflater)
        startup = PreviewStartup(this, ui.root, live, { live.owns(sessionObserver) }, ::dispatch) {
            camera.synchronize()
            sources.synchronize()
            invalidatePage()
        }
        startup.prepare(savedInstanceState == null, recreation?.reconnect == true)

        ui.root.isSaveFromParentEnabled = false
        setContentView(ui.root)
        navigation = PreviewNavigation(this, ui,
            openModal = { dialogs.showModal(it) },
            openCamera = { camera.choose() },
            railSelected = { dispatch(PreviewAction.Navigate(it)) },
            pageSelected = sources::select,
            bindPage = pageRenderer::bind,
            onPageAttached = ::onPageAttached,
            onPageDetached = ::onPageDetached,
            updateContent = ::invalidatePage,
        )
        update.restoreInstaller(savedInstanceState)
        backgroundInstaller = update.state is UpdateUi.Installing
        savedInstanceState?.getLong(RECORD_SELECTION)?.let(drivingRecords::restoreSelection)

        ui.back.setOnClickListener { dispatch(PreviewAction.Back) }
        ui.review.setOnClickListener { dispatch(PreviewAction.OpenReviewCatalog) }
        ui.session.setOnClickListener { navigate(VEHICLE_CONNECTION) }
        savedInstanceState?.let(sdkDirectory::restore)
        recreation?.searches?.let(sdkDirectory::restoreSearches)
        navigation.attach(savedInstanceState)
        onBackPressedDispatcher.addCallback(this) { dispatch(PreviewAction.Back) }
        if (savedInstanceState != null) {
            dialogs.restore(savedInstanceState)
        }
        presenter.observe { startup.continueUpdate() }
    }

    protected override fun onSaveInstanceState(outState: Bundle): Unit {
        super.onSaveInstanceState(outState)
        navigation.save(outState)
        sdkDirectory.save(outState)
        dialogs.save(outState)
        update.saveInstaller(outState)
        outState.putLong(RECORD_SELECTION, drivingRecords.saveSelection())
    }

    protected override fun onStart() {
        super.onStart()
        live.attach(sessionObserver)

        if (live.backgroundExpired()) {
            live.expireIfDue()
            viewModel.presentSessionFrame(live.state.value)
        } else {
            live.catchUp()
            invalidatePage()
        }
    }

    protected override fun onResume() {
        super.onResume()
        live.attach(sessionObserver)
        update.expireInstallerIfNeeded()

        live.expireIfDue()
        if (isFinishing) return
        backgroundInstaller = false
        foreground = true
        live.onResume(sessionObserver)
        location.refreshPermission()
        audioReview.resume()
        drivingRecords.foreground(true)
        if (clearLiveViewsOnResume) {
            clearLiveViewsOnResume = false
            navigation.render()
        }
        if (live.active) live.refreshPermissions()
        camera.resume()
        sources.synchronize()
        attachedPage?.let { drivingRecords.preparePage(it.id) }
        sources.syncConnectionDetails()
        live.catchUp()
        invalidatePage()
        startup.continueStartup()
    }

    protected override fun onPause() {
        foreground = false
        navigation.cancelPendingWindow()
        live.onPause(sessionObserver)
        startup.pause()
        logReview.cancelPendingPrompt()
        readChecks.clear()
        if (live.owns(sessionObserver)) live.rootStats.clear()
        location.clearRead()
        sources.clearConnectionDetails()
        audioReview.pause()
        drivingRecords.foreground(false)
        camera.pause()
        sources.refreshCameraSurface()
        invalidatePage()
        super.onPause()
    }

    public override fun onWindowFocusChanged(hasFocus: Boolean): Unit {
        super.onWindowFocusChanged(hasFocus)
        if (destroyed) return
        if (!hasFocus) {
            sources.clearConnectionDetails()
            camera.loseFocus()
        } else {
            sources.syncConnectionDetails()
            startup.continueStartup()
        }
    }

    protected override fun onStop() {
        if (!isChangingConfigurations && !isFinishing) {
            backgroundInstaller = update.state is UpdateUi.Installing
            live.onBackground(sessionObserver)
        }
        super.onStop()
    }

    @Deprecated("Retains only in-process session handoff data")
    public override fun onRetainCustomNonConfigurationInstance(): Any = RecreationUi(
        startup.reconnect,
        sdkDirectory.retainSearches(),
    )

    protected override fun onDestroy() {
        try {
            destroyed = true
            var pagesReleased = false
            try {

                if (live.owns(sessionObserver)) dispatch(PreviewAction.ClearSession)
                presenter.cancelExpiry()
                sources.clearConnectionDetails()
                location.reset()
                if (!isChangingConfigurations || isFinishing) update.close()
                logReview.detach()
                camera.pause()
                readChecks.clear()
                sdkDirectory.close()
                drivingRecords.close()
                dialogs.close()
                pagesReleased = true
            } finally {

                val wasOwner = live.owns(sessionObserver)
                live.detach(sessionObserver, pagesReleased && isChangingConfigurations && !isFinishing)
                if (wasOwner) viewModel.presentSessionFrame(live.state.value)
                if (!live.active) previewLogs.seal()
            }
        } finally {
            super.onDestroy()
        }
    }

    @Deprecated("API 17 system installer handoff")
    protected override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Unit {
        super.onActivityResult(requestCode, resultCode, data)
        update.installerReturned(requestCode, resultCode)
    }


    private fun endProductSession(caller: CatalogCaller?) {

        readChecks.clear()
        presenter.cancelExpiry()
        startup.cancelConnection(resetStartup = caller != null)
        location.reset()
        audioReview.disconnect()
        camera.sessionStopping()
        if (caller != null && live.owns(sessionObserver)) live.stop(caller)

        viewModel.presentSessionFrame(live.state.value)
    }

    private fun expireBackgroundSession() {
        if (!backgroundInstaller) {
            exitProduct()
            return
        }

        endProductSession(CatalogCaller.STOP_ACTIVITY)
        clearLiveViews()
        clearLiveViewsOnResume = true
        previewLogs.seal()
    }

    private fun exitProduct() {
        if (isFinishing) return
        if (live.owns(sessionObserver)) live.clearDeadline()
        endProductSession(CatalogCaller.STOP_ACTIVITY)
        clearLiveViews()
        previewLogs.cancelUploads()
        previewLogs.seal()
        update.close()
        finish()
    }

    private fun onSettingsSaved(failed: Boolean) {
        if (failed) Toast.makeText(this, R.string.st_settings_save_failed, Toast.LENGTH_SHORT).show()
        sources.synchronize()
        invalidatePage()
    }

    private fun dispatch(action: PreviewAction) {
        val effect = viewModel.reduce(action) ?: return
        effects.execute(effect)
    }

    private val effects by lazy {
        PreviewEffectExecutor(
            this, navigation, dialogs, live, settings, location, update, readChecks,
            dismissCameraPreview = { camera.dismissPreview() },
            dismissLogPage = { logReview.back() },
            connect = startup::requestConnection,
            disconnect = ::disconnectFromDialog,
            exit = ::exitProduct,
            cameraChanged = {
                camera.synchronize()
                sources.refreshCameraSurface()
                invalidatePage()
            },
        )
    }

    private fun navigate(id: ReviewRoute) = dispatch(PreviewAction.Navigate(NavigationIntent.Open(id)))


    internal fun openReviewForDeviceTest(page: ReviewPage) {
        dialogs.close()
        dispatch(PreviewAction.Navigate(NavigationIntent.Review(page.id)))
    }

    internal fun isLiveReadingActiveForDeviceTest(): Boolean = live.active

    internal fun activeReviewForDeviceTest(): ReviewRoute =
        if (dialogs.isShowing) requireNotNull(dialogs.modalRoute) else current.id

    internal fun surfaceForDeviceTest(): View? = dialogs.content ?: navigation.currentContent

    private fun onPageDetached(route: ReviewRoute) {

        if (destroyed) return
        sources.detach(route)
        if (route == LOG_OVERVIEW || route == LOG_FILES || route == LOG_UPLOAD_RESULTS) logReview.detach()
        sdkDirectory.hide()
        drivingRecords.leavePage(current.id.takeUnless { it == route })
        readChecks.leavePage()
        if (ReviewCatalog.byId.getValue(route).base == SYSTEM_STATISTICS && live.owns(sessionObserver)) live.rootStats.clear()
        audioReview.selectRoute(null)
    }

    private fun onPageAttached(page: ReviewPage) {
        val content = navigation.currentContent ?: return
        sdkDirectory.attach(content, page.id)
        logReview.show(content, page.id)
        drivingRecords.attach(content, page.id)
        sources.synchronize()
        sources.syncConnectionDetails()
    }

    private fun onLiveChanged() {
        if (destroyed) return
        if (!live.active) {
            endProductSession(null)
            resetSessionViews()
            return
        }
        if (!foreground) return
        val page = attachedPage ?: return
        val sourcesChanged = sources.synchronize()
        drivingRecords.preparePage(page.id)
        if (sourcesChanged) invalidatePage()
    }

    private fun invalidatePage() = publishUi(invalidate = true)

    private fun publishUi(invalidate: Boolean = false): Unit = presenter.publish(invalidate)

    internal fun renderUi(state: PreviewUiState) = presenter.render(state)

    private fun clearLiveViews() {
        readChecks.clear()
        drivingRecords.leavePage()
        navigation.clearCachedViews()
    }

    private fun disconnectFromDialog() {
        endProductSession(CatalogCaller.DISCONNECT)
        resetSessionViews()
    }

    private fun resetSessionViews() {
        clearLiveViews()
        clearLiveViewsOnResume = !foreground
        if (foreground) navigation.render()
    }

    private data class RecreationUi(
        val reconnect: Boolean,
        val searches: Map<ReviewRoute, SdkDirectoryReview.SearchUi>,
    )

    private companion object {
        const val RECORD_SELECTION = "drivingRecordSelection"
    }
}
