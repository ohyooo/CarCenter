package com.ohyooo.my16ada.preview

import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.preview.ReviewRoute.*


internal enum class ReviewRoute {
    DRIVING_OVERVIEW,
    VEHICLE_OVERVIEW,
    DRIVING_SIGNALS,
    CLIMATE_STATUS,
    POWER_AND_TEMPERATURES,
    LIGHTING_AND_PARKING,
    CAMERA_OVERVIEW,
    CAMERA_PREVIEW,
    TRIP_OVERVIEW,
    TRIP_A_HISTORY,
    TRIP_A_DETAILS,
    FM_RADIO,
    DIGITAL_RADIO,
    MEDIA_AUDIO,
    AUDIO_SETTINGS,
    VEHICLE_MORE,
    TRIP_MORE,
    AUDIO_MORE,
    HEAD_UNIT_MORE,
    VEHICLE_MORE_DETAIL,
    TRIP_MORE_DETAIL,
    AUDIO_MORE_DETAIL,
    HEAD_UNIT_MORE_DETAIL,
    SETTINGS,
    VEHICLE_CONNECTION,
    STARTUP_AND_BACKGROUND,
    PERMISSIONS_AND_LOCATION,
    CAMERA_LINK_SETTINGS,
    LOCATION_DETAILS,
    HEAD_UNIT_INFORMATION,
    APP_UPDATE,
    NETWORK_AND_AUDIO,
    WIFI_DETAILS,
    BLUETOOTH_DETAILS,
    DISPLAY_AND_FACTORY_SERVICES,
    SYSTEM_RESOURCES,
    SENSORS_AND_PERIPHERALS,
    VEHICLE_RECORDS,
    AUTHORIZED_VEHICLE_RECORDS,
    DEVELOPER_TOOLS,
    READ_ONLY_CHECK,
    INTERFACE_CATALOG,
    INTERFACE_DETAILS,
    LOG_OVERVIEW,
    LOG_FILES,
    LOG_UPLOAD_RESULTS,
    SYSTEM_STATISTICS,
    DRIVING_RECORD_HISTORY,
    DRIVING_RECORD_DETAILS,
    DRIVING_RECORD_METRICS,
    DRIVING_RECORD_EVENTS,
    DRIVING_RECORD_ROUTE,
    DRIVING_RECORD_PRIVACY,
    DISCONNECT_VEHICLE,
    MEASURE_BATTERY_VOLTAGE,
    STEP_FM_UP,
    CHOOSE_BACKGROUND_RETENTION,
    ENABLE_ROOT_PERMISSION,
    CONFIRM_APP_UPDATE,
    CHOOSE_LOG_LEVEL,
    CONFIRM_LOG_UPLOAD,
    LOG_UPLOAD_FAILURE,
    CONFIRM_EXIT,
    EXPORT_DRIVING_ROUTE,
    CLEAR_DRIVING_RECORDS,
    DRIVING_DISCONNECTED,
    DRIVING_CONNECTING,
    DRIVING_WAITING_FOR_TREND,
    DRIVING_TEMPERATURE_FALLBACK,
    DRIVING_TEMPERATURES_UNAVAILABLE,
    DRIVING_DISTANCE_INTERRUPTED,
    VEHICLE_CONNECTION_IN_PROGRESS,
    TRIP_A_HISTORY_EMPTY,
    TRIP_VALUES_UNAVAILABLE,
    TRIP_A_DETAILS_UNAVAILABLE,
    DRIVING_SIGNALS_CACHED,
    FM_FREQUENCY_CACHED,
    POWER_READING_ERROR,
    LOCATION_PERMISSION_DENIED,
    DRIVING_SIGNAL_UNKNOWN,
    CLIMATE_READING_PARTIAL,
    PER_WHEEL_SPEEDS,
    SYSTEM_STATISTICS_ROOT_DISABLED,
    FM_READ_ONLY,
    FM_OTHER_AUDIO_SOURCE,
    APP_UPDATE_DOWNLOADING,
    MEASURE_BATTERY_TEMPERATURE,
    STEP_FM_DOWN,
    RETRY_LOG_UPLOAD,
    SECOND_TRIP_A_RECORD,
    THIRD_TRIP_A_RECORD,
    SECOND_DRIVING_RECORD,
    THIRD_DRIVING_RECORD,
}

