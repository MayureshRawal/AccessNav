package com.mayureshraval.accessnav.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalRerouteLogicTest {

    @Test fun ignoresFirstReadingMissingValuesAndSmallDistanceNoise() {
        assertFalse(ExternalRerouteLogic.isSignificantIncrease(null, 4_000))
        assertFalse(ExternalRerouteLogic.isSignificantIncrease(4_000, null))
        assertFalse(ExternalRerouteLogic.isSignificantIncrease(0, 4_000))
        assertFalse(ExternalRerouteLogic.isSignificantIncrease(4_000, 4_350))
        assertFalse(ExternalRerouteLogic.isSignificantIncrease(4_000, 3_200))
    }

    @Test fun detectsMeaningfulIncreaseInRemainingDistance() {
        assertTrue(ExternalRerouteLogic.isSignificantIncrease(4_000, 4_700))
        assertTrue(ExternalRerouteLogic.isSignificantIncrease(10_000, 12_000))
    }

    @Test fun requiresAProportionallyLargerIncreaseOnLongRoutes() {
        assertFalse(ExternalRerouteLogic.isSignificantIncrease(20_000, 22_000))
        assertTrue(ExternalRerouteLogic.isSignificantIncrease(20_000, 23_100))
    }

    @Test fun choosesFastestRouteAmongDistanceCompatibleAlternatives() {
        val routes = listOf(
            ExternalRerouteLogic.RouteMetric(distanceMeters = 8_000, durationSeconds = 900),
            ExternalRerouteLogic.RouteMetric(distanceMeters = 5_200, durationSeconds = 700),
            ExternalRerouteLogic.RouteMetric(distanceMeters = 5_050, durationSeconds = 650),
        )
        assertEquals(2, ExternalRerouteLogic.fastestCompatibleRouteIndex(routes, googleRemainingMeters = 5_100))
    }

    @Test fun rejectsRoutesThatDoNotMatchGoogleRemainingDistance() {
        val routes = listOf(
            ExternalRerouteLogic.RouteMetric(distanceMeters = 12_000, durationSeconds = 600),
            ExternalRerouteLogic.RouteMetric(distanceMeters = 15_000, durationSeconds = 700),
        )
        assertNull(ExternalRerouteLogic.fastestCompatibleRouteIndex(routes, googleRemainingMeters = 5_000))
    }

    @Test fun picksFastestRouteWhenGoogleDistanceIsUnavailable() {
        val routes = listOf(
            ExternalRerouteLogic.RouteMetric(distanceMeters = 8_000, durationSeconds = 900),
            ExternalRerouteLogic.RouteMetric(distanceMeters = 5_200, durationSeconds = 700),
        )
        assertEquals(1, ExternalRerouteLogic.fastestCompatibleRouteIndex(routes, googleRemainingMeters = null))
    }
}
