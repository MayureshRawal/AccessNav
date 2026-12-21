package com.mayureshraval.accessnav.ui

import com.mayureshraval.accessnav.protocol.ClusterIcon
import com.mayureshraval.accessnav.util.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

class TurnArtAndMapsTest {

    @Test fun activeNavigationShowsHoursAndMinutes() {
        assertEquals("2 h 11 min", MapsScreen.formatNavigationDuration(131 * 60))
        assertEquals("38 min", MapsScreen.formatNavigationDuration(38 * 60))
        assertEquals("1 min", MapsScreen.formatNavigationDuration(30))
    }

    @Test fun icon38IsNamedTakeLeftRamp() {
        assertEquals("Take Left Ramp", ClusterIcon.TAKE_RAMP.label)
    }

    @Test fun accessCustomShapesMatchSideAndType() {
        assertEquals(TurnArt.Shape.SHARP, TurnArt.of(ClusterIcon.SHARP_LEFT).shape)
        assertTrue(TurnArt.of(ClusterIcon.SHARP_LEFT).mirrored)
        assertEquals(TurnArt.Shape.RAMP, TurnArt.of(ClusterIcon.TAKE_RAMP).shape)
        assertTrue(TurnArt.of(ClusterIcon.TAKE_RAMP).mirrored)
        assertEquals(TurnArt.Shape.RAMP, TurnArt.of(ClusterIcon.OFF_RAMP_RIGHT).shape)
        assertTrue(!TurnArt.of(ClusterIcon.OFF_RAMP_RIGHT).mirrored)
        assertEquals(TurnArt.Shape.BRANCH, TurnArt.of(ClusterIcon.BRANCH_LEFT).shape)
        assertEquals(TurnArt.Shape.END_OF_ROAD, TurnArt.of(ClusterIcon.END_OF_ROAD_RIGHT).shape)
        assertEquals(TurnArt.Shape.KEEP, TurnArt.of(ClusterIcon.KEEP_LEFT).shape)
        assertEquals(TurnArt.Shape.FORK_SHARP, TurnArt.of(ClusterIcon.FORK_SHARP_LEFT).shape)
        assertEquals(TurnArt.Shape.BEAR, TurnArt.of(ClusterIcon.BEAR_RIGHT).shape)
        assertEquals(TurnArt.Shape.CONTINUE_STRAIGHT, TurnArt.of(ClusterIcon.CONTINUE_STRAIGHT).shape)
        assertEquals(TurnArt.Shape.CURVE_SHARP, TurnArt.of(ClusterIcon.CURVE_SHARP_LEFT).shape)
        assertEquals(TurnArt.Shape.CURVE, TurnArt.of(ClusterIcon.CURVE_RIGHT).shape)
        assertTrue(TurnArt.of(ClusterIcon.ENTER_ROUNDABOUT).roundaboutEnterOnly)
    }

    @Test fun decodesGoogleEncodedPolyline() {
        // Canonical Google polyline sample: "_p~iF~ps|U_ulLnnqC_mqNvxq`@"
        val pts = MapsScreen.decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@")
        assertEquals(3, pts.size)
        assertEquals(38.5, pts[0].latitude, 0.001)
        assertEquals(-120.2, pts[0].longitude, 0.001)
        assertEquals(43.252, pts[2].latitude, 0.001)
        assertEquals(-126.453, pts[2].longitude, 0.001)
    }

    @Test fun formatsCompactEtaLineCleanly() {
        assertEquals(
            "24 min · 8.5 km · ETA 9:30 PM",
            MapsScreen.formatCompactEtaLine(24 * 60, 8500.0, "9:30 PM"),
        )
        assertEquals(
            "2h 29m · 89.0 km · ETA 11:45 PM",
            MapsScreen.formatCompactEtaLine((2 * 60 + 29) * 60, 89_000.0, "11:45 PM"),
        )
        assertEquals(
            "350 m · ETA 6:10 PM",
            MapsScreen.formatCompactEtaLine(null, 350.0, "6:10 PM"),
        )
        assertNull(MapsScreen.formatCompactEtaLine(null, null, null))
    }

