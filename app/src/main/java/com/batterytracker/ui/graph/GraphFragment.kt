package com.batterytracker.ui.graph

import android.graphics.Color
import android.os.Bundle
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
import com.batterytracker.data.db.ChargeSession
import com.batterytracker.data.db.ChargeTelemetryPoint
import com.batterytracker.data.repository.ChargeRepository
import com.batterytracker.databinding.FragmentGraphBinding
import com.batterytracker.ui.MainActivity
import com.batterytracker.ui.SharedCalendarViewModel
import com.batterytracker.utils.BatteryUtils
import com.batterytracker.utils.ThemeManager
import com.github.mikephil.charting.animation.Easing
import com.github.mikephil.charting.components.Legend
import com.github.mikephil.charting.components.XAxis
import com.github.mikephil.charting.components.YAxis
import com.github.mikephil.charting.data.BarData
import com.github.mikephil.charting.data.BarDataSet
import com.github.mikephil.charting.data.BarEntry
import com.github.mikephil.charting.data.Entry
import com.github.mikephil.charting.data.LineData
import com.github.mikephil.charting.data.LineDataSet
import com.github.mikephil.charting.formatter.IndexAxisValueFormatter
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
        GraphViewModelFactory(ChargeRepository(db.chargeSessionDao(), db.chargeTelemetryDao()))
    }

    private val dateFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private var currentCurvePoints: List<ChargeTelemetryPoint> = emptyList()
    private var lastChipRenderKey: String? = null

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
        setupCurveControls()
        setupCurveChart()
        setupRangeChips()
        setupDailyChart()
        setupTimelineListener()
        observeData()
    }

    private fun setupCurveControls() {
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
        val ctx = requireContext()
        val secondaryColor = ThemeManager.resolveColor(ctx, R.attr.btTextSecondary)
        val gridColor = ThemeManager.resolveColor(ctx, R.attr.btChartGrid)

        binding.chartDaily.apply {
            setBackgroundColor(Color.TRANSPARENT)
            description.isEnabled = false
            legend.isEnabled = false
            setTouchEnabled(true)
            setPinchZoom(false)
            isDoubleTapToZoomEnabled = false
            setDrawGridBackground(false)
            setDrawBorders(false)
            setFitBars(true)
            setNoDataText("No charging sessions recorded yet")
            setNoDataTextColor(secondaryColor)

            xAxis.apply {
                position = XAxis.XAxisPosition.BOTTOM
                setDrawGridLines(false)
                setDrawAxisLine(false)
                textColor = secondaryColor
                textSize = 10f
                granularity = 1f
            }

            axisLeft.apply {
                setDrawGridLines(true)
                this.gridColor = gridColor
                setDrawAxisLine(false)
                textColor = secondaryColor
                textSize = 10f
                axisMinimum = 0f
                granularity = 1f
            }

            axisRight.isEnabled = false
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
            updateDailyBarChart(state.dailyCounts, state.days)
            binding.timelineView.submitData(state.dateList, state.sessions)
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

    private fun updateDailyBarChart(counts: List<Pair<String, Int>>, days: Int) {
        val ctx = requireContext()
        val greenColor = ThemeManager.resolveColor(ctx, R.attr.btAccentGreen)
        val blueColor = ThemeManager.resolveColor(ctx, R.attr.btAccentBlue)
        val secondaryColor = ThemeManager.resolveColor(ctx, R.attr.btTextSecondary)

        val totalCount = counts.sumOf { it.second }
        val avg = if (days > 0) totalCount.toFloat() / days else 0f
        binding.tvAvgCharges.text =
            String.format(Locale.getDefault(), "%d total • avg %.1f/day", totalCount, avg)

        val entries = counts.mapIndexed { index, (_, count) ->
            BarEntry(index.toFloat(), count.toFloat())
        }
        val labels = counts.map { (date, _) ->
            if (days <= 7) BatteryUtils.dayLabel(date) else BatteryUtils.shortDayAndDateLabel(date)
        }

        val dataSet = BarDataSet(entries, "Charges").apply {
            setGradientColor(greenColor, blueColor)
            valueTextColor = secondaryColor
            valueTextSize = 10f
            valueFormatter = object : ValueFormatter() {
                override fun getFormattedValue(value: Float): String {
                    val intVal = value.toInt()
                    return if (intVal > 0) intVal.toString() else ""
                }
            }
        }

        binding.chartDaily.apply {
            xAxis.valueFormatter = IndexAxisValueFormatter(labels)
            xAxis.labelCount = if (days <= 7) 7 else 6
            data = BarData(dataSet).apply {
                barWidth = if (days <= 7) 0.55f else 0.7f
            }
            animateY(360, Easing.EaseOutCubic)
            invalidate()
        }
    }

    override fun onDestroyView() {
        lastChipRenderKey = null
        super.onDestroyView()
        _binding = null
    }
}
