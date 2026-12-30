package com.batterytracker.ui.graph

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import androidx.core.content.res.ResourcesCompat
import com.batterytracker.R
import com.batterytracker.data.db.ChargeSession
import com.batterytracker.utils.BatteryUtils
import com.batterytracker.utils.MotionUtils
import com.batterytracker.utils.ThemeManager
import java.util.Calendar
import kotlin.math.max
import kotlin.math.min

class ChargingTimelineView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    data class TimelineRow(
        val date: String,
        val label: String,
        val segments: List<TimelineSegment>
    )

    data class TimelineSegment(
        val session: ChargeSession,
        val startHour: Float,
        val endHour: Float,
        val isActive: Boolean
    )

    private var rows: List<TimelineRow> = emptyList()
    private val hitRects = mutableListOf<Pair<RectF, TimelineSegment>>()
    private var selectedSessionId: Long? = null
    private var animProgress: Float = 1f
    private var animator: ValueAnimator? = null

    var onSegmentSelected: ((TimelineSegment) -> Unit)? = null

    private val reusableTrackRect = RectF()
    private val reusableBarRect = RectF()

    private val density = resources.displayMetrics.density
    private fun dp(value: Float): Float = value * density
    private fun sp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)

    private val rowHeight = dp(32f)
    private val topPadding = dp(10f)
    private val bottomAxisHeight = dp(28f)
    private val leftLabelWidth = dp(54f)
    private val rightPadding = dp(10f)
    private val barHeight = dp(14f)

    private val customTypeface: Typeface? = runCatching {
        ResourcesCompat.getFont(context, R.font.plus_jakarta)
    }.getOrNull()

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(11f)
        textAlign = Paint.Align.LEFT
        typeface = customTypeface
        fontFeatureSettings = "tnum"
    }

    private val axisTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(10f)
        textAlign = Paint.Align.CENTER
        typeface = customTypeface
        fontFeatureSettings = "tnum"
    }

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        pathEffect = DashPathEffect(floatArrayOf(dp(4f), dp(4f)), 0f)
    }

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val selectedStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
    }

    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(13f)
        textAlign = Paint.Align.CENTER
    }

    private var greenColor = 0
    private var blueColor = 0
    private var amberColor = 0
    private var primaryTextColor = 0
    private var secondaryTextColor = 0
    private var trackColor = 0
    private var gridColor = 0

    init {
        refreshThemeColors()
    }

    fun refreshThemeColors() {
        greenColor = ThemeManager.resolveColor(context, R.attr.btAccentGreen)
        blueColor = ThemeManager.resolveColor(context, R.attr.btAccentBlue)
        amberColor = ThemeManager.resolveColor(context, R.attr.btAccentAmber)
        primaryTextColor = ThemeManager.resolveColor(context, R.attr.btTextPrimary)
        secondaryTextColor = ThemeManager.resolveColor(context, R.attr.btTextSecondary)
        trackColor = ThemeManager.resolveColor(context, R.attr.btBgCardSubtle)
        gridColor = ThemeManager.resolveColor(context, R.attr.btChartGrid)

        labelPaint.color = secondaryTextColor
        axisTextPaint.color = secondaryTextColor
        trackPaint.color = trackColor
        gridPaint.color = gridColor
        selectedStrokePaint.color = primaryTextColor
        emptyPaint.color = secondaryTextColor
    }

    fun submitData(dateList: List<String>, sessions: List<ChargeSession>) {
        refreshThemeColors()
        val now = System.currentTimeMillis()
        val builtRows = dateList.asReversed().map { dateStr ->
            val dayStartMs = parseDateStartMs(dateStr)
            val dayEndMs = dayStartMs + 24L * 3600_000L

            val segments = sessions.mapNotNull { session ->
                val rawEnd = session.endTime ?: now
                val sessionEnd = min(rawEnd, session.startTime + 14L * 3_600_000L)
                if (sessionEnd <= dayStartMs || session.startTime >= dayEndMs) {
                    null
                } else {
                    val clampedStart = max(session.startTime, dayStartMs)
                    val clampedEnd = min(sessionEnd, dayEndMs)
                    val startHour = ((clampedStart - dayStartMs) / 3_600_000f).coerceIn(0f, 24f)
                    val endHour = ((clampedEnd - dayStartMs) / 3_600_000f).coerceIn(startHour, 24f)
                    TimelineSegment(
                        session = session,
                        startHour = startHour,
                        endHour = endHour,
                        isActive = session.endTime == null
                    )
                }
            }
            TimelineRow(
                date = dateStr,
                label = BatteryUtils.shortDayAndDateLabel(dateStr),
                segments = segments
            )
        }

        rows = builtRows
        selectedSessionId = null
        requestLayout()
        startEntranceAnimation()
    }

    private fun startEntranceAnimation() {
        animator?.cancel()
        if (MotionUtils.isReducedMotionEnabled(context)) {
            animProgress = 1f
            invalidate()
            return
        }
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
        val desiredWidth = MeasureSpec.getSize(widthMeasureSpec)
        val rowCount = max(rows.size, 3)
        val desiredHeight = (topPadding + rowCount * rowHeight + bottomAxisHeight).toInt()
        setMeasuredDimension(desiredWidth, desiredHeight)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        hitRects.clear()

        if (rows.isEmpty()) {
            canvas.drawText(
                "No charging data in this range",
                width / 2f,
                height / 2f,
                emptyPaint
            )
            return
        }

        val chartLeft = paddingLeft + leftLabelWidth
        val chartRight = (width - paddingRight - rightPadding).coerceAtLeast(chartLeft + dp(40f))
        val chartWidth = chartRight - chartLeft
        val gridBottom = topPadding + rows.size * rowHeight

        // Draw vertical hour gridlines (00, 06, 12, 18, 24)
        val hours = listOf(0, 6, 12, 18, 24)
        hours.forEach { hour ->
            val x = chartLeft + (hour / 24f) * chartWidth
            canvas.drawLine(x, topPadding, x, gridBottom, gridPaint)
            val label = String.format("%02d:00", hour)
            axisTextPaint.textAlign = when (hour) {
                0 -> Paint.Align.LEFT
                24 -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
            canvas.drawText(label, x, gridBottom + dp(18f), axisTextPaint)
        }

        val radius = barHeight / 2f
        val minBarPx = dp(6f)

        rows.forEachIndexed { index, row ->
            val centerY = topPadding + index * rowHeight + rowHeight / 2f

            // Day label
            val textBaseline = centerY - (labelPaint.descent() + labelPaint.ascent()) / 2f
            canvas.drawText(row.label, paddingLeft.toFloat(), textBaseline, labelPaint)

            // Full 24h subtle track behind bars
            reusableTrackRect.set(
                chartLeft,
                centerY - barHeight / 2f,
                chartRight,
                centerY + barHeight / 2f
            )
            canvas.drawRoundRect(reusableTrackRect, radius, radius, trackPaint)

            // Session segments
            row.segments.forEach { seg ->
                val rawStart = chartLeft + (seg.startHour / 24f) * chartWidth
                val rawEnd = chartLeft + (seg.endHour / 24f) * chartWidth
                val targetWidth = max(rawEnd - rawStart, minBarPx)
                val animatedEnd = min(chartRight, rawStart + targetWidth * animProgress)

                reusableBarRect.set(
                    rawStart,
                    centerY - barHeight / 2f,
                    max(rawStart + minBarPx * animProgress, animatedEnd),
                    centerY + barHeight / 2f
                )

                barPaint.shader = if (seg.isActive) {
                    LinearGradient(
                        reusableBarRect.left, reusableBarRect.top, reusableBarRect.right, reusableBarRect.bottom,
                        amberColor, greenColor, Shader.TileMode.CLAMP
                    )
                } else {
                    LinearGradient(
                        reusableBarRect.left, reusableBarRect.top, reusableBarRect.right, reusableBarRect.bottom,
                        greenColor, blueColor, Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRoundRect(reusableBarRect, radius, radius, barPaint)
                barPaint.shader = null

                if (selectedSessionId == seg.session.id) {
                    canvas.drawRoundRect(reusableBarRect, radius, radius, selectedStrokePaint)
                }

                // Expand hit target vertically for comfortable touch
                val touchRect = RectF(
                    reusableBarRect.left - dp(6f),
                    centerY - rowHeight / 2f,
                    reusableBarRect.right + dp(6f),
                    centerY + rowHeight / 2f
                )
                hitRects.add(touchRect to seg)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            val hit = hitRects.firstOrNull { (rect, _) -> rect.contains(event.x, event.y) }
            if (hit != null) {
                selectedSessionId = hit.second.session.id
                invalidate()
                onSegmentSelected?.invoke(hit.second)
                performClick()
                return true
            }
        }
        return event.action == MotionEvent.ACTION_DOWN || super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }

    private fun parseDateStartMs(dateStr: String): Long {
        return try {
            val parts = dateStr.split("-")
            val cal = Calendar.getInstance().apply {
                set(Calendar.YEAR, parts[0].toInt())
                set(Calendar.MONTH, parts[1].toInt() - 1)
                set(Calendar.DAY_OF_MONTH, parts[2].toInt())
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            cal.timeInMillis
        } catch (_: Exception) {
            0L
        }
    }
}
