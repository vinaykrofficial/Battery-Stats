package com.batterytracker.utils

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.TextView
import com.batterytracker.R

/**
 * Shared motion curves, reduced-motion checks, tactile press springs, and Ola-style live numeric
 * interpolation tuned to a <300ms interactive budget.
 */
object MotionUtils {

    val EASE_OUT_EXPO = PathInterpolator(0.16f, 1f, 0.3f, 1f)
    val EASE_OUT_QUINT = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    val SPRING_BACK = OvershootInterpolator(1.3f)

    private const val DURATION_ENTER_MS = 240L
    private const val DURATION_PRESS_MS = 85L
    private const val DURATION_RELEASE_MS = 180L
    private const val DURATION_NUMBER_MS = 240L

    fun isReducedMotionEnabled(context: Context): Boolean {
        val scale = runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
        }.getOrDefault(1f)
        return scale == 0f
    }

    /**
     * Staggers compositor-only entrance transforms (translationY + subtle scale 0.96 -> 1 + alpha).
     */
    fun staggerEnter(vararg views: View, startDelayMs: Long = 20L, stepMs: Long = 32L) {
        val first = views.firstOrNull() ?: return
        if (isReducedMotionEnabled(first.context)) {
            views.forEach { v ->
                if (v.visibility == View.VISIBLE) {
                    v.animate().cancel()
                    v.alpha = 1f
                    v.translationY = 0f
                    v.scaleX = 1f
                    v.scaleY = 1f
                }
            }
            return
        }

        val density = first.resources.displayMetrics.density
        val offsetPx = 12f * density
        views.forEachIndexed { index, v ->
            if (v.visibility != View.VISIBLE) return@forEachIndexed
            v.animate().cancel()
            v.alpha = 0f
            v.translationY = offsetPx
            v.scaleX = 0.965f
            v.scaleY = 0.965f
            v.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setStartDelay(startDelayMs + index * stepMs)
                .setDuration(DURATION_ENTER_MS)
                .setInterpolator(EASE_OUT_QUINT)
                .start()
        }
    }

    /**
     * Tactile spring press feedback using GPU-accelerated scaleX/scaleY transforms.
     */
    @SuppressLint("ClickableViewAccessibility")
    fun applyTactilePress(view: View, pressedScale: Float = 0.965f) {
        view.setOnTouchListener { v, event ->
            if (isReducedMotionEnabled(v.context)) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(pressedScale)
                        .scaleY(pressedScale)
                        .setDuration(DURATION_PRESS_MS)
                        .setInterpolator(EASE_OUT_QUINT)
                        .start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(DURATION_RELEASE_MS)
                        .setInterpolator(SPRING_BACK)
                        .start()
                }
            }
            false
        }
    }

    /**
     * Ola-inspired continuous integer interpolation so live metrics roll smoothly instead of snapping.
     */
    fun animateIntText(
        view: TextView,
        fromValue: Int,
        toValue: Int,
        durationMs: Long = DURATION_NUMBER_MS,
        formatter: (Int) -> String = { it.toString() }
    ) {
        (view.getTag(R.id.tag_value_animator) as? ValueAnimator)?.cancel()
        if (fromValue == toValue || isReducedMotionEnabled(view.context)) {
            view.text = formatter(toValue)
            return
        }
        val anim = ValueAnimator.ofInt(fromValue, toValue).apply {
            duration = durationMs.coerceAtMost(280L)
            interpolator = EASE_OUT_EXPO
            addUpdateListener { a ->
                view.text = formatter(a.animatedValue as Int)
            }
            start()
        }
        view.setTag(R.id.tag_value_animator, anim)
    }

    /**
     * Ola-inspired continuous float interpolation for Voltage (V), Power (W), and Temp (°C).
     */
    fun animateFloatText(
        view: TextView,
        fromValue: Float,
        toValue: Float,
        durationMs: Long = DURATION_NUMBER_MS,
        formatter: (Float) -> String
    ) {
        (view.getTag(R.id.tag_value_animator) as? ValueAnimator)?.cancel()
        if (kotlin.math.abs(fromValue - toValue) < 0.005f || isReducedMotionEnabled(view.context)) {
            view.text = formatter(toValue)
            return
        }
        val anim = ValueAnimator.ofFloat(fromValue, toValue).apply {
            duration = durationMs.coerceAtMost(280L)
            interpolator = EASE_OUT_EXPO
            addUpdateListener { a ->
                view.text = formatter(a.animatedValue as Float)
            }
            start()
        }
        view.setTag(R.id.tag_value_animator, anim)
    }
}
