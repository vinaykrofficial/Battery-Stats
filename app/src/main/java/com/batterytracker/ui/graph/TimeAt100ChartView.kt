package com.batterytracker.ui.graph

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import androidx.core.content.res.ResourcesCompat
import com.batterytracker.R
import com.batterytracker.data.db.DailyCareRecord
import com.batterytracker.utils.BatteryUtils
import com.batterytracker.utils.ThemeManager
import kotlin.math.min

/**
 * 7-day bar chart showing how long the phone stayed plugged in at 100% each day.
 */
class TimeAt100ChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    data class DayEntry(
        val date: String,
        val label: String,
        val durationMs: Long
    )

    private var entries: List<DayEntry> = emptyList()

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density
    private fun sp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    private val redColor = ThemeManager.resolveColor(context, R.attr.btAccentRed)
    private val amberColor = ThemeManager.resolveColor(context, R.attr.btAccentAmber)
    private val trackColor = ThemeManager.resolveColor(context, R.attr.btBgCardSubtle)
    private val textSecondary = ThemeManager.resolveColor(context, R.attr.btTextSecondary)

    private val customTypeface: Typeface? = runCatching {
        ResourcesCompat.getFont(context, R.font.plus_jakarta)
    }.getOrNull()

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = trackColor
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textSecondary
        textSize = sp(10.5f)
        textAlign = Paint.Align.CENTER
        typeface = customTypeface
        fontFeatureSettings = "tnum"
    }

    private val rect = RectF()
    private val path = Path()
    private val radii = FloatArray(8)

    fun submitRecords(dates: List<String>, records: List<DailyCareRecord>) {
        val byDate = records.associateBy { it.date }
        entries = dates.map { d ->
            DayEntry(
                date = d,
                label = BatteryUtils.dayLabel(d),
                durationMs = byDate[d]?.timeAt100Ms ?: 0L
            )
        }
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = dp(112f).toInt()
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0 || entries.isEmpty()) return

        val left = paddingLeft + dp(8f)
        val right = (width - paddingRight - dp(8f)).coerceAtLeast(left + dp(40f))
        val top = paddingTop + dp(12f)
        val bottom = (height - paddingBottom - dp(24f)).coerceAtLeast(top + dp(30f))
        val plotH = bottom - top

        val maxMs = entries.maxOf { it.durationMs }.coerceAtLeast(30L * 60_000L)
        val slotW = (right - left) / entries.size.toFloat()
        val barW = (slotW * 0.56f).coerceIn(dp(12f), dp(34f))
        val r = min(barW / 2.5f, dp(7f))
        radii[0] = r; radii[1] = r; radii[2] = r; radii[3] = r
        radii[4] = dp(3f); radii[5] = dp(3f); radii[6] = dp(3f); radii[7] = dp(3f)

        entries.forEachIndexed { idx, item ->
            val cx = left + slotW * (idx + 0.5f)
            val bLeft = cx - barW / 2f
            val bRight = cx + barW / 2f

            // Subtle baseline bar even when 0m
            rect.set(bLeft, bottom - dp(2.5f), bRight, bottom)
            canvas.drawRoundRect(rect, dp(1.25f), dp(1.25f), linePaint)

            if (item.durationMs > 0L) {
                val frac = (item.durationMs.toFloat() / maxMs.toFloat()).coerceIn(0.06f, 1f)
                val barTop = bottom - plotH * frac
                rect.set(bLeft, barTop, bRight, bottom)
                barPaint.color = if (item.durationMs > 45L * 60_000L) redColor else amberColor
                path.reset()
                path.addRoundRect(rect, radii, Path.Direction.CW)
                canvas.drawPath(path, barPaint)
            }

            canvas.drawText(item.label, cx, bottom + dp(16f), labelPaint)
        }
    }
}
