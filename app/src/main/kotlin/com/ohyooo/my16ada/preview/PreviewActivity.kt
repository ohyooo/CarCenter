package com.ohyooo.my16ada.preview

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.Toast
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.ActivityPreviewBinding
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.sdk.CatalogCaller
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch


@Volatile internal var reviewFontScaleForDeviceTest: Float? = null
@Volatile internal var previewOfflineForDeviceTest: Boolean = false


public class PreviewActivity : BaseActivity() {
    private lateinit var ui: ActivityPreviewBinding
    private lateinit var navigation: PreviewNavigation
    private lateinit var viewModel: PreviewViewModel
    private val current: ReviewPage get() = navigation.current
    private val attachedPage: ReviewPage?
        get() = if (!destroyed && ::navigation.isInitialized && navigation.currentContent?.parent != null) current else null
    private val drivingRecords by lazy { DrivingRecordReview(this, ::navigate, ::onRecordsChanged) }
    private val live by lazy {
        PreviewLiveReadings(
            this, ::onLiveChanged,
            onStatsChanged = { if (attachedPage?.base == SYSTEM_STATISTICS) invalidatePage() },
            onRecordReadings = drivingRecords.capture::observe,
            onRecordSession = drivingRecords::session,
        )
    }
    private val camera by lazy { PreviewCamera(this, live, ::canShowTurnCamera, ::onCameraChanged) }
    private val audioReview by lazy { PreviewAudioReview(this, live, ::invalidatePage, ::navigate) }
    private val readChecks by lazy {
        PreviewReadChecks(applicationContext, live, { at, lines -> previewLogs.persistCheck(at, lines) }, ::invalidatePage)
    }
    private val readCheckSurface by lazy { PreviewReadCheckView(::dispatch) }
    private val sdkDirectory by lazy { SdkDirectoryReview(::navigate, ::invalidatePage, readChecks) }
    private val previewLogs by lazy { PreviewLogs.Session.get(applicationContext) }
    private val logReview by lazy { PreviewLogReview(previewLogs, ::navigate) }
    private var removeLogObserver: (() -> Unit)? = null
    private var clearLiveViewsOnResume = false
    private val settings by lazy { PreviewSettings(this, ::onSettingsSaved, ::expireBackgroundSession) }
    private val gearExpiry = Runnable { if (foreground) publishUi() }
    private val location by lazy { PreviewLocation(this, ::onLocationChanged) }

    private val connectionDetails = ConnectionDetailsPage(::invalidatePage)
    private val update by lazy { PreviewUpdate(this, ::onUpdateChanged) }
    private var turnCameraLabel = R.string.st_turn_camera_waiting
    private val pageRenderer by lazy {
        PreviewPageRenderer(
            navigate = ::navigate,
            wireTags = { root -> wireTags(root, ::dispatchTag) },
            settings = SettingsPageRenderer(
                ::dispatch, location, connectionDetails,
            ),
            developer = DeveloperPageRenderer(readCheckSurface, logReview, ::dispatch),
            directory = sdkDirectory,
            renderCamera = camera::renderOverview,
            renderAudio = audioReview::render,
            renderRecords = drivingRecords::render,
        )
    }
    private val dialogs by lazy {
        PreviewDialogs(
            activity = this, ui = ui, state = { viewModel.state.value }, send = ::dispatch, audioReview = audioReview,
            logReview = logReview, drivingRecords = drivingRecords, openFromCatalog = ::openFromCatalog,
            showUpdatePage = { if (current.id != APP_UPDATE) navigate(APP_UPDATE) },
            dispatch = { dispatchTag(it) },
        )
    }
    private var coldUpdateCheckPending = false
    private var coldOfferPending = false
    private var foreground = false
    private var destroyed = false
    private var startupConnectionPending = false
    private var backgroundInstaller = false
    private val startConnection = Runnable {
        if (!viewModel.connecting || !foreground || isFinishing || previewOfflineForDeviceTest) return@Runnable
        startupConnectionPending = false
        dispatch(PreviewAction.ConnectionFinished(live.start(settings.rootAllowed)))
        camera.synchronize()
        synchronizeVisibleSources()
        publishUi()
    }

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

