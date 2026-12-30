package com.coreinsight.drone.ui.cleaning

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.coreinsight.drone.databinding.ItemCaptureThumbBinding
import com.coreinsight.drone.domain.model.CleaningPhoto

/**
 * Horizontal thumbnail strip of the photos captured for the CURRENT zone (edit mode).
 * Tap a thumbnail to view it full-screen; tap the corner button to delete it.
 * Reuses item_capture_thumb (same layout as the repair strip).
 */
class CleaningPhotoAdapter(
    private val onClick: (CleaningPhoto) -> Unit,
    private val onDelete: (CleaningPhoto) -> Unit
) : ListAdapter<CleaningPhoto, CleaningPhotoAdapter.VH>(Diff()) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemCaptureThumbBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(getItem(position))

    inner class VH(private val b: ItemCaptureThumbBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(photo: CleaningPhoto) {
            b.ivThumb.load(photo.thumbnailUrl) { crossfade(true) }
            b.ivThumb.setOnClickListener { onClick(photo) }
            b.btnDeleteThumb.setOnClickListener { onDelete(photo) }
        }
    }

    class Diff : DiffUtil.ItemCallback<CleaningPhoto>() {
        override fun areItemsTheSame(a: CleaningPhoto, b: CleaningPhoto) = a.id == b.id
        override fun areContentsTheSame(a: CleaningPhoto, b: CleaningPhoto) = a == b
    }
}
