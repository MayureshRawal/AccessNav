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

        val restoreBars = useLightIcons(decor)
        decor.addView(overlay)
        var finished = false
        val handler = Handler(Looper.getMainLooper())
        fun finish() {
            if (finished) return
            finished = true
            handler.removeCallbacksAndMessages(null)
            overlay.stopFillAnimations()
            (overlay.parent as? ViewGroup)?.removeView(overlay)
        }
        overlay.setButtonActions { finish() }
        overlay.playButtonFills()
        handler.postDelayed({ finish() }, 3_000L)
        overlay.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                handler.removeCallbacksAndMessages(null)
                overlay.stopFillAnimations()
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
    private val drawableCache = android.util.LruCache<String, android.graphics.drawable.Drawable.ConstantState>(4)
    private fun layerDrawable(uri: String): android.graphics.drawable.Drawable? {
        drawableCache.get(uri)?.let { return it.newDrawable(resources).mutate() }
        return LaunchExperience.loadSafeDrawable(context, uri)?.also { drawable ->
            drawable.constantState?.let { drawableCache.put(uri, it) }
        }
    }

    private fun textTexture(view: TextView, item: CanvasItem) {
        val texture = item.textTextureUri?.let { layerDrawable(it) } as? android.graphics.drawable.BitmapDrawable ?: return
        val bitmap = texture.bitmap ?: return
        val shader = android.graphics.BitmapShader(bitmap, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP)
        view.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
            val w = (right - left).coerceAtLeast(1).toFloat()
            val h = (bottom - top).coerceAtLeast(1).toFloat()
            val scale = maxOf(w / bitmap.width, h / bitmap.height)
            val matrix = android.graphics.Matrix().apply {
                setScale(scale, scale)
                postTranslate((w - bitmap.width * scale) / 2f, (h - bitmap.height * scale) / 2f)
            }
            shader.setLocalMatrix(matrix)
            view.paint.shader = shader
            view.invalidate()
        }
    }
    var items: MutableList<CanvasItem> = LaunchCanvasModel.load(prefs)
        private set

    private data class ButtonLayer(val item: CanvasItem, val button: FrameLayout, val fill: View)
    private val buttonLayers = ArrayList<ButtonLayer>()
    private val fillAnimators = ArrayList<ValueAnimator>()
    private fun gradientOrientation(direction: String) = when (direction) {
        "left" -> GradientDrawable.Orientation.RIGHT_LEFT
        "down" -> GradientDrawable.Orientation.TOP_BOTTOM
        "up" -> GradientDrawable.Orientation.BOTTOM_TOP
        else -> GradientDrawable.Orientation.LEFT_RIGHT
    }
    private fun surfaceColor(color: Int, opacity: Float): Int =
        if (opacity < 0f) color else (color and 0x00FFFFFF) or ((opacity.coerceIn(0f, 1f) * 255f).toInt() shl 24)

    private fun surface(item: CanvasItem, fallbackRadius: Int): android.graphics.drawable.Drawable {
        val radius = dp(item.radiusDp.takeIf { it >= 0f }?.toInt() ?: fallbackRadius).toFloat()
        val face = GradientDrawable().apply {
            val start = surfaceColor(item.bgColor, item.surfaceOpacity)
            val end = surfaceColor(item.gradientColor, item.surfaceOpacity)
            if (item.gradient) {
                orientation = gradientOrientation(item.gradientDirection)
                colors = intArrayOf(start, end)
            } else setColor(start)
            cornerRadius = radius
        }
        val texture = item.surfaceTextureUri?.let { layerDrawable(it) } as? android.graphics.drawable.BitmapDrawable
        val bitmap = texture?.bitmap ?: return face
        val textureFace = object : android.graphics.drawable.Drawable() {
            private val bitmapShader = android.graphics.BitmapShader(bitmap, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP)
            private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG).apply {
                this.shader = bitmapShader
                alpha = if (item.surfaceOpacity < 0f) 255 else (item.surfaceOpacity * 255f).toInt().coerceIn(0, 255)
            }
            override fun draw(canvas: android.graphics.Canvas) {
                val rect = android.graphics.RectF(bounds)
                if (rect.width() <= 0f || rect.height() <= 0f) return
                val scale = maxOf(rect.width() / bitmap.width, rect.height() / bitmap.height)
                val matrix = android.graphics.Matrix().apply {
                    setScale(scale, scale)
                    postTranslate(rect.left + (rect.width() - bitmap.width * scale) / 2f,
                        rect.top + (rect.height() - bitmap.height * scale) / 2f)
                }
                bitmapShader.setLocalMatrix(matrix)
                canvas.drawRoundRect(rect, radius, radius, paint)
            }
            override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
            override fun setColorFilter(filter: android.graphics.ColorFilter?) { paint.colorFilter = filter; invalidateSelf() }
            override fun getOutline(outline: android.graphics.Outline) { outline.setRoundRect(bounds, radius) }
            @Deprecated("Legacy Drawable API") override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
        }
        return textureFace
    }

    private fun hasCustomSurface(item: CanvasItem): Boolean =
        item.gradient || item.radiusDp >= 0f || item.borderRadiusDp >= 0f ||
            item.surfaceOpacity >= 0f || item.surfaceTextureUri != null || item.surfaceShadowDepth > 0f

    private fun applySurface(view: View, item: CanvasItem, fallbackRadius: Int) {
        view.background = surface(item, fallbackRadius)
        view.clipToOutline = false
        if (item.outline && item.borderWidth > 0f) {
            view.foreground = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = dp(item.borderRadiusDp.takeIf { it >= 0f }?.toInt()
                    ?: item.radiusDp.takeIf { it >= 0f }?.toInt() ?: fallbackRadius).toFloat()
                setStroke(dp(item.borderWidth.toInt()).coerceAtLeast(1), item.borderColor)
            }
        }
        if (item.surfaceShadowDepth > 0f) view.elevation = dp(item.surfaceShadowDepth.toInt()).toFloat()
    }

    private fun applyTextShadow(view: TextView, item: CanvasItem) {
        if (item.shadow && item.textEffect != "none" && item.shadowRadius > 0f) {
            val glow = item.textEffect == "glow"
            view.setShadowLayer(dp(item.shadowRadius.toInt()).toFloat(),
                if (glow) 0f else item.shadowX * density,
                if (glow) 0f else item.shadowY * density,
                item.shadowColor)
        } else view.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
    }

    private fun pad(view: View, item: CanvasItem) {
        val h = dp((item.paddingHorizontalDp.takeIf { it >= 0f } ?: item.paddingDp).toInt())
        val v = dp((item.paddingVerticalDp.takeIf { it >= 0f } ?: item.paddingDp).toInt())
        view.setPadding(h, v, h, v)
    }

    private fun textGravity(item: CanvasItem): Int =
        Gravity.CENTER_VERTICAL or when (item.textAlign) {
            "left" -> Gravity.START
            "right" -> Gravity.END
            else -> Gravity.CENTER_HORIZONTAL
        }

    fun setButtonActions(action: () -> Unit) {
        buttonLayers.forEach { layer -> layer.button.setOnClickListener { action() } }
    }

    fun stopFillAnimations() {
        fillAnimators.forEach { it.cancel() }
        fillAnimators.clear()
    }

    /** Draw a bounded, one-shot progress animation; it never postpones launch dismissal. */
    fun playButtonFills(index: Int? = null) {
        stopFillAnimations()
        buttonLayers.forEach { it.fill.alpha = 0f; it.fill.clipBounds = null }
        for (layer in buttonLayers) {
            if (index != null && items.getOrNull(index)?.id != layer.item.id) continue
            val item = layer.item
            if (item.fillMode == "none" || !item.visible) continue
            val v = layer.fill
            val animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = item.fillDurationMs.toLong()
                interpolator = android.view.animation.LinearInterpolator()
                addUpdateListener { a ->
                    val p = a.animatedValue as Float
                    val w = v.width
                    val h = v.height
                    v.alpha = if (item.fillMode == "fade") p else 1f
                    v.clipBounds = if (item.fillMode == "fade") null else when (item.fillDirection) {
                        "left" -> android.graphics.Rect(w - (w * p).toInt(), 0, w, h)
                        "up" -> android.graphics.Rect(0, h - (h * p).toInt(), w, h)
                        "down" -> android.graphics.Rect(0, 0, w, (h * p).toInt())
                        else -> android.graphics.Rect(0, 0, (w * p).toInt(), h)
                    }
                }
            }
            fillAnimators += animator
            animator.start()
        }
    }

    override fun onDetachedFromWindow() {
        stopFillAnimations()
        super.onDetachedFromWindow()
    }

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

        stopFillAnimations()
        removeViews(1, childCount - 1)
        buttonLayers.clear()
        itemViews.clear()
        val colors = prefs.customThemeColors.orEmpty().split(",")
            .mapNotNull { it.toLongOrNull(16)?.toInt() }
        val accent = theme?.accent?.get(0) ?: colors.getOrNull(0) ?: 0xFF19D66B.toInt()
        val secondary = theme?.accent?.get(2) ?: prefs.customThemeSecondary.takeIf { it != 0 } ?: colors.getOrNull(1) ?: accent

        for (item in items) {
            val view: View = when (item.kind) {
                CanvasItemKind.TEXT -> TextView(context).apply {
                    text = item.text.ifBlank { "Text" }.let { if (item.uppercase) it.uppercase(java.util.Locale.ROOT) else it }
                    textSize = (item.textSp.takeIf { it > 0f } ?: (24f * item.scale)).coerceIn(8f, 100f)
                    letterSpacing = item.letterSpacing.takeIf { it >= 0f } ?: if (item.bold) .06f else .03f
                    setTextColor(item.color)
                    gravity = textGravity(item)
                    if (item.underline) paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
                    typeface = LaunchCanvasModel.resolveTypeface(prefs, item, typography::selectedTypeface)
                    applyTextShadow(this, item)
                    if (hasCustomSurface(item)) applySurface(this, item, 0)
                    textTexture(this, item)
                }
                CanvasItemKind.IMAGE -> object : ImageView(context) {
                    override fun onDraw(canvas: android.graphics.Canvas) {
                        val radius = dp(item.radiusDp.coerceAtLeast(0f).toInt()).toFloat()
                        if (radius <= 0f) { super.onDraw(canvas); return }
                        val path = android.graphics.Path().apply {
                            addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, android.graphics.Path.Direction.CW)
                        }
                        val save = canvas.save()
                        canvas.clipPath(path)
                        super.onDraw(canvas)
                        canvas.restoreToCount(save)
                    }
                }.apply {
                    scaleType = when (item.imageFit) {
                        "crop" -> ImageView.ScaleType.CENTER_CROP
                        "stretch" -> ImageView.ScaleType.FIT_XY
                        else -> ImageView.ScaleType.FIT_CENTER
                    }
                    if (hasCustomSurface(item)) applySurface(this, item, 0)
                    item.imageUri?.takeIf { it.isNotBlank() }?.let { uriStr ->
                        layerDrawable(uriStr)?.let { setImageDrawable(it) }
                    }
                    if (item.surfaceShadowDepth <= 0f && item.shadow && item.shadowRadius > 0f) {
                        elevation = dp(item.shadowRadius.toInt().coerceAtMost(12)).toFloat()
                    }
                }
                CanvasItemKind.BUTTON -> {
                    val btn = FrameLayout(context).apply {
                        if (!hasCustomSurface(item) && item.borderWidth == 1f &&
                            item.borderColor == 0xEFFFFFFF.toInt()) {
                            background = typography.themedSurface(item.bgColor, prefs.launchButtonRadius.toInt(),
                                PanelRole.BUTTON, if (item.outline) item.borderColor else null)
                        } else applySurface(this, item, prefs.launchButtonRadius.toInt())
                        clipToOutline = !hasCustomSurface(item)
                        contentDescription = item.text.ifBlank { "Button" }
                        isClickable = true
                        isFocusable = true
                    }
                    val fillView = View(context).apply {
                        val c1 = item.fillColor ?: if (theme == null) accent else Accents.blend(accent, Color.BLACK, .53f)
                        val c2 = item.fillColorEnd ?: if (theme == null) secondary else Accents.blend(secondary, Color.BLACK, .53f)
                        background = GradientDrawable(gradientOrientation(item.fillDirection), intArrayOf(c1, c2, c1)).apply {
                            cornerRadius = dp(item.radiusDp.takeIf { it >= 0f }?.toInt() ?: prefs.launchButtonRadius.toInt()).toFloat()
                        }
                        alpha = 0f
                    }
                    btn.addView(fillView, FrameLayout.LayoutParams(-1, -1))
                    val label = TextView(context).apply {
                        text = item.text.ifBlank { "Ride" }.let { if (item.uppercase) it.uppercase(java.util.Locale.ROOT) else it }
                        letterSpacing = item.letterSpacing.takeIf { it >= 0f } ?: .10f
                        gravity = textGravity(item)
                    if (item.underline) paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
                        setTextColor(item.color)
                        textSize = (item.textSp.takeIf { it > 0f } ?: (14f * item.scale)).coerceIn(9f, 100f)
                        typeface = LaunchCanvasModel.resolveTypeface(prefs, item, typography::selectedTypeface)
                        applyTextShadow(this, item)
                    }
                    textTexture(label, item)
                    pad(label, item)
                    btn.addView(label, FrameLayout.LayoutParams(-1, -1))
                    buttonLayers += ButtonLayer(item, btn, fillView)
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
            view.alpha = item.opacity
            view.rotation = item.rotation
            if (item.kind != CanvasItemKind.BUTTON) pad(view, item)
            view.visibility = if (item.visible) View.VISIBLE else View.INVISIBLE
            addView(view, lp)
            itemViews += item to view
        }

    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        for ((item, v) in itemViews) {
            if (item.kind == CanvasItemKind.BUTTON) {
                v.layoutParams.width = (w * .80f * item.scale).toInt().coerceIn(dp(80).coerceAtMost(w), w)
                v.layoutParams.height = dp((prefs.launchButtonHeight * item.scale).toInt()).coerceIn(dp(34).coerceAtMost(h), h)
            } else if (item.kind == CanvasItemKind.IMAGE) {
                val sz = (w * .32f * item.scale).toInt().coerceIn(dp(32).coerceAtMost(w), w)
                v.layoutParams.width = sz
                v.layoutParams.height = sz.coerceAtMost(h)
            }
            if (item.widthDp > 0f) v.layoutParams.width = dp(item.widthDp.toInt()).coerceIn(1, w.coerceAtLeast(1))
            if (item.heightDp > 0f) v.layoutParams.height = dp(item.heightDp.toInt()).coerceIn(1, h.coerceAtLeast(1))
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
            if (v.visibility != View.VISIBLE) continue
            val coords = floatArrayOf(localX - v.left, localY - v.top)
            val inverse = android.graphics.Matrix()
            if (!v.matrix.invert(inverse)) continue
            inverse.mapPoints(coords)
            if (coords[0] in 0f..v.width.toFloat() && coords[1] in 0f..v.height.toFloat()) {
                return i
            }
        }
        return -1
    }

    fun playTextAnimation() {
        for ((item, view) in itemViews) {
            if (item.kind != CanvasItemKind.TEXT || !item.visible) continue
            when (prefs.launchAnimation) {
                "fade" -> {
                    view.alpha = 0f
                    view.animate().alpha(item.opacity).setStartDelay(180L).setDuration(900L).start()
                }
                "pulse" -> view.animate().alpha(item.opacity * .78f).scaleX(1.045f).scaleY(1.045f).setDuration(850L).withEndAction {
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
