package com.coreinsight.drone.ui.campaigns

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.coreinsight.drone.R
import com.coreinsight.drone.databinding.ItemCampaignBinding
import com.coreinsight.drone.domain.model.Campaign
import com.coreinsight.drone.domain.model.CampaignStatus

class CampaignAdapter(
    private val onClick: (Campaign) -> Unit
) : ListAdapter<Campaign, CampaignAdapter.ViewHolder>(DiffCallback()) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemCampaignBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(
        private val binding: ItemCampaignBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(campaign: Campaign) {
            binding.tvCampaignName.text = campaign.name
            binding.tvWindFarm.text = campaign.windFarmName ?: "—"

            // Status indicator color
            val statusColor = when (campaign.status) {
                CampaignStatus.AWAITING_PHOTOS -> R.color.status_yellow
                CampaignStatus.PHOTOS_UPLOADED -> R.color.status_green
                CampaignStatus.ANNOTATING -> R.color.status_blue
                CampaignStatus.REPAIR_OPEN -> R.color.status_blue
                CampaignStatus.COMPLETED -> R.color.status_green
                CampaignStatus.UNKNOWN -> R.color.on_surface_variant
            }
            binding.viewStatus.setBackgroundColor(
                itemView.context.getColor(statusColor)
            )

            // Status text
            val statusText = when (campaign.status) {
                CampaignStatus.AWAITING_PHOTOS -> itemView.context.getString(R.string.campaign_status_awaiting)
                CampaignStatus.PHOTOS_UPLOADED -> itemView.context.getString(R.string.campaign_status_uploaded)
                else -> campaign.status.value
            }
            binding.chipStatus.text = statusText

            binding.root.setOnClickListener { onClick(campaign) }
        }
    }

    class DiffCallback : DiffUtil.ItemCallback<Campaign>() {
        override fun areItemsTheSame(oldItem: Campaign, newItem: Campaign) =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: Campaign, newItem: Campaign) =
            oldItem == newItem
    }
}
