package com.ohyooo.my16ada.preview.ui

import android.view.View
import android.view.ViewGroup
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.preview.CameraOverviewUi
import com.ohyooo.my16ada.preview.FmPublishedUi
import com.ohyooo.my16ada.preview.NavigationIntent
import com.ohyooo.my16ada.preview.PreviewAction
import com.ohyooo.my16ada.preview.PreviewUiState
import com.ohyooo.my16ada.preview.ReviewCatalog
import com.ohyooo.my16ada.preview.ReviewGroup
import com.ohyooo.my16ada.preview.ReviewPage
import com.ohyooo.my16ada.preview.ReviewRoute
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.preview.SystemReadingIndex
import com.ohyooo.my16ada.preview.bindDrivePreview
import com.ohyooo.my16ada.preview.bindLiveDev
import com.ohyooo.my16ada.preview.bindLiveDrive
import com.ohyooo.my16ada.preview.bindLiveTrip
import com.ohyooo.my16ada.preview.bindTripPreview
import com.ohyooo.my16ada.preview.directory.SdkDirectoryReview
import com.ohyooo.my16ada.preview.renderReadingFilter

internal class BoundPage(
    val root: View,
    val render: (PreviewUiState) -> Unit = {},
    val back: (() -> Boolean)? = null,
)


