package com.batterytracker.ui.aod

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.batterytracker.R
import com.batterytracker.utils.BatteryMonitorPrefs
import com.batterytracker.utils.BatteryUtils
import com.batterytracker.utils.ChargingTechDetector
import com.batterytracker.utils.LivePowerTelemetry
import com.batterytracker.utils.MotionUtils
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pure #000000 OLED Always-On Display canvas with gentle periodic pixel-shift burn-in protection,
 * live circular charge ring, protocol pill, and tabular power telemetry.
 */
class BatteryAodView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density
    private fun dpInt(v: Float): Int = (v * density).toInt()

    private val jakarta: Typeface? = runCatching {
        ResourcesCompat.getFont(context, R.font.plus_jakarta)
    }.getOrNull()

    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val dateFormat = SimpleDateFormat("EEE, dd MMM", Locale.getDefault())

    private val contentColumn: LinearLayout
    private val tvClock: TextView
    private val tvDate: TextView
    private val ringView: AodRingView
    private val tvPercent: TextView
    private val tvProtocolPill: TextView
    private val tvMetricsRow: TextView
    private val tvTargetNote: TextView
    private val tvExitHint: TextView

    private val handler = Handler(Looper.getMainLooper())
    private var shiftIndex = 0
    private val shiftOffsets = listOf(
        0f to 0f,
        8f to -10f,
        -10f to -6f,
        10f to 8f,
        -8f to 10f
    )

    init {
        setBackgroundColor(Color.BLACK)

        contentColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER)
            setPadding(dpInt(24f), dpInt(24f), dpInt(24f), dpInt(24f))
        }

        tvClock = TextView(context).apply {
            text = timeFormat.format(Date())
            setTextColor(Color.parseColor("#E6EAF2"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 48f)
            typeface = jakarta
            setTypeface(typeface, Typeface.BOLD)
            fontFeatureSettings = "tnum"
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        tvDate = TextView(context).apply {
            text = dateFormat.format(Date())
            setTextColor(Color.parseColor("#7D8596"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = jakarta
            letterSpacing = 0.04f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dpInt(28f) }
        }

        val ringFrame = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dpInt(178f), dpInt(178f)).apply {
                bottomMargin = dpInt(22f)
            }
        }
        ringView = AodRingView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        tvPercent = TextView(context).apply {
            text = "0%"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 42f)
            typeface = jakarta
            setTypeface(typeface, Typeface.BOLD)
            fontFeatureSettings = "tnum"
            gravity = Gravity.CENTER
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        }
        ringFrame.addView(ringView)
        ringFrame.addView(tvPercent)

        tvProtocolPill = TextView(context).apply {
            text = "STANDBY"
            setTextColor(Color.parseColor("#00E676"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = jakarta
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.05f
            setPadding(dpInt(14f), dpInt(6f), dpInt(14f), dpInt(6f))
            background = GradientDrawable().apply {
                cornerRadius = dp(18f)
                setColor(Color.parseColor("#1800E676"))
                setStroke(dpInt(1f), Color.parseColor("#4400E676"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dpInt(16f) }
        }

        tvMetricsRow = TextView(context).apply {
            text = "0.0 W  •  0 mA  •  0.00 V  •  25.0 °C"
            setTextColor(Color.parseColor("#A5B0C4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = jakarta
            fontFeatureSettings = "tnum"
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dpInt(8f) }
        }

        tvTargetNote = TextView(context).apply {
            text = ""
            setTextColor(Color.parseColor("#6B7280"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = jakarta
            fontFeatureSettings = "tnum"
            gravity = Gravity.CENTER
        }

        contentColumn.addView(tvClock)
        contentColumn.addView(tvDate)
        contentColumn.addView(ringFrame)
        contentColumn.addView(tvProtocolPill)
        contentColumn.addView(tvMetricsRow)
        contentColumn.addView(tvTargetNote)
        addView(contentColumn)

        tvExitHint = TextView(context).apply {
            text = "BatteryTracker AOD • Double-tap to exit"
            setTextColor(Color.parseColor("#4B5563"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = jakarta
            gravity = Gravity.CENTER
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dpInt(28f)
            }
        }
        addView(tvExitHint)
    }

    private val pixelShiftRunnable: Runnable = object : Runnable {
        override fun run() {
            shiftIndex = (shiftIndex + 1) % shiftOffsets.size
            val (dxDp, dyDp) = shiftOffsets[shiftIndex]
            contentColumn.animate()
                .translationX(dp(dxDp))
                .translationY(dp(dyDp))
                .setDuration(600L)
                .setInterpolator(MotionUtils.EASE_OUT_QUINT)
                .start()
            tvClock.text = timeFormat.format(Date())
            tvDate.text = dateFormat.format(Date())
            handler.postDelayed(this, 45_000L)
        }
    }

    fun startPixelShift() {
        handler.removeCallbacks(pixelShiftRunnable)
        tvClock.text = timeFormat.format(Date())
        tvDate.text = dateFormat.format(Date())
        handler.postDelayed(pixelShiftRunnable, 45_000L)
    }

    fun stopPixelShift() {
        handler.removeCallbacks(pixelShiftRunnable)
    }

    fun flashExitHint() {
        tvExitHint.animate().cancel()
        tvExitHint.setTextColor(Color.parseColor("#B8C4D6"))
        tvExitHint.alpha = 1f
        tvExitHint.animate()
            .scaleX(1.06f)
            .scaleY(1.06f)
            .setDuration(140L)
            .withEndAction {
                tvExitHint.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(180L)
                    .start()
            }
            .start()
    }

    fun updateTelemetry(telemetry: LivePowerTelemetry, activeSessionStartMs: Long = 0L) {
        tvClock.text = timeFormat.format(Date())
        tvDate.text = dateFormat.format(Date())
        tvPercent.text = "${telemetry.batteryPercent}%"
        ringView.setProgress(telemetry.batteryPercent, telemetry.isCharging)

        val tech = ChargingTechDetector.detectActiveProtocol(telemetry)
        if (telemetry.isCharging) {
            tvProtocolPill.text = tech.protocolName.uppercase(Locale.getDefault())
            tvProtocolPill.setTextColor(Color.parseColor("#00E676"))
            tvMetricsRow.text = String.format(
                Locale.getDefault(),
                "%.1f W  •  %d mA  •  %.2f V  •  %.1f °C",
                telemetry.powerWatts,
                telemetry.currentMa,
                telemetry.voltageVolts,
                telemetry.temperatureC
            )
            val targetPct = BatteryMonitorPrefs.getChargeAlertThreshold(context)
            val elapsedPart = if (activeSessionStartMs > 0L) {
                "Charging ${BatteryUtils.formatSpacedDuration(System.currentTimeMillis() - activeSessionStartMs)}  •  "
            } else ""
            tvTargetNote.text = if (BatteryMonitorPrefs.isChargeAlertEnabled(context)) {
                "${elapsedPart}Target alert at ${targetPct}%"
            } else {
                "${elapsedPart}Plug: ${telemetry.plugLabel}"
            }
        } else {
            tvProtocolPill.text = "ON BATTERY"
            tvProtocolPill.setTextColor(Color.parseColor("#FFD740"))
            tvMetricsRow.text = String.format(
                Locale.getDefault(),
                "-%d mA  •  %.2f V  •  %.1f °C",
                telemetry.currentMa,
                telemetry.voltageVolts,
                telemetry.temperatureC
            )
            tvTargetNote.text = "Connect charger for live fast-charge telemetry"
        }
    }

    private class AodRingView(context: Context) : View(context) {
        private var percent = 0
        private var charging = true
        private val d = resources.displayMetrics.density
        private val arcRect = RectF()
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 7f * d
            color = Color.parseColor("#181C24")
            strokeCap = Paint.Cap.ROUND
        }
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 7f * d
            strokeCap = Paint.Cap.ROUND
        }

        fun setProgress(pct: Int, isCharging: Boolean) {
            percent = pct.coerceIn(0, 100)
            charging = isCharging
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val pad = 8f * d
            arcRect.set(pad, pad, width - pad, height - pad)
            canvas.drawArc(arcRect, -90f, 360f, false, trackPaint)
            arcPaint.shader = if (charging) {
                LinearGradient(
                    0f, 0f, width.toFloat(), height.toFloat(),
                    Color.parseColor("#00E676"),
                    Color.parseColor("#448AFF"),
                    Shader.TileMode.CLAMP
                )
            } else {
                LinearGradient(
                    0f, 0f, width.toFloat(), height.toFloat(),
                    Color.parseColor("#FFD740"),
                    Color.parseColor("#FF8F00"),
                    Shader.TileMode.CLAMP
                )
            }
            val sweep = (percent / 100f) * 360f
            canvas.drawArc(arcRect, -90f, sweep.coerceAtLeast(4f), false, arcPaint)
            arcPaint.shader = null
        }
    }
}
