package com.mayureshraval.accessnav.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import android.widget.LinearLayout
import com.mayureshraval.accessnav.roadsense.RoadCondition
import com.mayureshraval.accessnav.roadsense.RoadConditionDetector
import com.mayureshraval.accessnav.roadsense.RoadSenseLive

internal fun roadConditionColor(condition: RoadCondition, strength: Double = 0.0): Int = when (condition) {
    RoadCondition.SMOOTH -> 0xFF37BF81.toInt()
    RoadCondition.JERK, RoadCondition.ROUGH -> {
        val scale = ((strength - 3.0) / 9.0).coerceIn(0.0, 1.0).toFloat()
        Accents.blend(0xFFF5CA42.toInt(), 0xFFFF842E.toInt(), scale)
    }
    RoadCondition.POTHOLE, RoadCondition.SPEED_BUMP -> 0xFFF05058.toInt()
    RoadCondition.BRAKING -> 0xFF559CFF.toInt()
}

internal fun roadMapLegend(ui: Ui): LinearLayout = ui.vstack(4,
    ui.hstack(8, ui.dotLabel("Smooth", roadConditionColor(RoadCondition.SMOOTH)),
        ui.dotLabel("Jerk / rough", roadConditionColor(RoadCondition.JERK)),
        ui.dotLabel("Hard impact", roadConditionColor(RoadCondition.JERK, 12.0)), weighted = true),
    ui.hstack(8, ui.dotLabel("Pothole / speed breaker", roadConditionColor(RoadCondition.POTHOLE)),
        ui.dotLabel("Braking", roadConditionColor(RoadCondition.BRAKING)), weighted = true),
)

internal class RoadSenseFeed(private val ui: Ui) {
    private val current = ui.text("", 14f, Palette.TEXT, Ui.Weight.BOLD)
    private val summary = ui.text("", 13f, Palette.TEXT_SOFT)
    private val detail = ui.text("", 12f, Palette.MUTED)
    private val timeline = RoadSenseTimeline(ui.ctx)
    private val tags = listOf(
        RoadCondition.SMOOTH, RoadCondition.JERK, RoadCondition.POTHOLE,
        RoadCondition.SPEED_BUMP, RoadCondition.BRAKING,
    ).associateWith { condition ->
        val dot = View(ui.ctx).apply { background = ui.rounded(roadConditionColor(condition), 4) }
        val label = ui.text("", 12f, Palette.TEXT_SOFT, Ui.Weight.MEDIUM)
        val row = LinearLayout(ui.ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(dot, LinearLayout.LayoutParams(ui.dp(7), ui.dp(7)).apply { marginEnd = ui.dp(6) })
            addView(label)
        }
        row to label
    }

    val view = ui.card(
        ui.text("RoadSense", 17f, Palette.TEXT, Ui.Weight.BOLD),
        current,
        timeline,
        summary,
        ui.hstack(8, *tags.values.take(2).map { it.first }.toTypedArray(), weighted = true),
        ui.hstack(8, *tags.values.drop(2).take(2).map { it.first }.toTypedArray(), weighted = true),
        tags.getValue(RoadCondition.BRAKING).first,
        detail,
        gapDp = 7,
    ).apply {
        timeline.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(60))
    }

    fun render(state: RoadSenseLive.State, routeEnabled: Boolean) {
        val now = SystemClock.elapsedRealtime()
        val latestPoint = state.points.lastOrNull()
        val latest = if (state.status == RoadSenseLive.Status.MONITORING &&
            latestPoint != null && now - latestPoint.elapsedMs <= 4_000
        ) latestPoint.reading else null
        val label = if (latest?.condition == RoadCondition.ROUGH) "Uneven surface" else latest?.condition?.label
        current.text = label ?: state.status.label
        current.setTextColor(Palette.TEXT)
        timeline.points = state.points
        timeline.contentDescription = label?.let { "RoadSense timeline, latest observation $it" } ?: "RoadSense timeline"
        timeline.invalidate()
        summary.text = "Last 40 seconds · Newest on the right"
        val names = mapOf(
            RoadCondition.SMOOTH to "Smooth sections",
            RoadCondition.JERK to "Jerks",
            RoadCondition.POTHOLE to "Possible potholes",
            RoadCondition.SPEED_BUMP to "Possible bumps",
            RoadCondition.BRAKING to "Braking events",
        )
        for ((condition, pair) in tags) pair.second.text = "${state.counts[condition] ?: 0} ${names[condition]}"
        detail.text = if (!routeEnabled) "Enable route recording in ride settings to track road conditions."
            else "Keep the phone fixed to the handlebar. Pothole and speed bump counts are estimates."
    }
}

private class RoadSenseTimeline(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    var points: List<RoadSenseLive.Point> = emptyList()

    override fun onDraw(canvas: Canvas) {
        val radius = 8f * resources.displayMetrics.density
        paint.color = Palette.INSET
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, paint)
        paint.color = Palette.DIVIDER
        for (i in 1..3) {
            val y = height * i / 4f
            canvas.drawLine(radius, y, width - radius, y, paint)
        }
        val now = SystemClock.elapsedRealtime()
        val span = (width - 2 * radius).coerceAtLeast(0f)
        val base = height - radius
        for ((at, reading) in points) {
            val age = now - at
            if (age !in 0L..40_000L) continue
            val x = radius + (1f - age / 40_000f) * span
            val h = when (reading.condition) {
                RoadCondition.SMOOTH -> 0.18
                RoadCondition.BRAKING -> (reading.intensity / 6.0).coerceIn(0.25, 0.8)
                else -> (reading.intensity / 13.0).coerceIn(0.26, 1.0)
            }.toFloat()
            val top = base - (height - 2 * radius) * h
            val half = 1.8f * resources.displayMetrics.density
            paint.color = roadConditionColor(reading.condition, reading.intensity)
            canvas.drawRoundRect(x - half, top, x + half, base, half, half, paint)
        }
    }
}
