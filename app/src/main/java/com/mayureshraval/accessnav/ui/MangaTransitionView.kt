package com.mayureshraval.accessnav.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.cos
import kotlin.math.sin

/**
 * Lightweight original manga-style transition, drawn at runtime.
 * No bitmap assets or third-party animation dependency; scales to the device
 * and automatically releases itself when the short transition completes.
 */
class MangaTransitionView(context: Context) : View(context) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xEE100806.toInt(); style = Paint.Style.FILL }
    private val ember = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF6A22.toInt(); style = Paint.Style.FILL }
    private val gold = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFC247.toInt(); style = Paint.Style.FILL }
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFF4E8.toInt(); style = Paint.Style.STROKE; strokeWidth = 2.2f }
    private var progress = 0f
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 520L
        interpolator = DecelerateInterpolator()
        addUpdateListener { progress = it.animatedValue as Float; invalidate() }
        addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                (parent as? android.view.ViewGroup)?.removeView(this@MangaTransitionView)
            }
        })
    }

    fun start() { animator.start() }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val p = progress
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val centerX = w * 0.5f
        val centerY = h * 0.5f
        val radius = (w + h) * 0.62f * (1f - p * 0.92f)
        val save = canvas.save()
        canvas.rotate(-13f * (1f - p), centerX, centerY)
        canvas.drawOval(RectF(centerX - radius, centerY - radius * 0.46f, centerX + radius, centerY + radius * 0.46f), ink)
        canvas.restoreToCount(save)

        val rays = 18
        for (i in 0 until rays) {
            val angle = (i * 360f / rays + p * 36f) * Math.PI.toFloat() / 180f
            val inner = (w * 0.12f) + p * w * 0.24f
            val outer = (w * 0.78f) * (1f - p * 0.82f)
            val x1 = centerX + cos(angle) * inner
            val y1 = centerY + sin(angle) * inner
            val x2 = centerX + cos(angle) * outer
            val y2 = centerY + sin(angle) * outer
            val path = Path().apply {
                moveTo(x1, y1)
                lineTo(x2, y2)
                lineTo(x2 - sin(angle) * 5f, y2 + cos(angle) * 5f)
                lineTo(x1, y1)
                close()
            }
            canvas.drawPath(path, if (i % 3 == 0) gold else ember)
        }

        // Jagged flame tongues contract toward the centre like a manga impact panel.
        for (i in 0 until 9) {
            val x = w * (i + 0.5f) / 9f
            val height = h * (0.22f + (i % 4) * 0.055f) * (1f - p)
            val path = Path().apply {
                moveTo(x - 18f, h)
                lineTo(x - 5f, h - height * 0.55f)
                lineTo(x + 2f, h - height)
                lineTo(x + 10f, h - height * 0.35f)
                lineTo(x + 24f, h)
                close()
            }
            canvas.drawPath(path, if (i % 2 == 0) ember else gold)
        }
        canvas.drawLine(0f, centerY - h * 0.18f * (1f - p), w, centerY + h * 0.1f * (1f - p), white)
        alpha = (255f * (1f - p)).toInt().coerceIn(0, 255)
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }
}
