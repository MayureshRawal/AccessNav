#!/usr/bin/env python3
"""Build a bridge pack from explicitly tagged OSM ways with original node geometry."""
import gzip
import hashlib
import json
import math
import os
import sys
from collections import defaultdict

import osmium

CENTER_LAT = 19.0760
CENTER_LNG = 72.8777
RADIUS_KM = 150.0
PACK_VERSION = 5

VEHICLE_HIGHWAYS = {
    "motorway", "motorway_link",
    "trunk", "trunk_link",
    "primary", "primary_link",
    "secondary", "secondary_link",
    "tertiary", "tertiary_link",
    "unclassified", "residential", "service", "living_street",
}

ROAD_HALF_WIDTH = {
    "motorway": 9, "motorway_link": 5,
    "trunk": 8, "trunk_link": 5,
    "primary": 7, "primary_link": 5,
    "secondary": 6, "secondary_link": 4,
    "tertiary": 5, "tertiary_link": 4,
    "unclassified": 4, "residential": 4,
}

BRIDGE_VALUES = {
    "yes", "viaduct", "cantilever", "arch", "trestle",
    "cable_stayed", "suspension", "beam", "girder",
    "movable", "bascule", "lift", "swing", "drawbridge", "aqueduct",
}

def dist_m(a, b):
    lat_scale = 111320.0
    lon_scale = 111320.0 * math.cos(math.radians((a[0] + b[0]) * 0.5))
    return math.hypot((b[1] - a[1]) * lon_scale, (b[0] - a[0]) * lat_scale)


def haversine_km(lat1, lng1, lat2, lng2):
    r = 6371.0
    dlat = math.radians(lat2 - lat1)
    dlng = math.radians(lng2 - lng1)
    a = (
        math.sin(dlat / 2) ** 2
        + math.cos(math.radians(lat1))
        * math.cos(math.radians(lat2))
        * math.sin(dlng / 2) ** 2
    )
    return 2 * r * math.asin(min(1.0, math.sqrt(a)))


def bearing_rad(a, b):
    lat_scale = 111320.0
    lon_scale = 111320.0 * math.cos(math.radians((a[0] + b[0]) * 0.5))
    return math.atan2((b[0] - a[0]) * lat_scale, (b[1] - a[1]) * lon_scale)


def compass_deg(a, b):
    """Compass bearing (0 = North, 90 = East)."""
    lat_scale = 111320.0
    lon_scale = 111320.0 * math.cos(math.radians((a[0] + b[0]) * 0.5))
    dx = (b[1] - a[1]) * lon_scale
    dy = (b[0] - a[0]) * lat_scale
    return (math.degrees(math.atan2(dx, dy)) + 360.0) % 360.0


def angle_delta(a, b):
    d = a - b
    while d > math.pi:
        d -= 2 * math.pi
    while d < -math.pi:
        d += 2 * math.pi
    return abs(d)


def seg_intersect_t(a, b, c, d):
    """Return (t_ab, t_cd) in [0,1] if segment ab crosses segment cd, else None."""
    lat0 = (a[0] + b[0] + c[0] + d[0]) * 0.25
    lat_scale = 111320.0
    lon_scale = 111320.0 * math.cos(math.radians(lat0))

    def to_xy(p):
        return ((p[1] - c[1]) * lon_scale, (p[0] - c[0]) * lat_scale)

    ax, ay = to_xy(a)
    bx, by = to_xy(b)
    dx, dy = to_xy(d)
    rx, ry = bx - ax, by - ay
    sx, sy = dx, dy
    denom = rx * sy - ry * sx
    if abs(denom) < 1e-6:
        return None
    qpx, qpy = -ax, -ay
    t = (qpx * sy - qpy * sx) / denom
    u = (qpx * ry - qpy * rx) / denom
    if 0.02 <= t <= 0.98 and 0.0 <= u <= 1.0:
        return (t, u)
    return None


def grid_cell(lat, lng, size=0.004):
    return (int(math.floor(lat / size)), int(math.floor(lng / size)))


