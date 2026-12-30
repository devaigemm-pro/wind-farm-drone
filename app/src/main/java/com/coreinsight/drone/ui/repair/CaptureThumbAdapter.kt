package com.coreinsight.drone.ui.repair

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.coreinsight.drone.R
import com.coreinsight.drone.databinding.ItemCaptureThumbBinding
import com.coreinsight.drone.domain.model.RepairPhoto
import java.io.File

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
            // Prefer a LOCAL file as the Coil source whenever it exists on disk: it's valid
            // even if the remote binary hasn't uploaded yet (avoids the "gray" 404 thumb).
            // A placeholder/error drawable makes a load failure distinguishable from an
            // empty item instead of a mute gray square.
            val localFull = photo.url.takeIf { File(it).exists() }
            val localThumb = photo.thumbnailUrl.takeIf { File(it).exists() }
            val source = localThumb ?: localFull ?: photo.thumbnailUrl
            b.ivThumb.load(source) {
                crossfade(true)
                placeholder(R.drawable.photo_placeholder)
                error(R.drawable.photo_placeholder)
            }
            b.ivThumb.setOnClickListener { onClick(photo) }
            b.btnDeleteThumb.setOnClickListener { onDelete(photo) }
        }
    }

    class Diff : DiffUtil.ItemCallback<RepairPhoto>() {
        override fun areItemsTheSame(a: RepairPhoto, b: RepairPhoto) = a.id == b.id
        override fun areContentsTheSame(a: RepairPhoto, b: RepairPhoto) = a == b
    }
}
