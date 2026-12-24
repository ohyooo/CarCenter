package com.ohyooo.my16ada.preview.ui

import android.widget.EditText
import com.ohyooo.my16ada.preview.PreviewActivity
import com.ohyooo.my16ada.preview.PreviewAudioReview
import com.ohyooo.my16ada.preview.PreviewCamera
import com.ohyooo.my16ada.preview.ReviewPage
import com.ohyooo.my16ada.preview.ReviewRoute
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.preview.session.SessionRepository


internal class PreviewPageSources(
    private val host: PreviewActivity,
    private val live: SessionRepository,
    private val audioReview: PreviewAudioReview,
    private val publishUi: (invalidate: Boolean) -> Unit,
) {
    val camera = PreviewCamera(host, live, ::canShowTurnCamera, ::onCameraChanged)
    val location = PreviewLocation(host, ::onLocationChanged)
    private val connectionDetails = ConnectionDetailsPage()

    fun select(page: ReviewPage) {
        if (page.id == PERMISSIONS_AND_LOCATION || page.id == LOCATION_DETAILS) location.refreshPermission()
        audioReview.selectRoute(page.id)
    }

    fun detach(route: ReviewRoute) {
        when (route) {
            WIFI_DETAILS, BLUETOOTH_DETAILS -> connectionDetails.clear()
            LOCATION_DETAILS -> location.clearRead()
            else -> Unit
        }
    }

    fun clearConnectionDetails() = connectionDetails.clear()

    private fun canShowTurnCamera(): Boolean =
        host.hasWindowFocus() && !host.isFinishing && !host.dialogs.isShowing &&
            host.currentFocus !is EditText

    @IgnorableReturnValue
    fun refreshCameraSurface(): Boolean = when (host.attachedPage?.id) {
        CAMERA_OVERVIEW -> camera.refreshOverview()
        CAMERA_LINK_SETTINGS -> camera.refreshOverview(includeConnections = false)
        else -> false
    }

    private fun onCameraChanged() {
        val route = host.attachedPage?.id
        if (route != CAMERA_OVERVIEW && route != CAMERA_LINK_SETTINGS) return
        refreshCameraSurface()
        publishUi(false)
    }

    fun syncConnectionDetails() {
        val page = host.attachedPage ?: return
        val content = host.navigation.currentContent ?: return
        if (page.id == WIFI_DETAILS || page.id == BLUETOOTH_DETAILS) {
            connectionDetails.attach(content, page.id, host.foreground && host.hasWindowFocus() && !host.isFinishing)
        } else connectionDetails.clear()
    }

    private fun onLocationChanged() {
        val route = host.attachedPage?.id
        if (route != LOCATION_DETAILS && route != PERMISSIONS_AND_LOCATION) return
        synchronizeLocation()
        publishUi(true)
    }


    @IgnorableReturnValue
    fun synchronize(): Boolean {
        val audioChanged = audioReview.updateSurface()
        synchronizeLocation()
        val cameraChanged = refreshCameraSurface()
        return audioChanged || cameraChanged
    }

    private fun synchronizeLocation() {
        if (!live.active && location.optedIn) location.reset()
        if (host.attachedPage?.id == LOCATION_DETAILS) {
            location.updateVisibility(live.diagnosticCatalog.takeIf { host.foreground })
        }
    }
}