internal enum class ReviewGroup(val label: Int) {
    ALL(R.string.shell_category_all),
    DRIVE(R.string.shell_category_drive),
    TRIP(R.string.shell_category_trip),
    SETTINGS(R.string.shell_category_settings),
    DEV(R.string.shell_category_dev),
    RECORD(R.string.shell_category_record),
    MODAL(R.string.shell_category_modal),
    STATE(R.string.shell_category_state)
}

internal data class ReviewPage(
    val id: ReviewRoute,
    val layout: Int,
    val title: Int,
    val group: ReviewGroup,
    val parent: ReviewRoute?,
    val base: ReviewRoute = id,
    val inMenu: Boolean = true,
) {
    val dataSources: ReviewDataSources get() = ReviewDataSources.forRoute(id, base)
}

internal object ReviewCatalog {
    private fun screen(id: ReviewRoute, layout: Int, title: Int, group: ReviewGroup, parent: ReviewRoute? = null): ReviewPage =
        ReviewPage(id, layout, title, group, parent)

    private val screens = listOf(
        screen(DRIVING_OVERVIEW, R.layout.screen_driving_overview, R.string.review_title_driving_overview, ReviewGroup.DRIVE),
        screen(VEHICLE_OVERVIEW, R.layout.screen_vehicle_overview, R.string.review_title_vehicle_overview, ReviewGroup.DRIVE),
        screen(DRIVING_SIGNALS, R.layout.screen_driving_signals, R.string.review_title_driving_signals, ReviewGroup.DRIVE, VEHICLE_OVERVIEW),
        screen(CLIMATE_STATUS, R.layout.screen_climate_status, R.string.review_title_climate_status, ReviewGroup.DRIVE, VEHICLE_OVERVIEW),
        screen(POWER_AND_TEMPERATURES, R.layout.screen_power_and_temperatures, R.string.review_title_power_and_temperatures, ReviewGroup.DRIVE, VEHICLE_OVERVIEW),
        screen(LIGHTING_AND_PARKING, R.layout.screen_lighting_and_parking, R.string.review_title_lighting_and_parking, ReviewGroup.DRIVE, VEHICLE_OVERVIEW),
        screen(CAMERA_OVERVIEW, R.layout.screen_camera_overview, R.string.camera_overview_title, ReviewGroup.DRIVE),
        screen(CAMERA_PREVIEW, R.layout.screen_camera_preview, R.string.camera_parked_preview, ReviewGroup.DRIVE, CAMERA_OVERVIEW),
        screen(TRIP_OVERVIEW, R.layout.screen_trip_overview, R.string.review_title_trip_overview, ReviewGroup.TRIP),
        screen(TRIP_A_HISTORY, R.layout.screen_trip_a_history, R.string.review_title_trip_a_history, ReviewGroup.TRIP, TRIP_OVERVIEW),
        screen(TRIP_A_DETAILS, R.layout.screen_trip_a_details, R.string.review_title_trip_a_details, ReviewGroup.TRIP, TRIP_A_HISTORY),
        screen(FM_RADIO, R.layout.screen_fm_radio, R.string.review_title_fm_radio, ReviewGroup.TRIP),
        screen(DIGITAL_RADIO, R.layout.screen_interface_catalog, R.string.directory_digital_radio, ReviewGroup.TRIP, FM_RADIO),
        screen(MEDIA_AUDIO, R.layout.screen_interface_catalog, R.string.directory_media_audio, ReviewGroup.TRIP, FM_RADIO),
        screen(AUDIO_SETTINGS, R.layout.screen_interface_catalog, R.string.directory_audio_settings, ReviewGroup.TRIP, FM_RADIO),
        screen(VEHICLE_MORE, R.layout.screen_interface_catalog, R.string.directory_vehicle_more, ReviewGroup.DRIVE, VEHICLE_OVERVIEW),
        screen(TRIP_MORE, R.layout.screen_interface_catalog, R.string.directory_trip_more, ReviewGroup.TRIP, TRIP_OVERVIEW),
        screen(AUDIO_MORE, R.layout.screen_interface_catalog, R.string.directory_audio_more, ReviewGroup.TRIP, FM_RADIO),
        screen(HEAD_UNIT_MORE, R.layout.screen_interface_catalog, R.string.directory_head_unit_more, ReviewGroup.SETTINGS, HEAD_UNIT_INFORMATION),
        screen(VEHICLE_MORE_DETAIL, R.layout.screen_interface_details, R.string.directory_heading_details, ReviewGroup.DRIVE, VEHICLE_MORE).copy(inMenu = false),
        screen(TRIP_MORE_DETAIL, R.layout.screen_interface_details, R.string.directory_heading_details, ReviewGroup.TRIP, TRIP_MORE).copy(inMenu = false),
        screen(AUDIO_MORE_DETAIL, R.layout.screen_interface_details, R.string.directory_heading_details, ReviewGroup.TRIP, AUDIO_MORE).copy(inMenu = false),
        screen(HEAD_UNIT_MORE_DETAIL, R.layout.screen_interface_details, R.string.directory_heading_details, ReviewGroup.SETTINGS, HEAD_UNIT_MORE).copy(inMenu = false),
        screen(SETTINGS, R.layout.screen_settings, R.string.review_title_settings, ReviewGroup.SETTINGS),
        screen(VEHICLE_CONNECTION, R.layout.screen_vehicle_connection, R.string.review_title_vehicle_connection, ReviewGroup.SETTINGS, SETTINGS),
        screen(STARTUP_AND_BACKGROUND, R.layout.screen_startup_and_background, R.string.review_title_startup_and_background, ReviewGroup.SETTINGS, SETTINGS),
        screen(PERMISSIONS_AND_LOCATION, R.layout.screen_permissions_and_location, R.string.review_title_permissions_and_location, ReviewGroup.SETTINGS, SETTINGS),
        screen(CAMERA_LINK_SETTINGS, R.layout.screen_camera_link_settings, R.string.review_title_camera_link_settings, ReviewGroup.SETTINGS, SETTINGS),
        screen(LOCATION_DETAILS, R.layout.screen_location_details, R.string.review_title_location_details, ReviewGroup.SETTINGS, PERMISSIONS_AND_LOCATION),
        screen(HEAD_UNIT_INFORMATION, R.layout.screen_head_unit_information, R.string.review_title_head_unit_information, ReviewGroup.SETTINGS, SETTINGS),
        screen(APP_UPDATE, R.layout.screen_app_update, R.string.review_title_app_update, ReviewGroup.SETTINGS, SETTINGS),
        screen(NETWORK_AND_AUDIO, R.layout.screen_network_and_audio, R.string.review_title_network_and_audio, ReviewGroup.SETTINGS, HEAD_UNIT_INFORMATION),
        screen(WIFI_DETAILS, R.layout.screen_connection_details, R.string.st_wifi_details, ReviewGroup.SETTINGS, NETWORK_AND_AUDIO),
        screen(BLUETOOTH_DETAILS, R.layout.screen_connection_details, R.string.st_bluetooth_details, ReviewGroup.SETTINGS, NETWORK_AND_AUDIO),
        screen(DISPLAY_AND_FACTORY_SERVICES, R.layout.screen_display_and_factory_services, R.string.review_title_display_and_factory_services, ReviewGroup.SETTINGS, HEAD_UNIT_INFORMATION),
        screen(SYSTEM_RESOURCES, R.layout.screen_system_resources, R.string.review_title_system_resources, ReviewGroup.SETTINGS, HEAD_UNIT_INFORMATION),
        screen(SENSORS_AND_PERIPHERALS, R.layout.screen_sensors_and_peripherals, R.string.review_title_sensors_and_peripherals, ReviewGroup.SETTINGS, HEAD_UNIT_INFORMATION),
        screen(VEHICLE_RECORDS, R.layout.screen_vehicle_records, R.string.review_title_vehicle_records, ReviewGroup.SETTINGS, HEAD_UNIT_INFORMATION),
        screen(AUTHORIZED_VEHICLE_RECORDS, R.layout.screen_authorized_vehicle_records, R.string.review_title_authorized_vehicle_records, ReviewGroup.SETTINGS, VEHICLE_RECORDS),
        screen(DEVELOPER_TOOLS, R.layout.screen_developer_tools, R.string.review_title_developer_tools, ReviewGroup.DEV, SETTINGS),
        screen(READ_ONLY_CHECK, R.layout.screen_read_only_check, R.string.review_title_read_only_check, ReviewGroup.DEV, DEVELOPER_TOOLS),
        screen(INTERFACE_CATALOG, R.layout.screen_interface_catalog, R.string.review_title_interface_catalog, ReviewGroup.DEV, DEVELOPER_TOOLS),
        screen(INTERFACE_DETAILS, R.layout.screen_interface_details, R.string.review_title_interface_details, ReviewGroup.DEV, INTERFACE_CATALOG),
        screen(LOG_OVERVIEW, R.layout.screen_log_overview, R.string.review_title_log_overview, ReviewGroup.DEV, DEVELOPER_TOOLS),
        screen(LOG_FILES, R.layout.screen_log_files, R.string.review_title_log_files, ReviewGroup.DEV, LOG_OVERVIEW),
        screen(LOG_UPLOAD_RESULTS, R.layout.screen_log_upload_results, R.string.review_title_log_upload_results, ReviewGroup.DEV, LOG_FILES),
        screen(SYSTEM_STATISTICS, R.layout.screen_system_statistics, R.string.review_title_system_statistics, ReviewGroup.DEV, DEVELOPER_TOOLS),
        screen(DRIVING_RECORD_HISTORY, R.layout.screen_driving_record_history, R.string.review_title_driving_record_history, ReviewGroup.RECORD, TRIP_OVERVIEW),
        screen(DRIVING_RECORD_DETAILS, R.layout.screen_driving_record_details, R.string.review_title_driving_record_details, ReviewGroup.RECORD, DRIVING_RECORD_HISTORY),
        screen(DRIVING_RECORD_METRICS, R.layout.screen_driving_record_metrics, R.string.review_title_driving_record_metrics, ReviewGroup.RECORD, DRIVING_RECORD_DETAILS),
        screen(DRIVING_RECORD_EVENTS, R.layout.screen_driving_record_events, R.string.review_title_driving_record_events, ReviewGroup.RECORD, DRIVING_RECORD_DETAILS),
        screen(DRIVING_RECORD_ROUTE, R.layout.screen_driving_record_route, R.string.review_title_driving_record_route, ReviewGroup.RECORD, DRIVING_RECORD_DETAILS),
        screen(DRIVING_RECORD_PRIVACY, R.layout.screen_driving_record_privacy, R.string.review_title_driving_record_privacy, ReviewGroup.RECORD, PERMISSIONS_AND_LOCATION),
        screen(DISCONNECT_VEHICLE, R.layout.dialog_confirmation, R.string.review_title_disconnect_vehicle, ReviewGroup.MODAL, VEHICLE_CONNECTION),
        screen(MEASURE_BATTERY_VOLTAGE, R.layout.dialog_confirmation, R.string.review_title_measure_battery_voltage, ReviewGroup.MODAL, POWER_AND_TEMPERATURES),
        screen(STEP_FM_UP, R.layout.dialog_confirmation, R.string.review_title_step_fm_up, ReviewGroup.MODAL, FM_RADIO),
        screen(CHOOSE_BACKGROUND_RETENTION, R.layout.dialog_choose_background_retention, R.string.review_title_choose_background_retention, ReviewGroup.MODAL, STARTUP_AND_BACKGROUND),
        screen(ENABLE_ROOT_PERMISSION, R.layout.dialog_confirmation, R.string.review_title_enable_root_permission, ReviewGroup.MODAL, PERMISSIONS_AND_LOCATION),
        screen(CONFIRM_APP_UPDATE, R.layout.dialog_confirmation, R.string.review_title_confirm_app_update, ReviewGroup.MODAL, APP_UPDATE),
        screen(CHOOSE_LOG_LEVEL, R.layout.dialog_choose_log_level, R.string.review_title_choose_log_level, ReviewGroup.MODAL, LOG_OVERVIEW),
        screen(CONFIRM_LOG_UPLOAD, R.layout.dialog_confirm_log_upload, R.string.review_title_confirm_log_upload, ReviewGroup.MODAL, LOG_FILES),
        screen(LOG_UPLOAD_FAILURE, R.layout.dialog_log_upload_failure, R.string.review_title_log_upload_failure, ReviewGroup.MODAL, LOG_UPLOAD_RESULTS),
        screen(CONFIRM_EXIT, R.layout.dialog_confirmation, R.string.review_title_confirm_exit, ReviewGroup.MODAL, SETTINGS),
        screen(EXPORT_DRIVING_ROUTE, R.layout.dialog_export_driving_route, R.string.review_title_export_driving_route, ReviewGroup.MODAL, DRIVING_RECORD_ROUTE),
        screen(CLEAR_DRIVING_RECORDS, R.layout.dialog_clear_driving_records, R.string.review_title_clear_driving_records, ReviewGroup.MODAL, DRIVING_RECORD_PRIVACY),
    )

