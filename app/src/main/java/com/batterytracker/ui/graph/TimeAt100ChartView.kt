package com.batterytracker.ui.graph

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import androidx.core.content.res.ResourcesCompat
import com.batterytracker.R
import com.batterytracker.data.db.DailyCareRecord
import com.batterytracker.utils.BatteryUtils
import com.batterytracker.utils.MotionUtils
import com.batterytracker.utils.ThemeManager
import kotlin.math.min

/**
 * BatteryTracker 7-day 100% Trickle Dwell chart using capsule tracks, gradient pill bars,
 * dashed 7-day average baseline, and tap-to-inspect day detail.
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

    var onDaySelected: ((DayEntry?) -> Unit)? = null

    private var entries: List<DayEntry> = emptyList()
    private var selectedIndex: Int = -1
    private var animProgress: Float = 1f
    private var animator: ValueAnimator? = null

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density
    private fun sp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    private val greenColor = ThemeManager.resolveColor(context, R.attr.btAccentGreen)
    private val amberColor = ThemeManager.resolveColor(context, R.attr.btAccentAmber)
    private val redColor = ThemeManager.resolveColor(context, R.attr.btAccentRed)
    private val trackColor = ThemeManager.resolveColor(context, R.attr.btBgCardSubtle)
    private val textSecondary = ThemeManager.resolveColor(context, R.attr.btTextSecondary)
    private val textPrimary = ThemeManager.resolveColor(context, R.attr.btTextPrimary)

    private val customTypeface: Typeface? = runCatching {
        ResourcesCompat.getFont(context, R.font.plus_jakarta)
    }.getOrNull()

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = trackColor
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val avgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.2f)
        color = amberColor
        alpha = 180
        pathEffect = DashPathEffect(floatArrayOf(dp(4f), dp(4f)), 0f)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textSecondary
        textSize = sp(10.5f)
        textAlign = Paint.Align.CENTER
        typeface = customTypeface
        fontFeatureSettings = "tnum"
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = amberColor
    }

    private val rect = RectF()
    private val path = Path()
    private val radii = FloatArray(8)
    private var plotLeft = 0f
    private var plotRight = 0f

    fun submitRecords(dates: List<String>, records: List<DailyCareRecord>) {
        val byDate = records.associateBy { it.date }
        entries = dates.map { d ->
            DayEntry(
                date = d,
                label = BatteryUtils.dayLabel(d),
                durationMs = byDate[d]?.timeAt100Ms ?: 0L
            )
        }
        selectedIndex = -1
        startEntranceAnimation()
    }

    private fun startEntranceAnimation() {
        animator?.cancel()
        if (MotionUtils.isReducedMotionEnabled(context) || entries.isEmpty()) {
            animProgress = 1f
            invalidate()
            return
        }
        animProgress = 0f
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 240L
            interpolator = MotionUtils.EASE_OUT_QUINT
            addUpdateListener {
                animProgress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = dp(124f).toInt()
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0 || entries.isEmpty()) return

        plotLeft = paddingLeft + dp(8f)
        plotRight = (width - paddingRight - dp(8f)).coerceAtLeast(plotLeft + dp(40f))
        val top = paddingTop + dp(14f)
        val bottom = (height - paddingBottom - dp(26f)).coerceAtLeast(top + dp(32f))
        val plotH = bottom - top

        val maxMs = entries.maxOf { it.durationMs }.coerceAtLeast(30L * 60_000L)
        val avgMs = entries.sumOf { it.durationMs }.toFloat() / entries.size
        val slotW = (plotRight - plotLeft) / entries.size.toFloat()
        val barW = (slotW * 0.52f).coerceIn(dp(12f), dp(30f))
        val r = min(barW / 2.2f, dp(8f))
        radii[0] = r; radii[1] = r; radii[2] = r; radii[3] = r
        radii[4] = dp(4f); radii[5] = dp(4f); radii[6] = dp(4f); radii[7] = dp(4f)

        entries.forEachIndexed { idx, item ->
            val cx = plotLeft + slotW * (idx + 0.5f)
            val bLeft = cx - barW / 2f
            val bRight = cx + barW / 2f

            rect.set(bLeft, top, bRight, bottom)
            canvas.drawRoundRect(rect, r, r, trackPaint)

            if (item.durationMs > 0L) {
                val frac = (item.durationMs.toFloat() / maxMs.toFloat()).coerceIn(0.08f, 1f) * animProgress
                val barTop = bottom - plotH * frac
                rect.set(bLeft, barTop, bRight, bottom)
                val (topColor, bottomColor) = when {
                    item.durationMs > 45L * 60_000L -> redColor to amberColor
                    item.durationMs > 15L * 60_000L -> amberColor to greenColor
                    else -> greenColor to greenColor
                }
                barPaint.shader = LinearGradient(
                    0f, barTop, 0f, bottom,
                    topColor, bottomColor, Shader.TileMode.CLAMP
                )
                path.reset()
                path.addRoundRect(rect, radii, Path.Direction.CW)
                canvas.drawPath(path, barPaint)
                barPaint.shader = null
            }

            val isSelected = idx == selectedIndex
            labelPaint.color = if (isSelected) textPrimary else textSecondary
            labelPaint.isFakeBoldText = isSelected
            canvas.drawText(item.label, cx, bottom + dp(16f), labelPaint)
            if (isSelected) {
                canvas.drawCircle(cx, bottom + dp(22f), dp(2.2f), dotPaint)
            }
        }

        if (avgMs > 0f) {
            val avgY = bottom - (avgMs / maxMs.toFloat()).coerceIn(0.04f, 0.96f) * plotH
            canvas.drawLine(plotLeft, avgY, plotRight, avgY, avgPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (entries.isEmpty()) return super.onTouchEvent(event)
        val plotW = (plotRight - plotLeft).coerceAtLeast(1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP -> {
                val slotW = plotW / entries.size.toFloat()
                val idx = ((event.x - plotLeft) / slotW).toInt().coerceIn(0, entries.lastIndex)
                selectedIndex = idx
                onDaySelected?.invoke(entries[idx])
                invalidate()
                if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }
}
