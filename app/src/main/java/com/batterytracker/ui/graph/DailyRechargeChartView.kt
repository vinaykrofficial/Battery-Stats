package com.batterytracker.ui.graph

import android.animation.ValueAnimator
import android.annotation.SuppressLint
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
import com.batterytracker.utils.BatteryUtils
import com.batterytracker.utils.MotionUtils
import com.batterytracker.utils.ThemeManager
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Hardware-accelerated, zero-GC bar chart for Daily Recharge Count following the project design
 * system: rounded pill capsules, dashed average reference line, integer grid steps, Plus Jakarta
 * Sans labels, sub-300ms staggered spring reveal, and interactive tap/scrub day inspection.
 */
class DailyRechargeChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    data class DailyBarStat(
        val date: String,
        val shortLabel: String,
        val count: Int,
        val totalGainPercent: Int,
        val totalDurationMs: Long,
        val isToday: Boolean
    )

    private var stats: List<DailyBarStat> = emptyList()
    private var selectedIndex: Int = -1
    private var animProgress: Float = 1f
    private var animator: ValueAnimator? = null

    var onDaySelected: ((DailyBarStat?) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density
    private fun sp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    private val bgCardColor = ThemeManager.resolveColor(context, R.attr.btBgCard)
    private val greenColor = ThemeManager.resolveColor(context, R.attr.btAccentGreen)
    private val blueColor = ThemeManager.resolveColor(context, R.attr.btAccentBlue)
    private val amberColor = ThemeManager.resolveColor(context, R.attr.btAccentAmber)
    private val trackColor = ThemeManager.resolveColor(context, R.attr.btBgCardSubtle)
    private val gridColor = ThemeManager.resolveColor(context, R.attr.btChartGrid)
    private val textPrimary = ThemeManager.resolveColor(context, R.attr.btTextPrimary)
    private val textSecondary = ThemeManager.resolveColor(context, R.attr.btTextSecondary)
    private val textHint = ThemeManager.resolveColor(context, R.attr.btTextHint)

    private val customTypeface: Typeface? = runCatching {
        ResourcesCompat.getFont(context, R.font.plus_jakarta)
    }.getOrNull()

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = trackColor
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glowStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
        color = greenColor
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = gridColor
    }
    private val avgLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.3f)
        color = amberColor
        pathEffect = DashPathEffect(floatArrayOf(dp(4f), dp(4f)), 0f)
    }
    private val axisTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textSecondary
        textSize = sp(10.5f)
        typeface = customTypeface
        fontFeatureSettings = "tnum"
    }
    private val valueTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textPrimary
        textSize = sp(10.5f)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(customTypeface ?: Typeface.DEFAULT, Typeface.BOLD)
        fontFeatureSettings = "tnum"
    }
    private val avgBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = amberColor
        textSize = sp(9.5f)
        textAlign = Paint.Align.LEFT
        typeface = Typeface.create(customTypeface ?: Typeface.DEFAULT, Typeface.BOLD)
        fontFeatureSettings = "tnum"
    }
    private val avgPillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = bgCardColor
    }
    private val todayDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = greenColor
    }

    private val trackRect = RectF()
    private val barRect = RectF()
    private val barPath = Path()
    private val hitBounds = mutableListOf<RectF>()
    private val barRadii = FloatArray(8)

    private var plotLeft = 0f
    private var plotRight = 0f
    private var plotTop = dp(24f)
    private var plotBottom = 0f

    fun submitStats(items: List<DailyBarStat>, autoSelectLastNonZero: Boolean = true) {
        stats = items
        selectedIndex = if (autoSelectLastNonZero) {
            items.indexOfLast { it.count > 0 }.let { idx ->
                if (idx >= 0) idx else items.lastIndex
            }
        } else {
            -1
        }

        animator?.cancel()
        if (MotionUtils.isReducedMotionEnabled(context) || items.isEmpty()) {
            animProgress = 1f
            invalidate()
        } else {
            animProgress = 0f
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 250L
                interpolator = MotionUtils.EASE_OUT_QUINT
                addUpdateListener { a ->
                    animProgress = a.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }
        onDaySelected?.invoke(items.getOrNull(selectedIndex))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredW = MeasureSpec.getSize(widthMeasureSpec)
        val desiredH = dp(196f).toInt()
        setMeasuredDimension(
            resolveSize(desiredW, widthMeasureSpec),
            resolveSize(desiredH, heightMeasureSpec)
        )
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val leftLabelPad = dp(24f)
        plotLeft = paddingLeft + leftLabelPad
        plotRight = (width - paddingRight - dp(16f)).coerceAtLeast(plotLeft + dp(40f))
        plotTop = paddingTop + dp(24f)
        plotBottom = (height - paddingBottom - dp(30f)).coerceAtLeast(plotTop + dp(40f))

        if (stats.isEmpty()) {
            axisTextPaint.textAlign = Paint.Align.CENTER
            axisTextPaint.color = textHint
            canvas.drawText(
                "No charging sessions recorded yet",
                width / 2f,
                (plotTop + plotBottom) / 2f,
                axisTextPaint
            )
            return
        }

        val maxRaw = stats.maxOf { it.count }
        val yMax = calculateNiceYMax(maxRaw)
        val plotHeight = plotBottom - plotTop

        // Integer horizontal grid lines (0, mid, max)
        drawGridAndAxisLabels(canvas, yMax, plotHeight)

        // Draw rounded track capsules and animated gradient pill bars
        drawBarsAndXLabels(canvas, yMax, plotHeight)

        // Draw dashed average line & clean pill badge on top so it never gets occluded
        val avg = stats.sumOf { it.count }.toFloat() / stats.size.toFloat()
        if (avg > 0f && avg <= yMax) {
            val avgY = plotBottom - (avg / yMax) * plotHeight
            avgLinePaint.alpha = 185
            canvas.drawLine(plotLeft, avgY, plotRight, avgY, avgLinePaint)

            val avgLabel = String.format(java.util.Locale.getDefault(), "avg %.1f", avg)
            val textW = avgBadgePaint.measureText(avgLabel)
            val pillX = plotLeft + dp(4f)
            val pillTop = (avgY - dp(16f)).coerceAtLeast(dp(2f))
            barRect.set(pillX - dp(4f), pillTop, pillX + textW + dp(4f), pillTop + dp(14f))
            avgPillBgPaint.alpha = 235
            canvas.drawRoundRect(barRect, dp(5f), dp(5f), avgPillBgPaint)
            canvas.drawText(avgLabel, pillX, pillTop + dp(10.5f), avgBadgePaint)
        }
    }

    private fun drawGridAndAxisLabels(canvas: Canvas, yMax: Int, plotHeight: Float) {
        val steps = if (yMax <= 3) yMax else 3
        axisTextPaint.textAlign = Paint.Align.RIGHT
        axisTextPaint.color = textHint

        for (i in 0..steps) {
            val frac = i / steps.toFloat()
            val y = plotBottom - frac * plotHeight
            gridPaint.alpha = if (i == 0) 150 else 80
            canvas.drawLine(plotLeft, y, plotRight, y, gridPaint)

            val tickVal = if (yMax <= 3) i else ceil(yMax * frac).toInt()
            canvas.drawText(
                tickVal.toString(),
                plotLeft - dp(8f),
                y + dp(3.5f),
                axisTextPaint
            )
        }
    }

    private fun drawBarsAndXLabels(canvas: Canvas, yMax: Int, plotHeight: Float) {
        val count = stats.size
        val plotWidth = plotRight - plotLeft
        val slotW = plotWidth / count.toFloat()
        val barFraction = when {
            count <= 7 -> 0.46f
            count <= 14 -> 0.56f
            else -> 0.64f
        }
        val barW = (slotW * barFraction).coerceIn(dp(6f), dp(28f))
        val topCorner = min(barW / 2f, dp(8f))
        val botCorner = min(barW / 4f, dp(3.5f))
        barRadii[0] = topCorner; barRadii[1] = topCorner
        barRadii[2] = topCorner; barRadii[3] = topCorner
        barRadii[4] = botCorner; barRadii[5] = botCorner
        barRadii[6] = botCorner; barRadii[7] = botCorner

        hitBounds.clear()

        val labelStride = when {
            count <= 7 -> 1
            count <= 14 -> 2
            else -> 5
        }

        val labelIndices = buildVisibleLabelIndices(count, labelStride)

        stats.forEachIndexed { idx, item ->
            val cx = plotLeft + slotW * (idx + 0.5f)
            val left = cx - barW / 2f
            val right = cx + barW / 2f

            // Store generous tap target per day column
            hitBounds += RectF(plotLeft + slotW * idx, plotTop - dp(8f), plotLeft + slotW * (idx + 1), height.toFloat())

            // Subtle empty capsule track so 0-days preserve visual rhythm
            trackRect.set(left, plotTop, right, plotBottom)
            trackPaint.alpha = if (idx == selectedIndex) 255 else 155
            canvas.drawRoundRect(trackRect, topCorner, topCorner, trackPaint)

            // Stagger bar reveal cleanly from left to right
            val staggerOffset = (idx / max(1f, count - 1f)) * 0.35f
            val localProg = ((animProgress - staggerOffset) / (1f - staggerOffset)).coerceIn(0f, 1f)

            val hasSelection = selectedIndex in stats.indices
            val isSelected = idx == selectedIndex

            if (item.count > 0) {
                val targetHeight = (item.count / yMax.toFloat()) * plotHeight * localProg
                val topY = (plotBottom - targetHeight).coerceAtLeast(plotTop)
                barRect.set(left, topY, right, plotBottom)

                barPaint.shader = LinearGradient(
                    0f, barRect.top, 0f, barRect.bottom,
                    greenColor, blueColor, Shader.TileMode.CLAMP
                )
                barPaint.alpha = when {
                    !hasSelection || isSelected -> 255
                    else -> 130
                }

                barPath.reset()
                barPath.addRoundRect(barRect, barRadii, Path.Direction.CW)
                canvas.drawPath(barPath, barPaint)
                barPaint.shader = null

                if (isSelected) {
                    glowStrokePaint.alpha = 210
                    canvas.drawPath(barPath, glowStrokePaint)
                }

                // Draw integer count above selected bar or all bars in 7/14-day view
                if ((count <= 14 || isSelected) && localProg > 0.7f) {
                    valueTextPaint.color = if (isSelected) greenColor else textSecondary
                    valueTextPaint.alpha = ((localProg - 0.7f) / 0.3f * 255f).toInt().coerceIn(0, 255)
                    canvas.drawText(
                        item.count.toString(),
                        cx,
                        (topY - dp(5f)).coerceAtLeast(dp(11f)),
                        valueTextPaint
                    )
                }
            } else if (isSelected) {
                glowStrokePaint.alpha = 140
                canvas.drawRoundRect(trackRect, topCorner, topCorner, glowStrokePaint)
            }

            // X-axis date label & Today dot (avoid clipping or neighbor overlap)
            if (idx in labelIndices) {
                axisTextPaint.color = when {
                    isSelected -> greenColor
                    item.isToday -> textPrimary
                    else -> textSecondary
                }
                val (align, labelX) = when {
                    count > 7 && idx == count - 1 -> Paint.Align.RIGHT to (plotRight + dp(8f))
                    count > 7 && idx == 0 -> Paint.Align.LEFT to (plotLeft - dp(2f))
                    else -> Paint.Align.CENTER to cx
                }
                axisTextPaint.textAlign = align
                canvas.drawText(item.shortLabel, labelX, plotBottom + dp(16f), axisTextPaint)
            }

            if (item.isToday) {
                canvas.drawCircle(cx, plotBottom + dp(23f), dp(2.2f), todayDotPaint)
            }
        }
    }

    private fun buildVisibleLabelIndices(count: Int, stride: Int): Set<Int> {
        if (count <= 7) return (0 until count).toSet()
        val chosen = linkedSetOf<Int>()
        chosen += count - 1
        val minGap = if (count <= 14) 2 else 6
        if (selectedIndex in 0 until count) {
            val distFromEnd = (count - 1) - selectedIndex
            if (distFromEnd == 0 || distFromEnd >= minGap) {
                chosen += selectedIndex
            }
        }
        var i = 0
        while (i < count) {
            if (chosen.none { kotlin.math.abs(it - i) < minGap }) {
                chosen += i
            }
            i += stride
        }
        return chosen
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (stats.isEmpty()) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(event.actionMasked == MotionEvent.ACTION_MOVE)
                val x = event.x
                val hitIdx = hitBounds.indexOfFirst { x >= it.left && x <= it.right }
                if (hitIdx in stats.indices && hitIdx != selectedIndex) {
                    selectedIndex = hitIdx
                    invalidate()
                    onDaySelected?.invoke(stats[hitIdx])
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()

    companion object {
        fun calculateNiceYMax(maxCount: Int): Int {
            if (maxCount <= 2) return 2
            if (maxCount <= 3) return 3
            val rem = maxCount % 3
            return if (rem == 0) maxCount else maxCount + (3 - rem)
        }
    }
}
