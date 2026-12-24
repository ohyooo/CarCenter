package com.ohyooo.my16ada.preview.ui

import android.app.Activity
import android.app.Dialog
import android.util.TypedValue
import android.view.View
import android.view.Window
import android.widget.RadioButton
import android.widget.TextView
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.DialogPreviewAlertBinding

internal fun previewMessageDialog(
    activity: Activity,
    message: CharSequence,
    title: Int? = null,
    positive: Int = android.R.string.ok,
    negative: Int? = null,
    onConfirm: () -> Unit = {},
    onSecondary: (() -> Unit)? = null,
    onCancel: (() -> Unit)? = null,
): Dialog {
    val (dialog, ui) = previewAlert(activity, title, positive, negative)
    ui.alertMessage.text = message
    ui.alertMessage.visibility = View.VISIBLE
    ui.alertPositive.setOnClickListener { onConfirm(); dialog.dismiss() }
    ui.alertNegative.setOnClickListener { (onSecondary ?: onCancel)?.invoke(); dialog.dismiss() }
    if (onCancel != null) dialog.setOnCancelListener { onCancel() }
    return dialog
}

internal fun previewChoiceDialog(
    activity: Activity,
    title: Int,
    options: List<CharSequence>,
    selected: Int? = null,
    onChoice: (Int) -> Unit,
): Dialog {
    val positive = android.R.string.ok.takeIf { selected != null }
    val (dialog, ui) = previewAlert(activity, title, positive, android.R.string.cancel)
    ui.alertOptions.visibility = View.VISIBLE
    val inflater = activity.layoutInflater
    if (selected == null) {
        options.forEachIndexed { index, label ->
            val row = inflater.inflate(R.layout.preview_index_row, ui.alertOptions, false) as TextView
            row.text = label
            row.isFocusable = true
            row.isSoundEffectsEnabled = false
            row.setBackgroundResource(R.drawable.dlg_radio_row)
            row.setOnClickListener { onChoice(index); dialog.dismiss() }
            ui.alertOptions.addView(row)
        }
    } else {
        var choice: Int = selected
        options.forEachIndexed { index, label ->
            val row = inflater.inflate(R.layout.preview_alert_radio, ui.alertOptions, false) as RadioButton
            row.id = View.generateViewId()
            row.text = label
            row.setOnClickListener { choice = index }
            ui.alertOptions.addView(row)
            if (index == selected) ui.alertOptions.check(row.id)
        }
        ui.alertPositive.setOnClickListener { onChoice(choice); dialog.dismiss() }
    }
    ui.alertNegative.setOnClickListener { dialog.dismiss() }
    return dialog
}


private fun previewAlert(
    activity: Activity,
    title: Int?,
    positive: Int?,
    negative: Int?,
): Pair<Dialog, DialogPreviewAlertBinding> {
    val theme = TypedValue()
    activity.theme.resolveAttribute(android.R.attr.alertDialogTheme, theme, true)
    val ui = DialogPreviewAlertBinding.inflate(activity.layoutInflater)
    val dialog = Dialog(activity, theme.resourceId).apply {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setContentView(ui.root)
        setCanceledOnTouchOutside(true)
        window?.setBackgroundDrawableResource(android.R.color.transparent)
    }
    if (title != null) {
        ui.alertTitle.setText(title)
        ui.alertTitle.visibility = View.VISIBLE
    }
    if (positive != null) {
        ui.alertPositive.setText(positive)
        ui.alertPositive.visibility = View.VISIBLE
    }
    if (negative != null) {
        ui.alertNegative.setText(negative)
        ui.alertNegative.visibility = View.VISIBLE
    }
    return dialog to ui
}
