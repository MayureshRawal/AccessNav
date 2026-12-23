package com.mayureshraval.accessnav.nav

import com.mayureshraval.accessnav.nav.ArrivalCheck.Hint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArrivalCheckTest {
    @Test fun asksAfterStoppingNearPinEvenBeforeTheLastRouteLeg() {
        val check = ArrivalCheck()
        check.observe(fix(1_000, speed = 0.0))
        check.observe(fix(20_000, speed = 0.0))
        assertEquals(Hint.NONE, check.evaluate(20_000, null))
        check.observe(fix(21_000, speed = 0.0))
        assertEquals(Hint.ASK, check.evaluate(21_000, null))
        check.keepNavigating(21_000)
        assertEquals(Hint.NONE, check.evaluate(22_000, null))
    }

    @Test fun asksWhenGpsGoesQuietDespiteALastMovingSpeed() {
        val check = ArrivalCheck()
        check.observe(fix(1_000, speed = 18.0))
        assertEquals(Hint.HOLD_GUIDANCE, check.evaluate(11_000, null))
        assertEquals(Hint.ASK, check.evaluate(21_000, null))
        assertEquals(Hint.NONE, check.evaluate(21_000, 18))
        assertEquals(Hint.NONE, check.evaluate(62_000, null))
    }

    @Test fun nearbyUnchangedPositionCanOutlastAnIncorrectGpsSpeed() {
        val check = ArrivalCheck()
        check.observe(fix(1_000, speed = 18.0))
        check.observe(fix(22_000, speed = 18.0))
        assertEquals(Hint.NONE, check.evaluate(22_000, null))
        check.observe(fix(29_000, speed = 18.0))
        assertEquals(Hint.ASK, check.evaluate(29_000, null))
        assertEquals(Hint.NONE, check.evaluate(29_000, 12))
    }

    @Test fun allowsASupportedDescentToShortenTheWaitForLostGps() {
        val check = ArrivalCheck()
        check.observe(fix(1_000, altitude = 40.0, verticalError = 2f))
        check.observe(fix(5_000, altitude = 32.0, verticalError = 2f))
        check.observe(fix(8_000, accuracy = 80f))
        assertEquals(Hint.HOLD_GUIDANCE, check.evaluate(13_000, null))
        assertEquals(Hint.ASK, check.evaluate(14_000, null))
    }

    @Test fun locationAwayFromTheDestinationAndBadAltitudeDoNotTriggerArrival() {
        val check = ArrivalCheck()
        check.observe(fix(1_000, distance = 300.0, altitude = 5.0, verticalError = 2f))
        assertEquals(Hint.NONE, check.evaluate(24_000, 0))
        check.observe(fix(25_000, altitude = 40.0, verticalError = 2f))
        check.observe(fix(29_000, altitude = 5.0, verticalError = 36f))
        check.observe(fix(32_000, accuracy = 80f))
        assertEquals(Hint.HOLD_GUIDANCE, check.evaluate(38_000, null))
        check.observe(fix(39_000, distance = 250.0))
        assertEquals(Hint.NONE, check.evaluate(42_000, null))
    }

    @Test fun automaticArrivalRequiresAFreshCloseFix() {
        val check = ArrivalCheck()
        check.observe(fix(1_000, distance = 24.0))
        assertTrue(check.hasFreshDestinationFix(5_000))
        assertFalse(check.hasFreshDestinationFix(10_000))
        check.observe(fix(11_000, distance = 120.0))
        assertFalse(check.hasFreshDestinationFix(11_000))
    }

    private fun fix(
        at: Long, distance: Double = 80.0, accuracy: Float = 10f, speed: Double? = null,
        altitude: Double? = null, verticalError: Float? = null,
    ) = ArrivalCheck.Fix(at, RouteNavigator.LatLngPoint(19.0, 73.0), distance, accuracy, speed, altitude, verticalError)
}
