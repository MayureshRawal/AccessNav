package com.mayureshraval.accessdashsim

import com.mayureshraval.accessnav.protocol.BikeData
import com.mayureshraval.accessnav.protocol.SuzukiFrames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BikeTest {
    private fun running(): Bike = Bike().apply {
        ignitionOn = true
        engineOn = true
    }

    @Test fun readingIsWhatTheAppReads() {
        val b = running().apply { odoKm = 12_345.6; tripAKm = 12.34; tripBKm = 999.9; fuelL = 6.0; engineC = 71.4 }
        val r = BikeData.parse(b.reading())!!
        assertEquals(12_345, r.odoKm)
        assertEquals(12.3, r.tripAKm, 1e-9)
        assertEquals(999.9, r.tripBKm, 1e-9)
        assertEquals(3, r.fuelBars)
        assertEquals(71, r.engineTempC)
    }

    @Test fun ridesAnHourAtSixty() {
        val b = running()
        b.targetKmh = 60
        b.step(60_000) // get up to speed
        val odo = b.odoKm
        repeat(36) { b.step(100_000) }
        assertEquals(60.0, b.odoKm - odo, 0.01)
    }

    @Test fun warmsUpStandingStillAndCoolsWhenOff() {
        val b = running()
        b.step(60_000)
        assertTrue(b.engineC > Bike.AMBIENT_C + 10) // enough for Engine Warm Up
        b.step(10 * 60_000)
        val hot = b.engineC
        b.engineOn = false
        b.step(2 * 60 * 60_000)
        assertTrue(b.engineC < hot - 40)
    }

    @Test fun noEngineWithoutIgnitionOrFuel() {
        val b = Bike()
        b.engineOn = true
        assertFalse(b.engineOn)
        b.ignitionOn = true
        b.fuelL = 0.0
        b.engineOn = true
        assertFalse(b.engineOn)
    }

    @Test fun phoneFramesInWords() {
        val call = FrameText.describe(SuzukiFrames.call("ASHA", ringing = true))
        assertEquals("Call", call.screen)
        assertEquals("phone ASHA: ringing", call.text)
        val msg = FrameText.describe(SuzukiFrames.message("98765 43210", 2, whatsapp = true))
        assertEquals("2 unread, WhatsApp 98765 43210 (pops up)", msg.text)
    }

    @Test fun longRidesComeRoundInALoop() {
        val b = running().apply { fuelL = 1_000.0 }
        val lat0 = b.lat
        val lng0 = b.lng
        b.targetKmh = 100
        var farthest = 0.0
        repeat(2_000) {
            b.step(60_000)
            val dLat = (b.lat - lat0) * 111.0
            val dLng = (b.lng - lng0) * 111.0 * Math.cos(Math.toRadians(lat0))
            farthest = maxOf(farthest, Math.hypot(dLat, dLng))
        }
        // 3000+ km of riding never gets more than about 70 km from home.
        assertTrue("got $farthest km away", farthest < 90)
    }

    @Test fun followsARoadAndStopsAtTheEnd() {
        val b = running().apply { fuelL = 1_000.0 }
        // About 1.1 km north, then 1.1 km east.
        val road = listOf(30.0 to 77.0, 30.01 to 77.0, 30.01 to 77.0115)
        b.followRoad(road)
        assertEquals(30.0, b.lat, 1e-9)
        assertEquals(0.0, b.headingDeg, 1.0)
        assertTrue(b.onRoad)
        b.targetKmh = 40
        var turnedEast = false
        repeat(600) {
            b.step(1_000)
            if (b.headingDeg in 80.0..100.0) turnedEast = true
        }
        assertTrue("never turned east", turnedEast)
        assertTrue(b.roadDone)
        assertFalse(b.onRoad)
        assertEquals(30.01, b.lat, 1e-9)
        assertEquals(77.0115, b.lng, 1e-9)
        // The rider stops at the end of the road.
        assertEquals(0, b.targetKmh)
        // Back on the loop afterwards.
        b.leaveRoad()
        assertFalse(b.roadDone)
    }
}
