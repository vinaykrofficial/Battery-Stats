package com.batterytracker.ui.session

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.LayoutInflater
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import com.batterytracker.R
import com.batterytracker.data.db.ChargeDatabase
import com.batterytracker.data.db.ChargeTelemetryPoint
import com.batterytracker.data.repository.ChargeRepository
import com.batterytracker.utils.BatteryUtils
import com.batterytracker.utils.ThemeManager
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ChargeSessionDetailSheet : BottomSheetDialogFragment() {
    companion object {
        private const val ARG_ID = "session_id"
        const val TAG = "ChargeSessionDetailSheet"
        fun newInstance(id: Long) = ChargeSessionDetailSheet().apply {
            arguments = Bundle().apply { putLong(ARG_ID, id) }
        }
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density + 0.5f).toInt()
    private fun textColor(): Int {
        val a = requireContext().obtainStyledAttributes(intArrayOf(android.R.attr.textColorPrimary))
        return try { a.getColor(0, Color.WHITE) } finally { a.recycle() }
    }
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val scroll = ScrollView(requireContext())
        val body = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(20), dp(22), dp(28))
        }
        scroll.addView(body)
        return scroll
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val id = arguments?.getLong(ARG_ID) ?: return
        val body = (view as ScrollView).getChildAt(0) as LinearLayout
        val db = ChargeDatabase.getInstance(requireContext())
        val repo = ChargeRepository(db.chargeSessionDao(), db.chargeTelemetryDao(), db.batteryUsageDao())
        fun label(value: String, size: Float, bold: Boolean = false) = TextView(requireContext()).apply {
            text = value
            textSize = size
            setTextColor(textColor())
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        fun row(name: String, value: String) {
            val line = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(4), 0, dp(4))
            }
            line.addView(label(name, 16f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            line.addView(label(value, 16f, true))
            body.addView(line)
        }
        body.addView(label("Charge history", 24f, true))
        val loading = label("Loading session…", 14f)
        body.addView(loading)
        viewLifecycleOwner.lifecycleScope.launch {
            repo.getAllSessions().collectLatest { sessions ->
                val session = sessions.firstOrNull { it.id == id }
                if (session == null) {
                    body.removeAllViews()
                    body.addView(label("Session unavailable", 16f))
                    return@collectLatest
                }
                repo.getTelemetryForSession(id).collectLatest { raw ->
                    val points = raw.filter { it.sessionId == id }.sortedBy { it.timestamp }
                    body.removeAllViews()
                    body.addView(label("Charge history", 24f, true))
                    val end = session.endTime ?: System.currentTimeMillis()
                    val endPct = session.endPercent ?: points.lastOrNull()?.batteryPercent ?: session.startPercent
                    val gain = (endPct - session.startPercent).coerceAtLeast(0)
                    val whenText = SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date(session.startTime))
                    body.addView(label(whenText + "   " + session.startPercent + "% → " + endPct + "%", 17f, true))
                    row("When", whenText)
                    row("Level", session.startPercent.toString() + "% → " + endPct + "%")
                    row("Cycles used (est.)", String.format(Locale.getDefault(), "%.2f", gain / 100f))
                    row("Time", BatteryUtils.formatDuration(session.startTime, end.coerceAtLeast(session.startTime)))
                    val validCurrent = points.filter { it.currentMa > 0 }
                    var mah = 0.0
                    var intervals = 0
                    for ((a, b) in validCurrent.zipWithNext()) {
                        val dt = b.timestamp - a.timestamp
                        // Do not integrate across long gaps in recorded telemetry.
                        if (dt in 1..120_000L) {
                            mah += (a.currentMa.toDouble() + b.currentMa) / 2.0 * dt / 3_600_000.0
                            intervals++
                        }
                    }
                    row("Added (est.)", if (intervals > 0) String.format(Locale.getDefault(), "%,.0f mAh", mah) else "—")
                    val power = points.filter { it.powerWatts.isFinite() && it.powerWatts > 0f }
                    val peak = power.maxOfOrNull { it.powerWatts }
                    val average = power.map { it.powerWatts.toDouble() }.average().takeIf { it.isFinite() }
                    val temp = points.filter { it.temperatureC.isFinite() && it.temperatureC > 0f }.maxOfOrNull { it.temperatureC }
                    fun watts(v: Number?) = if (v == null) "—" else String.format(Locale.getDefault(), "%.1f W", v.toDouble())
                    row("Peak power", watts(peak))
                    row("Average power", watts(average))
                    row("Max temperature", if (temp == null) "—" else String.format(Locale.getDefault(), "%.1f °C", temp))
                    if (power.size >= 2) {
                        val accent = ThemeManager.resolveColor(requireContext(), R.attr.btAccentAmber)
                        body.addView(PowerPlot(power, accent), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(170)))
                    } else {
                        body.addView(label("No power samples recorded for this session.", 14f))
                    }
                }
            }
        }
    }

    private inner class PowerPlot(private val points: List<ChargeTelemetryPoint>, private val accent: Int) : View(requireContext()) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val left = dp(42).toFloat()
            val top = dp(16).toFloat()
            val right = (width - dp(6)).toFloat()
            val bottom = (height - dp(18)).toFloat()
            if (right <= left || bottom <= top) return
            val max = points.maxOf { it.powerWatts }.coerceAtLeast(1f)
            paint.color = textColor()
            paint.textSize = dp(11).toFloat()
            canvas.drawText(String.format(Locale.getDefault(), "%.0f W", max), 0f, top, paint)
            canvas.drawText("0 W", 0f, bottom, paint)
            paint.color = textColor()
            paint.alpha = 50
            paint.strokeWidth = dp(1).toFloat()
            for (i in 0..2) {
                val y = top + (bottom - top) * i / 2
                canvas.drawLine(left, y, right, y, paint)
            }
            val first = points.first().timestamp
            val duration = (points.last().timestamp - first).coerceAtLeast(1L).toDouble()
            val path = Path()
            points.forEachIndexed { index, point ->
                val x = left + (right - left) * ((point.timestamp - first) / duration).toFloat()
                val y = bottom - (bottom - top) * point.powerWatts / max
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            paint.color = accent
            paint.alpha = 255
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(2).toFloat()
            canvas.drawPath(path, paint)
            paint.style = Paint.Style.FILL
        }
    }
}
