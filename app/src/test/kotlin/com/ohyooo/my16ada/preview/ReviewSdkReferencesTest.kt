package com.ohyooo.my16ada.preview

import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.sdk.CatalogMeasurement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

internal class ReviewSdkReferencesTest {
    @Test fun everyRouteDeclaresItsSource() {
        for (page in ReviewCatalog.pages) {
            val sources = page.dataSources
            assertTrue(page.id.name, sources.appOwned || sources.sdk.isNotEmpty())
        }
    }

    @Test fun derivedLayoutsReuseSourceButDifferentMeasurementsDoNot() {
        assertSame(sources(DRIVING_SIGNALS), sources(DRIVING_SIGNALS_CACHED))
        assertSame(sources(TRIP_A_DETAILS), sources(SECOND_TRIP_A_RECORD))
        assertEquals(CatalogMeasurement.IG_VOLTAGE, sources(MEASURE_BATTERY_VOLTAGE).measurement)
        assertEquals(CatalogMeasurement.MAIN_BOARD_TEMPERATURE, sources(MEASURE_BATTERY_TEMPERATURE).measurement)
    }

    @Test fun onlyMatchingSdkChannelsBelongToVehiclePages() {
        assertTrue(sources(DRIVING_SIGNALS).acceptsReading("vehicle.cpu.229.callback"))
        assertFalse(sources(DRIVING_SIGNALS).acceptsReading("vehicle.cpu.2290.callback"))
        assertFalse(sources(DRIVING_SIGNALS).acceptsReading("hu.wifi.enabled"))
        assertTrue(sources(DRIVING_SIGNALS).acceptsReading("vehicle.mitsubishi.100.callback.1.gear"))
        assertTrue(sources(DRIVING_SIGNALS).acceptsReading("vehicle.mitsubishi.103.左"))
        assertTrue(sources(POWER_AND_TEMPERATURES).acceptsReading("hu.unit.8.event.1"))
        assertTrue(sources(VEHICLE_RECORDS).acceptsReading("database.connection"))
        assertFalse(sources(VEHICLE_RECORDS).acceptsReading("database.VehicleInfoManager.6"))
    }

    @Test fun appOnlyActionsDeclareNoSdkReadingScopeOrMeasurement() {
        for (id in listOf(APP_UPDATE, LOG_FILES, CLEAR_DRIVING_RECORDS, ENABLE_ROOT_PERMISSION, STEP_FM_UP, CAMERA_LINK_SETTINGS)) {
            assertTrue(sources(id).appOwned)
            assertTrue(sources(id).sdk.isEmpty())
            assertNull(sources(id).measurement)
            assertFalse(sources(id).acceptsReading("vehicle.cpu.229"))
        }
    }

    @Test fun cameraPagesUseCameraAndTurnSignalReadings() {
        for (id in listOf(CAMERA_OVERVIEW, CAMERA_PREVIEW)) {
            val source = sources(id)
            assertTrue(source.appOwned)
            assertEquals(setOf(SdkReference.CAMERA_STATUS), source.sdk)
            assertNull(source.measurement)
            assertTrue(source.acceptsReading("hu.camera.13.0.cameraState"))
            assertTrue(source.acceptsReading("hu.unit.31.0"))
            assertTrue(source.acceptsReading("vehicle.cpu.229.callback.156"))
            assertFalse(source.acceptsReading("vehicle.cpu.229.callback.1560"))
            assertFalse(source.acceptsReading("vehicle.cpu.229.callback"))
        }
    }

    private fun sources(id: ReviewRoute): ReviewDataSources = ReviewCatalog.byId.getValue(id).dataSources
}
