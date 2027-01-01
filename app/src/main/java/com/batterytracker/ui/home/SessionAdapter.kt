package com.batterytracker.ui.home

import android.content.Context
import android.content.ContextWrapper
import androidx.fragment.app.FragmentActivity
import com.batterytracker.ui.session.ChargeSessionDetailSheet
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.batterytracker.R
import com.batterytracker.data.db.ChargeSession
import com.batterytracker.databinding.ItemChargeSessionBinding
import com.batterytracker.utils.BatteryUtils
import com.batterytracker.utils.ThemeManager

class SessionAdapter : ListAdapter<ChargeSession, SessionAdapter.SessionViewHolder>(DiffCallback()) {

    private var liveBatteryPercent: Int = -1

    fun updateLivePercent(percent: Int) {
        if (percent != liveBatteryPercent) {
            liveBatteryPercent = percent
            val activeIndex = currentList.indexOfFirst { it.endTime == null }
            if (activeIndex >= 0) {
                notifyItemChanged(activeIndex)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SessionViewHolder {
        val binding = ItemChargeSessionBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return SessionViewHolder(binding)
    }

    override fun onBindViewHolder(holder: SessionViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    fun getItemAt(position: Int): ChargeSession = getItem(position)

    inner class SessionViewHolder(
        private val binding: ItemChargeSessionBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(session: ChargeSession) {
            val context = binding.root.context
            binding.root.setOnClickListener {
                var current: Context? = context
                while (current is ContextWrapper && current !is FragmentActivity) {
                    current = current.baseContext
                }
                val activity = current as? FragmentActivity
                val manager = activity?.supportFragmentManager
                if (manager != null && !manager.isStateSaved &&
                    manager.findFragmentByTag(ChargeSessionDetailSheet.TAG) == null
                ) {
                    ChargeSessionDetailSheet.newInstance(session.id).show(manager, ChargeSessionDetailSheet.TAG)
                }
            }
            binding.tvChargeType.text = session.chargeType

            if (session.endTime != null) {
                binding.tvTimeRange.text =
                    "${BatteryUtils.formatTime(session.startTime)} → ${BatteryUtils.formatTime(session.endTime)}"
                binding.tvDuration.text = BatteryUtils.formatDuration(session.startTime, session.endTime)
                val endPct = session.endPercent ?: session.startPercent
                binding.tvPercentRange.text = "${session.startPercent}% → $endPct%"
                val gain = endPct - session.startPercent
                binding.tvGain.text = if (gain >= 0) "+$gain%" else "$gain%"
                binding.tvGain.setTextColor(ThemeManager.resolveColor(context, R.attr.btAccentGreen))
                binding.vIndicator.setBackgroundResource(R.drawable.bg_session_start_indicator)
            } else {
                val currentPct = if (liveBatteryPercent >= 0) liveBatteryPercent else session.startPercent
                val gain = (currentPct - session.startPercent).coerceAtLeast(0)
                binding.tvTimeRange.text = "${BatteryUtils.formatTime(session.startTime)} → Charging"
                binding.tvDuration.text = BatteryUtils.formatDuration(session.startTime, System.currentTimeMillis())
                binding.tvPercentRange.text = "${session.startPercent}% → $currentPct%"
                binding.tvGain.text = "+$gain% LIVE"
                binding.tvGain.setTextColor(ThemeManager.resolveColor(context, R.attr.btAccentAmber))
                binding.vIndicator.setBackgroundColor(ThemeManager.resolveColor(context, R.attr.btAccentAmber))
            }
        }
    }

    class DiffCallback : DiffUtil.ItemCallback<ChargeSession>() {
        override fun areItemsTheSame(oldItem: ChargeSession, newItem: ChargeSession) =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: ChargeSession, newItem: ChargeSession) =
            oldItem == newItem
    }
}
