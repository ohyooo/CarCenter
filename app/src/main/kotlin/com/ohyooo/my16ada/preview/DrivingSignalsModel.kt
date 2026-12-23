package com.ohyooo.my16ada.preview

import com.ohyooo.my16ada.R.string as Copy
import com.ohyooo.my16ada.preview.ReviewRoute.DRIVING_SIGNALS_CACHED
import com.ohyooo.my16ada.preview.ReviewRoute.DRIVING_SIGNAL_UNKNOWN
import com.ohyooo.my16ada.preview.ReviewRoute.PER_WHEEL_SPEEDS

internal enum class Signal(val title: Int, val hasSpeedUnit: Boolean = false) {
    SHIFT(Copy.drive_shift),
    WHEEL_SPEED(Copy.drive_wheel, hasSpeedUnit = true),
    PARK_POSITION(Copy.drive_park_pos),
    REVERSE(Copy.drive_reverse),
    SPEED(Copy.drive_speed, hasSpeedUnit = true),
    IGNITION(Copy.drive_ignition),
    PARK_BRAKE(Copy.drive_park_brake),
    TURN_INDICATORS(Copy.drive_turn),
}

internal enum class SignalGroup(val primary: Signal? = null, val secondary: Signal? = null) {
    SHIFT_AND_WHEEL(Signal.SHIFT, Signal.WHEEL_SPEED),
    PARK_AND_REVERSE(Signal.PARK_POSITION, Signal.REVERSE),
    SPEED_AND_IGNITION(Signal.SPEED, Signal.IGNITION),
    PARK_BRAKE_AND_TURN(Signal.PARK_BRAKE, Signal.TURN_INDICATORS),
    WHEEL_LOCATIONS,
}

internal enum class SignalNote(val text: Int) {
    UNREAD(Copy.drive_not_read),
    UNRECOGNIZED(Copy.drive_unknown_field),
    PERMISSION_UNKNOWN(Copy.drive_not_confirmed),
    CACHED(Copy.drive_speed_history),
}


internal class DrivingSignalsModel(private val page: ReviewRoute) {
    val valuePlaceholder: Int get() = Copy.drive_dash

    val groups: List<SignalGroup> = SignalGroup.entries.filter { group ->
        when (group) {
            SignalGroup.PARK_AND_REVERSE -> page != DRIVING_SIGNAL_UNKNOWN
            SignalGroup.WHEEL_LOCATIONS -> page == PER_WHEEL_SPEEDS
            else -> true
        }
    }

    val initialPosition: Int? = when (page) {
        DRIVING_SIGNALS_CACHED -> groups.indexOf(SignalGroup.SPEED_AND_IGNITION)
        PER_WHEEL_SPEEDS -> groups.indexOf(SignalGroup.WHEEL_LOCATIONS)
        else -> null
    }

    fun secondary(group: SignalGroup): Signal? =
        if (group == SignalGroup.SHIFT_AND_WHEEL && page == PER_WHEEL_SPEEDS) null else group.secondary

    fun note(signal: Signal): SignalNote = when {
        page == DRIVING_SIGNALS_CACHED && signal == Signal.SPEED -> SignalNote.CACHED
        page == DRIVING_SIGNAL_UNKNOWN && signal == Signal.SHIFT -> SignalNote.UNRECOGNIZED
        page == DRIVING_SIGNAL_UNKNOWN && signal == Signal.WHEEL_SPEED -> SignalNote.PERMISSION_UNKNOWN
        else -> SignalNote.UNREAD
    }
}
