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
        val typography = Ui(activity)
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

        fun position(value: String): Int = when (value) {
            "middle" -> Gravity.CENTER_VERTICAL
            "bottom" -> Gravity.BOTTOM
            else -> Gravity.TOP
        }
        fun styled(text: TextView, size: Float, bold: Boolean) {
            val weight = if (bold) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL
            when (prefs.launchFont) {
                "system" -> text.typeface = android.graphics.Typeface.create("sans-serif", weight)
                "rounded" -> text.typeface = android.graphics.Typeface.create("sans-serif-rounded", weight)
                "serif" -> text.typeface = android.graphics.Typeface.create("serif", weight)
                "mono" -> text.typeface = android.graphics.Typeface.create("monospace", weight)
                "condensed" -> text.typeface = android.graphics.Typeface.create("sans-serif-condensed", weight)
                else -> typography.applyTypography(text, size, weight)
            }
        }
        fun addLaunchText(value: String, size: Float, bold: Boolean, gravity: Int, top: Int, bottom: Int): TextView? {
            if (value.isBlank()) return null
            val text = TextView(activity).apply {
                this.text = value
                textSize = size
                letterSpacing = if (bold) .08f else .12f
                setTextColor(Color.WHITE)
                this.gravity = Gravity.CENTER
                styled(this, size, bold)
                setShadowLayer(dp(5).toFloat(), 0f, dp(2).toFloat(), 0xAA000000.toInt())
                alpha = if (prefs.launchAnimation == "fade") 0f else 1f
            }
            val vertical = gravity or Gravity.CENTER_HORIZONTAL
            val params = FrameLayout.LayoutParams(-1, dp((size * 2.1f).toInt().coerceAtLeast(36)), vertical).apply {
                leftMargin = dp(20); rightMargin = dp(20)
                if (gravity == Gravity.TOP) topMargin = dp(top)
                if (gravity == Gravity.BOTTOM) bottomMargin = dp(bottom)
            }
            overlay.addView(text, params)
            when (prefs.launchAnimation) {
                "fade" -> text.animate().alpha(1f).setStartDelay(180L).setDuration(900L).start()
                "pulse" -> text.animate().alpha(.78f).scaleX(1.045f).scaleY(1.045f).setDuration(850L).withEndAction {
                    if (text.parent != null) text.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(850L).start()
                }.start()
                "slide_up" -> { text.translationY = dp(32).toFloat(); text.animate().translationY(0f).alpha(1f).setDuration(700L).start() }
                "slide_down" -> { text.translationY = -dp(32).toFloat(); text.animate().translationY(0f).alpha(1f).setDuration(700L).start() }
            }
            return text
        }
        addLaunchText(prefs.launchTitle, prefs.launchTitleSize, true, position(prefs.launchTitlePosition), 30, 112)
        addLaunchText(prefs.launchSubtitle, 14f, false, position(prefs.launchSubtitlePosition), 92, 72)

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
            text = prefs.launchButtonText
            textSize = 14f
            letterSpacing = .12f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typography.applyTypography(this, 14f, android.graphics.Typeface.BOLD)
            setShadowLayer(dp(3).toFloat(), 0f, dp(1).toFloat(), 0x99000000.toInt())
        }
        button.addView(label, FrameLayout.LayoutParams(-1, -1))
        overlay.addView(button, FrameLayout.LayoutParams(-1, dp(60), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            leftMargin = dp(26)
            rightMargin = dp(26)
            bottomMargin = dp(56)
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
