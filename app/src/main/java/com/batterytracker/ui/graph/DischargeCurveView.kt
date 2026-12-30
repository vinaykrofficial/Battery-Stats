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
import androidx.core.graphics.ColorUtils
import com.batterytracker.R
import com.batterytracker.data.db.DischargeSample
import com.batterytracker.utils.BatteryUtils
import com.batterytracker.utils.MotionUtils
import com.batterytracker.utils.ThemeManager
import kotlin.math.abs

/**
 * BatteryTracker interactive discharge timeline: emerald-to-blue continuous drain curve,
 * gradient area fill, screen-active ribbon track, and finger scrub inspection.
 */
class DischargeCurveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    data class InspectedPoint(
        val timestamp: Long,
        val percent: Int,
        val isScreenOn: Boolean
    )

    var onPointSelected: ((InspectedPoint?) -> Unit)? = null

    private var samples: List<DischargeSample> = emptyList()
    private var renderedPoints: List<DischargeSample> = emptyList()
    private var unplugTimeMs: Long = 0L
    private var unplugPercent: Int = 100
    private var currentPercent: Int = 100
    private var currentTimeMs: Long = System.currentTimeMillis()
    private var selectedIndex: Int = -1
    private var animProgress: Float = 1f
    private var animator: ValueAnimator? = null

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density
    private fun sp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    private val greenColor = ThemeManager.resolveColor(context, R.attr.btAccentGreen)
    private val blueColor = ThemeManager.resolveColor(context, R.attr.btAccentBlue)
    private val amberColor = ThemeManager.resolveColor(context, R.attr.btAccentAmber)
    private val gridColor = ThemeManager.resolveColor(context, R.attr.btChartGrid)
    private val trackColor = ThemeManager.resolveColor(context, R.attr.btBgCardSubtle)
    private val cardColor = ThemeManager.resolveColor(context, R.attr.btBgCard)
    private val textSecondary = ThemeManager.resolveColor(context, R.attr.btTextSecondary)
    private val textHint = ThemeManager.resolveColor(context, R.attr.btTextHint)

    private val customTypeface: Typeface? = runCatching {
        ResourcesCompat.getFont(context, R.font.plus_jakarta)
    }.getOrNull()

    private val screenBandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ColorUtils.setAlphaComponent(greenColor, 26)
    }
    private val activityTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = trackColor
    }
    private val activityPillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = greenColor
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = gridColor
        pathEffect = DashPathEffect(floatArrayOf(dp(4f), dp(4f)), 0f)
    }
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.4f)
        color = ColorUtils.setAlphaComponent(blueColor, 180)
        pathEffect = DashPathEffect(floatArrayOf(dp(3f), dp(3f)), 0f)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.6f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = blueColor
    }
    private val dotHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = cardColor
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textSecondary
        textSize = sp(10.5f)
        typeface = customTypeface
        fontFeatureSettings = "tnum"
    }

    private val curvePath = Path()
    private val areaPath = Path()
    private val bandRect = RectF()
    private val trackRect = RectF()

    private var plotLeft = 0f
    private var plotRight = 0f
    private var plotTop = 0f
    private var plotBottom = 0f

    fun submitData(
        samples: List<DischargeSample>,
        unplugTimeMs: Long,
        unplugPercent: Int,
        currentPercent: Int,
        endTimeMs: Long = System.currentTimeMillis()
    ) {
        this.samples = samples
        this.unplugTimeMs = unplugTimeMs
        this.unplugPercent = unplugPercent
        this.currentPercent = currentPercent
        this.currentTimeMs = maxOf(endTimeMs, unplugTimeMs + 60_000L)
        this.selectedIndex = -1

        this.renderedPoints = if (unplugTimeMs <= 0L) {
            emptyList()
        } else {
            buildList {
                add(DischargeSample(0L, 0L, unplugTimeMs, unplugPercent, samples.firstOrNull()?.isScreenOn ?: true))
                samples.filter { it.timestamp in (unplugTimeMs + 1) until currentTimeMs }.forEach { add(it) }
                add(DischargeSample(0L, 0L, currentTimeMs, currentPercent, samples.lastOrNull()?.isScreenOn ?: true))
            }
        }
        startEntranceAnimation()
    }

    private fun startEntranceAnimation() {
        animator?.cancel()
        if (MotionUtils.isReducedMotionEnabled(context) || renderedPoints.isEmpty()) {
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
        val desiredW = MeasureSpec.getSize(widthMeasureSpec)
        val desiredH = dp(164f).toInt()
        setMeasuredDimension(
            resolveSize(desiredW, widthMeasureSpec),
            resolveSize(desiredH, heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        plotLeft = paddingLeft + dp(4f)
        plotRight = (width - paddingRight - dp(4f)).coerceAtLeast(plotLeft + dp(40f))
        plotTop = paddingTop + dp(10f)
        plotBottom = (height - paddingBottom - dp(38f)).coerceAtLeast(plotTop + dp(40f))
        val plotW = plotRight - plotLeft
        val plotH = plotBottom - plotTop

        for (i in 0..2) {
            val y = plotTop + plotH * (i / 2f)
            gridPaint.alpha = if (i == 2) 150 else 80
            canvas.drawLine(plotLeft, y, plotRight, y, gridPaint)
        }

        if (unplugTimeMs <= 0L || renderedPoints.isEmpty()) {
            labelPaint.textAlign = Paint.Align.CENTER
            labelPaint.color = textHint
            canvas.drawText(
                "Unplug charger to plot battery cycle",
                width / 2f,
                (plotTop + plotBottom) / 2f,
                labelPaint
            )
            return
        }

        val spanMs = (currentTimeMs - unplugTimeMs).coerceAtLeast(60_000L)
        val ribbonTop = plotBottom + dp(7f)
        val ribbonBottom = ribbonTop + dp(4.5f)
        trackRect.set(plotLeft, ribbonTop, plotRight, ribbonBottom)
        canvas.drawRoundRect(trackRect, dp(2.25f), dp(2.25f), activityTrackPaint)

        for (i in 0 until renderedPoints.lastIndex) {
            if (renderedPoints[i].isScreenOn) {
                val x1 = plotLeft + ((renderedPoints[i].timestamp - unplugTimeMs).toFloat() / spanMs) * plotW * animProgress
                val x2 = plotLeft + ((renderedPoints[i + 1].timestamp - unplugTimeMs).toFloat() / spanMs) * plotW * animProgress
                bandRect.set(x1, plotTop, maxOf(x2, x1 + dp(2f)), plotBottom)
                canvas.drawRect(bandRect, screenBandPaint)
                bandRect.set(x1, ribbonTop, maxOf(x2, x1 + dp(3f)), ribbonBottom)
                canvas.drawRoundRect(bandRect, dp(2.25f), dp(2.25f), activityPillPaint)
            }
        }

        curvePath.reset()
        areaPath.reset()
        var lastX = plotLeft
        renderedPoints.forEachIndexed { idx, sample ->
            val x = plotLeft + ((sample.timestamp - unplugTimeMs).toFloat() / spanMs) * plotW * animProgress
            val pctFrac = (sample.batteryPercent.coerceIn(0, 100) / 100f)
            val y = plotBottom - pctFrac * plotH
            if (idx == 0) {
                curvePath.moveTo(x, y)
                areaPath.moveTo(x, plotBottom)
                areaPath.lineTo(x, y)
            } else {
                curvePath.lineTo(x, y)
                areaPath.lineTo(x, y)
            }
            lastX = x
        }
        areaPath.lineTo(lastX, plotBottom)
        areaPath.close()

        fillPaint.shader = LinearGradient(
            0f, plotTop, 0f, plotBottom,
            ColorUtils.setAlphaComponent(greenColor, 64),
            ColorUtils.setAlphaComponent(blueColor, 4),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(areaPath, fillPaint)
        fillPaint.shader = null

        linePaint.shader = LinearGradient(
            plotLeft, 0f, plotRight, 0f,
            greenColor, blueColor, Shader.TileMode.CLAMP
        )
        canvas.drawPath(curvePath, linePaint)
        linePaint.shader = null

        val activeIdx = if (selectedIndex in renderedPoints.indices) selectedIndex else renderedPoints.lastIndex
        val focusSample = renderedPoints[activeIdx]
        val focusX = plotLeft + ((focusSample.timestamp - unplugTimeMs).toFloat() / spanMs) * plotW * animProgress
        val focusY = plotBottom - (focusSample.batteryPercent.coerceIn(0, 100) / 100f) * plotH
        if (selectedIndex in renderedPoints.indices) {
            canvas.drawLine(focusX, plotTop, focusX, plotBottom, guidePaint)
        }
        dotPaint.color = if (focusSample.isScreenOn) greenColor else blueColor
        canvas.drawCircle(focusX, focusY, dp(5.5f), dotHaloPaint)
        canvas.drawCircle(focusX, focusY, dp(3.8f), dotPaint)

        val baselineY = ribbonBottom + dp(16f)
        labelPaint.color = textSecondary
        labelPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(
            "${BatteryUtils.formatTime(unplugTimeMs)} • $unplugPercent%",
            plotLeft,
            baselineY,
            labelPaint
        )
        labelPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(
            "${BatteryUtils.formatTime(currentTimeMs)} • $currentPercent%",
            plotRight,
            baselineY,
            labelPaint
        )
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (renderedPoints.isEmpty() || unplugTimeMs <= 0L) return super.onTouchEvent(event)
        val plotW = (plotRight - plotLeft).coerceAtLeast(1f)
        val spanMs = (currentTimeMs - unplugTimeMs).coerceAtLeast(60_000L)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val targetFrac = ((event.x - plotLeft) / plotW).coerceIn(0f, 1f)
                val targetTime = unplugTimeMs + (spanMs * targetFrac).toLong()
                val nearest = renderedPoints.indices.minByOrNull { abs(renderedPoints[it].timestamp - targetTime) } ?: return true
                if (nearest != selectedIndex) {
                    selectedIndex = nearest
                    val s = renderedPoints[nearest]
                    onPointSelected?.invoke(InspectedPoint(s.timestamp, s.batteryPercent, s.isScreenOn))
                    invalidate()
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

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }
}