    protected override fun onActivityCreate(savedInstanceState: Bundle?) {
        viewModel = ViewModelProvider(this, PreviewViewModel.Factory)[PreviewViewModel::class.java]
        coldUpdateCheckPending = !previewOfflineForDeviceTest && savedInstanceState == null &&
            intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)
        val bootLaunch = savedInstanceState == null && intent.component?.className == PREVIEW_BOOT_ENTRY &&
            PreviewSettings.launchAtBoot(this)

        startupConnectionPending = !previewOfflineForDeviceTest &&
            (coldUpdateCheckPending || bootLaunch || retainedPayload == true)
        ui = ActivityPreviewBinding.inflate(layoutInflater)

        ui.root.isSaveFromParentEnabled = false
        setContentView(ui.root)
        navigation = PreviewNavigation(this, ui,
            openModal = { showModal(it) },
            openCamera = ::openCameraFromMenu,
            pageSelected = ::onPageSelected,
            bindPage = pageRenderer::bind,
            onPageAttached = ::onPageAttached,
            updateContent = { invalidatePage() },
        )
        if (savedInstanceState?.getBoolean(INSTALLER_PENDING) == true)
            update.restoreUnconfirmed(savedInstanceState.getString(INSTALLER_FILE))
        removeLogObserver = previewLogs.listen {
            if (attachedPage?.id?.let(LOG_ROUTES::contains) == true) invalidatePage()
        }
        savedInstanceState?.getLong(RECORD_SELECTION)?.let(drivingRecords::restoreSelection)

