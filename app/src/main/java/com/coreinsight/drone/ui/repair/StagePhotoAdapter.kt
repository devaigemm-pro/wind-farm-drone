package com.coreinsight.drone.ui.repair

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.coreinsight.drone.databinding.ItemStagePhotoBinding
import com.coreinsight.drone.domain.model.RepairPhoto

/**
 * Grid of the photos taken for a repair stage (shown in review mode).
 * Loads remote images from the public Storage URL with Coil.
 */
class StagePhotoAdapter(
    private val onClick: (RepairPhoto) -> Unit
) : ListAdapter<RepairPhoto, StagePhotoAdapter.VH>(Diff()) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemStagePhotoBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(getItem(position))

    inner class VH(private val b: ItemStagePhotoBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(photo: RepairPhoto) {
            b.ivPhoto.load(photo.thumbnailUrl) { crossfade(true) }
            b.root.setOnClickListener { onClick(photo) }
        }
    }

    class Diff : DiffUtil.ItemCallback<RepairPhoto>() {
        override fun areItemsTheSame(a: RepairPhoto, b: RepairPhoto) = a.id == b.id
        override fun areContentsTheSame(a: RepairPhoto, b: RepairPhoto) = a == b
    }
}
