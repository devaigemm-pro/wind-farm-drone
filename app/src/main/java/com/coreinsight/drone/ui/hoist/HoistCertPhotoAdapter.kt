package com.coreinsight.drone.ui.hoist

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.coreinsight.drone.databinding.ItemCaptureThumbBinding
import com.coreinsight.drone.domain.model.HoistCertPhoto

/**
 * Horizontal thumbnail strip of the photos captured for the CURRENT item (edit mode), and
 * the review-mode gallery. Tap a thumbnail to view it full-screen; tap the corner button to
 * delete it. Reuses item_capture_thumb (same layout as the repair/cleaning strip).
 */
class HoistCertPhotoAdapter(
    private val onClick: (HoistCertPhoto) -> Unit,
    private val onDelete: (HoistCertPhoto) -> Unit
) : ListAdapter<HoistCertPhoto, HoistCertPhotoAdapter.VH>(Diff()) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemCaptureThumbBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(getItem(position))

    inner class VH(private val b: ItemCaptureThumbBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(photo: HoistCertPhoto) {
            b.ivThumb.load(photo.thumbnailUrl) { crossfade(true) }
            b.ivThumb.setOnClickListener { onClick(photo) }
            b.btnDeleteThumb.setOnClickListener { onDelete(photo) }
        }
    }

    class Diff : DiffUtil.ItemCallback<HoistCertPhoto>() {
        override fun areItemsTheSame(a: HoistCertPhoto, b: HoistCertPhoto) = a.id == b.id
        override fun areContentsTheSame(a: HoistCertPhoto, b: HoistCertPhoto) = a == b
    }
}