    @Test fun normalizesCompassHeadingAndVoiceIcons() {
        assertEquals(0f, MapsScreen.normalizeHeadingDeg(360f), 0.001f)
        assertEquals(270f, MapsScreen.normalizeHeadingDeg(-90f), 0.001f)
        assertEquals(0f, MapsScreen.normalizeHeadingDeg(Float.NaN), 0.001f)
        assertEquals("🔇", MapsScreen.voiceModeShortIcon(Prefs.VOICE_MUTE))
        assertEquals("🔔", MapsScreen.voiceModeShortIcon(Prefs.VOICE_ALERTS))
        assertEquals("🔊", MapsScreen.voiceModeShortIcon(Prefs.VOICE_ALL))
    }

    @Test fun mapsTravelModesToIconsLabelsAndGmapsParams() {
        assertEquals("🏍", MapsScreen.travelModeIcon(Prefs.TRAVEL_BIKE))
        assertEquals("🚗", MapsScreen.travelModeIcon(Prefs.TRAVEL_CAR))
        assertEquals("🚶", MapsScreen.travelModeIcon(Prefs.TRAVEL_WALK))

        assertEquals("two-wheeler", MapsScreen.travelModeGmapsQueryParam(Prefs.TRAVEL_BIKE))
        assertEquals("driving", MapsScreen.travelModeGmapsQueryParam(Prefs.TRAVEL_CAR))
        assertEquals("walking", MapsScreen.travelModeGmapsQueryParam(Prefs.TRAVEL_WALK))

        assertEquals("Car", MapsScreen.travelModeShortLabel(Prefs.TRAVEL_CAR))
        assertEquals("Walk", MapsScreen.travelModeShortLabel(Prefs.TRAVEL_WALK))
        assertEquals(5.0, MapsScreen.travelModeSpeedKmh(Prefs.TRAVEL_WALK), 0.01)

        val etaText = MapsScreen.formatRecommendationEta(
            distanceMeters = 8_800,
            travelMode = Prefs.TRAVEL_BIKE,
            is24Hour = false,
            now = LocalTime.of(12, 0),
        )!!
        assertTrue(etaText.contains("8.8 km"))
        assertTrue(etaText.contains("ETA 12:"))
        assertNull(MapsScreen.formatRecommendationEta(null, Prefs.TRAVEL_BIKE, false))
    }

    @Test fun externalMapsUrlPreservesPlaceIdAndNamedQuery() {
        val stationPoint = MapsScreen.GeoPoint(18.7481, 73.4090)
        val withPlaceId = MapsScreen.buildExternalMapsUrl(
            dest = stationPoint,
            label = "Lonavala Railway Station",
            placeId = "ChIJabc123Station",
            queryText = "Lonavala Railway Station, Lonavala, Maharashtra",
            travelMode = Prefs.TRAVEL_BIKE,
        )
        assertTrue(withPlaceId.contains("destination_place_id=ChIJabc123Station"))
        assertTrue(withPlaceId.contains("destination=Lonavala+Railway+Station"))
        assertTrue(withPlaceId.contains("travelmode=two-wheeler"))
        assertTrue(withPlaceId.contains("dir_action=navigate"))

        val offlineNamed = MapsScreen.buildExternalMapsUrl(
            dest = stationPoint,
            label = "Lonavala railway station",
            placeId = null,
            queryText = "Lonavala railway station, Lonavala",
            travelMode = Prefs.TRAVEL_CAR,
        )
        assertTrue(offlineNamed.contains("destination=Lonavala+railway+station"))
        assertTrue(!offlineNamed.contains("18.7481"))
        assertTrue(offlineNamed.contains("travelmode=driving"))

        val pinned = MapsScreen.buildExternalMapsUrl(
            dest = stationPoint,
            label = "Pinned Destination",
            placeId = null,
            queryText = null,
            travelMode = Prefs.TRAVEL_WALK,
        )
        assertTrue(pinned.contains("destination=18.7481,73.409"))
        assertTrue(pinned.contains("travelmode=walking"))
    }
}
