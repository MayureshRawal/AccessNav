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

        fun styled(text: TextView, size: Float, bold: Boolean) {
            val weight = if (bold) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL
            val imported = prefs.launchCustomFontPath?.takeIf { prefs.launchFont == "custom" && java.io.File(it).exists() }
            text.typeface = when {
                imported != null -> runCatching { android.graphics.Typeface.createFromFile(imported) }.getOrNull()
                prefs.launchFont == "system" -> android.graphics.Typeface.create("sans-serif", weight)
                prefs.launchFont == "rounded" -> android.graphics.Typeface.create("sans-serif-rounded", weight)
                prefs.launchFont == "serif" -> android.graphics.Typeface.create("serif", weight)
                prefs.launchFont == "mono" -> android.graphics.Typeface.create("monospace", weight)
                prefs.launchFont == "condensed" -> android.graphics.Typeface.create("sans-serif-condensed", weight)
                else -> null
            } ?: run { typography.applyTypography(text, size, weight); text.typeface }
        }
        fun addLaunchText(value: String, size: Float, bold: Boolean, x: Float, y: Float, scale: Float): TextView? {
            if (value.isBlank()) return null
            val text = TextView(activity).apply {
                this.text = value
                textSize = size * scale
                letterSpacing = if (bold) .08f else .04f
                setTextColor(prefs.launchTextColor)
                gravity = Gravity.CENTER
                styled(this, size * scale, bold)
                setShadowLayer(dp(5).toFloat(), 0f, dp(2).toFloat(), 0xAA000000.toInt())
                alpha = if (prefs.launchAnimation == "fade") 0f else 1f
            }
            overlay.addView(text, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.LEFT))
            overlay.post {
                text.x = (overlay.width * x - text.width / 2f).coerceIn(0f, (overlay.width-text.width).coerceAtLeast(0).toFloat())
                text.y = (overlay.height * y - text.height / 2f).coerceIn(0f, (overlay.height-text.height).coerceAtLeast(0).toFloat())
            }
            when (prefs.launchAnimation) {
                "fade" -> text.animate().alpha(1f).setStartDelay(180L).setDuration(900L).start()
                "pulse" -> text.animate().alpha(.78f).scaleX(1.045f).scaleY(1.045f).setDuration(850L).withEndAction {
                    if (text.parent != null) text.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(850L).start()
                }.start()
                "slide_up" -> { text.translationY += dp(32).toFloat(); text.animate().translationY(text.translationY-dp(32)).alpha(1f).setDuration(700L).start() }
                "slide_down" -> { text.translationY -= dp(32).toFloat(); text.animate().translationY(text.translationY+dp(32)).alpha(1f).setDuration(700L).start() }
            }
            return text
        }
        addLaunchText(prefs.launchTitle, prefs.launchTitleSize, true, prefs.launchTitleX, prefs.launchTitleY, prefs.launchTitleScale)
        addLaunchText(prefs.launchSubtitle, 14f, false, prefs.launchSubtitleX, prefs.launchSubtitleY, prefs.launchSubtitleScale)

        val button = FrameLayout(activity).apply {
            background = GradientDrawable().apply {
                setColor(prefs.launchButtonColor)
                cornerRadius = dp(prefs.launchButtonRadius.toInt()).toFloat()
                if (prefs.launchButtonOutline) setStroke(dp(1), 0xEFFFFFFF.toInt())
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
            setTextColor(prefs.launchButtonTextColor)
            textSize = 14f * prefs.launchButtonScale
            styled(this, 14f * prefs.launchButtonScale, true)
            setShadowLayer(dp(3).toFloat(), 0f, dp(1).toFloat(), 0x99000000.toInt())
        }
        button.addView(label, FrameLayout.LayoutParams(-1, -1))
        overlay.addView(button, FrameLayout.LayoutParams(-1, dp((prefs.launchButtonHeight * prefs.launchButtonScale).toInt()), Gravity.TOP or Gravity.LEFT))
        overlay.post {
            val targetWidth = (overlay.width * .82f * prefs.launchButtonScale).toInt().coerceAtMost(overlay.width)
            val params = button.layoutParams as FrameLayout.LayoutParams
            params.width = targetWidth
            button.layoutParams = params
            button.x = (overlay.width * prefs.launchButtonX - targetWidth / 2f).coerceIn(0f, (overlay.width-targetWidth).coerceAtLeast(0).toFloat())
            button.y = (overlay.height * prefs.launchButtonY - button.height / 2f).coerceIn(0f, (overlay.height-button.height).coerceAtLeast(0).toFloat())
        }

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
