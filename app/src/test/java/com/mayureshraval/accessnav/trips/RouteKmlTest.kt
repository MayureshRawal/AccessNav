package com.mayureshraval.accessnav.trips

import java.io.StringReader
import java.io.StringWriter
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.xml.sax.InputSource

class RouteKmlTest {
    @Test fun writesSeparateNamedTracesInLongitudeLatitudeOrder() {
        val out = StringWriter()
        val first = listOf(RoutePoint(19.0, 73.0, 1L, 10), RoutePoint(19.1, 73.1, 2L, 20))
        val second = listOf(RoutePoint(20.0, 74.0, 3L, 30), RoutePoint(20.1, 74.1, 4L, 40))
        assertTrue(RouteKml.write(out, "Rides", sequenceOf("A & B <ride>" to first, "Second" to second, "Missing" to emptyList())))
        val xml = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(InputSource(StringReader(out.toString())))
        assertEquals(2, xml.getElementsByTagName("Placemark").length)
        assertEquals("A & B <ride>", xml.getElementsByTagName("name").item(1).textContent)
        assertEquals("73.0,19.0\n73.1,19.1", xml.getElementsByTagName("coordinates").item(0).textContent.trim())
        assertEquals("74.0,20.0\n74.1,20.1", xml.getElementsByTagName("coordinates").item(1).textContent.trim())
    }
}
