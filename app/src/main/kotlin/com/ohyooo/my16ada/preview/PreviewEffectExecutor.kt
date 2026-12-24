package com.ohyooo.my16ada.preview

import android.app.Activity
import android.widget.Toast
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.preview.session.SessionRepository
import com.ohyooo.my16ada.preview.ui.PreviewLocation
import com.ohyooo.my16ada.preview.update.PreviewUpdate
import com.ohyooo.my16ada.sdk.CatalogMeasurement


internal sealed interface PreviewEffect {
    data class Navigate(val destination: NavigationIntent) : PreviewEffect
    data object Back : PreviewEffect
    data object ShowReviewCatalog : PreviewEffect
    data class ConfirmLocalDialog(val route: ReviewRoute) : PreviewEffect
    data object Connect : PreviewEffect
    data object Disconnect : PreviewEffect
    data object Exit : PreviewEffect
    data class Measure(val measurement: CatalogMeasurement?) : PreviewEffect
    data class Root(val enabled: Boolean) : PreviewEffect
    data class CameraPower(val enabled: Boolean) : PreviewEffect
    data class TurnCamera(val enabled: Boolean) : PreviewEffect
    data class Boot(val enabled: Boolean) : PreviewEffect
    data class Gear(val enabled: Boolean) : PreviewEffect
    data class Location(val enabled: Boolean) : PreviewEffect
    data class Retention(val value: BackgroundRetention) : PreviewEffect
    data object CheckUpdate : PreviewEffect
    data class Download(val ticket: Long) : PreviewEffect
    data class SkipOffer(val ticket: Long) : PreviewEffect
    data class Install(val ticket: Long) : PreviewEffect
    data object StartReadCheck : PreviewEffect
    data class RefreshStatistics(val route: ReviewRoute) : PreviewEffect
}

internal class PreviewEffectExecutor(
    private val context: Activity,
    private val navigation: PreviewNavigation,
    private val dialogs: PreviewDialogs,
    private val live: SessionRepository,
    private val settings: PreviewSettings,
    private val location: PreviewLocation,
    private val update: PreviewUpdate,
    private val readChecks: PreviewReadChecks,
    private val dismissCameraPreview: () -> Boolean,
    private val dismissLogPage: () -> Boolean,
    private val connect: () -> Unit,
    private val disconnect: () -> Unit,
    private val exit: () -> Unit,
    private val cameraChanged: () -> Unit,
) {
    fun execute(effect: PreviewEffect) {
        when (effect) {
            is PreviewEffect.Navigate -> navigation.navigate(effect.destination)
            PreviewEffect.Back -> {
                if (!dialogs.dismissShowing() && !dismissCameraPreview() && !dismissLogPage()) navigation.back()
            }
            PreviewEffect.ShowReviewCatalog -> dialogs.showCatalog()
            is PreviewEffect.ConfirmLocalDialog -> dialogs.confirmLocalDialog(effect.route)
            PreviewEffect.Connect -> connect()
            PreviewEffect.Disconnect -> disconnect()
            PreviewEffect.Exit -> exit()
            is PreviewEffect.Measure -> {
                val accepted = effect.measurement?.let(live::measure) == true
                val label = if (accepted) R.string.live_measure_accepted else R.string.live_measure_unavailable
                Toast.makeText(context, label, Toast.LENGTH_SHORT).show()
            }
            is PreviewEffect.Root -> settings.setRootPreference(effect.enabled)
            is PreviewEffect.CameraPower -> {
                TurnCameraPreference.setPowerEnabled(context, effect.enabled)
                cameraChanged()
            }
            is PreviewEffect.TurnCamera -> {
                TurnCameraPreference.setEnabled(context, effect.enabled)
                cameraChanged()
            }
            is PreviewEffect.Boot -> settings.setBoot(effect.enabled)
            is PreviewEffect.Gear -> settings.setEstimatedGear(effect.enabled)
            is PreviewEffect.Location -> location.enable(effect.enabled, live.active)
            is PreviewEffect.Retention -> settings.setRetention(effect.value)
            PreviewEffect.CheckUpdate -> update.check()
            is PreviewEffect.Download -> update.download(effect.ticket)
            is PreviewEffect.SkipOffer -> update.dismissOffer(effect.ticket)
            is PreviewEffect.Install -> update.openInstaller(context, effect.ticket)
            PreviewEffect.StartReadCheck -> readChecks.startBatch()
            is PreviewEffect.RefreshStatistics -> readChecks.startStatistics(effect.route)
        }
    }
}
