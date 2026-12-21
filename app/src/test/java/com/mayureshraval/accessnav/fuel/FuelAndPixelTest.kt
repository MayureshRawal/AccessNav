package com.mayureshraval.accessnav.fuel

import com.mayureshraval.accessnav.nav.OsrmRouter
import com.mayureshraval.accessnav.nav.RouteNavigator.LatLngPoint
import com.mayureshraval.accessnav.nav.RouteTrafficLogic.TrafficInterval
import com.mayureshraval.accessnav.nav.RouteTrafficLogic.TrafficSpeed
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
        // At most one marker per bar transition (5→4→3→2→1→reserve), never periodic duplicates.
        assertTrue(noTraffic.checkpoints.size <= 5)
        assertEquals(
            noTraffic.checkpoints.size,
            noTraffic.checkpoints.map { it.barsRemaining }.distinct().size,
        )
        assertEquals(
            listOf(4, 3, 2, 1),
            noTraffic.checkpoints.map { it.barsRemaining }.filter { it > 0 },
        )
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
    fun unknownCurrentBarBudgetsHalf() {
        val pts = buildNorthLine(50.0, steps = 50)
        val plan = RouteFuelPredictor.predict(
            points = pts,
            distanceMeters = 50_000,
            durationSeconds = 3_600,
            trafficIntervals = emptyList(),
            fuelState = FuelState(gaugeBars = 2),
            spec = accessSpec,
            mileage = Mileage(null, null, emptyList(), null),
            odoKm = 1200,
        )

        assertTrue(plan.startBarsEstimated)
        // A modelled bar is (5.3L - 1.0L) / 5 * 50 km/L = 43 km.
        // With no clean segment start, budget half.
        assertEquals(21.5, plan.checkpoints.first { it.barsRemaining == 1 }.atKmFromOrigin, 1.0)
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

    @Test fun lastBarDeductsDistanceEvenWhenStartUnknown() {
        val state = FuelState(gaugeBars = 1, segBar = 1, segStartKm = 100)
        val mileage = Mileage(40.0, null, emptyList(), null)
        val plan = RouteFuelPredictor.predict(emptyList(), 6000, 300, emptyList(), state, accessSpec, mileage, 103)
        assertEquals(5, FuelBook.range(state, 103, accessSpec, mileage)!!.km)
        assertEquals(5, plan.rangeKm)
        assertEquals(0, plan.projectedEndBars)
        assertEquals(0, FuelBook.range(state, 130, accessSpec, mileage)!!.km)
    }

    @Test fun noisyRiseDoesNotRestoreRangeAndLongSamplesAreCapped() {
        val state = FuelState(gaugeBars = 1, segBar = 1, segClean = true, segStartKm = 100,
            bars = List(6) { BarStat(90.0, 1) })
        val mileage = Mileage(40.0, null, emptyList(), null)
        val plan = RouteFuelPredictor.predict(buildNorthLine(60.0), 40000, 3600,
            emptyList(), state, accessSpec, mileage, 110, currentBarsOverride = 2)
        assertEquals(1, plan.startBars)
        assertEquals(24, FuelBook.range(state, 110, accessSpec, mileage)!!.km)
        assertEquals(24.4, plan.checkpoints.single().atKmFromOrigin, 0.01)
        assertEquals(0, plan.projectedEndBars)
    }
}
