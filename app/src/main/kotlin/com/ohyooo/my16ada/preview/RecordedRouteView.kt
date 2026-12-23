package com.ohyooo.my16ada.preview

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import com.ohyooo.my16ada.R
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min


public class RecordedRouteView(context: Context, attrs: AttributeSet) : View(context, attrs) {
    private var points: List<RecordedFix> = emptyList()
    private val existing = Path()
    private var x = FloatArray(0)
    private var y = FloatArray(0)
    private var position = 0
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = resources.displayMetrics.density * 2f }
    @Suppress("DEPRECATION")
    private val accent = resources.getColor(R.color.md_theme_primary)
    @Suppress("DEPRECATION")
    private val line = resources.getColor(R.color.md_theme_outline)

    internal fun readings(result: List<RecordedFix>) {
        if (points === result) return
        points = result
        position = 0
        project()
    }

    internal fun position(index: Int) {
        if (position == index) return
        position = index
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int): Unit = project()

    private fun project() {
        existing.reset()
        val series = points
        x = FloatArray(series.size)
        y = FloatArray(series.size)
        if (series.isEmpty() || width <= 0 || height <= 0) { invalidate(); return }
        val origin = series.first()
        val longitudeScale = max(0.000_001, cos(Math.toRadians(origin.latitude)))
        val east = DoubleArray(series.size) { index ->
            val delta = series[index].longitude - origin.longitude
            val adjusted = if (delta > 180) delta - 360 else if (delta < -180) delta + 360 else delta
            adjusted * longitudeScale
        }
        val south = DoubleArray(series.size) { origin.latitude - series[it].latitude }
        val left = east.minOrNull() ?: return
        val right = east.maxOrNull() ?: return
        val top = south.minOrNull() ?: return
        val bottom = south.maxOrNull() ?: return
        val pad = 12f * resources.displayMetrics.density
        val scale = min((width - pad * 2).coerceAtLeast(1f) / max(right - left, 0.000_001),
            (height - pad * 2).coerceAtLeast(1f) / max(bottom - top, 0.000_001))
        val centerX = (left + right) / 2
        val centerY = (top + bottom) / 2
        for (i in series.indices) {
            x[i] = (width / 2 + (east[i] - centerX) * scale).toFloat()
            y[i] = (height / 2 + (south[i] - centerY) * scale).toFloat()
            if (i == 0 || series[i].newSegment) existing.moveTo(x[i], y[i]) else existing.lineTo(x[i], y[i])
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas): Unit {
        super.onDraw(canvas)
        if (x.isEmpty()) return
        paint.color = line
        paint.style = Paint.Style.STROKE
        canvas.drawPath(existing, paint)
        paint.style = Paint.Style.FILL
        val density = resources.displayMetrics.density

        for (i in points.indices) if (i == 0 || points[i].newSegment) canvas.drawCircle(x[i], y[i], density * 2f, paint)
        paint.color = accent
        val index = position.coerceIn(x.indices)
        canvas.drawCircle(x[index], y[index], density * 4f, paint)
    }
}
