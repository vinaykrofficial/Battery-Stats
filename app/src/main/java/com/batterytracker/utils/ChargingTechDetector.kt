package com.batterytracker.utils

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import java.util.Locale
import kotlin.math.abs

data class LivePowerTelemetry(
    val batteryPercent: Int,
    val isCharging: Boolean,
    val pluggedType: Int,
    val plugLabel: String,
    val currentMa: Int,
    val avgCurrentMa: Int,
    val voltageMv: Int,
    val voltageVolts: Float,
    val powerWatts: Float,
    val negotiatedMaxVoltageMv: Int?,
    val negotiatedMaxCurrentMa: Int?,
    val temperatureC: Float,
    val batteryTechnology: String,
    val healthLabel: String
)

data class DeviceHardwareInfo(
    val manufacturer: String,
    val brand: String,
    val model: String,
    val deviceCode: String,
    val hardware: String,
    val socModel: String,
    val androidVersion: String
)

data class SupportedTechItem(
    val key: String,
    val name: String,
    val spec: String,
    val isActive: Boolean = false
)

data class ChargingTechResult(
    val protocolKey: String,
    val protocolName: String,
    val detailSummary: String,
    val confidenceNote: String
)

object ChargingTechDetector {

    fun getDeviceHardwareInfo(): DeviceHardwareInfo {
        val rawMfr = Build.MANUFACTURER.orEmpty().trim()
        val mfr = rawMfr.replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
        }.ifBlank { "Unknown" }

        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.orEmpty().takeIf { it.isNotBlank() && it != Build.UNKNOWN }
                ?: Build.HARDWARE.orEmpty()
        } else {
            Build.BOARD.orEmpty().ifBlank { Build.HARDWARE.orEmpty() }
        }

        return DeviceHardwareInfo(
            manufacturer = mfr,
            brand = Build.BRAND.orEmpty().replaceFirstChar {
                if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
            },
            model = Build.MODEL.orEmpty().ifBlank { "Android Device" },
            deviceCode = Build.DEVICE.orEmpty(),
            hardware = Build.HARDWARE.orEmpty(),
            socModel = soc.ifBlank { "Unknown SoC" },
            androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        )
    }

    fun readLiveTelemetry(context: Context, batteryIntent: Intent? = null): LivePowerTelemetry {
        val intent = batteryIntent
            ?: context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager

        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val percent = if (level >= 0 && scale > 0) {
            (level * 100) / scale
        } else {
            bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
        }

        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL ||
            plugged != 0

        val plugLabel = when (plugged) {
            BatteryManager.BATTERY_PLUGGED_AC -> "AC"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
            BatteryManager.BATTERY_PLUGGED_DOCK -> "Dock"
            else -> "Battery"
        }

        val rawCurrentNow = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val rawCurrentAvg = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)
        val currentMa = normalizeCurrentToMa(rawCurrentNow)
        val avgCurrentMa = normalizeCurrentToMa(rawCurrentAvg)

        val rawVoltage = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        val voltageMv = when {
            rawVoltage <= 0 -> 0
            rawVoltage < 100 -> rawVoltage * 1000
            else -> rawVoltage
        }
        val voltageVolts = voltageMv / 1000f
        val powerWatts = (currentMa.toLong() * voltageMv.toLong()) / 1_000_000f

        // Hidden framework extras available on Android 8-15 on supported kernels
        val maxVUv = intent?.getIntExtra("max_charging_voltage", -1) ?: -1
        val maxIUa = intent?.getIntExtra("max_charging_current", -1) ?: -1
        val negotiatedMaxV = maxVUv.takeIf { it > 0 }?.let { if (it > 100_000) it / 1000 else it }
        val negotiatedMaxI = maxIUa.takeIf { it > 0 }?.let { if (it > 25_000) it / 1000 else it }

        val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val tempC = tempTenths / 10f

        val tech = intent?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)
            ?.takeIf { it.isNotBlank() } ?: "Li-ion"

        val health = when (intent?.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheat"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over Voltage"
            BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
            else -> "Normal"
        }

        return LivePowerTelemetry(
            batteryPercent = percent,
            isCharging = isCharging,
            pluggedType = plugged,
            plugLabel = plugLabel,
            currentMa = currentMa,
            avgCurrentMa = avgCurrentMa,
            voltageMv = voltageMv,
            voltageVolts = voltageVolts,
            powerWatts = powerWatts,
            negotiatedMaxVoltageMv = negotiatedMaxV,
            negotiatedMaxCurrentMa = negotiatedMaxI,
            temperatureC = tempC,
            batteryTechnology = tech,
            healthLabel = health
        )
    }

    internal fun normalizeCurrentToMa(rawValue: Int): Int {
        if (rawValue == Int.MIN_VALUE || rawValue == Int.MAX_VALUE) return 0
        val magnitude = abs(rawValue)
        return if (magnitude > 25_000) magnitude / 1000 else magnitude
    }

    fun detectActiveProtocol(
        telemetry: LivePowerTelemetry,
        device: DeviceHardwareInfo = getDeviceHardwareInfo()
    ): ChargingTechResult = detectActiveProtocol(
        isCharging = telemetry.isCharging,
        pluggedType = telemetry.pluggedType,
        manufacturer = device.manufacturer,
        brand = device.brand,
        socModel = device.socModel,
        hardware = device.hardware,
        powerWatts = telemetry.powerWatts,
        currentMa = telemetry.currentMa,
        negotiatedMaxVoltageMv = telemetry.negotiatedMaxVoltageMv,
        negotiatedMaxCurrentMa = telemetry.negotiatedMaxCurrentMa
    )

    internal fun detectActiveProtocol(
        isCharging: Boolean,
        pluggedType: Int,
        manufacturer: String,
        brand: String,
        socModel: String,
        hardware: String,
        powerWatts: Float,
        currentMa: Int,
        negotiatedMaxVoltageMv: Int? = null,
        negotiatedMaxCurrentMa: Int? = null
    ): ChargingTechResult {
        if (!isCharging || pluggedType == 0) {
            return ChargingTechResult(
                protocolKey = "none",
                protocolName = "Discharging / Standby",
                detailSummary = "Plug in a charger to detect active fast-charging protocol",
                confidenceNote = "Reading live battery discharge telemetry"
            )
        }

        val brandKey = "$manufacturer $brand".lowercase(Locale.US)
        val socKey = "$socModel $hardware".lowercase(Locale.US)
        val isQualcomm = socKey.contains("qcom") || socKey.contains("qualcomm") ||
            socKey.contains("sm") || socKey.contains("sdm") || socKey.contains("msm") ||
            socKey.contains("snapdragon")

        val negotiatedWatts = if (negotiatedMaxVoltageMv != null && negotiatedMaxCurrentMa != null) {
            (negotiatedMaxVoltageMv.toLong() * negotiatedMaxCurrentMa.toLong()) / 1_000_000f
        } else {
            0f
        }
        val effectiveWatts = maxOf(powerWatts, negotiatedWatts)

        if (pluggedType == BatteryManager.BATTERY_PLUGGED_WIRELESS) {
            return if (effectiveWatts >= 12f) {
                ChargingTechResult(
                    protocolKey = "qi_fast",
                    protocolName = "Fast Wireless (Qi / EPP)",
                    detailSummary = String.format(Locale.US, "High-power wireless induction (~%.1fW)", effectiveWatts),
                    confidenceNote = "Detected via Wireless plug state & live power"
                )
            } else {
                ChargingTechResult(
                    protocolKey = "qi",
                    protocolName = "Wireless Charging (Qi)",
                    detailSummary = "Standard 5W–10W wireless inductive charging",
                    confidenceNote = "Detected via Wireless plug state"
                )
            }
        }

        if (pluggedType == BatteryManager.BATTERY_PLUGGED_USB) {
            return when {
                effectiveWatts >= 12f -> ChargingTechResult(
                    protocolKey = "usb_pd",
                    protocolName = "USB Power Delivery (USB-C)",
                    detailSummary = String.format(Locale.US, "Fast USB host / PD negotiation (~%.1fW)", effectiveWatts),
                    confidenceNote = "Detected via USB source & live wattage"
                )
                effectiveWatts >= 5f || currentMa >= 950 -> ChargingTechResult(
                    protocolKey = "usb_bc",
                    protocolName = "USB BC 1.2 / CDP (1.5A)",
                    detailSummary = "Charging Downstream Port (~7.5W)",
                    confidenceNote = "Detected via USB source & live current"
                )
                else -> ChargingTechResult(
                    protocolKey = "usb_std",
                    protocolName = "USB Standard (5V / 0.5–0.9A)",
                    detailSummary = "Low-power PC / host USB trickle charge",
                    confidenceNote = "Detected via USB plug state"
                )
            }
        }

        // AC / Wall Charger detection combining OEM brand, negotiated V/I, and live battery wattage
        val isBbkOem = brandKey.contains("oneplus") || brandKey.contains("oppo") || brandKey.contains("realme")
        val isXiaomi = brandKey.contains("xiaomi") || brandKey.contains("redmi") || brandKey.contains("poco")
        val isSamsung = brandKey.contains("samsung")
        val isVivo = brandKey.contains("vivo") || brandKey.contains("iqoo")
        val isMotorola = brandKey.contains("motorola")
        val isGoogle = brandKey.contains("google")

        if (isBbkOem) {
            if (effectiveWatts >= 24f || currentMa >= 4200) {
                return ChargingTechResult(
                    protocolKey = "supervooc",
                    protocolName = "SuperVOOC / Warp Charge",
                    detailSummary = String.format(Locale.US, "High-current low-voltage direct charge (~%.1fW)", effectiveWatts),
                    confidenceNote = "Matched OEM ($manufacturer) + high-current telemetry"
                )
            }
            if (effectiveWatts >= 16f || currentMa >= 3000) {
                return ChargingTechResult(
                    protocolKey = "vooc",
                    protocolName = "VOOC / Dash Charge",
                    detailSummary = String.format(Locale.US, "Fast low-voltage OEM charging (~%.1fW)", effectiveWatts),
                    confidenceNote = "Matched OEM ($manufacturer) + live current"
                )
            }
        }

        if (isXiaomi) {
            if (effectiveWatts >= 28f || currentMa >= 4800) {
                return ChargingTechResult(
                    protocolKey = "mi_turbo",
                    protocolName = "Xiaomi HyperCharge / Mi Turbo",
                    detailSummary = String.format(Locale.US, "High-wattage charge pump (~%.1fW)", effectiveWatts),
                    confidenceNote = "Matched OEM ($manufacturer) + live wattage"
                )
            }
        }

        if (isSamsung) {
            if (effectiveWatts >= 32f) {
                return ChargingTechResult(
                    protocolKey = "sfc_2",
                    protocolName = "Samsung Super Fast Charging 2.0",
                    detailSummary = String.format(Locale.US, "USB-PD 3.0 PPS 45W tier (~%.1fW)", effectiveWatts),
                    confidenceNote = "Matched Samsung + PPS wattage tier"
                )
            }
            if (effectiveWatts >= 19f) {
                return ChargingTechResult(
                    protocolKey = "sfc",
                    protocolName = "Samsung Super Fast Charging",
                    detailSummary = String.format(Locale.US, "USB-PD PPS 25W tier (~%.1fW)", effectiveWatts),
                    confidenceNote = "Matched Samsung + live wattage"
                )
            }
            if (effectiveWatts >= 12f || (negotiatedMaxVoltageMv != null && negotiatedMaxVoltageMv >= 8500)) {
                return ChargingTechResult(
                    protocolKey = "afc",
                    protocolName = "Adaptive Fast Charging / QC 2.0",
                    detailSummary = "9V / 1.67A (~15W) fast charging",
                    confidenceNote = "Matched Samsung + 9V/15W tier"
                )
            }
        }

        if (isVivo && effectiveWatts >= 26f) {
            return ChargingTechResult(
                protocolKey = "flashcharge",
                protocolName = "Vivo FlashCharge",
                detailSummary = String.format(Locale.US, "High-power dual-cell/pump charge (~%.1fW)", effectiveWatts),
                confidenceNote = "Matched OEM ($manufacturer) + live wattage"
            )
        }

        if (isMotorola && effectiveWatts >= 14f) {
            return ChargingTechResult(
                protocolKey = "turbopower",
                protocolName = "Motorola TurboPower (USB-PD / QC)",
                detailSummary = String.format(Locale.US, "Fast charging active (~%.1fW)", effectiveWatts),
                confidenceNote = "Matched OEM ($manufacturer) + live wattage"
            )
        }

        if (isGoogle && effectiveWatts >= 14f) {
            return ChargingTechResult(
                protocolKey = "usb_pd",
                protocolName = "USB Power Delivery (PD / PPS)",
                detailSummary = String.format(Locale.US, "Programmable Power Supply (~%.1fW)", effectiveWatts),
                confidenceNote = "Matched Pixel + USB-PD wattage tier"
            )
        }

        // Negotiated high-voltage or Qualcomm Quick Charge classification
        if (isQualcomm) {
            when {
                effectiveWatts >= 27f -> return ChargingTechResult(
                    protocolKey = "qc_4plus",
                    protocolName = "Qualcomm Quick Charge 4+ / 5",
                    detailSummary = String.format(Locale.US, "USB-PD PPS + Dual Charge (~%.1fW)", effectiveWatts),
                    confidenceNote = "Matched Snapdragon SoC + high-wattage tier"
                )
                effectiveWatts >= 17f || (negotiatedMaxVoltageMv != null && negotiatedMaxVoltageMv in 5600..12500 && currentMa >= 2200) ->
                    return ChargingTechResult(
                        protocolKey = "qc_3",
                        protocolName = "Qualcomm Quick Charge 3.0",
                        detailSummary = String.format(Locale.US, "INOV dynamic voltage 3.6–12V (~%.1fW)", effectiveWatts),
                        confidenceNote = "Matched Snapdragon SoC + 18W class telemetry"
                    )
                effectiveWatts >= 12f || (negotiatedMaxVoltageMv != null && negotiatedMaxVoltageMv >= 8500) ->
                    return ChargingTechResult(
                        protocolKey = "qc_2",
                        protocolName = "Qualcomm Quick Charge 2.0",
                        detailSummary = String.format(Locale.US, "9V / 12V stepped fast charge (~%.1fW)", effectiveWatts),
                        confidenceNote = "Matched Snapdragon SoC + 9V/15W telemetry"
                    )
            }
        }

        // Generic AC tiers
        return when {
            effectiveWatts >= 25f -> ChargingTechResult(
                protocolKey = "usb_pd",
                protocolName = "USB Power Delivery (PD 3.0 / PPS)",
                detailSummary = String.format(Locale.US, "High-power fast charge (~%.1fW)", effectiveWatts),
                confidenceNote = "Estimated from AC source & live battery wattage"
            )
            effectiveWatts >= 12f -> ChargingTechResult(
                protocolKey = "usb_pd",
                protocolName = "Fast Charging (USB-PD / QC Class)",
                detailSummary = String.format(Locale.US, "15W–20W fast charging (~%.1fW)", effectiveWatts),
                confidenceNote = "Estimated from AC source & live battery wattage"
            )
            effectiveWatts >= 6f || currentMa >= 1100 -> ChargingTechResult(
                protocolKey = "usb_bc",
                protocolName = "Standard AC / USB BC 1.2 (5V)",
                detailSummary = String.format(Locale.US, "5V DCP wall adapter (~%.1fW)", effectiveWatts),
                confidenceNote = "Estimated from AC source & live current"
            )
            else -> ChargingTechResult(
                protocolKey = "usb_bc",
                protocolName = "Standard 5V / Trickle AC",
                detailSummary = "Low-current AC or nearly full battery taper",
                confidenceNote = "Estimated from live current (${currentMa} mA)"
            )
        }
    }

    fun getSupportedTechnologies(
        device: DeviceHardwareInfo = getDeviceHardwareInfo(),
        activeProtocolKey: String = "none"
    ): List<SupportedTechItem> = getSupportedTechnologies(
        manufacturer = device.manufacturer,
        brand = device.brand,
        model = device.model,
        socModel = device.socModel,
        hardware = device.hardware,
        activeProtocolKey = activeProtocolKey
    )

    internal fun getSupportedTechnologies(
        manufacturer: String,
        brand: String,
        model: String,
        socModel: String,
        hardware: String,
        activeProtocolKey: String
    ): List<SupportedTechItem> {
        val brandKey = "$manufacturer $brand $model".lowercase(Locale.US)
        val socKey = "$socModel $hardware".lowercase(Locale.US)
        val isQualcomm = socKey.contains("qcom") || socKey.contains("qualcomm") ||
            socKey.contains("sm") || socKey.contains("sdm") || socKey.contains("msm") ||
            socKey.contains("snapdragon")

        val list = mutableListOf<SupportedTechItem>()

        when {
            brandKey.contains("oneplus") || brandKey.contains("oppo") || brandKey.contains("realme") -> {
                list += SupportedTechItem("supervooc", "SuperVOOC / Warp Charge", "33W – 150W high-current low-voltage")
                list += SupportedTechItem("vooc", "VOOC / Dash Charge", "20W (5V / 4A) OEM fast charge")
                list += SupportedTechItem("usb_pd", "USB Power Delivery (PD / PPS)", "Universal USB-C fast charging")
            }
            brandKey.contains("xiaomi") || brandKey.contains("redmi") || brandKey.contains("poco") -> {
                list += SupportedTechItem("mi_turbo", "Xiaomi HyperCharge / Mi Turbo", "33W – 120W charge-pump protocol")
                list += SupportedTechItem("qc_3", "Qualcomm Quick Charge 3.0", "Dynamic 3.6V–12V INOV")
                list += SupportedTechItem("qc_4plus", "Qualcomm Quick Charge 4+", "USB-PD PPS compatible")
                list += SupportedTechItem("usb_pd", "USB Power Delivery (PD 3.0)", "Universal USB-C fast charging")
            }
            brandKey.contains("samsung") -> {
                list += SupportedTechItem("sfc_2", "Samsung Super Fast Charging 2.0", "45W USB-PD 3.0 PPS (flagship tier)")
                list += SupportedTechItem("sfc", "Samsung Super Fast Charging", "25W USB-PD 3.0 PPS")
                list += SupportedTechItem("afc", "Adaptive Fast Charging / QC 2.0", "15W (9V / 1.67A)")
                list += SupportedTechItem("qi_fast", "Fast Wireless Charging (Qi)", "Up to 15W (supported models)")
            }
            brandKey.contains("vivo") || brandKey.contains("iqoo") -> {
                list += SupportedTechItem("flashcharge", "Vivo FlashCharge", "44W – 120W proprietary fast charge")
                list += SupportedTechItem("usb_pd", "USB Power Delivery (PD / PPS)", "Universal USB-C fast charging")
            }
            brandKey.contains("google") -> {
                list += SupportedTechItem("usb_pd", "USB Power Delivery 3.0 + PPS", "18W – 37W Pixel fast charging")
                list += SupportedTechItem("qi_fast", "Qi Wireless / Battery Share", "Up to 23W (Pixel Stand) / 12W Qi")
            }
            brandKey.contains("motorola") -> {
                list += SupportedTechItem("turbopower", "Motorola TurboPower", "15W – 125W (PD / QC based)")
                list += SupportedTechItem("usb_pd", "USB Power Delivery (PD 3.0)", "Universal USB-C fast charging")
            }
            else -> {
                list += SupportedTechItem("usb_pd", "USB Power Delivery (PD / PPS)", "Universal 15W – 45W+ USB-C standard")
            }
        }

        if (isQualcomm) {
            if (list.none { it.key == "qc_2" }) {
                list += SupportedTechItem("qc_2", "Qualcomm Quick Charge 2.0", "5V / 9V / 12V up to 18W")
            }
            if (list.none { it.key == "qc_3" }) {
                list += SupportedTechItem("qc_3", "Qualcomm Quick Charge 3.0", "200mV stepped INOV up to 18W+")
            }
            if (list.none { it.key == "qc_4plus" }) {
                list += SupportedTechItem("qc_4plus", "Qualcomm Quick Charge 4+ / 5", "USB-PD PPS + Dual Charge")
            }
        }

        list += SupportedTechItem("usb_bc", "USB BC 1.2 / 5V Standard", "Universal 5V 0.5A – 2.4A fallback")

        return list.map { item ->
            item.copy(isActive = item.key == activeProtocolKey)
        }
    }
}
