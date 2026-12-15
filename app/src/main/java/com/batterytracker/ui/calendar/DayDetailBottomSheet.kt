package com.batterytracker.ui.calendar

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import com.batterytracker.R
import com.batterytracker.data.db.ChargeDatabase
import com.batterytracker.data.repository.ChargeRepository
import com.batterytracker.databinding.BottomSheetDayDetailBinding
import com.batterytracker.ui.SharedCalendarViewModel
import com.batterytracker.ui.home.SessionAdapter
import com.batterytracker.utils.BatteryUtils
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class DayDetailBottomSheet : BottomSheetDialogFragment() {

    private var _binding: BottomSheetDayDetailBinding? = null
    private val binding get() = _binding!!

    private val sharedCalendarViewModel: SharedCalendarViewModel by activityViewModels()

    private val viewModel: CalendarViewModel by viewModels {
        val db = ChargeDatabase.getInstance(requireContext())
        CalendarViewModelFactory(ChargeRepository(db.chargeSessionDao()))
    }

    private lateinit var sessionAdapter: SessionAdapter

    companion object {
        const val TAG = "DayDetailBottomSheet"
        private const val ARG_DATE = "arg_date"

        fun newInstance(date: String): DayDetailBottomSheet {
            return DayDetailBottomSheet().apply {
                arguments = Bundle().apply {
                    putString(ARG_DATE, date)
                }
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetDayDetailBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val date = arguments?.getString(ARG_DATE) ?: return

        binding.tvDayHeader.text = BatteryUtils.formatDateNice(date)

        sessionAdapter = SessionAdapter()
        binding.rvDaySessions.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = sessionAdapter
        }

        binding.btnViewDayCurve.setOnClickListener {
            sharedCalendarViewModel.selectDate(date, null)
            dismiss()
            val navController = requireActivity().let {
                androidx.navigation.Navigation.findNavController(it, R.id.nav_host_fragment)
            }
            navController.navigate(R.id.graphFragment)
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.getSessionsForDate(date).collectLatest { sessions ->
                sessionAdapter.submitList(sessions)

                if (sessions.isEmpty()) {
                    binding.llEmptyDay.visibility = View.VISIBLE
                    binding.rvDaySessions.visibility = View.GONE
                    binding.btnViewDayCurve.visibility = View.GONE
                    binding.tvDaySummary.text = "0 charges • Total time: 0m"
                } else {
                    binding.llEmptyDay.visibility = View.GONE
                    binding.rvDaySessions.visibility = View.VISIBLE
                    binding.btnViewDayCurve.visibility = View.VISIBLE

                    val totalDurationMs = sessions.sumOf { session ->
                        val end = session.endTime ?: System.currentTimeMillis()
                        (end - session.startTime).coerceAtLeast(0L)
                    }
                    val totalGain = sessions.sumOf { session ->
                        val end = session.endPercent ?: session.startPercent
                        maxOf(0, end - session.startPercent)
                    }
                    val durationText = BatteryUtils.formatTotalDuration(totalDurationMs)
                    val label = if (sessions.size == 1) "charge" else "charges"
                    binding.tvDaySummary.text = "${sessions.size} $label • +$totalGain% • Total: $durationText"
                }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
