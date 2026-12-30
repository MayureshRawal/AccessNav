#!/usr/bin/env bash
# AAPT strips .gz from asset names and inflates their contents before packaging.
set -euo pipefail
apk=${1:?Expected an APK path}
for path in libre/maplibre-gl.css libre/maplibre-gl.js; do
  cmp <(unzip -p "$apk" "assets/$path") <(gzip -dc "app/src/main/assets/$path.gz")
done
for path in libre/region.html libre/region.js libre/coverage.js libre/flyover_mesh.js flyover_viaduct.js maplibre_3d.html; do
  cmp <(unzip -p "$apk" "assets/$path") "app/src/main/assets/$path"
done
deck=mumbai_thane_150km_v5.json
cmp <(unzip -p "$apk" "assets/$deck") <(gzip -dc "data/flyovers/$deck.gz")
echo 'Offline MapLibre resources and flyover pack verified'
