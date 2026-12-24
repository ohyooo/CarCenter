package com.ohyooo.my16ada.preview

import android.text.format.DateFormat
import android.view.View
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.R.string as Copy
import com.ohyooo.my16ada.databinding.ScreenClimateStatusBinding
import com.ohyooo.my16ada.databinding.ScreenDrivingOverviewBinding
import com.ohyooo.my16ada.databinding.ScreenDrivingSignalsBinding
import com.ohyooo.my16ada.databinding.ScreenLightingAndParkingBinding
import com.ohyooo.my16ada.databinding.ScreenPowerAndTemperaturesBinding
import com.ohyooo.my16ada.databinding.ScreenVehicleOverviewBinding
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.preview.driving.GearDebug
import com.ohyooo.my16ada.preview.session.ConnectionPhase
import com.ohyooo.my16ada.preview.session.ConnectionUi
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.Reading


internal fun bindDrivePreview(root: View, page: ReviewRoute, navigate: (ReviewRoute) -> Unit): (() -> Boolean)? {
    when (ReviewCatalog.byId.getValue(page).base) {
        DRIVING_OVERVIEW -> root.driveBinding(ScreenDrivingOverviewBinding::bind).render(page)
        VEHICLE_OVERVIEW -> with(ScreenVehicleOverviewBinding.bind(root)) {
            driveOpenSignals.setOnClickListener { navigate(DRIVING_SIGNALS) }
            driveOpenClimate.setOnClickListener { navigate(CLIMATE_STATUS) }
            driveOpenPower.setOnClickListener { navigate(POWER_AND_TEMPERATURES) }
            driveOpenLighting.setOnClickListener { navigate(LIGHTING_AND_PARKING) }
        }
        DRIVING_SIGNALS -> bindDrivingSignals(root.driveBinding(ScreenDrivingSignalsBinding::bind).root, page)
        CLIMATE_STATUS -> root.driveBinding(ScreenClimateStatusBinding::bind).render(page == CLIMATE_READING_PARTIAL)
        POWER_AND_TEMPERATURES -> root.driveBinding(ScreenPowerAndTemperaturesBinding::bind).render(page == POWER_READING_ERROR)
        LIGHTING_AND_PARKING -> root.driveBinding(ScreenLightingAndParkingBinding::bind).render()
        else -> Unit
    }
    return null
}


internal fun bindLiveDrive(root: View, route: ReviewRoute, rows: Map<String, Reading>, gearDebug: GearDebug?, connection: ConnectionUi) {
    val base = ReviewCatalog.byId.getValue(route).base

    if (rows.isEmpty() && route != base) return
    when (base) {
        DRIVING_OVERVIEW -> root.driveBinding(ScreenDrivingOverviewBinding::bind).renderLive(rows, gearDebug, connection)
        DRIVING_SIGNALS -> renderLiveDrivingSignals(root.driveBinding(ScreenDrivingSignalsBinding::bind).root, rows, gearDebug)
        CLIMATE_STATUS -> root.driveBinding(ScreenClimateStatusBinding::bind).renderLive(rows)
        POWER_AND_TEMPERATURES -> root.driveBinding(ScreenPowerAndTemperaturesBinding::bind).renderLive(rows)
        LIGHTING_AND_PARKING -> root.driveBinding(ScreenLightingAndParkingBinding::bind).renderLive(rows)
        else -> Unit
    }
}

private inline fun <reified T> View.driveBinding(create: (View) -> T): T =
    (getTag(R.id.drive_live_binding) as? T) ?: create(this).also { setTag(R.id.drive_live_binding, it) }

