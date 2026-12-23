package com.ohyooo.my16ada.preview

import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.Reading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

public class DriveLiveValuesTest {
    @Test
    public fun uncalibratedCabinCodeIsNotDisplayedAsTemperature(): Unit {
        val raw = reading(DRIVE_CABIN_TEMPERATURE, "53", DataState.OK)
        val display = cabinTemperature(mapOf(raw.id to raw))
        assertNull(display.text)
        assertNull(display.unit)
        assertEquals(R.string.drive_live_cabin_scale_unknown, display.noteId)
    }

    @Test
    public fun decodedSettingKeepsOemTextWithoutGuessingTheScale(): Unit {
        val row = reading(DRIVE_SET_TEMPERATURE, "23.5", DataState.CACHED)
        val display = row.decodedTemperatureSetting()
        assertEquals("23.5", display.text)
        assertEquals(DataState.CACHED, display.state)
        assertNull(display.unit)
        assertEquals(R.string.drive_live_temperature_scale_unknown, display.noteId)
        assertEquals("°F", row.copy(value = "70", unit = "°F").decodedTemperatureSetting().unit)
        assertNull(row.copy(value = "NaN").decodedTemperatureSetting().text)
    }

    @Test
    public fun decodedExtremesAreSettingsNotTemperatures(): Unit {
        val high = reading(DRIVE_SET_TEMPERATURE, "Hi", DataState.CACHED).copy(unit = "°C")
        assertEquals("Hi", high.decodedTemperatureSetting().text)
        assertNull(high.decodedTemperatureSetting().unit)
        assertEquals(R.string.drive_live_temperature_setting, high.decodedTemperatureSetting().noteId)
    }

    @Test
    public fun matchingValuesDoNotSubstituteForASharedOemCallbackReceipt(): Unit {
        val setting = reading(DRIVE_SET_TEMPERATURE, "23.5", DataState.OK)
        val result = reading(setting.id.substringBeforeLast('.') + ".result", "0", DataState.OK)
        val display = setTemperature(mapOf(setting.id to setting, result.id to result))
        assertNull(display.text)
        assertEquals(R.string.drive_live_setting_unproven, display.noteId)
    }

    @Test
    public fun aNewerPermissionDenialKeepsTheSettingHidden(): Unit {
        val setting = reading(DRIVE_SET_TEMPERATURE, "23.5", DataState.CACHED)
        val denied = reading("vehicle.air.connection", null, DataState.DENIED).copy(observedAtMillis = 2)
        val display = setTemperature(mapOf(setting.id to setting, denied.id to denied))
        assertNull(display.text)
        assertEquals(DataState.DENIED, display.state)
    }

    private fun reading(id: String, value: String?, state: DataState) =
        Reading(id, "read", "test", value, state = state, source = "test", observedAtMillis = 1)
}
