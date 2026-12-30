package com.mayureshraval.accessnav.nav

/** Line geometry from downloaded Mapbox vector tiles, in normalized Mercator coordinates. */
internal object RegionRoads {
    fun extract(bytes: ByteArray, z: Int, x: Int, y: Int, emit: (List<Pair<Double, Double>>) -> Unit) {
        val span = (1 shl z).toDouble()
        RegionPlaces.Reader(bytes).fields tile@{ tag, layer, _ ->
            if (tag != 3 || layer == null) return@tile
            var name = ""
            var extent = 4096
            val features = mutableListOf<RegionPlaces.Reader>()
            layer.fields { field, data, number ->
                when (field) {
                    1 -> name = data!!.text()
                    2 -> features.add(data!!)
                    5 -> extent = number
                }
            }
            if (name != "transportation" || extent <= 0) return@tile
            for (feature in features) {
                var geometry: RegionPlaces.Reader? = null
                var type = 0
                feature.fields { field, data, number ->
                    if (field == 3) type = number
                    if (field == 4) geometry = data
                }
                val path = geometry ?: continue
                if (type != 2) continue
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
                            if (points.size > 1) emit(points)
                            points = mutableListOf()
                        }
                        points.add((x + dx.toDouble() / extent) / span to (y + dy.toDouble() / extent) / span)
                    }
                }
                if (points.size > 1) emit(points)
            }
        }
    }
}
