package com.ohyooo.my16ada.preview

import android.app.Activity
import android.text.format.Formatter
import android.view.View
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.ScreenAppUpdateBinding
import com.ohyooo.my16ada.databinding.ScreenCameraLinkSettingsBinding
import com.ohyooo.my16ada.databinding.ScreenPermissionsAndLocationBinding
import com.ohyooo.my16ada.databinding.ScreenSettingsBinding
import com.ohyooo.my16ada.databinding.ScreenStartupAndBackgroundBinding
import com.ohyooo.my16ada.databinding.ScreenVehicleConnectionBinding
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.sdk.PermissionState

internal fun bindSettingsPreview(
    root: View,
    route: ReviewRoute,
    dispatch: (PreviewAction) -> Unit,
) {
    when (route) {
        SETTINGS -> with(root.settingsBinding(ScreenSettingsBinding::bind)) {
            stEstimatedGear.setOnClickListener { dispatch(PreviewAction.GearChanged(stEstimatedGear.isChecked)) }
        }
        STARTUP_AND_BACKGROUND -> with(root.settingsBinding(ScreenStartupAndBackgroundBinding::bind)) {
            stLaunchAtBoot.setOnClickListener { dispatch(PreviewAction.BootChanged(stLaunchAtBoot.isChecked)) }
        }
        PERMISSIONS_AND_LOCATION -> with(root.settingsBinding(ScreenPermissionsAndLocationBinding::bind)) {
            stSessionLocation.setOnClickListener { dispatch(PreviewAction.LocationChanged(stSessionLocation.isChecked)) }
        }
        CAMERA_LINK_SETTINGS -> with(root.settingsBinding(ScreenCameraLinkSettingsBinding::bind)) {
            stCameraPower.setOnClickListener { dispatch(PreviewAction.CameraPowerChanged(stCameraPower.isChecked)) }
            stTurnCameraEnabled.setOnClickListener { dispatch(PreviewAction.TurnCameraChanged(stTurnCameraEnabled.isChecked)) }
        }
        VEHICLE_CONNECTION_IN_PROGRESS -> with(root.settingsBinding(ScreenVehicleConnectionBinding::bind)) {
            stSessionPhaseValue.setText(R.string.st_connecting)
            stConnectionSpinner.visibility = View.VISIBLE
            stSessionDataKind.setText(R.string.st_session_pending_label)
            stSessionDetail.setText(R.string.st_session_pending)
            stSessionAction.setText(R.string.st_connecting_action)
            stSessionAction.isEnabled = false
        }
        APP_UPDATE_DOWNLOADING -> with(root.settingsBinding(ScreenAppUpdateBinding::bind)) {
            stUpdateAvailableCard.visibility = View.GONE
            stDownloadProgressCard.visibility = View.VISIBLE
            stUpdateAction.visibility = View.GONE
        }
        else -> Unit
    }
}

internal fun renderVehicleConnection(root: View, status: Int, detail: CharSequence, action: Int, connecting: Boolean) =
    with(root.settingsBinding(ScreenVehicleConnectionBinding::bind)) {
        stSessionPhaseValue.updateSettingText(status)
        stConnectionSpinner.visibility = if (connecting) View.VISIBLE else View.GONE
        stSessionDetail.updateSettingText(detail)
        stSessionAction.updateSettingText(action)
        stSessionAction.isEnabled = !connecting
    }

internal fun renderTurnCameraSetting(root: View, settings: SettingsUi) {
    val binding = root.settingsBinding(ScreenCameraLinkSettingsBinding::bind)
    binding.stCameraPower.isChecked = settings.cameraPower
    binding.stTurnCameraEnabled.isChecked = settings.turnCameraEnabled
    val status = if (settings.turnCameraEnabled) settings.turnCameraLabel else R.string.st_turn_camera_disabled
    val text = root.resources.getText(status)
    if (binding.stTurnCameraStatus.text != text) binding.stTurnCameraStatus.text = text
}

internal fun renderEstimatedGearSetting(root: View, settings: SettingsUi) =
    with(root.settingsBinding(ScreenSettingsBinding::bind).stEstimatedGear) {
        isChecked = settings.estimatedGearEnabled
        isEnabled = !settings.saving
    }

internal fun renderStartupSettings(root: View, settings: SettingsUi) =
    with(root.settingsBinding(ScreenStartupAndBackgroundBinding::bind)) {
        stLaunchAtBoot.isChecked = settings.bootEnabled
        stLaunchAtBoot.isEnabled = !settings.saving
        stRetention.isEnabled = !settings.saving
        stRetentionValue.updateSettingText(settings.retention?.label ?: R.string.st_retention_unset)
    }

internal fun renderPermissionSettings(root: View, settings: SettingsUi,
    sessionActive: Boolean, permissionLabel: Int) = with(root.settingsBinding(ScreenPermissionsAndLocationBinding::bind)) {
    stAllowRoot.isChecked = settings.rootAllowed
    stRootOption.isEnabled = !settings.saving
    stAllowRoot.isEnabled = !settings.saving
    stRootState.updateSettingText(if (settings.rootAllowed) R.string.st_root_enabled else R.string.st_root_disabled)
    stSessionLocation.isChecked = settings.optedIn
    stSessionLocation.isEnabled = sessionActive && settings.permission == PermissionState.GRANTED
    stPlatformPermission.updateSettingText(permissionLabel)
    stLocationScope.updateSettingText(if (settings.optedIn) R.string.st_location_scope_active else R.string.st_location_session_off)
}

