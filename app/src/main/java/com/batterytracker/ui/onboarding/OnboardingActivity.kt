package com.batterytracker.ui.onboarding

import android.animation.ValueAnimator
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.batterytracker.R
import com.batterytracker.databinding.ActivityOnboardingBinding
import com.batterytracker.databinding.ItemOnboardingPageBinding
import com.batterytracker.ui.MainActivity
import com.batterytracker.utils.MotionUtils
import com.batterytracker.utils.ThemeManager
import kotlin.math.abs

class OnboardingActivity : AppCompatActivity() {

    private data class OnboardingPage(
        val kicker: String,
        val title: String,
        val description: String,
        val pageIndex: Int
    )

    private lateinit var binding: ActivityOnboardingBinding
    private val dotViews = mutableListOf<View>()

    private val pages = listOf(
        OnboardingPage(
            kicker = "AUTOMATIC CHARGE HISTORY",
            title = "Every Charge, Remembered",
            description = "BatteryTracker logs each charging session with start and end time, battery level changes, duration, and charging source — so you can understand your daily charging habits.",
            pageIndex = 0
        ),
        OnboardingPage(
            kicker = "LIVE CHARGING INTELLIGENCE",
            title = "See Power in Real Time",
            description = "Watch live current, voltage, power, and battery temperature. Identify supported fast-charging standards such as USB-PD/PPS, Quick Charge, and compatible OEM protocols.",
            pageIndex = 1
        ),
        OnboardingPage(
            kicker = "BATTERY HEALTH & CARE",
            title = "Know Your Battery Better",
            description = "Explore battery health, capacity and cycle insights, the Care Index, and time spent at 100% to make more informed charging decisions.",
            pageIndex = 2
        ),
        OnboardingPage(
            kicker = "DRAIN & APP ANALYTICS",
            title = "Understand Where Power Goes",
            description = "Explore discharge and deep-sleep trends, screen-on and screen-off drain, app usage, network activity, and estimated 100% endurance.",
            pageIndex = 1
        ),
        OnboardingPage(
            kicker = "CALENDAR & CHARGE CURVES",
            title = "Your Battery, Over Time",
            description = "Review daily sessions in the monthly calendar and 24-hour timeline. Compare current and voltage curves to see how charging behaves from 0% to 100%.",
            pageIndex = 2
        ),
        OnboardingPage(
            kicker = "ALERTS, AOD & PRIVATE BACKUPS",
            title = "Stay Informed. Stay in Control.",
            description = "Use charge-target and temperature alerts, live status and charging displays, AMOLED themes and widgets. Export CSV or back up privately to your phone, Google Drive, or OneDrive.",
            pageIndex = 3
        )
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyActivityTheme(this)
        super.onCreate(savedInstanceState)
        binding = ActivityOnboardingBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupPager()
        setupDots()
        updatePageIndicators(0)

        MotionUtils.applyTactilePress(binding.btnNextIntro)
        MotionUtils.applyTactilePress(binding.btnSkipIntro)

        binding.btnSkipIntro.setOnClickListener { finishOnboarding() }
        binding.btnNextIntro.setOnClickListener {
            val current = binding.vpOnboarding.currentItem
            if (current < pages.lastIndex) {
                binding.vpOnboarding.setCurrentItem(current + 1, true)
            } else {
                finishOnboarding()
            }
        }
    }

    private fun setupPager() {
        binding.vpOnboarding.adapter = object : RecyclerView.Adapter<PageHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageHolder {
                val itemBinding = ItemOnboardingPageBinding.inflate(
                    LayoutInflater.from(parent.context),
                    parent,
                    false
                )
                return PageHolder(itemBinding)
            }

            override fun onBindViewHolder(holder: PageHolder, position: Int) {
                val page = pages[position]
                holder.binding.tvOnboardingKicker.text = page.kicker
                holder.binding.tvOnboardingTitle.text = page.title
                holder.binding.tvOnboardingDesc.text = page.description
                holder.binding.illustrationView.pageIndex = page.pageIndex
            }

            override fun getItemCount(): Int = pages.size
        }

        binding.vpOnboarding.setPageTransformer { page, position ->
            val absPos = abs(position).coerceIn(0f, 1f)
            page.alpha = (1f - absPos * 0.42f).coerceIn(0f, 1f)
            val scale = 0.94f + (1f - absPos) * 0.06f
            page.scaleX = scale
            page.scaleY = scale
            // Layered parallax depth between illustration and typography
            val width = page.width.toFloat()
            page.findViewById<View>(R.id.illustration_view)?.translationX = -position * width * 0.14f
            page.findViewById<View>(R.id.tv_onboarding_title)?.translationX = position * width * 0.08f
            page.findViewById<View>(R.id.tv_onboarding_desc)?.translationX = position * width * 0.12f
        }

        binding.vpOnboarding.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                updatePageIndicators(position)
            }
        })
    }

    private fun setupDots() {
        val density = resources.displayMetrics.density
        binding.llDots.removeAllViews()
        dotViews.clear()
        pages.indices.forEach { _ ->
            val dot = View(this).apply {
                setBackgroundResource(R.drawable.bg_dot)
                layoutParams = ViewGroup.MarginLayoutParams(
                    (8 * density).toInt(),
                    (8 * density).toInt()
                ).apply {
                    marginStart = (4 * density).toInt()
                    marginEnd = (4 * density).toInt()
                }
            }
            dotViews += dot
            binding.llDots.addView(dot)
        }
    }

    private fun updatePageIndicators(selected: Int) {
        val density = resources.displayMetrics.density
        val reduced = MotionUtils.isReducedMotionEnabled(this)
        dotViews.forEachIndexed { idx, dot ->
            val active = idx == selected
            val targetW = if (active) (24 * density).toInt() else (8 * density).toInt()
            val targetAlpha = if (active) 1f else 0.35f
            (dot.getTag(R.id.tag_dot_animator) as? ValueAnimator)?.cancel()
            val startW = dot.layoutParams.width
            if (reduced || startW == targetW) {
                val lp = dot.layoutParams
                lp.width = targetW
                dot.layoutParams = lp
                dot.alpha = targetAlpha
            } else {
                dot.animate().alpha(targetAlpha).setDuration(200L)
                    .setInterpolator(MotionUtils.EASE_OUT_QUINT).start()
                val anim = ValueAnimator.ofInt(startW, targetW).apply {
                    duration = 220L
                    interpolator = MotionUtils.EASE_OUT_QUINT
                    addUpdateListener { a ->
                        val lp = dot.layoutParams
                        lp.width = a.animatedValue as Int
                        dot.layoutParams = lp
                    }
                    start()
                }
                dot.setTag(R.id.tag_dot_animator, anim)
            }
        }
        val isLast = selected == pages.lastIndex
        binding.btnNextIntro.text = if (isLast) "Get Started" else "Next"
        binding.btnSkipIntro.visibility = if (isLast) View.INVISIBLE else View.VISIBLE
    }

    private fun finishOnboarding() {
        ThemeManager.setOnboardingCompleted(this, true)
        if (!intent.getBooleanExtra(EXTRA_REPLAY, false)) {
            startActivity(Intent(this, MainActivity::class.java))
        }
        finish()
    }

    private class PageHolder(val binding: ItemOnboardingPageBinding) :
        RecyclerView.ViewHolder(binding.root)

    companion object {
        const val EXTRA_REPLAY = "extra_replay"
    }
}
