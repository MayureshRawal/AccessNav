package com.mayureshraval.accessnav.fuel

import com.mayureshraval.accessnav.nav.OsrmRouter
import com.mayureshraval.accessnav.nav.RouteNavigator.LatLngPoint
import com.mayureshraval.accessnav.nav.RouteTrafficLogic.TrafficInterval
import com.mayureshraval.accessnav.nav.RouteTrafficLogic.TrafficSpeed
import com.mayureshraval.accessnav.protocol.PixelArtDash
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FuelAndPixelTest {

    private val accessSpec = FuelSpec(tankLitres = 5.3, reserveLitres = 1.0, defaultKmpl = 50.0)

    private fun buildNorthLine(kmTotal: Double, steps: Int = 40): List<LatLngPoint> {
        val degPerKm = 1.0 / 111.195
        return (0..steps).map { i ->
            val frac = i.toDouble() / steps.toDouble()
            LatLngPoint(19.0 + frac * kmTotal * degPerKm, 72.85)
        }
    }

    @Test
    fun barColorsMatchFiveLevelScale() {
        assertEquals("#16A34A", RouteFuelPredictor.colorHexForBars(5))
        assertEquals("#84CC16", RouteFuelPredictor.colorHexForBars(4))
        assertEquals("#FACC15", RouteFuelPredictor.colorHexForBars(3))
        assertEquals("#FB923C", RouteFuelPredictor.colorHexForBars(2))
        assertEquals("#EF4444", RouteFuelPredictor.colorHexForBars(1))
        assertEquals("#EF4444", RouteFuelPredictor.colorHexForBars(0))
    }

    @Test
    fun predictsFuelDropsAcrossLongRouteWithTraffic() {
        val pts = buildNorthLine(180.0, steps = 60)
        val noTraffic = RouteFuelPredictor.predict(
            points = pts,
            distanceMeters = 180_000,
            durationSeconds = 12_000,
            trafficIntervals = emptyList(),
            fuelState = FuelState(gaugeBars = 5),
            spec = accessSpec,
            mileage = Mileage(average = 45.0, last = 45.0, perTank = listOf(45.0), costPerKm = null),
            odoKm = 5000,
        )
        assertTrue(noTraffic.checkpoints.size >= 3)
        assertEquals(listOf(4, 3, 2, 1), noTraffic.checkpoints.take(4).map { it.barsRemaining })
        for (i in 1 until noTraffic.checkpoints.size) {
            assertTrue(noTraffic.checkpoints[i].atKmFromOrigin > noTraffic.checkpoints[i - 1].atKmFromOrigin)
        }
        assertNotNull(noTraffic.dropToTwoPoint)
        assertNotNull(noTraffic.dropToTwoKm)
        assertEquals(45.0, noTraffic.effectiveKmpl, 0.01)

        val heavyTraffic = RouteFuelPredictor.predict(
            points = pts,
            distanceMeters = 180_000,
            durationSeconds = 20_000,
            trafficIntervals = listOf(TrafficInterval(0, 30, TrafficSpeed.TRAFFIC_JAM)),
            fuelState = FuelState(gaugeBars = 5),
            spec = accessSpec,
            mileage = Mileage(average = 45.0, last = 45.0, perTank = listOf(45.0), costPerKm = null),
            odoKm = 5000,
        )
        assertTrue(heavyTraffic.expectedLitresUsed > noTraffic.expectedLitresUsed)
        assertTrue(heavyTraffic.effectiveKmpl < noTraffic.effectiveKmpl)
        assertTrue(heavyTraffic.dropToTwoKm!! < noTraffic.dropToTwoKm!!)
    }

    @Test
    fun lowBarsTriggerImmediateDropPointAtOrigin() {
        val pts = buildNorthLine(20.0, steps = 10)
        val plan = RouteFuelPredictor.predict(
            points = pts,
            distanceMeters = 20_000,
            durationSeconds = 2_400,
            trafficIntervals = emptyList(),
            fuelState = FuelState(gaugeBars = 2),
            spec = accessSpec,
            mileage = Mileage(null, null, emptyList(), null),
            odoKm = 1200,
        )
        assertEquals(0.0, plan.dropToTwoKm!!, 0.001)
        assertEquals(pts.first(), plan.dropToTwoPoint)
    }

    @Test
    fun unknownBarsStillComputeLitresWithoutCheckpoints() {
        val pts = buildNorthLine(45.0, steps = 15)
        val plan = RouteFuelPredictor.predict(
            points = pts,
            distanceMeters = 45_000,
            durationSeconds = 3_600,
            trafficIntervals = emptyList(),
            fuelState = FuelState(gaugeBars = null),
            spec = accessSpec,
            mileage = Mileage(null, null, emptyList(), null),
            odoKm = 1200,
        )
        assertNull(plan.startBars)
        assertTrue(plan.checkpoints.isEmpty())
        assertTrue(plan.expectedLitresUsed > 0.8)
    }

    @Test
    fun osrmManeuversInstructionsAndPolylineWork() {
        assertEquals("TURN_LEFT", OsrmRouter.mapOsrmManeuver("turn", "left"))
        assertEquals("ROUNDABOUT_RIGHT", OsrmRouter.mapOsrmManeuver("roundabout", "right"))
        assertEquals("FORK_LEFT", OsrmRouter.mapOsrmManeuver("fork", "slight left"))
        assertEquals("UTURN_LEFT", OsrmRouter.mapOsrmManeuver("turn", "uturn"))

        val instr = OsrmRouter.buildInstruction("roundabout", "right", 2, "Eastern Express Hwy")
        assertTrue(instr.contains("exit 2"))
        assertTrue(instr.contains("Eastern Express Hwy"))

        val bikeDur = OsrmRouter.adjustDurationForMode(10_000, 1_000, travelMode = 0)
        val walkDur = OsrmRouter.adjustDurationForMode(10_000, 1_000, travelMode = 2)
        assertEquals(1_100, bikeDur)
        assertTrue(walkDur > bikeDur)

        val decoded = OsrmRouter.decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@")
        assertEquals(3, decoded.size)
        assertEquals(38.5, decoded[0].latitude, 0.01)
        assertEquals(-120.2, decoded[0].longitude, 0.01)
    }

    @Test
    fun pixelArtGridPresetsAndDashPackersWork() {
        assertEquals(8, PixelArtDash.PRESETS.size)
        val heart = PixelArtDash.fromPreset(PixelArtDash.PRESETS[0])
        assertEquals(PixelArtDash.GRID_H, heart.size)
        assertEquals(PixelArtDash.GRID_W, heart[0].size)

        val triptych = PixelArtDash.toAsciiTriptych(heart)
        assertEquals(4, triptych.left4.length)
        assertEquals(6, triptych.mid6.length)
        assertEquals(4, triptych.right4.length)

        val probeBytes = PixelArtDash.toProbeByteSequence(heart, baseByte = 65)
        assertTrue(probeBytes.isNotEmpty())
        assertTrue(probeBytes.all { it in 65..255 })

        val luma = Array(PixelArtDash.GRID_H) { y ->
            IntArray(PixelArtDash.GRID_W) { x -> if ((x + y) % 2 == 0) 40 else 220 }
        }
        val normal = PixelArtDash.thresholdLuminance(luma, threshold = 128, invert = false)
        val inverted = PixelArtDash.thresholdLuminance(luma, threshold = 128, invert = true)
        assertEquals(true, normal[0][0])
        assertEquals(false, inverted[0][0])
        assertEquals(false, normal[0][1])
        assertEquals(true, inverted[0][1])
    }

    @Test
    fun estimatesE20CostAcrossAccessMileageBand() {
        val est = RouteFuelPredictor.estimateE20Cost(distanceMeters = 10_000, durationSeconds = 1_200)
        assertEquals(111.90, est.ratePerLitreInr, 0.001)
        assertEquals(10.0, est.distanceKm, 0.001)
        assertEquals((10.0 / 55.0) * 111.90, est.minCostInr, 0.01)
        assertEquals((10.0 / 47.0) * 111.90, est.maxCostInr, 0.01)
        assertTrue(est.expectedCostInr in est.minCostInr..est.maxCostInr)
        assertEquals("₹21.9", RouteFuelPredictor.formatCostRupees(21.94))
        assertEquals("₹112", RouteFuelPredictor.formatCostRupees(111.9))
    }
}