internal fun renderAppUpdate(root: View, state: PreviewUpdate.State, dispatch: (PreviewAction) -> Unit) =
    with(root.settingsBinding(ScreenAppUpdateBinding::bind)) {
        val context = root.context
        if (root.getTag(R.id.settings_update_state) == state) return@with
        root.setTag(R.id.settings_update_state, state)
        val offer = when (state) {
            is PreviewUpdate.State.Offer -> state.offer
            is PreviewUpdate.State.Downloading -> state.offer
            is PreviewUpdate.State.Failed -> state.offer
            is PreviewUpdate.State.Ready -> state.offer
            is PreviewUpdate.State.Installing -> state.ready.offer
            else -> null
        }
        val size = when (state) {
            is PreviewUpdate.State.Ready -> state.size
            is PreviewUpdate.State.Installing -> state.ready.size
            else -> null
        }
        stUpdateCandidateRow.visibility = if (offer == null) View.GONE else View.VISIBLE
        stCandidate.text = offer?.let { context.getString(R.string.st_update_version, it.versionCode) }
            ?: context.getText(R.string.st_placeholder)
        stUpdatePackageSizeRow.visibility = if (size == null) View.GONE else View.VISIBLE
        stPackageSize.text = size?.let { Formatter.formatFileSize(context, it) }
            ?: context.getText(R.string.st_placeholder)
        stUpdateCheckProgress.visibility = if (state == PreviewUpdate.State.Checking) View.VISIBLE else View.GONE
        stUpdateAvailableCard.visibility = if (state is PreviewUpdate.State.Downloading) View.GONE else View.VISIBLE
        stDownloadProgressCard.visibility = if (state is PreviewUpdate.State.Downloading) View.VISIBLE else View.GONE
        stUpdateAction.visibility = View.VISIBLE
        stUpdateAction.isEnabled = true
        stUpdateAction.filterTouchesWhenObscured = true
        stUpdateAction.setOnClickListener { dispatch(PreviewAction.UpdateClick(state)) }
        stUpdateFailure.visibility = View.GONE
        when (state) {
            PreviewUpdate.State.Idle -> {
                stUpdateStage.setText(R.string.live_update_not_checked)
                stUpdateAction.setText(R.string.st_update_check)
            }
            PreviewUpdate.State.Checking -> {
                stUpdateStage.setText(R.string.st_update_checking)
                stUpdateAction.setText(R.string.st_update_checking)
                stUpdateAction.isEnabled = false
            }
            PreviewUpdate.State.Current -> {
                stUpdateStage.setText(R.string.st_update_current)
                stUpdateAction.setText(R.string.st_update_check)
            }
            is PreviewUpdate.State.Offer -> {
                stUpdateStage.setText(R.string.st_update_found)
                stUpdateAction.setText(R.string.st_download_update)
            }
            is PreviewUpdate.State.Downloading -> {
                stUpdateAction.visibility = View.GONE
                val total = state.total
                val percent = downloadPercent(state.received, total)
                stDownloadPercent.visibility = if (percent == null) View.GONE else View.VISIBLE
                if (percent != null) stDownloadPercent.text = context.getString(R.string.st_update_percent_value, percent)
                stProgress.isIndeterminate = percent == null
                if (percent != null) stProgress.progress = percent
                stDownloadBytesLabel.text = context.getString(R.string.st_update_received, Formatter.formatFileSize(context, state.received))
                stDownloadBytes.text = total?.let { context.getString(R.string.st_update_total, Formatter.formatFileSize(context, it)) }
                    ?: context.getText(R.string.st_update_total_unknown)
            }
            is PreviewUpdate.State.Failed -> {
                val retry = state.offer != null
                stUpdateStage.setText(if (retry) R.string.st_update_download_failed else R.string.st_update_check_failed)
                stUpdateFailure.visibility = View.VISIBLE
                stUpdateFailure.text = if (state.issue == UpdateIssue.RESPONSE && state.status != null)
                    context.getString(R.string.st_update_error_http, state.status) else context.getText(updateErrorLabel(state.issue))
                stUpdateAction.setText(if (retry) R.string.st_update_download_again else R.string.st_update_check_again)
            }
            is PreviewUpdate.State.Ready -> {
                stUpdateStage.setText(R.string.st_update_done)
                stUpdateAction.setText(if (state.installerFailed) R.string.st_update_installer_again else R.string.st_update_install)
                if (state.installerFailed) {
                    stUpdateFailure.visibility = View.VISIBLE
                    stUpdateFailure.setText(R.string.st_update_installer_failed)
                }
            }
            is PreviewUpdate.State.Installing -> {
                stUpdateStage.setText(R.string.st_update_installing)
                stUpdateAction.visibility = View.GONE
            }
            is PreviewUpdate.State.Returned -> {
                stUpdateStage.setText(when (state.result) {
                    Activity.RESULT_OK -> R.string.st_update_installed_result
                    Activity.RESULT_FIRST_USER -> R.string.st_update_failed_result
                    else -> R.string.st_update_unknown_result
                })
                stUpdateAction.setText(R.string.st_update_check)
            }
        }
    }

internal fun downloadPercent(received: Long, total: Long?): Int? =
    total?.takeIf { it > 0L }?.let { (received.coerceIn(0L, it).toDouble() / it * 100).toInt() }

private fun updateErrorLabel(issue: UpdateIssue): Int = when (issue) {
    UpdateIssue.NETWORK -> R.string.st_update_error_network
    UpdateIssue.TIMEOUT -> R.string.st_update_error_timeout
    UpdateIssue.RESPONSE -> R.string.st_update_error_response
    UpdateIssue.LINK -> R.string.st_update_error_link
    UpdateIssue.MISSING -> R.string.st_update_error_missing
    UpdateIssue.SIZE -> R.string.st_update_error_size
    UpdateIssue.INCOMPLETE -> R.string.st_update_error_incomplete
    UpdateIssue.STORAGE -> R.string.st_update_error_storage
    UpdateIssue.VERSION -> R.string.st_update_error_version
}
