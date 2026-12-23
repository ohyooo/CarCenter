package com.ohyooo.my16ada.preview

import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.Reading
import java.io.StringWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal class DrivingRecordTest {
    @Test fun refusesAppConstructedAndCachedGear() {
        val unproven = Reading(DRIVE_GEAR, "Gear", "Vehicle", "N (4)", observedAtMillis = 3_000L)
        assertNull(recordedGear(unproven, 100, 100))
        assertNull(recordedGear(unproven.copy(state = DataState.CACHED), 100, 100))
        assertNull(recordedGear(unproven.copy(id = "vehicle.query", value = "D (8)"), 100, 100))
    }

    @Test fun exportsObservedPointsInExplicitUnjoinedSegments() {
        val out = StringWriter()
        writeDrivingGpx(out, listOf(
            RecordedFix(0.000_000_1, 1.0, 1_000, 1_000, false),
            RecordedFix(0.0, 2.0, 3_000, 3_000, false),
            RecordedFix(0.0, 3.0, 20_000, 20_000, true),
        ))
        val gpx = out.toString()
        assertEquals(2, Regex("<trkseg>").findAll(gpx).count())
        assertEquals(3, Regex("<trkpt ").findAll(gpx).count())
        assertTrue(gpx.contains("lat=\"0.00000010\""))
        assertTrue(gpx.contains("1970-01-01T00:00:20.000Z"))
        assertTrue(gpx.contains("</trkseg><trkseg><trkpt lat=\"0.0\" lon=\"3.0\""))
    }

    @Test fun refusesInvalidLocationOrMissingClock() {
        assertFalse(RecordedFix(Double.NaN, 0.0, 1_000, 1_000, true).valid())
        assertFalse(RecordedFix(91.0, 0.0, 1_000, 1_000, true).valid())
        assertFalse(RecordedFix(0.0, 181.0, 1_000, 1_000, true).valid())
        assertFalse(RecordedFix(0.0, 0.0, 0, 1_000, true).valid())
        assertFalse(RecordedFix(0.0, 0.0, 1_000, -1, true).valid())
    }

    @Test(expected = IllegalArgumentException::class) fun exportRejectsCorruptCoordinates() {
        writeDrivingGpx(StringWriter(), listOf(RecordedFix(0.0, Double.POSITIVE_INFINITY, 1_000, 0, true)))
    }
}
