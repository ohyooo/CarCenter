package com.ohyooo.my16ada.preview

import android.Manifest
import android.app.Dialog
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.Toast
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.ScreenCameraOverviewBinding
import com.ohyooo.my16ada.preview.camera.CameraWindow
import com.ohyooo.my16ada.preview.session.SessionRepository
import com.ohyooo.my16ada.preview.ui.previewChoiceDialog
import com.ohyooo.my16ada.preview.ui.previewMessageDialog
import com.ohyooo.my16ada.sdk.CatalogCaller
import com.ohyooo.my16ada.sdk.FirmwareCompatibility
import com.ohyooo.my16ada.sdk.InterfaceCatalog
import com.ohyooo.my16ada.sdk.My16Ada
import com.ohyooo.my16ada.sdk.PermissionState
import com.ohyooo.my16ada.sdk.Subscription

private typealias Camera = My16Ada.Camera
private typealias CameraConnection = My16Ada.CameraConnection
private typealias CameraState = My16Ada.PreviewState
private typealias TurnSignal = My16Ada.TurnSignal

internal data class CameraOverviewUi(val blocked: Int?, val connections: Map<Camera, CameraConnection>)


internal class PreviewCamera(
    private val activity: PreviewActivity,
    private val live: SessionRepository,
    private val canShowAutomatically: () -> Boolean,
    private val statusChanged: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var resumed = false
    private var enabled = TurnCameraPreference.isEnabled(activity)
    val turnEnabled get() = enabled
    var powerEnabled = TurnCameraPreference.powerEnabled(activity)
        private set
    private var watchedCatalog: InterfaceCatalog? = null
    private var turnObservation: Subscription? = null
    private var direction: TurnSignal? = null
    private var turnAttempt: Any? = null
    private var attempted = false
    private var turnState = R.string.st_turn_camera_waiting
    private val endPulse = Runnable { endTurn() }
    private var chooser: Dialog? = null
    private var manualAttempt: Any? = null
    private val manualTimeout = Runnable {
        if (manualAttempt != null) {
            manualAttempt = null
            if (resumed) notice(R.string.camera_preflight_failed)
        }
    }
    private var preview: CameraWindow? = null
    private var releaseUnconfirmed = false
    private var deniedBySdk = false
    private val settleAutomaticFocus = Runnable {
        val window = preview?.takeIf { it.automatic } ?: return@Runnable
        if (turnPreviewLostFocus(resumed && !activity.isFinishing, activity.hasWindowFocus(), window.hasPreviewFocus())) {
            attempted = true
            window.dismiss()
        }
    }

    private var overviewBlock: CameraBlock? = CameraBlock.SESSION
    var overviewUi = CameraOverviewUi(CameraBlock.SESSION.manualLabel, emptyMap())
        private set
    val turnStatusLabel: Int get() =
        if (!enabled) R.string.st_turn_camera_disabled else overviewBlock?.turnLabel ?: turnState

    @IgnorableReturnValue
    fun refreshOverview(includeConnections: Boolean = true): Boolean {
        val oldTurnLabel = turnStatusLabel
        val blocked = blockReason()
        overviewBlock = blocked
        val connections = if (includeConnections && blocked == null) live.cameraConnections() else emptyMap()
        val changed = overviewUi.blocked != blocked?.manualLabel || overviewUi.connections != connections
        if (changed) overviewUi = CameraOverviewUi(blocked?.manualLabel, connections.toMap())
        return changed || oldTurnLabel != turnStatusLabel
    }

    fun resume() {
        resumed = true
        synchronize()
    }

    fun pause() {
        resumed = false
        closeAll()
    }

    fun synchronize() {
        enabled = TurnCameraPreference.isEnabled(activity)
        powerEnabled = TurnCameraPreference.powerEnabled(activity)

        val catalog = live.cameraCatalog?.takeIf {
            enabled && resumed && !activity.isFinishing && FirmwareCompatibility.vendorSupported &&
                live.permission(My16Ada.VEHICLE_RW) == PermissionState.GRANTED
        }
        if (catalog !== watchedCatalog || (catalog != null && turnObservation == null)) {
            stopObserving()
            watchedCatalog = catalog
            turnObservation = catalog?.observeTurnSignal(CatalogCaller.TURN_CAMERA) { signal ->
                if (watchedCatalog === catalog && live.cameraCatalog === catalog && enabled && resumed) onTurn(signal)
            }
        }
        if (blockReason() != null) {
            turnAttempt = null
            if (preview?.automatic == true) endTurn()
        }
        statusChanged()
    }

    fun sessionStopping() {
        closeAll()
        releaseUnconfirmed = false
        deniedBySdk = false
    }

    private fun closeAll() {
        stopObserving()
        main.removeCallbacks(manualTimeout)
        manualAttempt = null
        chooser?.dismiss()
        preview?.dismiss()
    }

    fun loseFocus() {
        turnAttempt = null
        main.removeCallbacks(settleAutomaticFocus)
        val window = preview?.takeIf { it.automatic } ?: return

        main.postDelayed(settleAutomaticFocus, window.focusCheckDelayMs())
    }

    fun dismissPreview(): Boolean {
        val shown = preview ?: return false
        shown.dismiss()
        return true
    }

    private fun stopObserving() {
        watchedCatalog = null
        turnObservation?.cancel()
        turnObservation = null
        endTurn()
    }

    private fun endTurn() {
        main.removeCallbacks(endPulse)
        main.removeCallbacks(settleAutomaticFocus)
        direction = null
        turnAttempt = null
        attempted = false
        if (preview?.automatic == true) preview?.dismiss()
        updateTurnState(R.string.st_turn_camera_waiting)
    }

    private fun onTurn(signal: TurnSignal?) {
        when (signal) {
            TurnSignal.BOTH, null -> endTurn()
            TurnSignal.OFF -> Unit
            TurnSignal.LEFT, TurnSignal.RIGHT -> {
                if (direction != signal) {
                    direction = signal
                    turnAttempt = null
                    attempted = false
                }
                main.removeCallbacks(endPulse)
                main.postDelayed(endPulse, My16Ada.TURN_HOLD_MS)
                val catalog = watchedCatalog ?: return

                if (attempted || turnAttempt != null) return
                if (!canStartAutomatically()) {
                    if (blockReason() == null && preview?.automatic != true)
                        updateTurnState(R.string.st_turn_camera_window_paused)
                    return
                }
                val token = Any()
                val started = SystemClock.elapsedRealtime()
                turnAttempt = token
                updateTurnState(R.string.st_turn_camera_checking)
                catalog.checkTurnPreview(CatalogCaller.TURN_CAMERA) checked@{ allowed ->
                    if (turnAttempt !== token) return@checked
                    turnAttempt = null
                    if (live.cameraCatalog !== catalog || !canStartAutomatically()) return@checked
                    if (SystemClock.elapsedRealtime() - started > MAX_AUTO_PREFLIGHT_MS) {
                        updateTurnState(R.string.st_turn_camera_preflight_expired)
                        return@checked
                    }
                    attempted = true
                    if (!allowed) updateTurnState(R.string.st_turn_camera_preflight_failed)
                    else openCamera(catalog, Camera.REAR_WIDE, automatic = true)
                }
            }
        }
    }

    private fun canStartAutomatically(): Boolean =
        enabled && blockReason() == null && preview == null && chooser == null &&
            manualAttempt == null && canShowAutomatically()

    private fun blockReason(): CameraBlock? {
        if (!resumed || activity.isFinishing || !live.active) return CameraBlock.SESSION
        if (!FirmwareCompatibility.vendorSupported) return CameraBlock.UNSUPPORTED
        if (deniedBySdk ||
            activity.checkCallingOrSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED ||
            live.permission(My16Ada.VEHICLE_RW) == PermissionState.DENIED)
            return CameraBlock.DENIED
        if (live.permission(My16Ada.VEHICLE_RW) != PermissionState.GRANTED)
            return CameraBlock.UNKNOWN
        return if (releaseUnconfirmed) CameraBlock.RELEASE else null
    }

    fun renderOverview(root: View, state: CameraOverviewUi) {
        val overview = root.getTag(R.id.camera_overview_binding) as? Overview
            ?: Overview(ScreenCameraOverviewBinding.bind(root), ::confirm).also {
                root.setTag(R.id.camera_overview_binding, it)
            }
        overview.render(state.blocked, state.connections)
    }

    fun choose() {
        val blocked = blockReason()
        if (blocked != null) return notice(blocked.manualLabel)
        if (preview != null || manualAttempt != null) return
        val options = CAMERA_ORDER.filter { live.cameraConnections()[it] == CameraConnection.CONNECTED }
        if (options.isEmpty()) return notice(R.string.camera_no_confirmed_source)
        if (options.size == 1) return confirm(options.single())
        showChoice(previewChoiceDialog(activity, R.string.camera_parked_preview,
            options.map { activity.getText(it.title()) }) { index -> confirm(options[index]) })
    }

    private fun confirm(camera: Camera) {
        val blocked = blockReason()
        if (blocked != null) return notice(blocked.manualLabel)
        if (preview != null || manualAttempt != null) return
        if (live.cameraConnections()[camera] != CameraConnection.CONNECTED) {
            notice(R.string.camera_no_confirmed_source)
            return
        }
        val power = (camera == Camera.REAR_WIDE || camera == Camera.FRONT) &&
            TurnCameraPreference.powerEnabled(activity)
        val message = buildString {
            append(activity.getText(R.string.camera_confirm_parked))
            if (power) append("\n").append(activity.getText(R.string.camera_power_warning))
            if (camera == Camera.REAR_WIDE) append("\n").append(activity.getText(R.string.camera_view_warning))
        }
        val action = if (power) R.string.camera_power_action else R.string.camera_confirm_action
        showChoice(previewMessageDialog(activity, message, title = camera.title(), positive = action,
            negative = android.R.string.cancel, onConfirm = { requestManual(camera, power) }))
    }

    private fun requestManual(camera: Camera, power: Boolean) {
        val catalog = live.cameraCatalog ?: return
        if (blockReason() != null || preview != null || manualAttempt != null) return
        val token = Any()
        manualAttempt = token
        main.postDelayed(manualTimeout, MANUAL_PREFLIGHT_MS)
        catalog.checkCameraPreview(CatalogCaller.MANUAL_CAMERA, camera) checked@{ allowed ->
            if (manualAttempt !== token) return@checked
            main.removeCallbacks(manualTimeout)
            manualAttempt = null
            if (live.cameraCatalog !== catalog || blockReason() != null || preview != null) return@checked
            if (!allowed || live.cameraConnections()[camera] != CameraConnection.CONNECTED ||
                (power && !TurnCameraPreference.powerEnabled(activity))) {
                notice(R.string.camera_preflight_failed)
                return@checked
            }
            openCamera(catalog, camera, automatic = false, power = power)
        }
    }

    private fun showChoice(next: Dialog) {
        chooser?.dismiss()
        chooser = next
        next.setOnDismissListener { if (chooser === next) chooser = null }
        next.show()
    }

    private fun openCamera(catalog: InterfaceCatalog, camera: Camera, automatic: Boolean, power: Boolean = false) {
        val next = CameraWindow(activity, catalog, camera, automatic, power, onFocusLost = ::loseFocus,
            onState = { state ->
                if (live.cameraCatalog === catalog) {
                    if (state == CameraState.DENIED) deniedBySdk = true
                    if (state == CameraState.RELEASE_FAILED) {
                        releaseUnconfirmed = true
                        if (automatic && resumed) notice(R.string.camera_release_unconfirmed)
                    }
                    if (automatic && direction != null) updateTurnState(when (state) {
                        CameraState.PLAYING -> R.string.st_turn_camera_playing
                        CameraState.DENIED -> R.string.st_turn_camera_permission_denied
                        else -> R.string.st_turn_camera_unconfirmed
                    })
                    else statusChanged()
                }
            },
            onClosed = { closed ->
                if (preview === closed) {
                    preview = null
                    main.removeCallbacks(settleAutomaticFocus)
                    if (automatic && turnState == R.string.st_turn_camera_playing)
                        updateTurnState(R.string.st_turn_camera_waiting)
                }
            })
        preview = next
        if (automatic) updateTurnState(R.string.st_turn_camera_starting)
        if (!next.open() && automatic) updateTurnState(R.string.st_turn_camera_unconfirmed)
    }

    private fun updateTurnState(label: Int) {
        if (turnState == label) return
        turnState = label
        statusChanged()
    }

    private fun notice(label: Int) = Toast.makeText(activity, label, Toast.LENGTH_SHORT).show()

    private class Overview(ui: ScreenCameraOverviewBinding, select: (Camera) -> Unit) {
        private val note = ui.cameraAvailabilityNote
        private val buttons = listOf(ui.cameraRearWide, ui.cameraFront, ui.cameraCorner, ui.cameraMvc, ui.cameraLaneWatch)

        init { buttons.forEachIndexed { index, button -> button.setOnClickListener { select(CAMERA_ORDER[index]) } } }

        private var lastBlock: Int? = null
        private var lastConnections: Map<Camera, CameraConnection>? = null

        fun render(blocked: Int?, connections: Map<Camera, CameraConnection>) {
            if (blocked == lastBlock && connections === lastConnections) return
            lastBlock = blocked
            lastConnections = connections
            note.setText(blocked ?: if (CameraConnection.CONNECTED in connections.values)
                R.string.camera_overview_help else R.string.camera_no_confirmed_source)
            buttons.forEachIndexed { index, button -> renderChoice(button, CAMERA_ORDER[index], connections, blocked) }
        }
    }

    private companion object {
        const val MAX_AUTO_PREFLIGHT_MS = 500L
        const val MANUAL_PREFLIGHT_MS = 3000L
        val CAMERA_ORDER = listOf(Camera.REAR_WIDE, Camera.FRONT, Camera.CORNER, Camera.MVC, Camera.LANE_WATCH)
    }
}

