package com.batterytracker.utils

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator

object MotionUtils {

    // Emil Kowalski / Motion-inspired smooth ease-out quint curve
    val EASE_OUT_EXPO = PathInterpolator(0.16f, 1f, 0.3f, 1f)
    val EASE_OUT_QUINT = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    val SPRING_BACK = OvershootInterpolator(1.35f)

    fun staggerEnter(vararg views: View, startDelayMs: Long = 30L, stepMs: Long = 45L) {
        val density = views.firstOrNull()?.resources?.displayMetrics?.density ?: 2.5f
        val offsetPx = 14f * density
        views.forEachIndexed { index, v ->
            if (v.visibility != View.VISIBLE) return@forEachIndexed
            v.animate().cancel()
            v.alpha = 0f
            v.translationY = offsetPx
            v.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(startDelayMs + index * stepMs)
                .setDuration(320L)
                .setInterpolator(EASE_OUT_EXPO)
                .start()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun applyTactilePress(view: View, pressedScale: Float = 0.965f) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(pressedScale)
                        .scaleY(pressedScale)
                        .setDuration(90L)
                        .setInterpolator(EASE_OUT_QUINT)
                        .start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(190L)
                        .setInterpolator(SPRING_BACK)
                        .start()
                }
            }
            false
        }
    }
}
