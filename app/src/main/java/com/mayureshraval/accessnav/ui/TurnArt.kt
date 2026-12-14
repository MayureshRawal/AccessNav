package com.mayureshraval.accessnav.ui

import com.mayureshraval.accessnav.R
import com.mayureshraval.accessnav.protocol.ClusterIcon

/**
 * Picture for each turn on the in-app guidance card. Right-hand variants are
 * drawn; left-hand ones are the same picture mirrored.
 */
object TurnArt {

    /** [rotation] in degrees, clockwise; used for the compass arrows. */
    data class Art(
        val res: Int,
        val mirrored: Boolean,
        val rotation: Float = 0f,
        val roundaboutExitDeg: Float? = null,
        val roundaboutClockwise: Boolean = true,
        val roundaboutEnterOnly: Boolean = false,
    )

    fun of(icon: ClusterIcon?): Art {
        val name = icon?.name ?: return Art(R.drawable.ic_turn_straight, false)
        val left = name.contains("LEFT")
        ClusterIcon.compassDegrees(icon)?.let { return Art(R.drawable.ic_turn_straight, false, it.toFloat()) }
        return when {
            icon == ClusterIcon.DESTINATION -> Art(R.drawable.ic_turn_destination, false)
            icon == ClusterIcon.ENTER_ROUNDABOUT -> Art(R.drawable.ic_turn_roundabout, false, roundaboutEnterOnly = true)
            icon == ClusterIcon.RAB_CW_45 -> Art(R.drawable.ic_turn_roundabout, false, roundaboutExitDeg = 45f, roundaboutClockwise = true)
            icon == ClusterIcon.RAB_CW_90 -> Art(R.drawable.ic_turn_roundabout, false, roundaboutExitDeg = 90f, roundaboutClockwise = true)
            icon == ClusterIcon.RAB_CW_135 -> Art(R.drawable.ic_turn_roundabout, false, roundaboutExitDeg = 135f, roundaboutClockwise = true)
            icon == ClusterIcon.RAB_CW_180 -> Art(R.drawable.ic_turn_roundabout, false, roundaboutExitDeg = 180f, roundaboutClockwise = true)
            icon == ClusterIcon.RAB_CW_225 -> Art(R.drawable.ic_turn_roundabout, false, roundaboutExitDeg = 225f, roundaboutClockwise = true)
            icon == ClusterIcon.RAB_CW_270 -> Art(R.drawable.ic_turn_roundabout, false, roundaboutExitDeg = 270f, roundaboutClockwise = true)
            icon == ClusterIcon.RAB_CW_315 -> Art(R.drawable.ic_turn_roundabout, false, roundaboutExitDeg = 315f, roundaboutClockwise = true)
            icon == ClusterIcon.RAB_CCW_45 -> Art(R.drawable.ic_turn_roundabout, false, roundaboutExitDeg = 45f, roundaboutClockwise = false)
            icon == ClusterIcon.RAB_CCW_90 -> Art(R.drawable.ic_turn_roundabout, false, roundaboutExitDeg = 90f, roundaboutClockwise = false)
            icon == ClusterIcon.RAB_CCW_135 -> Art(R.drawable.ic_turn_roundabout, false, roundaboutExitDeg = 135f, roundaboutClockwise = false)
            icon == ClusterIcon.RAB_CCW_180 -> Art(R.drawable.ic_turn_roundabout, false, roundaboutExitDeg = 180f, roundaboutClockwise = false)
            icon == ClusterIcon.RAB_CCW_225 -> Art(R.drawable.ic_turn_roundabout, false, roundaboutExitDeg = 225f, roundaboutClockwise = false)
            icon == ClusterIcon.RAB_CCW_270 -> Art(R.drawable.ic_turn_roundabout, false, roundaboutExitDeg = 270f, roundaboutClockwise = false)
            icon == ClusterIcon.RAB_CCW_315 -> Art(R.drawable.ic_turn_roundabout, false, roundaboutExitDeg = 315f, roundaboutClockwise = false)
            icon == ClusterIcon.U_TURN -> Art(R.drawable.ic_turn_uturn_right, false)
            icon == ClusterIcon.U_TURN_RHT -> Art(R.drawable.ic_turn_uturn_right, true)
            name.startsWith("SHARP_") || name.startsWith("FORK_SHARP_") ||
                name.startsWith("CURVE_SHARP_") -> Art(R.drawable.ic_turn_sharp_right, left)
            name.startsWith("SLIGHT_") || name.startsWith("BEAR_") || name.startsWith("CURVE_") ||
                name.startsWith("OFF_RAMP_") || icon == ClusterIcon.TAKE_RAMP -> Art(R.drawable.ic_turn_slight_right, left)
            name.startsWith("KEEP_") || name.startsWith("BRANCH_") -> Art(R.drawable.ic_turn_keep_right, left)
            name.startsWith("TURN_") || name.startsWith("END_OF_ROAD_") -> Art(R.drawable.ic_turn_right, left)
            else -> Art(R.drawable.ic_turn_straight, false)
        }
    }
}
