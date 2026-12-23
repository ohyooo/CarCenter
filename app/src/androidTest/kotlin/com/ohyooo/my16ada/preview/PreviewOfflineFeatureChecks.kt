package com.ohyooo.my16ada.preview

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.view.View
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.ListView
import android.widget.RadioGroup
import android.widget.TextView
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.preview.ReviewRoute.*

internal data class OfflineFeatureCheck(val name: String, val route: ReviewRoute, val run: () -> Unit)


internal class PreviewOfflineFeatureChecks(
    private val activity: PreviewActivity,
    private val onMain: (() -> Unit) -> Unit,
    private val open: (ReviewRoute) -> Unit,
    private val await: (ReviewRoute) -> Unit,
) {
    fun cases(): List<OfflineFeatureCheck> = listOf(
        OfflineFeatureCheck("S1_OFFLINE_CONNECTION", VEHICLE_CONNECTION, ::connection),
        OfflineFeatureCheck("S2_PERSISTENCE", STARTUP_AND_BACKGROUND, ::settings),
        OfflineFeatureCheck("S3_PERMISSION_CANCEL", PERMISSIONS_AND_LOCATION, ::permissions),
        OfflineFeatureCheck("S6_NOT_CHECKED", APP_UPDATE, ::update),
        OfflineFeatureCheck("S7_LINK_PREFERENCE", CAMERA_LINK_SETTINGS, ::cameraLink),
        OfflineFeatureCheck("TRIP_NO_LOCAL_RECORDS", DRIVING_RECORD_HISTORY, ::trip),
        OfflineFeatureCheck("AUDIO_OFFLINE", FM_RADIO, ::audio),
        OfflineFeatureCheck("D1_OFFLINE_GATE", READ_ONLY_CHECK, ::readOnly),
        OfflineFeatureCheck("D2_METADATA_SEARCH", INTERFACE_CATALOG, ::directory),
        OfflineFeatureCheck("D4_D6_LOCAL_LOG", LOG_OVERVIEW, ::logs),
    )

    private fun connection() {
        open(VEHICLE_CONNECTION)
        val disconnected = activity.getString(R.string.shell_offline)
        fun staysOffline(): Boolean = text(R.id.st_session_phase_value) == disconnected &&
            !shown(R.id.st_connection_spinner)
        check(staysOffline()) { "Isolated Launcher did not start disconnected" }
        click(R.id.st_session_action)
        await(VEHICLE_CONNECTION)
        check(staysOffline()) { "The isolated S1 action requested a connection" }
    }

    private fun settings() {
        val preferences = activity.getSharedPreferences("preview_settings", Context.MODE_PRIVATE)
        val initialBoot = if (preferences.contains(BOOT)) preferences.getBoolean(BOOT, false) else null
        val initialRetention = preferences.getString(RETENTION, null)
        val expectedBoot = initialBoot ?: false
        val retention = if (initialRetention == BackgroundRetention.TWO_MINUTES.name) {
            BackgroundRetention.ONE_MINUTE
        } else BackgroundRetention.TWO_MINUTES
        try {
            open(STARTUP_AND_BACKGROUND)
            check(checked(R.id.st_launch_at_boot) == expectedBoot) { "Boot switch did not reflect the saved/default value" }
            click(R.id.st_launch_at_boot)
            waitFor("Startup preference persisted and visible") {
                checked(R.id.st_launch_at_boot) != expectedBoot &&
                    PreviewSettings.launchAtBoot(activity) != expectedBoot && enabled(R.id.st_launch_at_boot)
            }
            open(STARTUP_AND_BACKGROUND)
            check(checked(R.id.st_launch_at_boot) != expectedBoot) { "Startup selection was lost when reopening S2" }
            click(R.id.st_launch_at_boot)
            waitFor("Original startup choice restored") {
                checked(R.id.st_launch_at_boot) == expectedBoot &&
                    PreviewSettings.launchAtBoot(activity) == expectedBoot && enabled(R.id.st_launch_at_boot)
            }
            click(R.id.st_retention)
            await(CHOOSE_BACKGROUND_RETENTION)
            if (initialRetention == null) {
                check(ui { it.required<RadioGroup>(R.id.dialog_retention).checkedRadioButtonId } == View.NO_ID) {
                    "S2 invented a background default"
                }
                check(!enabled(R.id.dialog_confirm)) { "No-choice retention dialog could commit" }
            }
            click(retention.optionId)
            confirmLocal(CHOOSE_BACKGROUND_RETENTION)
            await(STARTUP_AND_BACKGROUND)
            waitFor("Retention saved") {
                preferences.getString(RETENTION, null) == retention.name &&
                    text(R.id.st_retention_value) == activity.getString(retention.label) && enabled(R.id.st_retention)
            }
            open(STARTUP_AND_BACKGROUND)
            check(text(R.id.st_retention_value) == activity.getString(retention.label)) { "S2 lost its persisted retention setting" }
            click(R.id.st_retention)
            await(CHOOSE_BACKGROUND_RETENTION)
            click(if (retention == BackgroundRetention.ONE_MINUTE) R.id.dialog_retention_2 else R.id.dialog_retention_1)
            cancel()
            await(STARTUP_AND_BACKGROUND)
            check(preferences.getString(RETENTION, null) == retention.name) { "Cancel wrote a background policy" }
        } finally {

            val editor = preferences.edit()
            if (initialBoot == null) editor.remove(BOOT) else editor.putBoolean(BOOT, initialBoot)
            check(editor.restoreText(RETENTION, initialRetention).commit()) {
                "Could not restore original startup preferences"
            }
        }
    }

    private fun permissions() {
        open(PERMISSIONS_AND_LOCATION)
        check(!checked(R.id.st_allow_root)) { "Root preference was not off in the isolated test" }
        check(!enabled(R.id.st_session_location)) { "Location could be enabled without a live session" }
        check(text(R.id.st_platform_permission).isNotBlank()) { "Missing actual platform permission status" }
        click(R.id.st_root_option)
        await(ENABLE_ROOT_PERMISSION)
        cancel()
        await(PERMISSIONS_AND_LOCATION)
        check(!checked(R.id.st_allow_root)) { "Cancel changed the Root preference" }
    }

    private fun update() {
        open(APP_UPDATE)
        check(text(R.id.st_update_stage) == activity.getString(R.string.live_update_not_checked)) {
            "The canonical S6 page should be idle until a user checks"
        }
        check(enabled(R.id.st_update_action) && text(R.id.st_update_action) == activity.getString(R.string.st_update_check)) {
            "The explicit check entry is unavailable"
        }
        check(!shown(R.id.st_download_progress_card)) { "S6 showed downloads before a check" }

    }

    private fun cameraLink() {
        open(CAMERA_LINK_SETTINGS)
        check(checked(R.id.st_turn_camera_enabled)) { "Camera linkage did not default ON" }
        try {
            click(R.id.st_turn_camera_enabled)
            waitFor("Linkage disabled while offline") {
                !checked(R.id.st_turn_camera_enabled) &&
                    text(R.id.st_turn_camera_status) == activity.getString(R.string.st_turn_camera_disabled)
            }
            open(CAMERA_LINK_SETTINGS)
            check(!checked(R.id.st_turn_camera_enabled)) { "A new S7 screen lost the stored OFF choice" }
        } finally {
            open(CAMERA_LINK_SETTINGS)
            if (!checked(R.id.st_turn_camera_enabled)) click(R.id.st_turn_camera_enabled)
            waitFor("Restored default camera linkage without opening a camera") {
                checked(R.id.st_turn_camera_enabled) &&
                    text(R.id.st_turn_camera_status) == activity.getString(R.string.st_turn_camera_disconnected)
            }
        }
    }

    private fun trip() {
        open(TRIP_OVERVIEW)
        click(R.id.trip_open_history)
        await(TRIP_A_HISTORY)
        waitFor("Honest factory history empty state") { shown(R.id.trip_history_empty) }
        open(TRIP_OVERVIEW)
        click(R.id.trip_record_tab)
        await(DRIVING_RECORD_HISTORY)
        waitFor("Empty local driving records") {
            shown(R.id.trip_record_history_empty) &&
                text(R.id.trip_record_history_empty) == activity.getString(R.string.record_history_empty) &&
                listCount(R.id.trip_record_list) == 0
        }
        open(DRIVING_RECORD_PRIVACY)
        check(!checked(R.id.trip_statistics) && !checked(R.id.trip_gps)) { "Recording is not off by default" }
        check(blocked(R.id.trip_gps) && blocked(R.id.trip_delete_records)) {
            "An offline empty record store exposed recording or deletion actions"
        }
    }

    private fun audio() {
        for (route in listOf(FM_RADIO, DIGITAL_RADIO, MEDIA_AUDIO, AUDIO_SETTINGS)) {
            open(route)
            check(text(R.id.audio_state) == activity.getString(R.string.audio_needs_session)) {
                "$route did not distinguish the disconnected state from an actual audio reading"
            }
            check(blocked(R.id.audio_refresh) && blocked(R.id.audio_details)) { "$route enabled actions while disconnected" }
            val silent = if (route == FM_RADIO) {
                check(blocked(R.id.fm_up) && blocked(R.id.fm_down)) { "FM tuner actions are active offline" }
                listOf(R.id.audio_refresh, R.id.audio_details, R.id.fm_up, R.id.fm_down)
            } else listOf(R.id.audio_refresh, R.id.audio_details)
            ui { root ->
                check(silent.all { id -> root.findViewById<View>(id)?.isSoundEffectsEnabled != true }) {
                    "$route can still play click sounds for an audio action"
                }
            }
        }
    }

    private fun readOnly() {
        open(READ_ONLY_CHECK)
        check(!enabled(R.id.dev_start_read_check)) { "D1 offered to read a vehicle without a live connection" }
    }

    private fun directory() {
        open(INTERFACE_CATALOG)
        waitFor("First SDK metadata page") { listCount(R.id.directory_items) == PAGE_SIZE }
        click(R.id.directory_more)
        waitFor("Second SDK metadata page") { listCount(R.id.directory_items) == PAGE_SIZE * 2 }
        val id = ui { root ->
            val list = root.required<ListView>(R.id.directory_items)
            val row = checkNotNull(list.adapter).getView(0, null, list)
            row.required<TextView>(R.id.directory_row_note).text.toString().split(" · ").getOrNull(1)
                ?.takeIf(String::isNotBlank) ?: error("The SDK metadata row did not expose an interface ID")
        }
        ui { it.required<EditText>(R.id.directory_search).setText(id) }
        waitFor("Search returns the selected SDK metadata ID") {
            ui { root ->
                val list = root.required<ListView>(R.id.directory_items)
                val adapter = checkNotNull(list.adapter)
                adapter.count in 1 until PAGE_SIZE && (0 until adapter.count).any { position ->
                    adapter.getView(position, null, list).required<TextView>(R.id.directory_row_note)
                        .text.toString().split(" · ").getOrNull(1) == id
                }
            }
        }
        click(R.id.directory_clear)
        waitFor("Clearing returns the first page") {
            listCount(R.id.directory_items) == PAGE_SIZE && text(R.id.directory_search).isEmpty()
        }
    }

    private fun logs() {
        open(LOG_OVERVIEW)
        waitFor("Current app session emitted a local log") { listCount(R.id.dev_log_files) > 0 }
        val oldest = listCount(R.id.dev_log_files) - 1
        clickList(R.id.dev_log_files, oldest)
        await(LOG_FILES)
        waitFor("Actual APP_START log text shown") { text(R.id.dev_visible_log_text).contains("event=APP_START") }
        val filename = text(R.id.dev_log_file_name)
        check(filename.endsWith(".log")) { "A real application log does not have a displayed file name" }
        click(R.id.dev_upload_file)
        await(CONFIRM_LOG_UPLOAD)
        check(text(R.id.dialog_files).contains(filename)) { "M8 omitted the chosen log" }
        cancel()
        await(LOG_FILES)
        check(text(R.id.dev_log_file_name) == filename) { "Cancel lost the selected file" }
        open(LOG_UPLOAD_RESULTS)
        check(text(R.id.dev_batch_summary) == activity.getString(R.string.preview_log_no_batch)) {
            "D6 did not distinguish no batch from a completed upload"
        }
        for (count in listOf(R.id.dev_upload_pending_count, R.id.dev_upload_bad_count, R.id.dev_upload_ok_count)) {
            check(text(count) == activity.getString(R.string.dev_live_placeholder)) {
                "D6 fabricated an upload receipt/result"
            }
        }
        check(listCount(R.id.dev_upload_rows) == 0 && blocked(R.id.dev_retry_failed)) {
            "The unsubmitted batch offered a retry"
        }
        open(LOG_UPLOAD_FAILURE)
        check(text(R.id.dialog_failure) == activity.getString(R.string.dev_live_placeholder) && !enabled(R.id.dialog_confirm)) {
            "M9 reported an invented failure or enabled its retry without a failed upload"
        }
        cancel()
        await(LOG_UPLOAD_RESULTS)
        open(LOG_OVERVIEW)
        click(R.id.dev_group_check)
        check(listCount(R.id.dev_log_files) == 0) { "Opening D1 or changing filters produced a fake check file" }
        click(R.id.dev_group_app)
        check(listCount(R.id.dev_log_files) > 0) { "The ordinary log filter lost the session files" }
        val prefs = activity.getSharedPreferences("preview_log", Context.MODE_PRIVATE)
        val original = prefs.getString("level", null)
        val previousLabel = text(R.id.dev_current_log_level)
        val target = if (previousLabel == "TRACE") "DEBUG" else "TRACE"
        fun change(level: String) {
            click(R.id.dev_open_log_level)
            await(CHOOSE_LOG_LEVEL)
            click(when (level) {
                "TRACE" -> R.id.dialog_level_trace
                "DEBUG" -> R.id.dialog_level_debug
                "INFO" -> R.id.dialog_level_info
                "WARN" -> R.id.dialog_level_warn
                "ERROR" -> R.id.dialog_level_error
                else -> error("Unknown displayed log level")
            })
            confirmLocal(CHOOSE_LOG_LEVEL)
            await(LOG_OVERVIEW)
            waitFor("Saved local log level") { text(R.id.dev_current_log_level) == level && prefs.getString("level", null) == level }
        }
        try {
            change(target)
            open(LOG_OVERVIEW)
            check(text(R.id.dev_current_log_level) == target) { "A new D4 page forgot the log level" }
        } finally {
            open(LOG_OVERVIEW)
            if (text(R.id.dev_current_log_level) != previousLabel) change(previousLabel)
            check(prefs.edit().restoreText("level", original).commit()) { "Could not restore log preference" }
        }
    }

    private fun confirmLocal(expected: ReviewRoute) {
        check(expected == CHOOSE_BACKGROUND_RETENTION || expected == CHOOSE_LOG_LEVEL)
        ui { root ->
            check(activity.activeReviewForDeviceTest() == expected) { "Refusing to confirm a different dialog" }
            val action = root.required<View>(R.id.dialog_confirm)
            check(action.isEnabled && action.performClick()) { "No local setting confirm action" }
        }
    }

    private fun cancel(): Unit = click(R.id.dialog_cancel)

    private fun click(id: Int) = ui { root ->
        val control = root.required<View>(id)
        val name = activity.resources.getResourceEntryName(id)
        check(control.isEnabled) { "Control $name is disabled" }
        val toggle = control as? CompoundButton
        val before = toggle?.isChecked
        val handled = control.performClick()

        check(handled || (toggle != null && toggle.isChecked != before)) { "Control $name did not handle click" }
    }

    private fun clickList(id: Int, position: Int) {
        ui { it.required<ListView>(id).setSelection(position) }
        waitFor("Visible log file row") {
            ui { root ->
                val list = root.required<ListView>(id)
                val index = position - list.firstVisiblePosition
                val child = list.getChildAt(index) ?: return@ui false
                list.performItemClick(child, position, checkNotNull(list.adapter).getItemId(position))
            }
        }
    }

    private fun shown(id: Int): Boolean = ui { it.required<View>(id).isShown }
    private fun enabled(id: Int): Boolean = ui { it.required<View>(id).isEnabled }
    private fun checked(id: Int): Boolean = ui { it.required<CompoundButton>(id).isChecked }
    private fun text(id: Int): String = ui { it.required<TextView>(id).text.toString() }
    private fun listCount(id: Int): Int = ui { it.required<ListView>(id).adapter?.count ?: 0 }
    private fun blocked(id: Int): Boolean = ui { root ->
        val control: View? = root.findViewById(id)
        control == null || !control.isEnabled || !control.isShown
    }

    private fun waitFor(description: String, check: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + WAIT_MS
        do {
            if (check()) return
            SystemClock.sleep(POLL_MS)
        } while (SystemClock.elapsedRealtime() < deadline)
        error("Timed out: $description")
    }

    private fun <T> ui(block: (View) -> T): T {
        var result: Result<T>? = null
        onMain { result = runCatching { block(checkNotNull(activity.surfaceForDeviceTest())) } }
        return checkNotNull(result).getOrThrow()
    }

    private inline fun <reified T : View> View.required(id: Int): T {
        val found: View? = findViewById(id)
        return checkNotNull(found as? T) { "Expected control ${resources.getResourceEntryName(id)}" }
    }

    private fun SharedPreferences.Editor.restoreText(key: String, value: String?): SharedPreferences.Editor =
        if (value == null) remove(key) else putString(key, value)

    private companion object {
        const val BOOT = "launch_at_boot"
        const val RETENTION = "background_retention"
        const val PAGE_SIZE = 40
        const val WAIT_MS = 9_000L
        const val POLL_MS = 80L
    }
}
