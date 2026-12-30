package com.batterytracker.ui.splash

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import androidx.core.content.res.ResourcesCompat
import com.batterytracker.R
import kotlin.math.cos
import kotlin.math.sin

/**
 * Hardware-accelerated animated version of BatteryTracker's icon:
 * dark charcoal squircle, sweeping emerald ECG pulse wave, rising liquid charge,
 * glowing bolt, and staggered corner vitals. Zero allocations inside onDraw.
 */
class AnimatedBrandLogoView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var animProgress: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    private val customTypeface: Typeface? = runCatching {
        Typeface.create(ResourcesCompat.getFont(context, R.font.plus_jakarta), Typeface.BOLD)
    }.getOrNull()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(110, 138, 158, 176)
    }
    private val ecgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val ecgGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(90, 90, 255, 180)
    }
    private val casingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val chamberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.rgb(20, 28, 36)
    }
    private val liquidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val meniscusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(140, 138, 255, 200)
    }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(72, 225, 255, 240)
    }
    private val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.rgb(232, 255, 242)
    }
    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val miniBatteryStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val pctPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = customTypeface
        fontFeatureSettings = "tnum"
        textAlign = Paint.Align.CENTER
    }

    private val rect = RectF()
    private val squirclePath = Path()
    private val chamberClipPath = Path()
    private val ecgLeftPath = Path()
    private val ecgRightPath = Path()
    private val ecgSegLeft = Path()
    private val ecgSegRight = Path()
    private val ecgMeasureLeft = PathMeasure()
    private val ecgMeasureRight = PathMeasure()
    private val boltPath = Path()
    private val heartPath = Path()

    private var cachedSize = 0
    private var s = 1f

    private fun ensureGeometry(size: Int) {
        if (size <= 0 || size == cachedSize) return
        cachedSize = size
        s = size / 512f

        bgPaint.shader = LinearGradient(
            0f, 0f, 0f, size.toFloat(),
            Color.rgb(38, 47, 57),
            Color.rgb(20, 26, 33),
            Shader.TileMode.CLAMP
        )
        auraPaint.shader = RadialGradient(
            size * 0.5f, size * 0.52f, 190f * s,
            Color.argb(60, 16, 220, 130),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        casingPaint.shader = LinearGradient(
            0f, 118f * s, 0f, 428f * s,
            Color.rgb(156, 246, 200),
            Color.rgb(14, 198, 108),
            Shader.TileMode.CLAMP
        )

        squirclePath.reset()
        rect.set(16f * s, 16f * s, (512f - 16f) * s, (512f - 16f) * s)
        squirclePath.addRoundRect(rect, 112f * s, 112f * s, Path.Direction.CW)

        chamberClipPath.reset()
        rect.set(186f * s, 136f * s, 326f * s, 410f * s)
        chamberClipPath.addRoundRect(rect, 20f * s, 20f * s, Path.Direction.CW)

        ecgLeftPath.reset()
        ecgLeftPath.moveTo(188f * s, 314f * s)
        ecgLeftPath.lineTo(178f * s, 292f * s)
        ecgLeftPath.lineTo(164f * s, 372f * s)
        ecgLeftPath.lineTo(150f * s, 228f * s)
        ecgLeftPath.lineTo(136f * s, 362f * s)
        ecgLeftPath.lineTo(124f * s, 268f * s)
        ecgLeftPath.lineTo(110f * s, 314f * s)
        ecgLeftPath.lineTo(48f * s, 314f * s)
        ecgMeasureLeft.setPath(ecgLeftPath, false)

        ecgRightPath.reset()
        ecgRightPath.moveTo(324f * s, 314f * s)
        ecgRightPath.lineTo(334f * s, 292f * s)
        ecgRightPath.lineTo(348f * s, 372f * s)
        ecgRightPath.lineTo(362f * s, 228f * s)
        ecgRightPath.lineTo(376f * s, 362f * s)
        ecgRightPath.lineTo(388f * s, 268f * s)
        ecgRightPath.lineTo(402f * s, 314f * s)
        ecgRightPath.lineTo(464f * s, 314f * s)
        ecgMeasureRight.setPath(ecgRightPath, false)

        boltPath.reset()
        boltPath.moveTo(271f * s, 196f * s)
        boltPath.lineTo(218f * s, 282f * s)
        boltPath.lineTo(253f * s, 282f * s)
        boltPath.lineTo(241f * s, 354f * s)
        boltPath.lineTo(294f * s, 266f * s)
        boltPath.lineTo(259f * s, 266f * s)
        boltPath.close()

        heartPath.reset()
        val hx = 104f * s
        val hy = 392f * s
        val hs = 1.05f * s
        for (deg in 0..360 step 8) {
            val rad = Math.toRadians(deg.toDouble())
            val px = 16.0 * sin(rad) * sin(rad) * sin(rad)
            val py = -(13.0 * cos(rad) - 5.0 * cos(2 * rad) - 2.0 * cos(3 * rad) - cos(4 * rad))
            val x = (hx + px * hs).toFloat()
            val y = (hy + py * hs).toFloat()
            if (deg == 0) heartPath.moveTo(x, y) else heartPath.lineTo(x, y)
        }
        heartPath.close()

        rimPaint.strokeWidth = 3f * s
        ecgPaint.strokeWidth = 5.5f * s
        ecgGlowPaint.strokeWidth = 12f * s
        miniBatteryStrokePaint.strokeWidth = 3.5f * s
        pctPaint.textSize = 28f * s
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = minOf(width, height)
        if (size <= 0) return
        ensureGeometry(size)

        // 1. Dark squircle container + rim
        canvas.save()
        canvas.clipPath(squirclePath)
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bgPaint)
        auraPaint.alpha = (45 + 170 * animProgress).toInt().coerceIn(0, 255)
        canvas.drawCircle(size * 0.5f, size * 0.52f, 190f * s, auraPaint)
        canvas.restore()
        canvas.drawPath(squirclePath, rimPaint)

        // 2. Symmetrical sweeping ECG pulse
        val waveFrac = (animProgress / 0.65f).coerceIn(0f, 1f)
        if (waveFrac > 0f) {
            ecgSegLeft.reset()
            ecgSegRight.reset()
            ecgMeasureLeft.getSegment(0f, ecgMeasureLeft.length * waveFrac, ecgSegLeft, true)
            ecgMeasureRight.getSegment(0f, ecgMeasureRight.length * waveFrac, ecgSegRight, true)

            ecgPaint.shader = LinearGradient(
                48f * s, 0f, 464f * s, 0f,
                intArrayOf(
                    Color.argb(36, 54, 201, 135),
                    Color.rgb(71, 223, 155),
                    Color.rgb(142, 247, 198),
                    Color.rgb(71, 223, 155),
                    Color.argb(36, 54, 201, 135)
                ),
                floatArrayOf(0f, 0.28f, 0.5f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(ecgSegLeft, ecgGlowPaint)
            canvas.drawPath(ecgSegRight, ecgGlowPaint)
            canvas.drawPath(ecgSegLeft, ecgPaint)
            canvas.drawPath(ecgSegRight, ecgPaint)
            ecgPaint.shader = null
        }

        // 3. Central battery casing & rising liquid fill
        rect.set(222f * s, 92f * s, 290f * s, 122f * s)
        canvas.drawRoundRect(rect, 9f * s, 9f * s, casingPaint)
        rect.set(168f * s, 118f * s, 344f * s, 428f * s)
        canvas.drawRoundRect(rect, 34f * s, 34f * s, casingPaint)

        rect.set(182f * s, 132f * s, 330f * s, 414f * s)
        canvas.drawRoundRect(rect, 24f * s, 24f * s, chamberPaint)

        val fillFrac = 0.28f + 0.56f * (animProgress / 0.72f).coerceIn(0f, 1f)
        val liqTop = 410f * s - (410f - 136f) * s * fillFrac
        liquidPaint.shader = LinearGradient(
            0f, liqTop, 0f, 410f * s,
            Color.rgb(24, 232, 134),
            Color.rgb(8, 166, 94),
            Shader.TileMode.CLAMP
        )

        canvas.save()
        canvas.clipPath(chamberClipPath)
        rect.set(186f * s, liqTop, 326f * s, 410f * s)
        canvas.drawRect(rect, liquidPaint)
        rect.set(186f * s, liqTop, 326f * s, liqTop + 12f * s)
        canvas.drawRect(rect, meniscusPaint)
        rect.set(197f * s, 148f * s, 213f * s, 398f * s)
        canvas.drawRoundRect(rect, 8f * s, 8f * s, sheenPaint)
        canvas.restore()

        // 4. Lightning bolt pop-in
        val boltScale = 0.82f + 0.18f * ((animProgress - 0.12f) / 0.48f).coerceIn(0f, 1f)
        val boltAlpha = ((animProgress - 0.08f) / 0.35f).coerceIn(0f, 1f)
        if (boltAlpha > 0f) {
            canvas.save()
            canvas.scale(boltScale, boltScale, 256f * s, 275f * s)
            boltPaint.alpha = (245 * boltAlpha).toInt()
            canvas.drawPath(boltPath, boltPaint)
            canvas.restore()
        }

        // 5. Staggered 4 corner telemetry symbols
        val cornerAlpha = ((animProgress - 0.38f) / 0.42f).coerceIn(0f, 1f)
        if (cornerAlpha > 0f) {
            val a = (235 * cornerAlpha).toInt()
            val ySlide = (1f - cornerAlpha) * 8f * s

            canvas.save()
            canvas.translate(0f, ySlide)

            cornerPaint.color = Color.argb(a, 132, 236, 186)
            rect.set(84f * s, 146f * s, 140f * s, 154f * s)
            canvas.drawRoundRect(rect, 4f * s, 4f * s, cornerPaint)
            cornerPaint.color = Color.argb(a, 104, 134, 142)
            rect.set(84f * s, 162f * s, 124f * s, 169f * s)
            canvas.drawRoundRect(rect, 3.5f * s, 3.5f * s, cornerPaint)
            cornerPaint.color = Color.argb(a, 76, 98, 108)
            rect.set(84f * s, 177f * s, 108f * s, 184f * s)
            canvas.drawRoundRect(rect, 3.5f * s, 3.5f * s, cornerPaint)

            miniBatteryStrokePaint.color = Color.argb(a, 128, 146, 160)
            rect.set(362f * s, 138f * s, 422f * s, 170f * s)
            canvas.drawRoundRect(rect, 7f * s, 7f * s, miniBatteryStrokePaint)
            cornerPaint.color = Color.argb(a, 128, 146, 160)
            rect.set(422f * s, 147f * s, 429f * s, 161f * s)
            canvas.drawRoundRect(rect, 2.5f * s, 2.5f * s, cornerPaint)
            cornerPaint.color = Color.argb(a, 74, 224, 154)
            rect.set(368f * s, 144f * s, 408f * s, 164f * s)
            canvas.drawRoundRect(rect, 4f * s, 4f * s, cornerPaint)

            cornerPaint.color = Color.argb(a, 92, 228, 166)
            canvas.drawPath(heartPath, cornerPaint)

            pctPaint.color = Color.argb(a, 198, 246, 222)
            canvas.drawText("100%", 394f * s, 396f * s, pctPaint)

            canvas.restore()
        }
    }
}
