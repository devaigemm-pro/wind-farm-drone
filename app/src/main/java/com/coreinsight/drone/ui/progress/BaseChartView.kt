package com.coreinsight.drone.ui.progress

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.max

data class ChartSeries(val name: String, val color: Int, val values: List<Double>)

/** One line of the touch tooltip. [color] null = no color dot. */
data class TooltipRow(val color: Int?, val text: String)

internal fun colorAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha shl 24)

/**
 * Shared Canvas plumbing for the dashboard charts (no chart library in the project):
 * dashed faint grid, discreet axis labels, entry animation, touch marker + tooltip and
 * series highlight. The legend lives in [SeriesLegendView].
 */
abstract class BaseChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    protected val density = resources.displayMetrics.density
    protected fun dp(v: Float) = v * density

    protected var days: List<LocalDate> = emptyList()
    protected var series: List<ChartSeries> = emptyList()

    /** Name of the emphasized series (others are dimmed); null = none. */
    var highlighted: String? = null
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    /** Entry animation progress 0..1. */
    protected var progress = 1f
    protected var selectedIndex = -1

    private val textColor = 0xFF7A857F.toInt()
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE6EBE8.toInt(); strokeWidth = dp(1f); style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(dp(3f), dp(4f)), 0f)
    }
    private val baselinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFD5DBD7.toInt(); strokeWidth = dp(1f); style = Paint.Style.STROKE
    }
    protected val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textColor; textSize = dp(10f)
    }
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textColor; textSize = dp(12f); textAlign = Paint.Align.CENTER
    }
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF9AA5A0.toInt(); strokeWidth = dp(1f); style = Paint.Style.STROKE
    }
    private val tipBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF2151A17.toInt() }
    private val tipTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt(); textSize = dp(11f)
    }
    private val tipHeaderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFB9C3BE.toInt(); textSize = dp(10.5f); typeface = Typeface.DEFAULT_BOLD
    }
    private val tipDotPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val dateFmt = DateTimeFormatter.ofPattern("dd/MM")
    private val fullDateFmt = DateTimeFormatter.ofPattern("dd/MM/yyyy")

    protected val plotHeight get() = dp(190f)
    protected val padLeft get() = dp(36f)
    protected val padRight get() = dp(12f)
    protected val padBottom get() = dp(22f)
    protected val padTop get() = dp(10f)

    private var animator: ValueAnimator? = null
    private var downX = 0f
    private var downY = 0f
    private var indexOnDown = -1
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    fun setData(days: List<LocalDate>, series: List<ChartSeries>) {
        this.days = days
        this.series = series
        selectedIndex = -1
        if (highlighted != null && series.none { it.name == highlighted }) highlighted = null
        animator?.cancel()
        if (days.isEmpty() || series.isEmpty()) {
            progress = 1f
        } else {
            progress = 0f
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 650
                interpolator = DecelerateInterpolator()
                addUpdateListener { progress = it.animatedValue as Float; invalidate() }
                start()
            }
        }
        requestLayout()
        invalidate()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        progress = 1f
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, (padTop + plotHeight + padBottom).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (days.isEmpty() || series.isEmpty()) {
            canvas.drawText("Sin datos", width / 2f, height / 2f, emptyPaint)
            return
        }
        val left = padLeft
        val right = width - padRight
        val top = padTop
        val bottom = top + plotHeight
        drawPlot(canvas, left, top, right, bottom)
        drawXLabels(canvas, left, right, bottom)
        drawTooltip(canvas, left, top, right, bottom)
    }

    protected abstract fun drawPlot(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float)

    /** X center of day [i]. Subclasses with bars use the same slot centers. */
    protected abstract fun xFor(i: Int, n: Int, left: Float, right: Float): Float

    protected abstract fun formatValue(v: Double): String

    /** Extra marker drawing (dots) at day [i], x already resolved. */
    protected open fun drawMarkers(canvas: Canvas, i: Int, x: Float, top: Float, bottom: Float) = Unit

    protected open fun headerRow(i: Int): TooltipRow? = null
    protected open val skipZeroInTooltip: Boolean get() = false

    /** Draws dashed horizontal grid lines + Y labels for [ticks] (value → label). */
    protected fun drawYGrid(
        canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float,
        ticks: List<Pair<Double, String>>, maxValue: Double
    ) {
        labelPaint.textAlign = Paint.Align.RIGHT
        for ((v, label) in ticks) {
            val y = bottom - (v / maxValue).toFloat() * (bottom - top)
            canvas.drawLine(left, y, right, y, if (v == 0.0) baselinePaint else gridPaint)
            canvas.drawText(label, left - dp(6f), y + dp(3f), labelPaint)
        }
    }

    private fun drawXLabels(canvas: Canvas, left: Float, right: Float, bottom: Float) {
        labelPaint.textAlign = Paint.Align.CENTER
        val n = days.size
        val count = minOf(n, 5)
        if (count == 0) return
        val indices = if (count == 1) listOf(0) else (0 until count).map { it * (n - 1) / (count - 1) }.distinct()
        for (i in indices) {
            val x = xFor(i, n, left, right)
            val label = days[i].format(dateFmt)
            val half = labelPaint.measureText(label) / 2
            val cx = x.coerceIn(left + half - dp(4f), right - half + dp(4f))
            canvas.drawText(label, cx, bottom + dp(15f), labelPaint)
        }
    }

    // ───────────── Tooltip ─────────────

    private fun shortName(s: String) = if (s.length > 20) s.take(19) + "…" else s

    private fun buildRows(i: Int): List<TooltipRow> {
        val rows = ArrayList<TooltipRow>()
        headerRow(i)?.let(rows::add)
        val focus = highlighted
        val candidates = series
            .filter { focus == null || it.name == focus }
            .map { it to it.values.getOrElse(i) { 0.0 } }
            .filter { !(skipZeroInTooltip && it.second <= 0.0) }
            .sortedWith(
                compareByDescending<Pair<ChartSeries, Double>> { it.first.name == LineChartView.TOTAL_NAME }
                    .thenByDescending { it.second }
            )
        candidates.take(MAX_TOOLTIP_ROWS).forEach {
            rows += TooltipRow(it.first.color, "${shortName(it.first.name)}: ${formatValue(it.second)}")
        }
        if (candidates.size > MAX_TOOLTIP_ROWS) {
            rows += TooltipRow(null, "+${candidates.size - MAX_TOOLTIP_ROWS} más")
        }
        return rows
    }

    private fun drawTooltip(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float) {
        val i = selectedIndex
        if (i !in days.indices) return
        val x = xFor(i, days.size, left, right)
        canvas.drawLine(x, top, x, bottom, guidePaint)
        drawMarkers(canvas, i, x, top, bottom)

        val header = days[i].format(fullDateFmt)
        val rows = buildRows(i)
        val padH = dp(8f)
        val lineH = dp(15f)
        val dotR = dp(3.5f)
        val dotSpace = dotR * 2 + dp(5f)
        var textW = tipHeaderPaint.measureText(header)
        rows.forEach { textW = max(textW, tipTextPaint.measureText(it.text) + if (it.color != null) dotSpace else 0f) }
        val boxW = textW + padH * 2
        val boxH = padH * 2 - dp(2f) + lineH * (rows.size + 1)
        var bx = x + dp(10f)
        if (bx + boxW > width - dp(2f)) bx = x - dp(10f) - boxW
        bx = max(dp(2f), bx)
        val by = top
        canvas.drawRoundRect(bx, by, bx + boxW, by + boxH, dp(8f), dp(8f), tipBgPaint)
        var y = by + padH + dp(6f)
        canvas.drawText(header, bx + padH, y, tipHeaderPaint)
        for (row in rows) {
            y += lineH
            var tx = bx + padH
            row.color?.let {
                tipDotPaint.color = it
                canvas.drawCircle(tx + dotR, y - dp(3.5f), dotR, tipDotPaint)
                tx += dotSpace
            }
            canvas.drawText(row.text, tx, y, tipTextPaint)
        }
    }

    // ───────────── Touch ─────────────

    private fun selectAt(x: Float) {
        val n = days.size
        if (n == 0) return
        val left = padLeft
        val right = width - padRight
        var best = 0
        var bestD = Float.MAX_VALUE
        for (i in 0 until n) {
            val d = abs(xFor(i, n, left, right) - x)
            if (d < bestD) { bestD = d; best = i }
        }
        if (best != selectedIndex) {
            selectedIndex = best
            invalidate()
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (days.isEmpty() || series.isEmpty()) return super.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y
                indexOnDown = selectedIndex
                parent?.requestDisallowInterceptTouchEvent(true)
                selectAt(e.x)
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = abs(e.y - downY)
                if (dy > slop && dy > abs(e.x - downX)) {
                    // Vertical gesture: let the page scroll.
                    parent?.requestDisallowInterceptTouchEvent(false)
                } else {
                    selectAt(e.x)
                }
            }
            MotionEvent.ACTION_UP -> {
                val tap = abs(e.x - downX) < slop && abs(e.y - downY) < slop
                if (tap && selectedIndex == indexOnDown) {
                    selectedIndex = -1
                    invalidate()
                }
                performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                selectedIndex = -1
                invalidate()
            }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private companion object {
        const val MAX_TOOLTIP_ROWS = 6
    }
}
