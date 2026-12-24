package com.ohyooo.my16ada.preview

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ListView
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.ItemDriveGearDebugBinding
import com.ohyooo.my16ada.databinding.ItemDrivingSignalCardBinding
import com.ohyooo.my16ada.databinding.ItemDrivingSignalsPairBinding
import com.ohyooo.my16ada.databinding.ItemDrivingTurnIndicatorsBinding
import com.ohyooo.my16ada.databinding.ItemDrivingWheelLocationsBinding
import com.ohyooo.my16ada.preview.driving.GearDebug
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.Reading

internal fun bindDrivingSignals(list: ListView, page: ReviewRoute) {
    val model = DrivingSignalsModel(page)
    list.adapter = DrivingSignalsAdapter(LayoutInflater.from(list.context), model)

    model.initialPosition?.let { list.setSelectionFromTop(it, 0) }
}

internal fun renderLiveDrivingSignals(list: ListView, rows: Map<String, Reading>, gearDebug: GearDebug?) {
    val adapter = list.adapter as? DrivingSignalsAdapter ?: return
    adapter.update(list, if (rows.isEmpty() && gearDebug == null) null else liveSignalCards(rows, list.context, gearDebug))
}

private class DrivingSignalsAdapter(
    private val inflater: LayoutInflater,
    private val model: DrivingSignalsModel,
) : BaseAdapter() {
    private var live: LiveSignalCards? = null

    fun update(list: ListView, next: LiveSignalCards?) {
        if (live == next) return
        live = next

        val first = list.firstVisiblePosition
        for (offset in 0 until list.childCount) {
            val position = first + offset
            if (position !in model.groups.indices) continue
            val pair = list.getChildAt(offset).tag as? SignalPair ?: continue
            pair.bind(getItem(position), live)
        }
    }

    override fun getCount(): Int = model.groups.size
    override fun getItem(position: Int): SignalGroup = model.groups[position]
    override fun getItemId(position: Int): Long = getItem(position).ordinal.toLong()
    override fun hasStableIds(): Boolean = true
    override fun getViewTypeCount(): Int = 2
    override fun getItemViewType(position: Int): Int = if (getItem(position) == SignalGroup.WHEEL_LOCATIONS) 1 else 0

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val group = getItem(position)
        if (group == SignalGroup.WHEEL_LOCATIONS) {
            return convertView ?: ItemDrivingWheelLocationsBinding.inflate(inflater, parent, false).root
        }
        val row = convertView?.tag as? SignalPair
            ?: SignalPair(ItemDrivingSignalsPairBinding.inflate(inflater, parent, false), model)
        row.bind(group, live)
        return row.root
    }
}

private class SignalPair(binding: ItemDrivingSignalsPairBinding, private val model: DrivingSignalsModel) {
    val root: View = binding.root
    private val primary = SignalCard(binding.primarySignal, model)
    private val secondary = SignalCard(binding.secondarySignal, model)

    init {
        root.tag = this
    }

    fun bind(group: SignalGroup, live: LiveSignalCards?) {
        primary.bind(group.primary, live)
        secondary.bind(model.secondary(group), live)
    }
}

private class SignalCard(private val binding: ItemDrivingSignalCardBinding, private val model: DrivingSignalsModel) {
    private var directions: ItemDrivingTurnIndicatorsBinding? = null
    private var driveline: ItemDriveGearDebugBinding? = null
    private var previousSignal: Signal? = null
    private var previousValue: DriveValue? = null
    private var previousLeft: DriveValue? = null
    private var previousRight: DriveValue? = null
    private var previousDebug: GearDebug? = null

    init {
        binding.signalValue.setText(model.valuePlaceholder)
    }

