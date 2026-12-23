package com.ohyooo.my16ada.preview

import android.view.View
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.databinding.DialogConfirmationBinding

private data class ConfirmationCopy(
    val title: Int,
    val message: Int,
    val action: Int,
    val primaryDetail: Int? = null,
    val secondaryDetail: Int? = null,
    val destructive: Boolean = false,
)

internal fun bindConfirmationDialog(root: View, route: ReviewRoute) {
    val copy = when (route) {
        DISCONNECT_VEHICLE -> ConfirmationCopy(
            R.string.dialog_disconnect_vehicle_title, R.string.dialog_disconnect_vehicle_body, R.string.dlg_disconnect,
        )
        ENABLE_ROOT_PERMISSION -> ConfirmationCopy(
            R.string.dialog_enable_root_permission_title, R.string.dialog_enable_root_permission_body, R.string.dlg_allow,
        )
        MEASURE_BATTERY_VOLTAGE, MEASURE_BATTERY_TEMPERATURE -> ConfirmationCopy(
            if (route == MEASURE_BATTERY_VOLTAGE) R.string.dialog_measure_battery_title_voltage else R.string.dialog_measure_battery_title_temperature,
            R.string.dialog_measure_battery_body, R.string.dlg_measure,
        )
        CONFIRM_EXIT -> ConfirmationCopy(
            R.string.dialog_confirm_exit_title, R.string.dialog_confirm_exit_body, R.string.dlg_exit, destructive = true,
        )
        CONFIRM_APP_UPDATE -> ConfirmationCopy(
            R.string.dialog_confirm_app_update_title, R.string.dialog_confirm_app_update_body, R.string.dlg_download,
            R.string.dialog_confirm_app_update_version, R.string.dialog_confirm_app_update_size,
        )
        STEP_FM_UP, STEP_FM_DOWN -> ConfirmationCopy(
            if (route == STEP_FM_UP) R.string.dialog_step_fm_title_up else R.string.dialog_step_fm_title_down,
            R.string.dialog_step_fm_hint, R.string.dlg_tune, R.string.dialog_step_fm_frequency,
            if (route == STEP_FM_UP) R.string.dialog_step_fm_direction_up else R.string.dialog_step_fm_direction_down,
        )
        else -> error("No copy for confirmation route: ${route.name}")
    }
    with(DialogConfirmationBinding.bind(root)) {
        dialogTitle.setText(copy.title)
        dialogMessage.setText(copy.message)
        dialogConfirm.setText(copy.action)
        copy.primaryDetail?.let { dialogDetailPrimary.setText(it); dialogDetailPrimary.visibility = View.VISIBLE }
        copy.secondaryDetail?.let { dialogDetailSecondary.setText(it); dialogDetailSecondary.visibility = View.VISIBLE }
        if (copy.destructive) {
            dialogConfirm.setBackgroundResource(R.drawable.dlg_danger_action)
            @Suppress("DEPRECATION")
            val label = root.resources.getColorStateList(R.color.dlg_danger_label)
            dialogConfirm.setTextColor(label)
        }
    }
}