class FlyoverHandler(osmium.SimpleHandler):
    def __init__(self):
        super().__init__()
        self.bridges = []
        self.seen_ways = 0

    def way(self, w):
        self.seen_ways += 1
        tags = w.tags
        hw = tags.get("highway", "").strip().lower()
        if hw not in VEHICLE_HIGHWAYS:
            return

        tunnel_val = tags.get("tunnel", "").strip().lower()
        if tunnel_val and tunnel_val != "no":
            return

        name = tags.get("name", "").strip()

        bridge_val = tags.get("bridge", "").strip().lower()
        layer_raw = tags.get("layer", "").strip()
        layer = None
        if layer_raw:
            try:
                layer = int(layer_raw)
            except ValueError:
                layer = None

        if layer is not None and layer < 0:
            return

        if bridge_val not in BRIDGE_VALUES:
            return

        pts = []
        node_ids = []
        for n in w.nodes:
            if not n.location.valid():
                return
            pts.append((n.lat, n.lon))
            node_ids.append(n.ref)
        if len(pts) < 2:
            return

        mid = pts[len(pts) // 2]
        if haversine_km(CENTER_LAT, CENTER_LNG, mid[0], mid[1]) > RADIUS_KM:
            return

        oneway_tag = tags.get("oneway", "").strip().lower()
        junction = tags.get("junction", "").strip().lower()
        if oneway_tag in {"yes", "1", "true", "-1", "reverse"}:
            one_way = True
        elif oneway_tag in {"no", "0", "false"}:
            one_way = False
        else:
            one_way = hw in {"motorway", "motorway_link"} or junction == "roundabout"

        if oneway_tag in {"-1", "reverse"}:
            pts.reverse()
            node_ids.reverse()

        lanes_raw = tags.get("lanes", "").strip()
        try:
            lanes = max(0, min(12, int(lanes_raw)))
        except ValueError:
            lanes = 0

        rec = {
            "id": w.id,
            "pts": pts,
            "nodes": node_ids,
            "name": name,
            "oneWay": one_way,
            "lanes": lanes,
            "layer": layer if layer is not None else 1,
            "crossings": [],
        }

        self.bridges.append(rec)


class GroundCrossingHandler(osmium.SimpleHandler):
    """Pass 2: find every ground vehicle road crossing beneath any kept flyover deck."""
    def __init__(self, decks):
        super().__init__()
        self.decks = decks
        self.deck_cum = []
        self.deck_bounds = []
        self.cell_map = defaultdict(list)

        for i, d in enumerate(decks):
            pts = d["pts"]
            cum = [0.0]
            for k in range(1, len(pts)):
                cum.append(cum[-1] + dist_m(pts[k - 1], pts[k]))
            self.deck_cum.append(cum)
            min_lat = min(p[0] for p in pts) - 0.00025
            max_lat = max(p[0] for p in pts) + 0.00025
            min_lng = min(p[1] for p in pts) - 0.00025
            max_lng = max(p[1] for p in pts) + 0.00025
            self.deck_bounds.append((min_lat, max_lat, min_lng, max_lng))
            c0 = grid_cell(min_lat, min_lng, size=0.002)
            c1 = grid_cell(max_lat, max_lng, size=0.002)
            for cx in range(c0[0], c1[0] + 1):
                for cy in range(c0[1], c1[1] + 1):
                    self.cell_map[(cx, cy)].append(i)

        self.crossings_found = 0
        self.roads = {}

    def way(self, w):
        tags = w.tags
        hw = tags.get("highway", "").strip().lower()
        if hw not in VEHICLE_HIGHWAYS:
            return
        bridge_val = tags.get("bridge", "").strip().lower()
        if bridge_val in BRIDGE_VALUES:
            return
        if tags.get("tunnel", "no").strip().lower() not in {"", "no"}:
            return
        if tags.get("motor_vehicle", tags.get("access", "")).strip().lower() in {"no", "private"}:
            return
        layer_raw = tags.get("layer", "").strip()
        if layer_raw:
            try:
                if int(layer_raw) != 0:
                    return
            except ValueError:
                pass
        if any(not n.location.valid() for n in w.nodes):
            return
        pts = [(n.lat, n.lon) for n in w.nodes]
        if len(pts) < 2:
            return
        w_min_lat = min(p[0] for p in pts)
        w_max_lat = max(p[0] for p in pts)
        w_min_lng = min(p[1] for p in pts)
        w_max_lng = max(p[1] for p in pts)

        cands = set()
        c0 = grid_cell(w_min_lat, w_min_lng, size=0.002)
        c1 = grid_cell(w_max_lat, w_max_lng, size=0.002)
        for cx in range(c0[0], c1[0] + 1):
            for cy in range(c0[1], c1[1] + 1):
                for di in self.cell_map.get((cx, cy), ()):
                    cands.add(di)
        if not cands:
            return

        half_w = ROAD_HALF_WIDTH.get(hw, 5)
        for di in cands:
            bmin_lat, bmax_lat, bmin_lng, bmax_lng = self.deck_bounds[di]
            if w_max_lat < bmin_lat or w_min_lat > bmax_lat or w_max_lng < bmin_lng or w_min_lng > bmax_lng:
                continue
            dpts = self.decks[di]["pts"]
            dcum = self.deck_cum[di]
            total = dcum[-1]
            for s_idx in range(len(dpts) - 1):
                a, b = dpts[s_idx], dpts[s_idx + 1]
                d_ang = bearing_rad(a, b)
                for g_idx in range(len(pts) - 1):
                    c, d = pts[g_idx], pts[g_idx + 1]
                    hit = seg_intersect_t(a, b, c, d)
                    if not hit:
                        continue
                    t_ab = hit[0]
                    g_ang = bearing_rad(c, d)
                    diff = angle_delta(d_ang, g_ang)
                    # Only real crossing streets (not parallel service roads hugging the side)
                    if diff < math.radians(22) or diff > math.radians(158):
                        continue
                    dist_along = dcum[s_idx] + (dcum[s_idx + 1] - dcum[s_idx]) * t_ab
                    # Skip touches right at the start/end abutment tips
                    if dist_along < 12.0 or dist_along > total - 12.0:
                        continue
                    b_deg = round(compass_deg(c, d))
                    self.decks[di]["crossings"].append((dist_along, b_deg, half_w, w.id))
                    if w.id not in self.roads:
                        oneway = tags.get("oneway", "").strip().lower()
                        if oneway in {"-1", "reverse"}:
                            path, directed = pts[::-1], 1
                        else:
                            implied = hw in {"motorway", "motorway_link"} or tags.get("junction") == "roundabout"
                            directed = int(oneway in {"yes", "1", "true"} or (not oneway and implied))
                            path = pts
                        self.roads[w.id] = [w.id, directed, [value for point in path for value in point]]
                    self.crossings_found += 1


def dedup_crossings(decks):
    total_kept = 0
    for d in decks:
        raw = d["crossings"]
        if not raw:
            continue
        raw.sort(key=lambda x: x[0])
        kept = []
        seen = set()
        for crossing in raw:
            distance, _, _, road = crossing
            key = (round(distance), road)
            if key in seen:
                continue
            seen.add(key)
            kept.append(crossing)
        d["crossings"] = kept[:16]
        total_kept += len(d["crossings"])
    return total_kept


def main():
    if len(sys.argv) < 3:
        print("Usage: build_flyover_pack.py <input.osm.pbf> <output.json.gz>", file=sys.stderr)
        sys.exit(2)
    in_path = sys.argv[1]
    out_path = sys.argv[2]

    handler = FlyoverHandler()
    handler.apply_file(in_path, locations=True)
    decks = sorted(handler.bridges, key=lambda deck: deck["id"])
    print(f"Pass 1: scanned={handler.seen_ways}, bridges={len(decks)}")

    cross_handler = GroundCrossingHandler(decks)
    cross_handler.apply_file(in_path, locations=True)
    kept_crossings = dedup_crossings(decks)
    decks_with_crossings = sum(1 for d in decks if d["crossings"])
    print(f"Pass 2: raw_crossings={cross_handler.crossings_found}, dedup_kept={kept_crossings} across {decks_with_crossings} decks")

    compact = []
    for d in decks:
        pts = d["pts"]
        flat = []
        for lat, lng in pts:
            flat.append(lat)
            flat.append(lng)
        entry = {
            "p": flat,
            "id": d["id"],
            "nd": d["nodes"],
            "o": 1 if d["oneWay"] else 0,
            "l": d["lanes"],
            "y": d["layer"],
        }
        if d["name"]:
            entry["n"] = d["name"]
        if d["crossings"]:
            entry["x"] = [list(c) for c in d["crossings"]]
        compact.append(entry)

    payload = {
        "v": PACK_VERSION,
        "source": "osm-bridge-ways",
        "region": "Mumbai + Thane + MMR (150 km)",
        "center": [CENTER_LAT, CENTER_LNG],
        "radiusKm": RADIUS_KM,
        "count": len(compact),
        "decks": compact,
        "roads": [cross_handler.roads[road] for road in sorted(
            {crossing[3] for deck in decks for crossing in deck["crossings"]}
        )],
    }
    raw_bytes = json.dumps(payload, separators=(",", ":")).encode("utf-8")
    os.makedirs(os.path.dirname(os.path.abspath(out_path)), exist_ok=True)
    with open(out_path, "wb") as f:
        f.write(gzip.compress(raw_bytes, compresslevel=9, mtime=0))
    gz_bytes = open(out_path, "rb").read()
    sha256 = hashlib.sha256(gz_bytes).hexdigest()

    meta_path = out_path.replace(".json.gz", ".meta.json")
    meta = {
        "version": PACK_VERSION,
        "region": payload["region"],
        "center": payload["center"],
        "radiusKm": RADIUS_KM,
        "count": len(compact),
        "rawBytes": len(raw_bytes),
        "gzBytes": len(gz_bytes),
        "sha256": sha256,
        "fileName": os.path.basename(out_path),
    }
    with open(meta_path, "w", encoding="utf-8") as mf:
        json.dump(meta, mf, indent=2)

    print(f"Wrote {out_path}: {len(compact)} decks, raw={len(raw_bytes)/1024:.1f}KB, gz={len(gz_bytes)/1024:.1f}KB, sha256={sha256[:16]}...")


if __name__ == "__main__":
    main()
