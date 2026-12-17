package com.mayureshraval.accessnav.nav

import com.mayureshraval.accessnav.nav.BikeRestrictions.Point
import com.mayureshraval.accessnav.nav.BikeRestrictions.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BikeRestrictionsTest {

    // Straight north-south route, ~100 m between points.
    private val route = (0..39).map { Point(18.75 + it * 0.0009, 73.40) }
    private val expresswayWay = BikeRestrictions.RestrictedWay(
        Rule(BikeRestrictions.KIND_EXPRESSWAY, confirmed = true),
        "Mumbai-Pune Expressway",
        (15..30).map { Point(18.75 + it * 0.0009, 73.40) },
    )

    @Test fun motorwayIsFlaggedButNotConfirmed() {
        assertEquals(Rule("expressway", false), BikeRestrictions.classify(mapOf("highway" to "motorway")))
    }

    @Test fun explicitMotorcycleAllowedWins() {
        assertNull(BikeRestrictions.classify(mapOf("highway" to "motorway", "motorcycle" to "yes")))
    }

    @Test fun bridgeWithMotorcycleNoIsConfirmed() {
        val tags = mapOf("highway" to "primary", "bridge" to "yes", "motorcycle" to "no")
        assertEquals(Rule("bridge", true), BikeRestrictions.classify(tags))
    }

    @Test fun plainBridgeAndServiceRoadAreNotFlagged() {
        assertNull(BikeRestrictions.classify(mapOf("highway" to "primary", "bridge" to "yes")))
        assertNull(BikeRestrictions.classify(mapOf("highway" to "tertiary", "name" to "Expressway Service Road")))
        assertNull(BikeRestrictions.classify(mapOf("highway" to "primary", "name" to "Western Express Highway")))
    }

    @Test fun seaLinkIsFlaggedByName() {
        val tags = mapOf("highway" to "trunk", "name" to "Bandra Worli Sea Link")
        assertEquals(Rule("expressway", false), BikeRestrictions.classify(tags))
    }

    @Test fun routeSegmentsOnRestrictedWayBecomeOneSpan() {
        val spans = BikeRestrictions.spansFor(route, listOf(expresswayWay))
        assertEquals(1, spans.size)
        assertTrue(spans[0].start in 14..15)
        assertTrue(spans[0].end in 29..30)
        assertTrue(spans[0].confirmed)
        assertTrue(spans[0].lengthM > 1_400.0)
    }

    @Test fun parallelRoadFarFromRestrictedWayIsNotFlagged() {
        val offset = route.map { Point(it.lat, it.lng + 0.0004) } // ~42 m east
        assertTrue(BikeRestrictions.spansFor(offset, listOf(expresswayWay)).isEmpty())
    }

    @Test fun warnsWithinSixHundredMetresOnly() {
        val spans = BikeRestrictions.spansFor(route, listOf(expresswayWay))
        assertNull(BikeRestrictions.nextAhead(spans, route, 0, route[0]))
        val hit = BikeRestrictions.nextAhead(spans, route, 10, route[10])
        assertNotNull(hit)
        assertFalse(hit!!.inside)
        assertTrue(hit.distanceM in 450.0..600.0)
    }

    @Test fun insideAndPassedStretches() {
        val spans = BikeRestrictions.spansFor(route, listOf(expresswayWay))
        assertTrue(BikeRestrictions.nextAhead(spans, route, 20, route[20])!!.inside)
        assertNull(BikeRestrictions.nextAhead(spans, route, 35, route[35]))
    }

    @Test fun eachStretchIsAnnouncedOnce() {
        val spans = BikeRestrictions.spansFor(route, listOf(expresswayWay))
        val hit = BikeRestrictions.nextAhead(spans, route, 10, route[10])!!
        val tracker = BikeRestrictions.Tracker()
        assertTrue(tracker.shouldWarn(hit))
        assertFalse(tracker.shouldWarn(hit))
        tracker.reset()
        assertTrue(tracker.shouldWarn(hit))
    }

    @Test fun warningTextIsClearAndHonestAboutCertainty() {
        val confirmed = BikeRestrictions.Span(5, 9, "bridge", true, "", 800.0)
        val inferred = BikeRestrictions.Span(5, 9, "expressway", false, "", 800.0)
        assertEquals(
            "In 600 metres: a flyover or bridge where bikes are not allowed. Avoid taking it.",
            BikeRestrictions.warningText(BikeRestrictions.Hit(confirmed, 610.0, inside = false)),
        )
        assertEquals(
            "In 450 metres: an expressway or highway where bikes may not be allowed. Avoid taking it.",
            BikeRestrictions.warningText(BikeRestrictions.Hit(inferred, 440.0, inside = false)),
        )
        assertEquals("Bikes not allowed · 0.8 km", BikeRestrictions.routeLabel(listOf(confirmed)))
    }
}
