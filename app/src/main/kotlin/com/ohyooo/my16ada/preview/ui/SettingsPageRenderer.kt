package com.ohyooo.my16ada.preview.ui

import android.view.View
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.preview.PreviewAction
import com.ohyooo.my16ada.preview.PreviewUiState
import com.ohyooo.my16ada.preview.PreviewViewModel
import com.ohyooo.my16ada.preview.ReviewRoute
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.preview.SystemReadingIndex
import com.ohyooo.my16ada.preview.bindAppUpdate
import com.ohyooo.my16ada.preview.bindLiveSettings
import com.ohyooo.my16ada.preview.bindSettingsPreview
import com.ohyooo.my16ada.preview.renderEstimatedGearSetting
import com.ohyooo.my16ada.preview.renderPermissionSettings
import com.ohyooo.my16ada.preview.renderStartupSettings
import com.ohyooo.my16ada.preview.renderTurnCameraSetting
import com.ohyooo.my16ada.preview.renderVehicleConnection
import com.ohyooo.my16ada.preview.session.ConnectionPhase
import com.ohyooo.my16ada.sdk.My16Ada
import com.ohyooo.my16ada.sdk.PermissionState

internal val ConnectionPhase.statusLabel: Int get() = when (this) {
    ConnectionPhase.OFFLINE -> R.string.shell_offline
    ConnectionPhase.CONNECTING -> R.string.shell_connecting
    ConnectionPhase.FAILED -> R.string.live_session_failed
    ConnectionPhase.LOCATION_ACCESS_LOST -> R.string.live_session_location_denied
    ConnectionPhase.WAITING -> R.string.live_waiting
    ConnectionPhase.SYSTEM_ONLY -> R.string.live_system_only
    ConnectionPhase.RECEIVING -> R.string.live_receiving
}

internal class SettingsPageRenderer(
    private val dispatch: (PreviewAction) -> Unit,
    private val location: PreviewLocation,
) {

    fun bind(root: View, route: ReviewRoute, thermal: SystemReadingIndex.Thermal?): (PreviewUiState) -> Unit {
        bindSettingsPreview(root, route, dispatch)
        if (route == APP_UPDATE) {
            val draw = bindAppUpdate(root, dispatch)
            return { state -> draw(state.update) }
        }
        return { state -> render(root, state, thermal?.zone) }
    }

    fun presentation(route: ReviewRoute, state: PreviewUiState): Any? = with(state.settings) {
        when (route) {
            VEHICLE_CONNECTION -> state.connection to state.readings.permission(My16Ada.VEHICLE_RW)
            SETTINGS -> estimatedGearEnabled to saving
            STARTUP_AND_BACKGROUND -> Triple(bootEnabled, retention, saving)
            CAMERA_LINK_SETTINGS -> Triple(cameraPower, turnCameraEnabled, turnCameraLabel)
            PERMISSIONS_AND_LOCATION -> PermissionUi(rootAllowed, saving, optedIn, permission)
            SENSORS_AND_PERIPHERALS -> state.samplesVisible
            APP_UPDATE -> state.update
            else -> null
        }
    }

    private data class PermissionUi(
        val rootAllowed: Boolean,
        val saving: Boolean,
        val optedIn: Boolean,
        val permission: PermissionState?,
    )

    private fun renderConnection(root: View, state: PreviewUiState) {
        val context = root.context
        val phase = state.connection.phase
        val detail = when (phase) {
            ConnectionPhase.CONNECTING -> context.getText(R.string.st_session_pending)
            ConnectionPhase.FAILED -> context.getText(R.string.st_session_failure_detail)
            ConnectionPhase.LOCATION_ACCESS_LOST -> context.getText(R.string.st_session_location_denied_detail)
            ConnectionPhase.OFFLINE -> context.getText(R.string.live_offline_detail)
            else -> {
                val permission = state.readings.permission(My16Ada.VEHICLE_RW)
                context.getString(R.string.live_oem_grant, context.getString(permissionText(permission)))
            }
        }
        val action = when (phase) {
            ConnectionPhase.CONNECTING -> R.string.st_connecting_action
            ConnectionPhase.FAILED, ConnectionPhase.LOCATION_ACCESS_LOST -> R.string.st_session_retry
            ConnectionPhase.OFFLINE -> R.string.live_connect
            else -> R.string.st_disconnect
        }
        renderVehicleConnection(root, phase.statusLabel, detail, action, phase == ConnectionPhase.CONNECTING)
    }

    private fun render(root: View, state: PreviewUiState, firstThermalZone: String?) {
        when (state.page) {
            SENSORS_AND_PERIPHERALS -> {
                val samples: View = root.findViewById(R.id.st_sensor_samples)
                root.findViewById<android.widget.TextView>(R.id.st_sample_toggle).setText(
                    if (state.samplesVisible) R.string.st_collapse_sample else R.string.st_expand_sample)
                samples.visibility = if (state.samplesVisible) View.VISIBLE else View.GONE
                bindLiveSettings(root, state.page, state.readings.rows, firstThermalZone)
            }
            VEHICLE_CONNECTION -> renderConnection(root, state)
            CAMERA_LINK_SETTINGS -> renderTurnCameraSetting(root, state.settings)
            WIFI_DETAILS, BLUETOOTH_DETAILS -> Unit
            SETTINGS -> renderEstimatedGearSetting(root, state.settings)
            STARTUP_AND_BACKGROUND -> renderStartupSettings(root, state.settings)
            PERMISSIONS_AND_LOCATION -> renderPermissionSettings(root, state.settings,
                state.connection.active, permissionText(state.settings.permission))
            LOCATION_DETAILS -> location.render(root, state.connection.active)
            else -> bindLiveSettings(root, state.page, state.readings.rows, firstThermalZone)
        }
    }

    private fun permissionText(state: PermissionState?): Int = when (state) {
        PermissionState.GRANTED -> R.string.live_granted
        PermissionState.DENIED -> R.string.live_denied
        PermissionState.UNDECLARED -> R.string.live_undeclared
        null -> R.string.live_permission_unknown
    }
}
