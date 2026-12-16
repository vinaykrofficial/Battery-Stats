package com.batterytracker.ui.home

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
import com.batterytracker.utils.ThemeManager
import kotlin.math.PI
import kotlin.math.sin

class AnimatedBatteryView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var isChargingState: Boolean = false
    private var batteryPercent: Int = 50
    private var powerWatts: Float = 0f

    private var phase: Float = 0f
    private var animator: ValueAnimator? = null
    private var currentDurationMs: Long = 2200L

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density

    private var greenColor = 0
    private var blueColor = 0
    private var amberColor = 0
    private var redColor = 0
    private var cardSubtleColor = 0
    private var strokeColor = 0
    private var textPrimary = 0

    // Pre-allocated objects for zero-GC 120Hz rendering
    private val capRect = RectF()
    private val bodyRect = RectF()
    private val innerRect = RectF()
    private val clipPath = Path()
    private val wavePath = Path()
    private val symbolPath = Path()

    private var cachedGradient: LinearGradient? = null
    private var cachedTop = -1f
    private var cachedBottom = -1f
    private var cachedTopColor = 0
    private var cachedBottomColor = 0

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
    }
    private val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val symbolPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val drainStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.4f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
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
        textPrimary = ThemeManager.resolveColor(context, R.attr.btTextPrimary)

        bgPaint.color = cardSubtleColor
        cachedGradient = null
    }

    fun updateState(isCharging: Boolean, percent: Int, watts: Float = 0f) {
        val clamped = percent.coerceIn(0, 100)
        val changed = isChargingState != isCharging ||
            batteryPercent != clamped ||
            kotlin.math.abs(powerWatts - watts) >= 1f

        isChargingState = isCharging
        batteryPercent = clamped
        powerWatts = watts

        val desiredDuration = when {
            isCharging && watts >= 15f -> 1300L
            isCharging -> 1800L
            else -> 2600L
        }
        if (currentDurationMs != desiredDuration) {
            currentDurationMs = desiredDuration
            if (isAttachedToWindow) restartAnimation()
        }
        if (changed) invalidate()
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

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val pad = dp(4f)
        val capW = width * 0.38f
        val capH = dp(6f)
        val bodyTop = pad + capH - dp(1f)
        val bodyBottom = height - pad
        val bodyLeft = pad
        val bodyRight = width - pad
        val bodyRadius = dp(14f)

        val accentTop = when {
            isChargingState -> greenColor
            batteryPercent <= 20 -> redColor
            else -> amberColor
        }
        val accentBottom = when {
            isChargingState -> blueColor
            batteryPercent <= 20 -> redColor
            else -> amberColor
        }

        // Subtle outer glow halo while charging
        if (isChargingState) {
            val haloAlpha = (24 + 24 * sin(phase * 2.0 * PI)).toInt().coerceIn(10, 52)
            glowPaint.color = greenColor
            glowPaint.alpha = haloAlpha
            canvas.drawRoundRect(
                bodyLeft - dp(3f),
                bodyTop - dp(3f),
                bodyRight + dp(3f),
                bodyBottom + dp(3f),
                bodyRadius + dp(3f),
                bodyRadius + dp(3f),
                glowPaint
            )
        }

        // Battery terminal cap
        capRect.set(
            (width - capW) / 2f,
            pad,
            (width + capW) / 2f,
            pad + capH
        )
        capPaint.color = if (isChargingState) accentTop else strokeColor
        canvas.drawRoundRect(capRect, dp(3f), dp(3f), capPaint)

        // Battery body background
        bodyRect.set(bodyLeft, bodyTop, bodyRight, bodyBottom)
        canvas.drawRoundRect(bodyRect, bodyRadius, bodyRadius, bgPaint)

        // Inner liquid clip bounds
        val inset = dp(4f)
        innerRect.set(
            bodyLeft + inset,
            bodyTop + inset,
            bodyRight - inset,
            bodyBottom - inset
        )

        clipPath.reset()
        clipPath.addRoundRect(innerRect, dp(10f), dp(10f), Path.Direction.CW)

        val saveCount = canvas.save()
        canvas.clipPath(clipPath)

        // Liquid wave level
        val innerH = innerRect.height()
        val fillRatio = (batteryPercent / 100f).coerceIn(0.06f, 1f)
        val baseY = innerRect.bottom - innerH * fillRatio
        val waveAmp = if (batteryPercent in 4..97) {
            if (isChargingState) dp(3.5f) else dp(1.8f)
        } else {
            dp(1.0f)
        }

        wavePath.reset()
        val steps = 20
        val w = innerRect.width()
        val waveDir = if (isChargingState) 1f else -1f
        for (i in 0..steps) {
            val fraction = i / steps.toFloat()
            val x = innerRect.left + w * fraction
            val angle = (fraction * 2.0 * PI) + (waveDir * phase * 2.0 * PI)
            val y = (baseY + waveAmp * sin(angle).toFloat()).coerceIn(innerRect.top, innerRect.bottom)
            if (i == 0) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
        }
        wavePath.lineTo(innerRect.right, innerRect.bottom + dp(4f))
        wavePath.lineTo(innerRect.left, innerRect.bottom + dp(4f))
        wavePath.close()

        if (cachedGradient == null ||
            cachedTop != innerRect.top ||
            cachedBottom != innerRect.bottom ||
            cachedTopColor != accentTop ||
            cachedBottomColor != accentBottom
        ) {
            cachedTop = innerRect.top
            cachedBottom = innerRect.bottom
            cachedTopColor = accentTop
            cachedBottomColor = accentBottom
            cachedGradient = LinearGradient(
                0f, innerRect.top, 0f, innerRect.bottom,
                accentTop, accentBottom, Shader.TileMode.CLAMP
            )
        }

        fillPaint.shader = cachedGradient
        fillPaint.alpha = if (isChargingState) 230 else 190
        canvas.drawPath(wavePath, fillPaint)
        fillPaint.shader = null

        // Rising bubbles (charging) vs drifting motes (discharging)
        bubblePaint.color = 0xFFFFFFFF.toInt()
        if (isChargingState) {
            val bubbleCount = if (powerWatts >= 15f) 5 else 3
            for (b in 0 until bubbleCount) {
                val t = (phase + b * (1f / bubbleCount)) % 1f
                val bx = innerRect.left + w * (0.22f + 0.56f * ((b * 0.37f) % 1f)) +
                    dp(2.5f) * sin(t * 2.0 * PI).toFloat()
                val travel = (innerRect.bottom - baseY).coerceAtLeast(dp(12f))
                val by = innerRect.bottom - t * travel
                val alpha = (150 * sin(t * PI)).toInt().coerceIn(0, 160)
                bubblePaint.alpha = alpha
                canvas.drawCircle(bx, by, dp(2.0f + (b % 2) * 0.8f), bubblePaint)
            }
        } else {
            for (m in 0 until 3) {
                val t = (phase + m * 0.33f) % 1f
                val mx = innerRect.left + w * (0.28f + m * 0.22f)
                val travel = (innerRect.bottom - baseY).coerceAtLeast(dp(10f))
                val my = baseY + t * travel
                val alpha = (110 * sin(t * PI)).toInt().coerceIn(0, 120)
                bubblePaint.alpha = alpha
                canvas.drawCircle(mx, my, dp(1.6f), bubblePaint)
            }
        }

        canvas.restoreToCount(saveCount)

        // Outer border
        borderPaint.color = if (isChargingState) accentTop else strokeColor
        canvas.drawRoundRect(bodyRect, bodyRadius, bodyRadius, borderPaint)

        // Center adaptive indicator inside battery:
        // Charging -> pulsing lightning bolt | Discharging -> downward drain chevron
        val cx = bodyRect.centerX()
        val cy = bodyRect.centerY()
        if (isChargingState) {
            val boltSize = dp(12f)
            symbolPath.reset()
            symbolPath.moveTo(cx + boltSize * 0.16f, cy - boltSize)
            symbolPath.lineTo(cx - boltSize * 0.62f, cy + boltSize * 0.14f)
            symbolPath.lineTo(cx - boltSize * 0.04f, cy + boltSize * 0.14f)
            symbolPath.lineTo(cx - boltSize * 0.18f, cy + boltSize)
            symbolPath.lineTo(cx + boltSize * 0.62f, cy - boltSize * 0.14f)
            symbolPath.lineTo(cx + boltSize * 0.04f, cy - boltSize * 0.14f)
            symbolPath.close()

            val pulse = (185 + 70 * sin(phase * 2.0 * PI)).toInt().coerceIn(160, 255)
            symbolPaint.color = 0xFFFFFFFF.toInt()
            symbolPaint.alpha = pulse
            symbolPaint.setShadowLayer(dp(4f), 0f, 0f, 0x66000000)
            canvas.drawPath(symbolPath, symbolPaint)
            symbolPaint.clearShadowLayer()
        } else {
            val driftOffset = dp(3f) * sin(phase * 2.0 * PI).toFloat()
            val arrowW = dp(6.5f)
            val arrowY = cy + driftOffset
            symbolPath.reset()
            symbolPath.moveTo(cx, arrowY - dp(7f))
            symbolPath.lineTo(cx, arrowY + dp(5f))
            symbolPath.moveTo(cx - arrowW, arrowY + dp(0.5f))
            symbolPath.lineTo(cx, arrowY + dp(6f))
            symbolPath.lineTo(cx + arrowW, arrowY + dp(0.5f))

            drainStrokePaint.color = textPrimary
            drainStrokePaint.alpha = 200
            canvas.drawPath(symbolPath, drainStrokePaint)
        }
    }
}
