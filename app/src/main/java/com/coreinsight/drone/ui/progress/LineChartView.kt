package com.coreinsight.drone.ui.progress

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import java.util.Locale

/** Gráfico 1: avance acumulado (%) por día, una línea suavizada por serie. Eje Y fijo 0–100. */
class LineChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : BaseChartView(context, attrs) {

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pointPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val path = Path()
    private val fillPath = Path()

    override fun xFor(i: Int, n: Int, left: Float, right: Float): Float =
        if (n <= 1) (left + right) / 2 else left + i * (right - left) / (n - 1)

    override fun formatValue(v: Double): String = String.format(ES, "%.1f%%", v)

    private fun yFor(v: Double, top: Float, bottom: Float): Float =
        bottom - (v.coerceIn(0.0, 100.0) / 100.0).toFloat() * (bottom - top)

    /** Series that gets the gradient fill. */
    private fun fillSeries(): ChartSeries? =
        series.firstOrNull { it.name == highlighted }
            ?: series.firstOrNull { it.name == TOTAL_NAME }
            ?: series.singleOrNull()

    /** Smooth (monotone-safe: horizontal tangents) path through the series points. */
    private fun buildPath(s: ChartSeries, left: Float, right: Float, top: Float, bottom: Float) {
        val n = days.size
        path.reset()
        var px = 0f
        var py = 0f
        s.values.forEachIndexed { i, v ->
            val x = xFor(i, n, left, right)
            val y = yFor(v, top, bottom)
            if (i == 0) path.moveTo(x, y) else {
                val mx = (px + x) / 2
                path.cubicTo(mx, py, mx, y, x, y)
            }
            px = x; py = y
        }
    }

    override fun drawPlot(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float) {
        val ticks = listOf(0.0, 25.0, 50.0, 75.0, 100.0).map { it to "${it.toInt()}%" }
        drawYGrid(canvas, left, top, right, bottom, ticks, 100.0)

        val n = days.size
        val focus = highlighted
        val fill = fillSeries()
        val ordered = series.sortedBy {
            when {
                it.name == focus -> 2
                it.name == TOTAL_NAME -> 1
                else -> 0
            }
        }

        // Left-to-right reveal.
        canvas.save()
        canvas.clipRect(left - dp(6f), top - dp(6f), left - dp(6f) + (right - left + dp(12f)) * progress, bottom + dp(6f))
        for (s in ordered) {
            if (s.values.isEmpty()) continue
            val isTotal = s.name == TOTAL_NAME
            val isFocus = s.name == focus
            val dim = focus != null && !isFocus
            val alpha = if (dim) (if (isTotal) 0x66 else 0x33) else 0xFF
            linePaint.color = colorAlpha(s.color, alpha)
            linePaint.strokeWidth = dp(
                when {
                    isFocus -> 3f
                    isTotal -> 3.5f
                    dim -> 1.25f
                    else -> 1.75f
                }
            )
            buildPath(s, left, right, top, bottom)
            if (s === fill) {
                fillPath.set(path)
                fillPath.lineTo(xFor(s.values.size - 1, n, left, right), bottom)
                fillPath.lineTo(xFor(0, n, left, right), bottom)
                fillPath.close()
                fillPaint.shader = LinearGradient(
                    0f, top, 0f, bottom,
                    colorAlpha(s.color, 0x55), colorAlpha(s.color, 0x00), Shader.TileMode.CLAMP
                )
                canvas.drawPath(fillPath, fillPaint)
            }
            canvas.drawPath(path, linePaint)

            // End point dot for emphasized series (and the only visible point when there is 1 day).
            if (n == 1 || (!dim && (isTotal || isFocus || series.size == 1))) {
                pointPaint.color = colorAlpha(s.color, alpha)
                val last = s.values.size - 1
                canvas.drawCircle(
                    xFor(last, n, left, right), yFor(s.values[last], top, bottom),
                    dp(if (n == 1) 3f else 3.5f), pointPaint
                )
            }
        }
        canvas.restore()
    }

    override fun drawMarkers(canvas: Canvas, i: Int, x: Float, top: Float, bottom: Float) {
        val focus = highlighted
        for (s in series) {
            if (focus != null && s.name != focus) continue
            val v = s.values.getOrNull(i) ?: continue
            val y = yFor(v, top, bottom)
            canvas.drawCircle(x, y, dp(5f), haloPaint)
            pointPaint.color = s.color
            canvas.drawCircle(x, y, dp(3.5f), pointPaint)
        }
    }

    companion object {
        const val TOTAL_NAME = "Total"
        private val ES = Locale("es")
    }
}
