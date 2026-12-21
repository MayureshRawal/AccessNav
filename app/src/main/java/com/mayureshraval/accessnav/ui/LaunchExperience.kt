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
        val overlay = LaunchLayout(activity, prefs).apply {
            layoutParams = ViewGroup.LayoutParams(-1, -1)
            isClickable = true
            playTextAnimation()
        }
        val button = overlay.button
        val fill = overlay.fill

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

/** The same views and positioning rules are used at launch and in the editor. */
internal class LaunchLayout(context: android.content.Context, private val prefs: Prefs) : FrameLayout(context) {
    private val density = resources.displayMetrics.density
    private fun dp(value: Int) = (value * density + .5f).toInt()
    private var title: TextView? = null
    private var subtitle: TextView? = null
    lateinit var button: FrameLayout
        private set
    lateinit var fill: View
        private set

    private val backdrop = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        setBackgroundColor(prefs.customThemeBackground.takeIf { it != 0 } ?: Color.BLACK)
        prefs.customThemeImage?.let { setImageURI(Uri.parse(it)) }
    }

    init {
        addView(backdrop, LayoutParams(-1, -1))
        refresh()
    }

    fun refresh() {
        removeViews(1, childCount - 1)
        val typography = Ui(context)
        val colors = prefs.customThemeColors.orEmpty().split(",")
            .mapNotNull { it.toLongOrNull(16)?.toInt() }
        val accent = colors.getOrNull(0) ?: 0xFF19D66B.toInt()
        val secondary = prefs.customThemeSecondary.takeIf { it != 0 } ?: colors.getOrNull(1) ?: accent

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
        fun addLaunchText(value: String, size: Float, bold: Boolean, scale: Float): TextView? {
            if (value.isBlank()) return null
            val text = TextView(context).apply {
                this.text = value
                textSize = size * scale
                letterSpacing = if (bold) .08f else .04f
                setTextColor(prefs.launchTextColor)
                gravity = Gravity.CENTER
                styled(this, size * scale, bold)
                setShadowLayer(dp(5).toFloat(), 0f, dp(2).toFloat(), 0xAA000000.toInt())
                alpha = 1f
            }
            addView(text, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.LEFT))
            return text
        }
        title = addLaunchText(prefs.launchTitle, prefs.launchTitleSize, true, prefs.launchTitleScale)
        subtitle = addLaunchText(prefs.launchSubtitle, 14f, false, prefs.launchSubtitleScale)

        button = FrameLayout(context).apply {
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
        fill = View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(accent, secondary, accent),
            ).apply { cornerRadius = dp(40).toFloat() }
        }
        button.addView(fill, FrameLayout.LayoutParams(0, -1, Gravity.START))
        val label = TextView(context).apply {
            text = prefs.launchButtonText
            letterSpacing = .12f
            gravity = Gravity.CENTER
            setTextColor(prefs.launchButtonTextColor)
            textSize = 14f * prefs.launchButtonScale
            styled(this, 14f * prefs.launchButtonScale, true)
            setShadowLayer(dp(3).toFloat(), 0f, dp(1).toFloat(), 0x99000000.toInt())
        }
        button.addView(label, FrameLayout.LayoutParams(-1, -1))
        addView(button, FrameLayout.LayoutParams(-1, dp((prefs.launchButtonHeight * prefs.launchButtonScale).toInt()), Gravity.TOP or Gravity.LEFT))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        button.layoutParams.width = (w * .82f * prefs.launchButtonScale).toInt().coerceIn(0, w)
        button.layoutParams.height = dp((prefs.launchButtonHeight * prefs.launchButtonScale).toInt()).coerceIn(0, h)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        fun position(view: View?, x: Float, y: Float) {
            if (view == null) return
            val l = (width * x - view.measuredWidth / 2f).toInt().coerceIn(0, (width - view.measuredWidth).coerceAtLeast(0))
            val t = (height * y - view.measuredHeight / 2f).toInt().coerceIn(0, (height - view.measuredHeight).coerceAtLeast(0))
            view.layout(l, t, l + view.measuredWidth, t + view.measuredHeight)
        }
        position(title, prefs.launchTitleX, prefs.launchTitleY)
        position(subtitle, prefs.launchSubtitleX, prefs.launchSubtitleY)
        position(button, prefs.launchButtonX, prefs.launchButtonY)
    }

    fun selectedView(element: LaunchCanvasEditor.Element): View? = when (element) {
        LaunchCanvasEditor.Element.TITLE -> title
        LaunchCanvasEditor.Element.SUBTITLE -> subtitle
        LaunchCanvasEditor.Element.BUTTON -> button
    }

    fun playTextAnimation() {
        listOfNotNull(title, subtitle).forEach { text ->
            when (prefs.launchAnimation) {
                "fade" -> {
                    text.alpha = 0f
                    text.animate().alpha(1f).setStartDelay(180L).setDuration(900L).start()
                }
                "pulse" -> text.animate().alpha(.78f).scaleX(1.045f).scaleY(1.045f).setDuration(850L).withEndAction {
                    text.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(850L).start()
                }.start()
                "slide_up", "slide_down" -> {
                    text.translationY = dp(if (prefs.launchAnimation == "slide_up") 32 else -32).toFloat()
                    text.animate().translationY(0f).setDuration(700L).start()
                }
            }
        }
    }
}
