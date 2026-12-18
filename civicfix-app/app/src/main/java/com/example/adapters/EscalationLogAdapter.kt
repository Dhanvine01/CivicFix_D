package com.example.adapters

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemEscalationLogBinding
import com.example.models.EscalationLog
import com.example.utils.DateFormatter

/**
 * Renders escalation_logs entries on AdminComplaintDetailActivity.
 */
class EscalationLogAdapter :
    ListAdapter<EscalationLog, EscalationLogAdapter.EscalationViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): EscalationViewHolder {
        val binding = ItemEscalationLogBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return EscalationViewHolder(binding)
    }

    override fun onBindViewHolder(holder: EscalationViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    class EscalationViewHolder(
        private val binding: ItemEscalationLogBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(log: EscalationLog) {
            val ctx = binding.root.context
            binding.tvEscalationLevel.text =
                ctx.getString(R.string.admin_escalation_level_format, log.escalationLevel)
            binding.tvEscalationDate.text = DateFormatter.formatDateTime(log.escalatedAt)
            binding.tvEscalationReason.text = log.escalationReason
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<EscalationLog>() {
        override fun areItemsTheSame(oldItem: EscalationLog, newItem: EscalationLog): Boolean =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: EscalationLog, newItem: EscalationLog): Boolean =
            oldItem == newItem
    }
}
