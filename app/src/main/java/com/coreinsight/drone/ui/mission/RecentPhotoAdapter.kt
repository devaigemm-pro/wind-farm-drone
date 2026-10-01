package com.coreinsight.drone.ui.mission

import android.graphics.BitmapFactory
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.coreinsight.drone.R
import com.coreinsight.drone.data.local.entity.CapturedPhotoEntity
import com.coreinsight.drone.databinding.ItemRecentPhotoBinding
import java.io.File

class RecentPhotoAdapter :
    ListAdapter<CapturedPhotoEntity, RecentPhotoAdapter.ViewHolder>(DiffCallback()) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemRecentPhotoBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    class ViewHolder(private val binding: ItemRecentPhotoBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(photo: CapturedPhotoEntity) {
            // Load thumbnail (or full image) from local file
            val path = photo.thumbnailLocalPath ?: photo.localFilePath
            val file = File(path)
            if (file.exists()) {
                val bmp = BitmapFactory.decodeFile(file.absolutePath)
                if (bmp != null) {
                    binding.ivThumbnail.setImageBitmap(bmp)
                } else {
                    binding.ivThumbnail.setImageResource(android.R.color.darker_gray)
                }
            } else {
                binding.ivThumbnail.setImageResource(android.R.color.darker_gray)
            }

            // Quality indicator color
            val qualityColor = when (photo.quality) {
                "ok" -> R.color.status_green
                "blurry" -> R.color.status_red
                else -> R.color.status_yellow
            }
            binding.viewQuality.setBackgroundColor(
                itemView.context.getColor(qualityColor)
            )

            binding.tvOrder.text = "#${photo.flightPlanOrder}"
        }
    }

    class DiffCallback : DiffUtil.ItemCallback<CapturedPhotoEntity>() {
        override fun areItemsTheSame(oldItem: CapturedPhotoEntity, newItem: CapturedPhotoEntity) =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: CapturedPhotoEntity, newItem: CapturedPhotoEntity) =
            oldItem == newItem
    }
}