private fun ScreenDrivingOverviewBinding.renderLive(rows: Map<String, Reading>, gearDebug: GearDebug?, connection: ConnectionUi) {
    val context = root.context
    val phase = connection.phase
    val note = when (phase) {
        ConnectionPhase.OFFLINE -> Copy.drive_after_connect
        ConnectionPhase.CONNECTING -> Copy.drive_connecting
        ConnectionPhase.FAILED -> Copy.live_session_failed
        ConnectionPhase.LOCATION_ACCESS_LOST -> Copy.live_session_location_denied
        else -> Copy.drive_waiting
    }
    val dash = context.getText(Copy.drive_dash)
    val gear = overviewGear(rows, context)
    driveGearHeading.setDriveText(context.getText(when {
        gear.noteId != Copy.drive_live_shift_callback -> Copy.drive_live_gear_heading
        gear.text == "R" -> Copy.drive_live_reverse_heading
        else -> Copy.drive_live_shift_heading
    }))
    driveLiveGear.setDriveText(gear.text ?: dash)
    driveGearReason.setDriveText(if (gear.state == DataState.CACHED && gear.text != null)
        context.getString(Copy.drive_live_gear_cache, context.getText(gear.noteId)) else gear.annotation(context))
    driveEstimatedGear.show(gearDebug?.enabled == true && gear.text != "R" &&
        gearDebug.status != Copy.drive_gear_debug_reverse)
    driveEstimatedGear.setDriveText(gearDebug?.gear?.let { context.getString(Copy.drive_gear_debug_value, it) }
        ?: context.getText(Copy.drive_gear_debug_placeholder))
    driveConnectingProgress.show(phase == ConnectionPhase.CONNECTING)
    driveSessionDistance.setDriveText(dash)
    driveSessionDistanceUnit.setDriveUnit(null)


    driveSessionDistanceNote.setDriveText(context.getText(
        if (phase == ConnectionPhase.RECEIVING) Copy.drive_live_distance_unproven else note))
    driveSessionElapsed.setDriveText(dash)
    driveSessionElapsedUnit.setDriveUnit(null)
    driveSessionElapsedNote.setDriveText(context.getText(note))


    val showTemperatures = connection.active && rows.isNotEmpty()
    driveClimateFallback.show(showTemperatures)
    driveTrendCard.show(!showTemperatures)
    driveTrendPlot.show(false)
    driveTrendAxis.show(false)
    driveTrendState.setDriveText(context.getText(if (phase == ConnectionPhase.OFFLINE) Copy.drive_no_session else note))
    if (showTemperatures) {
        driveFallbackCabin.setDriveValue(cabinTemperature(rows), driveFallbackCabinUnit, driveFallbackCabinState)
        driveFallbackSetting.setDriveValue(setTemperature(rows), driveFallbackSettingUnit, driveFallbackSettingState)
    }
}

private fun ScreenClimateStatusBinding.renderLive(rows: Map<String, Reading>) {
    val context = root.context
    driveSetTemp.setDriveValue(setTemperature(rows), driveSetTempUnit, driveSetTempState)
    driveCabinTemp.setDriveValue(cabinTemperature(rows), driveCabinTempUnit, driveCabinTempState)
    val fan = climateFan(rows)
    driveFan.setDriveText(if (fan.state == DataState.OK && fan.text != null) fan.text else fan.annotation(context))
    val connection = climateConnection(rows, context)
    driveHvacConnection.setDriveText(if (connection.state == DataState.OK && connection.text != null)
        connection.text else connection.annotation(context))
}

private fun ScreenPowerAndTemperaturesBinding.renderLive(rows: Map<String, Reading>) {
    val context = root.context
    val passive = rows.driveLatest(DRIVE_VOLTAGE_REPORT, "vehicle.mitsubishi.91.callback.1",
        "vehicle.mitsubishi.91.subscription", "vehicle.mitsubishi.connection").driveRaw(Copy.drive_live_unit_unknown)
    driveSupplyState.setDriveText(if (passive.state == DataState.OK && passive.text != null)
        context.getString(Copy.drive_live_supply_reading, passive.text) else passive.annotation(context))
    val voltage = rows.driveLatest(DRIVE_VOLTAGE_WINDOW, "vehicle.mitsubishi.connection")
        .driveRaw(Copy.drive_live_voltage_window)
    val temperature = rows.driveLatest(DRIVE_BOARD_TEMPERATURE, "hu.unit.8")
        .driveRaw(Copy.drive_live_temperature_raw)
    driveVoltage.setDriveValue(voltage, driveVoltageUnit, driveVoltageState, Copy.drive_not_measured)
    driveTemperature.setDriveValue(temperature, driveTemperatureUnit, driveTemperatureState, Copy.drive_not_measured)
    driveVoltageHistory.show(false)
    driveTemperatureHistory.show(false)
}

