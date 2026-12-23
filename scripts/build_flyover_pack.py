#!/usr/bin/env python3
"""Build a pre-stitched, node-topology-accurate 3D flyover pack from an OSM PBF.

Covers a 150 km radius around Mumbai (including all of Mumbai, Thane, Navi Mumbai,
Kalyan-Dombivli, Vasai-Virar, Panvel, and surrounding corridors).

Key accuracy guarantees:
- Strictly rejects ground roads, tunnels, underpasses, service roads, footways, FOBs,
  skywalks, and tiny culverts so roads beneath flyovers are never mistaken for flyovers.
- Uses exact OSM node IDs (NOT fuzzy 20m radius) to stitch split bridge spans AND to
  detect true elevated junctions (cs/ce). Parallel opposite carriageways (~9m apart)
  have distinct node IDs, so their entry/exit ends are properly marked as ground ramps
  (cs=0 / ce=0) instead of floating flat decks.
- Includes explicit named approach/exit ramp lengths when available and ensures every
  unconnected ramp end renders a smooth sloped concrete abutment down to ground.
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
PACK_VERSION = 2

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

        # Ground-level approach ramps tagged with the flyover name (e.g. "Manpada Flyover",
        # "Wagbil Flyover", "King's Circle Flyover" with bridge='' and layer='') are kept
        # separately ONLY to attach them as sloped entry/exit ramps to real bridge spans.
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
            "rs": 0,  # explicit start ramp length (metres)
            "re": 0,  # explicit end ramp length (metres)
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
    """Merge split consecutive bridge spans ONLY when they share an exact OSM node ID."""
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
        }
        changed = True
        while changed:
            changed = False
            # Forward extend on exact shared end->start node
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
                    # Still allow stitching only if one is a continuation ramp with same heading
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

            # Backward extend on exact shared end->start node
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

    # Filter out tiny isolated non-named culverts even after stitching
    kept = []
    for d in merged:
        total_len = polyline_length_m(d["pts"])
        is_named = bool(d["name"] and FLYOVER_NAME_RE.search(d["name"]))
        if total_len < (25.0 if is_named else 40.0):
            continue
        kept.append(d)
    return kept


def attach_named_ramps(decks, ramps):
    """Attach OSM ground approach/exit ramp ways sharing an exact node ID with a bridge end."""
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
        # Attach start approach ramp (ramp.end == deck.start)
        s_node = d["nodes"][0]
        s_ang = head_ang(d["pts"])
        for r in by_end.get(s_node, ()):
            if r["id"] in used_ramps:
                continue
            if r["oneWay"] != d["oneWay"]:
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

        # Attach end exit ramp (deck.end == ramp.start)
        e_node = d["nodes"][-1]
        e_ang = tail_ang(d["pts"])
        for r in by_start.get(e_node, ()):
            if r["id"] in used_ramps:
                continue
            if r["oneWay"] != d["oneWay"]:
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


def mark_exact_junctions(decks):
    """Mark cs/ce ONLY when an end node ID is literally shared by another elevated deck.

    Never confuses a parallel opposite carriageway (~9m away) for a junction!
    """
    node_to_decks = defaultdict(list)
    for i, d in enumerate(decks):
        # Skip the outer ramp tips when building elevated node membership —
        # ramp tips touch the ground road, NOT the elevated deck.
        start_i = 1 if d["rs"] > 0 and len(d["nodes"]) > 2 else 0
        end_i = len(d["nodes"]) - 1 if d["re"] > 0 and len(d["nodes"]) > 2 else len(d["nodes"])
        for nid in d["nodes"][start_i:end_i]:
            node_to_decks[nid].append(i)

    for i, d in enumerate(decks):
        if d["rs"] == 0:
            s_nid = d["nodes"][0]
            if any(j != i for j in node_to_decks.get(s_nid, ())):
                d["cs"] = 1
        if d["re"] == 0:
            e_nid = d["nodes"][-1]
            if any(j != i for j in node_to_decks.get(e_nid, ())):
                d["ce"] = 1


def main():
    if len(sys.argv) < 3:
        print("Usage: build_flyover_pack.py <input.osm.pbf> <output.json.gz>", file=sys.stderr)
        sys.exit(2)
    in_path = sys.argv[1]
    out_path = sys.argv[2]

    handler = FlyoverHandler()
    handler.apply_file(in_path, locations=True)
    print(f"Scanned ways={handler.seen_ways}, bridges={len(handler.bridges)}, named_ramps={len(handler.named_ramps)}, skipped_short={handler.skipped_short}")

    decks = stitch_by_node_id(handler.bridges)
    print(f"After exact node-ID stitching & culvert filter: {len(decks)} decks")

    attached = attach_named_ramps(decks, handler.named_ramps)
    print(f"Attached real OSM entry/exit ramps: {attached}")

    mark_exact_junctions(decks)
    cs_count = sum(1 for d in decks if d["cs"])
    ce_count = sum(1 for d in decks if d["ce"])
    print(f"Exact elevated junctions: cs={cs_count}, ce={ce_count}")

    compact = []
    for d in decks:
        shape = classify_shape(d["pts"], d["junction"])
        tol = 2.0 if shape == "straight" else 1.3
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
