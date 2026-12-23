#!/usr/bin/env python3
"""Build a compact pre-stitched 3D flyover pack from an OSM PBF extract.

Usage:
    python3 scripts/build_flyover_pack.py /tmp/western-zone.osm.pbf \
        app/src/main/assets/flyovers_mumbai_150km.json.gz
"""
import gzip
import json
import math
import re
import sys
from collections import defaultdict

import osmium

CENTER_LAT = 19.0760
CENTER_LNG = 72.8777
RADIUS_KM = 150.0

VEHICLE_HIGHWAYS = {
    "motorway", "motorway_link",
    "trunk", "trunk_link",
    "primary", "primary_link",
    "secondary", "secondary_link",
    "tertiary", "tertiary_link",
    "unclassified", "residential",
}

BRIDGE_VALUES = {
    "yes", "viaduct", "cantilever", "arch", "trestle",
    "cable_stayed", "suspension", "beam", "girder",
    "movable", "bascule", "lift", "swing", "drawbridge",
}

FLYOVER_NAME_RE = re.compile(r"\b(?:fly[ -]?over|overpass|viaduct)\b", re.IGNORECASE)
REJECT_NAME_RE = re.compile(
    r"\b(?:service|underpass|subway|foot\s?over|fob|skywalk|pedestrian)\b",
    re.IGNORECASE,
)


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


def angle_delta(a, b):
    d = a - b
    while d > math.pi:
        d -= 2 * math.pi
    while d < -math.pi:
        d += 2 * math.pi
    return abs(d)


def signed_angle_delta(a, b):
    d = b - a
    while d > math.pi:
        d -= 2 * math.pi
    while d < -math.pi:
        d += 2 * math.pi
    return d


def seg_dist_m(p, a, b):
    lat_scale = 111320.0
    lon_scale = 111320.0 * math.cos(math.radians(p[0]))
    ax = (a[1] - p[1]) * lon_scale
    ay = (a[0] - p[0]) * lat_scale
    bx = (b[1] - p[1]) * lon_scale
    by = (b[0] - p[0]) * lat_scale
    dx = bx - ax
    dy = by - ay
    len_sq = dx * dx + dy * dy
    if len_sq < 1e-6:
        return math.hypot(ax, ay)
    t = max(0.0, min(1.0, -(ax * dx + ay * dy) / len_sq))
    return math.hypot(ax + t * dx, ay + t * dy)


def simplify_rdp(pts, tol_m):
    if len(pts) < 3:
        return pts
    keep = [False] * len(pts)
    keep[0] = True
    keep[-1] = True
    stack = [(0, len(pts) - 1)]
    while stack:
        s, e = stack.pop()
        max_d = tol_m
        idx = -1
        for i in range(s + 1, e):
            d = seg_dist_m(pts[i], pts[s], pts[e])
            if d > max_d:
                max_d = d
                idx = i
        if idx >= 0:
            keep[idx] = True
            stack.append((s, idx))
            stack.append((idx, e))
    return [pts[i] for i, k in enumerate(keep) if k]


def polyline_length_m(pts):
    return sum(dist_m(pts[i - 1], pts[i]) for i in range(1, len(pts)))


def classify_shape(pts, junction):
    if junction == "roundabout":
        return "roundabout"
    if len(pts) >= 6 and dist_m(pts[0], pts[-1]) <= 22.0:
        return "roundabout"
    total_signed = 0.0
    prev_ang = None
    for i in range(1, len(pts)):
        if dist_m(pts[i - 1], pts[i]) < 2.5:
            continue
        ang = bearing_rad(pts[i - 1], pts[i])
        if prev_ang is not None:
            total_signed += signed_angle_delta(prev_ang, ang)
        prev_ang = ang
    abs_net = abs(total_signed)
    if abs_net >= math.radians(135):
        return "u_turn"
    if abs_net >= math.radians(26):
        return "left_turn" if total_signed > 0 else "right_turn"
    return "straight"


