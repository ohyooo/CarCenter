package com.ohyooo.my16ada.preview

import android.view.View
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.sdk.Reading

internal class BoundPage(
    val root: View,
    val render: (PreviewUiState) -> Unit = {},
    val back: (() -> Boolean)? = null,
)


internal class PreviewPageRenderer(
    private val navigate: (ReviewRoute) -> Unit,
    private val wireTags: (View) -> Unit,
    private val settings: SettingsPageRenderer,
    private val developer: DeveloperPageRenderer,
    private val directory: SdkDirectoryReview,
    private val renderCamera: (View, CameraOverviewUi) -> Unit,
    private val renderAudio: (View, ReviewRoute, Map<String, Reading>) -> Unit,
    private val renderRecords: (View, ReviewRoute) -> Unit,
) {
    fun bind(root: View, page: ReviewPage): BoundPage {
        wireTags(root)
        if (page.base == CAMERA_PREVIEW) return BoundPage(root)
        val group = ReviewCatalog.byId.getValue(page.base).group
        val back = when (group) {
            ReviewGroup.SETTINGS -> {
                settings.bind(root, page.id)
                null
            }
            ReviewGroup.TRIP, ReviewGroup.RECORD -> bindTripPreview(root, page.id, navigate)
            ReviewGroup.DRIVE -> bindDrivePreview(root, page.id, navigate)
            else -> null
        }
        return BoundPage(root, { state ->
            if (state.page == page.id) render(root, page, group, state)
        }, back)
    }

    private fun render(root: View, page: ReviewPage, group: ReviewGroup, state: PreviewUiState) {
        val route = page.id
        val rows = state.readings.rows
        directory.render(root, route, rows, state.readings::permission)
        if (group == ReviewGroup.RECORD) renderRecords(root, route)


        if (!state.connection.active && route != page.base && route != SYSTEM_STATISTICS_ROOT_DISABLED) return
        when (group) {
            ReviewGroup.DRIVE -> {
                if (route == CAMERA_OVERVIEW) state.camera?.let { renderCamera(root, it) }
                else bindLiveDrive(root, route, rows, state.gear)
            }
            ReviewGroup.TRIP -> {
                bindLiveTrip(root, route, rows)
                renderAudio(root, route, rows)
            }
            ReviewGroup.SETTINGS -> settings.render(root, state)
            ReviewGroup.DEV -> developer.render(root, state)
            else -> Unit
        }
    }
}

internal class DeveloperPageRenderer(
    private val readCheck: PreviewReadCheckView,
    private val logs: PreviewLogReview,
    private val dispatch: (PreviewAction) -> Unit,
) {
    fun render(root: View, state: PreviewUiState) {
        when (state.page) {
            READ_ONLY_CHECK -> state.check?.let { readCheck.render(root, it) }
            LOG_OVERVIEW, LOG_FILES, LOG_UPLOAD_RESULTS -> logs.refresh()
            else -> bindLiveDev(root, state, dispatch)
        }
    }
}
