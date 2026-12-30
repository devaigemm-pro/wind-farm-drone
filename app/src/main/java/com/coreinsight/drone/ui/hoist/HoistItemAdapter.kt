package com.coreinsight.drone.ui.hoist

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.coreinsight.drone.R
import com.coreinsight.drone.databinding.ItemHoistCertBinding
import com.coreinsight.drone.domain.model.HoistCertItem
import com.coreinsight.drone.domain.model.HoistItemType

/**
 * A row in the hoist-cert items list. Selection lives IN THE MODEL (not an external mutable
 * field) so DiffUtil drives every rebind in a single submitList — no manual notifyItemChanged
 * that could race with the async differ (lesson from repair/cleaning).
 */
data class HoistItemRow(val item: HoistCertItem, val selected: Boolean)

class HoistItemAdapter(
    // true = rendered over a dark/translucent panel (edit mode) → white text;
    // false = rendered over a light surface panel (review mode) → dark text.
    private val onDarkBackground: Boolean = true,
    // Tap on a capturable (leaf) item → navigate to it. Step/subgroup headers aren't clickable.
    private val onClick: (Int) -> Unit
) : ListAdapter<HoistItemRow, HoistItemAdapter.VH>(Diff()) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemHoistCertBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(getItem(position), position)

    inner class VH(private val b: ItemHoistCertBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(row: HoistItemRow, position: Int) {
            val item = row.item
            val ctx = b.root.context
            // Reset any residual translation (shared with swipe-free recyclers — defensive).
            b.root.translationX = 0f
            b.root.translationY = 0f

            b.tvItemLabel.text = item.itemLabel

            // Camera icon only on capturable PHOTO leaf items; hidden on headers / check / measurement.
            b.ivItemCamera.visibility =
                if (!item.isHeader && item.capturable && item.itemType == HoistItemType.PHOTO)
                    android.view.View.VISIBLE
                else android.view.View.GONE

            // ─── Step / subgroup headers (not selectable, dimmed, no badge) ───
            if (item.isHeader) {
                b.tvItemBadge.visibility = android.view.View.GONE
                b.viewItemStatus.visibility = android.view.View.INVISIBLE
                // Stepped indent so headers sit further LEFT than their children:
                // step (level 0) = 8dp, subgroup (level 1) = 20dp, leaf item = 40dp.
                val startPad = if (item.level == 1) 20.dp(ctx) else 8.dp(ctx)
                b.root.setPaddingRelative(startPad, 8.dp(ctx), 10.dp(ctx), 8.dp(ctx))
                b.root.background = ctx.getDrawable(android.R.color.transparent)
                b.root.isClickable = false
                b.root.setOnClickListener(null)
                val headerColor = if (onDarkBackground) ctx.getColor(android.R.color.white)
                    else ctx.getColor(R.color.on_surface)
                b.tvItemLabel.setTextColor(headerColor)
                // Headers in BOLD to stand out from leaf items (set explicitly to avoid
                // bold leaking from a recycled ViewHolder).
                b.tvItemLabel.setTypeface(b.tvItemLabel.typeface, android.graphics.Typeface.BOLD)
                // Steps a bit bolder/dimmer than subgroups (alpha/size kept as extra cue).
                b.tvItemLabel.alpha = if (item.level == 0) 0.75f else 0.6f
                b.tvItemLabel.textSize = if (item.level == 0) 13f else 12f
                b.root.alpha = 1.0f
                return
            }

            // ─── Leaf items (capturable / selectable) ───
            b.viewItemStatus.visibility = android.view.View.VISIBLE
            b.tvItemLabel.alpha = 1.0f
            b.tvItemLabel.textSize = 13f
            // Reset bold (a recycled ViewHolder may have been a header) → NORMAL weight.
            b.tvItemLabel.setTypeface(
                android.graphics.Typeface.create(b.tvItemLabel.typeface, android.graphics.Typeface.NORMAL),
                android.graphics.Typeface.NORMAL
            )
            // Leaf items under a step or subgroup are indented (deepest level).
            b.root.setPaddingRelative(40.dp(ctx), 8.dp(ctx), 10.dp(ctx), 8.dp(ctx))

            // Type-aware badge: Cumple/No cumple (check), value+unit (measurement), photo count (photo).
            bindBadge(item)

            val isSelected = row.selected
            val statusColor = when {
                isSelected -> R.color.status_yellow
                item.isComplete -> R.color.status_green
                else -> R.color.outline
            }
            b.viewItemStatus.setBackgroundColor(ctx.getColor(statusColor))

            if (isSelected) {
                b.root.alpha = 1.0f
                if (onDarkBackground) {
                    b.root.setBackgroundResource(R.drawable.stage_selected_bg_dark)
                    b.tvItemLabel.setTextColor(ctx.getColor(android.R.color.white))
                } else {
                    b.root.setBackgroundResource(R.drawable.stage_selected_bg)
                    b.tvItemLabel.setTextColor(ctx.getColor(R.color.on_primary_container))
                }
            } else {
                b.root.setBackgroundResource(0)
                b.root.background = ctx.getDrawable(android.R.color.transparent)
                if (onDarkBackground) {
                    b.tvItemLabel.setTextColor(ctx.getColor(android.R.color.white))
                    b.root.alpha = 0.85f
                } else {
                    b.tvItemLabel.setTextColor(ctx.getColor(R.color.on_surface))
                    b.root.alpha = 1.0f
                }
            }

            b.root.isClickable = true
            b.root.setOnClickListener { onClick(position) }
        }

        private fun bindBadge(item: HoistCertItem) {
            val ctx = b.root.context
            when (item.itemType) {
                HoistItemType.CHECK -> {
                    when (item.passed) {
                        true -> {
                            b.tvItemBadge.visibility = android.view.View.VISIBLE
                            b.tvItemBadge.text = "Cumple"
                            b.tvItemBadge.setBackgroundResource(R.drawable.badge_count)
                            b.tvItemBadge.backgroundTintList =
                                ctx.getColorStateList(R.color.status_green)
                        }
                        false -> {
                            b.tvItemBadge.visibility = android.view.View.VISIBLE
                            b.tvItemBadge.text = "No cumple"
                            b.tvItemBadge.setBackgroundResource(R.drawable.badge_count)
                            b.tvItemBadge.backgroundTintList =
                                ctx.getColorStateList(R.color.status_red)
                        }
                        null -> b.tvItemBadge.visibility = android.view.View.GONE
                    }
                }
                HoistItemType.MEASUREMENT -> {
                    if (!item.measurementValue.isNullOrBlank()) {
                        b.tvItemBadge.visibility = android.view.View.VISIBLE
                        val unit = item.measurementUnit?.takeIf { it.isNotBlank() }
                        b.tvItemBadge.text = if (unit != null) "${item.measurementValue} $unit" else item.measurementValue
                        b.tvItemBadge.setBackgroundResource(R.drawable.badge_count)
                        b.tvItemBadge.backgroundTintList = ctx.getColorStateList(R.color.primary)
                    } else {
                        b.tvItemBadge.visibility = android.view.View.GONE
                    }
                }
                HoistItemType.PHOTO -> {
                    if (item.photoCount > 0) {
                        b.tvItemBadge.visibility = android.view.View.VISIBLE
                        b.tvItemBadge.text = "${item.photoCount}"
                        b.tvItemBadge.setBackgroundResource(R.drawable.badge_count)
                        b.tvItemBadge.backgroundTintList = ctx.getColorStateList(R.color.primary)
                    } else {
                        b.tvItemBadge.visibility = android.view.View.GONE
                    }
                }
            }
        }

        private fun Int.dp(ctx: android.content.Context): Int =
            (this * ctx.resources.displayMetrics.density).toInt()
    }

    class Diff : DiffUtil.ItemCallback<HoistItemRow>() {
        override fun areItemsTheSame(a: HoistItemRow, b: HoistItemRow) = a.item.itemCode == b.item.itemCode
        override fun areContentsTheSame(a: HoistItemRow, b: HoistItemRow) = a == b
    }
}
