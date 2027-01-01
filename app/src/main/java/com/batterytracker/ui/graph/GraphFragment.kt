package com.batterytracker.ui.graph

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import com.batterytracker.R
import com.batterytracker.data.db.ChargeDatabase
import com.batterytracker.ui.session.ChargeSessionDetailSheet
import com.batterytracker.data.db.ChargeSession
import com.batterytracker.data.db.ChargeTelemetryPoint
import com.batterytracker.data.repository.ChargeRepository
import com.batterytracker.databinding.FragmentGraphBinding
import com.batterytracker.databinding.ItemUsageAppRowBinding
import com.batterytracker.ui.MainActivity
import com.batterytracker.ui.SharedCalendarViewModel
import com.batterytracker.utils.BatteryHealthEngine
import com.batterytracker.utils.BatteryUtils
import com.batterytracker.utils.MotionUtils
import com.batterytracker.utils.ThemeManager
import com.batterytracker.utils.UsageAndNetworkStatsHelper
import com.github.mikephil.charting.animation.Easing
import com.github.mikephil.charting.components.Legend
import com.github.mikephil.charting.components.XAxis
import com.github.mikephil.charting.components.YAxis
import com.github.mikephil.charting.data.Entry
import com.github.mikephil.charting.data.LineData
import com.github.mikephil.charting.data.LineDataSet
import com.github.mikephil.charting.formatter.ValueFormatter
import com.github.mikephil.charting.highlight.Highlight
import com.github.mikephil.charting.listener.OnChartValueSelectedListener
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

class GraphFragment : Fragment() {

    private var _binding: FragmentGraphBinding? = null
    private val binding get() = _binding!!

    private val sharedCalendarViewModel: SharedCalendarViewModel by activityViewModels()

    private val viewModel: GraphViewModel by viewModels {
        val db = ChargeDatabase.getInstance(requireContext())
        GraphViewModelFactory(
            ChargeRepository(db.chargeSessionDao(), db.chargeTelemetryDao(), db.batteryUsageDao())
        )
    }

    private enum class SectionFilter { USAGE, CHARGING }
    private enum class RunsFilter { ALL_UNPLUGS, FROM_100 }
    private var currentSectionFilter = SectionFilter.USAGE
    private var currentRunsFilter = RunsFilter.ALL_UNPLUGS
    private var latestUsageState: UsageAndHealthUiState? = null

