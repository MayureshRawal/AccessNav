package com.mayureshraval.accessnav.trips

import java.io.Writer

internal object RouteKml {
    fun write(out: Writer, title: String, rides: Sequence<Pair<String, List<RoutePoint>>>): Boolean {
        out.write("""<?xml version="1.0" encoding="UTF-8"?><kml xmlns="http://www.opengis.net/kml/2.2"><Document><name>""")
        out.write(escape(title))
        out.write("</name>")
        var hasRoutes = false
        for ((label, route) in rides) {
            val points = route.filter { it.lat in -90.0..90.0 && it.lng in -180.0..180.0 }
            if (points.size < 2) continue
            out.write("<Placemark><name>${escape(label)}</name><LineString><tessellate>1</tessellate><coordinates>\n")
            for (point in points) out.write("${point.lng},${point.lat}\n")
            out.write("</coordinates></LineString></Placemark>")
            hasRoutes = true
        }
        out.write("</Document></kml>")
        return hasRoutes
    }

    private fun escape(text: String) = text.filter { it >= ' ' || it in "\t\r\n" }
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
