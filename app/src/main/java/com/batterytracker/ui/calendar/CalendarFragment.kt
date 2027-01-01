package com.batterytracker.ui.calendar

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import com.batterytracker.R
import com.batterytracker.data.db.ChargeDatabase
import com.batterytracker.data.repository.ChargeRepository
import com.batterytracker.databinding.FragmentCalendarBinding
import com.batterytracker.ui.SharedCalendarViewModel
import com.batterytracker.utils.BatteryUtils
import com.batterytracker.utils.ThemeManager
import com.kizitonwose.calendar.core.CalendarDay
import com.kizitonwose.calendar.core.DayPosition
import com.kizitonwose.calendar.view.MonthDayBinder
import com.kizitonwose.calendar.view.ViewContainer
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

class CalendarFragment : Fragment() {

    private var _binding: FragmentCalendarBinding? = null
    private val binding get() = _binding!!

    private val sharedCalendarViewModel: SharedCalendarViewModel by activityViewModels()

    private val viewModel: CalendarViewModel by viewModels {
        val db = ChargeDatabase.getInstance(requireContext())
        CalendarViewModelFactory(ChargeRepository(db.chargeSessionDao()))
    }

    private var datesWithData = emptySet<String>()
    private var selectedDate: LocalDate? = LocalDate.now()
    private val dateFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val titleFormatter = DateTimeFormatter.ofPattern("MMMM yyyy")

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentCalendarBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupCalendar()
        observeData()
    }

    private fun setupCalendar() {
        val currentMonth = YearMonth.now()
        val startMonth = currentMonth.minusMonths(24)
        val endMonth = currentMonth.plusMonths(3)

        class DayViewContainer(view: View) : ViewContainer(view) {
            val tvDay: TextView = view.findViewById(R.id.tv_day)
            val dotView: View = view.findViewById(R.id.view_dot)
        }

        binding.calendarView.dayBinder = object : MonthDayBinder<DayViewContainer> {
            override fun create(view: View) = DayViewContainer(view)
            override fun bind(container: DayViewContainer, data: CalendarDay) {
                val ctx = requireContext()
                container.tvDay.text = data.date.dayOfMonth.toString()
                val dateStr = data.date.format(dateFormatter)

                if (data.position == DayPosition.MonthDate) {
                    val isSelected = data.date == selectedDate
                    val isToday = data.date == LocalDate.now()

                    when {
                        isSelected -> {
                            container.tvDay.setBackgroundResource(R.drawable.bg_selected_day)
                            container.tvDay.setTextColor(ctx.getColor(R.color.text_on_green))
                        }
                        isToday -> {
                            container.tvDay.setBackgroundResource(R.drawable.bg_today_circle)
                            container.tvDay.setTextColor(ThemeManager.resolveColor(ctx, R.attr.btAccentGreen))
                        }
                        else -> {
                            container.tvDay.background = null
                            container.tvDay.setTextColor(ThemeManager.resolveColor(ctx, R.attr.btTextPrimary))
                        }
                    }

                    container.dotView.visibility =
                        if (datesWithData.contains(dateStr)) View.VISIBLE else View.INVISIBLE

                    container.view.setOnClickListener {
                        val oldDate = selectedDate
                        selectedDate = data.date
                        oldDate?.let { binding.calendarView.notifyDateChanged(it) }
                        binding.calendarView.notifyDateChanged(data.date)

                        sharedCalendarViewModel.selectDate(dateStr)

                        if (parentFragmentManager.findFragmentByTag(DayDetailBottomSheet.TAG) == null) {
                            DayDetailBottomSheet.newInstance(dateStr)
                                .show(parentFragmentManager, DayDetailBottomSheet.TAG)
                        }
                    }
                } else {
                    container.tvDay.background = null
                    container.tvDay.setTextColor(ThemeManager.resolveColor(ctx, R.attr.btTextHint))
                    container.dotView.visibility = View.INVISIBLE
                    container.view.setOnClickListener(null)
                }
            }
        }

        binding.calendarView.monthScrollListener = { month ->
            binding.tvCurrentMonth.text = month.yearMonth.format(titleFormatter)
            viewModel.setVisibleMonth(month.yearMonth)
        }

        binding.calendarView.setup(startMonth, endMonth, DayOfWeek.MONDAY)
        binding.calendarView.scrollToMonth(currentMonth)
        binding.tvCurrentMonth.text = currentMonth.format(titleFormatter)

        binding.btnPrevMonth.setOnClickListener {
            binding.calendarView.findFirstVisibleMonth()?.let {
                binding.calendarView.smoothScrollToMonth(it.yearMonth.minusMonths(1))
            }
        }

        binding.btnNextMonth.setOnClickListener {
            binding.calendarView.findFirstVisibleMonth()?.let {
                binding.calendarView.smoothScrollToMonth(it.yearMonth.plusMonths(1))
            }
        }
    }

    private fun observeData() {
        viewModel.datesWithSessions.observe(viewLifecycleOwner) { dates ->
            if (datesWithData != dates) {
                datesWithData = dates
                binding.calendarView.notifyCalendarChanged()
            }
        }

        sharedCalendarViewModel.syncedDate.observe(viewLifecycleOwner) { synced ->
            runCatching { LocalDate.parse(synced, dateFormatter) }.getOrNull()?.let { parsed ->
                if (selectedDate != parsed) {
                    val old = selectedDate
                    selectedDate = parsed
                    old?.let { binding.calendarView.notifyDateChanged(it) }
                    binding.calendarView.notifyDateChanged(parsed)
                }
            }
        }

        viewModel.visibleMonth.observe(viewLifecycleOwner) { month ->
            binding.tvMonthSummaryTitle.text = "${month.format(titleFormatter).uppercase()} SUMMARY"
        }

        viewModel.monthSessions.observe(viewLifecycleOwner) { sessions ->
            val totalAdded = sessions.sumOf { s ->
                val end = s.endPercent ?: s.startPercent
                maxOf(0, end - s.startPercent)
            }
            val totalDuration = sessions.sumOf { s ->
                val end = s.endTime ?: System.currentTimeMillis()
                (end - s.startTime).coerceAtLeast(0L)
            }
            binding.tvMonthCharges.text = sessions.size.toString()
            binding.tvMonthAdded.text = "+$totalAdded%"
            binding.tvMonthDuration.text = BatteryUtils.formatTotalDuration(totalDuration)
            binding.tvMonthActiveDays.text = sessions.map { it.date }.distinct().size.toString()
            val count = sessions.size
            binding.tvMonthAvgDuration.text = if (count > 0) {
                BatteryUtils.formatTotalDuration(totalDuration / count)
            } else "—"
            binding.tvMonthAvgGain.text = if (count > 0) {
                String.format(java.util.Locale.getDefault(), "+%.1f%%", totalAdded.toDouble() / count)
            } else "—"
            val longest = sessions.maxOfOrNull { s ->
                ((s.endTime ?: System.currentTimeMillis()) - s.startTime).coerceAtLeast(0L)
            }
            binding.tvMonthLongest.text = longest?.let { BatteryUtils.formatTotalDuration(it) } ?: "—"
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
