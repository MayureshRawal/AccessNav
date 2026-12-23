package com.mayureshraval.accessnav.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteStrokeTest {
    @Test fun repeatedTracksThinWhileIsolatedTracksKeepTheirWidth() {
        val once = floatArrayOf(10f, 60f, 230f, 60f)
        val many = once + once + once + once
        assertEquals(4f, routeStrokeWidth(once, emptySet(), 240f, 120f, 1f), 0.01f)
        assertTrue(routeStrokeWidth(many, setOf(2, 4, 6), 240f, 120f, 1f) < 2f)
    }

    @Test fun disconnectedRidesAndOffscreenTracksDoNotCrowdTheCanvas() {
        val points = floatArrayOf(10f, 24f, 120f, 24f, 120f, 200f, 10f, 200f, 120f, 200f)
        assertEquals(4f, routeStrokeWidth(points, setOf(2), 160f, 80f, 1f), 0.01f)
    }
}
