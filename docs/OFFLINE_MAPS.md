# Offline maps

In Maps, open Layers → Manage offline maps. Choose a radius, resize the custom rectangle or select a saved route and a buffer. Measure the area on Wi-Fi before confirming. Estimates sample compressed tiles and can understate the final size in dense areas. The local place index also takes space. To cover a large metro area, save smaller, individually chosen areas. For a long ride, a narrow route corridor saves space.

For a first offline test, download a 5 km region around your position. Wait for verification. Use Force offline or turn off both mobile data and Wi-Fi. Open Maps and check the GPS and coverage indicators. View coverage fits the saved areas. Hide coverage returns to the previous view. Turn Force offline off to resume automatic switching. An explicit Minimal HUD choice takes priority.

## Data and limitations

* MapLibre GL JS runs inside the Android WebView. The app bundles the renderer and serves saved resources through the same map view. Light and dark share OpenMapTiles vector data through zoom 14. Zooming to 20 scales that data. The local font ranges include Latin and Devanagari. Other scripts may have missing glyphs.
* [OpenFreeMap terms](https://openfreemap.org/tos/) govern downloads from the public service. The downloader uses one connection and limits each region to 3,000 tiles and 50 MB. Matching tiles from the same source version can share storage. A partially downloaded area stays staged until verified. Older street and imagery caches remain a fallback when no vector regions exist. Download those areas again for vector styling and search.
* The Mumbai–Thane 3D deck pack ships with the app. Detailed elevated roads elsewhere depend on available geometry. Buildings and heights depend on source data. There is no offline terrain model.
* [Google Maps Platform terms](https://cloud.google.com/maps-platform/terms/maps-service-terms) and [Maps JS policies](https://developers.google.com/maps/documentation/javascript/policies) restrict storage and display of Google content. Google offline areas stay in Google Maps. The active route cache accepts OSM routes only. Unmarked legacy snapshots are ignored. Google route geometry cannot follow a rider onto the local MapLibre layer. Plan with MapLibre while connected for saved guidance.
* The [Esri World Imagery service](https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer?f=json) reports exportTilesAllowed=false. Satellite stays online. Offline imagery requires an independently licensed source with explicit download rights and street-level resolution.

## Engineering choices

A directory of compressed resources allows incremental recovery, regional replacement and hard-link sharing on Android. MBTiles could reduce file counts with SQLite but would need an additional shared resource and reference scheme. PMTiles works well for reading immutable regional archives. Incremental downloads and updates would need an archive builder or a provider publishing suitable extracts. Protomaps would also require matching source layers and styles.

The local search index reads named places and selected amenities from vector tiles. Display vectors lack the full routable topology, access rules and turn restrictions needed to calculate safe routes. A future Android pilot could use BRouter regional segments with validated motorbike, car and foot profiles. GraphHopper would need a compatible Android runtime and prebuilt graphs. Valhalla would require native integration and separate routing tiles. All three require graph updates, storage forecasts and route quality tests. Current offline guidance uses saved routes. New routes, rerouting and live traffic require a connection.
