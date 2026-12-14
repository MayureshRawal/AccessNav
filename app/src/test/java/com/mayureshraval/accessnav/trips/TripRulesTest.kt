package com.mayureshraval.accessnav.trips

import com.mayureshraval.accessnav.nav.RouteState
import com.mayureshraval.accessnav.protocol.BikeData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Replays of real rides against the trip and stop rules. */
class TripRulesTest {

    private val min = 60_000L

    private fun near(expected: Long, actual: Long, within: Long) =
        assertTrue("expected about $expected, was $actual", kotlin.math.abs(expected - actual) <= within)

    /** A bike on a ride: readings every 5 s while the key is on, and a Maps route that may be open. */
    private inner class Ride {
        val t = TripRecorder()
        val route = RouteState()
        var now = 0L
        var km = 100.0
        val saved = ArrayList<Trip>()

        private fun reading(speed: Int) {
            t.onReading(BikeData(speed, km.toInt(), Math.round(km * 10) / 10.0, 0.0, 4, null), now, route.isOpen(now))
                ?.let { saved += it }
        }

        fun ride(minutes: Double, kmh: Int) {
            val steps = (minutes * 12).toInt()
            repeat(steps) {
                now += 5_000
                km += kmh * 5.0 / 3600
                reading(kmh)
            }
        }

        fun halt(minutes: Double) = ride(minutes, 0)

        /** Key off: no readings; the app checks every 10 s against the 1-minute limit. */
        fun keyOff(minutes: Double) {
            val step = 10_000L
            val until = now + (minutes * min).toLong()
            while (now + step <= until) {
                now += step
                t.finishIfIdle(now, route.isOpen(now))?.let { saved += it }
            }
            now = until
        }

        fun end() {
            t.finish()?.let { saved += it }
        }
    }

    @Test fun cityRideWithSignals() {
        val r = Ride()
        repeat(6) {
            r.ride(4.0, 30)
            r.halt(1.5) // a red light
        }
        r.end()
        assertEquals(1, r.saved.size)
        val trip = r.saved[0]
        assertEquals(0, trip.stops)
        // Signals are time not moving, not stops.
        assertTrue(trip.ridingSeconds - trip.movingSeconds >= 8 * 60)
    }

    @Test fun longJamWithKeyOnIsAStop() {
        val r = Ride()
        r.ride(10.0, 40)
        r.halt(7.0)
        r.ride(10.0, 40)
        r.end()
        val trip = r.saved.single()
        assertEquals(1, trip.stops)
        // The stop starts when the bike came to rest.
        near(7 * 60L, trip.stopList[0].seconds, 10)
        assertEquals(2, trip.legs.size)
    }

    @Test fun veryBriefKeyOffIsNotAStop() {
        val r = Ride()
        r.ride(10.0, 40)
        r.halt(0.05)
        r.keyOff(0.1) // 6s stall, restarted right away (< 10s)
        r.ride(10.0, 40)
        r.end()
        assertEquals(0, r.saved.single().stops)
    }

    @Test fun restartWithinOneMinuteContinuesSameTrip() {
        val r = Ride()
        r.ride(5.0, 40)
        r.halt(0.1)
        r.keyOff(0.75) // 45s key-off -> within 1 minute!
        r.ride(5.0, 40)
        r.end()
        val trip = r.saved.single()
        assertEquals(1, trip.stops)
        assertEquals(2, trip.legs.size)
        near(51L, trip.stopList[0].seconds, 10)
    }

    @Test fun keyOffOverOneMinuteStartsNewTrip() {
        val r = Ride()
        r.ride(5.0, 40)
        r.halt(0.1)
        r.keyOff(1.2) // 72s key-off -> over 1 minute!
        r.ride(5.0, 40)
        r.end()
        assertEquals(2, r.saved.size)
    }

