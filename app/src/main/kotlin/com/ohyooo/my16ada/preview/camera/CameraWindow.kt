package com.ohyooo.my16ada.preview.camera

import android.app.Dialog
import android.graphics.Rect
import android.graphics.drawable.InsetDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.ScreenCameraPreviewBinding
import com.ohyooo.my16ada.preview.PreviewActivity
import com.ohyooo.my16ada.preview.title
import com.ohyooo.my16ada.preview.turnPreviewFocusDelayMs
import com.ohyooo.my16ada.sdk.CatalogCaller
import com.ohyooo.my16ada.sdk.InterfaceCatalog
import com.ohyooo.my16ada.sdk.My16Ada
import com.ohyooo.my16ada.sdk.Subscription
import kotlin.math.roundToInt

private typealias Camera = My16Ada.Camera
private typealias CameraState = My16Ada.PreviewState

@Suppress("DEPRECATION")
internal class CameraWindow(
    private val activity: PreviewActivity,
    private val catalog: InterfaceCatalog,
    private val camera: Camera,
    val automatic: Boolean,
    private val power: Boolean,
    private val onFocusLost: () -> Unit,
    private val onState: (CameraState) -> Unit,
    private val onClosed: (CameraWindow) -> Unit,
) : Dialog(activity, android.R.style.Theme_Holo_Dialog_NoActionBar) {
    private val ui = ScreenCameraPreviewBinding.inflate(activity.layoutInflater)
    private val surface = (ui.previewLiveSurface.inflate() as SurfaceView).apply {
        setSecure(true)
        visibility = View.INVISIBLE
    }
    private var owner: Subscription? = null
    private var closing = false
    private var closed = false
    private var shownAtUptime = 0L
    private var hadPreviewFocus = false

    private fun enableModes(enabled: Boolean) {
        ui.rearWide.isEnabled = enabled
        ui.rearNormal.isEnabled = enabled
        ui.rearTop.isEnabled = enabled
    }

    private fun switchView(view: My16Ada.RearView) {
        val active = owner ?: return
        if (closing || closed || !isShowing) return
        enableModes(false)
        catalog.requestRearView(CatalogCaller.MANUAL_CAMERA, active, view) { accepted ->
            if (closing || closed || owner !== active) return@requestRearView
            enableModes(true)
            if (!accepted) Toast.makeText(activity, R.string.camera_view_failed, Toast.LENGTH_SHORT).show()
        }
    }

    fun open(): Boolean {
        val showModes = !automatic && camera == Camera.REAR_WIDE
        if (showModes) {
            ui.rearModes.visibility = View.VISIBLE
            ui.rearWide.setOnClickListener { switchView(My16Ada.RearView.WIDE) }
            ui.rearNormal.setOnClickListener { switchView(My16Ada.RearView.NORMAL) }
            ui.rearTop.setOnClickListener { switchView(My16Ada.RearView.TOP_DOWN) }
        }
        setCanceledOnTouchOutside(false)
        ui.previewClose.setOnClickListener { dismiss() }
        ui.previewTitle.setText(if (automatic) R.string.camera_turn_preview else camera.title())
        setContentView(ui.root)
        status(R.string.camera_waiting_for_image)
        window?.apply {

            val inset = Rect()
            decorView.background?.getPadding(inset)
            setBackgroundDrawable(InsetDrawable(activity.resources.getDrawable(R.drawable.preview_dialog),
                inset.left, inset.top, inset.right, inset.bottom))
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)

            if (automatic) addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        }
        shownAtUptime = SystemClock.uptimeMillis()
        show()
        val screen = activity.resources.displayMetrics
        val density = screen.density
        window?.apply {
            setGravity(Gravity.CENTER)
            val width = if (showModes) 672 else 560
            setLayout(minOf((width * density).roundToInt(), screen.widthPixels * 4 / 5),
                minOf((320 * density).roundToInt(), screen.heightPixels * 3 / 4))
        }
        val handle = if (automatic) catalog.previewTurnCamera(CatalogCaller.TURN_CAMERA, surface, ::released, ::state)
            else catalog.previewCamera(CatalogCaller.MANUAL_CAMERA, camera, surface, power, ::released, ::state)
        if (closed) {
            handle?.cancel()
            return false
        }
        owner = handle
        if (handle != null) return true
        if (automatic) removeWindow() else status(R.string.camera_not_opened)
        return false
    }

    fun hasPreviewFocus(): Boolean = isShowing && window?.peekDecorView()?.hasWindowFocus() == true

    fun focusCheckDelayMs(): Long = turnPreviewFocusDelayMs(shownAtUptime, SystemClock.uptimeMillis(), hadPreviewFocus)

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!automatic || closing || closed) return
        if (hasFocus) hadPreviewFocus = true
        else if (hadPreviewFocus) onFocusLost()
    }

    override fun cancel() = dismiss()

    override fun dismiss() {
        if (closed || closing) return
        closing = true
        status(R.string.camera_closing)

        val handle = owner
        if (handle == null) removeWindow() else handle.cancel()
    }

    private fun released() {
        owner = null
        if (closing || automatic) removeWindow()
    }

    private fun state(state: CameraState) {
        if (closed) return
        if (!closing) {
            if (state == CameraState.PLAYING) {
                enableModes(true)
                ui.previewVideoStatus.setText(R.string.camera_image_visible)
                ui.previewReason.visibility = View.GONE
            } else status(state.message())
        }
        onState(state)
    }

    private fun status(label: Int) {
        enableModes(false)
        val message = ui.root.resources.getText(label)
        ui.previewVideoStatus.text = message
        ui.previewReason.text = message
        ui.previewReason.visibility = View.VISIBLE
    }

    private fun removeWindow() {
        if (closed) return
        closed = true
        super.dismiss()
        onClosed(this)
    }
}

private fun CameraState.message(): Int = when (this) {
    CameraState.PLAYING -> R.string.camera_image_visible
    CameraState.NO_INPUT -> R.string.camera_no_input
    CameraState.BLACK_FRAMES -> R.string.camera_dark_frames
    CameraState.NO_SIGNAL -> R.string.camera_no_signal
    CameraState.BUSY, CameraState.VIDEO_BUSY -> R.string.camera_vendor_priority
    CameraState.DENIED -> R.string.camera_denied
    CameraState.UNAVAILABLE -> R.string.camera_unavailable
    CameraState.DISCONNECTED -> R.string.camera_disconnected
    CameraState.RELEASE_FAILED -> R.string.camera_release_unconfirmed
}
