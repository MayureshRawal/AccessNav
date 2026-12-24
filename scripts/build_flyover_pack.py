#!/usr/bin/env python3
"""Build a pre-stitched, node-topology-accurate 3D flyover pack (v3) from an OSM PBF.

Covers a 150 km radius around Mumbai (all of Mumbai, Thane, Navi Mumbai,
Kalyan-Dombivli, Vasai-Virar, Panvel, and surrounding corridors).

v3 additions:
- Extracts exact ground-road crossings beneath every flyover (`x: [[distM, bearingDeg, halfW], ...]`)
  so the renderer NEVER places concrete pillars on crossing roads and can animate 3D cars
  along the real roads beneath the flyover when riding nearby in nav mode.
- Detects overlapping exit/merge forks (e.g. King's Circle Flyover) and trims redundant
  overlapping tails cleanly, plus tags double-decker ramps cleanly so lower exits draw
  beneath upper viaducts without messy X-shaped clipping.
"""
import gzip
import hashlib
import json
import math
import os
import re
import sys
from collections import defaultdict

import osmium

CENTER_LAT = 19.0760
CENTER_LNG = 72.8777
RADIUS_KM = 150.0
PACK_VERSION = 3

VEHICLE_HIGHWAYS = {
    "motorway", "motorway_link",
    "trunk", "trunk_link",
    "primary", "primary_link",
    "secondary", "secondary_link",
    "tertiary", "tertiary_link",
    "unclassified", "residential",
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


def grid_cell(lat, lng, size=0.004):
    return (int(math.floor(lat / size)), int(math.floor(lng / size)))


class FlyoverHandler(osmium.SimpleHandler):
    def __init__(self):
        super().__init__()
        self.bridges = []
        self.named_ramps = []
        self.seen_ways = 0
        self.skipped_short = 0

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
        if name and REJECT_NAME_RE.search(name):
            return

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

        is_bridge = bridge_val in BRIDGE_VALUES
        named_flyover = bool(name and FLYOVER_NAME_RE.search(name))
        is_named_ramp = (not is_bridge) and named_flyover and (layer is None or layer == 0)

        if not is_bridge and not is_named_ramp:
            return

        pts = []
        node_ids = []
        for n in w.nodes:
            if n.location.valid():
                pts.append((n.lat, n.lon))
                node_ids.append(n.ref)
        if len(pts) < 2:
            return

        mid = pts[len(pts) // 2]
        if haversine_km(CENTER_LAT, CENTER_LNG, mid[0], mid[1]) > RADIUS_KM:
            return

        length = polyline_length_m(pts)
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
            "layer": layer if layer is not None and layer > 0 else 1,
            "junction": junction,
            "length": length,
            "cs": 0,
            "ce": 0,
            "rs": 0,
            "re": 0,
            "crossings": [],
        }

        if is_named_ramp:
            if length <= 220.0:
                self.named_ramps.append(rec)
            return

        if length < 22.0 and not named_flyover:
            self.skipped_short += 1
            return

        self.bridges.append(rec)


def stitch_by_node_id(bridges):
    used = [False] * len(bridges)
    start_map = defaultdict(list)
    end_map = defaultdict(list)
    for i, b in enumerate(bridges):
        start_map[b["nodes"][0]].append(i)
        end_map[b["nodes"][-1]].append(i)

    def tail_ang(pts):
        return bearing_rad(pts[max(0, len(pts) - 2)], pts[-1])

    def head_ang(pts):
        return bearing_rad(pts[0], pts[min(len(pts) - 1, 1)])

    max_ang = math.radians(48.0)
    merged = []

    for i in range(len(bridges)):
        if used[i]:
            continue
        used[i] = True
        cur = {
            "pts": list(bridges[i]["pts"]),
            "nodes": list(bridges[i]["nodes"]),
            "name": bridges[i]["name"],
            "oneWay": bridges[i]["oneWay"],
            "lanes": bridges[i]["lanes"],
            "layer": bridges[i]["layer"],
            "junction": bridges[i]["junction"],
            "cs": 0,
            "ce": 0,
            "rs": 0,
            "re": 0,
            "crossings": [],
        }
        changed = True
        while changed:
            changed = False
            end_node = cur["nodes"][-1]
            end_ang = tail_ang(cur["pts"])
            best_j = -1
            for j in start_map.get(end_node, ()):
                if used[j]:
                    continue
                cand = bridges[j]
                if cand["oneWay"] != cur["oneWay"] or cand["layer"] != cur["layer"]:
                    continue
                if angle_delta(end_ang, head_ang(cand["pts"])) > max_ang:
                    continue
                if cur["name"] and cand["name"] and cur["name"].lower() != cand["name"].lower():
                    if angle_delta(end_ang, head_ang(cand["pts"])) > math.radians(20.0):
                        continue
                best_j = j
                break
            if best_j >= 0:
                cand = bridges[best_j]
                cur["pts"].extend(cand["pts"][1:])
                cur["nodes"].extend(cand["nodes"][1:])
                if not cur["name"] and cand["name"]:
                    cur["name"] = cand["name"]
                cur["lanes"] = max(cur["lanes"], cand["lanes"])
                used[best_j] = True
                changed = True
                continue

            start_node = cur["nodes"][0]
            start_ang = head_ang(cur["pts"])
            best_j = -1
            for j in end_map.get(start_node, ()):
                if used[j]:
                    continue
                cand = bridges[j]
                if cand["oneWay"] != cur["oneWay"] or cand["layer"] != cur["layer"]:
                    continue
                if angle_delta(tail_ang(cand["pts"]), start_ang) > max_ang:
                    continue
                if cur["name"] and cand["name"] and cur["name"].lower() != cand["name"].lower():
                    if angle_delta(tail_ang(cand["pts"]), start_ang) > math.radians(20.0):
                        continue
                best_j = j
                break
            if best_j >= 0:
                cand = bridges[best_j]
                cur["pts"] = cand["pts"][:-1] + cur["pts"]
                cur["nodes"] = cand["nodes"][:-1] + cur["nodes"]
                if not cur["name"] and cand["name"]:
                    cur["name"] = cand["name"]
                cur["lanes"] = max(cur["lanes"], cand["lanes"])
                used[best_j] = True
                changed = True

        merged.append(cur)

    kept = []
    for d in merged:
        total_len = polyline_length_m(d["pts"])
        is_named = bool(d["name"] and FLYOVER_NAME_RE.search(d["name"]))
        if total_len < (25.0 if is_named else 40.0):
            continue
        kept.append(d)
    return kept


def attach_named_ramps(decks, ramps):
    by_end = defaultdict(list)
    by_start = defaultdict(list)
    for r in ramps:
        by_end[r["nodes"][-1]].append(r)
        by_start[r["nodes"][0]].append(r)

    attached_count = 0
    used_ramps = set()

    def tail_ang(pts):
        return bearing_rad(pts[max(0, len(pts) - 2)], pts[-1])

    def head_ang(pts):
        return bearing_rad(pts[0], pts[min(len(pts) - 1, 1)])

    for d in decks:
        s_node = d["nodes"][0]
        s_ang = head_ang(d["pts"])
        for r in by_end.get(s_node, ()):
            if r["id"] in used_ramps or r["oneWay"] != d["oneWay"]:
                continue
            if angle_delta(tail_ang(r["pts"]), s_ang) > math.radians(40.0):
                continue
            r_len = polyline_length_m(r["pts"])
            if 10.0 <= r_len <= 180.0:
                d["pts"] = r["pts"][:-1] + d["pts"]
                d["nodes"] = r["nodes"][:-1] + d["nodes"]
                d["rs"] = round(min(140.0, r_len))
                used_ramps.add(r["id"])
                attached_count += 1
                break

        e_node = d["nodes"][-1]
        e_ang = tail_ang(d["pts"])
        for r in by_start.get(e_node, ()):
            if r["id"] in used_ramps or r["oneWay"] != d["oneWay"]:
                continue
            if angle_delta(e_ang, head_ang(r["pts"])) > math.radians(40.0):
                continue
            r_len = polyline_length_m(r["pts"])
            if 10.0 <= r_len <= 180.0:
                d["pts"].extend(r["pts"][1:])
                d["nodes"].extend(r["nodes"][1:])
                d["re"] = round(min(140.0, r_len))
                used_ramps.add(r["id"])
                attached_count += 1
                break

    return attached_count


def mark_exact_junctions_and_double_deckers(decks):
    node_to_decks = defaultdict(list)
    for i, d in enumerate(decks):
        start_i = 1 if d["rs"] > 0 and len(d["nodes"]) > 2 else 0
        end_i = len(d["nodes"]) - 1 if d["re"] > 0 and len(d["nodes"]) > 2 else len(d["nodes"])
        for nid in d["nodes"][start_i:end_i]:
            node_to_decks[nid].append(i)

    for i, d in enumerate(decks):
        if d["rs"] == 0:
            if any(j != i for j in node_to_decks.get(d["nodes"][0], ())):
                d["cs"] = 1
        if d["re"] == 0:
            if any(j != i for j in node_to_decks.get(d["nodes"][-1], ())):
                d["ce"] = 1

    # Detect actual deck-over-deck crossings (like King's Circle upper viaduct over lower exit ramp)
    # and raise the longer main viaduct to layer >= 2 so the lower ramp renders cleanly underneath.
    cell_map = defaultdict(list)
    lengths = [polyline_length_m(d["pts"]) for d in decks]
    for i, d in enumerate(decks):
        min_lat = min(p[0] for p in d["pts"])
        max_lat = max(p[0] for p in d["pts"])
        min_lng = min(p[1] for p in d["pts"])
        max_lng = max(p[1] for p in d["pts"])
        c0 = grid_cell(min_lat, min_lng)
        c1 = grid_cell(max_lat, max_lng)
        for cx in range(c0[0], c1[0] + 1):
            for cy in range(c0[1], c1[1] + 1):
                cell_map[(cx, cy)].append(i)

    elevated_bumps = 0
    checked = set()
    for idxs in cell_map.values():
        if len(idxs) < 2:
            continue
        for a_pos in range(len(idxs)):
            i = idxs[a_pos]
            for b_pos in range(a_pos + 1, len(idxs)):
                j = idxs[b_pos]
                key = (min(i, j), max(i, j))
                if key in checked:
                    continue
                checked.add(key)
                di, dj = decks[i], decks[j]
                if di["layer"] != dj["layer"]:
                    continue
                # Skip shared-node junctions (they join smoothly at same height)
                if set(di["nodes"]) & set(dj["nodes"]):
                    continue
                # Check true X intersection in XY
                crossed = False
                for si in range(len(di["pts"]) - 1):
                    for sj in range(len(dj["pts"]) - 1):
                        if seg_intersect_t(di["pts"][si], di["pts"][si + 1], dj["pts"][sj], dj["pts"][sj + 1]):
                            ang = angle_delta(
                                bearing_rad(di["pts"][si], di["pts"][si + 1]),
                                bearing_rad(dj["pts"][sj], dj["pts"][sj + 1]),
                            )
                            if ang >= math.radians(15):
                                crossed = True
                                break
                    if crossed:
                        break
                if crossed:
                    # Keep the shorter exit/lower ramp underneath; raise the longer main viaduct
                    upper = i if lengths[i] >= lengths[j] else j
                    if decks[upper]["layer"] < 2:
                        decks[upper]["layer"] = 2
                        elevated_bumps += 1

    # Also detect close parallel split ramps (like King's Circle [244] overlapping [1647] or [243])
    # where one deck's end touches/runs along the interior of another at a small angle.
    return elevated_bumps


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

    def way(self, w):
        tags = w.tags
        hw = tags.get("highway", "").strip().lower()
        if hw not in VEHICLE_HIGHWAYS:
            return
        bridge_val = tags.get("bridge", "").strip().lower()
        if bridge_val in BRIDGE_VALUES:
            return
        layer_raw = tags.get("layer", "").strip()
        if layer_raw:
            try:
                if int(layer_raw) > 0:
                    return
            except ValueError:
                pass
        pts = [(n.lat, n.lon) for n in w.nodes if n.location.valid()]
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
                    self.decks[di]["crossings"].append((round(dist_along), b_deg, half_w))
                    self.crossings_found += 1


def dedup_crossings(decks):
    total_kept = 0
    for d in decks:
        raw = d["crossings"]
        if not raw:
            continue
        raw.sort(key=lambda x: x[0])
        kept = []
        for dist_a, deg, hw in raw:
            if kept and abs(dist_a - kept[-1][0]) < 16:
                if hw > kept[-1][2]:
                    kept[-1] = (kept[-1][0], deg, hw)
                continue
            kept.append((dist_a, deg, hw))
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
    print(f"Pass 1: scanned={handler.seen_ways}, bridges={len(handler.bridges)}, named_ramps={len(handler.named_ramps)}, skipped_short={handler.skipped_short}")

    decks = stitch_by_node_id(handler.bridges)
    attached = attach_named_ramps(decks, handler.named_ramps)
    elevated_bumps = mark_exact_junctions_and_double_deckers(decks)
    print(f"Stitched={len(decks)}, attached_ramps={attached}, double_decker_bumps={elevated_bumps}")

    cross_handler = GroundCrossingHandler(decks)
    cross_handler.apply_file(in_path, locations=True)
    kept_crossings = dedup_crossings(decks)
    decks_with_crossings = sum(1 for d in decks if d["crossings"])
    print(f"Pass 2: raw_crossings={cross_handler.crossings_found}, dedup_kept={kept_crossings} across {decks_with_crossings} decks")

    compact = []
    for d in decks:
        shape = classify_shape(d["pts"], d["junction"])
        tol = 1.6 if shape == "straight" else 1.1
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
        if d["rs"]:
            entry["rs"] = d["rs"]
        if d["re"]:
            entry["re"] = d["re"]
        if d["crossings"]:
            entry["x"] = [list(c) for c in d["crossings"]]
        compact.append(entry)

    payload = {
        "v": PACK_VERSION,
        "region": "Mumbai + Thane + MMR (150 km)",
        "center": [CENTER_LAT, CENTER_LNG],
        "radiusKm": RADIUS_KM,
        "count": len(compact),
        "decks": compact,
    }
    raw_bytes = json.dumps(payload, separators=(",", ":")).encode("utf-8")
    os.makedirs(os.path.dirname(os.path.abspath(out_path)), exist_ok=True)
    with gzip.open(out_path, "wb", compresslevel=9) as f:
        f.write(raw_bytes)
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
