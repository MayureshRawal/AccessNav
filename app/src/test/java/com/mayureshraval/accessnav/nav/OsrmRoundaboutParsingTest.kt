package com.mayureshraval.accessnav.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OsrmRoundaboutParsingTest {
    @Test
    fun roundaboutExitOrdinalIsPreservedFromOsrmManeuver() {
        val json = """
            {
              "code": "Ok",
              "routes": [{
                "distance": 2400,
                "duration": 300,
                "geometry": "_p~iF~ps|U_ulLnnqC",
                "legs": [{
                  "summary": "Main Road",
                  "steps": [{
                    "distance": 2400,
                    "duration": 300,
                    "name": "Main Road",
                    "geometry": "_p~iF~ps|U_ulLnnqC",
                    "maneuver": {
                      "type": "roundabout",
                      "modifier": "right",
                      "exit": 3,
                      "location": [-120.2, 38.5]
                    }
                  }]
                }]
              }]
            }
        """.trimIndent()

        val routes = OsrmRouter.parseResponse(json, travelMode = 0)
        assertEquals(1, routes.size)
        assertEquals(1, routes.first().steps.size)
        val step = routes.first().steps.first()
        assertEquals("ROUNDABOUT_RIGHT", step.maneuver)
        assertEquals(3, step.roundaboutExitOrdinal)
        assertTrue(step.instruction.contains("exit 3", ignoreCase = true))
    }

    @Test
    fun roundaboutWithoutExitOrdinalDoesNotInventOne() {
        val json = """
            {
              "code": "Ok",
              "routes": [{
                "distance": 2400,
                "duration": 300,
                "geometry": "_p~iF~ps|U_ulLnnqC",
                "legs": [{
                  "steps": [{
                    "distance": 2400,
                    "duration": 300,
                    "geometry": "_p~iF~ps|U_ulLnnqC",
                    "maneuver": {
                      "type": "rotary",
                      "modifier": "left",
                      "location": [-120.2, 38.5]
                    }
                  }]
                }]
              }]
            }
        """.trimIndent()

        val step = OsrmRouter.parseResponse(json, travelMode = 0).first().steps.first()
        assertEquals(null, step.roundaboutExitOrdinal)
        assertEquals("ROUNDABOUT_LEFT", step.maneuver)
    }
}
