package com.coreinsight.drone.ui.repair

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.coreinsight.drone.databinding.ItemRepairCampaignBinding
import com.coreinsight.drone.domain.model.RepairCampaign

class RepairCampaignAdapter(
    private val onClick: (RepairCampaign) -> Unit
) : ListAdapter<RepairCampaign, RepairCampaignAdapter.VH>(Diff()) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemRepairCampaignBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(getItem(position))

    inner class VH(private val b: ItemRepairCampaignBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(c: RepairCampaign) {
            b.tvTurbine.text = listOfNotNull(
                c.windFarmName?.takeIf { it.isNotBlank() },
                c.turbineName?.takeIf { it.isNotBlank() }
            ).joinToString(" ").ifBlank { "Turbina" }
            b.tvDefects.text = "${c.defectCount} defectos · ${c.completedCount} reparados"
            b.root.setOnClickListener { onClick(c) }
        }
    }

    class Diff : DiffUtil.ItemCallback<RepairCampaign>() {
        override fun areItemsTheSame(a: RepairCampaign, b: RepairCampaign) = a.quoteId == b.quoteId
        override fun areContentsTheSame(a: RepairCampaign, b: RepairCampaign) = a == b
    }
}
