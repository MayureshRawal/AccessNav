package com.mayureshraval.accessnav.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import com.mayureshraval.accessnav.util.Prefs

/**
 * A lightweight native launch interstitial using the rider's locally selected
 * image. The 3-second fill and auto-dismiss share one clock; tapping skips it.
 */
object LaunchExperience {
    fun show(activity: Activity, prefs: Prefs) {
        val image = prefs.customThemeImage?.takeIf { it.isNotBlank() } ?: return
        val decor = activity.window.decorView as? ViewGroup ?: return
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density + .5f).toInt()
        val accent = prefs.customThemeColors.orEmpty().split(",")
            .firstOrNull()?.toLongOrNull(16)?.toInt() ?: 0xFF19D66B.toInt()
        val secondary = prefs.customThemeColors.orEmpty().split(",")
            .getOrNull(1)?.toLongOrNull(16)?.toInt() ?: accent
        val overlay = FrameLayout(activity).apply {
            layoutParams = ViewGroup.LayoutParams(-1, -1)
            isClickable = true
            isFocusable = true
            contentDescription = "AccessNav launch screen"
        }
        val backdrop = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageURI(Uri.parse(image))
            contentDescription = "Your selected launch background"
        }
        overlay.addView(backdrop, FrameLayout.LayoutParams(-1, -1))
        val shade = View(activity).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x55000000, 0x99000000.toInt(), 0xEE000000.toInt()),
            )
        }
        overlay.addView(shade, FrameLayout.LayoutParams(-1, -1))
        val column = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(32), dp(28), dp(36))
        }
        val spacer = View(activity)
        column.addView(spacer, android.widget.LinearLayout.LayoutParams(1, 0, 1f))
        val brand = TextView(activity).apply {
            text = "ACCESSNAV"
            textSize = 13f
            letterSpacing = .28f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        }
        column.addView(brand, android.widget.LinearLayout.LayoutParams(-1, -2))
        val tagline = TextView(activity).apply {
            text = "YOUR RIDE. YOUR WAY."
            textSize = 11f
            letterSpacing = .18f
            setTextColor(0xFFD7E2DC.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(28))
        }
        column.addView(tagline, android.widget.LinearLayout.LayoutParams(-1, -2))
        val button = FrameLayout(activity).apply {
            background = GradientDrawable().apply {
                setColor(0x55202020)
                cornerRadius = dp(40).toFloat()
                setStroke(dp(1), 0xBFFFFFFF.toInt())
            }
            clipToOutline = true
            contentDescription = "Let's ride. Tap to enter now, or wait three seconds."
        }
        val fill = View(activity).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(accent, secondary, accent),
            ).apply { cornerRadius = dp(40).toFloat() }
        }
        button.addView(fill, FrameLayout.LayoutParams(0, -1, Gravity.START))
        val label = TextView(activity).apply {
            text = "LET'S RIDE   ›"
            textSize = 14f
            letterSpacing = .12f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        }
        button.addView(label, FrameLayout.LayoutParams(-1, -1))
        column.addView(button, android.widget.LinearLayout.LayoutParams(-1, dp(58)))
        val hint = TextView(activity).apply {
            text = "STARTING YOUR RIDE"
            textSize = 9f
            letterSpacing = .16f
            setTextColor(0xBFFFFFFF.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
        }
        column.addView(hint, android.widget.LinearLayout.LayoutParams(-1, -2))
        column.addView(View(activity), android.widget.LinearLayout.LayoutParams(1, 0, 1f))
        overlay.addView(column, FrameLayout.LayoutParams(-1, -1))
        decor.addView(overlay)

        var finished = false
        val handler = Handler(Looper.getMainLooper())
        lateinit var animator: ValueAnimator
        fun finish() {
            if (finished) return
            finished = true
            handler.removeCallbacksAndMessages(null)
            if (::animator.isInitialized) animator.cancel()
            (overlay.parent as? ViewGroup)?.removeView(overlay)
        }
        button.setOnClickListener { finish() }
        overlay.setOnClickListener { /* Keep the launch affordance explicit. */ }
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 3_000L
            addUpdateListener { value ->
                val width = button.width
                val params = fill.layoutParams as FrameLayout.LayoutParams
                params.width = (width * (value.animatedValue as Float)).toInt()
                fill.layoutParams = params
            }
            start()
        }
        button.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            val params = fill.layoutParams as FrameLayout.LayoutParams
            if (params.width == 0 && animator.isRunning) {
                params.width = ((right - left) * (animator.animatedFraction)).toInt()
                fill.layoutParams = params
            }
        }
        handler.postDelayed({ finish() }, 3_000L)
        overlay.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                handler.removeCallbacksAndMessages(null)
                if (::animator.isInitialized) animator.cancel()
            }
        })
    }
}
