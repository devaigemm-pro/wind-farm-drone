package com.coreinsight.drone.ui.mission

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.coreinsight.drone.R
import com.coreinsight.drone.data.local.entity.FlightLogEntity
import com.coreinsight.drone.databinding.ItemLogBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class LogAdapter :
    ListAdapter<FlightLogEntity, LogAdapter.ViewHolder>(DiffCallback()) {

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemLogBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ViewHolder(binding, timeFormat)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    class ViewHolder(
        private val binding: ItemLogBinding,
        private val timeFormat: SimpleDateFormat
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(log: FlightLogEntity) {
            binding.tvLogTime.text = timeFormat.format(Date(log.timestamp))
            binding.tvLogMessage.text = log.message ?: log.eventType

            val dotColor = when (log.eventType) {
                "photo" -> R.color.status_green
                "error" -> R.color.status_red
                "rth", "pause" -> R.color.status_yellow
                "takeoff", "resume" -> R.color.status_blue
                else -> R.color.status_blue
            }
            binding.viewEventDot.setBackgroundColor(
                itemView.context.getColor(dotColor)
            )
        }
    }

    class DiffCallback : DiffUtil.ItemCallback<FlightLogEntity>() {
        override fun areItemsTheSame(oldItem: FlightLogEntity, newItem: FlightLogEntity) =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: FlightLogEntity, newItem: FlightLogEntity) =
            oldItem == newItem
    }
}
