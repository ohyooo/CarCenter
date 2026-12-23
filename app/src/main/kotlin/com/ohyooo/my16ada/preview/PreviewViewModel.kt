package com.ohyooo.my16ada.preview

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.sdk.CatalogMeasurement
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.PermissionState
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.isReceiptOnly
import java.util.Collections

internal enum class ConnectionPhase { OFFLINE, CONNECTING, FAILED, WAITING, SYSTEM_ONLY, RECEIVING }

internal data class ConnectionUi(val phase: ConnectionPhase = ConnectionPhase.OFFLINE) {
    val active: Boolean get() = when (phase) {
        ConnectionPhase.WAITING, ConnectionPhase.SYSTEM_ONLY, ConnectionPhase.RECEIVING -> true
        else -> false
    }
}


internal class ReadingUi(
    val epoch: Long = 0L,
    val revision: Long = 0L,
    rows: Map<String, Reading> = emptyMap(),
    permissions: Map<String, PermissionState> = emptyMap(),
) {

    val rows: Map<String, Reading> = rows.immutableSnapshot()
    val permissions: Map<String, PermissionState> = permissions.immutableSnapshot()

    val activePhase: ConnectionPhase by lazy(LazyThreadSafetyMode.NONE) {
        var phase = ConnectionPhase.WAITING
        for (row in this.rows.values) {
            if (row.state != DataState.OK || row.value == null || row.isReceiptOnly()) continue
            if (row.id.startsWith("vehicle.") && row.id != "vehicle.firmware") return@lazy ConnectionPhase.RECEIVING
            if (row.id.startsWith("hu.") || row.id.startsWith("linux.")) phase = ConnectionPhase.SYSTEM_ONLY
        }
        phase
    }


    fun permission(name: String): PermissionState? = permissions[name]
}

private fun <K, V> Map<K, V>.immutableSnapshot(): Map<K, V> =
    if (isEmpty()) emptyMap() else Collections.unmodifiableMap(LinkedHashMap(this))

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

internal data class StatisticsUi(
    val enabled: Boolean,
    val running: Boolean,
    val mounts: Int?,
    val interfaces: Int?,
    val outcomeLabel: Int?,
    val canStart: Boolean,
)

internal sealed interface PreviewAction {
    data class Snapshot(
        val page: ReviewPage,
        val sourceRoot: ReviewRoute,
        val readings: ReadingUi,
        val active: Boolean,
        val foreground: Boolean,
        val now: Long,
        val settings: SettingsUi,
        val update: PreviewUpdate.State,
        val statistics: StatisticsUi?,
        val camera: CameraOverviewUi?,
        val check: ReadCheckUi?,
    ) : PreviewAction

    data class Open(val route: ReviewRoute) : PreviewAction
    data object Back : PreviewAction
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
    data class DownloadConfirmed(val offer: UpdateOffer) : PreviewAction
    data class OfferDismissed(val offer: UpdateOffer) : PreviewAction
    data object ReadCheckClick : PreviewAction
    data object StatisticsClick : PreviewAction
    data class UpdateChanged(val value: PreviewUpdate.State) : PreviewAction
    data class UpdateClick(val displayed: PreviewUpdate.State) : PreviewAction
    data object SessionClick : PreviewAction
    data object RootClick : PreviewAction
    data object BeginConnection : PreviewAction
    data class ConnectionFinished(val success: Boolean) : PreviewAction
    data object CancelConnection : PreviewAction
    data object ClearSession : PreviewAction
}

internal data class PreviewUiState(
    val page: ReviewRoute = DRIVING_OVERVIEW,
    val base: ReviewRoute = DRIVING_OVERVIEW,
    val sourceRoot: ReviewRoute = DRIVING_OVERVIEW,
    val connection: ConnectionUi = ConnectionUi(),
    val readings: ReadingUi = ReadingUi(),
    val gear: GearDebug? = null,
    val samplesVisible: Boolean = true,
    val settings: SettingsUi = SettingsUi(),
    val update: PreviewUpdate.State = PreviewUpdate.State.Idle,
    val statistics: StatisticsUi? = null,
    val camera: CameraOverviewUi? = null,
    val check: ReadCheckUi? = null,
) {
    val reviewMode: Boolean get() = page != base
}


