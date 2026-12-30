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
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.recyclerview.widget.LinearLayoutManager
import com.batterytracker.R
import com.batterytracker.data.db.ChargeDatabase
import com.batterytracker.data.db.ChargeSession
import com.batterytracker.data.db.DailyCareRecord
import com.batterytracker.data.db.DischargeSession
import com.batterytracker.data.repository.ChargeRepository
import com.batterytracker.databinding.FragmentHomeBinding
import com.batterytracker.service.ChargingService
import com.batterytracker.ui.MainActivity
import com.batterytracker.utils.BatteryHealthEngine
import com.batterytracker.utils.BatteryUtils
import com.batterytracker.utils.ChargingTechDetector
import com.batterytracker.utils.MotionUtils
import com.batterytracker.utils.ThemeManager
import com.batterytracker.utils.UsageAndNetworkStatsHelper

class HomeFragment : Fragment() {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!

    private val viewModel: HomeViewModel by viewModels {
        val db = ChargeDatabase.getInstance(requireContext())
        HomeViewModelFactory(ChargeRepository(db.chargeSessionDao(), db.chargeTelemetryDao(), db.batteryUsageDao()))
    }

    private var cachedAllSessions: List<ChargeSession> = emptyList()
    private var cachedCareRecords: List<DailyCareRecord> = emptyList()
    private var cachedDischarge: DischargeSession? = null

    private lateinit var sessionAdapter: SessionAdapter
    private var displayedPercent: Int = -1
    private var lastIsCharging: Boolean? = null
    private var lastPlugged: Int = -1
    private var currentActiveSession: ChargeSession? = null
    private var dotPulseAnimator: ObjectAnimator? = null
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

        MotionUtils.applyTactilePress(binding.btnQuickSettings)
        MotionUtils.applyTactilePress(binding.llTodayBadge)
        MotionUtils.applyTactilePress(binding.cardHealthSnapshot)
        MotionUtils.applyTactilePress(binding.btnOpenHealthUsage)

        binding.btnQuickSettings.setOnClickListener {
            (activity as? MainActivity)?.navigateToTab(R.id.settingsFragment)
        }
        binding.cardHealthSnapshot.setOnClickListener {
            (activity as? MainActivity)?.navigateToTab(R.id.graphFragment)
        }
        binding.btnOpenHealthUsage.setOnClickListener {
            (activity as? MainActivity)?.navigateToTab(R.id.graphFragment)
        }
        binding.tvSeeAll.setOnClickListener {
            (activity as? MainActivity)?.navigateToTab(R.id.calendarFragment)
        }

        setupRecyclerView()
        observeData()

        binding.swipeRefresh.setOnRefreshListener {
            viewModel.refreshToday()
            refreshBatterySnapshot()
            refreshHealthCard()
            binding.swipeRefresh.isRefreshing = false
        }

        refreshBatterySnapshot()
        refreshHealthCard()
        MotionUtils.staggerEnter(binding.cardBattery, binding.cardHealthSnapshot, binding.rvSessions)
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshToday()
        binding.animatedBatteryView.startAnimation()
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        ContextCompat.registerReceiver(
            requireContext(),
            batteryReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        batteryReceiverRegistered = true
        refreshBatterySnapshot()
        refreshHealthCard()
    }

    override fun onPause() {
        super.onPause()
        binding.animatedBatteryView.stopAnimation()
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

        val telemetry = ChargingTechDetector.readLiveTelemetry(requireContext(), intent)
        binding.animatedBatteryView.updateState(
            isCharging = isCharging,
            percent = batteryPct,
            watts = telemetry.powerWatts
        )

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
        if (from == to || MotionUtils.isReducedMotionEnabled(requireContext())) {
            binding.tvBatteryPercent.text = to.toString()
            return
        }
        percentAnimator = ValueAnimator.ofInt(from, to).apply {
            duration = 260L
            interpolator = MotionUtils.EASE_OUT_EXPO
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
        if (MotionUtils.isReducedMotionEnabled(fill.context)) {
            fill.scaleX = targetScale
            return
        }
        fill.animate()
            .scaleX(targetScale)
            .setDuration(260L)
            .setInterpolator(MotionUtils.EASE_OUT_EXPO)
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
    }

    private fun stopPulseAnimations() {
        dotPulseAnimator?.cancel()
        dotPulseAnimator = null
        _binding?.vStatusDot?.alpha = 1f
    }

    private fun setupRecyclerView() {
        sessionAdapter = SessionAdapter()
        binding.rvSessions.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = sessionAdapter
            setItemViewCacheSize(10)
        }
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

        viewModel.allSessions.observe(viewLifecycleOwner) { list ->
            cachedAllSessions = list
            refreshHealthCard()
        }

        viewModel.recentCareRecords.observe(viewLifecycleOwner) { records ->
            cachedCareRecords = records
            refreshHealthCard()
        }

        viewModel.activeDischarge.observe(viewLifecycleOwner) { d ->
            cachedDischarge = d
            refreshHealthCard()
        }
    }

    private fun refreshHealthCard() {
        val b = _binding ?: return
        val ctx = context ?: return
        val summary = BatteryHealthEngine.buildHealthSummary(ctx, cachedAllSessions, cachedCareRecords)
        b.tvHomeHealthValue.text = summary.healthPercent?.let { "$it%" } ?: "Calibrating"
        b.tvHomeHealthNote.text = summary.healthSourceNote
        b.tvHomeCycles.text = if (summary.isHardwareCycleCount) {
            "${summary.cycleCount} cycles"
        } else {
            "${summary.cycleCount} est."
        }
        b.tvHomeCareScore.text = summary.careScore?.let { "$it/100" } ?: "<3 logs"

        val healthScale = ((summary.healthPercent ?: 100).coerceIn(10, 100) / 100f)
        b.vHomeHealthFill.pivotX = 0f
        if (MotionUtils.isReducedMotionEnabled(ctx)) {
            b.vHomeHealthFill.scaleX = healthScale
        } else {
            b.vHomeHealthFill.animate().scaleX(healthScale).setDuration(240L).setInterpolator(MotionUtils.EASE_OUT_QUINT).start()
        }

        val discharge = cachedDischarge
        val osScreenOn = if (discharge != null) {
            UsageAndNetworkStatsHelper.queryScreenAndAppUsage(
                ctx,
                discharge.startTime,
                System.currentTimeMillis(),
                0
            ).first
        } else null
        val screenOnMs = osScreenOn ?: discharge?.screenOnMs ?: 0L
        b.tvHomeScreenOn.text = BatteryUtils.formatSpacedDuration(screenOnMs)
    }

    override fun onDestroyView() {
        percentAnimator?.cancel()
        percentAnimator = null
        stopPulseAnimations()
        // Reset cached view state so returning to Home always repaints the newly inflated view
        displayedPercent = -1
        lastIsCharging = null
        lastPlugged = -1
        super.onDestroyView()
        _binding = null
    }
}
