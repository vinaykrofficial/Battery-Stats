package com.batterytracker.ui.graph

import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import com.batterytracker.R
import com.batterytracker.data.db.ChargeDatabase
import com.batterytracker.data.repository.ChargeRepository
import com.batterytracker.databinding.FragmentGraphBinding
import com.batterytracker.utils.BatteryUtils
import com.batterytracker.utils.ThemeManager
import com.github.mikephil.charting.animation.Easing
import com.github.mikephil.charting.components.XAxis
import com.github.mikephil.charting.data.BarData
import com.github.mikephil.charting.data.BarDataSet
import com.github.mikephil.charting.data.BarEntry
import com.github.mikephil.charting.formatter.IndexAxisValueFormatter
import com.github.mikephil.charting.formatter.ValueFormatter
import java.util.Locale

class GraphFragment : Fragment() {

    private var _binding: FragmentGraphBinding? = null
    private val binding get() = _binding!!

    private val viewModel: GraphViewModel by viewModels {
        val db = ChargeDatabase.getInstance(requireContext())
        GraphViewModelFactory(ChargeRepository(db.chargeSessionDao()))
    }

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
        setupRangeChips()
        setupDailyChart()
        setupTimelineListener()
        observeData()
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
        }
    }

    private fun observeData() {
        viewModel.selectedRange.observe(viewLifecycleOwner) { days ->
            updateChipSelection(days)
            binding.tvSelectedSessionDetail.visibility = View.GONE
        }

        viewModel.graphState.observe(viewLifecycleOwner) { state ->
            updateDailyBarChart(state.dailyCounts, state.days)
            binding.timelineView.submitData(state.dateList, state.sessions)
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
            animateY(650, Easing.EaseInOutQuart)
            invalidate()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