    private val originals = screens.associateBy { it.id }
    private fun state(id: ReviewRoute, base: ReviewRoute, title: Int, layout: Int? = null, inMenu: Boolean = true): ReviewPage {
        val page = originals.getValue(base)
        return ReviewPage(id, layout ?: page.layout, title, ReviewGroup.STATE, page.parent, base, inMenu)
    }

    private val variants = listOf(
        state(DRIVING_DISCONNECTED, DRIVING_OVERVIEW, R.string.review_title_driving_disconnected),
        state(DRIVING_CONNECTING, DRIVING_OVERVIEW, R.string.review_title_driving_connecting),
        state(DRIVING_WAITING_FOR_TREND, DRIVING_OVERVIEW, R.string.review_title_driving_waiting_for_trend),
        state(DRIVING_TEMPERATURE_FALLBACK, DRIVING_OVERVIEW, R.string.review_title_driving_temperature_fallback),
        state(DRIVING_TEMPERATURES_UNAVAILABLE, DRIVING_OVERVIEW, R.string.review_title_driving_temperatures_unavailable),
        state(DRIVING_DISTANCE_INTERRUPTED, DRIVING_OVERVIEW, R.string.review_title_driving_distance_interrupted),
        state(VEHICLE_CONNECTION_IN_PROGRESS, VEHICLE_CONNECTION, R.string.review_title_vehicle_connection_in_progress),
        state(TRIP_A_HISTORY_EMPTY, TRIP_A_HISTORY, R.string.review_title_trip_a_history_empty),
        state(TRIP_VALUES_UNAVAILABLE, TRIP_OVERVIEW, R.string.review_title_trip_values_unavailable),
        state(TRIP_A_DETAILS_UNAVAILABLE, TRIP_A_DETAILS, R.string.review_title_trip_a_details_unavailable),
        state(DRIVING_SIGNALS_CACHED, DRIVING_SIGNALS, R.string.review_title_driving_signals_cached),
        state(FM_FREQUENCY_CACHED, FM_RADIO, R.string.review_title_fm_frequency_cached),
        state(POWER_READING_ERROR, POWER_AND_TEMPERATURES, R.string.review_title_power_reading_error),
        state(LOCATION_PERMISSION_DENIED, LOCATION_DETAILS, R.string.review_title_location_permission_denied, R.layout.screen_location_permission_denied),
        state(DRIVING_SIGNAL_UNKNOWN, DRIVING_SIGNALS, R.string.review_title_driving_signal_unknown),
        state(CLIMATE_READING_PARTIAL, CLIMATE_STATUS, R.string.review_title_climate_reading_partial),
        state(PER_WHEEL_SPEEDS, DRIVING_SIGNALS, R.string.review_title_per_wheel_speeds),
        state(SYSTEM_STATISTICS_ROOT_DISABLED, SYSTEM_STATISTICS, R.string.dev_root_locked_title),
        state(FM_READ_ONLY, FM_RADIO, R.string.review_title_fm_read_only),
        state(FM_OTHER_AUDIO_SOURCE, FM_RADIO, R.string.review_title_fm_other_audio_source),
        state(APP_UPDATE_DOWNLOADING, APP_UPDATE, R.string.review_title_app_update_downloading),
        state(MEASURE_BATTERY_TEMPERATURE, MEASURE_BATTERY_VOLTAGE, R.string.review_title_measure_battery_temperature),
        state(STEP_FM_DOWN, STEP_FM_UP, R.string.review_title_step_fm_down),
        state(RETRY_LOG_UPLOAD, CONFIRM_LOG_UPLOAD, R.string.review_title_retry_log_upload),
        state(SECOND_TRIP_A_RECORD, TRIP_A_DETAILS, R.string.review_title_second_trip_a_record, inMenu = false),
        state(THIRD_TRIP_A_RECORD, TRIP_A_DETAILS, R.string.review_title_third_trip_a_record, inMenu = false),
        state(SECOND_DRIVING_RECORD, DRIVING_RECORD_DETAILS, R.string.review_title_second_driving_record, inMenu = false),
        state(THIRD_DRIVING_RECORD, DRIVING_RECORD_DETAILS, R.string.review_title_third_driving_record, inMenu = false),
    )

    val pages: List<ReviewPage> = screens + variants
    val byId: Map<ReviewRoute, ReviewPage> = pages.associateBy { it.id }

    val rootIds: Set<ReviewRoute> = railDestinations.mapTo(linkedSetOf(), RailDestination::route)

    private val routesByName = ReviewRoute.entries.associateBy { it.name }
    fun routeNamed(name: String?): ReviewRoute? = routesByName[name]

    fun isDialog(page: ReviewPage): Boolean = originals.getValue(page.base).group == ReviewGroup.MODAL
    fun rootOf(page: ReviewPage): ReviewRoute {
        var p = originals.getValue(page.base)
        while (p.id !in rootIds && p.parent != null) p = originals.getValue(requireNotNull(p.parent))
        return p.id
    }
}
