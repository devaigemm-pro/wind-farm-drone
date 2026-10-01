package com.coreinsight.drone.ui.repair

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.coreinsight.drone.R
import com.coreinsight.drone.databinding.ItemBladeHeaderBinding
import com.coreinsight.drone.databinding.ItemDefectBinding
import com.coreinsight.drone.domain.model.RepairWorkOrder
import com.coreinsight.drone.domain.model.defectTypeLabel

/**
 * Defect list grouped by blade (A/B/C): blade headers + defect rows.
 */
class DefectAdapter(
    private val onClick: (RepairWorkOrder) -> Unit,
    private val onToggleBlade: (String) -> Unit
) : ListAdapter<DefectListItem, RecyclerView.ViewHolder>(Diff()) {

    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_DEFECT = 1
    }

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is DefectListItem.BladeHeader -> TYPE_HEADER
        is DefectListItem.Defect -> TYPE_DEFECT
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HEADER) {
            HeaderVH(ItemBladeHeaderBinding.inflate(inflater, parent, false))
        } else {
            DefectVH(ItemDefectBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is DefectListItem.BladeHeader -> (holder as HeaderVH).bind(item)
            is DefectListItem.Defect -> (holder as DefectVH).bind(item.workOrder)
        }
    }

    // ─── Blade header ─────────────────────────────────────────────
    inner class HeaderVH(private val b: ItemBladeHeaderBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(h: DefectListItem.BladeHeader) {
            b.tvBladeLabel.text = h.bladeLabel
            b.tvBladeCount.text = if (h.count == 1) "1 defecto" else "${h.count} defectos"
            b.ivChevron.rotation = if (h.expanded) 90f else 0f
            b.root.setOnClickListener { onToggleBlade(h.bladeKey) }
        }
    }

    // ─── Defect row ───────────────────────────────────────────────
    inner class DefectVH(private val b: ItemDefectBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(wo: RepairWorkOrder) {
            // Title: composed name "{type} {code}-{identifier}" e.g. "Delaminación A1-XYZ".
            // The identifier comes ONLY from the web spreadsheet (defect_identifier); no client-side "Daño N".
            b.tvDefectType.text = wo.defectDisplayName

            // Subtitle: "{face code} · Radio {radius} mm"  e.g. "SS · Radio 4100 mm"
            val sideLabel = wo.defectSide?.takeIf { it.isNotBlank() }?.uppercase()
            val radiusPart = wo.defectRadius?.let { r ->
                val mm = r * 1000.0
                val fmt = if (mm % 1.0 == 0.0) mm.toInt().toString() else mm.toString()
                "Radio $fmt mm"
            }
            b.tvDefectDesc.text = listOfNotNull(sideLabel, radiusPart)
                .joinToString(" · ")
                .ifEmpty { wo.bladeSide ?: "" }

            val sevColor = when (wo.defectSeverity) {
                in 4..5 -> R.color.status_red
                3 -> R.color.status_yellow
                else -> R.color.status_green
            }
            b.viewSeverity.setBackgroundColor(b.root.context.getColor(sevColor))

            val (text, color) = when (wo.repairStatus) {
                "completed" -> "Reparado" to R.color.status_green
                "in_progress" -> "En progreso" to R.color.status_yellow
                else -> "Pendiente" to R.color.status_blue
            }
            b.chipRepairStatus.text = text
            b.chipRepairStatus.chipBackgroundColor =
                android.content.res.ColorStateList.valueOf(b.root.context.getColor(color))
            b.chipRepairStatus.setTextColor(b.root.context.getColor(android.R.color.white))

            b.root.setOnClickListener { onClick(wo) }
        }
    }

    class Diff : DiffUtil.ItemCallback<DefectListItem>() {
        override fun areItemsTheSame(a: DefectListItem, b: DefectListItem): Boolean =
            when {
                a is DefectListItem.BladeHeader && b is DefectListItem.BladeHeader -> a.bladeKey == b.bladeKey
                a is DefectListItem.Defect && b is DefectListItem.Defect -> a.workOrder.workOrderId == b.workOrder.workOrderId
                else -> false
            }

        override fun areContentsTheSame(a: DefectListItem, b: DefectListItem): Boolean = a == b
    }
}
