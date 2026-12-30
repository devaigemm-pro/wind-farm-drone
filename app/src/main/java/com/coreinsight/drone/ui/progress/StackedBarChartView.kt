package com.coreinsight.drone.ui.progress

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** Gráfico 2: ítems hechos por día, barras apiladas por campaña (esquinas superiores redondeadas). */
class StackedBarChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : BaseChartView(context, attrs) {

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val columnPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF1F4F2.toInt() }
    private val barPath = Path()
    private val rect = RectF()

    override val skipZeroInTooltip: Boolean get() = true

    override fun xFor(i: Int, n: Int, left: Float, right: Float): Float {
        val slot = (right - left) / n
        return left + slot * i + slot / 2
    }

    override fun formatValue(v: Double): String =
        if (v % 1.0 == 0.0) v.toInt().toString() else "%.1f".format(v)

    override fun headerRow(i: Int): TooltipRow? {
        val total = series.sumOf { it.values.getOrElse(i) { 0.0 } }
        return TooltipRow(null, "Total: ${formatValue(total)}")
    }

    override fun drawPlot(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float) {
        val n = days.size
        val totals = DoubleArray(n) { i -> series.sumOf { it.values.getOrElse(i) { 0.0 } } }
        val maxRaw = totals.maxOrNull() ?: 0.0
        val maxValue = niceMax(maxRaw)

        val step = maxValue / 4
        val ticks = (0..4).map { k ->
            val v = step * k
            v to (if (v % 1.0 == 0.0) v.toInt().toString() else "%.1f".format(v))
        }
        drawYGrid(canvas, left, top, right, bottom, ticks, maxValue)

        val slot = (right - left) / n
        val barW = max(dp(2f), min(slot * 0.62f, dp(28f)))
        val focus = highlighted
        val h = bottom - top
        for (i in 0 until n) {
            val cx = xFor(i, n, left, right)
            if (i == selectedIndex) {
                rect.set(cx - slot / 2, top, cx + slot / 2, bottom)
                canvas.drawRoundRect(rect, dp(6f), dp(6f), columnPaint)
            }
            val topIdx = series.indexOfLast { it.values.getOrElse(i) { 0.0 } > 0.0 }
            var acc = 0.0
            series.forEachIndexed { k, s ->
                val v = s.values.getOrElse(i) { 0.0 }
                if (v <= 0.0) return@forEachIndexed
                val y0 = bottom - (acc / maxValue).toFloat() * h * progress
                val y1 = bottom - ((acc + v) / maxValue).toFloat() * h * progress
                acc += v
                val alpha = if (focus != null && s.name != focus) 0x33 else 0xFF
                barPaint.color = colorAlpha(s.color, alpha)
                if (k == topIdx && y0 - y1 > 0f) {
                    val r = min(min(dp(5f), barW / 2), y0 - y1)
                    barPath.reset()
                    rect.set(cx - barW / 2, y1, cx + barW / 2, y0)
                    barPath.addRoundRect(rect, floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f), Path.Direction.CW)
                    canvas.drawPath(barPath, barPaint)
                } else {
                    canvas.drawRect(cx - barW / 2, y1, cx + barW / 2, y0, barPaint)
                }
            }
        }
    }

    /** Smallest "nice" max >= v divisible by 4 so the 4 grid steps are integers. */
    private fun niceMax(v: Double): Double {
        if (v <= 0.0) return 4.0
        return ceil(v / 4.0) * 4.0
    }
}
