package com.ohyooo.my16ada.preview

import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.preview.SignalGroup.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

public class DrivingSignalsModelTest {
    @Test
    public fun normalKeepsTheFourSignalPairsInOrder(): Unit {
        val model = DrivingSignalsModel(DRIVING_SIGNALS)
        assertEquals(
            listOf(SHIFT_AND_WHEEL, PARK_AND_REVERSE, SPEED_AND_IGNITION, PARK_BRAKE_AND_TURN),
            model.groups,
        )
        assertEquals(Signal.WHEEL_SPEED, model.secondary(SHIFT_AND_WHEEL))
        assertEquals(Signal.REVERSE, model.secondary(PARK_AND_REVERSE))
        assertEquals(Signal.IGNITION, model.secondary(SPEED_AND_IGNITION))
        assertEquals(Signal.TURN_INDICATORS, model.secondary(PARK_BRAKE_AND_TURN))
        assertEquals(List(Signal.entries.size) { SignalNote.UNREAD }, Signal.entries.map(model::note))
        assertNull(model.initialPosition)
    }

    @Test
    public fun unknownHidesTheIndependentPositionPairWithoutChangingOtherGroups(): Unit {
        val model = DrivingSignalsModel(DRIVING_SIGNAL_UNKNOWN)
        assertEquals(listOf(SHIFT_AND_WHEEL, SPEED_AND_IGNITION, PARK_BRAKE_AND_TURN), model.groups)
        assertEquals(Signal.WHEEL_SPEED, model.secondary(SHIFT_AND_WHEEL))
        assertEquals(SignalNote.UNRECOGNIZED, model.note(Signal.SHIFT))
        assertEquals(SignalNote.PERMISSION_UNKNOWN, model.note(Signal.WHEEL_SPEED))
        assertEquals(SignalNote.UNREAD, model.note(Signal.SPEED))
        assertNull(model.initialPosition)
    }

    @Test
    public fun cachedStartsAtRoadSpeedAndAnnotatesOnlyThatReading(): Unit {
        val model = DrivingSignalsModel(DRIVING_SIGNALS_CACHED)
        assertEquals(DrivingSignalsModel(DRIVING_SIGNALS).groups, model.groups)
        assertEquals(SPEED_AND_IGNITION, model.groups[requireNotNull(model.initialPosition)])
        for (signal in Signal.entries) {
            assertEquals(
                if (signal == Signal.SPEED) SignalNote.CACHED else SignalNote.UNREAD,
                model.note(signal),
            )
        }
    }

    @Test
    public fun perWheelAppendsAndAnchorsTheWheelMapWithoutASecondGenericWheelReading(): Unit {
        val model = DrivingSignalsModel(PER_WHEEL_SPEEDS)
        assertEquals(DrivingSignalsModel(DRIVING_SIGNALS).groups + WHEEL_LOCATIONS, model.groups)
        assertEquals(WHEEL_LOCATIONS, model.groups[requireNotNull(model.initialPosition)])
        assertEquals(Signal.SHIFT, SHIFT_AND_WHEEL.primary)
        assertNull(model.secondary(SHIFT_AND_WHEEL))
        assertEquals(SignalNote.UNREAD, model.note(Signal.WHEEL_SPEED))
    }

    @Test
    public fun stateNotesNeverBecomeTheCurrentValue(): Unit {
        val modes = listOf(DRIVING_SIGNALS, DRIVING_SIGNAL_UNKNOWN, DRIVING_SIGNALS_CACHED, PER_WHEEL_SPEEDS)
        for (route in modes) {
            val model = DrivingSignalsModel(route)
            assertEquals(R.string.drive_dash, model.valuePlaceholder)
            assertEquals(
                if (route == PER_WHEEL_SPEEDS) setOf(Signal.SPEED) else setOf(Signal.WHEEL_SPEED, Signal.SPEED),
                model.groups.flatMap { listOfNotNull(it.primary, model.secondary(it)) }
                    .filter(Signal::hasSpeedUnit).toSet(),
            )
            for (signal in Signal.entries) {
                assertNotEquals(model.note(signal).text, model.valuePlaceholder)
            }
        }
        val cached = DrivingSignalsModel(DRIVING_SIGNALS_CACHED)
        assertEquals(R.string.drive_speed_history, cached.note(Signal.SPEED).text)
    }
}
