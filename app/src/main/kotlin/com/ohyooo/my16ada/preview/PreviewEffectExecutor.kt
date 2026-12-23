package com.ohyooo.my16ada.preview

import android.content.Context
import android.widget.Toast
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.sdk.CatalogMeasurement


internal sealed interface PreviewEffect {
    data class Navigate(val route: ReviewRoute) : PreviewEffect
    data object Back : PreviewEffect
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
    data class Download(val offer: UpdateOffer) : PreviewEffect
    data class SkipOffer(val offer: UpdateOffer) : PreviewEffect
    data object Install : PreviewEffect
    data object StartReadCheck : PreviewEffect
    data class RefreshStatistics(val route: ReviewRoute) : PreviewEffect
}

internal class PreviewEffectExecutor(
    private val context: Context,
    private val navigation: PreviewNavigation,
    private val live: PreviewLiveReadings,
    private val settings: PreviewSettings,
    private val location: PreviewLocation,
    private val update: PreviewUpdate,
    private val readChecks: PreviewReadChecks,
    private val back: () -> Unit,
    private val connect: () -> Unit,
    private val disconnect: () -> Unit,
    private val exit: () -> Unit,
    private val cameraChanged: () -> Unit,
    private val invalidate: () -> Unit,
) {
    fun execute(effect: PreviewEffect) {
        when (effect) {
            is PreviewEffect.Navigate -> navigation.navigate(effect.route)
            PreviewEffect.Back -> back()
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
                invalidate()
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
            is PreviewEffect.Download -> update.download(effect.offer)
            is PreviewEffect.SkipOffer -> update.skipStartupOffer(effect.offer)
            PreviewEffect.Install -> update.openInstaller()
            PreviewEffect.StartReadCheck -> readChecks.startBatch()
            is PreviewEffect.RefreshStatistics -> readChecks.startStatistics(effect.route)
        }
    }
}
