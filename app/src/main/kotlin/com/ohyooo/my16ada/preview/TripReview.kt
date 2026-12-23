package com.ohyooo.my16ada.preview

import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.preview.ReviewRoute.*

import android.view.View
import com.ohyooo.my16ada.databinding.ScreenDrivingRecordHistoryBinding
import com.ohyooo.my16ada.databinding.ScreenFmRadioBinding
import com.ohyooo.my16ada.databinding.ScreenTripAHistoryBinding
import com.ohyooo.my16ada.databinding.ScreenTripADetailsBinding
import com.ohyooo.my16ada.databinding.ScreenTripOverviewBinding


internal fun bindTripPreview(root: View, page: ReviewRoute, navigate: (ReviewRoute) -> Unit): (() -> Boolean)? {
    when (page) {
        TRIP_OVERVIEW, TRIP_VALUES_UNAVAILABLE -> ScreenTripOverviewBinding.bind(root).apply {
            tripFactoryTab.isSelected = true
            if (page == TRIP_VALUES_UNAVAILABLE) tripInstantHint.visibility = View.VISIBLE
        }
        DRIVING_RECORD_HISTORY -> ScreenDrivingRecordHistoryBinding.bind(root).apply {
            tripRecordTab.isSelected = true
        }
        TRIP_A_HISTORY_EMPTY -> ScreenTripAHistoryBinding.bind(root).apply {
            tripHistoryScroll.visibility = View.GONE
            tripHistoryEmpty.visibility = View.VISIBLE
        }
        TRIP_A_DETAILS_UNAVAILABLE -> ScreenTripADetailsBinding.bind(root).apply {
            tripRecordHeader.visibility = View.GONE
            tripRecordFields.visibility = View.GONE
            tripRecordGone.visibility = View.VISIBLE
        }
        FM_RADIO, FM_FREQUENCY_CACHED, FM_READ_ONLY, FM_OTHER_AUDIO_SOURCE -> {
            val ui = ScreenFmRadioBinding.bind(root)
            when (page) {
                FM_FREQUENCY_CACHED, FM_OTHER_AUDIO_SOURCE -> with(ui) {
                    val cached = page == FM_FREQUENCY_CACHED
                    fmSourceTitle.setText(if (cached) R.string.trip_await_source else R.string.trip_other_source)
                    fmStatus.setText(if (cached) R.string.trip_await_read else R.string.trip_other_source)
                    fmSignal.setText(R.string.trip_no_report)
                    fmProgram.setText(R.string.trip_no_report)
                    fmCached.visibility = if (cached) View.VISIBLE else View.GONE
                    fmExpand.visibility = View.GONE
                    fmDown.isEnabled = false
                    fmUp.isEnabled = false
                    fmWriteReason.visibility = View.VISIBLE
                    fmWriteReason.setText(if (cached) R.string.trip_fm_needs_source else R.string.trip_other_source)
                }
                FM_READ_ONLY -> with(ui) {
                    fmDown.isEnabled = false
                    fmUp.isEnabled = false
                    fmWriteReason.visibility = View.VISIBLE
                    fmWriteReason.setText(R.string.trip_fm_restricted)
                }
                else -> Unit
            }
            ui.fmExpand.setOnClickListener {
                val show = ui.fmProgramExtra.visibility != View.VISIBLE
                ui.fmProgramExtra.visibility = if (show) View.VISIBLE else View.GONE
                ui.fmExpand.setText(if (show) R.string.trip_collapse else R.string.trip_expand)
            }
            ui.fmDown.setOnClickListener { navigate(STEP_FM_DOWN) }
            ui.fmUp.setOnClickListener { navigate(STEP_FM_UP) }
        }
        else -> Unit
    }
    return null
}
