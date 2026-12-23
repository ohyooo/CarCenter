package com.ohyooo.my16ada.preview

import android.view.View
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.sdk.My16Ada
import com.ohyooo.my16ada.sdk.PermissionState

internal val ConnectionPhase.statusLabel: Int get() = when (this) {
    ConnectionPhase.OFFLINE -> R.string.shell_offline
    ConnectionPhase.CONNECTING -> R.string.shell_connecting
    ConnectionPhase.FAILED -> R.string.live_start_failed
    ConnectionPhase.WAITING -> R.string.live_waiting
    ConnectionPhase.SYSTEM_ONLY -> R.string.live_system_only
    ConnectionPhase.RECEIVING -> R.string.live_receiving
}

internal class SettingsPageRenderer(
    private val dispatch: (PreviewAction) -> Unit,
    private val location: PreviewLocation,
    private val connections: ConnectionDetailsPage,
) {
    fun bind(root: View, route: ReviewRoute) {
        bindSettingsPreview(root, route, dispatch)
    }

    private fun renderConnection(root: View, state: PreviewUiState) {
        val context = root.context
        val phase = state.connection.phase
        val detail = when (phase) {
            ConnectionPhase.CONNECTING -> context.getText(R.string.st_session_pending)
            ConnectionPhase.FAILED -> context.getText(R.string.st_session_failure_detail)
            ConnectionPhase.OFFLINE -> context.getText(R.string.live_offline_detail)
            else -> {
                val permission = state.readings.permission(My16Ada.VEHICLE_RW)
                context.getString(R.string.live_oem_grant, context.getString(permissionText(permission)))
            }
        }
        val action = when (phase) {
            ConnectionPhase.CONNECTING -> R.string.st_connecting_action
            ConnectionPhase.FAILED -> R.string.st_session_retry
            ConnectionPhase.OFFLINE -> R.string.live_connect
            else -> R.string.st_disconnect
        }
        renderVehicleConnection(root, phase.statusLabel, detail, action, phase == ConnectionPhase.CONNECTING)
    }

    fun render(root: View, state: PreviewUiState) {
        when (state.page) {
            SENSORS_AND_PERIPHERALS -> {
                val samples: View = root.findViewById(R.id.st_sensor_samples)
                samples.visibility = if (state.samplesVisible) View.VISIBLE else View.GONE
                bindLiveSettings(root, state.page, state.readings.rows)
            }
            VEHICLE_CONNECTION -> renderConnection(root, state)
            CAMERA_LINK_SETTINGS -> renderTurnCameraSetting(root, state.settings)
            WIFI_DETAILS, BLUETOOTH_DETAILS -> connections.render(root)
            SETTINGS -> renderEstimatedGearSetting(root, state.settings)
            STARTUP_AND_BACKGROUND -> renderStartupSettings(root, state.settings)
            PERMISSIONS_AND_LOCATION -> renderPermissionSettings(root, state.settings,
                state.connection.active, permissionText(state.settings.permission))
            LOCATION_DETAILS -> location.render(root, state.connection.active)
            APP_UPDATE -> renderAppUpdate(root, state.update, dispatch)
            else -> bindLiveSettings(root, state.page, state.readings.rows)
        }
    }

    private fun permissionText(state: PermissionState?): Int = when (state) {
        PermissionState.GRANTED -> R.string.live_granted
        PermissionState.DENIED -> R.string.live_denied
        PermissionState.UNDECLARED -> R.string.live_undeclared
        null -> R.string.live_permission_unknown
    }
}
