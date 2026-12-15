package com.batterytracker.ui.home

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.batterytracker.R
import com.batterytracker.data.db.ChargeDatabase
import com.batterytracker.data.db.ChargeSession
import com.batterytracker.data.repository.ChargeRepository
import com.batterytracker.databinding.FragmentHomeBinding
import com.batterytracker.service.ChargingService
import com.batterytracker.ui.MainActivity
import com.batterytracker.utils.BatteryUtils
import com.batterytracker.utils.ThemeManager
import com.google.android.material.snackbar.Snackbar

class HomeFragment : Fragment() {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!

    private val viewModel: HomeViewModel by viewModels {
        val db = ChargeDatabase.getInstance(requireContext())
        HomeViewModelFactory(ChargeRepository(db.chargeSessionDao()))
    }

    private lateinit var sessionAdapter: SessionAdapter
    private var displayedPercent: Int = -1
    private var lastIsCharging: Boolean? = null
    private var lastPlugged: Int = -1
    private var currentActiveSession: ChargeSession? = null
    private var dotPulseAnimator: ObjectAnimator? = null
    private var boltPulseAnimator: ObjectAnimator? = null
    private var percentAnimator: ValueAnimator? = null
    private var batteryReceiverRegistered = false

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            updateBatteryCardFromIntent(intent)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.tvGreeting.text = BatteryUtils.getGreeting()
        binding.tvDate.text = BatteryUtils.formatHeaderDate()

        binding.btnQuickSettings.setOnClickListener {
            (activity as? MainActivity)?.navigateToTab(R.id.settingsFragment)
        }
        binding.tvSeeAll.setOnClickListener {
            (activity as? MainActivity)?.navigateToTab(R.id.calendarFragment)
        }

        setupRecyclerView()
        setupSwipeToDelete()
        observeData()

        binding.swipeRefresh.setOnRefreshListener {
            refreshBatterySnapshot()
            binding.swipeRefresh.isRefreshing = false
        }

