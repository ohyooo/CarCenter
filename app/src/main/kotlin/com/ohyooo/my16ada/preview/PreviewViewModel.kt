package com.ohyooo.my16ada.preview

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.preview.driving.GearDebug
import com.ohyooo.my16ada.preview.driving.PreviewGearEstimate
import com.ohyooo.my16ada.preview.driving.gearInputsChanged
import com.ohyooo.my16ada.preview.session.ConnectionUi
import com.ohyooo.my16ada.preview.session.ReadingUi
import com.ohyooo.my16ada.preview.session.SessionFrame
import com.ohyooo.my16ada.preview.ui.PreviewPageInputs
import com.ohyooo.my16ada.preview.update.UpdateUi
import com.ohyooo.my16ada.sdk.CatalogMeasurement
import com.ohyooo.my16ada.sdk.PermissionState

internal data class SettingsUi(
    val saving: Boolean = false,
    val bootEnabled: Boolean = false,
    val rootAllowed: Boolean = false,
    val estimatedGearEnabled: Boolean = true,
    val retention: BackgroundRetention? = null,
    val optedIn: Boolean = false,
    val permission: PermissionState? = null,
    val turnCameraLabel: Int = R.string.st_turn_camera_waiting,
    val turnCameraEnabled: Boolean = true,
    val cameraPower: Boolean = false,
)

internal data class ReadCheckUi(
    val report: PreviewReadChecks.Report?,
    val active: Boolean,
    val canStart: Boolean,
)

internal data class ReadCheckControls(
    val filter: PreviewReadChecks.Filter = PreviewReadChecks.Filter.NEW,
    val expanded: Pair<PreviewReadChecks.Lane, String>? = null,
)

internal data class StatisticsUi(
    val enabled: Boolean,
    val running: Boolean,
    val mounts: Int?,
    val interfaces: Int?,
    val outcomeLabel: Int?,
    val canStart: Boolean,
)

internal sealed interface PreviewAction {
    data class Navigate(val destination: NavigationIntent) : PreviewAction
    data object Back : PreviewAction
    data object OpenReviewCatalog : PreviewAction
    data class LocalDialogConfirmed(val route: ReviewRoute) : PreviewAction
    data object ToggleSamples : PreviewAction
    data object DisconnectConfirmed : PreviewAction
    data object ExitConfirmed : PreviewAction
    data class MeasurementConfirmed(val measurement: CatalogMeasurement?) : PreviewAction
    data object RootConfirmed : PreviewAction
    data class RetentionSelected(val value: BackgroundRetention) : PreviewAction
    data class BootChanged(val enabled: Boolean) : PreviewAction
    data class GearChanged(val enabled: Boolean) : PreviewAction
    data class CameraPowerChanged(val enabled: Boolean) : PreviewAction
    data class TurnCameraChanged(val enabled: Boolean) : PreviewAction
    data class LocationChanged(val enabled: Boolean) : PreviewAction
    data object StartupUpdateCheck : PreviewAction
    data class DownloadConfirmed(val ticket: Long) : PreviewAction
    data class OfferDismissed(val ticket: Long) : PreviewAction
    data object ReadCheckClick : PreviewAction
    data class ReadCheckFilterSelected(val filter: PreviewReadChecks.Filter) : PreviewAction
    data class ReadCheckRowClicked(val key: Pair<PreviewReadChecks.Lane, String>) : PreviewAction
    data object StatisticsClick : PreviewAction
    data class UpdateClick(val displayed: UpdateUi) : PreviewAction
    data object SessionClick : PreviewAction
    data object RootClick : PreviewAction
    data object ClearSession : PreviewAction
}

internal data class PreviewUiState(
    val page: ReviewRoute = DRIVING_OVERVIEW,
    val base: ReviewRoute = DRIVING_OVERVIEW,
    val sourceRoot: ReviewRoute = DRIVING_OVERVIEW,
    val session: SessionFrame = SessionFrame(),
    val gear: GearDebug? = null,
    val samplesVisible: Boolean = true,
    val settings: SettingsUi = SettingsUi(),
    val update: UpdateUi = UpdateUi.Idle,
    val statistics: StatisticsUi? = null,
    val camera: CameraOverviewUi? = null,
    val check: ReadCheckUi? = null,
    val checkControls: ReadCheckControls = ReadCheckControls(),
    val fmPublished: FmPublishedUi? = null,
    val pageRevision: Long = 0L,
) {
    val connection: ConnectionUi get() = session.connection
    val readings: ReadingUi get() = session.readings
    val reviewMode: Boolean get() = page != base
}


