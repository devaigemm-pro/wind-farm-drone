package com.coreinsight.drone.ui.repair

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.coreinsight.drone.databinding.ItemCaptureThumbBinding
import com.coreinsight.drone.domain.model.RepairPhoto

/**
 * Horizontal thumbnail strip of the photos captured for the CURRENT stage (edit mode).
 * Tap a thumbnail to view it full-screen; tap the corner button to delete it.
 */
class CaptureThumbAdapter(
    private val onClick: (RepairPhoto) -> Unit,
    private val onDelete: (RepairPhoto) -> Unit
) : ListAdapter<RepairPhoto, CaptureThumbAdapter.VH>(Diff()) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemCaptureThumbBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(getItem(position))

    inner class VH(private val b: ItemCaptureThumbBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(photo: RepairPhoto) {
            b.ivThumb.load(photo.thumbnailUrl) { crossfade(true) }
            b.ivThumb.setOnClickListener { onClick(photo) }
            b.btnDeleteThumb.setOnClickListener { onDelete(photo) }
        }
    }

    class Diff : DiffUtil.ItemCallback<RepairPhoto>() {
        override fun areItemsTheSame(a: RepairPhoto, b: RepairPhoto) = a.id == b.id
        override fun areContentsTheSame(a: RepairPhoto, b: RepairPhoto) = a == b
    }
}
