package com.coreinsight.drone.ui.progress

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.chip.ChipGroup

/**
 * Compact legend: chips (color dot + name + current value) in a horizontal scroll showing the
 * top [MAX_COLLAPSED] entries, with a "Ver todas" chip that expands to a wrapping list.
 * Tapping a chip selects it (callback [onSelect]); tapping again clears the selection.
 */
class SeriesLegendView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    data class Entry(val name: String, val color: Int, val valueText: String)

    var onSelect: ((String?) -> Unit)? = null

    private var entries: List<Entry> = emptyList()
    private var expanded = false
    private var selected: String? = null

    private val scroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
    }
    private val rowGroup = ChipGroup(context).apply {
        isSingleLine = true
        chipSpacingHorizontal = dp(6)
    }
    private val flowGroup = ChipGroup(context).apply {
        chipSpacingHorizontal = dp(6)
        chipSpacingVertical = dp(6)
        visibility = GONE
    }

    init {
        orientation = VERTICAL
        scroll.addView(rowGroup, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(flowGroup, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    fun setEntries(list: List<Entry>) {
        entries = list
        expanded = false
        if (selected != null && list.none { it.name == selected }) selected = null
        rebuild()
    }

    private fun rebuild() {
        rowGroup.removeAllViews()
        flowGroup.removeAllViews()
        visibility = if (entries.isEmpty()) GONE else VISIBLE
        val needMore = entries.size > MAX_COLLAPSED
        if (expanded && needMore) {
            scroll.visibility = GONE
            flowGroup.visibility = VISIBLE
            entries.forEach { flowGroup.addView(chip(it)) }
            flowGroup.addView(moreChip("Ver menos"))
        } else {
            scroll.visibility = VISIBLE
            flowGroup.visibility = GONE
            entries.take(MAX_COLLAPSED).forEach { rowGroup.addView(chip(it)) }
            if (needMore) rowGroup.addView(moreChip("Ver todas (${entries.size})"))
        }
    }

    private fun chipBackground(fill: Int, stroke: Int) = GradientDrawable().apply {
        cornerRadius = dp(16).toFloat()
        setColor(fill)
        setStroke(dp(1), stroke)
    }

    private fun chip(e: Entry): View {
        val isSel = selected == e.name
        return LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(34)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = if (isSel) chipBackground(colorAlpha(e.color, 0x26), e.color)
            else chipBackground(0xFFF4F6F5.toInt(), 0xFFD5DBD7.toInt())
            alpha = if (selected != null && !isSel) 0.5f else 1f

            addView(View(context).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(e.color) }
            }, LayoutParams(dp(8), dp(8)))
            addView(TextView(context).apply {
                text = e.name
                textSize = 12f
                setTextColor(0xFF151A17.toInt())
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = dp(130)
            }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6) })
            addView(TextView(context).apply {
                text = e.valueText
                textSize = 12f
                setTextColor(0xFF5A6560.toInt())
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6) })

            setOnClickListener {
                selected = if (selected == e.name) null else e.name
                rebuild()
                onSelect?.invoke(selected)
            }
        }
    }

    private fun moreChip(label: String): View = TextView(context).apply {
        text = label
        textSize = 12f
        gravity = Gravity.CENTER
        minimumHeight = dp(34)
        setTextColor(0xFF3F7D58.toInt())
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(dp(12), dp(6), dp(12), dp(6))
        background = chipBackground(0x00FFFFFF, 0xFF3F7D58.toInt())
        setOnClickListener {
            expanded = !expanded
            rebuild()
        }
    }

    private companion object {
        const val MAX_COLLAPSED = 5
    }
}
