package com.mayureshraval.accessnav.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import com.mayureshraval.accessnav.util.Prefs

/** Full-image launch screen with a bottom anchored, three-second accent fill button. */
object LaunchExperience {
    fun show(activity: Activity, prefs: Prefs) {
        val artwork = wallpaper(activity, prefs) ?: return
        val decor = activity.window.decorView as? ViewGroup ?: return
        val overlay = LaunchLayout(activity, prefs, artwork).apply {
            layoutParams = ViewGroup.LayoutParams(-1, -1)
            isClickable = true
            playTextAnimation()
        }
        val button = overlay.button
        val fill = overlay.fill

        val restoreBars = useLightIcons(decor)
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
                restoreBars()
            }
        })
    }

    @Suppress("DEPRECATION")
    private fun useLightIcons(decor: View): () -> Unit {
        if (Build.VERSION.SDK_INT >= 30) {
            val controller = decor.windowInsetsController ?: return {}
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            val saved = controller.systemBarsAppearance and mask
            controller.setSystemBarsAppearance(0, mask)
            return { controller.setSystemBarsAppearance(saved, mask) }
        }
        val saved = decor.systemUiVisibility
        val mask = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        decor.systemUiVisibility = saved and mask.inv()
        return { decor.systemUiVisibility = saved }
    }

    internal fun wallpaper(context: android.content.Context, prefs: Prefs): android.graphics.drawable.Drawable? =
        VisualTheme.launchArt(prefs)?.let { context.getDrawable(it.wallpaper) }
            ?: prefs.customThemeImage?.takeIf { it.isNotBlank() }?.let { loadSafeDrawable(context, it) }

    /** Eagerly opens and decodes an image URI so stale restored content:// URIs never throw in ImageView.onMeasure(). */
    internal fun loadSafeDrawable(context: android.content.Context, uriStr: String): android.graphics.drawable.Drawable? {
        return runCatching {
            val uri = Uri.parse(uriStr)
            if (uri.scheme == "file" && !java.io.File(uri.path ?: return null).isFile) return null
            context.contentResolver.openInputStream(uri)?.use { stream ->
                android.graphics.drawable.Drawable.createFromStream(stream, uriStr)
            }
        }.getOrNull()
    }
}

/**
 * Multi-layer launch layout used identically at launch and inside the Canvas Design Studio.
 * Supports unlimited text layers, buttons, and added image overlays with per-item styling.
 */
