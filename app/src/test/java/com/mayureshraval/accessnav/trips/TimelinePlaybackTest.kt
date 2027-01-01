package com.mayureshraval.accessnav.trips

import org.junit.Assert.*
import org.junit.Test

class TimelinePlaybackTest {
    private fun p(at: Long, lng: Double, lat: Double = 19.0, speed: Int = 40) =
        RoutePoint(lat, lng, at, speed)
    private fun ruler(points: List<RoutePoint>): DoubleArray = DoubleArray(points.size).also {
        for (i in 1 until points.size) it[i] = it[i - 1] + Route.metres(points[i - 1], points[i])
    }

    @Test fun highSpeedUsesRealRecordedTimeAndStops() {
        val points = listOf(p(0, 72.0), p(60_000, 72.01), p(120_000,72.01,speed=0), p(180_000,72.02))
        val d = ruler(points)
        val clock = ReplayClock(points, emptyList(), d)
        assertEquals(60_000.0, ReplayClock.advance(0.0, 600.0, 100.0, clock.durationMs), .01)
        assertEquals(d[1], clock.frame(90_000.0).metres, .01)
        assertEquals(180_000.0, ReplayClock.advance(175_000.0, 1000.0, 200.0, clock.durationMs), .01)
        assertEquals(150_000.0, clock.elapsedAt((d[2] + d[3]) / 2), .01)
        assertTrue(listOf(30.0,60.0,80.0,100.0,200.0).all { expected -> ReplayClock.speeds.any { it == expected } })
    }

    @Test fun missingGpsReconstructsAlongConnectedRoadWithoutChangingHistory() {
        val a = p(0,72.0)
        val b = p(60_000,72.01)
        val original = listOf(a,b)
        val roads = listOf(listOf(19.0 to 72.0, 19.002 to 72.005, 19.0 to 72.01))
        val prepared = ReplayRoads.prepare(listOf(original), emptyList()) { roads }
        assertEquals(ReplayConfidence.ESTIMATED, prepared.gaps.single().confidence)
        assertEquals(a, prepared.points.first())
        assertEquals(b, prepared.points.last())
        assertTrue(prepared.points.any { it.lat == 19.002 && it.at in 1L until 60_000L })
        assertEquals(2, original.size)
        val clock = ReplayClock(prepared.points, prepared.gaps, ruler(prepared.points))
        assertEquals(ReplayConfidence.ESTIMATED, clock.frame(30_000.0).confidence)
        assertEquals(0, clock.frame(30_000.0).speedKmh)
    }

    @Test fun rejectsWrongRoadAndDoesNotRouteAcrossSeparateRides() {
        val a = p(0,72.0)
        val b = p(60_000,72.01)
        val c = p(100_000,72.02)
        val d = p(110_000,72.021)
        var calls = 0
        val prepared = ReplayRoads.prepare(listOf(listOf(a,b), listOf(c,d)), emptyList()) {
            calls++
            listOf(listOf(20.0 to 72.0, 20.0 to 72.01))
        }
        assertEquals(1, calls)
        assertEquals(listOf(ReplayConfidence.UNKNOWN, ReplayConfidence.BREAK), prepared.gaps.map { it.confidence })
        val cum = ruler(prepared.points)
        val clock = ReplayClock(prepared.points, prepared.gaps, cum)
        assertEquals(0.0, clock.frame(30_000.0).metres, .01)
        assertEquals(cum[1], clock.frame(80_000.0).metres, .01)
        assertEquals(cum[3] - cum[2], clock.remainingMetres(0.0), .01)
        assertEquals(cum[2], clock.frame(100_000.0).metres, .01)
    }

    @Test fun lowConfidenceRunUsesTheNextReliableFix() {
        val points = listOf(p(0,72.0), p(10_000,72.001,19.01), p(20_000,72.002,19.01), p(30_000,72.003))
        val events = listOf(ReplayEvent(10_000,accuracyM=70f,kind=ReplayEventKind.LOW_ACCURACY),
            ReplayEvent(20_000,accuracyM=80f,kind=ReplayEventKind.LOW_ACCURACY))
        val prepared = ReplayRoads.prepare(listOf(points), events) {
            assertEquals(points.first(),it.start)
            assertEquals(points.last(),it.end)
            listOf(listOf(19.0 to 72.0,19.0001 to 72.0015,19.0 to 72.003))
        }
        assertEquals(ReplayConfidence.ESTIMATED,prepared.gaps.single().confidence)
        assertFalse(prepared.points.any { it.lat == 19.01 })
    }

    @Test fun headerUsesTripTotalsNotElapsedDayOrSyntheticRoad() {
        val a = Trip(1000, 3_601_000, 21.5, 2000, 78, 100, 121)
        val b = Trip(7_201_000, 9_001_000, 13.0, 1200, 59, 121, 134)
        val header = ReplayHeader.fromTrips("1 Jan 2027", 0, 86_400_000, listOf(a,b), emptyMap())
        assertEquals(5400L,header.ridingSeconds)
        assertEquals(34.5,header.distanceKm,.01)
        assertEquals(78,header.topSpeedKmh)
        assertTrue(header.text.contains("1h 30m"))
    }
}