    fun bind(signal: Signal?, live: LiveSignalCards?): Unit = with(binding) {
        val isTurn = signal == Signal.TURN_INDICATORS
        val value = live?.values?.get(signal)
        val left = live?.left.takeIf { isTurn }
        val right = live?.right.takeIf { isTurn }
        val debug = live?.gearDebug.takeIf { signal == Signal.SPEED }
        if (signal != null && previousSignal == signal && previousValue == value &&
            previousLeft == left && previousRight == right && previousDebug == debug &&
            (isTurn || value != null || live == null)) return@with
        previousSignal = signal
        previousValue = value
        previousLeft = left
        previousRight = right
        previousDebug = debug
        root.visibility = if (signal == null) View.GONE else View.VISIBLE
        if (signal == null) return@with

        val context = root.context
        signalTitle.setDriveText(context.getText(signal.title))
        signalReading.visibility = if (isTurn) View.GONE else View.VISIBLE
        if (isTurn && directions == null) directions = ItemDrivingTurnIndicatorsBinding.bind(turnIndicatorsStub.inflate())
        directions?.root?.visibility = if (isTurn) View.VISIBLE else View.GONE
        if (debug != null && driveline == null) driveline = ItemDriveGearDebugBinding.bind(driveGearDebugStub.inflate())
        driveline?.root?.visibility = if (debug == null) View.GONE else View.VISIBLE
        if (debug != null) checkNotNull(driveline).render(debug)
        val cached = if (isTurn) {
            val dir = checkNotNull(directions)
            if (left == null || right == null) {
                dir.driveTurnLeft.setDriveText(context.getText(R.string.drive_left_turn_placeholder))
                dir.driveTurnRight.setDriveText(context.getText(R.string.drive_right_turn_placeholder))
                signalState.setDriveText(context.getText(model.note(signal).text))
                false
            } else {
                dir.driveTurnLeft.setDriveText(context.getString(R.string.drive_live_turn_left, left.current(context)))
                dir.driveTurnRight.setDriveText(context.getString(R.string.drive_live_turn_right, right.current(context)))
                val leftNote = left.annotation(context)
                val rightNote = right.annotation(context)
                signalState.setDriveText(if (leftNote == rightNote) leftNote else
                    context.getString(R.string.drive_live_turn_state,
                        context.getString(R.string.drive_live_turn_left, leftNote),
                        context.getString(R.string.drive_live_turn_right, rightNote)))
                left.state == DataState.CACHED || right.state == DataState.CACHED
            }
        } else if (value != null) {
            signalValue.setDriveValue(value, signalUnit, signalState)
            value.state == DataState.CACHED
        } else {
            signalValue.setDriveText(context.getText(model.valuePlaceholder))
            signalUnit.setDriveUnit(context.getString(R.string.drive_kph).takeIf { signal.hasSpeedUnit })
            val note = model.note(signal)
            signalState.setDriveText(context.getText(note.text))
            note == SignalNote.CACHED
        }
        @Suppress("DEPRECATION")
        val color = root.resources.getColor(
            if (cached) R.color.md_theme_onTertiaryContainer else R.color.md_theme_onSurfaceVariant
        )
        signalState.setTextColor(color)
    }
}

private fun ItemDriveGearDebugBinding.render(debug: GearDebug) {
    val context = root.context
    fun readout(value: DriveValue): CharSequence = when {
        value.state == DataState.OK && value.text != null -> context.getString(R.string.drive_live_value_unit, value.text, value.unit)
        value.state == DataState.CACHED && value.text != null -> value.annotation(context)
        else -> context.getString(R.string.drive_gear_debug_missing, value.annotation(context))
    }
    driveDebugRpm.setDriveText(context.getString(R.string.drive_gear_debug_rpm, readout(debug.rpm)))
    driveDebugFuel.setDriveText(context.getString(R.string.drive_gear_debug_fuel, readout(debug.fuel)))
    driveDebugEstimate.visibility = if (debug.enabled) View.VISIBLE else View.GONE
    driveDebugEstimate.setDriveText(debug.gear?.let { context.getString(R.string.drive_gear_debug_value, it) }
        ?: context.getText(R.string.drive_gear_debug_placeholder))
    driveDebugState.setDriveText(context.getText(debug.status))
}