private fun ScreenLightingAndParkingBinding.renderLive(rows: Map<String, Reading>) {
    val context = root.context
    driveLightsActualLabel.setDriveText(context.getText(Copy.drive_live_illumination_report))
    val light = rows.driveLatest(DRIVE_ILLUMINATION, "vehicle.mitsubishi.89.callback.1",
        "vehicle.mitsubishi.89.subscription", "vehicle.mitsubishi.connection").driveRaw()
    driveLightsActual.setDriveText(if (light.state == DataState.OK && light.text != null)
        context.getString(Copy.drive_live_illumination_raw, light.text) else light.annotation(context))
    val parking = selectedParkingReport(rows)
    val time = parking.time
    val cached = parking.state == DataState.CACHED
    if (parking.zones > 0 && (!cached || time != null)) {
        driveParkingValue.setDriveText(context.getString(
            if (cached) Copy.drive_live_parking_cached else Copy.drive_live_parking_levels, parking.zones))
        val stamp = time?.let { DateFormat.format("yyyy-MM-dd HH:mm", it) }
        driveParkingTime.setDriveText(when {
            stamp == null -> ""
            cached -> context.getString(Copy.drive_live_parking_time_cached, stamp)
            else -> stamp
        })
    } else {
        driveParkingValue.setDriveText(DriveValue(parking.state).annotation(context))
        driveParkingTime.setDriveText("")
    }

    driveHistoryRow.show(false)
    driveHistoryDetail.show(false)
    driveEmptyHistory.show()
}

private fun View.show(visible: Boolean = true) {
    visibility = if (visible) View.VISIBLE else View.GONE
}

private fun ScreenDrivingOverviewBinding.render(page: ReviewRoute) {
    if (page == DRIVING_DISCONNECTED) return
    if (page == DRIVING_CONNECTING) {
        driveSessionDistanceNote.setText(Copy.drive_connecting)
        driveSessionElapsedNote.setText(Copy.drive_waiting)
        driveConnectingProgress.show()
        return
    }

    driveSessionElapsedNote.setText(Copy.drive_elapsed_idle)
    driveSessionDistanceNote.setText(
        if (page == DRIVING_DISTANCE_INTERRUPTED) Copy.drive_distance_interrupted else Copy.drive_distance_wait
    )
    when (page) {
        DRIVING_WAITING_FOR_TREND -> driveTrendState.setText(Copy.drive_accumulate)
        DRIVING_TEMPERATURE_FALLBACK, DRIVING_TEMPERATURES_UNAVAILABLE -> {
            driveTrendCard.show(false)
            driveClimateFallback.show()
            if (page == DRIVING_TEMPERATURE_FALLBACK) {
                driveFallbackCabinState.setText(Copy.drive_waiting)
                driveFallbackSettingState.setText(Copy.drive_waiting)
            }
        }
        else -> {
            driveTrendState.setText(Copy.drive_empty_trend)
            driveTrendPlot.show()
            driveTrendAxis.show()
        }
    }
}

private fun ScreenClimateStatusBinding.render(partial: Boolean) {
    if (!partial) return
    driveCabinTempState.setText(Copy.drive_waiting)
    driveFan.setText(Copy.drive_fan_unmapped)
}

private fun ScreenPowerAndTemperaturesBinding.render(failed: Boolean) {
    if (!failed) return
    driveVoltageState.setText(Copy.drive_no_this_sample)
    driveVoltageHistory.show()
}

private fun ScreenLightingAndParkingBinding.render() {
    driveEmptyHistory.show(false)
    driveHistoryRow.show()
    driveHistoryRow.setOnClickListener { driveHistoryDetail.show(!driveHistoryDetail.isShown) }
}
