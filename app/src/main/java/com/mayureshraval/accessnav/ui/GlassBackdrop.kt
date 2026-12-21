package com.mayureshraval.accessnav.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable

/** Large, soft accent glows shared by the glass surfaces on all tabs. */
internal class GlassBackdrop : Drawable() {
    private val paint = Paint()
    private var upper: Shader? = null
    private var lower: Shader? = null

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        val radius = maxOf(w, h, 1f) * 0.64f
        fun glow(x: Float, y: Float, color: Int) = RadialGradient(bounds.left + x * w, bounds.top + y * h,
            radius, color, color and 0x00FFFFFF, Shader.TileMode.CLAMP)
        upper = glow(0.15f, 0.15f, Palette.BG_GLOW_1)
        lower = glow(0.90f, 0.78f, Palette.BG_GLOW_2)
    }

    override fun draw(canvas: Canvas) {
        paint.shader = null
        paint.color = Palette.BG
        canvas.drawRect(bounds, paint)
        paint.alpha = 255
        paint.shader = upper
        canvas.drawRect(bounds, paint)
        paint.shader = lower
        canvas.drawRect(bounds, paint)
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Android")
    override fun getOpacity() = PixelFormat.OPAQUE
}
