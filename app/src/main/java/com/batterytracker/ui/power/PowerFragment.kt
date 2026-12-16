package com.batterytracker.ui.power

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.batterytracker.R
import com.batterytracker.databinding.FragmentPowerBinding
import com.batterytracker.utils.ChargingTechDetector
import com.batterytracker.utils.ChargingTechResult
import com.batterytracker.utils.LivePowerTelemetry
import com.batterytracker.utils.MotionUtils
import com.batterytracker.utils.SupportedTechItem
import com.batterytracker.utils.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class PowerFragment : Fragment() {

    private data class TechRowHolder(
        val key: String,
        val root: View,
        val dot: View,
        val nameView: TextView,
        val badgeView: TextView
    )

    private var _binding: FragmentPowerBinding? = null
    private val binding get() = _binding!!

    private var receiverRegistered = false
    private var pollingJob: Job? = null
    private val deviceHardware by lazy { ChargingTechDetector.getDeviceHardwareInfo() }
    private val techRowHolders = mutableListOf<TechRowHolder>()
    private var lastActiveProtocolKey: String? = null
    private var lastCurrentMa: Int = 0
    private var lastVoltageVolts: Float = 0f
    private var lastPowerWatts: Float = 0f

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            refreshDashboard(intent)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentPowerBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        bindDeviceHardware()
        buildSupportedTechRowsOnce(ChargingTechDetector.getSupportedTechnologies(deviceHardware, "none"))
        refreshDashboard(null)
    }

    override fun onResume() {
        super.onResume()
        binding.batteryFlowView.startAnimation()
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        ContextCompat.registerReceiver(
            requireContext(),
            batteryReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        receiverRegistered = true
        startLivePolling()
        refreshDashboard(null)
    }

    override fun onPause() {
        super.onPause()
        binding.batteryFlowView.stopAnimation()
        pollingJob?.cancel()
        pollingJob = null
        if (receiverRegistered) {
            try {
                requireContext().unregisterReceiver(batteryReceiver)
            } catch (_: Exception) {
            }
            receiverRegistered = false
        }
    }

    private fun startLivePolling() {
        pollingJob?.cancel()
        pollingJob = viewLifecycleOwner.lifecycleScope.launch {
            while (isActive) {
                delay(1_500L)
                val appCtx = context?.applicationContext ?: continue
                val snapshot = withContext(Dispatchers.Default) {
                    val telemetry = ChargingTechDetector.readLiveTelemetry(appCtx, null)
                    val tech = ChargingTechDetector.detectActiveProtocol(telemetry, deviceHardware)
                    telemetry to tech
                }
                if (_binding != null && isAdded) {
                    applyDashboardState(snapshot.first, snapshot.second)
                }
            }
        }
    }

    private fun bindDeviceHardware() {
        binding.tvPhoneBrand.text = "${deviceHardware.manufacturer} (${deviceHardware.brand})"
        binding.tvPhoneModel.text = deviceHardware.model
        binding.tvPhoneSoc.text = "${deviceHardware.socModel} (${deviceHardware.hardware})"
        binding.tvPhoneOs.text = deviceHardware.androidVersion
    }

    private fun refreshDashboard(batteryIntent: Intent?) {
        if (_binding == null) return
        val ctx = requireContext()
        val telemetry = ChargingTechDetector.readLiveTelemetry(ctx, batteryIntent)
        val techResult = ChargingTechDetector.detectActiveProtocol(telemetry, deviceHardware)
        applyDashboardState(telemetry, techResult)
    }

    private fun applyDashboardState(
        telemetry: LivePowerTelemetry,
        techResult: ChargingTechResult
    ) {
        if (_binding == null) return
        val ctx = requireContext()

        binding.tvLivePlugPill.text = "${telemetry.plugLabel} • ${telemetry.batteryPercent}%"
        binding.tvProtocolName.text = techResult.protocolName
        binding.tvProtocolDetail.text = techResult.detailSummary
        binding.tvProtocolConfidence.text = techResult.confidenceNote

        val green = ThemeManager.resolveColor(ctx, R.attr.btAccentGreen)
        val amber = ThemeManager.resolveColor(ctx, R.attr.btAccentAmber)
        val red = ThemeManager.resolveColor(ctx, R.attr.btAccentRed)
        val hint = ThemeManager.resolveColor(ctx, R.attr.btTextHint)
        binding.vProtocolDot.background.setTint(if (telemetry.isCharging) green else hint)

        binding.batteryFlowView.updateScenario(
            isCharging = telemetry.isCharging,
            percent = telemetry.batteryPercent,
            watts = telemetry.powerWatts,
            plugLabel = telemetry.plugLabel
        )
        if (telemetry.isCharging) {
            binding.tvFlowStatusLabel.text = "CHARGING IN • ${telemetry.plugLabel.uppercase()}"
            binding.tvFlowStatusLabel.setTextColor(green)
            binding.tvFlowRate.text = String.format(
                Locale.getDefault(),
                "+%.1f W • %d mA",
                telemetry.powerWatts,
                telemetry.currentMa
            )
        } else {
            val drainColor = if (telemetry.batteryPercent <= 20) red else amber
            binding.tvFlowStatusLabel.text = "DISCHARGING • SYSTEM LOAD"
            binding.tvFlowStatusLabel.setTextColor(drainColor)
            binding.tvFlowRate.text = String.format(
                Locale.getDefault(),
                "-%.1f W • %d mA",
                telemetry.powerWatts,
                telemetry.currentMa
            )
        }

        MotionUtils.animateIntText(
            binding.tvLiveCurrent,
            lastCurrentMa,
            telemetry.currentMa
        ) { "${it} mA" }
        lastCurrentMa = telemetry.currentMa
        binding.tvAvgCurrent.text = "avg ${telemetry.avgCurrentMa} mA"

        MotionUtils.animateFloatText(
            binding.tvLiveVoltage,
            lastVoltageVolts,
            telemetry.voltageVolts
        ) { String.format(Locale.getDefault(), "%.2f V", it) }
        lastVoltageVolts = telemetry.voltageVolts
        binding.tvLiveVoltageMv.text = "${telemetry.voltageMv} mV"

        MotionUtils.animateFloatText(
            binding.tvLivePower,
            lastPowerWatts,
            telemetry.powerWatts
        ) { String.format(Locale.getDefault(), "%.1f W", it) }
        lastPowerWatts = telemetry.powerWatts
        binding.tvLiveTemp.text = String.format(Locale.getDefault(), "%.1f °C", telemetry.temperatureC)

        val negotiatedPart = if (telemetry.negotiatedMaxVoltageMv != null && telemetry.negotiatedMaxCurrentMa != null) {
            " • Negotiated max: ${telemetry.negotiatedMaxVoltageMv / 1000f}V / ${telemetry.negotiatedMaxCurrentMa}mA"
        } else ""
        binding.tvBatteryMetaStrip.text =
            "Tech: ${telemetry.batteryTechnology} • Health: ${telemetry.healthLabel}$negotiatedPart"

        updateActiveTechHighlight(techResult.protocolKey)
    }

    private fun buildSupportedTechRowsOnce(items: List<SupportedTechItem>) {
        val container = binding.llSupportedTechs
        container.removeAllViews()
        techRowHolders.clear()
        val inflater = LayoutInflater.from(requireContext())

        items.forEach { item ->
            val row = inflater.inflate(R.layout.item_supported_tech, container, false)
            val dot = row.findViewById<View>(R.id.v_tech_dot)
            val tvName = row.findViewById<TextView>(R.id.tv_tech_name)
            val tvSpec = row.findViewById<TextView>(R.id.tv_tech_spec)
            val tvBadge = row.findViewById<TextView>(R.id.tv_tech_active_badge)

            tvName.text = item.name
            tvSpec.text = item.spec
            container.addView(row)
            techRowHolders += TechRowHolder(item.key, row, dot, tvName, tvBadge)
        }
        lastActiveProtocolKey = null
    }

    private fun updateActiveTechHighlight(activeKey: String) {
        if (lastActiveProtocolKey == activeKey) return
        lastActiveProtocolKey = activeKey

        val ctx = requireContext()
        val green = ThemeManager.resolveColor(ctx, R.attr.btAccentGreen)
        val textPrimary = ThemeManager.resolveColor(ctx, R.attr.btTextPrimary)
        val hint = ThemeManager.resolveColor(ctx, R.attr.btTextHint)

        techRowHolders.forEach { holder ->
            val isActive = holder.key == activeKey
            if (isActive) {
                holder.root.setBackgroundResource(R.drawable.bg_tech_item_active)
                holder.dot.background.setTint(green)
                holder.nameView.setTextColor(green)
                holder.badgeView.visibility = View.VISIBLE
            } else {
                holder.root.setBackgroundResource(R.drawable.bg_tech_item_inactive)
                holder.dot.background.setTint(hint)
                holder.nameView.setTextColor(textPrimary)
                holder.badgeView.visibility = View.GONE
            }
        }
    }

    override fun onDestroyView() {
        pollingJob?.cancel()
        pollingJob = null
        techRowHolders.clear()
        lastActiveProtocolKey = null
        lastCurrentMa = 0
        lastVoltageVolts = 0f
        lastPowerWatts = 0f
        super.onDestroyView()
        _binding = null
    }
}
