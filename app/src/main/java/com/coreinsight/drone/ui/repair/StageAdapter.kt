package com.coreinsight.drone.ui.repair

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.coreinsight.drone.R
import com.coreinsight.drone.databinding.ItemRepairStageBinding
import com.coreinsight.drone.domain.model.RepairStage
import com.coreinsight.drone.domain.model.RepairStageStatus
import com.coreinsight.drone.domain.model.RepairStages

/**
 * A row in the stages list. Selection lives IN THE MODEL (not in an external mutable
 * field) so DiffUtil drives every rebind in a single submitList — no manual
 * notifyItemChanged that could race with the async differ.
 */
data class StageRow(val stage: RepairStage, val selected: Boolean)

class StageAdapter(
    // true = rendered over a dark/translucent panel (edit mode) → white text;
    // false = rendered over a light surface panel (review mode) → dark text.
    private val onDarkBackground: Boolean = true,
    // Tap on a normal (unlocked) row → navigate to it.
    private val onClick: (Int) -> Unit,
    // Tap on a locked optional header → unlock the group. Null = disabled (review mode).
    private val onToggleLock: ((RepairStage) -> Unit)? = null
) : ListAdapter<StageRow, StageAdapter.VH>(Diff()) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemRepairStageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(getItem(position), position)

    /** Public accessor for the stage at a given position (used by gestures). */
    fun stageAt(position: Int): RepairStage? =
        if (position in 0 until itemCount) getItem(position).stage else null

    inner class VH(private val b: ItemRepairStageBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(row: StageRow, position: Int) {
            val stage = row.stage
            val ctx = b.root.context
            // Reset any residual transform left by a swipe gesture (ItemTouchHelper can
            // leave translationX on the view; a rebind alone doesn't clear it). Without
            // this the just-swiped header row renders as an empty gap.
            b.root.translationX = 0f
            b.root.translationY = 0f
            // Visible numbering: optional groups count as one step each (4 and 5) with
            // hierarchical sub-numbers; the mandatory stages that follow continue 6..13.
            b.tvStageIndex.text = when (stage.stageCode) {
                "etiqueta" -> "1"
                "analisis_falla" -> "2"
                "saneado" -> "3"
                "lam_int" -> "4"
                "lam_int_vacio" -> "4.1"
                "lam_int_manta" -> "4.2"
                "lam_int_resultado" -> "4.3"
                "lam_int_ajuste" -> "4.4"
                "nucleo" -> "5"
                "nucleo_vacio" -> "5.1"
                "nucleo_manta" -> "5.2"
                "nucleo_resultado" -> "5.3"
                "nucleo_ajuste" -> "5.4"
                "laminacion" -> "6"
                "sistema_vacio" -> "7"
                "manta_termica" -> "8"
                "resultado_laminacion" -> "9"
                "ajuste_post_laminado" -> "10"
                "aplicacion_filler" -> "11"
                "ajuste_post_filler" -> "12"
                "pintura_primera_mano" -> "13"
                else -> "${stage.sortOrder}"
            }

            // A locked stage = optional group header shown but not yet enabled.
            // It's visible as an indicator, with a lock icon, dimmed and tappable to unlock.
            val isLocked = stage.optional && !stage.enabled
            val isOptionalHeader = stage.stageCode in RepairStages.OPTIONAL_HEADERS
            // Affordance hint on the optional group header — the SAME lock icon toggles
            // both ways: tap to unlock when locked, tap to lock when unlocked.
            b.tvStageLabel.text = when {
                isOptionalHeader && onToggleLock != null && isLocked ->
                    "${stage.stageLabel}  ›  toca el candado para desbloquear"
                isOptionalHeader && onToggleLock != null && stage.enabled ->
                    "${stage.stageLabel}  ›  toca el candado para bloquear"
                else -> stage.stageLabel
            }

            // Photo count badge — hidden when no photos or when locked.
            if (stage.photoCount > 0 && !isLocked) {
                b.tvStagePhotos.visibility = android.view.View.VISIBLE
                b.tvStagePhotos.text = "${stage.photoCount}"
            } else {
                b.tvStagePhotos.visibility = android.view.View.GONE
            }

            // Lock icon: shown on any optional header that can be toggled (closed lock when
            // locked, open lock when unlocked); hidden on normal stages.
            val showLockIcon = isOptionalHeader && onToggleLock != null
            b.ivStageLock.visibility = if (showLockIcon) android.view.View.VISIBLE else android.view.View.GONE
            if (showLockIcon) {
                b.ivStageLock.setImageResource(
                    if (isLocked) R.drawable.ic_lock_closed else R.drawable.ic_lock_open
                )
            }

            // Selection comes from the model (row.selected). A locked row is never selected.
            val isSelected = row.selected && !isLocked

            // Status square. The SELECTED stage is always highlighted yellow;
            // others reflect their real status.
            val statusColor = when {
                isSelected -> R.color.status_yellow
                stage.status == RepairStageStatus.DONE -> R.color.status_green
                stage.status == RepairStageStatus.IN_PROGRESS -> R.color.status_yellow
                else -> R.color.outline
            }
            b.viewStageStatus.setBackgroundColor(ctx.getColor(statusColor))

            if (isSelected) {
                b.root.alpha = 1.0f
                if (onDarkBackground) {
                    // Edit mode (dark panel): light translucent highlight + WHITE text.
                    b.root.setBackgroundResource(R.drawable.stage_selected_bg_dark)
                    b.tvStageLabel.setTextColor(ctx.getColor(android.R.color.white))
                    b.tvStageIndex.setTextColor(ctx.getColor(android.R.color.white))
                } else {
                    // Review mode (light panel): light container + dark text.
                    b.root.setBackgroundResource(R.drawable.stage_selected_bg)
                    b.tvStageLabel.setTextColor(ctx.getColor(R.color.on_primary_container))
                    b.tvStageIndex.setTextColor(ctx.getColor(R.color.primary))
                }
            } else {
                b.root.setBackgroundResource(0)
                b.root.background = ctx.getDrawable(android.R.color.transparent)
                // Text color depends on the panel background it's drawn over.
                if (onDarkBackground) {
                    b.tvStageLabel.setTextColor(ctx.getColor(android.R.color.white))
                    b.tvStageIndex.setTextColor(ctx.getColor(android.R.color.white))
                    b.root.alpha = if (isLocked) 0.6f else 0.85f
                } else {
                    b.tvStageLabel.setTextColor(ctx.getColor(R.color.on_surface))
                    b.tvStageIndex.setTextColor(ctx.getColor(R.color.on_surface_variant))
                    b.root.alpha = if (isLocked) 0.6f else 1.0f
                }
            }

            // Click behaviour:
            //  • optional header with toggle → the LOCK ICON toggles both ways
            //    (locked→unlock, unlocked→lock). Same tap mechanism in both directions.
            //  • locked row (no toggle) → not navigable.
            //  • normal row → navigate to it.
            b.root.setOnLongClickListener(null)
            if (isOptionalHeader && onToggleLock != null) {
                b.ivStageLock.setOnClickListener { onToggleLock.invoke(stage) }
                if (isLocked) {
                    // Locked header isn't navigable; whole-row tap also unlocks.
                    b.root.isClickable = true
                    b.root.setOnClickListener { onToggleLock.invoke(stage) }
                } else {
                    // Unlocked header is a real, navigable stage; row tap navigates.
                    b.root.setOnClickListener { onClick(position) }
                }
            } else if (isLocked) {
                b.root.setOnClickListener(null)
                b.root.isClickable = false
                b.ivStageLock.setOnClickListener(null)
            } else {
                b.ivStageLock.setOnClickListener(null)
                b.root.setOnClickListener { onClick(position) }
            }
        }
    }

    class Diff : DiffUtil.ItemCallback<StageRow>() {
        override fun areItemsTheSame(a: StageRow, b: StageRow) = a.stage.id == b.stage.id
        override fun areContentsTheSame(a: StageRow, b: StageRow) = a == b
    }
}