internal class PreviewPageRenderer(
    private val navigate: (ReviewRoute) -> Unit,
    private val dispatch: (PreviewAction) -> Unit,
    private val settings: SettingsPageRenderer,
    private val developer: DeveloperPageRenderer,
    private val directory: SdkDirectoryReview,
    private val renderCamera: (View, CameraOverviewUi) -> Unit,
    private val renderAudio: (View, ReviewRoute, FmPublishedUi?) -> Unit,
) {
    fun bind(root: View, page: ReviewPage): BoundPage {
        bindActions(root)
        if (page.base == CAMERA_PREVIEW) return BoundPage(root)
        val group = ReviewCatalog.byId.getValue(page.base).group
        val systemIndex = when (page.base) {
            SYSTEM_RESOURCES -> SystemReadingIndex.Thermal()
            SYSTEM_STATISTICS -> SystemReadingIndex.Stats()
            else -> null
        }
        val settingsPaint = if (group == ReviewGroup.SETTINGS) settings.bind(root, page.id, systemIndex as? SystemReadingIndex.Thermal) else null
        val back = when (group) {
            ReviewGroup.TRIP, ReviewGroup.RECORD -> bindTripPreview(root, page.id, navigate)
            ReviewGroup.DRIVE -> bindDrivePreview(root, page.id, navigate)
            else -> null
        }
        if (group == ReviewGroup.RECORD) return BoundPage(root, back = back)
        val paint = PagePaint(readingFilter(page))
        return BoundPage(root, { state ->
            if (state.page == page.id) {
                systemIndex?.update(state.readings)
                if (paint.changed(state, settingsPaint?.let { settings.presentation(page.base, state) } ?: presentation(page, state))) {
                    render(root, page, group, state, settingsPaint, systemIndex as? SystemReadingIndex.Stats)
                }
            }
        }, back)
    }

    private fun readingFilter(page: ReviewPage): ((String) -> Boolean)? {
        if (page.id == INTERFACE_DETAILS) return directory::watchesDetail
        if (page.id == FM_RADIO) return { FmPublishedUi.watches(it) }
        val watches = page.renderReadingFilter() ?: return null
        return when (page.id) {
            VEHICLE_MORE_DETAIL, TRIP_MORE_DETAIL, AUDIO_MORE_DETAIL, HEAD_UNIT_MORE_DETAIL ->
                { id -> directory.watchesProductDetail(page.id, id) ?: watches(id) }
            else -> watches
        }
    }

    private fun bindActions(view: View) {
        val action = when (val tag = view.tag as? String) {
            "back" -> PreviewAction.Back
            "toggle_sensor_sample_details" -> PreviewAction.ToggleSamples
            else -> ReviewCatalog.routeNamed(tag)?.let {
                if (it == ENABLE_ROOT_PERMISSION) PreviewAction.RootClick else PreviewAction.Navigate(NavigationIntent.Open(it))
            }
        }
        if (action != null) view.setOnClickListener { dispatch(action) }
        if (view is ViewGroup) for (i in 0 until view.childCount) bindActions(view.getChildAt(i))
    }

    private data class GearPaint(val enabled: Boolean, val gear: Int?, val reverse: Boolean)

    private fun presentation(page: ReviewPage, state: PreviewUiState): Any? = when (page.base) {
        DRIVING_OVERVIEW -> Triple(state.connection,
            state.gear?.let { GearPaint(it.enabled, it.gear, it.status == R.string.drive_gear_debug_reverse) },
            state.readings.rows.isEmpty())
        DRIVING_SIGNALS -> state.gear
        CAMERA_OVERVIEW -> state.camera
        READ_ONLY_CHECK -> state.check to state.checkControls
        SYSTEM_STATISTICS -> state.statistics to state.settings.rootAllowed
        INTERFACE_DETAILS -> directory.detailPermission(state.readings::permission)
        else -> null
    }

    private class PagePaint(private val watches: ((String) -> Boolean)?) {
        private var pageRevision = Long.MIN_VALUE
        private var active = false
        private var presentation: Any? = null
        private var epoch = Long.MIN_VALUE
        private var readingRevision = Long.MIN_VALUE
        fun changed(state: PreviewUiState, nextPresentation: Any?): Boolean {
            val invalidated = pageRevision != state.pageRevision
            val dirty = invalidated || active != state.connection.active || presentation != nextPresentation
            pageRevision = state.pageRevision
            active = state.connection.active
            presentation = nextPresentation
            val reads = state.readings
            val matches = watches ?: return dirty
            if (epoch == reads.epoch && readingRevision == reads.revision) return dirty
            val delta = reads.delta?.takeIf { epoch == reads.epoch && readingRevision == it.fromRevision }
            epoch = reads.epoch
            readingRevision = reads.revision

            return dirty || delta == null || delta.ids.any(matches)
        }
    }

    private fun render(root: View, page: ReviewPage, group: ReviewGroup, state: PreviewUiState,
        settingsPaint: ((PreviewUiState) -> Unit)?, stats: SystemReadingIndex.Stats?,
    ) {
        val route = page.id
        val rows = state.readings.rows
        directory.render(root, route, state.readings)


        if (!state.connection.active && route != page.base && route != SYSTEM_STATISTICS_ROOT_DISABLED) return
        when (group) {
            ReviewGroup.DRIVE -> {
                if (route == CAMERA_OVERVIEW) state.camera?.let { renderCamera(root, it) }
                else bindLiveDrive(root, route, rows, state.gear, state.connection)
            }
            ReviewGroup.TRIP -> {
                bindLiveTrip(root, route, rows)
                renderAudio(root, route, state.fmPublished)
            }
            ReviewGroup.SETTINGS -> settingsPaint?.invoke(state)
            ReviewGroup.DEV -> developer.render(root, state, stats)
            else -> Unit
        }
    }
}

internal class DeveloperPageRenderer(
    private val readCheck: PreviewReadCheckView,
    private val dispatch: (PreviewAction) -> Unit,
) {
    fun render(root: View, state: PreviewUiState, stats: SystemReadingIndex.Stats?) {
        when (state.page) {
            READ_ONLY_CHECK -> state.check?.let { readCheck.render(root, it, state.checkControls) }
            LOG_OVERVIEW, LOG_FILES, LOG_UPLOAD_RESULTS -> Unit
            else -> if (stats != null) bindLiveDev(root, state, stats, dispatch)
        }
    }
}
