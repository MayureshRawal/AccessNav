package com.mayureshraval.accessnav.nav

/** Line geometry from downloaded Mapbox vector tiles, in normalized Mercator coordinates. */
internal object RegionRoads {
    private val otherTransport = setOf("rail", "transit", "ferry", "aerialway", "pier")

    data class Road(val points: List<Pair<Double, Double>>, val priority: Int, val label: String, val labelOnly: Boolean)

    fun extract(bytes: ByteArray, z: Int, x: Int, y: Int, emit: (Road) -> Unit) {
        val span = (1 shl z).toDouble()
        RegionPlaces.Reader(bytes).fields tile@{ tag, layer, _ ->
            if (tag != 3 || layer == null) return@tile
            var name = ""
            var extent = 4096
            val features = mutableListOf<RegionPlaces.Reader>()
            val keys = mutableListOf<String>()
            val values = mutableListOf<String>()
            layer.fields { field, data, number ->
                when (field) {
                    1 -> name = data!!.text()
                    2 -> features.add(data!!)
                    3 -> keys.add(data!!.text())
                    4 -> {
                        var value = ""
                        data!!.fields { key, text, _ -> if (key == 1) value = text!!.text() }
                        values.add(value)
                    }
                    5 -> extent = number
                }
            }
            val labels = name == "transportation_name"
            if ((!labels && name != "transportation") || extent <= 0) return@tile
            for (feature in features) {
                var geometry: RegionPlaces.Reader? = null
                var type = 0
                var roadClass = ""
                var localName = ""
                var englishName = ""
                var reference = ""
                feature.fields { field, data, number ->
                    if (field == 2 && data != null) while (data.at < data.end) {
                        val key = keys.getOrNull(data.number())
                        val value = values.getOrNull(data.number()).orEmpty()
                        when (key) {
                            "class" -> roadClass = value
                            "name" -> localName = value
                            "name:en" -> englishName = value
                            "ref" -> reference = value
                        }
                    }
                    if (field == 3) type = number
                    if (field == 4) geometry = data
                }
                val path = geometry ?: continue
                if (type != 2 || roadClass in otherTransport) continue
                val priority = when (roadClass) {
                    "motorway", "trunk", "primary" -> 2
                    "secondary", "tertiary" -> 1
                    else -> 0
                }
                val label = englishName.ifBlank { localName.ifBlank { reference } }
                if (labels && label.isBlank()) continue
                if (z < 11 && priority < 2 || z < 13 && priority == 0) continue
                var dx = 0
                var dy = 0
                var points = mutableListOf<Pair<Double, Double>>()
                while (path.at < path.end) {
                    val command = path.number()
                    val id = command and 7
                    val count = command ushr 3
                    require(id == 1 || id == 2)
                    require(count in 1..(path.end - path.at) / 2)
                    repeat(count) {
                        dx += path.signed()
                        dy += path.signed()
                        if (id == 1 && points.isNotEmpty()) {
                            if (points.size > 1) emit(Road(points, priority, label, labels))
                            points = mutableListOf()
                        }
                        points.add((x + dx.toDouble() / extent) / span to (y + dy.toDouble() / extent) / span)
                    }
                }
                if (points.size > 1) emit(Road(points, priority, label, labels))
            }
        }
    }
}