class FlyoverHandler(osmium.SimpleHandler):
    def __init__(self):
        super().__init__()
        self.decks = []
        self.seen_ways = 0
        self.skipped_short = 0

    def way(self, w):
        self.seen_ways += 1
        tags = w.tags
        hw = tags.get("highway", "").strip().lower()
        if hw not in VEHICLE_HIGHWAYS:
            return

        bridge_val = tags.get("bridge", "").strip().lower()
        if bridge_val == "no":
            return
        tunnel_val = tags.get("tunnel", "").strip().lower()
        if tunnel_val and tunnel_val != "no":
            return

        name = tags.get("name", "").strip()
        if name and REJECT_NAME_RE.search(name):
            return

        layer_raw = tags.get("layer", "").strip()
        layer = None
        if layer_raw:
            try:
                layer = int(layer_raw)
            except ValueError:
                layer = None

        is_bridge = bridge_val in BRIDGE_VALUES
        named_flyover = bool(name and FLYOVER_NAME_RE.search(name))

        # Never mistake ground/underpass roads beneath flyovers for flyovers
        if layer is not None and layer < 0:
            return
        if layer == 0 and not is_bridge:
            return
        if not is_bridge and not named_flyover:
            return

        pts = []
        for n in w.nodes:
            if n.location.valid():
                pts.append((n.lat, n.lon))
        if len(pts) < 2:
            return

        mid = pts[len(pts) // 2]
        if haversine_km(CENTER_LAT, CENTER_LNG, mid[0], mid[1]) > RADIUS_KM:
            return

        # Filter tiny drain culverts that are not actual flyovers
        length = polyline_length_m(pts)
        if length < (20.0 if named_flyover else 34.0):
            self.skipped_short += 1
            return

        oneway_tag = tags.get("oneway", "").strip().lower()
        junction = tags.get("junction", "").strip().lower()
        if oneway_tag in {"yes", "1", "true", "-1", "reverse"}:
            one_way = True
        elif oneway_tag in {"no", "0", "false"}:
            one_way = False
        else:
            one_way = hw.endswith("_link") or junction == "roundabout"

        if oneway_tag in {"-1", "reverse"}:
            pts.reverse()

        lanes_raw = tags.get("lanes", "").strip()
        try:
            lanes = max(0, min(12, int(lanes_raw)))
        except ValueError:
            lanes = 0

        self.decks.append({
            "pts": pts,
            "name": name,
            "oneWay": one_way,
            "lanes": lanes,
            "layer": layer if layer is not None and layer > 0 else 1,
            "junction": junction,
            "cs": 0,
            "ce": 0,
        })


def grid_cell(pt, size=0.0015):
    return (int(math.floor(pt[0] / size)), int(math.floor(pt[1] / size)))


def stitch_decks(decks):
    # Index start & end points for fast O(N) chain stitching
    join_dist_m = 16.0
    max_angle = math.radians(40.0)
    used = [False] * len(decks)

    starts = defaultdict(list)
    ends = defaultdict(list)
    for i, d in enumerate(decks):
        starts[grid_cell(d["pts"][0])].append(i)
        ends[grid_cell(d["pts"][-1])].append(i)

    def tail_ang(pts):
        return bearing_rad(pts[max(0, len(pts) - 2)], pts[-1])

    def head_ang(pts):
        return bearing_rad(pts[0], pts[min(len(pts) - 1, 1)])

    def neighbors(cell):
        cx, cy = cell
        for dx in (-1, 0, 1):
            for dy in (-1, 0, 1):
                yield (cx + dx, cy + dy)

    merged = []
    for i in range(len(decks)):
        if used[i]:
            continue
        used[i] = True
        cur = {
            "pts": list(decks[i]["pts"]),
            "name": decks[i]["name"],
            "oneWay": decks[i]["oneWay"],
            "lanes": decks[i]["lanes"],
            "layer": decks[i]["layer"],
            "junction": decks[i]["junction"],
            "cs": 0,
            "ce": 0,
        }
        changed = True
        while changed:
            changed = False
            # Try appending forward
            c_end = cur["pts"][-1]
            c_end_ang = tail_ang(cur["pts"])
            best_j = -1
            best_score = 1e9
            for nb in neighbors(grid_cell(c_end)):
                for j in starts.get(nb, ()):
                    if used[j]:
                        continue
                    cand = decks[j]
                    if cand["oneWay"] != cur["oneWay"] or cand["layer"] != cur["layer"]:
                        continue
                    gap = dist_m(c_end, cand["pts"][0])
                    if gap > join_dist_m:
                        continue
                    if angle_delta(c_end_ang, head_ang(cand["pts"])) > max_angle:
                        continue
                    name_penalty = 0.0 if (not cur["name"] or not cand["name"] or cur["name"] == cand["name"]) else 8.0
                    score = gap + name_penalty
                    if score < best_score:
                        best_score = score
                        best_j = j
            if best_j >= 0:
                cand = decks[best_j]
                skip = 1 if dist_m(c_end, cand["pts"][0]) < 2.0 else 0
                cur["pts"].extend(cand["pts"][skip:])
                if not cur["name"] and cand["name"]:
                    cur["name"] = cand["name"]
                cur["lanes"] = max(cur["lanes"], cand["lanes"])
                used[best_j] = True
                changed = True
                continue

            # Try prepending backward
            c_start = cur["pts"][0]
            c_start_ang = head_ang(cur["pts"])
            best_j = -1
            best_score = 1e9
            for nb in neighbors(grid_cell(c_start)):
                for j in ends.get(nb, ()):
                    if used[j]:
                        continue
                    cand = decks[j]
                    if cand["oneWay"] != cur["oneWay"] or cand["layer"] != cur["layer"]:
                        continue
                    gap = dist_m(cand["pts"][-1], c_start)
                    if gap > join_dist_m:
                        continue
                    if angle_delta(tail_ang(cand["pts"]), c_start_ang) > max_angle:
                        continue
                    name_penalty = 0.0 if (not cur["name"] or not cand["name"] or cur["name"] == cand["name"]) else 8.0
                    score = gap + name_penalty
                    if score < best_score:
                        best_score = score
                        best_j = j
            if best_j >= 0:
                cand = decks[best_j]
                skip = len(cand["pts"]) - 1 if dist_m(cand["pts"][-1], c_start) < 2.0 else len(cand["pts"])
                cur["pts"] = cand["pts"][:skip] + cur["pts"]
                if not cur["name"] and cand["name"]:
                    cur["name"] = cand["name"]
                cur["lanes"] = max(cur["lanes"], cand["lanes"])
                used[best_j] = True
                changed = True

        merged.append(cur)

    # Mark junction ends (connectedStart / connectedEnd) where a deck meets another elevated deck
    point_grid = defaultdict(list)
    for i, d in enumerate(merged):
        for p in d["pts"]:
            point_grid[grid_cell(p)].append((i, p))

    touch_m = 20.0
    for i, d in enumerate(merged):
        for end_key, pt in (("cs", d["pts"][0]), ("ce", d["pts"][-1])):
            found = False
            for nb in neighbors(grid_cell(pt)):
                for j, other_pt in point_grid.get(nb, ()):
                    if j == i:
                        continue
                    if dist_m(pt, other_pt) <= touch_m:
                        found = True
                        break
                if found:
                    break
            d[end_key] = 1 if found else 0

    return merged


def main():
    if len(sys.argv) < 3:
        print("Usage: build_flyover_pack.py <input.osm.pbf> <output.json.gz>", file=sys.stderr)
        sys.exit(2)
    in_path = sys.argv[1]
    out_path = sys.argv[2]

    handler = FlyoverHandler()
    handler.apply_file(in_path, locations=True)
    print(f"Raw ways scanned: {handler.seen_ways}, kept bridges: {len(handler.decks)}, skipped short culverts: {handler.skipped_short}")

    stitched = stitch_decks(handler.decks)
    print(f"Stitched continuous decks: {len(stitched)}")

    compact = []
    for d in stitched:
        shape = classify_shape(d["pts"], d["junction"])
        # Preserve exact road geometry with tight tolerance (2.2m for straight, 1.5m for curves)
        tol = 2.2 if shape == "straight" else 1.5
        pts = simplify_rdp(d["pts"], tol)
        if len(pts) < 2:
            continue
        flat = []
        for lat, lng in pts:
            flat.append(round(lat, 5))
            flat.append(round(lng, 5))
        entry = {
            "p": flat,
            "o": 1 if d["oneWay"] else 0,
            "l": d["lanes"],
            "y": d["layer"],
            "s": shape,
        }
        if d["name"]:
            entry["n"] = d["name"]
        if d["cs"]:
            entry["cs"] = 1
        if d["ce"]:
            entry["ce"] = 1
        compact.append(entry)

    payload = {
        "v": 1,
        "center": [CENTER_LAT, CENTER_LNG],
        "radiusKm": RADIUS_KM,
        "count": len(compact),
        "decks": compact,
    }
    raw_bytes = json.dumps(payload, separators=(",", ":")).encode("utf-8")
    with gzip.open(out_path, "wb", compresslevel=9) as f:
        f.write(raw_bytes)
    gz_size = gzip.open(out_path, "rb").read()
    import os
    print(f"Wrote {out_path}: {len(compact)} decks, raw={len(raw_bytes)/1024:.1f}KB, gz={os.path.getsize(out_path)/1024:.1f}KB")


if __name__ == "__main__":
    main()