internal class LaunchLayout(
    context: android.content.Context,
    private val prefs: Prefs,
    artwork: android.graphics.drawable.Drawable? = LaunchExperience.wallpaper(context, prefs),
) : FrameLayout(context) {
    private val typography = Ui(context)
    private val theme = VisualTheme.launchArt(prefs)
    private val density = resources.displayMetrics.density
    private fun dp(value: Int) = (value * density + .5f).toInt()
    private val itemViews = ArrayList<Pair<CanvasItem, View>>()
    var items: MutableList<CanvasItem> = LaunchCanvasModel.load(prefs)
        private set

    lateinit var button: FrameLayout
        private set
    lateinit var fill: View
        private set

    private val backdrop = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        setBackgroundColor(prefs.customThemeBackground.takeIf { it != 0 } ?: Color.BLACK)
        setImageDrawable(artwork)
        if (theme != null) {
            foreground = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xBB050713.toInt(), 0x00050713, 0xD0050713.toInt()))
        }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    init {
        addView(backdrop, LayoutParams(-1, -1))
        refresh()
    }

    fun refresh(overrideItems: List<CanvasItem>? = null) {
        if (overrideItems != null) items = overrideItems.toMutableList()
        else items = LaunchCanvasModel.load(prefs)

        removeViews(1, childCount - 1)
        itemViews.clear()
        val colors = prefs.customThemeColors.orEmpty().split(",")
            .mapNotNull { it.toLongOrNull(16)?.toInt() }
        val accent = theme?.accent?.get(0) ?: colors.getOrNull(0) ?: 0xFF19D66B.toInt()
        val secondary = theme?.accent?.get(2) ?: prefs.customThemeSecondary.takeIf { it != 0 } ?: colors.getOrNull(1) ?: accent

        var primaryButton: FrameLayout? = null
        var primaryFill: View? = null

        for (item in items) {
            val view: View = when (item.kind) {
                CanvasItemKind.TEXT -> TextView(context).apply {
                    text = item.text.ifBlank { "Text" }
                    textSize = (24f * item.scale).coerceIn(8f, 96f)
                    letterSpacing = if (item.bold) .06f else .03f
                    setTextColor(item.color)
                    gravity = Gravity.CENTER
                    typeface = LaunchCanvasModel.resolveTypeface(prefs, item, typography::selectedTypeface)
                    if (item.shadow && item.shadowRadius > 0f) {
                        setShadowLayer(dp(item.shadowRadius.toInt()).toFloat(), 0f, dp(2).toFloat(), 0xCC000000.toInt())
                    } else {
                        setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                    }
                    alpha = 1f
                }
                CanvasItemKind.IMAGE -> ImageView(context).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    item.imageUri?.takeIf { it.isNotBlank() }?.let { uriStr ->
                        LaunchExperience.loadSafeDrawable(context, uriStr)?.let { setImageDrawable(it) }
                    }
                    if (item.shadow && item.shadowRadius > 0f) {
                        elevation = dp(item.shadowRadius.toInt().coerceAtMost(12)).toFloat()
                    }
                }
                CanvasItemKind.BUTTON -> {
                    val btn = FrameLayout(context).apply {
                        background = GradientDrawable().apply {
                            setColor(item.bgColor)
                            cornerRadius = dp(prefs.launchButtonRadius.toInt()).toFloat()
                            if (item.outline) setStroke(dp(1), 0xEFFFFFFF.toInt())
                        }
                        clipToOutline = true
                        contentDescription = item.text.ifBlank { "Button" }
                        isClickable = true
                        isFocusable = true
                    }
                    val fillView = View(context).apply {
                        background = GradientDrawable(
                            GradientDrawable.Orientation.LEFT_RIGHT,
                            if (theme == null) intArrayOf(accent, secondary, accent)
                            else intArrayOf(Accents.blend(accent, Color.BLACK, .53f),
                                Accents.blend(secondary, Color.BLACK, .53f), Accents.blend(accent, Color.BLACK, .53f)),
                        ).apply { cornerRadius = dp(40).toFloat() }
                    }
                    btn.addView(fillView, FrameLayout.LayoutParams(0, -1, Gravity.START))
                    val label = TextView(context).apply {
                        text = item.text.ifBlank { "Ride" }
                        letterSpacing = .10f
                        gravity = Gravity.CENTER
                        setTextColor(item.color)
                        textSize = (14f * item.scale).coerceIn(9f, 44f)
                        typeface = LaunchCanvasModel.resolveTypeface(prefs, item, typography::selectedTypeface)
                        if (item.shadow && item.shadowRadius > 0f) {
                            setShadowLayer(dp(item.shadowRadius.toInt()).toFloat(), 0f, dp(1).toFloat(), 0x99000000.toInt())
                        }
                    }
                    btn.addView(label, FrameLayout.LayoutParams(-1, -1))
                    if (primaryButton == null) {
                        primaryButton = btn
                        primaryFill = fillView
                    }
                    btn
                }
            }
            val lp = when (item.kind) {
                CanvasItemKind.IMAGE -> {
                    val sz = dp((110 * item.scale).toInt().coerceIn(32, 420))
                    FrameLayout.LayoutParams(sz, sz, Gravity.TOP or Gravity.LEFT)
                }
                CanvasItemKind.BUTTON -> FrameLayout.LayoutParams(
                    dp((260 * item.scale).toInt().coerceIn(90, 600)),
                    dp((prefs.launchButtonHeight * item.scale).toInt().coerceIn(34, 140)),
                    Gravity.TOP or Gravity.LEFT,
                )
                CanvasItemKind.TEXT -> FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.LEFT,
                )
            }
            addView(view, lp)
            itemViews += item to view
        }

        // Fallback so LaunchExperience always has a clickable button reference.
        if (primaryButton == null) {
            primaryFill = View(context)
            primaryButton = FrameLayout(context).apply { visibility = View.GONE }
            addView(primaryButton, FrameLayout.LayoutParams(0, 0))
        }
        button = primaryButton!!
        fill = primaryFill!!
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        for ((item, v) in itemViews) {
            if (item.kind == CanvasItemKind.BUTTON) {
                v.layoutParams.width = (w * .80f * item.scale).toInt().coerceIn(dp(80), w)
                v.layoutParams.height = dp((prefs.launchButtonHeight * item.scale).toInt()).coerceIn(dp(34), h)
            } else if (item.kind == CanvasItemKind.IMAGE) {
                val sz = (w * .32f * item.scale).toInt().coerceIn(dp(32), w)
                v.layoutParams.width = sz
                v.layoutParams.height = sz
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        for ((item, view) in itemViews) {
            val l = (width * item.x - view.measuredWidth / 2f).toInt().coerceIn(0, (width - view.measuredWidth).coerceAtLeast(0))
            val t = (height * item.y - view.measuredHeight / 2f).toInt().coerceIn(0, (height - view.measuredHeight).coerceAtLeast(0))
            view.layout(l, t, l + view.measuredWidth, t + view.measuredHeight)
        }
    }

    fun viewAt(index: Int): View? = itemViews.getOrNull(index)?.second

    fun hitTest(localX: Float, localY: Float): Int {
        for (i in itemViews.lastIndex downTo 0) {
            val v = itemViews[i].second
            if (localX in v.left.toFloat()..v.right.toFloat() && localY in v.top.toFloat()..v.bottom.toFloat()) {
                return i
            }
        }
        return -1
    }

    fun playTextAnimation() {
        for ((item, view) in itemViews) {
            if (item.kind != CanvasItemKind.TEXT) continue
            when (prefs.launchAnimation) {
                "fade" -> {
                    view.alpha = 0f
                    view.animate().alpha(1f).setStartDelay(180L).setDuration(900L).start()
                }
                "pulse" -> view.animate().alpha(.78f).scaleX(1.045f).scaleY(1.045f).setDuration(850L).withEndAction {
                    view.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(850L).start()
                }.start()
                "slide_up", "slide_down" -> {
                    view.translationY = dp(if (prefs.launchAnimation == "slide_up") 32 else -32).toFloat()
                    view.animate().translationY(0f).setDuration(700L).start()
                }
            }
        }
    }
}
