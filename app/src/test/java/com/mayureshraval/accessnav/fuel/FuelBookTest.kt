package com.mayureshraval.accessnav.fuel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FuelBookTest {

    private val access = FuelBook.specFor("Access 125 ABS")!!

    /** Feeds readings every 5 s; each pair is (odo, bars). */
    private fun ride(start: FuelState, vararg readings: Pair<Int, Int>): Pair<FuelState, List<Refill>> {
        var s = start
        val refills = ArrayList<Refill>()
        var t = 1_000L
        for ((odo, bars) in readings) {
            val (next, r) = FuelBook.onReading(s, odo, bars, t)
            s = next
            if (r != null) refills += r
            t += 5_000
        }
        return s to refills
    }

    /** Holds [bars] at [odo] for three readings, as a steady gauge does. */
    private fun hold(odo: Int, bars: Int) = arrayOf(odo to bars, odo to bars, odo to bars)

    @Test fun specs() {
        assertEquals(5.3, access.tankLitres, 0.0)
        assertEquals(1.0, access.reserveLitres, 0.0)
        assertEquals(5, FuelBook.MAX_BARS)
    }

    @Test fun learnsKmPerBarFromLiveChanges() {
        // The gauge drops while riding: the ODO has just moved on at the old level.
        val (s, _) = ride(FuelState(), 1000 to 5, *hold(1000, 5), 1090 to 5, *hold(1090, 4), 1150 to 4, *hold(1150, 3))
        // Bar 5 started before the app was watching, so it is not learned.
        assertEquals(0, s.bars[5].samples)
        // Bar 4 was seen from start to end: 60 km.
        assertEquals(60.0, s.bars[4].average!!, 0.0)
        assertEquals(3, s.gaugeBars)
    }

    @Test fun flickerIsIgnored() {
        val (s, refills) = ride(FuelState(), 1000 to 4, 1000 to 4, 1001 to 3, 1001 to 4, 1001 to 4, 1002 to 5, 1002 to 4)
        assertEquals(4, s.gaugeBars)
        assertTrue(refills.isEmpty())
    }

    @Test fun refillDetectedAndTopBarLearnedAfterIt() {
        val (s, refills) = ride(FuelState(), 1000 to 1, *hold(1000, 1), *hold(1000, 5), 1088 to 5, *hold(1088, 4))
        assertEquals(1, refills.size)
        assertEquals(1, refills[0].barsBefore)
        assertEquals(5, refills[0].barsAfter)
        assertEquals(1000, refills[0].odoKm)
        assertEquals(88.0, s.bars[5].average!!, 0.0)
    }

    @Test fun changeMissedWhileDisconnectedIsNotLearned() {
        // Bar 4 starts live, then the app misses 40 km and finds bar 3.
        val (s, _) = ride(FuelState(), 1000 to 5, *hold(1000, 5), 1090 to 5, *hold(1090, 4), 1150 to 3)
        assertEquals(0, s.bars[4].samples)
        assertFalse(s.segClean)
    }

    @Test fun refillAfterGapStillCounts() {
        val (_, refills) = ride(FuelState(), 1000 to 2, 1130 to 5)
        assertEquals(1, refills.size)
    }

    @Test fun mileageFullToFull() {
        val refills = listOf(
            Refill(1, 1000, 1, 5, litres = 4.0, amount = 420.0, full = true),
            Refill(2, 1100, 3, 5, litres = 2.0, amount = 210.0, full = false),
            Refill(3, 1300, 2, 5, litres = 4.0, amount = 420.0, full = true),
        )
        val m = FuelBook.mileage(refills)
        assertEquals(300.0 / 6.0, m.average!!, 0.001)
        assertEquals(1, m.perTank.size)
        assertEquals((210.0 + 420.0) / 300.0, m.costPerKm!!, 0.001)
    }

    @Test fun skippedRefillBreaksTheStretch() {
        val refills = listOf(
            Refill(1, 1000, 1, 5, litres = 4.0, full = true),
            Refill(2, 1100, 3, 4),
            Refill(3, 1300, 2, 5, litres = 4.0, full = true),
            Refill(4, 1500, 1, 5, litres = 4.0, full = true),
        )
        val m = FuelBook.mileage(refills)
        assertEquals(listOf(50.0), m.perTank)
        assertNull(m.costPerKm)
    }

    @Test fun litresFromAmountUsesLastPrice() {
        val refills = listOf(Refill(1, 1000, 1, 5, litres = 4.0, amount = 420.0, full = true))
        assertEquals(2.0, FuelBook.litresFromAmount(refills, 210.0, 2)!!, 0.001)
        assertNull(FuelBook.litresFromAmount(emptyList(), 210.0, 2))
    }

    @Test fun rangeFromTankSizeUntilLearned() {
        val s = FuelState(gaugeBars = 5, lastOdoKm = 1000, segBar = 5, segStartKm = 1000, segClean = true)
        val r = FuelBook.range(s, 1000, access, FuelBook.mileage(emptyList()))!!
        // 5.3 L at 50 km/l with clean top bar at start: full 265 km (4 bars x 43 + top bar 43 + 50 reserve).
        assertEquals(265, r.km)
        assertTrue(r.estimate)
    }

    @Test fun rangeUsesLearnedBars() {
        val learned = List(FuelBook.MAX_BARS + 1) { BarStat(40.0, 1) }
        val s = FuelState(bars = learned, gaugeBars = 3, lastOdoKm = 1000, segBar = 3, segStartKm = 980, segClean = true)
        val m = FuelBook.mileage(listOf(Refill(1, 0, 1, 5, litres = 4.0, full = true), Refill(2, 200, 1, 5, litres = 4.0, full = true)))
        val r = FuelBook.range(s, 1000, access, m)!!
        // 20 km left on bar 3, 40 each on bars 2 and 1, reserve 1 L x 50 km/l at E.
        assertEquals(20 + 40 + 40 + 50, r.km)
        assertFalse(r.estimate)
        assertNotNull(m.average)
    }

    @Test fun blinkingEIsTheReserveAndBarOneIsLearned() {
        // Bar 1 lasted 50 km, then E started blinking (the dash sends 0 bars).
        val (s, _) = ride(FuelState(), 1000 to 2, *hold(1000, 2), 1050 to 2, *hold(1050, 1), 1100 to 1, *hold(1100, 0))
        assertEquals(50.0, s.bars[1].average!!, 0.0)
        assertEquals(0, s.gaugeBars)
        // Just reached E: the whole reserve is left, 1 L x 50 km/l.
        val m = FuelBook.mileage(emptyList())
        assertEquals(50, FuelBook.range(s, 1100, access, m)!!.km)
        // 20 km into it: 30 km left, and always an estimate.
        val r = FuelBook.range(s, 1120, access, m)!!
        assertEquals(30, r.km)
        assertTrue(r.estimate)
        // Never shows nothing while the bike is still running on the reserve.
        assertTrue(FuelBook.range(s, 1500, access, m)!!.km > 0)
    }

    @Test fun refillFromBlinkingEIsDetected() {
        val (s, refills) = ride(FuelState(), 1000 to 0, *hold(1000, 0), *hold(1005, 5))
        assertEquals(1, refills.size)
        assertEquals(0, refills[0].barsBefore)
        assertEquals(5, refills[0].barsAfter)
        assertEquals(5, s.gaugeBars)
    }

    @Test fun stripFollowsTheGauge() {
        // Full tank: every piece lit, the E bar (piece 1) steady and not in reserve.
        assertTrue((1..FuelBook.MAX_BARS).all { FuelBook.segmentLit(5, it) })
        assertFalse(FuelBook.reserveLit(5))
        // Three bars: the first three lit, the rest empty.
        assertEquals(listOf(true, true, true, false, false), (1..5).map { FuelBook.segmentLit(3, it) })
        // 0 bars: the E bar blinks (reserve), no piece lit steadily.
        assertTrue((1..5).none { FuelBook.segmentLit(0, it) })
        assertTrue(FuelBook.reserveLit(0))
        // Nothing read yet: nothing lit.
        assertTrue((1..5).none { FuelBook.segmentLit(null, it) })
        assertFalse(FuelBook.reserveLit(null))
    }
}
