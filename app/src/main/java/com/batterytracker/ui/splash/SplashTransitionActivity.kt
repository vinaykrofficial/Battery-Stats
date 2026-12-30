package com.batterytracker.ui.splash

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.res.ResourcesCompat
import com.batterytracker.R
import com.batterytracker.ui.MainActivity
import com.batterytracker.ui.onboarding.OnboardingActivity
import com.batterytracker.utils.MotionUtils
import com.batterytracker.utils.ThemeManager

/**
 * Animated launch transition showing BatteryTracker's animated ECG + battery logo,
 * then morphing smoothly into MainActivity (or OnboardingActivity on first run).
 */
@SuppressLint("CustomSplashScreen")
class SplashTransitionActivity : AppCompatActivity() {

    private var iconAnimator: ValueAnimator? = null
    private var launchedNext = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (MotionUtils.isReducedMotionEnabled(this)) {
            navigateNextImmediate()
            return
        }

        val d = resources.displayMetrics.density
        val dp = { v: Float -> (v * d).toInt() }
        val jakarta = runCatching { ResourcesCompat.getFont(this, R.font.plus_jakarta) }.getOrNull()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#182028"))
        }

        val logoView = AnimatedBrandLogoView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(146f), dp(146f)).apply {
                bottomMargin = dp(20f)
            }
        }

        val title = TextView(this).apply {
            text = getString(R.string.app_name)
            setTextColor(Color.parseColor("#F2F4FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            typeface = jakarta
            setTypeface(typeface, Typeface.BOLD)
            alpha = 0f
            translationY = 10f * d
            gravity = Gravity.CENTER
        }

        val subtitle = TextView(this).apply {
            text = "Cell Telemetry • Health • Charge Curves"
            setTextColor(Color.parseColor("#8CA39A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = jakarta
            alpha = 0f
            translationY = 10f * d
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4f) }
        }

        root.addView(logoView)
        root.addView(title)
        root.addView(subtitle)
        setContentView(root)

        title.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(180L)
            .setDuration(260L)
            .setInterpolator(MotionUtils.EASE_OUT_QUINT)
            .start()

        subtitle.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(250L)
            .setDuration(260L)
            .setInterpolator(MotionUtils.EASE_OUT_QUINT)
            .start()

        iconAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 680L
            interpolator = MotionUtils.EASE_OUT_QUINT
            addUpdateListener { anim ->
                logoView.animProgress = anim.animatedValue as Float
            }
            start()
        }

        root.postDelayed({
            if (isFinishing || launchedNext) return@postDelayed
            launchedNext = true
            logoView.animate()
                .scaleX(1.16f)
                .scaleY(1.16f)
                .alpha(0f)
                .setDuration(220L)
                .setInterpolator(MotionUtils.EASE_OUT_EXPO)
                .start()
            title.animate().alpha(0f).setDuration(180L).start()
            subtitle.animate().alpha(0f).setDuration(180L).withEndAction {
                openDestination()
            }.start()
        }, 720L)
    }

    private fun openDestination() {
        val targetClass = if (ThemeManager.hasCompletedOnboarding(this)) {
            MainActivity::class.java
        } else {
            OnboardingActivity::class.java
        }
        val intent = Intent(this, targetClass).apply {
            putExtra(MainActivity.EXTRA_FROM_SPLASH, true)
        }
        startActivity(intent)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, android.R.anim.fade_in, android.R.anim.fade_out)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }
        finish()
    }

    private fun navigateNextImmediate() {
        if (launchedNext) return
        launchedNext = true
        val targetClass = if (ThemeManager.hasCompletedOnboarding(this)) {
            MainActivity::class.java
        } else {
            OnboardingActivity::class.java
        }
        startActivity(Intent(this, targetClass))
        finish()
    }

    override fun onDestroy() {
        iconAnimator?.cancel()
        iconAnimator = null
        super.onDestroy()
    }
}
