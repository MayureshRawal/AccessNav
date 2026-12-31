package com.mayureshraval.accessnav.ui

/** Geometry only: transient editor dimensions never enter saved element styles. */
internal object StudioDockGeometry {
    fun height(start: Int, downY: Float, currentY: Float, min: Int, max: Int): Int =
        (start + (downY - currentY).toInt()).coerceIn(min, max)

    fun revealShift(targetTop: Int, targetHeight: Int, previewTop: Int, previewBottom: Int): Int {
        if (previewBottom <= previewTop || targetHeight <= 0) return 0
        val available = previewBottom - previewTop
        if (targetHeight > available) return previewTop - targetTop
        val targetBottom = targetTop + targetHeight
        return when {
            targetTop < previewTop -> previewTop - targetTop
            targetBottom > previewBottom -> previewBottom - targetBottom
            else -> 0
        }
    }
}