internal class PreviewViewModel(initialState: PreviewUiState = PreviewUiState()) :
    BaseViewModel<PreviewUiState>(initialState) {

    private val gearEstimate = PreviewGearEstimate()
    private var usingLiveGear = false

    fun reduce(action: PreviewAction): PreviewEffect? {
        val current = state.value
        when (action) {
            is PreviewAction.UpdateClick -> {
                if (action.displayed != current.update) return null
                val update = current.update
                return when {
                    update is UpdateUi.Ready -> PreviewEffect.Install(update.ticket)
                    update.pendingOffer != null -> PreviewEffect.Navigate(NavigationIntent.Open(CONFIRM_APP_UPDATE))
                    update.canCheck -> PreviewEffect.CheckUpdate
                    else -> null
                }
            }
            is PreviewAction.Navigate -> return PreviewEffect.Navigate(action.destination)
            PreviewAction.Back -> return PreviewEffect.Back
            PreviewAction.OpenReviewCatalog -> return PreviewEffect.ShowReviewCatalog
            is PreviewAction.LocalDialogConfirmed -> return PreviewEffect.ConfirmLocalDialog(action.route)
            PreviewAction.ToggleSamples -> setState(current.copy(samplesVisible = !current.samplesVisible))
            PreviewAction.DisconnectConfirmed -> return PreviewEffect.Disconnect
            PreviewAction.ExitConfirmed -> return PreviewEffect.Exit
            is PreviewAction.MeasurementConfirmed -> return PreviewEffect.Measure(action.measurement)
            PreviewAction.RootConfirmed -> return PreviewEffect.Root(true)
            is PreviewAction.RetentionSelected -> return PreviewEffect.Retention(action.value)
            is PreviewAction.BootChanged -> return PreviewEffect.Boot(action.enabled)
            is PreviewAction.GearChanged -> return PreviewEffect.Gear(action.enabled)
            is PreviewAction.CameraPowerChanged -> return PreviewEffect.CameraPower(action.enabled)
            is PreviewAction.TurnCameraChanged -> return PreviewEffect.TurnCamera(action.enabled)
            is PreviewAction.LocationChanged -> return PreviewEffect.Location(action.enabled && current.connection.active)
            PreviewAction.StartupUpdateCheck -> if (current.update.canCheck) return PreviewEffect.CheckUpdate
            is PreviewAction.DownloadConfirmed -> if (current.update.pendingOffer?.ticket == action.ticket) {
                return PreviewEffect.Download(action.ticket)
            }
            is PreviewAction.OfferDismissed -> if (current.update.pendingOffer?.ticket == action.ticket) {
                return PreviewEffect.SkipOffer(action.ticket)
            }
            PreviewAction.ReadCheckClick -> if (current.check?.canStart == true) return PreviewEffect.StartReadCheck
            is PreviewAction.ReadCheckFilterSelected -> if (current.checkControls.filter != action.filter) {
                setState(current.copy(checkControls = current.checkControls.copy(filter = action.filter)))
            }
            is PreviewAction.ReadCheckRowClicked -> if (current.page == READ_ONLY_CHECK) {
                val controls = current.checkControls
                setState(current.copy(checkControls = controls.copy(expanded = action.key.takeUnless { controls.expanded == it })))
            }
            PreviewAction.StatisticsClick -> if (current.statistics?.canStart == true && !current.statistics.running) {
                return PreviewEffect.RefreshStatistics(current.page)
            }
            PreviewAction.SessionClick -> return when {
                current.connection.connecting -> null
                current.connection.active -> PreviewEffect.Navigate(NavigationIntent.Open(DISCONNECT_VEHICLE))
                else -> PreviewEffect.Connect
            }
            PreviewAction.RootClick -> return when {
                current.settings.saving -> null
                current.settings.rootAllowed -> PreviewEffect.Root(false)
                else -> PreviewEffect.Navigate(NavigationIntent.Open(ENABLE_ROOT_PERMISSION))
            }
            PreviewAction.ClearSession -> setState(withoutPageDerivedState(current))
        }
        return null
    }

    private fun withoutPageDerivedState(current: PreviewUiState): PreviewUiState {
        gearEstimate.clear()
        usingLiveGear = false
        return current.copy(
            gear = null, statistics = null,
            camera = null, check = null, fmPublished = null,
            settings = current.settings.copy(optedIn = false, permission = null),
        )
    }


    fun presentSessionFrame(frame: SessionFrame) {
        setState(withoutPageDerivedState(state.value).copy(session = frame))
    }


    fun presentUpdate(value: UpdateUi) {
        val current = state.value
        if (current.update != value) setState(current.copy(update = value))
    }


    fun present(session: SessionFrame, input: PreviewPageInputs, now: Long, invalidate: Boolean) = with(input) {
        val current = state.value
        val liveGear = session.connection.active && foreground
        val gear = if (page.base == DRIVING_OVERVIEW || page.id == DRIVING_SIGNALS) {
            val reads = session.readings
            val prior = current.gear
            val sameEpoch = current.readings.epoch == reads.epoch
            if (!sameEpoch) gearEstimate.clear()
            if (prior != null && sameEpoch && prior.enabled == settings.estimatedGearEnabled && usingLiveGear == liveGear &&
                (prior.redrawAt == null || now < prior.redrawAt) &&
                (!liveGear || !gearInputsChanged(current.readings, reads))) prior
            else gearEstimate.update(if (liveGear) reads.rows else emptyMap(), settings.estimatedGearEnabled, now)
        } else {
            gearEstimate.clear()
            null
        }
        usingLiveGear = liveGear
        setState(current.copy(
            page = page.id,
            base = page.base,
            sourceRoot = sourceRoot,
            session = session,
            gear = gear,
            settings = settings,
            statistics = statistics,
            camera = camera,
            check = check,
            checkControls = if (check?.report?.let {
                    it.outcome == PreviewReadChecks.Outcome.RUNNING && it.runId != current.check?.report?.runId
                } == true) ReadCheckControls() else current.checkControls,
            fmPublished = if (page.id == FM_RADIO) {
                FmPublishedUi.update(current.readings, session.readings, current.fmPublished)
            } else null,
            pageRevision = if (invalidate) current.pageRevision + 1L else current.pageRevision,
        ))
    }

    companion object Factory : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass == PreviewViewModel::class.java) { "Unsupported ViewModel: ${modelClass.name}" }
            return checkNotNull(modelClass.cast(PreviewViewModel()))
        }
    }
}
