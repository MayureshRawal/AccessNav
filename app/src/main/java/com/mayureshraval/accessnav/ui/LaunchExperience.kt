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

/** Full-image launch screen with a bottom anchored, three-second accent fill button. */
object LaunchExperience {
    fun show(activity: Activity, prefs: Prefs) {
        val image = prefs.customThemeImage?.takeIf { it.isNotBlank() } ?: return
        val decor = activity.window.decorView as? ViewGroup ?: return
        val density = activity.resources.displayMetrics.density
        fun dp(value: Int) = (value * density + .5f).toInt()
        val colors = prefs.customThemeColors.orEmpty().split(",")
            .mapNotNull { it.toLongOrNull(16)?.toInt() }
        val accent = colors.getOrNull(0) ?: 0xFF19D66B.toInt()
        val secondary = prefs.customThemeSecondary.takeIf { it != 0 } ?: colors.getOrNull(1) ?: accent

        val overlay = FrameLayout(activity).apply {
            layoutParams = ViewGroup.LayoutParams(-1, -1)
            isClickable = true
            isFocusable = true
            contentDescription = "AccessNav launch screen"
        }
        val backdrop = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(prefs.customThemeBackground.takeIf { it != 0 } ?: Color.BLACK)
            setImageURI(Uri.parse(image))
            contentDescription = "Your selected launch background"
        }
        overlay.addView(backdrop, FrameLayout.LayoutParams(-1, -1))

        val brand = TextView(activity).apply {
            text = "ACCESSNAV"
            textSize = 13f
            letterSpacing = .28f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            setShadowLayer(dp(5).toFloat(), 0f, dp(2).toFloat(), 0x99000000.toInt())
        }
        overlay.addView(brand, FrameLayout.LayoutParams(-1, dp(48), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(28)
        })

        val button = FrameLayout(activity).apply {
            background = GradientDrawable().apply {
                setColor(0xCC171D1A.toInt())
                cornerRadius = dp(40).toFloat()
                setStroke(dp(1), 0xEFFFFFFF.toInt())
            }
            clipToOutline = true
            contentDescription = "Let's ride. Tap to enter now, or wait three seconds."
            isClickable = true
            isFocusable = true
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
            setShadowLayer(dp(3).toFloat(), 0f, dp(1).toFloat(), 0x99000000.toInt())
        }
        button.addView(label, FrameLayout.LayoutParams(-1, -1))
        overlay.addView(button, FrameLayout.LayoutParams(-1, dp(60), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            leftMargin = dp(26)
            rightMargin = dp(26)
            bottomMargin = dp(34)
        })

        decor.addView(overlay)
        var finished = false
        val handler = Handler(Looper.getMainLooper())
        var animator: ValueAnimator? = null
        fun finish() {
            if (finished) return
            finished = true
            handler.removeCallbacksAndMessages(null)
            animator?.cancel()
            (overlay.parent as? ViewGroup)?.removeView(overlay)
        }
        button.setOnClickListener { finish() }
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 3_000L
            addUpdateListener { value ->
                val params = fill.layoutParams as FrameLayout.LayoutParams
                params.width = (button.width * (value.animatedValue as Float)).toInt()
                fill.layoutParams = params
            }
            start()
        }
        button.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            val params = fill.layoutParams as FrameLayout.LayoutParams
            if (params.width == 0 && animator?.isRunning == true) {
                params.width = ((right - left) * (animator?.animatedFraction ?: 0f)).toInt()
                fill.layoutParams = params
            }
        }
        handler.postDelayed({ finish() }, 3_000L)
        overlay.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                handler.removeCallbacksAndMessages(null)
                animator?.cancel()
            }
        })
    }
}
