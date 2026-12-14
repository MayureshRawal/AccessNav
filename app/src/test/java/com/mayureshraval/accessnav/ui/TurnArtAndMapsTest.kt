package com.mayureshraval.accessnav.ui

import com.mayureshraval.accessnav.protocol.ClusterIcon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnArtAndMapsTest {

    @Test fun icon38IsNamedTakeLeftRamp() {
        assertEquals("Take Left Ramp", ClusterIcon.TAKE_RAMP.label)
    }

    @Test fun accessCustomShapesMatchSideAndType() {
        assertEquals(TurnArt.Shape.SHARP, TurnArt.of(ClusterIcon.SHARP_LEFT).shape)
        assertTrue(TurnArt.of(ClusterIcon.SHARP_LEFT).mirrored)
        assertEquals(TurnArt.Shape.RAMP, TurnArt.of(ClusterIcon.TAKE_RAMP).shape)
        assertTrue(TurnArt.of(ClusterIcon.TAKE_RAMP).mirrored)
        assertEquals(TurnArt.Shape.RAMP, TurnArt.of(ClusterIcon.OFF_RAMP_RIGHT).shape)
        assertTrue(!TurnArt.of(ClusterIcon.OFF_RAMP_RIGHT).mirrored)
        assertEquals(TurnArt.Shape.BRANCH, TurnArt.of(ClusterIcon.BRANCH_LEFT).shape)
        assertEquals(TurnArt.Shape.END_OF_ROAD, TurnArt.of(ClusterIcon.END_OF_ROAD_RIGHT).shape)
        assertEquals(TurnArt.Shape.KEEP, TurnArt.of(ClusterIcon.KEEP_LEFT).shape)
        assertEquals(TurnArt.Shape.FORK_SHARP, TurnArt.of(ClusterIcon.FORK_SHARP_LEFT).shape)
        assertEquals(TurnArt.Shape.BEAR, TurnArt.of(ClusterIcon.BEAR_RIGHT).shape)
        assertEquals(TurnArt.Shape.CONTINUE_STRAIGHT, TurnArt.of(ClusterIcon.CONTINUE_STRAIGHT).shape)
        assertEquals(TurnArt.Shape.CURVE_SHARP, TurnArt.of(ClusterIcon.CURVE_SHARP_LEFT).shape)
        assertEquals(TurnArt.Shape.CURVE, TurnArt.of(ClusterIcon.CURVE_RIGHT).shape)
        assertTrue(TurnArt.of(ClusterIcon.ENTER_ROUNDABOUT).roundaboutEnterOnly)
    }

    @Test fun decodesGoogleEncodedPolyline() {
        // Canonical Google polyline sample: "_p~iF~ps|U_ulLnnqC_mqNvxq`@"
        val pts = MapsScreen.decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@")
        assertEquals(3, pts.size)
        assertEquals(38.5, pts[0].latitude, 0.001)
        assertEquals(-120.2, pts[0].longitude, 0.001)
        assertEquals(43.252, pts[2].latitude, 0.001)
        assertEquals(-126.453, pts[2].longitude, 0.001)
    }
}
