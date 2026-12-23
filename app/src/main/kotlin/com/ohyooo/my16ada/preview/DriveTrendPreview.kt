package com.ohyooo.my16ada.preview

import com.ohyooo.my16ada.R
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View


public class DriveTrendPreview public constructor(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    @Suppress("DEPRECATION")
    private val axis = Paint().apply {
        color = resources.getColor(R.color.md_theme_outlineVariant)
        strokeWidth = resources.displayMetrics.density
    }

    protected override fun onDraw(canvas: Canvas): Unit {
        val left = paddingLeft + axis.strokeWidth
        val bottom = height - paddingBottom - axis.strokeWidth
        val right = (width - paddingRight).toFloat()
        val top = paddingTop.toFloat()
        if (right <= left || bottom <= top) return

        canvas.drawLine(left, top, left, bottom, axis)
        canvas.drawLine(left, bottom, right, bottom, axis)
    }
}
