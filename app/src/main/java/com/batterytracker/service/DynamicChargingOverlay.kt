package com.batterytracker.service

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.batterytracker.R
import com.batterytracker.ui.MainActivity
import com.batterytracker.utils.LivePowerTelemetry
import com.batterytracker.utils.MotionUtils
import java.util.Locale

/**
 * Optional animated Dynamic Island style charging capsule shown near the top display cutout
 * when SYSTEM_ALERT_WINDOW permission is granted and Overlay Capsule mode is enabled in Settings.
 */
object DynamicChargingOverlay {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeView: View? = null
    private var dismissRunnable: Runnable? = null

    fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun show(context: Context, telemetry: LivePowerTelemetry, protocolLabel: String) {
        val appCtx = context.applicationContext
        if (!canDrawOverlays(appCtx)) return

        mainHandler.post {
            dismissImmediate(appCtx)

            val wm = appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val density = appCtx.resources.displayMetrics.density
            fun dp(v: Float): Int = (v * density).toInt()

            val jakarta = runCatching {
                ResourcesCompat.getFont(appCtx, R.font.plus_jakarta)
            }.getOrNull()

            val screenW = appCtx.resources.displayMetrics.widthPixels
            val maxPillW = (screenW * 0.88f).toInt()
            val shortProto = protocolLabel.substringBefore(" (").trim().ifBlank { protocolLabel }

            val pillBg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 26f * density
                setColor(Color.parseColor("#0A0D12"))
                setStroke(dp(1.2f), Color.parseColor("#00E676"))
            }

            val root = LinearLayout(appCtx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pillBg
                setPadding(dp(14f), dp(8f), dp(12f), dp(8f))
                elevation = 16f * density
                alpha = 0f
                scaleX = 0.72f
                scaleY = 0.72f
                translationY = -14f * density
            }

            val bolt = ImageView(appCtx).apply {
                setImageResource(R.drawable.ic_bolt)
                setColorFilter(Color.parseColor("#00E676"))
                layoutParams = LinearLayout.LayoutParams(dp(16f), dp(16f)).apply {
                    marginEnd = dp(8f)
                }
            }

            val textCol = LinearLayout(appCtx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, WindowManager.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(12f)
                }
            }

            val title = TextView(appCtx).apply {
                text = "Charging • $shortProto"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = jakarta
                setTypeface(typeface, Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }

            val wattStr = if (telemetry.powerWatts > 0.1f) {
                String.format(Locale.getDefault(), "%.1f W • %d mA", telemetry.powerWatts, telemetry.currentMa)
            } else {
                "${telemetry.voltageMv} mV • Active"
            }
            val sub = TextView(appCtx).apply {
                text = wattStr
                setTextColor(Color.parseColor("#A5B0C4"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                typeface = jakarta
                fontFeatureSettings = "tnum"
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }

            textCol.addView(title)
            textCol.addView(sub)

            val pctBadge = TextView(appCtx).apply {
                text = "${telemetry.batteryPercent}%"
                setTextColor(Color.parseColor("#00E676"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = jakarta
                setTypeface(typeface, Typeface.BOLD)
                fontFeatureSettings = "tnum"
                maxLines = 1
                setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
                background = GradientDrawable().apply {
                    cornerRadius = 14f * density
                    setColor(Color.parseColor("#1E00E676"))
                }
            }

            root.addView(bolt)
            root.addView(textCol)
            root.addView(pctBadge)

            root.setOnClickListener {
                dismissImmediate(appCtx)
                val open = Intent(appCtx, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                runCatching { appCtx.startActivity(open) }
            }

            val params = WindowManager.LayoutParams(
                maxPillW,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = dp(10f)
            }

            val added = runCatching {
                wm.addView(root, params)
                true
            }.getOrDefault(false)
            if (!added) return@post

            activeView = root
            root.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .setDuration(260L)
                .setInterpolator(MotionUtils.EASE_OUT_EXPO)
                .start()

            val hideRun = Runnable {
                val viewToHide = activeView ?: return@Runnable
                viewToHide.animate()
                    .alpha(0f)
                    .scaleX(0.75f)
                    .scaleY(0.75f)
                    .translationY(-14f * density)
                    .setDuration(220L)
                    .setInterpolator(MotionUtils.EASE_OUT_QUINT)
                    .withEndAction { dismissImmediate(appCtx) }
                    .start()
            }
            dismissRunnable = hideRun
            mainHandler.postDelayed(hideRun, 4_500L)
        }
    }

    fun dismiss(context: Context) {
        mainHandler.post { dismissImmediate(context.applicationContext) }
    }

    private fun dismissImmediate(appCtx: Context) {
        dismissRunnable?.let { mainHandler.removeCallbacks(it) }
        dismissRunnable = null
        val v = activeView ?: return
        activeView = null
        val wm = appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        runCatching { wm.removeViewImmediate(v) }
    }
}
