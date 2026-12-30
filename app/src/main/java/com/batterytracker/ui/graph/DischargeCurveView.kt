package com.batterytracker.ui.graph

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import androidx.core.content.res.ResourcesCompat
import com.batterytracker.R
import com.batterytracker.data.db.DischargeSample
import com.batterytracker.utils.BatteryUtils
import com.batterytracker.utils.ThemeManager

/**
 * Custom hardware-accelerated Since-Unplug Discharge Graph displaying shaded Screen-On intervals
 * behind a continuous battery drain curve, styled after the project's Plus Jakarta Sans system.
 */
class DischargeCurveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var samples: List<DischargeSample> = emptyList()
    private var unplugTimeMs: Long = 0L
    private var unplugPercent: Int = 100
    private var currentPercent: Int = 100
    private var currentTimeMs: Long = System.currentTimeMillis()

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density
    private fun sp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    private val amberColor = ThemeManager.resolveColor(context, R.attr.btAccentAmber)
    private val greenColor = ThemeManager.resolveColor(context, R.attr.btAccentGreen)
    private val gridColor = ThemeManager.resolveColor(context, R.attr.btChartGrid)
    private val textSecondary = ThemeManager.resolveColor(context, R.attr.btTextSecondary)
    private val textHint = ThemeManager.resolveColor(context, R.attr.btTextHint)

    private val customTypeface: Typeface? = runCatching {
        ResourcesCompat.getFont(context, R.font.plus_jakarta)
    }.getOrNull()

    private val screenBandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = amberColor
        alpha = 46
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = gridColor
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.4f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = amberColor
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textSecondary
        textSize = sp(10.5f)
        typeface = customTypeface
        fontFeatureSettings = "tnum"
    }

    private val curvePath = Path()
    private val bandRect = RectF()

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
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredW = MeasureSpec.getSize(widthMeasureSpec)
        val desiredH = dp(148f).toInt()
        setMeasuredDimension(
            resolveSize(desiredW, widthMeasureSpec),
            resolveSize(desiredH, heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val left = paddingLeft + dp(4f)
        val right = (width - paddingRight - dp(4f)).coerceAtLeast(left + dp(40f))
        val top = paddingTop + dp(8f)
        val bottom = (height - paddingBottom - dp(26f)).coerceAtLeast(top + dp(40f))
        val plotW = right - left
        val plotH = bottom - top

        // Horizontal subtle reference lines (0%, 50%, 100%)
        for (i in 0..2) {
            val y = top + plotH * (i / 2f)
            gridPaint.alpha = if (i == 2) 150 else 80
            canvas.drawLine(left, y, right, y, gridPaint)
        }

        if (unplugTimeMs <= 0L) {
            labelPaint.textAlign = Paint.Align.CENTER
            labelPaint.color = textHint
            canvas.drawText("Unplug charger to start live discharge graph", width / 2f, (top + bottom) / 2f, labelPaint)
            return
        }

        val spanMs = (currentTimeMs - unplugTimeMs).coerceAtLeast(60_000L)

        // Build clean ordered points list anchored with start & end
        val pts = buildList {
            add(DischargeSample(0L, 0L, unplugTimeMs, unplugPercent, samples.firstOrNull()?.isScreenOn ?: true))
            samples.filter { it.timestamp in (unplugTimeMs + 1) until currentTimeMs }.forEach { add(it) }
            add(DischargeSample(0L, 0L, currentTimeMs, currentPercent, samples.lastOrNull()?.isScreenOn ?: true))
        }

        // Shade Screen-On intervals cleanly
        for (i in 0 until pts.lastIndex) {
            if (pts[i].isScreenOn) {
                val x1 = left + ((pts[i].timestamp - unplugTimeMs).toFloat() / spanMs) * plotW
                val x2 = left + ((pts[i + 1].timestamp - unplugTimeMs).toFloat() / spanMs) * plotW
                bandRect.set(x1, top, maxOf(x2, x1 + dp(2f)), bottom)
                canvas.drawRect(bandRect, screenBandPaint)
            }
        }

        // Draw continuous drain line
        curvePath.reset()
        pts.forEachIndexed { idx, sample ->
            val x = left + ((sample.timestamp - unplugTimeMs).toFloat() / spanMs) * plotW
            val pctFrac = (sample.batteryPercent.coerceIn(0, 100) / 100f)
            val y = bottom - pctFrac * plotH
            if (idx == 0) curvePath.moveTo(x, y) else curvePath.lineTo(x, y)
        }
        linePaint.shader = LinearGradient(
            left, 0f, right, 0f,
            greenColor, amberColor, Shader.TileMode.CLAMP
        )
        canvas.drawPath(curvePath, linePaint)
        linePaint.shader = null

        val endY = bottom - (currentPercent.coerceIn(0, 100) / 100f) * plotH
        canvas.drawCircle(right, endY, dp(3.5f), dotPaint)

        // Bottom left/right endpoints
        labelPaint.color = textSecondary
        labelPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(
            "${BatteryUtils.formatTime(unplugTimeMs)} • $unplugPercent%",
            left,
            bottom + dp(18f),
            labelPaint
        )
        labelPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(
            "${BatteryUtils.formatTime(currentTimeMs)} • $currentPercent%",
            right,
            bottom + dp(18f),
            labelPaint
        )
    }
}