        ui.back.setOnClickListener { dispatch(PreviewAction.Back) }
        ui.review.setOnClickListener { dialogs.showCatalog() }
        ui.session.setOnClickListener { navigate(VEHICLE_CONNECTION) }
        savedInstanceState?.let(sdkDirectory::restore)
        navigation.attach(savedInstanceState)
        if (savedInstanceState != null) {
            dialogs.restore(savedInstanceState)
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                pageDirty = true
                viewModel.state.collect { renderUi(it) }
            }
        }
    }

    protected override fun onSaveInstanceState(outState: Bundle): Unit {
        super.onSaveInstanceState(outState)
        navigation.save(outState, savePageState = !live.active)
        sdkDirectory.save(outState)
        dialogs.save(outState)
        outState.putBoolean(INSTALLER_PENDING, update.state is PreviewUpdate.State.Installing ||
            update.state == PreviewUpdate.State.Returned(null))
        outState.putString(INSTALLER_FILE, update.installerFileName)
        outState.putLong(RECORD_SELECTION, drivingRecords.saveSelection())
    }

    protected override fun onActivityStart() {

        if (settings.backgroundExpired()) dispatch(PreviewAction.ClearSession) else publishUi()
    }

    protected override fun onActivityResume() {

        if (settings.backgroundExpired()) {
            expireBackgroundSession()
            if (isFinishing) return
        }
        backgroundInstaller = false
        foreground = true
        settings.onForeground()
        location.refreshPermission()
        audioReview.resume()
        drivingRecords.foreground(true)
        if (clearLiveViewsOnResume) {
            clearLiveViewsOnResume = false
            render()
        }
        if (live.active) live.refreshPermissions()
        camera.resume()
        synchronizeVisibleSources()
        attachedPage?.let { drivingRecords.preparePage(it.id) }
        syncConnectionDetails()
        invalidatePage()
        continueStartupConnection()
        continueColdUpdate()
    }

    protected override fun onActivityPause() {
        foreground = false
        coldUpdateCheckPending = false
        coldOfferPending = false
        ui.root.removeCallbacks(startConnection)
        dispatch(PreviewAction.CancelConnection)
        readChecks.clear()
        location.clearRead()
        connectionDetails.clear()
        audioReview.pause()
        drivingRecords.foreground(false)
        camera.pause()
        refreshCameraSurface()
        invalidatePage()
    }

    public override fun onWindowFocusChanged(hasFocus: Boolean): Unit {
        super.onWindowFocusChanged(hasFocus)
        if (destroyed) return
        if (!hasFocus) {
            connectionDetails.clear()
            camera.loseFocus()
        } else {
            syncConnectionDetails()
            continueStartupConnection()
            continueColdUpdate()
        }
    }

    protected override fun onActivityStop() {
        if (!isChangingConfigurations && !isFinishing) {
            backgroundInstaller = update.state is PreviewUpdate.State.Installing
            settings.onBackground()
        }
    }

    protected override fun retainPayload(): Any? =
        (live.active || startupConnectionPending || viewModel.connecting).takeIf { it }

    protected override fun onActivityDestroy() {
        destroyed = true

        dispatch(PreviewAction.ClearSession)
        ui.root.removeCallbacks(gearExpiry)
        connectionDetails.clear()
        location.reset()
        settings.close()
        update.close()
        removeLogObserver?.invoke()
        removeLogObserver = null
        camera.pause()
        readChecks.clear()
        sdkDirectory.close()
        live.stop(CatalogCaller.STOP_ACTIVITY)
        previewLogs.seal()
        drivingRecords.close()
        dialogs.close()
    }

    @Deprecated("API 17 system installer handoff")
    protected override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Unit {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PreviewUpdate.REQUEST_INSTALLER) update.installerReturned(resultCode)
    }


    private fun endProductSession(caller: CatalogCaller?) {

        readChecks.clear()
        ui.root.removeCallbacks(gearExpiry)
        ui.root.removeCallbacks(startConnection)
        dispatch(PreviewAction.CancelConnection)
        location.reset()
        audioReview.disconnect()
        camera.sessionStopping()
        if (caller != null) live.stop(caller)

        dispatch(PreviewAction.ClearSession)
    }

    private fun expireBackgroundSession() {
        if (!backgroundInstaller) {
            exitProduct()
            return
        }

        settings.onForeground()
        startupConnectionPending = false
        endProductSession(CatalogCaller.STOP_ACTIVITY)
        clearLiveViews()
        clearLiveViewsOnResume = true
        previewLogs.seal()
    }

    private fun exitProduct() {
        if (isFinishing) return
        settings.onForeground()
        startupConnectionPending = false
        endProductSession(CatalogCaller.STOP_ACTIVITY)
        clearLiveViews()
        previewLogs.cancelUploads()
        previewLogs.seal()
        update.close()
        finish()
    }

    private fun onSettingsSaved(failed: Boolean) {
        if (failed) Toast.makeText(this, R.string.st_settings_save_failed, Toast.LENGTH_SHORT).show()
        if (!failed && !settings.saving) live.applyRoot(settings.rootAllowed)
        synchronizeVisibleSources()
        invalidatePage()
    }

    private fun onUpdateChanged() {
        dispatch(PreviewAction.UpdateChanged(update.state))
        continueColdUpdate()
    }

    private fun continueStartupConnection() {
        if (startupConnectionPending && hasWindowFocus()) requestConnection()
    }

    private fun requestConnection() {
        if (previewOfflineForDeviceTest || !foreground || isFinishing || live.active || viewModel.connecting) return
        dispatch(PreviewAction.BeginConnection)
        publishUi()
        ui.root.post(startConnection)
    }

    private fun continueColdUpdate() {
        if (previewOfflineForDeviceTest || !foreground || isFinishing || !hasWindowFocus()) return
        if (coldUpdateCheckPending) {
            coldUpdateCheckPending = false
            coldOfferPending = true
            dispatch(PreviewAction.StartupUpdateCheck)
            return
        }
        if (!coldOfferPending || update.state == PreviewUpdate.State.Checking) return
        if (update.pendingOffer == null) {
            coldOfferPending = false
            return
        }
        if (dialogs.isShowing) return
        coldOfferPending = false
        showModal(ReviewCatalog.byId.getValue(CONFIRM_APP_UPDATE), startupOffer = true)
    }

    private fun dispatchTag(tag: String, view: View? = null) {
        if (view?.id == R.id.st_session_action && current.id == VEHICLE_CONNECTION) {
            dispatch(PreviewAction.SessionClick)
            return
        }
        when (tag) {
            TOGGLE_SENSOR_SAMPLE_DETAILS -> {
                dispatch(PreviewAction.ToggleSamples)
                return
            }
            NAVIGATE_BACK -> { dispatch(PreviewAction.Back); return }
        }
        val destination = ReviewCatalog.routeNamed(tag) ?: return
        val route = when {
            destination == MEASURE_BATTERY_VOLTAGE && view?.id == R.id.drive_measure_temperature -> MEASURE_BATTERY_TEMPERATURE
            destination == STEP_FM_UP && view?.id == R.id.fm_down -> STEP_FM_DOWN
            destination == CONFIRM_LOG_UPLOAD && current.base == LOG_UPLOAD_RESULTS -> RETRY_LOG_UPLOAD
            else -> destination
        }
        if (route == ENABLE_ROOT_PERMISSION) dispatch(PreviewAction.RootClick) else navigate(route)
    }

    private fun dispatch(action: PreviewAction) {
        val effect = viewModel.reduce(action) ?: return
        effects.execute(effect)
    }

    private val effects by lazy {
        PreviewEffectExecutor(
            this, navigation, live, settings, location, update, readChecks,
            back = ::goBack,
            connect = ::requestConnection,
            disconnect = ::disconnectFromDialog,
            exit = ::exitProduct,
            cameraChanged = {
                camera.synchronize()
                refreshCameraSurface()
                invalidatePage()
            },
            invalidate = ::invalidatePage,
        )
    }

    private fun openCameraFromMenu() = camera.choose()

    private fun canShowTurnCamera(): Boolean =
        hasWindowFocus() && !isFinishing && !dialogs.isShowing &&
            currentFocus !is EditText

    private fun refreshCameraSurface() {
        when (attachedPage?.id) {
            CAMERA_OVERVIEW -> camera.refreshOverview()
            CAMERA_LINK_SETTINGS -> {
                camera.refreshOverview(includeConnections = false)
                turnCameraLabel = camera.turnStatusLabel
            }
            else -> Unit
        }
    }

    private fun onCameraChanged() {
        val route = attachedPage?.id
        if (route != CAMERA_OVERVIEW && route != CAMERA_LINK_SETTINGS) return
        refreshCameraSurface()
        invalidatePage()
    }

    private fun navigate(id: ReviewRoute) = dispatch(PreviewAction.Open(id))


    internal fun openReviewForDeviceTest(page: ReviewPage) {
        dialogs.close()
        openFromCatalog(page)
    }

    internal fun isLiveReadingActiveForDeviceTest(): Boolean = live.active

    internal fun activeReviewForDeviceTest(): ReviewRoute =
        if (dialogs.isShowing) requireNotNull(dialogs.modalRoute) else current.id

    internal fun surfaceForDeviceTest(): View? = dialogs.content ?: navigation.currentContent

    private fun openFromCatalog(page: ReviewPage) = navigation.openFromCatalog(page)

    private fun render() = navigation.render()

    private fun syncConnectionDetails() {
        val page = attachedPage ?: return
        val content = navigation.currentContent ?: return
        if (page.id == WIFI_DETAILS || page.id == BLUETOOTH_DETAILS) {
            connectionDetails.attach(content, page.id, foreground && hasWindowFocus() && !isFinishing)
        } else connectionDetails.clear()
    }

    private fun onPageSelected(page: ReviewPage) {
        if (page.id == PERMISSIONS_AND_LOCATION || page.id == LOCATION_DETAILS) location.refreshPermission()
        if (page.id != LOCATION_DETAILS) location.clearRead()
        if (page.id != WIFI_DETAILS && page.id != BLUETOOTH_DETAILS) connectionDetails.clear()
        readChecks.leave(page.id)
        audioReview.selectRoute(page.id)
    }

    private fun onPageAttached(page: ReviewPage) {
        val content = navigation.currentContent ?: return
        sdkDirectory.attach(content, page.id)
        logReview.show(content, page.id)
        drivingRecords.preparePage(page.id)
        synchronizeVisibleSources()
        syncConnectionDetails()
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
        synchronizeVisibleSources()
        drivingRecords.preparePage(page.id)
        publishUi()
    }

    private fun onRecordsChanged() {
        val page = attachedPage ?: return
        if (ReviewCatalog.byId.getValue(page.base).group != ReviewGroup.RECORD) return
        drivingRecords.preparePage(page.id)
        invalidatePage()
    }

    private fun onLocationChanged() {
        val route = attachedPage?.id
        if (route != LOCATION_DETAILS && route != PERMISSIONS_AND_LOCATION) return
        synchronizeLocation()
        invalidatePage()
    }


    private fun synchronizeVisibleSources() {
        audioReview.updateSurface()
        synchronizeLocation()
        refreshCameraSurface()
    }

    private fun synchronizeLocation() {
        if (!live.active && location.optedIn) location.reset()
        if (attachedPage?.id == LOCATION_DETAILS) {
            location.updateVisibility(live.diagnosticCatalog.takeIf { foreground })
        }
    }

    private var pageDirty = true

    private fun invalidatePage() {
        pageDirty = true
        publishUi()
    }

    private fun publishUi() {
        val page = attachedPage ?: return
        val now = SystemClock.elapsedRealtime()
        ui.root.removeCallbacks(gearExpiry)
        val previous = viewModel.state.value
        dispatch(PreviewAction.Snapshot(
            page = page,
            sourceRoot = navigation.sourceRoot,
            readings = live.uiSnapshot(),
            active = live.active,
            foreground = foreground,
            now = now,
            settings = SettingsUi(
                saving = settings.saving,
                bootEnabled = settings.bootEnabled,
                rootAllowed = settings.rootAllowed,
                estimatedGearEnabled = settings.estimatedGearEnabled,
                retention = settings.retention,
                optedIn = location.optedIn,
                permission = location.permission,
                turnCameraLabel = turnCameraLabel,
                turnCameraEnabled = page.id != CAMERA_LINK_SETTINGS || TurnCameraPreference.isEnabled(this),
                cameraPower = page.id == CAMERA_LINK_SETTINGS && TurnCameraPreference.powerEnabled(this),
            ),
            update = update.state,
            camera = if (page.id == CAMERA_OVERVIEW) camera.overviewUi else null,
            check = if (page.id == READ_ONLY_CHECK) {
                ReadCheckUi(readChecks.batch, live.diagnosticCatalog != null, readChecks.canStart)
            } else null,
            statistics = if (page.base == SYSTEM_STATISTICS) with(live.rootStats) {
                StatisticsUi(live.rootEnabled, running, mounts, interfaces, readChecks.statistics?.outcome?.label, readChecks.canStart)
            } else null,
        ))
        val next = viewModel.state.value

        if (pageDirty && previous === next && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            renderUi(next)
        }
        val expiry = next.gear?.redrawAt
        if (foreground && expiry != null) ui.root.postDelayed(gearExpiry, (expiry - now).coerceAtLeast(1L))
    }


    private fun renderUi(state: PreviewUiState) {
        val page = attachedPage ?: return
        if (state.page != page.id || state.sourceRoot != navigation.sourceRoot) return
        if (page.base != CAMERA_PREVIEW &&
            (state.connection.active || !state.reviewMode || page.id == SYSTEM_STATISTICS_ROOT_DISABLED)
        ) navigation.updateSessionStatus(state.connection.phase.statusLabel)
        val scoped = when (page.id) {
            WIFI_DETAILS, BLUETOOTH_DETAILS, LOG_OVERVIEW, LOG_FILES, LOG_UPLOAD_RESULTS,
            SETTINGS, STARTUP_AND_BACKGROUND -> true
            else -> false
        }
        if (pageDirty || !scoped) {
            pageDirty = false
            navigation.currentBinding?.render?.invoke(state)
        }
        dialogs.render(state)
    }

    private fun clearLiveViews() {
        connectionDetails.clear()
        readChecks.clear()
        sdkDirectory.hide()
        navigation.clearCachedViews()
    }

    @Deprecated("API 17 back navigation")
    public override fun onBackPressed(): Unit = dispatch(PreviewAction.Back)

    private fun goBack() {
        if (dialogs.dismissShowing()) return
        if (camera.dismissPreview()) return
        if (logReview.back()) return
        navigation.back()
    }

    private fun showModal(page: ReviewPage, startupOffer: Boolean = false) =
        dialogs.showModal(page, startupOffer)

    private fun disconnectFromDialog() {
        startupConnectionPending = false
        endProductSession(CatalogCaller.DISCONNECT)
        resetSessionViews()
    }

    private fun resetSessionViews() {
        clearLiveViews()
        clearLiveViewsOnResume = !foreground
        if (foreground) render()
    }

    private fun wireTags(root: View, click: (String, View) -> Unit) {
        visit(root) { view -> (view.tag as? String)?.let { tag -> view.setOnClickListener { click(tag, view) } } }
    }

    private fun visit(view: View, action: (View) -> Unit) {
        action(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) visit(view.getChildAt(i), action)
    }

    private companion object {
        val LOG_ROUTES = setOf(LOG_OVERVIEW, LOG_FILES, LOG_UPLOAD_RESULTS)
        const val TOGGLE_SENSOR_SAMPLE_DETAILS = "toggle_sensor_sample_details"
        const val NAVIGATE_BACK = "back"
        const val RECORD_SELECTION = "drivingRecordSelection"
        const val INSTALLER_PENDING = "installerPending"
        const val INSTALLER_FILE = "installerStagedFile"
    }
}
