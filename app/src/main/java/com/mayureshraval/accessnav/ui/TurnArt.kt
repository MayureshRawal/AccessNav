package com.mayureshraval.accessnav.ui

import com.mayureshraval.accessnav.R
import com.mayureshraval.accessnav.protocol.ClusterIcon

/**
 * Picture for each turn on the in-app guidance card. Right-hand variants are
 * drawn; left-hand ones are the same picture mirrored.
 */
object TurnArt {

    enum class Shape {
        DRAWABLE,
        ROUNDABOUT,
        SHARP,
        RAMP,
        BRANCH,
        END_OF_ROAD,
        KEEP,
        FORK_SHARP,
        BEAR,
        CONTINUE_STRAIGHT,
        CURVE_SHARP,
        CURVE,
    }

    /** [rotation] in degrees, clockwise; used for the compass arrows. */
    data class Art(
        val res: Int,
        val mirrored: Boolean,
        val rotation: Float = 0f,
        val shape: Shape = Shape.DRAWABLE,
        val roundaboutExitDeg: Float? = null,
        val roundaboutClockwise: Boolean = true,
        val roundaboutEnterOnly: Boolean = false,
    )

    fun of(icon: ClusterIcon?): Art {
        val name = icon?.name ?: return Art(R.drawable.ic_turn_straight, false)
        val left = name.contains("LEFT") || icon.name.contains("LEFT")
        ClusterIcon.compassDegrees(icon)?.let { return Art(R.drawable.ic_turn_straight, false, it.toFloat()) }
        return when {
            icon == ClusterIcon.DESTINATION -> Art(R.drawable.ic_turn_destination, false)
            icon == ClusterIcon.ENTER_ROUNDABOUT -> Art(R.drawable.ic_turn_roundabout, false, shape = Shape.ROUNDABOUT, roundaboutEnterOnly = true)
            icon == ClusterIcon.RAB_CW_45 -> Art(R.drawable.ic_turn_roundabout, false, shape = Shape.ROUNDABOUT, roundaboutExitDeg = 45f, roundaboutClockwise = true)
            icon == ClusterIcon.RAB_CW_90 -> Art(R.drawable.ic_turn_roundabout, false, shape = Shape.ROUNDABOUT, roundaboutExitDeg = 90f, roundaboutClockwise = true)
            icon == ClusterIcon.RAB_CW_135 -> Art(R.drawable.ic_turn_roundabout, false, shape = Shape.ROUNDABOUT, roundaboutExitDeg = 135f, roundaboutClockwise = true)
            icon == ClusterIcon.RAB_CW_180 -> Art(R.drawable.ic_turn_roundabout, false, shape = Shape.ROUNDABOUT, roundaboutExitDeg = 180f, roundaboutClockwise = true)
            icon == ClusterIcon.RAB_CW_225 -> Art(R.drawable.ic_turn_roundabout, false, shape = Shape.ROUNDABOUT, roundaboutExitDeg = 225f, roundaboutClockwise = true)
            icon == ClusterIcon.RAB_CW_270 -> Art(R.drawable.ic_turn_roundabout, false, shape = Shape.ROUNDABOUT, roundaboutExitDeg = 270f, roundaboutClockwise = true)
            icon == ClusterIcon.RAB_CW_315 -> Art(R.drawable.ic_turn_roundabout, false, shape = Shape.ROUNDABOUT, roundaboutExitDeg = 315f, roundaboutClockwise = true)
            icon == ClusterIcon.RAB_CCW_45 -> Art(R.drawable.ic_turn_roundabout, false, shape = Shape.ROUNDABOUT, roundaboutExitDeg = 45f, roundaboutClockwise = false)
            icon == ClusterIcon.RAB_CCW_90 -> Art(R.drawable.ic_turn_roundabout, false, shape = Shape.ROUNDABOUT, roundaboutExitDeg = 90f, roundaboutClockwise = false)
            icon == ClusterIcon.RAB_CCW_135 -> Art(R.drawable.ic_turn_roundabout, false, shape = Shape.ROUNDABOUT, roundaboutExitDeg = 135f, roundaboutClockwise = false)
            icon == ClusterIcon.RAB_CCW_180 -> Art(R.drawable.ic_turn_roundabout, false, shape = Shape.ROUNDABOUT, roundaboutExitDeg = 180f, roundaboutClockwise = false)
            icon == ClusterIcon.RAB_CCW_225 -> Art(R.drawable.ic_turn_roundabout, false, shape = Shape.ROUNDABOUT, roundaboutExitDeg = 225f, roundaboutClockwise = false)
            icon == ClusterIcon.RAB_CCW_270 -> Art(R.drawable.ic_turn_roundabout, false, shape = Shape.ROUNDABOUT, roundaboutExitDeg = 270f, roundaboutClockwise = false)
            icon == ClusterIcon.RAB_CCW_315 -> Art(R.drawable.ic_turn_roundabout, false, shape = Shape.ROUNDABOUT, roundaboutExitDeg = 315f, roundaboutClockwise = false)
            icon == ClusterIcon.U_TURN -> Art(R.drawable.ic_turn_uturn_right, false)
            icon == ClusterIcon.U_TURN_RHT -> Art(R.drawable.ic_turn_uturn_right, true)
            icon == ClusterIcon.SHARP_LEFT || icon == ClusterIcon.SHARP_RIGHT ->
                Art(R.drawable.ic_turn_sharp_right, left, shape = Shape.SHARP)
            icon == ClusterIcon.FORK_SHARP_LEFT || icon == ClusterIcon.FORK_SHARP_RIGHT ->
                Art(R.drawable.ic_turn_sharp_right, left, shape = Shape.FORK_SHARP)
            icon == ClusterIcon.CURVE_SHARP_LEFT || icon == ClusterIcon.CURVE_SHARP_RIGHT ->
                Art(R.drawable.ic_turn_sharp_right, left, shape = Shape.CURVE_SHARP)
            icon == ClusterIcon.CURVE_LEFT || icon == ClusterIcon.CURVE_RIGHT ->
                Art(R.drawable.ic_turn_slight_right, left, shape = Shape.CURVE)
            icon == ClusterIcon.TAKE_RAMP || icon == ClusterIcon.OFF_RAMP_LEFT ->
                Art(R.drawable.ic_turn_slight_right, mirrored = true, shape = Shape.RAMP)
            icon == ClusterIcon.OFF_RAMP_RIGHT ->
                Art(R.drawable.ic_turn_slight_right, mirrored = false, shape = Shape.RAMP)
            icon == ClusterIcon.BRANCH_LEFT || icon == ClusterIcon.BRANCH_RIGHT ->
                Art(R.drawable.ic_turn_keep_right, left, shape = Shape.BRANCH)
            icon == ClusterIcon.KEEP_LEFT || icon == ClusterIcon.KEEP_RIGHT ->
                Art(R.drawable.ic_turn_keep_right, left, shape = Shape.KEEP)
            icon == ClusterIcon.END_OF_ROAD_LEFT || icon == ClusterIcon.END_OF_ROAD_RIGHT ->
                Art(R.drawable.ic_turn_right, left, shape = Shape.END_OF_ROAD)
            icon == ClusterIcon.BEAR_LEFT || icon == ClusterIcon.BEAR_RIGHT ->
                Art(R.drawable.ic_turn_slight_right, left, shape = Shape.BEAR)
            icon == ClusterIcon.CONTINUE_STRAIGHT ->
                Art(R.drawable.ic_turn_straight, false, shape = Shape.CONTINUE_STRAIGHT)
            name.startsWith("SLIGHT_") -> Art(R.drawable.ic_turn_slight_right, left)
            name.startsWith("TURN_") -> Art(R.drawable.ic_turn_right, left)
            else -> Art(R.drawable.ic_turn_straight, false)
        }
    }
}
