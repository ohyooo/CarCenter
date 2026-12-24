package com.ohyooo.my16ada.preview

import android.content.Intent
import android.view.View
import com.ohyooo.my16ada.preview.ReviewRoute.CONFIRM_APP_UPDATE
import com.ohyooo.my16ada.preview.session.SessionRepository
import com.ohyooo.my16ada.preview.update.UpdateUi

internal class PreviewStartup(
    private val host: PreviewActivity,
    private val root: View,
    private val live: SessionRepository,
    private val ownsSession: () -> Boolean,
    private val dispatch: (PreviewAction) -> Unit,
    private val onStarted: () -> Unit,
) {
    private var startupConnectionPending = false
    private var coldUpdateCheckPending = false
    private var coldOfferPending = false

    val reconnect: Boolean get() = startupConnectionPending || live.state.value.connection.connecting

    private val startConnection = Runnable {
        if (!ownsSession() || !live.state.value.connection.connecting || !host.foreground || host.isFinishing || previewOfflineForDeviceTest) return@Runnable
        if (startupConnectionPending && !host.hasWindowFocus()) {

            live.cancelConnection()
            return@Runnable
        }
        startupConnectionPending = false
        live.start(live.settings.rootAllowedForNewSession)
        onStarted()
    }

    fun prepare(fresh: Boolean, reconnectRequested: Boolean) {
        coldUpdateCheckPending = !previewOfflineForDeviceTest && fresh &&
            host.intent.action == Intent.ACTION_MAIN && host.intent.hasCategory(Intent.CATEGORY_LAUNCHER)
        val bootLaunch = fresh && host.intent.component?.className == PREVIEW_BOOT_ENTRY &&
            PreviewSettings.launchAtBoot(host)

        startupConnectionPending = !live.active && !previewOfflineForDeviceTest &&
            (coldUpdateCheckPending || bootLaunch || reconnectRequested)
    }

    fun continueStartup() {
        if (startupConnectionPending && host.hasWindowFocus()) requestConnection()
        continueUpdate()
    }

    fun pause() {
        coldUpdateCheckPending = false
        coldOfferPending = false
        root.removeCallbacks(startConnection)
    }

    fun cancelConnection(resetStartup: Boolean) {
        if (resetStartup) startupConnectionPending = false
        root.removeCallbacks(startConnection)
        if (ownsSession()) live.cancelConnection()
    }

    fun requestConnection() {
        if (previewOfflineForDeviceTest || !host.foreground || host.isFinishing || !ownsSession() || !live.beginConnection()) return
        root.post(startConnection)
    }

    fun continueUpdate() {
        if (previewOfflineForDeviceTest || !host.foreground || host.isFinishing || !host.hasWindowFocus()) return
        if (coldUpdateCheckPending) {
            coldUpdateCheckPending = false
            coldOfferPending = true
            dispatch(PreviewAction.StartupUpdateCheck)
            return
        }
        val update = host.viewModel.state.value.update
        if (!coldOfferPending || update == UpdateUi.Checking) return
        if (update.pendingOffer == null) {
            coldOfferPending = false
            return
        }
        if (host.dialogs.isShowing) return
        coldOfferPending = false
        host.dialogs.showModal(ReviewCatalog.byId.getValue(CONFIRM_APP_UPDATE))
    }
}