internal fun turnPreviewLostFocus(resumed: Boolean, hostFocused: Boolean, previewFocused: Boolean): Boolean =
    !resumed || (!hostFocused && !previewFocused)


private const val TURN_FOCUS_HANDOFF_MS = 120L

internal fun turnPreviewFocusDelayMs(shownAt: Long, now: Long, hadPreviewFocus: Boolean): Long =
    if (hadPreviewFocus) 0L else (TURN_FOCUS_HANDOFF_MS - (now - shownAt)).coerceIn(0L, TURN_FOCUS_HANDOFF_MS)

private enum class CameraBlock(val manualLabel: Int, val turnLabel: Int) {
    SESSION(R.string.camera_requires_connection, R.string.st_turn_camera_disconnected),
    UNSUPPORTED(R.string.camera_unsupported, R.string.st_turn_camera_unsupported),
    DENIED(R.string.camera_denied, R.string.st_turn_camera_permission_denied),
    UNKNOWN(R.string.camera_authorization_unknown, R.string.st_turn_camera_permission_unknown),
    RELEASE(R.string.camera_release_unconfirmed, R.string.camera_release_unconfirmed),
}

private fun renderChoice(button: Button, camera: Camera, values: Map<Camera, CameraConnection>, blocked: Int?) {
    val connected = values[camera] == CameraConnection.CONNECTED
    button.visibility = if (connected) View.VISIBLE else View.GONE
    button.isEnabled = connected && blocked == null
}

internal fun Camera.title(): Int = when (this) {
    Camera.REAR_WIDE -> R.string.camera_rear_wide
    Camera.FRONT -> R.string.camera_front
    Camera.CORNER -> R.string.camera_corner
    Camera.MVC -> R.string.camera_mvc
    Camera.LANE_WATCH -> R.string.camera_lane_watch
}
