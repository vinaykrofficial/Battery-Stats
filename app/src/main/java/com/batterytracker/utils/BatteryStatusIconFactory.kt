package com.batterytracker.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.drawable.IconCompat
import com.batterytracker.R

/**
 * Generates crisp monochrome white status-bar & stock-AOD small icons showing live battery %
 * (e.g., "86", "100") so Android auto-tints them cleanly on both dark AODs and light status bars.
 */
object BatteryStatusIconFactory {

    @Volatile
    private var cachedKey: String? = null

    @Volatile
    private var cachedIcon: IconCompat? = null

    @Volatile
    private var cachedTypeface: Typeface? = null

    fun createLivePercentIcon(context: Context, percent: Int, isCharging: Boolean): IconCompat {
        val clamped = percent.coerceIn(0, 100)
        val key = "$clamped|$isCharging"
        cachedIcon?.let { existing ->
            if (cachedKey == key) return existing
        }

        val bitmap = renderBitmap(context, clamped, isCharging)
        val icon = IconCompat.createWithBitmap(bitmap)
        cachedKey = key
        cachedIcon = icon
        return icon
    }

    fun renderBitmap(context: Context, percent: Int, isCharging: Boolean): Bitmap {
        val size = 96
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val tf = cachedTypeface ?: runCatching {
            val base = ResourcesCompat.getFont(context, R.font.plus_jakarta)
            Typeface.create(base, Typeface.BOLD)
        }.getOrElse { Typeface.DEFAULT_BOLD }.also { cachedTypeface = it }

        val text = percent.coerceIn(0, 100).toString()
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = tf
            textAlign = Paint.Align.CENTER
            textSize = when (text.length) {
                1 -> 66f
                2 -> 56f
                else -> 40f
            }
            letterSpacing = -0.04f
        }

        val bounds = Rect()
        textPaint.getTextBounds(text, 0, text.length, bounds)

        // Subtle top charging indicator bar inside the 24dp safe glyph zone
        if (isCharging) {
            val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }
            canvas.drawRoundRect(22f, 10f, 74f, 18f, 4f, 4f, barPaint)
        }

        val centerY = if (isCharging) 58f else 48f
        val baseline = centerY - (bounds.top + bounds.bottom) / 2f
        canvas.drawText(text, size / 2f, baseline, textPaint)
        return bmp
    }
}
