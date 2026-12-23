package com.ohyooo.my16ada.preview

import com.ohyooo.my16ada.R
import android.content.Context
import android.graphics.Paint
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.TextView
import kotlin.math.max


public class DriveReadoutRow public constructor(context: Context, attrs: AttributeSet?) : ViewGroup(context, attrs) {
    private val sizing = Paint()
    private val metrics = Paint.FontMetricsInt()
    private val unitGap = resources.getDimensionPixelSize(R.dimen.drive_home_readout_gap)
    private lateinit var value: TextView
    private var unit: TextView? = null
    private var preferredSize = 0
    private var preferredUnitSize = 0
    private var rowBaseline = 0
    private var blockHeight = 0

    protected override fun onFinishInflate(): Unit {
        super.onFinishInflate()
        value = getChildAt(0) as TextView
        unit = getChildAt(1) as? TextView
        preferredSize = value.textSize.toInt()
        preferredUnitSize = unit?.textSize?.toInt() ?: 0
    }

    protected override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int): Unit {
        val availableWidth = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
        val availableHeight = (MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom).coerceAtLeast(0)
        val widthBounded = MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED


        val canFit = widthBounded && MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY &&
            availableWidth > 0 && availableHeight > 0
        val suffix = unit?.takeUnless { it.visibility == GONE }

        suffix?.let {
            if (canFit) fit(it, preferredUnitSize, availableWidth / 2, availableHeight)
            it.measure(if (widthBounded) atMost(availableWidth) else unspecified(), unspecified())
        }
        val suffixWidth = suffix?.let { it.measuredWidth + unitGap } ?: 0
        val suffixBaseline = suffix?.baseline?.coerceAtLeast(0) ?: 0
        val suffixBelow = (suffix?.measuredHeight ?: 0) - suffixBaseline
        val valueWidth = (availableWidth - suffixWidth).coerceAtLeast(0)
        if (canFit) fit(value, preferredSize, valueWidth, availableHeight, suffixBaseline, suffixBelow)
        value.measure(if (widthBounded) atMost(valueWidth) else unspecified(), unspecified())
        rowBaseline = max(value.baseline, suffixBaseline)
        blockHeight = rowBaseline + max(value.measuredHeight - value.baseline, suffixBelow)
        setMeasuredDimension(
            resolveSize(value.measuredWidth + suffixWidth + paddingLeft + paddingRight, widthMeasureSpec),
            resolveSize(blockHeight + paddingTop + paddingBottom, heightMeasureSpec),
        )
    }

    private fun fit(view: TextView, preferred: Int, width: Int, height: Int, otherAscent: Int = 0, otherDescent: Int = 0) {
        sizing.set(view.paint)
        val text = view.text.toString()
        fun fits(size: Int): Boolean {
            sizing.textSize = size.toFloat()
            sizing.getFontMetricsInt(metrics)
            val above = -(if (view.includeFontPadding) metrics.top else metrics.ascent)
            val below = if (view.includeFontPadding) metrics.bottom else metrics.descent
            return sizing.measureText(text) <= width && max(above, otherAscent) + max(below, otherDescent) <= height
        }

        var low = 1
        var high = preferred.coerceAtLeast(1)
        if (fits(high)) low = high

        while (low < high) {
            val next = (low + high + 1) / 2
            if (fits(next)) low = next else high = next - 1
        }
        if (view.textSize != low.toFloat()) view.setTextSize(TypedValue.COMPLEX_UNIT_PX, low.toFloat())
    }

    protected override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int): Unit {
        val suffix = unit?.takeUnless { it.visibility == GONE }
        val extra = suffix?.let { it.measuredWidth + unitGap } ?: 0
        val width = right - left - paddingLeft - paddingRight
        val centered = value.gravity and Gravity.HORIZONTAL_GRAVITY_MASK == Gravity.CENTER_HORIZONTAL
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val blockLeft = paddingLeft + when {
            centered -> (width - value.measuredWidth - extra) / 2
            rtl -> width - value.measuredWidth - extra
            else -> 0
        }
        val blockTop = paddingTop + ((bottom - top - paddingTop - paddingBottom - blockHeight) / 2).coerceAtLeast(0)
        fun place(view: TextView, start: Int) {
            val y = blockTop + rowBaseline - view.baseline
            view.layout(start, y, start + view.measuredWidth, y + view.measuredHeight)
        }
        place(value, blockLeft + if (rtl) extra else 0)
        suffix?.let { place(it, if (rtl) blockLeft else blockLeft + value.measuredWidth + unitGap) }
    }

    private fun atMost(size: Int) = MeasureSpec.makeMeasureSpec(size, MeasureSpec.AT_MOST)
    private fun unspecified() = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
}
