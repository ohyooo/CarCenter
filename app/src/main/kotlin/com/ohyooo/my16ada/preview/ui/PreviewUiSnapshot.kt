package com.ohyooo.my16ada.preview.ui

import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.preview.CameraOverviewUi
import com.ohyooo.my16ada.preview.PreviewCamera
import com.ohyooo.my16ada.preview.PreviewReadChecks
import com.ohyooo.my16ada.preview.PreviewSettings
import com.ohyooo.my16ada.preview.ReadCheckUi
import com.ohyooo.my16ada.preview.ReviewPage
import com.ohyooo.my16ada.preview.ReviewRoute
import com.ohyooo.my16ada.preview.ReviewRoute.CAMERA_LINK_SETTINGS
import com.ohyooo.my16ada.preview.ReviewRoute.CAMERA_OVERVIEW
import com.ohyooo.my16ada.preview.ReviewRoute.READ_ONLY_CHECK
import com.ohyooo.my16ada.preview.ReviewRoute.SYSTEM_STATISTICS
import com.ohyooo.my16ada.preview.SettingsUi
import com.ohyooo.my16ada.preview.StatisticsUi
import com.ohyooo.my16ada.preview.session.SessionRepository

internal data class PreviewPageInputs(
    val page: ReviewPage,
    val sourceRoot: ReviewRoute,
    val foreground: Boolean,
    val settings: SettingsUi,
    val statistics: StatisticsUi?,
    val camera: CameraOverviewUi?,
    val check: ReadCheckUi?,
)


internal class PreviewSnapshotSource(
    private val live: SessionRepository,
    private val settings: PreviewSettings,
    private val location: PreviewLocation,
    private val camera: PreviewCamera,
    private val readChecks: PreviewReadChecks,
) {
    private var previous: PreviewPageInputs? = null
    private var previousPreferences: PreviewSettings.PreferenceState? = null

    fun capture(
        page: ReviewPage,
        sourceRoot: ReviewRoute,
        foreground: Boolean,
    ): PreviewPageInputs {
        val cameraSettings = page.id == CAMERA_LINK_SETTINGS
        val preferences = settings.snapshot
        val last = previous
        val turnLabel = if (cameraSettings) camera.turnStatusLabel else R.string.st_turn_camera_waiting
        val turnEnabled = !cameraSettings || camera.turnEnabled
        val power = cameraSettings && camera.powerEnabled
        val settingsUi = last?.settings?.takeIf {
            preferences === previousPreferences && it.optedIn == location.optedIn && it.permission == location.permission &&
                it.turnCameraLabel == turnLabel && it.turnCameraEnabled == turnEnabled && it.cameraPower == power
        } ?: SettingsUi(
            saving = preferences.pending != null,
            bootEnabled = preferences.confirmed.bootEnabled,
            rootAllowed = preferences.confirmed.rootAllowed,
            estimatedGearEnabled = preferences.confirmed.estimatedGearEnabled,
            retention = preferences.confirmed.retention,
            optedIn = location.optedIn,
            permission = location.permission,
            turnCameraLabel = turnLabel,
            turnCameraEnabled = turnEnabled,
            cameraPower = power,
        )
        previousPreferences = preferences
        val cameraUi = if (page.id == CAMERA_OVERVIEW) camera.overviewUi else null
        val check = if (page.id == READ_ONLY_CHECK) {
            val report = readChecks.batch
            val active = live.diagnosticCatalog != null
            val canStart = readChecks.canStart
            last?.check?.takeIf { it.report === report && it.active == active && it.canStart == canStart }
                ?: ReadCheckUi(report, active, canStart)
        } else null
        val stats = if (page.base == SYSTEM_STATISTICS) with(live.rootStats) {
            val enabled = live.rootEnabled
            val label = readChecks.statisticsOutcome?.label
            val canStart = readChecks.canStart
            last?.statistics?.takeIf {
                it.enabled == enabled && it.running == running && it.mounts == mounts && it.interfaces == interfaces &&
                    it.outcomeLabel == label && it.canStart == canStart
            } ?: StatisticsUi(enabled, running, mounts, interfaces, label, canStart)
        } else null
        if (last != null && last.page == page && last.sourceRoot == sourceRoot && last.foreground == foreground &&
            last.settings === settingsUi && last.statistics === stats && last.camera === cameraUi && last.check === check) return last
        return PreviewPageInputs(page, sourceRoot, foreground, settingsUi, stats, cameraUi, check).also { previous = it }
    }
}