internal class PreviewViewModel(initialState: PreviewUiState = PreviewUiState()) :
    BaseViewModel<PreviewUiState>(initialState) {

    private enum class Attempt { IDLE, STARTING, FAILED }

    private var attempt = Attempt.IDLE
    private val gearEstimate = PreviewGearEstimate()
    val connecting: Boolean get() = attempt == Attempt.STARTING

    fun reduce(action: PreviewAction): PreviewEffect? {
        val current = state.value
        when (action) {
            is PreviewAction.UpdateChanged -> setState(current.copy(update = action.value))
            is PreviewAction.UpdateClick -> {
                if (action.displayed != current.update) return null
                return when (val update = current.update) {
                    is PreviewUpdate.State.Ready -> PreviewEffect.Install
                    is PreviewUpdate.State.Installing, is PreviewUpdate.State.Downloading, PreviewUpdate.State.Checking -> null
                    else -> if (update.pendingOffer != null) PreviewEffect.Navigate(CONFIRM_APP_UPDATE)
                        else PreviewEffect.CheckUpdate
                }
            }
            is PreviewAction.Open -> return PreviewEffect.Navigate(action.route)
            PreviewAction.Back -> return PreviewEffect.Back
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
            PreviewAction.StartupUpdateCheck -> return PreviewEffect.CheckUpdate
            is PreviewAction.DownloadConfirmed -> if (current.update.pendingOffer === action.offer) {
                return PreviewEffect.Download(action.offer)
            }
            is PreviewAction.OfferDismissed -> return PreviewEffect.SkipOffer(action.offer)
            PreviewAction.ReadCheckClick -> if (current.check?.canStart == true) return PreviewEffect.StartReadCheck
            PreviewAction.StatisticsClick -> if (current.statistics?.canStart == true && !current.statistics.running) {
                return PreviewEffect.RefreshStatistics(current.page)
            }
            PreviewAction.SessionClick -> return if (current.connection.active) {
                PreviewEffect.Navigate(DISCONNECT_VEHICLE)
            } else PreviewEffect.Connect
            PreviewAction.RootClick -> return when {
                current.settings.saving -> null
                current.settings.rootAllowed -> PreviewEffect.Root(false)
                else -> PreviewEffect.Navigate(ENABLE_ROOT_PERMISSION)
            }
            PreviewAction.BeginConnection -> attempt = Attempt.STARTING
            is PreviewAction.ConnectionFinished -> attempt = if (action.success) Attempt.IDLE else Attempt.FAILED
            PreviewAction.CancelConnection -> if (connecting) attempt = Attempt.IDLE
            PreviewAction.ClearSession -> {
                attempt = Attempt.IDLE
                gearEstimate.clear()
                setState(current.copy(
                    connection = ConnectionUi(), readings = ReadingUi(), gear = null, statistics = null,
                    camera = null, check = null,
                    settings = current.settings.copy(optedIn = false, permission = null),
                ))
            }
            is PreviewAction.Snapshot -> setState(snapshot(action))
        }
        return null
    }

    private fun snapshot(input: PreviewAction.Snapshot): PreviewUiState = with(input) {
        val phase = when {
            connecting -> ConnectionPhase.CONNECTING
            active -> readings.activePhase
            attempt == Attempt.FAILED -> ConnectionPhase.FAILED
            else -> ConnectionPhase.OFFLINE
        }
        val gear = if (page.base == DRIVING_OVERVIEW || page.id == ReviewRoute.DRIVING_SIGNALS) {
            gearEstimate.update(readings.rows.takeIf { active && foreground }.orEmpty(), settings.estimatedGearEnabled, now)
        } else {
            gearEstimate.clear()
            null
        }
        state.value.copy(
            page = page.id,
            base = page.base,
            sourceRoot = sourceRoot,
            connection = ConnectionUi(phase),
            readings = readings,
            gear = gear,
            settings = settings,
            update = update,
            statistics = statistics,
            camera = camera,
            check = check,
        )
    }

    companion object Factory : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass == PreviewViewModel::class.java) { "Unsupported ViewModel: ${modelClass.name}" }
            return checkNotNull(modelClass.cast(PreviewViewModel()))
        }
    }
}
