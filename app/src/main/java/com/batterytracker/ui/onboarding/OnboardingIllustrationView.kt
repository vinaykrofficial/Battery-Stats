package com.batterytracker.ui.onboarding

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import com.batterytracker.R
import com.batterytracker.utils.MotionUtils
import com.batterytracker.utils.ThemeManager
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class OnboardingIllustrationView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var pageIndex: Int = 0
        set(value) {
            field = value
            invalidate()
        }

    private var phase = 0f
    private var animator: ValueAnimator? = null

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density

    private val greenColor = ThemeManager.resolveColor(context, R.attr.btAccentGreen)
    private val blueColor = ThemeManager.resolveColor(context, R.attr.btAccentBlue)
    private val amberColor = ThemeManager.resolveColor(context, R.attr.btAccentAmber)
    private val cardColor = ThemeManager.resolveColor(context, R.attr.btBgCardSubtle)
    private val strokeColor = ThemeManager.resolveColor(context, R.attr.btStrokeSubtle)

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val rect1 = RectF()
    private val rect2 = RectF()
    private val path = Path()

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animator?.cancel()
        if (MotionUtils.isReducedMotionEnabled(context)) {
            phase = 0.35f
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2800L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val cx = width / 2f
        val cy = height / 2f
        val radius = minOf(width, height) * 0.36f

        // Concentric pulsing rings background
        for (r in 1..2) {
            val pulse = 1f + 0.05f * sin(phase * 2.0 * PI + r).toFloat()
            strokePaint.color = if (r == 1) greenColor else blueColor
            strokePaint.strokeWidth = dp(1.5f)
            strokePaint.alpha = if (r == 1) 55 else 35
            canvas.drawCircle(cx, cy, radius * (0.72f + r * 0.24f) * pulse, strokePaint)
        }

        fillPaint.color = cardColor
        fillPaint.alpha = 255
        canvas.drawCircle(cx, cy, radius * 0.68f, fillPaint)
        strokePaint.color = strokeColor
        strokePaint.strokeWidth = dp(2f)
        strokePaint.alpha = 255
        canvas.drawCircle(cx, cy, radius * 0.68f, strokePaint)

        when (pageIndex) {
            0 -> drawChargingBatteryScene(canvas, cx, cy, radius)
            1 -> drawPowerFlowScene(canvas, cx, cy, radius)
            2 -> drawCurveScene(canvas, cx, cy, radius)
            else -> drawSyncThemeScene(canvas, cx, cy, radius)
        }
    }

    private fun drawChargingBatteryScene(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val bw = radius * 0.48f
        val bh = radius * 0.74f
        rect1.set(cx - bw * 0.3f, cy - bh / 2f - dp(6f), cx + bw * 0.3f, cy - bh / 2f)
        fillPaint.color = greenColor
        fillPaint.alpha = 255
        canvas.drawRoundRect(rect1, dp(3f), dp(3f), fillPaint)

        rect1.set(cx - bw / 2f, cy - bh / 2f, cx + bw / 2f, cy + bh / 2f)
        strokePaint.color = greenColor
        strokePaint.strokeWidth = dp(3f)
        strokePaint.alpha = 230
        canvas.drawRoundRect(rect1, dp(10f), dp(10f), strokePaint)

        val fillFrac = 0.45f + 0.35f * (0.5f + 0.5f * sin(phase * 2.0 * PI).toFloat())
        val inset = dp(5f)
        rect2.set(
            rect1.left + inset,
            rect1.bottom - inset - (rect1.height() - inset * 2f) * fillFrac,
            rect1.right - inset,
            rect1.bottom - inset
        )
        fillPaint.shader = LinearGradient(
            0f, rect2.top, 0f, rect2.bottom,
            greenColor, blueColor, Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect2, dp(6f), dp(6f), fillPaint)
        fillPaint.shader = null

        // Subtle rising energy bubbles & bolt inside battery
        fillPaint.color = android.graphics.Color.WHITE
        for (i in 0..2) {
            val t = (phase + i * 0.33f) % 1f
            val bx = rect2.left + rect2.width() * (0.28f + i * 0.22f)
            val by = rect2.bottom - t * rect2.height() * 0.85f
            if (by > rect2.top + dp(3f)) {
                fillPaint.alpha = ((1f - t) * 145f).toInt().coerceIn(20, 145)
                canvas.drawCircle(bx, by, dp(1.8f + (i % 2) * 0.6f), fillPaint)
            }
        }
        val bs = radius * 0.14f
        path.reset()
        path.moveTo(cx + bs * 0.2f, cy - bs)
        path.lineTo(cx - bs * 0.7f, cy + bs * 0.12f)
        path.lineTo(cx - bs * 0.05f, cy + bs * 0.12f)
        path.lineTo(cx - bs * 0.2f, cy + bs)
        path.lineTo(cx + bs * 0.7f, cy - bs * 0.12f)
        path.lineTo(cx + bs * 0.05f, cy - bs * 0.12f)
        path.close()
        fillPaint.alpha = 235
        canvas.drawPath(path, fillPaint)
    }

    private fun drawPowerFlowScene(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        // Animated orbiting energy dots + center bolt
        for (i in 0 until 3) {
            val angle = phase * 2.0 * PI + i * (2.0 * PI / 3.0)
            val ox = cx + radius * 0.8f * cos(angle).toFloat()
            val oy = cy + radius * 0.8f * sin(angle).toFloat()
            fillPaint.color = when (i) {
                0 -> greenColor
                1 -> blueColor
                else -> amberColor
            }
            fillPaint.alpha = 230
            canvas.drawCircle(ox, oy, dp(6f), fillPaint)
        }

        val s = radius * 0.34f
        path.reset()
        path.moveTo(cx + s * 0.15f, cy - s)
        path.lineTo(cx - s * 0.6f, cy + s * 0.14f)
        path.lineTo(cx - s * 0.05f, cy + s * 0.14f)
        path.lineTo(cx - s * 0.2f, cy + s)
        path.lineTo(cx + s * 0.6f, cy - s * 0.14f)
        path.lineTo(cx + s * 0.05f, cy - s * 0.14f)
        path.close()
        fillPaint.color = greenColor
        fillPaint.alpha = 255
        canvas.drawPath(path, fillPaint)
    }

    private fun drawCurveScene(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val left = cx - radius * 0.42f
        val right = cx + radius * 0.42f
        val top = cy - radius * 0.3f
        val bottom = cy + radius * 0.3f

        // Hairline grid lines
        strokePaint.color = strokeColor
        strokePaint.strokeWidth = dp(1f)
        strokePaint.alpha = 110
        canvas.drawLine(left, bottom, right, bottom, strokePaint)
        canvas.drawLine(left, (top + bottom) / 2f, right, (top + bottom) / 2f, strokePaint)

        // Animated current curve
        path.reset()
        val pts = 16
        var endGx = right
        var endGy = bottom
        for (i in 0..pts) {
            val t = i / pts.toFloat()
            val x = left + (right - left) * t
            val wave = sin(t * PI * 2.0 + phase * 2.0 * PI).toFloat() * dp(4.5f)
            val y = bottom - (bottom - top) * (0.75f - 0.35f * t * t) + wave * 0.35f
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            if (i == pts) {
                endGx = x; endGy = y
            }
        }
        strokePaint.color = greenColor
        strokePaint.strokeWidth = dp(3f)
        strokePaint.alpha = 255
        canvas.drawPath(path, strokePaint)

        // Animated voltage curve
        path.reset()
        var endBx = right
        var endBy = bottom
        for (i in 0..pts) {
            val t = i / pts.toFloat()
            val x = left + (right - left) * t
            val y = bottom - (bottom - top) * (0.25f + 0.55f * t)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            if (i == pts) {
                endBx = x; endBy = y
            }
        }
        strokePaint.color = blueColor
        strokePaint.strokeWidth = dp(2.8f)
        strokePaint.alpha = 235
        canvas.drawPath(path, strokePaint)

        fillPaint.color = greenColor
        fillPaint.alpha = 255
        canvas.drawCircle(endGx, endGy, dp(3.8f), fillPaint)
        fillPaint.color = blueColor
        canvas.drawCircle(endBx, endBy, dp(3.5f), fillPaint)
    }

    private fun drawSyncThemeScene(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        // Connected orbital track
        strokePaint.color = strokeColor
        strokePaint.strokeWidth = dp(1.5f)
        strokePaint.alpha = 180
        canvas.drawCircle(cx, cy, radius * 0.34f, strokePaint)

        // Three theme / sync circles orbiting gently
        val colors = listOf(greenColor, blueColor, amberColor)
        for (i in 0 until 3) {
            val angle = -PI / 2.0 + i * (2.0 * PI / 3.0) + phase * 2.0 * PI * 0.25
            val sx = cx + radius * 0.34f * cos(angle).toFloat()
            val sy = cy + radius * 0.34f * sin(angle).toFloat()
            fillPaint.color = colors[i]
            fillPaint.alpha = 240
            canvas.drawCircle(sx, sy, dp(12.5f), fillPaint)
        }
    }
}
