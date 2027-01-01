package com.batterytracker.ui.splash

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.batterytracker.R

/** Displays the same battery mark used by the launcher and settings icons. */
class AnimatedBrandLogoView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {
    private val mark = BitmapFactory.decodeResource(resources, R.drawable.ic_batterytracker_mark)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bounds = RectF()

    var animProgress: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val heightPx = height * (0.78f + 0.14f * animProgress)
        val widthPx = heightPx * mark.width / mark.height
        val left = (width - widthPx) / 2f
        val top = (height - heightPx) / 2f
        bounds.set(left, top, left + widthPx, top + heightPx)
        paint.alpha = (160 + 95 * animProgress).toInt()
        canvas.drawBitmap(mark, null, bounds, paint)
    }
}