    @Test fun routeOpenAlsoEndsAfterOneMinuteKeyOff() {
        val r = Ride()
        r.route.onPosted("5 km · Continue", 0)
        r.ride(10.0, 50)
        r.keyOff(0.8) // 48s: still open
        assertTrue(r.saved.isEmpty())
        r.keyOff(0.4) // total 72s > 1 min: ended
        assertEquals(1, r.saved.size)
        near(10 * min, r.saved[0].end, 5_000)
    }

    @Test fun bluetoothBlipChangesNothing() {
        val r = Ride()
        r.ride(10.0, 60)
        r.now += 40_000 // mid-ride BT dropout (gapWasRiding = true)
        r.km += 60 * 40.0 / 3600
        r.t.onReading(BikeData(60, r.km.toInt(), Math.round(r.km * 10) / 10.0, 0.0, 4, null), r.now, r.route.isOpen(r.now), gapWasRiding = true)
        r.ride(10.0, 60)
        r.end()
        val trip = r.saved.single()
        assertEquals(0, trip.stops)
        assertEquals(20.6, trip.distanceKm, 0.8)
    }

    @Test fun stateWithStopsSurvivesARestart() {
        val r = Ride()
        r.ride(10.0, 40)
        r.halt(6.0)
        r.ride(1.0, 40)
        val saved = r.t.active!!.encode()
        val again = TripRecorder.Active.decode(saved)
        assertEquals(r.t.active, again)
        assertEquals(1, again!!.stops.size)
    }

    @Test fun routeState() {
        val s = RouteState()
        assertFalse(s.isOpen(0))
        s.onPosted("200 m · Turn left", 0)
        assertTrue(s.isOpen(1_000))
        // Maps takes it down for a moment mid-route.
        s.onRemoved(2_000)
        assertTrue(s.isOpen(30_000))
        s.onPosted("Rerouting...", 31_000)
        assertTrue(s.isOpen(31_000))
        // Gone for a minute without arriving: closed.
        s.onRemoved(40_000)
        assertTrue(s.isOpen(99_000))
        assertFalse(s.isOpen(100_000))
        // Arriving, then gone: closed at once.
        s.onPosted("Arriving", 200_000)
        s.onRemoved(205_000)
        assertFalse(s.isOpen(205_000))
        // Saved and read back.
        s.onPosted("1 km · Continue", 300_000)
        assertTrue(RouteState.decode(s.encode()).isOpen(400_000))
        assertNull(RouteState.decode("x").closesAt(0))
    }

    @Test fun gpsPlan() {
        val p = GpsPlan()
        p.onReading(40)
        p.update(0, keyOn = true, routeOpen = false)
        assertEquals(GpsPlan.Mode.FAST, p.mode)
        p.onReading(0)
        p.update(5_000, keyOn = true, routeOpen = false)
        assertEquals(GpsPlan.Mode.FAST, p.mode)
        p.onReading(0)
        p.update(10_000, keyOn = true, routeOpen = false)
        assertEquals(GpsPlan.Mode.SLOW, p.mode)
        p.onFix(12_000, 15f)
        p.update(12_000, keyOn = true, routeOpen = false)
        assertEquals(GpsPlan.Mode.FAST, p.mode)
        // A route opens: Maps' fixes.
        p.update(15_000, keyOn = true, routeOpen = true)
        assertEquals(GpsPlan.Mode.SHARED, p.mode)
        p.onFix(18_000, 40f)
        p.update(20_000, keyOn = true, routeOpen = true)
        assertEquals(GpsPlan.Mode.SHARED, p.mode)
        // None for 6 s while moving: own GPS for a minute, then try again.
        p.update(25_000, keyOn = true, routeOpen = true)
        assertEquals(GpsPlan.Mode.FAST, p.mode)
        p.update(60_000, keyOn = true, routeOpen = true)
        assertEquals(GpsPlan.Mode.FAST, p.mode)
        p.update(86_000, keyOn = true, routeOpen = true)
        assertEquals(GpsPlan.Mode.SHARED, p.mode)
        p.update(90_000, keyOn = false, routeOpen = true)
        assertEquals(GpsPlan.Mode.OFF, p.mode)
        assertNotNull(p)
    }
}