        refreshBatterySnapshot()
    }

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        ContextCompat.registerReceiver(
            requireContext(),
            batteryReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        batteryReceiverRegistered = true
        refreshBatterySnapshot()
    }

    override fun onPause() {
        super.onPause()
        if (batteryReceiverRegistered) {
            try {
                requireContext().unregisterReceiver(batteryReceiver)
            } catch (_: Exception) {
            }
            batteryReceiverRegistered = false
        }
        stopPulseAnimations()
    }

    private fun refreshBatterySnapshot() {
        val sticky = requireContext().registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (sticky != null) {
            updateBatteryCardFromIntent(sticky)
        }
    }

    private fun updateBatteryCardFromIntent(intent: Intent) {
        if (_binding == null) return
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else return
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL ||
            plugged != 0

        if (isCharging && ThemeManager.isAutoTrackEnabled(requireContext()) && currentActiveSession == null) {
            ChargingService.start(requireContext(), forceNew = false)
        }

        if (batteryPct != displayedPercent) {
            val startPct = if (displayedPercent >= 0) displayedPercent else batteryPct
            animateBatteryPercent(startPct, batteryPct)
            animateProgressBar(batteryPct)
            displayedPercent = batteryPct
            sessionAdapter.updateLivePercent(batteryPct)
        }

        if (lastIsCharging != isCharging || lastPlugged != plugged) {
            lastIsCharging = isCharging
            lastPlugged = plugged
            val ctx = requireContext()
            if (isCharging) {
                val source = when (plugged) {
                    BatteryManager.BATTERY_PLUGGED_AC -> "AC"
                    BatteryManager.BATTERY_PLUGGED_USB -> "USB"
                    BatteryManager.BATTERY_PLUGGED_WIRELESS -> "WIRELESS"
                    else -> "POWER"
                }
                binding.tvChargingLabel.text = "CHARGING • $source"
                binding.tvChargingLabel.setTextColor(ThemeManager.resolveColor(ctx, R.attr.btAccentGreen))
                binding.vStatusDot.background.setTint(ThemeManager.resolveColor(ctx, R.attr.btAccentGreen))
                startPulseAnimations()
            } else {
                binding.tvChargingLabel.text = getString(R.string.not_charging)
                binding.tvChargingLabel.setTextColor(ThemeManager.resolveColor(ctx, R.attr.btTextSecondary))
                binding.vStatusDot.background.setTint(ThemeManager.resolveColor(ctx, R.attr.btTextHint))
                stopPulseAnimations()
            }
        }

        updateActiveSessionTelemetry(batteryPct, isCharging)
    }

    private fun updateActiveSessionTelemetry(currentPct: Int, isCharging: Boolean) {
        val active = currentActiveSession
        if (active != null && isCharging && currentPct >= 0) {
            binding.tvChargingSince.visibility = View.VISIBLE
            binding.tvChargingSince.text = "Since ${BatteryUtils.formatTime(active.startTime)}"
            binding.tvSessionStartPct.text = "${active.startPercent}%"
            val gained = (currentPct - active.startPercent).coerceAtLeast(0)
            binding.tvSessionAdded.text = "+$gained%"
            binding.tvSessionDuration.text =
                BatteryUtils.formatDuration(active.startTime, System.currentTimeMillis())
        } else {
            binding.tvChargingSince.visibility = View.GONE
            binding.tvSessionStartPct.text = "—"
            binding.tvSessionAdded.text = "—"
            binding.tvSessionDuration.text = "—"
        }
    }

    private fun animateBatteryPercent(from: Int, to: Int) {
        percentAnimator?.cancel()
        if (from == to) {
            binding.tvBatteryPercent.text = to.toString()
            return
        }
        percentAnimator = ValueAnimator.ofInt(from, to).apply {
            duration = 450
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                _binding?.tvBatteryPercent?.text = anim.animatedValue.toString()
            }
            start()
        }
    }

    private fun animateProgressBar(percent: Int) {
        val fill = binding.vProgressFill
        val targetScale = (percent.coerceIn(0, 100) / 100f)
        fill.pivotX = 0f
        fill.animate().cancel()
        fill.animate()
            .scaleX(targetScale)
            .setDuration(450)
            .setInterpolator(DecelerateInterpolator(2f))
            .start()
    }

    private fun startPulseAnimations() {
        if (dotPulseAnimator?.isRunning == true) return
        dotPulseAnimator = ObjectAnimator.ofFloat(binding.vStatusDot, "alpha", 1f, 0.25f).apply {
            duration = 750
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.REVERSE
            start()
        }
        boltPulseAnimator = ObjectAnimator.ofFloat(binding.ivBoltIcon, "alpha", 0.25f, 0.95f).apply {
            duration = 750
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.REVERSE
            start()
        }
    }

    private fun stopPulseAnimations() {
        dotPulseAnimator?.cancel()
        dotPulseAnimator = null
        boltPulseAnimator?.cancel()
        boltPulseAnimator = null
        _binding?.vStatusDot?.alpha = 1f
        _binding?.ivBoltIcon?.alpha = 0.18f
    }

    private fun setupRecyclerView() {
        sessionAdapter = SessionAdapter()
        binding.rvSessions.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = sessionAdapter
            setItemViewCacheSize(10)
        }
    }

    private fun setupSwipeToDelete() {
        val itemTouchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT
        ) {
            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean = false

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                val position = viewHolder.bindingAdapterPosition
                if (position == RecyclerView.NO_POSITION) return
                val session = sessionAdapter.getItemAt(position)
                viewModel.deleteSession(session.id)

                Snackbar.make(binding.root, R.string.session_deleted, Snackbar.LENGTH_LONG)
                    .setAction(R.string.undo) {
                        viewModel.restoreSession(session)
                    }
                    .show()
            }
        })
        itemTouchHelper.attachToRecyclerView(binding.rvSessions)
    }

    private fun observeData() {
        viewModel.todaySessions.observe(viewLifecycleOwner) { sessions ->
            sessionAdapter.submitList(sessions)
            currentActiveSession = sessions.firstOrNull { it.endTime == null }
            binding.llEmpty.visibility = if (sessions.isEmpty()) View.VISIBLE else View.GONE
            binding.rvSessions.visibility = if (sessions.isEmpty()) View.GONE else View.VISIBLE
            updateActiveSessionTelemetry(displayedPercent, lastIsCharging == true)
        }

        viewModel.todayCount.observe(viewLifecycleOwner) { count ->
            binding.tvTodayCharges.text = count.toString()
            binding.tvTodayCountBadge.text = "$count today"
        }

        viewModel.totalPercentAdded.observe(viewLifecycleOwner) { total ->
            binding.tvTotalAddedPct.text = total.toString()
        }

        viewModel.totalDurationMs.observe(viewLifecycleOwner) { durationMs ->
            binding.tvTodayTotalTime.text = "${BatteryUtils.formatTotalDuration(durationMs)} on charger"
        }
    }

    override fun onDestroyView() {
        percentAnimator?.cancel()
        percentAnimator = null
        stopPulseAnimations()
        super.onDestroyView()
        _binding = null
    }
}
