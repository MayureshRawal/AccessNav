package com.mayureshraval.accessnav.trips

import com.mayureshraval.accessnav.roadsense.Jerk
import com.mayureshraval.accessnav.roadsense.RoadCondition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RideReplayTest {

    @Test
    fun findProblemSpotsAndExportSectionCsv() {
        val t0 = 1_700_000_000_000L
        val pts = listOf(
            RoutePoint(19.2400, 72.9750, t0, 30),
            RoutePoint(19.2410, 72.9760, t0 + 10_000L, 28),
            RoutePoint(19.2420, 72.9770, t0 + 20_000L, 18),
        )
        val events = listOf(
            ReplayEvent(t0, 19.2400, 72.9750, 30, 8f, ReplayEventKind.GPS_FIX, "GPS fix"),
            ReplayEvent(t0 + 5_000L, 19.2405, 72.9755, 29, 32f, ReplayEventKind.LOW_ACCURACY, "Poor GPS accuracy (±32 m)"),
            ReplayEvent(t0 + 8_000L, 19.2408, 72.9758, 28, 10f, ReplayEventKind.PROMPT, "In 200 m, turn left"),
            ReplayEvent(t0 + 12_000L, 19.2411, 72.9761, 25, 10f, ReplayEventKind.REROUTE, "Rerouted via service road"),
        )
        val jerks = listOf(
            Jerk(t0 + 18_000L, 19.2418, 72.9768, 9.4, 20.0, RoadCondition.POTHOLE),
        )

        val spots = RideReplay.findProblemSpots(pts, events, jerks)
        assertEquals(3, spots.size)
        assertEquals(ReplayEventKind.LOW_ACCURACY, spots[0].kind)
        assertEquals(ReplayEventKind.REROUTE, spots[1].kind)
        assertEquals(ReplayEventKind.ROADSENSE, spots[2].kind)

        assertEquals("In 200 m, turn left", RideReplay.promptAt(events, t0 + 12_000L)?.detail)

        val csv = RideReplay.exportSectionCsv("Morning Ride", pts, events, jerks, t0 + 12_000L, 30_000L)
        assertTrue(csv.contains("timestamp_utc,epoch_ms,kind,lat,lng,speed_kmh,accuracy_m,detail"))
        assertTrue(csv.contains("REROUTE"))
        assertTrue(csv.contains("ROADSENSE"))
        assertTrue(csv.contains("In 200 m, turn left"))
    }
}
