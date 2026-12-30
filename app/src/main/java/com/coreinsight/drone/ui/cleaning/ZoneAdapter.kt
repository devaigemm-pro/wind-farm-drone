package com.coreinsight.drone.ui.cleaning

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.coreinsight.drone.R
import com.coreinsight.drone.databinding.ItemCleaningZoneBinding
import com.coreinsight.drone.domain.model.CleaningZone
import com.coreinsight.drone.domain.model.CleaningZoneStatus

/**
 * A row in the cleaning zones list. Selection lives IN THE MODEL (not an external
 * mutable field) so DiffUtil drives every rebind in a single submitList — no manual
 * notifyItemChanged that could race with the async differ (lesson from repair).
 */
data class ZoneRow(val zone: CleaningZone, val selected: Boolean)

class ZoneAdapter(
    // true = rendered over a dark/translucent panel (edit mode) → white text;
    // false = rendered over a light surface panel (review mode) → dark text.
    private val onDarkBackground: Boolean = true,
    // Tap on a capturable zone → navigate to it. Container headers are not clickable.
    private val onClick: (Int) -> Unit
) : ListAdapter<ZoneRow, ZoneAdapter.VH>(Diff()) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemCleaningZoneBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(getItem(position), position)

    /** Public accessor for the zone at a given position. */
    fun zoneAt(position: Int): CleaningZone? =
        if (position in 0 until itemCount) getItem(position).zone else null

    inner class VH(private val b: ItemCleaningZoneBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(row: ZoneRow, position: Int) {
            val zone = row.zone
            val ctx = b.root.context
            b.root.translationX = 0f
            b.root.translationY = 0f

            val isHeader = zone.isHeader
            b.tvZoneLabel.text = zone.zoneLabel

            // Container headers: shown as a group title, dimmed, not selectable, no photo badge.
            if (isHeader) {
                b.tvZonePhotos.visibility = android.view.View.GONE
                b.viewZoneStatus.visibility = android.view.View.INVISIBLE
                // Container header sits furthest LEFT (section title): 8dp start, matching
                // the top-level leaf zones; its children are indented further below.
                b.root.setPaddingRelative(8.dp(ctx), 8.dp(ctx), 10.dp(ctx), 8.dp(ctx))
                b.root.background = ctx.getDrawable(android.R.color.transparent)
                b.root.isClickable = false
                b.root.setOnClickListener(null)
                val headerColor = if (onDarkBackground) ctx.getColor(android.R.color.white)
                    else ctx.getColor(R.color.on_surface)
                b.tvZoneLabel.setTextColor(headerColor)
                // Header label in BOLD to stand out (set explicitly: a recycled ViewHolder
                // may have been a non-header leaf).
                b.tvZoneLabel.setTypeface(b.tvZoneLabel.typeface, android.graphics.Typeface.BOLD)
                b.tvZoneLabel.alpha = 0.7f
                b.root.alpha = 1.0f
                return
            }

            b.viewZoneStatus.visibility = android.view.View.VISIBLE
            b.tvZoneLabel.alpha = 1.0f
            // Reset bold (a recycled ViewHolder may have been a header) → NORMAL weight.
            b.tvZoneLabel.setTypeface(
                android.graphics.Typeface.create(b.tvZoneLabel.typeface, android.graphics.Typeface.NORMAL),
                android.graphics.Typeface.NORMAL
            )
            // Child sub-zones of a container are clearly indented (36dp); top-level leaf
            // zones (hub, torre) sit at the header's level (8dp) — same criterion as hoist.
            val startPad = if (zone.parentCode != null) 36.dp(ctx) else 8.dp(ctx)
            b.root.setPaddingRelative(startPad, 8.dp(ctx), 10.dp(ctx), 8.dp(ctx))

            // Photo count badge — hidden when no photos.
            if (zone.photoCount > 0) {
                b.tvZonePhotos.visibility = android.view.View.VISIBLE
                b.tvZonePhotos.text = "${zone.photoCount}"
            } else {
                b.tvZonePhotos.visibility = android.view.View.GONE
            }

            val isSelected = row.selected

            val statusColor = when {
                isSelected -> R.color.status_yellow
                zone.status == CleaningZoneStatus.DONE -> R.color.status_green
                zone.status == CleaningZoneStatus.IN_PROGRESS -> R.color.status_yellow
                else -> R.color.outline
            }
            b.viewZoneStatus.setBackgroundColor(ctx.getColor(statusColor))

            if (isSelected) {
                b.root.alpha = 1.0f
                if (onDarkBackground) {
                    b.root.setBackgroundResource(R.drawable.stage_selected_bg_dark)
                    b.tvZoneLabel.setTextColor(ctx.getColor(android.R.color.white))
                } else {
                    b.root.setBackgroundResource(R.drawable.stage_selected_bg)
                    b.tvZoneLabel.setTextColor(ctx.getColor(R.color.on_primary_container))
                }
            } else {
                b.root.setBackgroundResource(0)
                b.root.background = ctx.getDrawable(android.R.color.transparent)
                if (onDarkBackground) {
                    b.tvZoneLabel.setTextColor(ctx.getColor(android.R.color.white))
                    b.root.alpha = 0.85f
                } else {
                    b.tvZoneLabel.setTextColor(ctx.getColor(R.color.on_surface))
                    b.root.alpha = 1.0f
                }
            }

            b.root.isClickable = true
            b.root.setOnClickListener { onClick(position) }
        }

        private fun Int.dp(ctx: android.content.Context): Int =
            (this * ctx.resources.displayMetrics.density).toInt()
    }

    class Diff : DiffUtil.ItemCallback<ZoneRow>() {
        override fun areItemsTheSame(a: ZoneRow, b: ZoneRow) = a.zone.zoneCode == b.zone.zoneCode
        override fun areContentsTheSame(a: ZoneRow, b: ZoneRow) = a == b
    }
}
