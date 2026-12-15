package com.batterytracker.ui.power

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.animation.LinearInterpolator
import com.batterytracker.R
import com.batterytracker.utils.ThemeManager
import kotlin.math.sin

class BatteryFlowAnimationView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var isChargingState: Boolean = false
    private var batteryPercent: Int = 50
    private var powerWatts: Float = 0f
    private var sourceLabel: String = "AC"

    private var phase: Float = 0f
    private var animator: ValueAnimator? = null
    private var currentDurationMs: Long = 1800L

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density
    private fun sp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    private var greenColor = 0
    private var blueColor = 0
    private var amberColor = 0
    private var redColor = 0
    private var cardSubtleColor = 0
    private var strokeColor = 0
    private var textSecondary = 0

    // Pre-allocated drawing objects (zero allocations in onDraw for smooth 120Hz+)
    private val batteryBodyRect = RectF()
    private val batteryNubRect = RectF()
    private val batteryFillRect = RectF()
    private val phoneRect = RectF()
    private val phoneScreenRect = RectF()
    private val boltPath = Path()

    private var cachedGradient: LinearGradient? = null
    private var cachedGradLeft = -1f
    private var cachedGradRight = -1f
    private var cachedGradStart = 0
    private var cachedGradEnd = 0

    private val nodeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val nodeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
    }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3f)
        strokeCap = Paint.Cap.ROUND
    }
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val batteryFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(10f)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    init {
        refreshThemeColors()
    }

    fun refreshThemeColors() {
        greenColor = ThemeManager.resolveColor(context, R.attr.btAccentGreen)
        blueColor = ThemeManager.resolveColor(context, R.attr.btAccentBlue)
        amberColor = ThemeManager.resolveColor(context, R.attr.btAccentAmber)
        redColor = ThemeManager.resolveColor(context, R.attr.btAccentRed)
        cardSubtleColor = ThemeManager.resolveColor(context, R.attr.btBgCardSubtle)
        strokeColor = ThemeManager.resolveColor(context, R.attr.btStrokeSubtle)
        textSecondary = ThemeManager.resolveColor(context, R.attr.btTextSecondary)

        nodeBgPaint.color = cardSubtleColor
        labelPaint.color = textSecondary
        cachedGradient = null
    }

    fun updateScenario(
        isCharging: Boolean,
        percent: Int,
        watts: Float,
        plugLabel: String
    ) {
        val clampedPct = percent.coerceIn(0, 100)
        val changed = isChargingState != isCharging ||
            batteryPercent != clampedPct ||
            sourceLabel != plugLabel ||
            kotlin.math.abs(powerWatts - watts) >= 0.5f

        isChargingState = isCharging
        batteryPercent = clampedPct
        powerWatts = watts
        sourceLabel = plugLabel

        val desiredDuration = when {
            isCharging && watts >= 18f -> 1000L
            isCharging -> 1500L
            else -> 2100L
        }
        if (currentDurationMs != desiredDuration) {
            currentDurationMs = desiredDuration
            if (isAttachedToWindow) {
                restartAnimation()
            }
        }
        if (changed) {
            invalidate()
        }
    }

    fun startAnimation() {
        if (animator?.isRunning == true) return
        restartAnimation()
    }

    fun stopAnimation() {
        animator?.cancel()
        animator = null
    }

    private fun restartAnimation() {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = currentDurationMs
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        refreshThemeColors()
        startAnimation()
    }

    override fun onDetachedFromWindow() {
        stopAnimation()
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = dp(82f).toInt()
        setMeasuredDimension(w, resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val cy = dp(32f)
        val leftX = dp(44f)
        val rightX = width - dp(44f)
        val accent = when {
            isChargingState -> greenColor
            batteryPercent <= 20 -> redColor
            else -> amberColor
        }
        val secondaryAccent = if (isChargingState) blueColor else accent

        val trackStart = leftX + dp(30f)
        val trackEnd = rightX - dp(30f)
        if (trackEnd > trackStart) {
            trackPaint.color = strokeColor
            canvas.drawLine(trackStart, cy, trackEnd, cy, trackPaint)

            val particleCount = if (isChargingState && powerWatts >= 15f) 4 else 3
            val span = trackEnd - trackStart
            for (i in 0 until particleCount) {
                val t = (phase + i.toFloat() / particleCount) % 1f
                val px = trackStart + t * span
                val edgeFade = sin(t * Math.PI).toFloat().coerceIn(0f, 1f)

                glowPaint.color = accent
                glowPaint.alpha = (75 * edgeFade).toInt()
                canvas.drawCircle(px, cy, dp(8f), glowPaint)

                particlePaint.color = if (isChargingState && i % 2 == 1) secondaryAccent else accent
                particlePaint.alpha = (255 * edgeFade).toInt()
                canvas.drawCircle(px, cy, dp(3.8f), particlePaint)
            }
        }

        val pulseAlpha = (45 + 45 * sin(phase * Math.PI * 2.0)).toInt().coerceIn(20, 100)

        if (isChargingState) {
            drawHaloCircle(canvas, leftX, cy, dp(24f), accent, pulseAlpha)
            drawLightningBolt(canvas, leftX, cy, dp(11f), accent)
            canvas.drawText(sourceLabel.uppercase(), leftX, cy + dp(38f), labelPaint)

            drawHaloCircle(canvas, rightX, cy, dp(24f), accent, pulseAlpha)
            drawBatteryIcon(canvas, rightX, cy, batteryPercent, accent, secondaryAccent, isCharging = true)
            canvas.drawText("$batteryPercent%", rightX, cy + dp(38f), labelPaint)
        } else {
            drawHaloCircle(canvas, leftX, cy, dp(24f), accent, pulseAlpha)
            drawBatteryIcon(canvas, leftX, cy, batteryPercent, accent, accent, isCharging = false)
            canvas.drawText("$batteryPercent%", leftX, cy + dp(38f), labelPaint)

            drawHaloCircle(canvas, rightX, cy, dp(24f), accent, (pulseAlpha * 0.6f).toInt())
            drawPhoneNodeIcon(canvas, rightX, cy, accent)
            canvas.drawText("SYSTEM", rightX, cy + dp(38f), labelPaint)
        }
    }

    private fun drawHaloCircle(canvas: Canvas, cx: Float, cy: Float, radius: Float, accent: Int, haloAlpha: Int) {
        glowPaint.color = accent
        glowPaint.alpha = haloAlpha
        canvas.drawCircle(cx, cy, radius + dp(4f), glowPaint)

        canvas.drawCircle(cx, cy, radius, nodeBgPaint)
        nodeStrokePaint.color = accent
        nodeStrokePaint.alpha = 180
        canvas.drawCircle(cx, cy, radius, nodeStrokePaint)
    }

    private fun drawLightningBolt(canvas: Canvas, cx: Float, cy: Float, size: Float, color: Int) {
        boltPath.reset()
        boltPath.moveTo(cx + size * 0.15f, cy - size)
        boltPath.lineTo(cx - size * 0.65f, cy + size * 0.15f)
        boltPath.lineTo(cx - size * 0.05f, cy + size * 0.15f)
        boltPath.lineTo(cx - size * 0.2f, cy + size)
        boltPath.lineTo(cx + size * 0.65f, cy - size * 0.15f)
        boltPath.lineTo(cx + size * 0.05f, cy - size * 0.15f)
        boltPath.close()

        iconPaint.color = color
        canvas.drawPath(boltPath, iconPaint)
    }

    private fun drawBatteryIcon(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        percent: Int,
        startColor: Int,
        endColor: Int,
        isCharging: Boolean
    ) {
        val bw = dp(26f)
        val bh = dp(14f)
        batteryBodyRect.set(cx - bw / 2f - dp(1f), cy - bh / 2f, cx + bw / 2f - dp(1f), cy + bh / 2f)
        batteryNubRect.set(batteryBodyRect.right, cy - dp(3f), batteryBodyRect.right + dp(2.5f), cy + dp(3f))

        nodeStrokePaint.color = textSecondary
        nodeStrokePaint.alpha = 200
        canvas.drawRoundRect(batteryBodyRect, dp(3f), dp(3f), nodeStrokePaint)
        iconPaint.color = textSecondary
        canvas.drawRoundRect(batteryNubRect, dp(1f), dp(1f), iconPaint)

        val inset = dp(2f)
        val maxFillW = (batteryBodyRect.width() - inset * 2f).coerceAtLeast(0f)
        val baseRatio = (percent / 100f).coerceIn(0.08f, 1f)
        val animatedRatio = if (isCharging) {
            val shimmer = (0.06f * sin(phase * Math.PI * 2.0)).toFloat()
            (baseRatio + shimmer).coerceIn(0.1f, 1f)
        } else {
            baseRatio
        }
        val fillLeft = batteryBodyRect.left + inset
        val fillRight = fillLeft + maxFillW * animatedRatio
        batteryFillRect.set(
            fillLeft,
            batteryBodyRect.top + inset,
            fillRight,
            batteryBodyRect.bottom - inset
        )

        if (cachedGradient == null ||
            cachedGradLeft != fillLeft ||
            cachedGradRight != fillRight ||
            cachedGradStart != startColor ||
            cachedGradEnd != endColor
        ) {
            cachedGradLeft = fillLeft
            cachedGradRight = fillRight
            cachedGradStart = startColor
            cachedGradEnd = endColor
            cachedGradient = LinearGradient(
                fillLeft, batteryFillRect.top, fillRight.coerceAtLeast(fillLeft + 1f), batteryFillRect.bottom,
                startColor, endColor, Shader.TileMode.CLAMP
            )
        }
        batteryFillPaint.shader = cachedGradient
        canvas.drawRoundRect(batteryFillRect, dp(2f), dp(2f), batteryFillPaint)
        batteryFillPaint.shader = null
    }

    private fun drawPhoneNodeIcon(canvas: Canvas, cx: Float, cy: Float, accent: Int) {
        val pw = dp(14f)
        val ph = dp(22f)
        phoneRect.set(cx - pw / 2f, cy - ph / 2f, cx + pw / 2f, cy + ph / 2f)
        nodeStrokePaint.color = accent
        nodeStrokePaint.alpha = 230
        canvas.drawRoundRect(phoneRect, dp(3f), dp(3f), nodeStrokePaint)

        phoneScreenRect.set(
            phoneRect.left + dp(2.5f),
            phoneRect.top + dp(3.5f),
            phoneRect.right - dp(2.5f),
            phoneRect.bottom - dp(3.5f)
        )
        iconPaint.color = accent
        iconPaint.alpha = 90
        canvas.drawRoundRect(phoneScreenRect, dp(1.5f), dp(1.5f), iconPaint)
        iconPaint.alpha = 255
    }
}