    private val dateFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private var currentCurvePoints: List<ChargeTelemetryPoint> = emptyList()
    private var lastChipRenderKey: String? = null
    private var selectedDailyBarDate: String? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentGraphBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupSectionFilter()
        setupCurveControls()
        setupCurveChart()
        setupRangeChips()
        setupDailyChart()
        setupTimelineListener()
        observeData()
    }

    override fun onResume() {
        super.onResume()
        latestUsageState?.let { renderUsageAndHealth(it) }
    }

    private fun setupSectionFilter() {
        MotionUtils.applyTactilePress(binding.chipSectionUsage)
        MotionUtils.applyTactilePress(binding.chipSectionCharging)
        MotionUtils.applyTactilePress(binding.btnUsageAccessBanner)
        MotionUtils.applyTactilePress(binding.chipRunsAll)
        MotionUtils.applyTactilePress(binding.chipRunsFull)

        binding.chipSectionUsage.setOnClickListener { applySectionFilter(SectionFilter.USAGE) }
        binding.chipSectionCharging.setOnClickListener { applySectionFilter(SectionFilter.CHARGING) }
        binding.chipRunsAll.setOnClickListener { applyRunsFilter(RunsFilter.ALL_UNPLUGS) }
        binding.chipRunsFull.setOnClickListener { applyRunsFilter(RunsFilter.FROM_100) }
        binding.btnUsageAccessBanner.setOnClickListener {
            runCatching { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        }
        binding.dischargeCurveView.onPointSelected = { pt ->
            _binding?.let { b ->
                if (pt == null) {
                    b.tvDischargePointDetail.text = "Slide curve to inspect • Green bar marks Screen Active"
                } else {
                    val state = if (pt.isScreenOn) "Screen Active" else "Idle / Screen Off"
                    b.tvDischargePointDetail.text =
                        "${BatteryUtils.formatTime(pt.timestamp)} • ${pt.percent}% • $state"
                }
            }
        }
        applySectionFilter(currentSectionFilter)
        applyRunsFilter(currentRunsFilter)
    }

    private fun applyRunsFilter(filter: RunsFilter) {
        currentRunsFilter = filter
        val ctx = requireContext()
        val green = ThemeManager.resolveColor(ctx, R.attr.btAccentGreen)
        val secondary = ThemeManager.resolveColor(ctx, R.attr.btTextSecondary)
        listOf(
            RunsFilter.ALL_UNPLUGS to binding.chipRunsAll,
            RunsFilter.FROM_100 to binding.chipRunsFull
        ).forEach { (key, chip) ->
            val active = key == filter
            chip.setBackgroundResource(if (active) R.drawable.bg_chip_active else R.drawable.bg_chip_inactive)
            chip.setTextColor(if (active) green else secondary)
            chip.setTypeface(chip.typeface, if (active) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
        latestUsageState?.let { renderRunsLists(it) }
    }

    private fun applySectionFilter(filter: SectionFilter) {
        currentSectionFilter = filter
        binding.llSectionUsageHealth.visibility =
            if (filter == SectionFilter.USAGE) View.VISIBLE else View.GONE
        binding.llSectionChargeGraphs.visibility =
            if (filter == SectionFilter.CHARGING) View.VISIBLE else View.GONE

        val ctx = requireContext()
        val green = ThemeManager.resolveColor(ctx, R.attr.btAccentGreen)
        val secondary = ThemeManager.resolveColor(ctx, R.attr.btTextSecondary)
        listOf(
            SectionFilter.USAGE to binding.chipSectionUsage,
            SectionFilter.CHARGING to binding.chipSectionCharging
        ).forEach { (key, chip) ->
            val active = key == filter
            chip.setBackgroundResource(if (active) R.drawable.bg_chip_active else R.drawable.bg_chip_inactive)
            chip.setTextColor(if (active) green else secondary)
            chip.setTypeface(chip.typeface, if (active) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
    }

    private fun setupCurveControls() {
        MotionUtils.applyTactilePress(binding.btnSyncCalendar)
        MotionUtils.applyTactilePress(binding.btnPrevCurveDay)
        MotionUtils.applyTactilePress(binding.btnNextCurveDay)

        binding.btnSyncCalendar.setOnClickListener {
            (activity as? MainActivity)?.navigateToTab(R.id.calendarFragment)
        }

        binding.btnPrevCurveDay.setOnClickListener {
            shiftSyncedDate(-1)
        }

        binding.btnNextCurveDay.setOnClickListener {
            shiftSyncedDate(1)
        }
    }

    private fun shiftSyncedDate(deltaDays: Long) {
        val current = sharedCalendarViewModel.syncedDate.value ?: BatteryUtils.todayDateString()
        val parsed = runCatching { LocalDate.parse(current, dateFormatter) }.getOrNull() ?: LocalDate.now()
        val next = parsed.plusDays(deltaDays)
        if (!next.isAfter(LocalDate.now())) {
            sharedCalendarViewModel.selectDate(next.format(dateFormatter), null)
        }
    }

    private fun setupCurveChart() {
        val ctx = requireContext()
        val secondaryColor = ThemeManager.resolveColor(ctx, R.attr.btTextSecondary)
        val greenColor = ThemeManager.resolveColor(ctx, R.attr.btAccentGreen)
        val blueColor = ThemeManager.resolveColor(ctx, R.attr.btAccentBlue)
        val gridColor = ThemeManager.resolveColor(ctx, R.attr.btChartGrid)

        binding.chartCurve.apply {
            setBackgroundColor(Color.TRANSPARENT)
            description.isEnabled = false
            setTouchEnabled(true)
            setPinchZoom(true)
            isDragEnabled = true
            setScaleEnabled(true)
            setDrawGridBackground(false)
            extraTopOffset = 10f
            setNoDataText("")

            legend.apply {
                isEnabled = true
                textColor = secondaryColor
                textSize = 11f
                form = Legend.LegendForm.LINE
                verticalAlignment = Legend.LegendVerticalAlignment.TOP
                horizontalAlignment = Legend.LegendHorizontalAlignment.LEFT
            }

            xAxis.apply {
                position = XAxis.XAxisPosition.BOTTOM
                axisMinimum = 0f
                axisMaximum = 100f
                granularity = 20f
                setLabelCount(6, true)
                setDrawGridLines(true)
                this.gridColor = gridColor
                setDrawAxisLine(false)
                textColor = secondaryColor
                textSize = 10f
                valueFormatter = object : ValueFormatter() {
                    override fun getFormattedValue(value: Float): String = "${value.toInt()}%"
                }
            }

            axisLeft.apply {
                setDrawGridLines(true)
                this.gridColor = gridColor
                setDrawAxisLine(false)
                textColor = greenColor
                textSize = 10f
                axisMinimum = 0f
                valueFormatter = object : ValueFormatter() {
                    override fun getFormattedValue(value: Float): String = "${value.toInt()} mA"
                }
            }

            axisRight.apply {
                isEnabled = true
                setDrawGridLines(false)
                setDrawAxisLine(false)
                textColor = blueColor
                textSize = 10f
                valueFormatter = object : ValueFormatter() {
                    override fun getFormattedValue(value: Float): String =
                        String.format(Locale.US, "%.2fV", value)
                }
            }

            setOnChartValueSelectedListener(object : OnChartValueSelectedListener {
                override fun onValueSelected(e: Entry?, h: Highlight?) {
                    val pct = e?.x?.toInt() ?: return
                    val point = currentCurvePoints.minByOrNull { kotlin.math.abs(it.batteryPercent - pct) } ?: return
                    binding.tvCurvePointDetail.visibility = View.VISIBLE
                    binding.tvCurvePointDetail.text = String.format(
                        Locale.getDefault(),
                        "%d%% • %d mA • %.2f V (%.1f W) • %s",
                        point.batteryPercent,
                        point.currentMa,
                        point.voltageMv / 1000f,
                        point.powerWatts,
                        point.detectedProtocol
                    )
                }

                override fun onNothingSelected() {
                    binding.tvCurvePointDetail.visibility = View.GONE
                }
            })
        }
    }

    private fun setupRangeChips() {
        MotionUtils.applyTactilePress(binding.chip7days)
        MotionUtils.applyTactilePress(binding.chip14days)
        MotionUtils.applyTactilePress(binding.chip30days)
        binding.chip7days.setOnClickListener { viewModel.setRange(7) }
        binding.chip14days.setOnClickListener { viewModel.setRange(14) }
        binding.chip30days.setOnClickListener { viewModel.setRange(30) }
    }

    private fun updateChipSelection(days: Int) {
        val ctx = requireContext()
        val activeTextColor = ThemeManager.resolveColor(ctx, R.attr.btAccentGreen)
        val inactiveTextColor = ThemeManager.resolveColor(ctx, R.attr.btTextSecondary)

        val pairs = listOf(
            7 to binding.chip7days,
            14 to binding.chip14days,
            30 to binding.chip30days
        )
        pairs.forEach { (value, chip: TextView) ->
            if (value == days) {
                chip.setBackgroundResource(R.drawable.bg_chip_active)
                chip.setTextColor(activeTextColor)
                chip.setTypeface(chip.typeface, android.graphics.Typeface.BOLD)
            } else {
                chip.setBackgroundResource(R.drawable.bg_chip_inactive)
                chip.setTextColor(inactiveTextColor)
                chip.setTypeface(null, android.graphics.Typeface.NORMAL)
            }
        }
    }

    private fun setupDailyChart() {
        MotionUtils.applyTactilePress(binding.tvDailySelectedDetail)
        binding.chartDaily.onDaySelected = { stat ->
            _binding?.let { b ->
                if (stat == null) {
                    selectedDailyBarDate = null
                    b.tvDailySelectedDetail.text = "Tap or slide any bar to inspect daily summary"
                } else {
                    selectedDailyBarDate = stat.date
                    val niceDate = BatteryUtils.shortDayAndDateLabel(stat.date)
                    if (stat.count == 0) {
                        b.tvDailySelectedDetail.text = "$niceDate • 0 recharges recorded"
                    } else {
                        val dur = formatMinutesSummary(stat.totalDurationMs)
                        val countWord = if (stat.count == 1) "1 recharge" else "${stat.count} recharges"
                        b.tvDailySelectedDetail.text =
                            "$niceDate • $countWord • +${stat.totalGainPercent}% • $dur  → Curve"
                    }
                }
            }
        }
        binding.tvDailySelectedDetail.setOnClickListener {
            selectedDailyBarDate?.let { date ->
                sharedCalendarViewModel.selectDate(date, null)
            }
        }
    }

    private fun formatMinutesSummary(durationMs: Long): String {
        val totalMin = (durationMs / 60_000L).toInt().coerceAtLeast(0)
        return when {
            totalMin < 1 -> "<1m"
            totalMin < 60 -> "${totalMin}m"
            else -> "${totalMin / 60}h ${totalMin % 60}m"
        }
    }

    private fun setupTimelineListener() {
        binding.timelineView.onSegmentSelected = { segment ->
            val session = segment.session
            val startStr = BatteryUtils.formatTime(session.startTime)
            val endStr = if (session.endTime != null) {
                BatteryUtils.formatTime(session.endTime)
            } else {
                "Now"
            }
            val duration = BatteryUtils.formatDuration(
                session.startTime,
                session.endTime ?: System.currentTimeMillis()
            )
            val pctStr = if (session.endPercent != null) {
                val gain = session.endPercent - session.startPercent
                "${session.startPercent}% → ${session.endPercent}% (+${maxOf(0, gain)}%)"
            } else {
                "${session.startPercent}% → Charging"
            }
            val dateLabel = BatteryUtils.shortDayAndDateLabel(session.date)
            binding.tvSelectedSessionDetail.visibility = View.VISIBLE
            binding.tvSelectedSessionDetail.text =
                "$dateLabel • $startStr → $endStr ($duration) • $pctStr"

            binding.tvSelectedSessionDetail.setOnClickListener {
                if (!childFragmentManager.isStateSaved &&
                    childFragmentManager.findFragmentByTag(ChargeSessionDetailSheet.TAG) == null
                ) {
                    ChargeSessionDetailSheet.newInstance(session.id)
                        .show(childFragmentManager, ChargeSessionDetailSheet.TAG)
                }
            }
            binding.tvSelectedSessionDetail.contentDescription = "View selected session statistics"
            // Sync curve to this session's date & session
            sharedCalendarViewModel.selectDate(session.date, session.id)
        }
    }

    private fun observeData() {
        sharedCalendarViewModel.syncedDate.observe(viewLifecycleOwner) { date ->
            binding.tvSyncedCurveDate.text = BatteryUtils.formatDateNice(date)
            viewModel.setCurveFilter(date, sharedCalendarViewModel.selectedSessionId.value)
        }

        sharedCalendarViewModel.selectedSessionId.observe(viewLifecycleOwner) { sessionId ->
            val date = sharedCalendarViewModel.syncedDate.value ?: BatteryUtils.todayDateString()
            viewModel.setCurveFilter(date, sessionId)
        }

        viewModel.curveState.observe(viewLifecycleOwner) { state ->
            renderSessionFilterChips(state.date, state.sessionsForDate, sharedCalendarViewModel.selectedSessionId.value)
            updateCurveChart(state.aggregatedPoints)
        }

        viewModel.selectedRange.observe(viewLifecycleOwner) { days ->
            updateChipSelection(days)
            binding.tvSelectedSessionDetail.visibility = View.GONE
        }

        viewModel.graphState.observe(viewLifecycleOwner) { state ->
            updateDailyBarChart(state.dailyStats, state.days)
            binding.timelineView.submitData(state.dateList, state.sessions)
        }

        viewModel.usageAndHealthState.observe(viewLifecycleOwner) { usageState ->
            latestUsageState = usageState
            renderUsageAndHealth(usageState)
        }
    }

    private fun renderUsageAndHealth(state: UsageAndHealthUiState) {
        val b = _binding ?: return
        val ctx = context ?: return
        val now = System.currentTimeMillis()
        val livePct = BatteryUtils.getCurrentBatteryPercent(ctx)
        val liveCounter = BatteryHealthEngine.readChargeCounterUah(ctx)
        val healthSummary = BatteryHealthEngine.buildHealthSummary(ctx, state.allSessions, state.careRecords14)

        b.tvAnalyticsHealthPct.text = healthSummary.healthPercent?.let { "$it%" } ?: "Calibrating"
        b.tvAnalyticsHealthNote.text = healthSummary.healthSourceNote
        b.tvAnalyticsCycles.text = if (healthSummary.isHardwareCycleCount) {
            "${healthSummary.cycleCount} cycles"
        } else {
            "${healthSummary.cycleCount} tracked cycles"
        }
        b.tvAnalyticsCareScore.text = healthSummary.careScore?.let { "$it/100" } ?: "<3 logs"
        b.tvAnalyticsCareNote.text = healthSummary.careScoreNote

        // Full-charge dwell (100%)
        val todayCare = state.careRecords14.firstOrNull { it.date == BatteryUtils.todayDateString() }
        b.tvTimeAt100Today.text = "${BatteryUtils.formatSpacedDuration(todayCare?.timeAt100Ms ?: 0L)} today"
        b.timeAt100Chart.submitRecords(state.careDates7, state.careRecords14)
        val avgAt100Ms = if (state.careDates7.isNotEmpty()) {
            state.careRecords14.filter { it.date in state.careDates7 }.sumOf { it.timeAt100Ms } / 7L
        } else 0L
        val defaultDwellLabel = "7-day avg: ${BatteryUtils.formatSpacedDuration(avgAt100Ms)}/day • Tap any bar to inspect"
        b.tvTimeAt100Avg.text = defaultDwellLabel
        b.timeAt100Chart.onDaySelected = { entry ->
            _binding?.let { vb ->
                if (entry == null) {
                    vb.tvTimeAt100Avg.text = defaultDwellLabel
                } else {
                    val dur = BatteryUtils.formatSpacedDuration(entry.durationMs)
                    vb.tvTimeAt100Avg.text = "${BatteryUtils.shortDayAndDateLabel(entry.date)} • $dur at 100%"
                }
            }
        }

        // Active Discharge & Sleep
        val active = state.activeDischarge ?: state.recentDischarges.firstOrNull()
        val hasAccess = UsageAndNetworkStatsHelper.hasUsageAccess(ctx)
        b.btnUsageAccessBanner.visibility = if (hasAccess) View.GONE else View.VISIBLE

        if (active == null) {
            b.tvUsageScreenOn.text = "0 m"
            b.tvUsageScreenOff.text = "0 m"
            b.tvUsageDeepSleep.text = "0%"
            b.tvUsageDeepSleepSub.text = "0 m doze"
            b.tvUsageDrainOn.text = "0.0%/hr"
            b.tvUsageDrainOff.text = "0.0%/hr"
            b.tvUsageTotalTime.text = "0 m"
            b.tvUsageBatteryUsed.text = "0% • 0 mAh"
            b.tvUsageProjectedFull.text = "Pending"
            b.tvUsageCycleBadge.text = "Standby"
            b.tvUsageUnpluggedMeta.text = "Unplug charger to track active battery drain"
            b.tvDischargePointDetail.text = "Slide curve to inspect • Green bar marks Screen Active"
            b.dischargeCurveView.submitData(emptyList(), 0L, livePct, livePct)
            renderRunsLists(state)
            return
        }

        val endT = active.endTime ?: now
        val nominalMah = when {
            healthSummary.measuredCapacityMah > 500f -> healthSummary.measuredCapacityMah
            healthSummary.designCapacityMah > 500f -> healthSummary.designCapacityMah
            else -> 5000f
        }
        val (osScreenOnMs, appList) = UsageAndNetworkStatsHelper.queryScreenAndAppUsage(
            ctx,
            active.startTime,
            endT,
            totalBatteryUsedMah = (((active.startPercent - (active.endPercent ?: livePct)).coerceAtLeast(0) / 100f) * nominalMah).toInt()
        )
        val summary = UsageAndNetworkStatsHelper.computeDrainSummary(
            session = active,
            currentPercent = livePct,
            currentChargeUah = liveCounter,
            nominalCapacityMah = nominalMah,
            osScreenOnMs = osScreenOnMs,
            nowMs = endT
        )

        val endPctDisplay = active.endPercent ?: livePct
        b.tvUsageCycleBadge.text = "${active.startPercent}% → $endPctDisplay%"
        b.tvUsageUnpluggedMeta.text = if (active.endTime == null) {
            "Active since ${BatteryUtils.formatTime(active.startTime)}"
        } else {
            "${BatteryUtils.shortDayAndDateLabel(active.date)} • ${BatteryUtils.formatTime(active.startTime)} → ${BatteryUtils.formatTime(endT)}"
        }
        b.dischargeCurveView.submitData(
            samples = state.activeSamples,
            unplugTimeMs = active.startTime,
            unplugPercent = active.startPercent,
            currentPercent = endPctDisplay,
            endTimeMs = endT
        )

        b.tvUsageScreenOn.text = BatteryUtils.formatSpacedDuration(summary.screenOnMs)
        b.tvUsageScreenOff.text = BatteryUtils.formatSpacedDuration(summary.screenOffMs)
        b.tvUsageDeepSleep.text = if (summary.screenOffMs >= 60_000L) "${summary.deepSleepPercentOfOff}%" else "0%"
        b.tvUsageDeepSleepSub.text = "${BatteryUtils.formatSpacedDuration(summary.deepSleepMs)} doze"
        b.tvUsageDrainOn.text = String.format(Locale.getDefault(), "%.1f%%/hr", summary.drainScreenOnPctPerHr)
        b.tvUsageDrainOff.text = String.format(Locale.getDefault(), "%.1f%%/hr", summary.drainScreenOffPctPerHr)
        b.tvUsageTotalTime.text = BatteryUtils.formatSpacedDuration(summary.totalMs)
        b.tvUsageBatteryUsed.text = "${summary.batteryUsedPercent}% • ${summary.batteryUsedMah} mAh"
        b.tvUsageProjectedFull.text = if (summary.projectedScreenOnPerFullChargeMs > 0L) {
            "~${BatteryUtils.formatSpacedDuration(summary.projectedScreenOnPerFullChargeMs)}"
        } else "≥3% drain"

        // Network Usage
        val net = UsageAndNetworkStatsHelper.queryNetworkUsageSince(ctx, active.startTime, endT)
        val wifiTotalMs = active.wifiScreenOnMs + active.wifiScreenOffMs
        val mobTotalMs = active.mobileScreenOnMs + active.mobileScreenOffMs
        b.tvNetWifiMain.text = "${UsageAndNetworkStatsHelper.formatBytes(net.wifiBytes)} • ${BatteryUtils.formatSpacedDuration(wifiTotalMs)}"
        b.tvNetWifiSub.text = "On ${BatteryUtils.formatSpacedDuration(active.wifiScreenOnMs)} • Off ${BatteryUtils.formatSpacedDuration(active.wifiScreenOffMs)}"
        b.tvNetMobileMain.text = "${UsageAndNetworkStatsHelper.formatBytes(net.mobileBytes)} • ${BatteryUtils.formatSpacedDuration(mobTotalMs)}"
        b.tvNetMobileSub.text = "On ${BatteryUtils.formatSpacedDuration(active.mobileScreenOnMs)} • Off ${BatteryUtils.formatSpacedDuration(active.mobileScreenOffMs)}"

        // App Battery Usage (with proportional BatteryTracker share bar)
        b.llAppDrainList.removeAllViews()
        b.tvAppDrainEmpty.visibility = if (appList.isEmpty()) View.VISIBLE else View.GONE
        b.tvAppDrainEmpty.text = if (hasAccess) {
            "No foreground app activity recorded yet for this cycle."
        } else {
            "Grant Usage Access in Settings to view app drain share."
        }
        val blue = ThemeManager.resolveColor(ctx, R.attr.btAccentBlue)
        val pm = ctx.packageManager
        appList.forEach { app ->
            val row = ItemUsageAppRowBinding.inflate(layoutInflater, b.llAppDrainList, false)
            row.vRowIndicator.visibility = View.GONE
            row.ivRowAppIcon.visibility = View.VISIBLE
            val iconDrawable = runCatching { pm.getApplicationIcon(app.packageName) }
                .getOrElse { pm.defaultActivityIcon }
            row.ivRowAppIcon.setImageDrawable(iconDrawable)
            row.tvRowTitle.text = app.appName
            row.tvRowSubtitle.text = "${BatteryUtils.formatSpacedDuration(app.foregroundMs)} active"
            row.tvRowValue.text = String.format(Locale.getDefault(), "%.0f%% • %d mAh", app.sharePercent, app.estimatedMah)
            row.tvRowValue.setTextColor(blue)
            row.flRowShareTrack.visibility = View.VISIBLE
            row.vRowShareFill.pivotX = 0f
            row.vRowShareFill.scaleX = (app.sharePercent / 100f).coerceIn(0.06f, 1f)
            b.llAppDrainList.addView(row.root)
        }

        renderRunsLists(state)
    }

    private fun renderRunsLists(state: UsageAndHealthUiState) {
        val b = _binding ?: return
        val ctx = context ?: return
        val now = System.currentTimeMillis()
        val livePct = BatteryUtils.getCurrentBatteryPercent(ctx)

        val showFull = currentRunsFilter == RunsFilter.FROM_100
        b.llFromFullList.removeAllViews()
        b.llDischargeHistoryList.removeAllViews()

        if (showFull) {
            b.llDischargeHistoryList.visibility = View.GONE
            b.tvDischargeHistoryEmpty.visibility = View.GONE
            b.llFromFullList.visibility = if (state.fullDischarges.isEmpty()) View.GONE else View.VISIBLE
            b.tvFromFullEmpty.visibility = if (state.fullDischarges.isEmpty()) View.VISIBLE else View.GONE

            state.fullDischarges.forEach { run ->
                val row = ItemUsageAppRowBinding.inflate(layoutInflater, b.llFromFullList, false)
                val runEnd = run.endTime ?: now
                val endPct = run.endPercent ?: livePct
                val elapsed = BatteryUtils.formatSpacedDuration(runEnd - run.startTime)
                val son = BatteryUtils.formatSpacedDuration(run.screenOnMs)
                row.tvRowTitle.text = if (run.endTime == null) "Active • Since ${BatteryUtils.formatTime(run.startTime)}" else "${BatteryUtils.shortDayAndDateLabel(run.date)} • ${BatteryUtils.formatTime(run.startTime)}"
                row.tvRowSubtitle.text = "${run.startPercent}% → $endPct% • $elapsed on battery"
                row.tvRowValue.text = son
                b.llFromFullList.addView(row.root)
            }
        } else {
            b.llFromFullList.visibility = View.GONE
            b.tvFromFullEmpty.visibility = View.GONE
            val history = state.recentDischarges.filter { it.endTime != null || state.recentDischarges.size == 1 }
            b.llDischargeHistoryList.visibility = if (history.isEmpty()) View.GONE else View.VISIBLE
            b.tvDischargeHistoryEmpty.visibility = if (history.isEmpty()) View.VISIBLE else View.GONE

            history.take(12).forEach { seg ->
                val row = ItemUsageAppRowBinding.inflate(layoutInflater, b.llDischargeHistoryList, false)
                val endStr = seg.endTime?.let { BatteryUtils.formatTime(it) } ?: "Now"
                val endPct = seg.endPercent ?: livePct
                val totalStr = BatteryUtils.formatSpacedDuration((seg.endTime ?: now) - seg.startTime)
                val sonStr = BatteryUtils.formatSpacedDuration(seg.screenOnMs)
                row.tvRowTitle.text = "${BatteryUtils.shortDayAndDateLabel(seg.date)}, ${BatteryUtils.formatTime(seg.startTime)} → $endStr"
                row.tvRowSubtitle.text = "Screen $sonStr • $totalStr total"
                row.tvRowValue.text = "${seg.startPercent}% → $endPct%"
                b.llDischargeHistoryList.addView(row.root)
            }
        }
    }

    private fun renderSessionFilterChips(
        date: String,
        sessions: List<ChargeSession>,
        selectedSessionId: Long?
    ) {
        val renderKey = "$date|$selectedSessionId|${sessions.joinToString(",") { "${it.id}:${it.endPercent}" }}"
        if (renderKey == lastChipRenderKey) return
        lastChipRenderKey = renderKey

        val container = binding.llCurveSessionChips
        container.removeAllViews()
        if (sessions.isEmpty()) {
            binding.hsvCurveSessions.visibility = View.GONE
            return
        }
        binding.hsvCurveSessions.visibility = View.VISIBLE

        val ctx = requireContext()
        val green = ThemeManager.resolveColor(ctx, R.attr.btAccentGreen)
        val secondary = ThemeManager.resolveColor(ctx, R.attr.btTextSecondary)
        val dp = resources.displayMetrics.density

        fun addChip(label: String, isActive: Boolean, onClick: () -> Unit) {
            val chip = TextView(ctx).apply {
                text = label
                textSize = 12f
                setPadding((14 * dp).toInt(), (6 * dp).toInt(), (14 * dp).toInt(), (6 * dp).toInt())
                setBackgroundResource(if (isActive) R.drawable.bg_chip_active else R.drawable.bg_chip_inactive)
                setTextColor(if (isActive) green else secondary)
                if (isActive) setTypeface(typeface, android.graphics.Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = (8 * dp).toInt() }
                setOnClickListener { onClick() }
            }
            container.addView(chip)
        }

        addChip("All Sessions (${sessions.size})", selectedSessionId == null) {
            sharedCalendarViewModel.selectDate(date, null)
        }
        sessions.forEach { session ->
            val timeStr = BatteryUtils.formatTime(session.startTime)
            val endPct = session.endPercent?.let { "$it%" } ?: "Now"
            addChip("$timeStr (${session.startPercent}%→$endPct)", selectedSessionId == session.id) {
                sharedCalendarViewModel.selectDate(date, session.id)
            }
        }
    }

    private fun updateCurveChart(points: List<ChargeTelemetryPoint>) {
        currentCurvePoints = points
        binding.tvCurvePointDetail.visibility = View.GONE

        if (points.isEmpty()) {
            binding.chartCurve.visibility = View.GONE
            binding.tvCurveEmpty.visibility = View.VISIBLE
            return
        }

        binding.chartCurve.visibility = View.VISIBLE
        binding.tvCurveEmpty.visibility = View.GONE

        val ctx = requireContext()
        val greenColor = ThemeManager.resolveColor(ctx, R.attr.btAccentGreen)
        val greenContainer = ThemeManager.resolveColor(ctx, R.attr.btAccentGreenContainer)
        val blueColor = ThemeManager.resolveColor(ctx, R.attr.btAccentBlue)

        val currentEntries = points.map { Entry(it.batteryPercent.toFloat(), it.currentMa.toFloat()) }
        val voltageEntries = points.map { Entry(it.batteryPercent.toFloat(), it.voltageMv / 1000f) }

        val maxMa = points.maxOf { it.currentMa }.toFloat()
        binding.chartCurve.axisLeft.axisMinimum = 0f
        binding.chartCurve.axisLeft.axisMaximum = (maxMa * 1.25f).coerceAtLeast(500f)

        val minV = (points.minOf { it.voltageMv } / 1000f - 0.15f).coerceAtLeast(2.5f)
        val maxV = (points.maxOf { it.voltageMv } / 1000f + 0.15f)
        binding.chartCurve.axisRight.axisMinimum = minV
        binding.chartCurve.axisRight.axisMaximum = maxV

        val currentSet = LineDataSet(currentEntries, "Current (mA)").apply {
            axisDependency = YAxis.AxisDependency.LEFT
            color = greenColor
            setCircleColor(greenColor)
            lineWidth = 2.4f
            circleRadius = if (points.size <= 15) 3.5f else 2f
            setDrawCircleHole(false)
            setDrawValues(false)
            mode = LineDataSet.Mode.HORIZONTAL_BEZIER
            setDrawFilled(true)
            fillColor = greenContainer
            fillAlpha = 140
        }

        val voltageSet = LineDataSet(voltageEntries, "Voltage (V)").apply {
            axisDependency = YAxis.AxisDependency.RIGHT
            color = blueColor
            setCircleColor(blueColor)
            lineWidth = 2.2f
            circleRadius = if (points.size <= 15) 3.5f else 2f
            setDrawCircleHole(false)
            setDrawValues(false)
            mode = LineDataSet.Mode.HORIZONTAL_BEZIER
        }

        binding.chartCurve.apply {
            data = LineData(currentSet, voltageSet)
            animateX(320, Easing.EaseOutCubic)
            invalidate()
        }
    }

    private fun updateDailyBarChart(stats: List<DailyRechargeChartView.DailyBarStat>, days: Int) {
        val totalCount = stats.sumOf { it.count }
        val avg = if (days > 0) totalCount.toFloat() / days else 0f
        val peak = stats.maxOfOrNull { it.count } ?: 0

        binding.tvAvgCharges.text =
            String.format(Locale.getDefault(), "%d total • avg %.1f/day", totalCount, avg)
        binding.tvPeakCharges.text = "Peak $peak"

        binding.chartDaily.submitStats(stats)
    }

    override fun onDestroyView() {
        lastChipRenderKey = null
        selectedDailyBarDate = null
        latestUsageState = null
        super.onDestroyView()
        _binding = null
    }
}
