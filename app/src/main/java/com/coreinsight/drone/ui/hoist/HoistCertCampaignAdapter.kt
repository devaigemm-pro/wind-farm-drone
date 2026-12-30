package com.coreinsight.drone.ui.hoist

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.coreinsight.drone.databinding.ItemRepairCampaignBinding
import com.coreinsight.drone.domain.model.HoistCertCampaign

/**
 * Top-level list of hoist-certification campaigns. Reuses the repair campaign card layout
 * (item_repair_campaign) since the visual is identical (turbine + subtitle + chevron).
 */
class HoistCertCampaignAdapter(
    private val onClick: (HoistCertCampaign) -> Unit
) : ListAdapter<HoistCertCampaign, HoistCertCampaignAdapter.VH>(Diff()) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemRepairCampaignBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(getItem(position))

    inner class VH(private val b: ItemRepairCampaignBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(c: HoistCertCampaign) {
            b.tvTurbine.text = listOfNotNull(
                c.windFarmName?.takeIf { it.isNotBlank() },
                c.turbineName?.takeIf { it.isNotBlank() }
            ).joinToString(" ").ifBlank { c.name ?: "Turbina" }
            val photos = if (c.photoCount == 1) "1 foto" else "${c.photoCount} fotos"
            b.tvDefects.text = "$photos · ${statusLabel(c.status)}"
            b.root.setOnClickListener { onClick(c) }
        }

        private fun statusLabel(status: String) = when (status) {
            "hoist_open" -> "Abierta"
            "hoist_in_progress" -> "En progreso"
            "hoist_done" -> "Finalizada"
            else -> status
        }
    }

    class Diff : DiffUtil.ItemCallback<HoistCertCampaign>() {
        override fun areItemsTheSame(a: HoistCertCampaign, b: HoistCertCampaign) = a.campaignId == b.campaignId
        override fun areContentsTheSame(a: HoistCertCampaign, b: HoistCertCampaign) = a == b
    }
}
