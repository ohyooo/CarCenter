package com.ohyooo.my16ada.preview.audio

import android.view.View
import android.widget.TextView
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.AudioObservationPanelBinding
import com.ohyooo.my16ada.databinding.ScreenFmRadioBinding
import com.ohyooo.my16ada.preview.PreviewActivity
import com.ohyooo.my16ada.preview.frequencyNumber
import com.ohyooo.my16ada.preview.tripReadAt
import com.ohyooo.my16ada.sdk.audio.AudioSource

internal class AudioWidgets(val panel: AudioObservationPanelBinding, val fm: ScreenFmRadioBinding?) {
    var shown: AudioPageUi? = null
    var mhz: String? = null
}

internal data class AudioPageUi(
    val label: Int, val detail: String?, val refresh: Boolean, val controls: FmControls?,
    val textFocused: Boolean, val writeReason: Int, val radio: RadioReadout?,
)

internal data class FmControls(
    val stepUp: Boolean,
    val stepDown: Boolean,
    val readPresets: Boolean,
    val readStations: Boolean,
    val readPs: Boolean,
    val readTextA: Boolean,
    val readTextB: Boolean,
)

internal data class RadioReadout(
    val title: Int,
    val status: Int,
    val khz: Int?,
    val cachedAtMillis: Long? = null,
    val signalDb: Float? = null,
    val stationName: String? = null,
    val textA: String? = null,
    val textB: String? = null,
)

internal class AudioPageRenderer(private val host: PreviewActivity) {
    fun initialize(fm: ScreenFmRadioBinding) {
        fm.fmWriteReason.audioVisible(true)
        fm.fmUnit.audioText(host.getText(R.string.trip_mhz))
        fm.fmStation.audioText(host.getText(R.string.trip_dash))
        fm.fmProgram.audioText(host.getText(R.string.trip_dash))
        fm.fmProgramExtra.audioVisible(false)
        fm.fmExpand.audioVisible(false)
    }

    fun render(widgets: AudioWidgets, state: AudioPageUi) {
        val previous = widgets.shown
        if (state == previous) return
        val controls = state.controls
        widgets.panel.audioRefresh.audioEnabled(state.refresh)
        widgets.panel.audioDetails.audioEnabled(controls != null)
        if (previous == null || previous.label != state.label || previous.detail != state.detail) {
            val label = host.getText(state.label)
            widgets.panel.audioState.audioText(state.detail?.let { "$label\n$it" } ?: label)
        }
        widgets.fm?.let { fm ->
            if (previous == null || previous.controls != controls || previous.textFocused != state.textFocused) {
                fm.fmUp.audioEnabled(controls?.stepUp == true)
                fm.fmDown.audioEnabled(controls?.stepDown == true)
                fm.audioReadPresets.audioEnabled(controls?.readPresets == true)
                fm.audioReadStations.audioEnabled(controls?.readStations == true)
                fm.audioReadPs.audioEnabled(state.textFocused && controls?.readPs == true)
                fm.audioReadTextA.audioEnabled(state.textFocused && controls?.readTextA == true)
                fm.audioReadTextB.audioEnabled(state.textFocused && controls?.readTextB == true)
            }
            if (previous?.writeReason != state.writeReason) fm.fmWriteReason.audioText(host.getText(state.writeReason))
            state.radio?.takeIf { it != previous?.radio }?.let { renderRadio(fm, widgets, it) }
        }
        widgets.shown = state
    }

    fun clearPaintedText(widgets: AudioWidgets) {
        val fm = widgets.fm ?: return
        val shown = widgets.shown ?: return
        val previous = shown.radio ?: return
        if (previous.stationName == null && previous.textA == null && previous.textB == null) return
        val cleared = previous.copy(stationName = null, textA = null, textB = null)
        renderRadio(fm, widgets, cleared)
        widgets.shown = shown.copy(radio = cleared)
    }

    private fun renderRadio(fm: ScreenFmRadioBinding, widgets: AudioWidgets, radio: RadioReadout) {
        val previous = widgets.shown?.radio
        val dash = host.getText(R.string.trip_dash)
        val frequencyChanged = previous?.khz != radio.khz
        if (frequencyChanged) widgets.mhz = radio.khz?.let { frequencyNumber(AudioSource.FM, it) }
        if (previous?.title != radio.title) fm.fmSourceTitle.audioText(host.getText(radio.title))
        if (previous == null || frequencyChanged || previous.cachedAtMillis != radio.cachedAtMillis) {
            val time = radio.cachedAtMillis
            val mhz = widgets.mhz
            fm.fmFrequency.audioText(mhz?.takeIf { time == null } ?: dash)
            fm.fmUnit.audioVisible(mhz != null && time == null)
            fm.fmCached.audioVisible(time != null)
            if (time != null) fm.fmCached.audioText(host.getString(R.string.trip_live_fm_cache, mhz, host.tripReadAt(time)))
        }
        if (previous?.status != radio.status) fm.fmStatus.audioText(host.getText(radio.status))
        if (previous == null || previous.signalDb != radio.signalDb) fm.fmSignal.audioText(radio.signalDb?.let {
            host.getString(R.string.audio_db_signal, it.toString())
        } ?: dash)
        if (previous == null || previous.stationName != radio.stationName) fm.fmStation.audioText(radio.stationName ?: dash)
        if (previous == null || previous.textA != radio.textA)
            fm.fmProgram.audioText(radio.textA?.let { host.getString(R.string.audio_program_text_a, it) } ?: dash)
        if (previous == null || previous.textB != radio.textB) {
            fm.fmProgramExtra.audioVisible(radio.textB != null)
            fm.fmProgramExtra.audioText(radio.textB?.let { host.getString(R.string.audio_program_text_b, it) } ?: dash)
        }
    }
}

private fun TextView.audioText(value: CharSequence) { if (text != value) text = value }

private fun View.audioEnabled(value: Boolean) { if (isEnabled != value) isEnabled = value }

private fun View.audioVisible(value: Boolean) {
    val next = if (value) View.VISIBLE else View.GONE
    if (visibility != next) visibility = next
}
