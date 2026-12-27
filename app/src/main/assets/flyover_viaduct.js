// Raised 3D pillar-based flyover viaduct renderer using a fixed 2D <canvas> overlay.
// Intentionally avoids google.maps.WebGLOverlayView (broke 3D/test-ride rotation on device)
// AND avoids panes.overlayLayer (hidden/clipped behind Google Maps JS VECTOR WebGL tiles).
// Mounted on document.body with pointer-events:none so all gestures pass straight through.
(function (root) {
  function rampFactor(distFromStart, totalLength, startRampLength, keepStart, keepEnd, endRampLength) {
    if (totalLength <= 0) return 0;
    const rStart = Math.min(startRampLength, totalLength * 0.38);
    const rEnd = Math.min(endRampLength != null ? endRampLength : startRampLength, totalLength * 0.38);
    let factor = 1;
    if (!keepStart && rStart > 0) {
      const tStart = Math.min(1, Math.max(0, distFromStart) / rStart);
      const s = tStart * tStart * (3 - 2 * tStart);
      if (s < factor) factor = s;
    }
    if (!keepEnd && rEnd > 0) {
      const tEnd = Math.min(1, Math.max(0, totalLength - distFromStart) / rEnd);
      const s = tEnd * tEnd * (3 - 2 * tEnd);
      if (s < factor) factor = s;
    }
    return factor;
  }

  function metresToPixels(metres, latDeg, zoom) {
    const rad = (latDeg * Math.PI) / 180;
    const mpp = (156543.03392 * Math.cos(rad)) / Math.pow(2, zoom);
    return mpp > 0 ? metres / mpp : 0;
  }

  function distMeters(a, b) {
    const latScale = 111320;
    const lonScale = 111320 * Math.cos((((a.lat + b.lat) * 0.5) * Math.PI) / 180);
    return Math.hypot((b.lng - a.lng) * lonScale, (b.lat - a.lat) * latScale);
  }

  function bearingRad(a, b) {
    const latScale = 111320;
    const lonScale = 111320 * Math.cos((((a.lat + b.lat) * 0.5) * Math.PI) / 180);
    return Math.atan2((b.lat - a.lat) * latScale, (b.lng - a.lng) * lonScale);
  }

  function compassBearingDeg(a, b) {
    const latScale = 111320;
    const lonScale = 111320 * Math.cos((((a.lat + b.lat) * 0.5) * Math.PI) / 180);
    const dx = (b.lng - a.lng) * lonScale;
    const dy = (b.lat - a.lat) * latScale;
    return ((Math.atan2(dx, dy) * 180) / Math.PI + 360) % 360;
  }

  function angleDelta(a, b) {
    let d = a - b;
    while (d > Math.PI) d -= Math.PI * 2;
    while (d < -Math.PI) d += Math.PI * 2;
    return Math.abs(d);
  }

  function signedAngleDelta(a, b) {
    let d = b - a;
    while (d > Math.PI) d -= Math.PI * 2;
    while (d < -Math.PI) d += Math.PI * 2;
    return d;
  }

  function headingAlignCos(degA, degB) {
    const rad = ((degA - degB) * Math.PI) / 180;
    return Math.abs(Math.cos(rad));
  }

  function segDistMeters(p, a, b) {
    const latScale = 111320;
    const lonScale = 111320 * Math.cos((p.lat * Math.PI) / 180);
    const ax = (a.lng - p.lng) * lonScale;
    const ay = (a.lat - p.lat) * latScale;
    const bx = (b.lng - p.lng) * lonScale;
    const by = (b.lat - p.lat) * latScale;
    const dx = bx - ax;
    const dy = by - ay;
    const lenSq = dx * dx + dy * dy;
    if (lenSq < 1e-6) return Math.hypot(ax, ay);
    const t = Math.max(0, Math.min(1, -(ax * dx + ay * dy) / lenSq));
    return Math.hypot(ax + t * dx, ay + t * dy);
  }

  function simplifyPath(path, toleranceM) {
    if (!path || path.length < 3) return path ? path.slice() : [];
    const n = path.length;
    const keep = new Array(n).fill(false);
    keep[0] = true;
    keep[n - 1] = true;
    const stack = [[0, n - 1]];
    while (stack.length > 0) {
      const pair = stack.pop();
      const s = pair[0];
      const e = pair[1];
      let maxD = toleranceM;
      let idx = -1;
      for (let i = s + 1; i < e; i++) {
        const d = segDistMeters(path[i], path[s], path[e]);
        if (d > maxD) {
          maxD = d;
          idx = i;
        }
      }
      if (idx >= 0) {
        keep[idx] = true;
        stack.push([s, idx]);
        stack.push([idx, e]);
      }
    }
    const out = [];
    for (let i = 0; i < n; i++) {
      if (keep[i]) out.push(path[i]);
    }
    return out;
  }

  function classifyShape(path) {
    if (!path || path.length < 3) return 'straight';
    const closed = path.length >= 6 && distMeters(path[0], path[path.length - 1]) <= 22;
    if (closed) return 'roundabout';
    let totalSignedTurn = 0;
    let prevAng = null;
    for (let i = 1; i < path.length; i++) {
      if (distMeters(path[i - 1], path[i]) < 2.5) continue;
      const ang = bearingRad(path[i - 1], path[i]);
      if (prevAng !== null) totalSignedTurn += signedAngleDelta(prevAng, ang);
      prevAng = ang;
    }
    const absNet = Math.abs(totalSignedTurn);
    if (absNet >= (135 * Math.PI) / 180) return 'u_turn';
    if (absNet >= (26 * Math.PI) / 180) return totalSignedTurn > 0 ? 'left_turn' : 'right_turn';
    return 'straight';
  }

  function computePierIndices(cumDist, totalLength, spacingMetres, rampMetres, keepStart, keepEnd) {
    const indices = [];
    if (!cumDist || cumDist.length < 3 || totalLength < 40) return indices;
    const minStart = keepStart ? spacingMetres * 0.35 : Math.min(rampMetres * 0.45, totalLength * 0.18);
    const minEnd = keepEnd ? spacingMetres * 0.25 : Math.min(rampMetres * 0.45, totalLength * 0.18);
    let next = Math.max(minStart, spacingMetres * 0.45);
    for (let i = 1; i < cumDist.length - 1; i++) {
      const d = cumDist[i];
      if (d >= totalLength - minEnd) break;
      if (d >= next) {
        indices.push(i);
        next = d + spacingMetres;
      }
    }
    return indices;
  }

  function smoothLatLng(path, passes) {
    if (!path || path.length < 3) return path ? path.slice() : [];
    let pts = path.slice();
    const count = passes || 2;
    for (let pass = 0; pass < count; pass++) {
      const next = [pts[0]];
      for (let i = 0; i < pts.length - 1; i++) {
        const a = pts[i];
        const b = pts[i + 1];
        if (i > 0) {
          next.push({
            lat: a.lat * 0.75 + b.lat * 0.25,
            lng: a.lng * 0.75 + b.lng * 0.25,
          });
        }
        if (i < pts.length - 2) {
          next.push({
            lat: a.lat * 0.25 + b.lat * 0.75,
            lng: a.lng * 0.25 + b.lng * 0.75,
          });
        }
      }
      next.push(pts[pts.length - 1]);
      pts = next;
    }
    return pts;
  }

  function densifyLatLng(path, stepMetres) {
    if (!path || path.length < 2) return [];
    const out = [{ lat: path[0].lat, lng: path[0].lng }];
    const step = stepMetres || 14;
    for (let i = 1; i < path.length; i++) {
      const a = path[i - 1];
      const b = path[i];
      const segLen = distMeters(a, b);
      const parts = Math.max(1, Math.min(60, Math.ceil(segLen / step)));
      for (let p = 1; p <= parts; p++) {
        const t = p / parts;
        out.push({
          lat: a.lat + (b.lat - a.lat) * t,
          lng: a.lng + (b.lng - a.lng) * t,
        });
      }
    }
    return out;
  }

  function buildDeckTopology(packWays, liveWays = []) {
    const ways = new Map();
    const nodeCoordinates = new Map();
    for (const way of [...packWays, ...liveWays]) {
      if (!way || !Number.isSafeInteger(way.id) || way.id <= 0 || ways.has(way.id) ||
          !Number.isInteger(way.layer) || way.layer < 0 ||
          !Array.isArray(way.pts) || way.pts.length < 2 ||
          !Array.isArray(way.nd) || way.nd.length !== way.pts.length ||
          !way.nd.every(id => Number.isSafeInteger(id) && id > 0) ||
          !way.pts.every(p => p && Number.isFinite(p.lat) && Math.abs(p.lat) <= 90 &&
              Number.isFinite(p.lng) && Math.abs(p.lng) <= 180)) continue;
      const pts = way.nd.map((node, i) => {
        // Both sources refer to the same point. Keep the pack coordinate if
        // a newer Overpass snapshot moved the shared node.
        if (!nodeCoordinates.has(node)) nodeCoordinates.set(node, way.pts[i]);
        return nodeCoordinates.get(node);
      });
      ways.set(way.id, { ...way, pts });
    }

    const nodeOwners = new Map();
    const sharedNodes = new Set();
    for (const way of ways.values()) {
      for (const node of way.nd) {
        const owner = nodeOwners.get(node);
        if (owner === undefined) nodeOwners.set(node, way.id);
        else if (owner !== way.id) sharedNodes.add(node);
      }
    }

    const joints = new Map();
    const parts = [];
    for (const way of ways.values()) {
      let start = 0;
      let startDist = 0;
      for (let end = 1; end < way.pts.length; end++) {
        if (end !== way.pts.length - 1 && !sharedNodes.has(way.nd[end])) continue;
        const pts = way.pts.slice(start, end + 1);
        const endDist = startDist + pathLength(pts);
        const part = {
          ...way, id: way.id + ':' + start, wayId: way.id, pts, startDist,
          crossings: (way.x || []).filter(x => x[0] >= startDist && x[0] < endDist)
            .map(([distance, bearing, width, road]) => [distance - startDist, bearing, width, road]),
        };
        for (const [node, side] of [[way.nd[start], 'start'], [way.nd[end], 'end']]) {
          if (!joints.has(node)) joints.set(node, []);
          joints.get(node).push({ part, side });
        }
        parts.push(part);
        start = end;
        startDist = endDist;
      }
    }

    for (const [node, ends] of joints) {
      if (ends.length < 2) continue;
      const layers = ends.map(end => end.part.layer);
      const joint = { node, layer: Math.min(...layers), topLayer: Math.max(...layers), fork: ends.length > 2 };
      for (const { part, side } of ends) part[side + 'Joint'] = joint;
    }
    return parts;
  }

  function pathLength(points) {
    let length = 0;
    for (let i = 1; i < points.length; i++) length += distMeters(points[i - 1], points[i]);
    return length;
  }

  function packWays(pack) {
    if (!pack || (pack.v !== 4 && pack.v !== 5) || pack.source !== 'osm-bridge-ways' || !Array.isArray(pack.decks)) return [];
    return pack.decks.flatMap(d => {
      if (!d || !Array.isArray(d.p) || d.p.length % 2 !== 0) return [];
      const pts = [];
      for (let i = 0; i < d.p.length; i += 2) pts.push({ lat: d.p[i], lng: d.p[i + 1] });
      return [{ id: d.id, nd: d.nd, pts, layer: d.y, lanes: d.l, oneWay: d.o === 1, name: d.n, x: d.x }];
    });
  }

  function decodeGroundRoads(entries) {
    const roads = new Map();
    for (const entry of Array.isArray(entries) ? entries : []) {
      if (!Array.isArray(entry)) continue;
      const [id, oneWay, flat, priority = 0, twoWayConfirmed = false] = entry;
      if (!Number.isSafeInteger(id) || !Array.isArray(flat) || flat.length < 4 || flat.length % 2 !== 0) continue;
      const path = [];
      for (let i = 0; i < flat.length; i += 2) {
        if (i > 0 && flat[i] === flat[i - 2] && flat[i + 1] === flat[i - 1]) continue;
        path.push({ lat: flat[i], lng: flat[i + 1] });
      }
      if (path.length < 2) continue;
      if (!path.every(p => Number.isFinite(p.lat) && Math.abs(p.lat) <= 90 &&
          Number.isFinite(p.lng) && Math.abs(p.lng) <= 180)) continue;
      const cum = [0];
      for (let i = 1; i < path.length; i++) cum.push(cum[i - 1] + distMeters(path[i - 1], path[i]));
      roads.set(id, { path, cum, totalLength: cum[cum.length - 1], oneWay: oneWay === 1, priority, twoWayConfirmed: oneWay !== 1 && twoWayConfirmed === true });
    }
    return roads;
  }

  function groundCrossingFraction(a, b, c, d) {
    const scale = Math.cos(a.lat * Math.PI / 180);
    const rx = (b.lng - a.lng) * scale, ry = b.lat - a.lat;
    const sx = (d.lng - c.lng) * scale, sy = d.lat - c.lat;
    const denominator = rx * sy - ry * sx;
    if (!denominator || Math.abs(denominator) < Math.sin(22 * Math.PI / 180) *
        Math.hypot(rx, ry) * Math.hypot(sx, sy)) return null;
    const x = (c.lng - a.lng) * scale, y = c.lat - a.lat;
    const t = (x * sy - y * sx) / denominator;
    const u = (x * ry - y * rx) / denominator;
    return t >= 0 && t < 1 && u >= 0 && u <= 1 ? t : null;
  }

  function deckLayerAt(bridge, dist, startRampM, endRampM) {
    const start = bridge.startJoint ? bridge.startJoint.layer : 0;
    const end = bridge.endJoint ? bridge.endJoint.layer : 0;
    const fromStart = start + (bridge.layer - start) *
        rampFactor(dist, bridge.totalLength, startRampM, false, true, endRampM);
    const fromEnd = end + (bridge.layer - end) *
        rampFactor(dist, bridge.totalLength, startRampM, true, false, endRampM);
    return Math.min(fromStart, fromEnd);
  }

  function computeSmoothedNormals(screenPts) {
    const n = screenPts.length;
    const raw = new Array(n);
    for (let i = 0; i < n; i++) {
      const prev = screenPts[Math.max(0, i - 1)];
      const next = screenPts[Math.min(n - 1, i + 1)];
      const tx = next.x - prev.x;
      const ty = next.y - prev.y;
      const len = Math.hypot(tx, ty) || 1;
      raw[i] = { x: -ty / len, y: tx / len };
    }
    const smoothed = new Array(n);
    for (let i = 0; i < n; i++) {
      const a = raw[Math.max(0, i - 1)];
      const b = raw[i];
      const c = raw[Math.min(n - 1, i + 1)];
      const nx = a.x * 0.25 + b.x * 0.5 + c.x * 0.25;
      const ny = a.y * 0.25 + b.y * 0.5 + c.y * 0.25;
      const len = Math.hypot(nx, ny) || 1;
      smoothed[i] = { x: nx / len, y: ny / len };
    }
    return smoothed;
  }

  function buildDeckGeometry(screenPts, halfWidthPx, liftPx, deckThickPx, shadowDx, shadowDy) {
    const n = screenPts.length;
    if (n < 2) return null;
    const normals = computeSmoothedNormals(screenPts);
    const leftTop = new Array(n);
    const rightTop = new Array(n);
    const leftFascia = new Array(n);
    const rightFascia = new Array(n);
    const leftBot = new Array(n);
    const rightBot = new Array(n);
    const centerTop = new Array(n);
    const centerBot = new Array(n);
    const leftShadow = new Array(n);
    const rightShadow = new Array(n);

    for (let i = 0; i < n; i++) {
      const p = screenPts[i];
      const norm = normals[i];
      const h = p.h;
      const lift = p.lift ?? liftPx * h;
      const thick = deckThickPx * Math.min(1, h * 1.6);
      const lx = p.left?.x ?? p.x + norm.x * halfWidthPx;
      const ly = p.left?.y ?? p.y + norm.y * halfWidthPx;
      const rx = p.right?.x ?? p.x - norm.x * halfWidthPx;
      const ry = p.right?.y ?? p.y - norm.y * halfWidthPx;

      leftBot[i] = { x: lx, y: ly };
      rightBot[i] = { x: rx, y: ry };
      centerBot[i] = { x: p.x, y: p.y };

      leftTop[i] = { x: lx, y: ly - lift };
      rightTop[i] = { x: rx, y: ry - lift };
      centerTop[i] = { x: p.x, y: p.y - lift };

      leftFascia[i] = { x: lx, y: ly - lift + thick };
      rightFascia[i] = { x: rx, y: ry - lift + thick };

      leftShadow[i] = { x: lx + shadowDx * h, y: ly + shadowDy * h };
      rightShadow[i] = { x: rx + shadowDx * h, y: ry + shadowDy * h };
    }

    return {
      leftTop,
      rightTop,
      leftFascia,
      rightFascia,
      leftBot,
      rightBot,
      centerTop,
      centerBot,
      leftShadow,
      rightShadow,
      normals,
    };
  }

  const MIN_3D_ZOOM = 14.2;
  const MIN_TRAFFIC_ZOOM = 16;
  const DECK_COLOR = '#334155';

  function deckOpacity(baseTraffic) {
    return baseTraffic ? 0.69 : 0.88;
  }

  function roadMarkOffsets(startDist, length, spacing, phase = 0) {
    const offsets = [];
    const first = Math.ceil((startDist - phase) / spacing) * spacing + phase - startDist;
    for (let d = first; d < length; d += spacing) offsets.push(d);
    return offsets;
  }
  const DEFAULT_PIN = 'data:image/svg+xml,' + encodeURIComponent(
    '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 27 39">' +
    '<path d="M13.5 38C11 31 1 22 1 14a12.5 12.5 0 1 1 25 0c0 8-10 17-12.5 24z" fill="#EA4335" stroke="#9F241A"/>' +
    '<circle cx="13.5" cy="14" r="4.5" fill="#9F241A"/></svg>');


  function computeDeckLiftPx(isOneWay, layer, zoom, tiltDeg, latDeg) {
    // Shared physical height for both directions; continuous zoom projection.
    const heightM = 6 * Math.max(0, layer ?? 1);
    const tilt = Math.max(0, Math.min(90, tiltDeg)) * Math.PI / 180;
    return metresToPixels(heightM, latDeg || 0, zoom) * Math.sin(tilt);
  }

  function deckHalfWidthMetres(bridge) {
    const lanes = bridge.lanes || (bridge.oneWay ? 2 : 4);
    return lanes * 1.6 + 0.65;
  }

  function computeDeckHalfWidthPx(bridge, midLat, zoom) {
    return metresToPixels(deckHalfWidthMetres(bridge), midLat, zoom);
  }

  function deckGroundEdges(path, width) {
    const origin = path[0];
    const longitudeScale = 111320 * Math.max(0.001, Math.cos(origin.lat * Math.PI / 180));
    const metres = path.map(p => ({ x: (p.lng - origin.lng) * longitudeScale, y: (origin.lat - p.lat) * 111320 }));
    const normals = computeSmoothedNormals(metres);
    return path.map((p, i) => [-1, 1].map(side => ({
      lat: p.lat + normals[i].y * width * side / 111320,
      lng: p.lng - normals[i].x * width * side / longitudeScale,
    })));
  }

  function createSprites() {
    const sprites = { pier: null, arrow: null };
    if (typeof document === 'undefined' || !document.createElement) return sprites;
    try {
      const pierCv = document.createElement('canvas');
      pierCv.width = 24;
      pierCv.height = 64;
      const pc = pierCv.getContext('2d');
      if (pc && pc.createLinearGradient) {
        const g = pc.createLinearGradient(0, 0, 24, 0);
        g.addColorStop(0.0, '#64748B');
        g.addColorStop(0.28, '#CBD5E1');
        g.addColorStop(0.55, '#94A3B8');
        g.addColorStop(0.85, '#475569');
        g.addColorStop(1.0, '#334155');
        pc.fillStyle = g;
        pc.fillRect(0, 0, 24, 62);
        pc.fillStyle = 'rgba(15, 23, 42, 0.52)';
        pc.fillRect(0, 60, 24, 4);
        sprites.pier = pierCv;
      }

      const arrCv = document.createElement('canvas');
      arrCv.width = 20;
      arrCv.height = 20;
      const ac = arrCv.getContext('2d');
      if (ac) {
        ac.fillStyle = 'rgba(248, 250, 252, 0.88)';
        ac.beginPath();
        ac.moveTo(19, 10);
        ac.lineTo(3, 3);
        ac.lineTo(7, 10);
        ac.lineTo(3, 17);
        ac.closePath();
        ac.fill();
        sprites.arrow = arrCv;
      }

    } catch (_) {}
    return sprites;
  }

  // Car color palette for subtle miniature 3D cars beneath flyovers
  const CAR_COLORS = ['#E2E8F0', '#F59E0B', '#38BDF8', '#94A3B8', '#F87171', '#A7F3D0'];

  function installFlyoverViaduct(map) {
    if (!map || !root.google || !root.google.maps || !root.google.maps.OverlayView) return null;

    let canvas = null;
    let ctx = null;
    let sprites = null;
    let enabled = false;
    let bridges = [];
    let nearbyBridges = [];
    let cachedPackWays = [];
    let packRoads = new Map();
    let liveRoads = new Map();
    let trafficRoads = new Map();
    let mapVisible = true;
    let zoomAvailable;
    let zoomListener;
    let rafId = null;
    let lastReport = '';
    let riderProvider = null;
    let routeProvider = null;
    let riderImg = null;
    let readyRiderImg = null;
    let riderImgSrc = '';
    let riderHiddenOnMap = false;
    let routeVisibility = null;
    let foregroundRoute = false;
    const pins = new Map();

    function setForegroundRoute(active) {
      active = !!active;
      if (active === foregroundRoute) return;
      foregroundRoute = active;
      if (routeVisibility) routeVisibility(active);
    }

    function restorePins() {
      for (const [marker, element] of pins) {
        if (!element) continue;
        element.remove();
        marker.setVisible(true);
        pins.set(marker, null);
      }
    }

    function drawForegroundPins(projection, vw, vh) {
      for (const [marker, current] of pins) {
        if (marker.getMap() !== map) {
          if (current) {
            current.remove();
            marker.setVisible(true);
          }
          pins.delete(marker);
          continue;
        }
        const pos = marker.getPosition();
        const pt = pos && projection.fromLatLngToContainerPixel(pos);
        if (!pt || !Number.isFinite(pt.x) || !Number.isFinite(pt.y) ||
            pt.x < -140 || pt.y < -140 || pt.x > vw + 140 || pt.y > vh + 140) {
          if (current) current.hidden = true;
          continue;
        }
        const el = current || document.createElement(marker.getClickable() ? 'button' : 'div');
        const icon = marker.getIcon() || {};
        const label = marker.getLabel();
        const contentKey = JSON.stringify([icon, label]);
        if (!current) {
          el.style.cssText = 'position:fixed;left:0;top:0;padding:0;background:none;border:0;overflow:visible;';
          el.style.pointerEvents = marker.getClickable() ? 'auto' : 'none';
          if (marker.getClickable()) {
            el.type = 'button';
            el.addEventListener('click', event => {
              event.stopPropagation();
              google.maps.event.trigger(marker, 'click', { latLng: marker.getPosition(), domEvent: event });
            });
          }
          document.body.appendChild(el);
          pins.set(marker, el);
          marker.setVisible(false);
        }
        const width = icon.scaledSize?.width || (icon.path ? 18 : 27);
        const height = icon.scaledSize?.height || (icon.path ? 18 : 39);
        const anchor = icon.anchor || { x: width / 2, y: icon.path ? height / 2 : height };
        if (el.dataset.content !== contentKey) {
          el.dataset.content = contentKey;
          el.replaceChildren();
          el.style.width = width + 'px';
          el.style.height = height + 'px';
          if (icon.path) {
            const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
            svg.setAttribute('viewBox', '-9 -9 18 18');
            svg.setAttribute('aria-hidden', 'true');
            const path = document.createElementNS(svg.namespaceURI, 'path');
            path.setAttribute('d', icon.path);
            path.setAttribute('stroke', icon.strokeColor || 'white');
            path.setAttribute('stroke-width', icon.strokeWeight || 2);
            path.setAttribute('transform', 'rotate(' + (icon.rotation || 0) + ')');
            svg.appendChild(path);
            el.appendChild(svg);
          } else {
            const img = document.createElement('img');
            img.src = icon.url || DEFAULT_PIN;
            img.alt = '';
            img.width = width;
            img.height = height;
            el.appendChild(img);
          }
          if (label?.text) {
            const caption = document.createElement('span');
            caption.textContent = label.text;
            caption.className = label.className || '';
            caption.style.cssText = 'position:absolute;left:50%;top:-14px;transform:translateX(-50%);white-space:nowrap;';
            caption.style.color = label.color || 'white';
            caption.style.fontSize = label.fontSize || '11px';
            caption.style.fontWeight = label.fontWeight || '700';
            el.appendChild(caption);
          }
        }
        const title = marker.getTitle() || '';
        if (el.title !== title) {
          el.title = title;
          el.setAttribute('aria-label', title);
        }
        el.hidden = false;
        el.style.opacity = marker.getOpacity() ?? 1;
        el.style.transform = 'translate(' + (pt.x - anchor.x) + 'px,' + (pt.y - anchor.y) + 'px)';
        el.style.zIndex = 10 + (marker.getZIndex() || 0);
      }
    }

    // A stream of simulated cars for each mapped ground road visible below a deck.
    const activeCarPools = new Map();
    let streetPools = new Map();
    let lastStreetSelectionMs = -Infinity;
    let streetSelectionDirty = true;
    let trafficProbeListener;
    let nextTrafficProbeMs = 0;
    let browseSamples = new Map();
    const BROWSE_TRAFFIC_TTL = 180_000;
    const attemptedTrafficProbes = new Map();
    let trafficProbeTimer = null;
    const UNSAMPLED_FLOW = { speed: 8, count: 2, spacing: 100, types: ['car', 'bike'] };
    let lastCarTickMs = 0;
    let lastCarSelectionMs = -Infinity;
    let carCanvas;
    let carContext;

    function report(message) {
      if (message === lastReport) return;
      lastReport = message;
      try {
        if (typeof AccessBridge !== 'undefined' && AccessBridge.onDeckStatus) {
          AccessBridge.onDeckStatus(message);
        }
      } catch (_) {}
    }

    function ensureCanvas() {
      if (canvas) return canvas;
      if (typeof document === 'undefined' || !document.body) return null;
      const existing = document.getElementById('flyover-viaduct-canvas');
      if (existing) {
        canvas = existing;
      } else {
        canvas = document.createElement('canvas');
        canvas.id = 'flyover-viaduct-canvas';
        canvas.style.cssText =
          'position:fixed;left:0;top:0;width:100vw;height:100vh;pointer-events:none;z-index:2;';
        document.body.appendChild(canvas);
      }
      ctx = canvas.getContext('2d');
      if (!sprites) sprites = createSprites();
      return canvas;
    }

    function computeCumDist(path) {
      const cum = [0];
      for (let i = 1; i < path.length; i++) {
        cum.push(cum[i - 1] + distMeters(path[i - 1], path[i]));
      }
      return cum;
    }

    function computeBounds(path) {
      let minLat = 90, maxLat = -90, minLng = 180, maxLng = -180;
      for (let i = 0; i < path.length; i++) {
        const p = path[i];
        if (p.lat < minLat) minLat = p.lat;
        if (p.lat > maxLat) maxLat = p.lat;
        if (p.lng < minLng) minLng = p.lng;
        if (p.lng > maxLng) maxLng = p.lng;
      }
      return { minLat: minLat, maxLat: maxLat, minLng: minLng, maxLng: maxLng };
    }

    function ensurePrepared(br) {
      if (br.path && br.cum) return br;
      const rawShape = br.shape || classifyShape(br.rawPts);
      const prepped = br.rawPts; // Preserve surveyed road geometry and junctions.
      const stepM = Math.min(rawShape === 'straight' ? 16 : 10, pathLength(prepped) / 4);
      const path = densifyLatLng(prepped, stepM);
      const cum = computeCumDist(path);
      br.path = path;
      br.edges = deckGroundEdges(path, deckHalfWidthMetres(br));
      br.cum = cum;
      br.totalLength = cum[cum.length - 1] || 0;
      br.shape = rawShape;
      return br;
    }

    function liveCrossings(way, roads) {
      if (way.layer <= 0) return [];
      const bounds = computeBounds(way.pts);
      const cum = computeCumDist(way.pts);
      const total = cum[cum.length - 1];
      const crossings = [];
      for (const [id, road, box] of roads) {
        if (bounds.minLat > box.maxLat || bounds.maxLat < box.minLat ||
            bounds.minLng > box.maxLng || bounds.maxLng < box.minLng) continue;
        for (let i = 0; i < way.pts.length - 1; i++) {
          for (let j = 0; j < road.path.length - 1; j++) {
            const fraction = groundCrossingFraction(way.pts[i], way.pts[i + 1], road.path[j], road.path[j + 1]);
            if (fraction === null) continue;
            const distance = cum[i] + fraction * (cum[i + 1] - cum[i]);
            if (distance >= 12 && distance <= total - 12) crossings.push([distance, 0, 5, id]);
          }
        }
      }
      return crossings;
    }

    function rebuildBridges() {
      lastCarSelectionMs = -Infinity;
      const roads = Array.from(liveRoads, ([id, road]) => [id, road, computeBounds(road.path)]);
      const known = new Set(cachedPackWays.map(way => way.id));
      const live = nearbyBridges.filter(way => !known.has(way.id)).map(way => ({
        ...way, fromLive: true, x: liveCrossings(way, roads),
      }));
      bridges = buildDeckTopology(cachedPackWays, live).map(part => ({
        ...part,
        rawPts: part.pts,
        bounds: computeBounds(part.pts),
        connectedStart: !!part.startJoint,
        connectedEnd: !!part.endJoint,
      }));
      scheduleRender();
    }

    function traceRibbon(c, sideA, sideB) {
      c.beginPath();
      c.moveTo(sideA[0].x, sideA[0].y);
      for (let i = 1; i < sideA.length; i++) c.lineTo(sideA[i].x, sideA[i].y);
      for (let i = sideB.length - 1; i >= 0; i--) c.lineTo(sideB[i].x, sideB[i].y);
      c.closePath();
    }

    function traceQuad(c, a, b, d, e) {
      c.beginPath();
      c.moveTo(a.x, a.y);
      c.lineTo(b.x, b.y);
      c.lineTo(d.x, d.y);
      c.lineTo(e.x, e.y);
      c.closePath();
    }

    function lerpPt(a, b, t) {
      return { x: a.x + (b.x - a.x) * t, y: a.y + (b.y - a.y) * t };
    }

    function strokePath(c, pts, color, width, dash, cap) {
      if (!pts || pts.length < 2) return;
      c.save();
      c.strokeStyle = color;
      c.lineWidth = width;
      c.lineCap = cap || 'butt';
      c.lineJoin = 'round';
      if (dash) c.setLineDash(dash);
      c.beginPath();
      c.moveTo(pts[0].x, pts[0].y);
      for (let i = 1; i < pts.length; i++) c.lineTo(pts[i].x, pts[i].y);
      c.stroke();
      c.restore();
    }

    function interpolateLatLngAtDist(bridge, distM) {
      const cum = bridge.cum;
      const path = bridge.path;
      if (!cum || !path || path.length < 2) return null;
      if (distM <= 0) return path[0];
      if (distM >= cum[cum.length - 1]) return path[path.length - 1];
      let lo = 0, hi = cum.length - 1;
      while (hi - lo > 1) {
        const mid = (lo + hi) >> 1;
        if (cum[mid] <= distM) lo = mid;
        else hi = mid;
      }
      const t = (distM - cum[lo]) / (cum[hi] - cum[lo] || 1);
      return {
        lat: path[lo].lat + (path[hi].lat - path[lo].lat) * t,
        lng: path[lo].lng + (path[hi].lng - path[lo].lng) * t,
      };
    }

    // Check whether a pillar at distAlongM would stand inside a real crossing road beneath.
    function isPierBlockedByRoad(bridge, distAlongM) {
      const xs = bridge.crossings;
      if (!xs || !xs.length) return false;
      for (let i = 0; i < xs.length; i++) {
        const crossDist = xs[i][0];
        const halfW = xs[i][2] || 6;
        if (Math.abs(distAlongM - crossDist) <= halfW + 9) return true;
      }
      return false;
    }

    function getRampLengths(bridge) {
      const total = bridge.totalLength;
      const defaultRamp = Math.min(120, Math.max(55, total * 0.26));
      return { startRampM: defaultRamp, endRampM: defaultRamp };
    }

    let routeSnapCacheRef = null;
    let routeSnapLevelsRef = null;
    let routeSnapOffsets = new Map();

    function syncRouteSnapOffsets(routeState) {
      const route = routeState?.route;
      const levels = routeState?.levels;
      if (!route || route.length < 2 || !levels || !levels.length) {
        if (routeSnapOffsets.size) routeSnapOffsets.clear();
        routeSnapCacheRef = null;
        routeSnapLevelsRef = null;
        return;
      }
      if (route === routeSnapCacheRef && levels === routeSnapLevelsRef) return;
      routeSnapCacheRef = route;
      routeSnapLevelsRef = levels;
      const next = new Map();
      const wayPts = new Map();
      const wayLayer = new Map();
      for (let i = 0; i < levels.length; i++) {
        const sp = levels[i];
        if (!sp || sp.k !== 'bridge' || !Array.isArray(sp.w)) continue;
        for (let idx = Math.max(0, sp.s); idx <= Math.min(route.length - 1, sp.e); idx++) {
          const wayId = sp.w[idx - sp.s];
          if (wayId === undefined || wayId === null) continue;
          if (!wayPts.has(wayId)) {
            wayPts.set(wayId, []);
            wayLayer.set(wayId, sp.l);
          }
          wayPts.get(wayId).push(route[idx]);
        }
      }
      if (!wayPts.size) {
        routeSnapOffsets = next;
        return;
      }
      const byWayAll = new Map();
      for (let i = 0; i < bridges.length; i++) {
        const br = bridges[i];
        if (!wayPts.has(br.wayId)) continue;
        if (br.layer !== wayLayer.get(br.wayId)) continue;
        if (!byWayAll.has(br.wayId)) byWayAll.set(br.wayId, []);
        byWayAll.get(br.wayId).push(br);
      }
      const latScale = 111320;
      const maxMatchM = 10.0;
      const maxShiftM = 8.5;
      for (const [wayId, pts] of wayPts) {
        const cands = byWayAll.get(wayId);
        if (!cands || !cands.length || !pts.length) continue;
        const dLats = [];
        const dLngs = [];
        for (let pIdx = 0; pIdx < pts.length; pIdx++) {
          const p = pts[pIdx];
          if (!p || !Number.isFinite(p.lat) || !Number.isFinite(p.lng)) continue;
          const lonScale = 111320 * Math.cos((p.lat * Math.PI) / 180);
          let bestDist = maxMatchM;
          let bestDLat = 0;
          let bestDLng = 0;
          let found = false;
          for (let cIdx = 0; cIdx < cands.length; cIdx++) {
            const br = cands[cIdx];
            ensurePrepared(br);
            const path = br.path;
            if (!path || path.length < 2) continue;
            for (let i = 0; i < path.length - 1; i++) {
              const a = path[i];
              const b = path[i + 1];
              const ax = (a.lng - p.lng) * lonScale;
              const ay = (a.lat - p.lat) * latScale;
              const bx = (b.lng - p.lng) * lonScale;
              const by = (b.lat - p.lat) * latScale;
              const dx = bx - ax;
              const dy = by - ay;
              const lenSq = dx * dx + dy * dy;
              let t = 0;
              if (lenSq > 0.001) t = Math.max(0, Math.min(1, -(ax * dx + ay * dy) / lenSq));
              const qx = ax + dx * t;
              const qy = ay + dy * t;
              const d = Math.hypot(qx, qy);
              if (d < bestDist) {
                bestDist = d;
                // Offset that moves OSM bridge point onto Google's route point.
                bestDLat = -qy / latScale;
                bestDLng = -qx / lonScale;
                found = true;
              }
            }
          }
          if (found) {
            dLats.push(bestDLat);
            dLngs.push(bestDLng);
          }
        }
        if (!dLats.length) continue;
        dLats.sort((a, b) => a - b);
        dLngs.sort((a, b) => a - b);
        const mid = Math.floor(dLats.length / 2);
        let dLat = dLats[mid];
        let dLng = dLngs[mid];
        const refLat = pts[0].lat;
        const lonScale = 111320 * Math.cos((refLat * Math.PI) / 180);
        const shiftM = Math.hypot(dLat * latScale, dLng * lonScale);
        if (shiftM > maxShiftM) {
          const k = maxShiftM / shiftM;
          dLat *= k;
          dLng *= k;
        }
        if (Number.isFinite(dLat) && Number.isFinite(dLng)) {
          next.set(wayId, { dLat, dLng });
        }
      }
      routeSnapOffsets = next;
    }

    // Nearest point on a bridge centerline + heading alignment cos.
    function projectOntoBridge(bridge, lat, lng, headingDeg) {
      ensurePrepared(bridge);
      if (!bridge.path || bridge.path.length < 2) return null;
      const snap = routeSnapOffsets.get(bridge.wayId);
      const qLat = snap ? lat - snap.dLat : lat;
      const qLng = snap ? lng - snap.dLng : lng;
      const latScale = 111320;
      const lonScale = 111320 * Math.cos((qLat * Math.PI) / 180);
      let bestDist = Infinity;
      let bestDistAlong = 0;
      let bestAlign = 1;
      for (let i = 0; i < bridge.path.length - 1; i++) {
        const a = bridge.path[i];
        const b = bridge.path[i + 1];
        const ax = (a.lng - qLng) * lonScale;
        const ay = (a.lat - qLat) * latScale;
        const bx = (b.lng - qLng) * lonScale;
        const by = (b.lat - qLat) * latScale;
        const dx = bx - ax;
        const dy = by - ay;
        const lenSq = dx * dx + dy * dy;
        let t = 0;
        if (lenSq > 0.001) t = Math.max(0, Math.min(1, -(ax * dx + ay * dy) / lenSq));
        const d = Math.hypot(ax + dx * t, ay + dy * t);
        if (d < bestDist) {
          bestDist = d;
          bestDistAlong = bridge.cum[i] + (bridge.cum[i + 1] - bridge.cum[i]) * t;
          if (typeof headingDeg === 'number' && Number.isFinite(headingDeg)) {
            bestAlign = headingAlignCos(headingDeg, compassBearingDeg(a, b));
          } else {
            bestAlign = 1;
          }
        }
      }
      return { dist: bestDist, distAlong: bestDistAlong, align: bestAlign };
    }

    const TRAFFIC_FLOWS = [
      // 0 = Green (clear): sparse, fast-moving
      { speed: 13, cars: [0, 3], bikes: 1, count: 3, spacing: 58, types: ['car', 'bike', 'car'] },
      // 1 = Yellow (moderate): medium speed, little crowded
      { speed: 5.5, cars: [0, 1, 3, 5], bikes: 1, count: 8, spacing: 21, types: ['car', 'bike', 'car', 'bus', 'car', 'bike', 'truck', 'car'] },
      // 2 = Red (heavy jam): dense, very slow crawl
      { speed: 0.85, cars: [0, 1, 2, 3, 4, 5], bikes: 2, count: 18, spacing: 8.5,
        types: ['car', 'bus', 'bike', 'car', 'truck', 'bike', 'car', 'car', 'bike', 'truck', 'car', 'bus', 'bike', 'car', 'car', 'bus', 'car', 'bike'] },
    ];

    function directionTraffic(pool, dir, state) {
      if (!state?.spans?.length || !state.route?.length) return 0;
      let congestion = 0;
      const { road, crossingDistance } = pool;
      for (const offset of [-35, 0, 35]) {
        const distance = crossingDistance + offset;
        if (distance < pool.start || distance > pool.end) continue;
        const before = interpolateLatLngAtDist(road, distance - dir * 3);
        const after = interpolateLatLngAtDist(road, distance + dir * 3);
        const sample = interpolateLatLngAtDist(road, distance);
        const scale = Math.cos(sample.lat * Math.PI / 180) * 111320;
        const hx = (after.lng - before.lng) * scale, hy = (after.lat - before.lat) * 111320;
        const headingLength = Math.hypot(hx, hy);
        if (!headingLength) continue;
        let best = 7, code = 0;
        for (let i = 0; i < state.route.length - 1; i++) {
          const a = state.route[i], b = state.route[i + 1];
          const x = (a.lng - sample.lng) * scale, y = (a.lat - sample.lat) * 111320;
          const dx = (b.lng - a.lng) * scale, dy = (b.lat - a.lat) * 111320;
          const length = Math.hypot(dx, dy);
          if (!length || (dx * hx + dy * hy) < 0.9 * length * headingLength) continue;
          const t = Math.max(0, Math.min(1, -(x * dx + y * dy) / (length * length)));
          const gap = Math.hypot(x + dx * t, y + dy * t);
          if (gap >= best) continue;
          best = gap;
          const elevated = (state.levels || []).some(sp => i >= sp.s && i <= sp.e &&
            (sp.k === 'tunnel' || (sp.k === 'bridge' && sp.l !== 0)));
          code = elevated ? 0 : (state.spans.find(sp => i >= sp.s && i < sp.e)?.c || 0);
        }
        congestion = Math.max(congestion, code === 2 ? 2 : code === 1 ? 1 : 0);
      }
      return congestion;
    }

    function updateTrafficFlow(pool, state) {
      if (pool.route === state?.route && pool.spans === state?.spans && pool.levels === state?.levels) return;
      pool.route = state?.route;
      pool.spans = state?.spans;
      pool.levels = state?.levels;
      for (const flow of pool.flows) {
        flow.profile = TRAFFIC_FLOWS[directionTraffic(pool, flow.dir, state)];
      }
    }

    function drawMiniCar3D(c, x, y, angleRad, color, scale, kind) {
      const bike = kind === 'bike';
      const bus = kind === 'bus';
      const truck = kind === 'truck';
      const len = (bike ? 7.4 : bus ? 22 : truck ? 19 : 11.5) * scale;
      const wid = (bike ? 2.7 : bus || truck ? 6.5 : 5.4) * scale;
      c.save();
      c.translate(x, y);
      c.rotate(angleRad);
      if (bike) {
        c.fillStyle = '#0F172A';
        c.fillRect(-len / 2, -wid * 0.26, len, wid * 0.52);
        c.fillStyle = color;
        c.fillRect(-len * 0.31, -wid / 2, len * 0.63, wid);
        c.fillStyle = '#F8FAFC';
        c.fillRect(len * 0.26, -wid * 0.28, len * 0.16, wid * 0.56);
        c.restore();
        return;
      }
      // Ground shadow
      c.fillStyle = 'rgba(2, 6, 23, 0.45)';
      c.fillRect(-len * 0.52, -wid * 0.36 + 1.5, len * 1.04, wid * 1.02);
      // Lower body chassis
      c.fillStyle = color;
      c.fillRect(-len * 0.5, -wid * 0.5, len, wid);
      if (bus) {
        c.fillStyle = '#1E3A5F';
        for (let i = -3; i <= 3; i++) c.fillRect(i * len * 0.105 - len * 0.035, -wid * 0.36, len * 0.075, wid * 0.72);
      } else if (truck) {
        c.fillStyle = '#CBD5E1';
        c.fillRect(-len * 0.43, -wid * 0.38, len * 0.63, wid * 0.76);
        c.fillStyle = '#334155';
        c.fillRect(len * 0.31, -wid * 0.36, len * 0.08, wid * 0.72);
      } else {
        // Raised roof / cabin
        c.fillStyle = 'rgba(15, 23, 42, 0.65)';
        c.fillRect(-len * 0.22, -wid * 0.38, len * 0.46, wid * 0.76);
        c.fillStyle = color;
        c.fillRect(-len * 0.14, -wid * 0.30, len * 0.28, wid * 0.60);
      }
      // Headlights & taillights
      c.fillStyle = '#FEF08A';
      c.fillRect(len * 0.44, -wid * 0.42, 1.8 * scale, 1.4 * scale);
      c.fillRect(len * 0.44, wid * 0.28, 1.8 * scale, 1.4 * scale);
      c.fillStyle = '#EF4444';
      c.fillRect(-len * 0.5, -wid * 0.42, 1.5 * scale, 1.4 * scale);
      c.fillRect(-len * 0.5, wid * 0.28, 1.5 * scale, 1.4 * scale);
      c.restore();
    }

    function projectCarOnRoad(road, distance, direction, projection, offset, leftHandTraffic, elevation) {
      // Use the occupied segment for both position and heading. A look-ahead
      // into the next segment points across a corner instead of down the road.
      let start = 0, end = road.path.length - 1;
      while (end - start > 1) {
        const mid = (start + end) >> 1;
        if (road.cum[mid] < distance || (road.cum[mid] === distance && direction > 0)) start = mid;
        else end = mid;
      }
      const length = road.cum[end] - road.cum[start];
      if (length <= 0) return null;
      if (offset && !road.laneEdges) road.laneEdges = deckGroundEdges(road.path, 3);
      const side = (direction > 0) === leftHandTraffic ? 1 : 0;
      const lanePoint = i => {
        const center = road.path[i];
        if (!offset) return center;
        const edge = road.laneEdges[i][side];
        return {
          lat: center.lat + (edge.lat - center.lat) * offset / 3,
          lng: center.lng + (edge.lng - center.lng) * offset / 3,
        };
      };
      const a = lanePoint(start), b = lanePoint(end);
      const t = (distance - road.cum[start]) / length;
      const project = fraction => {
        const point = { lat: a.lat + (b.lat - a.lat) * fraction, lng: a.lng + (b.lng - a.lng) * fraction };
        const screen = projection.fromLatLngToContainerPixel(new google.maps.LatLng(point.lat, point.lng));
        return screen && elevation ? { x: screen.x, y: screen.y - elevation(start, point) } : screen;
      };
      const p = project(t);
      const before = project(Math.max(0, t - 3 / length));
      const after = project(Math.min(1, t + 3 / length));
      if (![p, before, after].every(pt => pt && Number.isFinite(pt.x) && Number.isFinite(pt.y))) return null;
      const dx = (after.x - before.x) * direction;
      const dy = (after.y - before.y) * direction;
      if (Math.hypot(dx, dy) < 0.01) return null;
      return { x: p.x, y: p.y, angle: Math.atan2(dy, dx) };
    }

    let routeVehicleScene;
    function drawRouteVehicles(c, projection, byWay, state, vw, vh, zoom, tilt, dtSec) {
      if (!state?.routeVehicles || state.vehiclesOn === false || state.dotted || !(state.route?.length >= 2)) return false;
      const path = state.route;
      if (!routeVehicleScene || routeVehicleScene.path !== path || routeVehicleScene.spans !== state.spans ||
          routeVehicleScene.levels !== state.levels) {
        const cum = computeCumDist(path);
        const codes = new Int8Array(path.length - 1);
        for (const sp of state.spans || []) codes.fill(sp.c === 2 ? 2 : sp.c === 1 ? 1 : 0, sp.s, sp.e);
        for (const sp of state.levels || []) {
          if (sp.k === 'tunnel') codes.fill(-1, sp.s, sp.e + 1);
        }
        const sections = [];
        for (let i = 0; i < codes.length;) {
          const first = i++;
          while (i < codes.length && codes[i] === codes[first]) i++;
          if (codes[first] < 0) continue;
          const start = cum[first], end = cum[i];
          const windows = Math.ceil((end - start) / 140);
          for (let w = 0; w < windows; w++) {
            const a = start + (end - start) * w / windows;
            const b = start + (end - start) * (w + 1) / windows;
            if (b - a >= 12) sections.push({ start: a, end: b, code: codes[first] });
          }
        }
        routeVehicleScene = { path, cum, spans: state.spans, levels: state.levels, sections,
          phases: routeVehicleScene?.phases || [0, 0, 0] };
      }
      const scene = routeVehicleScene;
      const best = new Array(3);
      const remainingFrom = scene.cum[Math.max(0, state.progressSegIdx || 0)] || 0;
      for (const section of scene.sections) {
        if (section.end <= remainingFrom) continue;
        const mid = interpolateLatLngAtDist(scene, (section.start + section.end) / 2);
        const screen = projection.fromLatLngToContainerPixel(new google.maps.LatLng(mid.lat, mid.lng));
        if (!screen || !Number.isFinite(screen.x) || !Number.isFinite(screen.y) ||
            screen.x < -70 || screen.x > vw + 70 || screen.y < -70 || screen.y > vh + 70) continue;
        const score = Math.hypot(screen.x - vw / 2, screen.y - vh / 2);
        if (score < (best[section.code]?.score ?? Infinity)) best[section.code] = { ...section, score };
      }
      for (const section of best) {
        if (!section) continue;
        const { start, end, code } = section;
        const length = end - start;
        const profile = TRAFFIC_FLOWS[code];
        const count = Math.max(1, Math.min(profile.count, Math.floor(length / (code === 0 ? 35 : profile.spacing))));
        const cycle = length + 10;
        scene.phases[code] += profile.speed * dtSec;
        for (let i = 0; i < count; i++) {
          const offset = (scene.phases[code] + (i + 0.5) * cycle / count) % cycle;
          if (offset >= length || start + offset < remainingFrom) continue;
          const lift = (index, point) => byWay.size ? liftForPoint(byWay, state, index, point,
            compassBearingDeg(path[index], path[index + 1]), zoom, tilt) : 0;
          const p = projectCarOnRoad(scene, start + offset, 1, projection, 0, true, lift);
          if (!p || p.x < -20 || p.x > vw + 20 || p.y < -20 || p.y > vh + 20) continue;
          c.save();
          c.globalAlpha *= Math.min(1, offset / 6, (length - offset) / 6);
          drawMiniCar3D(c, p.x, p.y, p.angle, CAR_COLORS[i % CAR_COLORS.length], 0.85, profile.types[i]);
          c.restore();
        }
      }
      return best.some(Boolean);
    }

    function drawGroundVehicles(c, projection, vw, vh, zoom, dtSec, state, pools = activeCarPools, limit = Infinity) {
      const scale = Math.max(0.8, Math.min(1.8, 2 ** ((zoom - 17) * 0.35)));
      for (const pool of pools.values()) {
        if (limit <= 0) break;
        updateTrafficFlow(pool, state);
        const { road, start, end, flows } = pool;
        const length = end - start;
        const cycle = length + 20;
        const slots = Math.min(6, Math.max(1, Math.floor(cycle / 14)));
        for (const flow of flows) {
          const { dir, profile, color } = flow;
          flow.phase = (flow.phase + profile.speed * dtSec) % cycle;
          const draw = (slot, bike) => {
            const offset = (flow.phase + slot * cycle / slots) % cycle;
            if (offset <= 0 || offset >= length) return;
            const dist = dir > 0 ? start + offset : end - offset;
            const lane = bike ? (road.oneWay ? 1.2 : 1.75) : (road.oneWay ? 0 : 0.9);
            const p = projectCarOnRoad(road, dist, dir, projection, lane, state?.leftHandTraffic !== false);
            if (limit <= 0 || !p || p.x < -10 || p.y < -10 || p.x > vw + 10 || p.y > vh + 10) return;
            limit--;
            c.save();
            c.globalAlpha *= Math.min(1, offset / 14, (length - offset) / 14);
            drawMiniCar3D(c, p.x, p.y, p.angle, bike ? '#93C5FD' : color, scale, bike ? 'bike' : profile === TRAFFIC_FLOWS[2] ? profile.types[slot] : 'car');
            c.restore();
          };
          for (const slot of new Set(profile.cars.map(i => Math.floor(i * slots / 6)))) draw(slot, false);
          for (let i = 0; i < profile.bikes; i++) draw(0.48 + i * slots / 2, true);
        }
      }
    }

    function drawMaskedGroundCars(projection, vw, vh, dpr, zoom, dtSec, fade, occluders, state) {
      if (!activeCarPools.size) return;
      if (!carCanvas) {
        carCanvas = document.createElement('canvas');
        carContext = carCanvas.getContext('2d');
      }
      if (!carContext) return;
      const w = Math.round(vw * dpr), h = Math.round(vh * dpr);
      if (carCanvas.width !== w) carCanvas.width = w;
      if (carCanvas.height !== h) carCanvas.height = h;
      carContext.setTransform(dpr, 0, 0, dpr, 0, 0);
      carContext.clearRect(0, 0, vw, vh);
      carContext.save();
      carContext.globalAlpha = fade;
      drawGroundVehicles(carContext, projection, vw, vh, zoom, dtSec, state);
      carContext.globalAlpha = 1;
      carContext.fillStyle = '#000';
      carContext.globalCompositeOperation = 'destination-out';
      for (const [left, right] of occluders) {
        traceRibbon(carContext, left, right);
        carContext.fill();
      }
      carContext.restore();
      ctx.save();
      ctx.globalCompositeOperation = 'destination-over';
      ctx.drawImage(carCanvas, 0, 0, vw, vh);
      ctx.restore();
    }

    function sameGroundRoad(a, b) {
      return a === b || (a.oneWay === b.oneWay && a.path.length === b.path.length &&
        a.path.every((p, i) => p.lat === b.path[i].lat && p.lng === b.path[i].lng));
    }

    // Clip each real road segment to the screen. Both endpoints may be off-screen
    // even when a long, straight road passes through the entire view.
    function visibleStreetSpan(road, projection, width, height, minLength = 24) {
      let best = null;
      let current = null;
      let a;
      for (let i = 0; i < road.path.length; i++) {
        const point = road.path[i];
        const b = projection.fromLatLngToContainerPixel(new google.maps.LatLng(point.lat, point.lng));
        if (a && b && Number.isFinite(a.x + a.y + b.x + b.y)) {
          const dx = b.x - a.x, dy = b.y - a.y;
          let first = 0, last = 1;
          for (const [p, q] of [[-dx, a.x], [dx, width - a.x], [-dy, a.y], [dy, height - a.y]]) {
            if (p < 0) first = Math.max(first, q / p);
            else if (p > 0) last = Math.min(last, q / p);
            else if (q < 0) last = -1;
          }
          if (first < last) {
            const distance = road.cum[i] - road.cum[i - 1];
            const start = road.cum[i - 1] + first * distance;
            const end = road.cum[i - 1] + last * distance;
            current = current && first === 0 ? { start: current.start, end } : { start, end };
            if (!best || current.end - current.start > best.end - best.start) best = current;
            if (last < 1) current = null;
          } else current = null;
        } else current = null;
        a = b;
      }
      if (!best || best.end - best.start < minLength) return null;
      const mid = (best.start + best.end) / 2;
      return { start: Math.max(best.start, mid - 525), end: Math.min(best.end, mid + 525) };
    }

    function syncStreetPools(projection, width, height, cull) {
      const candidates = [];
      function consider(id, road) {
        if (activeCarPools.has(id)) return;
        const span = visibleStreetSpan(road, projection, width, height);
        if (!span) return;
        const middle = (span.start + span.end) / 2;
        const p = interpolateLatLngAtDist(road, middle);
        const screen = projection.fromLatLngToContainerPixel(new google.maps.LatLng(p.lat, p.lng));
        if (!screen) return;
        const directionBonus = road.oneWay || road.twoWayConfirmed ? 24 : 0;
        const score = Math.hypot(screen.x - width / 2, screen.y - height / 2) - Math.min(90, span.end - span.start) -
          18 * road.priority - directionBonus;
        candidates.push({ id, road, span, middle, score });
      }
      for (const [id, road] of trafficRoads) consider(id, road);
      // The installed regional pack can supply known nearby streets while the
      // viewport request is pending or the device is offline.
      if (cull) {
        for (const [id, road] of packRoads) {
          const b = road.bounds;
          if (trafficRoads.has(id) || b.maxLat < cull.s || b.minLat > cull.n ||
              b.maxLng < cull.w || b.minLng > cull.e) continue;
          consider(id, road);
        }
      }
      const next = new Map();
      for (const { id, road, span, middle } of candidates.sort((a, b) => a.score - b.score).slice(0, 12)) {
        const previous = streetPools.get(id);
        if (previous?.road === road && Math.abs(previous.start - span.start) < 5 &&
            Math.abs(previous.end - span.end) < 5) {
          next.set(id, previous);
          continue;
        }
        const allowTwoWay = !road.oneWay && !!road.twoWayConfirmed;
        const flows = (allowTwoWay ? [1, -1] : [1]).map((dir, i) => {
          const prior = previous?.flows.find(flow => flow.dir === dir);
          const shift = dir > 0 ? (previous?.start ?? span.start) - span.start :
            span.end - (previous?.end ?? span.end);
          const cycle = span.end - span.start + 20;
          const phase = prior ? ((prior.phase + shift) % cycle + cycle) % cycle : (id % 19) + 12 * i;
          return { dir, phase };
        });
        next.set(id, { road, ...span, crossingDistance: middle, flows });
      }
      streetPools = next;
    }

    function verifiedStreetGroups(road, dir, path, spans) {
      if (path.length < 2 || (dir !== 1 && (dir !== -1 || road.oneWay))) return [];
      const detailed = densifyLatLng(path, 10)
        .filter((point, i, points) => i === 0 || distMeters(point, points[i - 1]) > 0.1);
      if (detailed.length < 2) return [];
      let previous = null;
      // Reject the whole sample when Google returned a detour, a U-turn,
      // or an adjacent carriageway. Transfer only its congestion intervals
      // to the mapped road, which remains the vehicle geometry.
      for (let i = 0; i < detailed.length; i++) {
        const point = detailed[i];
        const before = detailed[Math.max(0, i - 1)];
        const after = detailed[Math.min(detailed.length - 1, i + 1)];
        const heading = compassBearingDeg(before, after) + (dir === -1 ? 180 : 0);
        const match = projectOntoBridge(road, point.lat, point.lng, heading);
        if (!match || match.dist > 9 || match.align < 0.78 ||
            (previous !== null && (match.distAlong - previous) * dir < -2)) return [];
        previous = match.distAlong;
      }
      const codes = new Int8Array(path.length - 1).fill(-1);
      for (const span of spans) {
        if (span.c >= 0 && span.c <= 2) codes.fill(span.c, span.s, span.e);
      }
      const groups = [];
      for (let i = 0; i < codes.length;) {
        const start = i++;
        while (i < codes.length && codes[start] === codes[i]) i++;
        const code = codes[start];
        if (code < 0) continue;
        const first = path[start], last = path[i];
        const from = projectOntoBridge(road, first.lat, first.lng).distAlong;
        const to = projectOntoBridge(road, last.lat, last.lng).distAlong;
        if ((to - from) * dir < 5) continue;
        groups.push({ start: Math.min(from, to), end: Math.max(from, to), code });
      }
      return groups.sort((a, b) => a.start - b.start);
    }

    function requestBrowseTraffic(state, now) {
      if (!trafficProbeListener || !state?.baseTraffic || state.navMode || now < nextTrafficProbeMs) return;
      const candidates = [];
      for (const [id, pool] of streetPools) {
        if (pool.end - pool.start < 70) continue;
        // A route response can verify a direction even where OSM has no
        // explicit direction tag. A tagged one-way is never probed in reverse.
        for (const dir of pool.road.oneWay ? [1] : [1, -1]) {
          const key = id + ':' + dir;
          const last = attemptedTrafficProbes.get(key) ?? -Infinity;
          candidates.push({ id, pool, dir, key, last });
        }
      }
      candidates.sort((a, b) => {
        const freshA = now - a.last < BROWSE_TRAFFIC_TTL;
        const freshB = now - b.last < BROWSE_TRAFFIC_TTL;
        return Number(freshA) - Number(freshB) || a.last - b.last ||
          b.pool.road.priority - a.pool.road.priority || (b.pool.end - b.pool.start) - (a.pool.end - a.pool.start);
      });
      const first = candidates[0];
      const second = first && (candidates.find(candidate => candidate.id !== first.id) || candidates[1]);
      const probes = [first, second].filter(Boolean).map(({ id, pool, dir, key }) => {
        const distances = [pool.start + 8, (pool.start + pool.end) / 2, pool.end - 8];
        if (dir < 0) distances.reverse();
        attemptedTrafficProbes.delete(key);
        attemptedTrafficProbes.set(key, now);
        return [id, dir, ...distances.flatMap(d => {
          const p = interpolateLatLngAtDist(pool.road, d);
          return [p.lat, p.lng];
        })];
      });
      if (!probes.length) return;
      while (attemptedTrafficProbes.size > 64) attemptedTrafficProbes.delete(attemptedTrafficProbes.keys().next().value);
      nextTrafficProbeMs = now + 60_000;
      trafficProbeListener(probes);
    }

    function streetFlowGroups(pool, flow, sample, allowUnsampled) {
      if (flow.sample === sample && flow.allowUnsampled === allowUnsampled) return flow.groups;
      const groups = [];
      const add = (start, end, code) => {
        if (end <= start) return;
        const previous = flow.groups?.find(group => group.code === code &&
          Math.abs(group.start - start) < 5 && Math.abs(group.end - end) < 5);
        groups.push({ start, end, code, phase: previous?.phase ?? flow.phase });
      };
      let cursor = pool.start;
      for (const band of sample?.groups || []) {
        const start = Math.max(cursor, band.start);
        const end = Math.min(pool.end, band.end);
        if (end <= start) continue;
        if (allowUnsampled) add(cursor, start, -1);
        add(start, end, band.code);
        cursor = end;
      }
      if (allowUnsampled) add(cursor, pool.end, -1);
      flow.sample = sample;
      flow.allowUnsampled = allowUnsampled;
      flow.groups = groups;
      return groups;
    }

    function drawStreetTraffic(c, projection, vw, vh, zoom, dtSec, state, now) {
      const batches = [];
      const scale = Math.max(0.8, Math.min(1.45, 2 ** ((zoom - 17) * 0.25)));
      for (const [id, pool] of streetPools) {
        const { road } = pool;
        const pixelsPerMetre = Math.max(0.02, metresToPixels(1, road.path[0].lat, zoom));
        for (const flow of pool.flows) {
          const reading = state?.baseTraffic ? browseSamples.get(id + ':' + flow.dir) : null;
          const sample = reading && reading.expires > now && sameGroundRoad(reading.road, road) ? reading : null;
          const allowUnsampled = road.oneWay || road.twoWayConfirmed;
          for (const group of streetFlowGroups(pool, flow, sample, allowUnsampled)) {
            const profile = TRAFFIC_FLOWS[group.code] || UNSAMPLED_FLOW;
            const length = group.end - group.start;
            if (length < 8) continue;
            const spacing = Math.max(profile.spacing, 10 * scale / pixelsPerMetre);
            const desired = Math.min(profile.count, Math.max(1, Math.floor(length / spacing)));
            batches.push({ road, flow, group, profile, spacing, desired, count: 0 });
          }
        }
      }

      // Reserve a slot on each eligible road, then give the spare slots
      // to denser stretches (red > yellow > green) so jams are unmistakably crowded.
      let slots = 64;
      const reserved = new Set();
      for (const batch of batches) {
        if (!slots) break;
        if (reserved.has(batch.road)) continue;
        batch.count = 1;
        reserved.add(batch.road);
        slots--;
      }
      batches.sort((a, b) => b.group.code - a.group.code);
      for (const batch of batches) {
        const extra = Math.min(slots, batch.desired - batch.count);
        batch.count += extra;
        slots -= extra;
      }

      for (const { road, flow, group, profile, spacing, count } of batches) {
        const { start, end } = group;
        const length = end - start;
        const cycle = length + spacing * 0.35;
        group.phase = (group.phase + profile.speed * dtSec) % cycle;
        if (group.code < 0) flow.phase = group.phase;
        for (let i = 0; i < count; i++) {
          const offset = (group.phase + (i + 0.5) * cycle / count) % cycle;
          if (offset >= length) continue;
          const kind = profile.types[i];
          const lane = (!road.oneWay && road.twoWayConfirmed) ? 0.9 : 0;
          const p = projectCarOnRoad(road, flow.dir > 0 ? start + offset : end - offset,
            flow.dir, projection, lane, state?.leftHandTraffic !== false);
          if (!p || p.x < -10 || p.y < -10 || p.x > vw + 10 || p.y > vh + 10) continue;
          c.save();
          c.globalAlpha *= Math.min(1, offset / 8, (length - offset) / 8);
          drawMiniCar3D(c, p.x, p.y, p.angle, kind === 'bike' ? '#93C5FD' : CAR_COLORS[i % CAR_COLORS.length], scale, kind);
          c.restore();
        }
      }
      // Keep eligible streams ticking through short gaps between vehicles.
      return batches.length > 0;
    }

    function syncVisibleCarPools(visibleBridges, projection, vw, vh) {
      const candidates = new Map();
      for (const br of visibleBridges) {
        if (br.layer <= 0 || !br.crossings.length) continue;
        ensurePrepared(br);
        const ramps = getRampLengths(br);
        const roads = br.fromLive ? liveRoads : packRoads;
        for (const [distance, , , roadId] of br.crossings) {
          const road = roads.get(roadId);
          // Short isolated links leave no room for a recognizable approach and
          // exit beneath the deck. Do not loop a car across those fragments.
          if (!road || (!road.oneWay && !road.twoWayConfirmed) || road.totalLength < 38 ||
              deckLayerAt(br, distance, ramps.startRampM, ramps.endRampM) < 0.55) continue;
          const crossing = interpolateLatLngAtDist(br, distance);
          const p = projection.fromLatLngToContainerPixel(new google.maps.LatLng(crossing.lat, crossing.lng));
          const pool = activeCarPools.get(roadId);
          const margin = pool ? 160 : 90;
          if (!p || !Number.isFinite(p.x) || !Number.isFinite(p.y) ||
              p.x < -margin || p.y < -margin || p.x > vw + margin || p.y > vh + margin) continue;
          const score = Math.hypot(p.x - vw / 2, p.y - vh / 2);
          if (score >= (candidates.get(roadId)?.score ?? Infinity)) continue;
          candidates.set(roadId, { roadId, road, crossing, score });
        }
      }

      const keep = new Set();
      const sorted = Array.from(candidates.values()).sort((a, b) => a.score - b.score);
      for (const { roadId, road, crossing } of sorted) {
        if (keep.size >= 14) break;
        const existing = activeCarPools.get(roadId);
        const sameRoad = existing && sameGroundRoad(existing.road, road);
        if (sameRoad) {
          const anchor = projection.fromLatLngToContainerPixel(
            new google.maps.LatLng(existing.crossing.lat, existing.crossing.lng));
          if (anchor && anchor.x >= -160 && anchor.y >= -160 && anchor.x <= vw + 160 && anchor.y <= vh + 160) {
            existing.road = road;
            keep.add(roadId);
            continue;
          }
        }
        const position = projectOntoBridge(road, crossing.lat, crossing.lng);
        if (!position || position.dist > 4) continue;
        const start = Math.max(0, position.distAlong - 150);
        const end = Math.min(road.totalLength, position.distAlong + 150);
        if (end - start < 20) continue;
        const directions = road.twoWayConfirmed ? [1, -1] : road.oneWay ? [1] : [];
        const flows = directions.map((dir, i) => ({
          dir,
          phase: Math.max(0, (dir > 0 ? position.distAlong - start : end - position.distAlong) - 18),
          profile: TRAFFIC_FLOWS[0],
          color: CAR_COLORS[(roadId + i) % CAR_COLORS.length],
        }));
        activeCarPools.set(roadId, { road, crossing, crossingDistance: position.distAlong, start, end, flows });
        keep.add(roadId);
      }
      for (const id of activeCarPools.keys()) if (!keep.has(id)) activeCarPools.delete(id);
    }

    function sampleMark(path, cumulative, distance) {
      let lo = 0, hi = path.length - 1;
      while (hi - lo > 1) {
        const mid = (lo + hi) >> 1;
        if (cumulative[mid] <= distance) lo = mid;
        else hi = mid;
      }
      const length = cumulative[hi] - cumulative[lo];
      const t = length > 0 ? (distance - cumulative[lo]) / length : 0;
      return { ...lerpPt(path[lo], path[hi], t), segment: lo, t };
    }

    function drawRoadDashes(c, path, bridge, markings, width) {
      c.save();
      c.strokeStyle = 'rgba(248, 250, 252, 0.88)';
      c.lineWidth = width;
      c.lineCap = 'butt';
      c.beginPath();
      const dashLength = 5;
      const offset = bridge.startDist - dashLength;
      for (const mark of roadMarkOffsets(offset, bridge.totalLength + dashLength, 11, 2)) {
        if (mark === 0) continue;
        const distance = mark - dashLength;
        const a = sampleMark(path, bridge.cum, Math.max(0, distance));
        const b = sampleMark(path, bridge.cum, Math.min(bridge.totalLength, distance + dashLength));
        // Leave the merging area and the exposed end of a ramp clear.
        if (markings[a.segment].coverage < 0.65 || markings[b.segment + 1].coverage < 0.65) continue;
        c.moveTo(a.x, a.y);
        for (let i = a.segment + 1; i <= b.segment; i++) c.lineTo(path[i].x, path[i].y);
        c.lineTo(b.x, b.y);
      }
      c.stroke();
      c.restore();
    }

    function drawOneWayArrows(c, centerTop, bridge, markings, realHalfW) {
      const size = Math.max(6.5, Math.min(10.5, realHalfW * 1.15));
      const arrowSprite = sprites && sprites.arrow;
      for (const distance of roadMarkOffsets(bridge.startDist, bridge.totalLength, 42, 21)) {
        const p = sampleMark(centerTop, bridge.cum, distance);
        if (markings[p.segment].coverage < 0.85 || markings[p.segment + 1].coverage < 0.85) continue;
        const a = centerTop[p.segment], b = centerTop[p.segment + 1];
        const mx = p.x, my = p.y;
        const angle = Math.atan2(b.y - a.y, b.x - a.x);
        c.save();
        c.translate(mx, my);
        c.rotate(angle);
        if (arrowSprite && c.drawImage) {
          c.drawImage(arrowSprite, -size * 0.5, -size * 0.5, size, size);
        } else {
          const half = size * 0.45;
          c.fillStyle = 'rgba(248, 250, 252, 0.88)';
          c.beginPath();
          c.moveTo(half, 0);
          c.lineTo(-half * 0.8, -half * 0.65);
          c.lineTo(-half * 0.35, 0);
          c.lineTo(-half * 0.8, half * 0.65);
          c.closePath();
          c.fill();
        }
        c.restore();
      }
    }

    function drawBridgeLabel(c, centerTop, name, vw, vh, usedLabels) {
      if (!name || centerTop.length < 4) return;
      const key = name.toLowerCase();
      if (usedLabels && usedLabels[key]) return;
      const midIdx = Math.floor(centerTop.length / 2);
      const a = centerTop[Math.max(0, midIdx - 2)];
      const b = centerTop[Math.min(centerTop.length - 1, midIdx + 2)];
      const m = centerTop[midIdx];
      if (m.x < 24 || m.x > vw - 24 || m.y < 85 || m.y > vh - 85) return;
      const spanPx = Math.hypot(
        centerTop[centerTop.length - 1].x - centerTop[0].x,
        centerTop[centerTop.length - 1].y - centerTop[0].y
      );
      if (spanPx < 130) return;
      let angle = Math.atan2(b.y - a.y, b.x - a.x);
      if (angle > Math.PI / 2) angle -= Math.PI;
      if (angle < -Math.PI / 2) angle += Math.PI;
      if (usedLabels) usedLabels[key] = true;
      c.save();
      c.translate(m.x, m.y);
      c.rotate(angle);
      c.font = '700 10.5px system-ui, -apple-system, sans-serif';
      c.textAlign = 'center';
      c.textBaseline = 'middle';
      c.lineWidth = 3.2;
      c.strokeStyle = 'rgba(15, 23, 42, 0.90)';
      c.strokeText(name, 0, 0);
      c.fillStyle = '#F8FAFC';
      c.fillText(name, 0, 0);
      c.restore();
    }

    function drawPierColumn(c, bx, by, pierHalfW, lift, deckThick, shadowDx, shadowDy, h) {
      const shaftTopY = by - lift + deckThick * 0.72;
      const shaftBotY = by + 2;
      const shaftH = shaftBotY - shaftTopY;
      if (shaftH <= 2) return;

      c.fillStyle = 'rgba(2, 6, 23, 0.36)';
      c.beginPath();
      c.ellipse(
        bx + shadowDx * 0.25 * h,
        by + shadowDy * 0.25 * h,
        pierHalfW * 1.45,
        pierHalfW * 0.80,
        0,
        0,
        Math.PI * 2
      );
      c.fill();

      const pierSprite = sprites && sprites.pier;
      if (pierSprite && c.drawImage) {
        c.drawImage(pierSprite, bx - pierHalfW, shaftTopY, pierHalfW * 2, shaftH);
        return;
      }

      c.fillStyle = '#CBD5E1';
      traceQuad(
        c,
        { x: bx - pierHalfW, y: shaftTopY },
        { x: bx + pierHalfW, y: shaftTopY },
        { x: bx + pierHalfW, y: shaftBotY },
        { x: bx - pierHalfW, y: shaftBotY }
      );
      c.fill();
      c.fillStyle = '#475569';
      traceQuad(
        c,
        { x: bx, y: shaftTopY },
        { x: bx + pierHalfW, y: shaftTopY },
        { x: bx + pierHalfW, y: shaftBotY },
        { x: bx, y: shaftBotY }
      );
      c.fill();
    }

    function getTrafficColorForSeg(segIdx, spans) {
      if (!spans || !spans.length) return null;
      for (let i = 0; i < spans.length; i++) {
        const sp = spans[i];
        if (segIdx >= sp.s && segIdx < sp.e) {
          if (sp.c === 2) return { core: '#EF4444', casing: '#7F1D1D' };
          if (sp.c === 1) return { core: '#FBBF24', casing: '#78350F' };
          if (sp.c === 3) return { core: '#22C55E', casing: '#14532D' };
        }
      }
      return null;
    }

    function liftForPoint(byWay, routeState, index, point, heading, zoom, tilt, maxDistance = 9) {
      const span = (routeState.levels || []).find(s => s.k === 'bridge' && index >= s.s && index <= s.e);
      const candidates = span && byWay.get(span.w[index - span.s]);
      let closest = maxDistance;
      let lift = 0;
      for (const bridge of candidates || []) {
        if (bridge.layer !== span.l) continue;
        const match = projectOntoBridge(bridge, point.lat, point.lng, heading);
        if (!match || match.dist > closest || match.align < 0.68) continue;
        closest = match.dist;
        const ramps = getRampLengths(bridge);
        const level = deckLayerAt(bridge, match.distAlong, ramps.startRampM, ramps.endRampM);
        lift = computeDeckLiftPx(bridge.oneWay, level, zoom, tilt, point.lat);
      }
      return lift;
    }

    function drawForegroundRoute(c, projection, byWay, zoom, tilt, state, cull) {
      const route = state.route;
      const split = state.progressPt ? state.progressSegIdx : -1;
      let run = [];
      let style = null;
      const flush = () => {
        if (run.length >= 2 && style) {
          const dotted = state.dotted && !style.done;
          strokePath(c, run, style.casing, dotted ? 10 : 9.5, dotted ? [0, 13] : null, 'round');
          strokePath(c, run, style.core, dotted ? 7.5 : 6, dotted ? [0, 13] : null, 'round');
        }
        run = [];
      };
      const paint = (a, b, index, done) => {
        const pad = 0.001;
        if (cull && ((a.lat < cull.s - pad && b.lat < cull.s - pad) ||
            (a.lat > cull.n + pad && b.lat > cull.n + pad) ||
            (a.lng < cull.w - pad && b.lng < cull.w - pad) ||
            (a.lng > cull.e + pad && b.lng > cull.e + pad))) {
          flush();
          return;
        }
        const nextStyle = done ? { core: '#64748B', casing: '#1E293B', done: true }
          : (getTrafficColorForSeg(index, state.spans) || { core: state.activeColor, casing: state.casingColor });
        const heading = compassBearingDeg(a, b);
        const mapped = (state.levels || []).some(span => span.k === 'bridge' && index >= span.s &&
          index <= span.e && byWay.has(span.w[index - span.s]));
        const samples = mapped ? densifyLatLng([a, b], 8) : [a, b];
        const pts = samples.map(point => {
          const screen = projection.fromLatLngToContainerPixel(new google.maps.LatLng(point.lat, point.lng));
          if (!screen || !Number.isFinite(screen.x) || !Number.isFinite(screen.y)) return null;
          const lift = mapped ? liftForPoint(byWay, state, index, point, heading, zoom, tilt) : 0;
          return { x: screen.x, y: screen.y - lift };
        });
        if (pts.some(p => !p)) {
          flush();
          return;
        }
        if (style && (nextStyle.core !== style.core || nextStyle.casing !== style.casing)) flush();
        const last = run[run.length - 1];
        if (!last || last.x !== pts[0].x || last.y !== pts[0].y) run.push(pts[0]);
        run.push(...pts.slice(1));
        style = nextStyle;
      };
      for (let i = 0; i < route.length - 1; i++) {
        if (i === split) {
          paint(route[i], state.progressPt, i, true);
          paint(state.progressPt, route[i + 1], i, false);
        } else {
          paint(route[i], route[i + 1], i, i < split);
        }
      }
      flush();
    }

    function rampPaint(c, color, a, b, start, end) {
      if (start === end || (a.x === b.x && a.y === b.y)) return color;
      const gradient = c.createLinearGradient(a.x, a.y, b.x, b.y);
      gradient.addColorStop(0, start === 0 ? 'transparent' : color);
      gradient.addColorStop(1, end === 0 ? 'transparent' : color);
      return gradient;
    }

    // Isolate the end transitions so the full-height ribbon is still painted in one pass.
    function rampRuns(points) {
      const first = points.findIndex(p => p.coverage >= 1);
      if (first === -1) {
        const peak = points.reduce((best, p, i) => p.coverage > points[best].coverage ? i : best, 0);
        return [[0, peak], [peak, points.length - 1]];
      }
      let last = points.length - 1;
      while (last > first && points[last].coverage < 1) last--;
      return [[0, first], [first, last], [last, points.length - 1]];
    }

    function paintRampRuns(c, pts, runs, color, paint) {
      const opacity = c.globalAlpha;
      for (const [start, end] of runs) {
        if (start === end) continue;
        const a = pts[start];
        const b = pts[end];
        c.globalAlpha = opacity * Math.max(a.coverage, b.coverage);
        paint(start, end, rampPaint(c, color, a, b, a.coverage, b.coverage));
      }
      c.globalAlpha = opacity;
    }

    function drawBridge(c, bridge, projection, vw, vh, zoom, tiltDeg, usedLabels, baseTraffic, junctions, occluders) {
      ensurePrepared(bridge);
      const rawPts = [];
      let anyVisible = false;
      const margin = zoom >= 17 ? 160 : 40;
      const total = bridge.totalLength;
      if (total <= 0) return null;
      const ramps = getRampLengths(bridge);
      const startRampM = Math.min(total * 0.5, ramps.startRampM);
      const endRampM = Math.min(total * 0.5, ramps.endRampM);
      const maxRampM = Math.max(startRampM, endRampM);

      const midLat = bridge.path[Math.floor(bridge.path.length / 2)].lat;
      const isOneWay = !!bridge.oneWay;
      const realHalfW = computeDeckHalfWidthPx(bridge, midLat, zoom);
      const liftPx = computeDeckLiftPx(isOneWay, bridge.layer, zoom, tiltDeg, midLat);
      const deckThickPx = Math.min(5.5, liftPx * 0.22);
      const shadowDx = realHalfW * 0.42;
      const shadowDy = liftPx * 0.34;
      const maxCoord = Math.max(4000, vw * 3.5, vh * 3.5);
      const maxEdgeDist = Math.max(80, realHalfW * 4.0);
      const safePt = p => p && Number.isFinite(p.x) && Number.isFinite(p.y) &&
        Math.abs(p.x) <= maxCoord && Math.abs(p.y) <= maxCoord;
      const safeEdge = (edge, cp) => {
        if (!safePt(edge)) return null;
        if (Math.hypot(edge.x - cp.x, edge.y - cp.y) > maxEdgeDist) return null;
        return edge;
      };

      const snap = routeSnapOffsets.get(bridge.wayId);
      const sLat = snap ? snap.dLat : 0;
      const sLng = snap ? snap.dLng : 0;
      const validRuns = [];
      let currentRun = [];
      for (let i = 0; i < bridge.path.length; i++) {
        const pt = bridge.path[i];
        const cp = projection.fromLatLngToContainerPixel(new google.maps.LatLng(pt.lat + sLat, pt.lng + sLng));
        if (!safePt(cp)) {
          if (currentRun.length >= 2) validRuns.push(currentRun);
          currentRun = [];
          continue;
        }
        if (cp.x >= -margin && cp.x <= vw + margin && cp.y >= -margin && cp.y <= vh + margin) {
          anyVisible = true;
        }
        const level = deckLayerAt(bridge, bridge.cum[i], startRampM, endRampM);
        const [rawLeft, rawRight] = bridge.edges[i].map(edge =>
          projection.fromLatLngToContainerPixel(new google.maps.LatLng(edge.lat + sLat, edge.lng + sLng)));
        let left = safeEdge(rawLeft, cp);
        let right = safeEdge(rawRight, cp);
        // Reject asymmetric perspective flips where one edge shoots away behind the horizon.
        if (left && right) {
          const span = Math.hypot(left.x - right.x, left.y - right.y);
          if (span > maxEdgeDist * 2.1 || !Number.isFinite(span)) {
            left = null;
            right = null;
          }
        } else {
          left = null;
          right = null;
        }
        currentRun.push({
          origIdx: i,
          x: cp.x, y: cp.y,
          left,
          right,
          h: bridge.layer > 0 ? level / bridge.layer : 0,
          coverage: bridge.layer === 0 ? 0 : Math.min(1, level / 0.65),
          lift: computeDeckLiftPx(bridge.oneWay, level, zoom, tiltDeg, pt.lat),
        });
      }
      if (currentRun.length >= 2) validRuns.push(currentRun);
      if (!anyVisible || validRuns.length === 0 || bridge.layer === 0) return null;

      // Pick the longest contiguous projected run that intersects the viewport.
      let bestRun = validRuns[0];
      let bestScore = -1;
      for (const run of validRuns) {
        let visCount = 0;
        for (const p of run) {
          if (p.x >= -margin && p.x <= vw + margin && p.y >= -margin && p.y <= vh + margin) visCount++;
        }
        const score = visCount * 1000 + run.length;
        if (score > bestScore) {
          bestScore = score;
          bestRun = run;
        }
      }
      for (const p of bestRun) rawPts.push(p);
      if (rawPts.length < 2) return null;

      const geom = buildDeckGeometry(rawPts, realHalfW, liftPx, deckThickPx, shadowDx, shadowDy);
      if (!geom) return null;

      // 1. Subtle soft cast shadow on ground under the elevated viaduct
      c.save();
      const ends = rampRuns(rawPts);
      const ribbon = (left, right) => (start, end, paint) => {
        c.fillStyle = paint;
        traceRibbon(c, left.slice(start, end + 1), right.slice(start, end + 1));
        c.fill();
      };
      paintRampRuns(c, rawPts, ends, 'rgba(2, 6, 23, 0.22)', ribbon(geom.leftShadow, geom.rightShadow));
      c.restore();

      // 2. Open-air concrete support piers (NEVER placed on a crossing road beneath!)
      const pierIndices = zoom >= 15.6
        ? computePierIndices(bridge.cum, total, 44, maxRampM, bridge.connectedStart, bridge.connectedEnd)
        : [];
      const origToLocal = new Map();
      for (let i = 0; i < rawPts.length; i++) origToLocal.set(rawPts[i].origIdx, i);
      const pierHalfW = Math.max(2.1, Math.min(4.2, realHalfW * (isOneWay ? 0.27 : 0.20)));
      for (let k = 0; k < pierIndices.length; k++) {
        const origIdx = pierIndices[k];
        const idx = origToLocal.get(origIdx);
        if (idx === undefined) continue;
        const p = rawPts[idx];
        if (!p || p.h < 0.78) continue;
        if (isPierBlockedByRoad(bridge, bridge.cum[origIdx])) continue;
        const norm = geom.normals[idx];
        const lift = p.lift;
        const deckThick = deckThickPx * Math.min(1, p.h * 1.6);
        if (isOneWay) {
          drawPierColumn(c, p.x, p.y, pierHalfW, lift, deckThick, shadowDx, shadowDy, p.h);
        } else {
          for (const side of [-0.46, 0.46]) {
            drawPierColumn(c, p.x + norm.x * realHalfW * side, p.y + norm.y * realHalfW * side, pierHalfW, lift, deckThick, shadowDx, shadowDy, p.h);
          }
        }
        const capTopY = p.y - lift + deckThick * 0.52;
        const capBotY = p.y - lift + deckThick * 1.32;
        const capHalfW = realHalfW * 0.86;
        c.fillStyle = '#64748B';
        traceQuad(
          c,
          { x: p.x + norm.x * capHalfW, y: capTopY },
          { x: p.x - norm.x * capHalfW, y: capTopY },
          { x: p.x - norm.x * capHalfW, y: capBotY },
          { x: p.x + norm.x * capHalfW, y: capBotY }
        );
        c.fill();
      }

      const profile = geom.centerTop.map((p, i) => ({ ...p, coverage: rawPts[i].coverage }));

      // Thin concrete deck edge fascia along the entire span so the elevated middle stays hollow above its piers.
      c.save();
      c.globalAlpha *= baseTraffic ? 0.69 : 0.88;
      paintRampRuns(c, profile, ends, '#475569', ribbon(geom.leftTop, geom.leftFascia));
      paintRampRuns(c, profile, ends, '#94A3B8', ribbon(geom.rightTop, geom.rightFascia));
      c.restore();

      // Solid retaining walls descending to ground ONLY on on-ramps and off-ramps.
      const rampWallRuns = [];
      let wallStart = -1;
      for (let i = 0; i < rawPts.length; i++) {
        const d = bridge.cum[rawPts[i].origIdx];
        const onStartRamp = !bridge.connectedStart && startRampM > 0 && d <= startRampM;
        const onEndRamp = !bridge.connectedEnd && endRampM > 0 && (total - d) <= endRampM;
        const isRamp = onStartRamp || onEndRamp;
        if (isRamp && wallStart === -1) wallStart = i;
        else if (!isRamp && wallStart !== -1) {
          if (i - wallStart >= 1) rampWallRuns.push([wallStart, i]);
          wallStart = -1;
        }
      }
      if (wallStart !== -1 && rawPts.length - 1 > wallStart) {
        rampWallRuns.push([wallStart, rawPts.length - 1]);
      }
      if (rampWallRuns.length > 0) {
        c.save();
        c.globalAlpha *= baseTraffic ? 0.69 : 0.84;
        for (const [s, e] of rampWallRuns) {
          const sliceEnds = rampRuns(profile.slice(s, e + 1)).map(([a, b]) => [s + a, s + b]);
          paintRampRuns(c, profile, sliceEnds, '#475569', ribbon(geom.leftTop, geom.leftBot));
          paintRampRuns(c, profile, sliceEnds, '#94A3B8', ribbon(geom.rightTop, geom.rightBot));
        }
        c.restore();
      }

      c.save();
      // Google's map-wide traffic is rendered into its basemap. Keep it readable
      // through the deck while the selected route's traffic is drawn in the foreground.
      c.globalAlpha *= deckOpacity(baseTraffic);
      paintRampRuns(c, profile, ends, DECK_COLOR, ribbon(geom.leftTop, geom.rightTop));
      if (occluders) {
        occluders.push([geom.leftTop, geom.rightTop]);
        for (const [s, e] of rampWallRuns) {
          occluders.push(
            [geom.leftTop.slice(s, e + 1), geom.leftBot.slice(s, e + 1)],
            [geom.rightTop.slice(s, e + 1), geom.rightBot.slice(s, e + 1)],
          );
        }
      }

      // At a mapped fork the joined surface continues, but internal lane stripes
      // end before the junction to leave one clear merge area.
      const mergeLength = Math.min(total * 0.33, deckHalfWidthMetres(bridge) * 3);
      const markings = profile.map((p, i) => {
        const d = bridge.cum[rawPts[i].origIdx];
        return {
          ...p,
          coverage: Math.min(p.coverage,
            bridge.startJoint?.fork ? d / mergeLength : 1,
            bridge.endJoint?.fork ? (total - d) / mergeLength : 1),
        };
      });
      const markingRuns = rampRuns(markings);
      const edge = (path, color, width) => {
        paintRampRuns(c, markings, markingRuns, color, (start, end, paint) =>
          strokePath(c, path.slice(start, end + 1), paint, width, null, 'butt'));
      };
      const curbW = Math.max(1.0, Math.min(2.2, realHalfW * 0.10));
      const dashW = Math.max(0.95, Math.min(2.2, realHalfW * 0.08));
      edge(geom.leftTop, '#A8B4C3', curbW);
      edge(geom.rightTop, '#A8B4C3', curbW);

      // Road markings have a fixed phase in metres along the original way.
      // Rotating or tilting the camera only reprojects those positions.
      if (zoom >= 15.8) {
        if (isOneWay) {
          if (bridge.lanes >= 2 && realHalfW >= 6.5) {
            drawRoadDashes(c, geom.centerTop, bridge, markings, dashW);
          }
          drawOneWayArrows(c, geom.centerTop, bridge, markings, realHalfW);
        } else if (realHalfW >= 7.5) {
          for (const lane of [0.28, 0.72]) {
            const line = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], lane));
            drawRoadDashes(c, line, bridge, markings, dashW);
          }
        } else {
          drawRoadDashes(c, geom.centerTop, bridge, markings, dashW);
        }
      }
      c.restore();

      // 7. Flyover name label
      if (bridge.name && realHalfW >= 6) {
        drawBridgeLabel(c, geom.centerTop, bridge.name, vw, vh, usedLabels);
      }

      for (const [join, i] of [[bridge.startJoint, 0], [bridge.endJoint, geom.centerTop.length - 1]]) {
        if (!join) continue;
        if (!junctions.has(join.node)) junctions.set(join.node, {
          center: geom.centerTop[i], edges: [], count: 0, layer: join.topLayer,
        });
        const joint = junctions.get(join.node);
        joint.count++;
        joint.edges.push(geom.leftTop[i], geom.rightTop[i]);
      }
      return geom.centerTop[Math.floor(geom.centerTop.length / 2)];
    }

    function drawDeckJunctions(c, junctions, layer, baseTraffic, occluders) {
      c.save();
      c.globalAlpha *= deckOpacity(baseTraffic);
      c.fillStyle = DECK_COLOR;
      for (const [node, joint] of junctions) {
        if (joint.layer !== layer) continue;
        junctions.delete(node);
        if (joint.count < 2) continue;
        const { center, edges } = joint;
        const angle = p => Math.atan2(p.y - center.y, p.x - center.x);
        edges.sort((a, b) => angle(a) - angle(b));
        if (occluders) occluders.push([edges, []]);
        c.beginPath();
        c.moveTo(edges[0].x, edges[0].y);
        for (const point of edges.slice(1)) c.lineTo(point.x, point.y);
        c.closePath();
        c.fill();
      }
      c.restore();
    }

    let lastRiderLiftPx = 0;
    function setMapRiderVisible(visible, cachedRider) {
      if (!riderProvider && !cachedRider) return;
      try {
        const r = cachedRider || riderProvider();
        if (r && r.marker && typeof r.marker.setVisible === 'function') {
          if (visible && riderHiddenOnMap) {
            r.marker.setVisible(true);
            riderHiddenOnMap = false;
          } else if (!visible && !riderHiddenOnMap) {
            r.marker.setVisible(false);
            riderHiddenOnMap = true;
          }
        }
      } catch (_) {}
    }

    function drawForegroundRider(c, byWay, projection, zoom, tiltDeg, rider, routeState) {
      if (!rider || !Number.isFinite(rider.lat) || !Number.isFinite(rider.lng) || !rider.svgUrl) {
        setMapRiderVisible(true, rider);
        return;
      }
      const lift = routeState?.navMode
        ? liftForPoint(byWay, routeState, routeState.progressSegIdx, rider, rider.heading, zoom, tiltDeg)
        : 0;
      const targetLift = Number.isFinite(lift) ? lift : 0;
      const liftDelta = targetLift - lastRiderLiftPx;
      const safeLift = Math.abs(liftDelta) > 12 ? targetLift : lastRiderLiftPx + liftDelta * 0.35;
      lastRiderLiftPx = safeLift;
      const cp = projection.fromLatLngToContainerPixel(new google.maps.LatLng(rider.lat, rider.lng));
      const vw = map && map.getDiv ? map.getDiv().clientWidth : 2000;
      const vh = map && map.getDiv ? map.getDiv().clientHeight : 2000;
      if (!cp || !Number.isFinite(cp.x) || !Number.isFinite(cp.y) ||
          cp.x < -80 || cp.y < -80 || cp.x > vw + 80 || cp.y > vh + 80) {
        setMapRiderVisible(true, rider);
        return;
      }

      if (riderImgSrc !== rider.svgUrl) {
        riderImgSrc = rider.svgUrl;
        const img = new Image();
        img.onload = function () {
          if (riderImgSrc === rider.svgUrl) {
            readyRiderImg = img;
            if (!scheduled && !rendering) scheduleRender();
          }
        };
        img.src = rider.svgUrl;
        riderImg = img;
      }
      if (riderImg?.complete && riderImg.naturalWidth) readyRiderImg = riderImg;
      if (!readyRiderImg) {
        setMapRiderVisible(true, rider);
        return;
      }

      setMapRiderVisible(false, rider);
      c.save();
      c.fillStyle = 'rgba(2, 6, 23, 0.42)';
      c.beginPath();
      c.ellipse(cp.x, cp.y - safeLift + 7, 14, 8, 0, 0, Math.PI * 2);
      c.fill();
      c.drawImage(readyRiderImg, cp.x - 29, cp.y - safeLift - 29, 58, 58);
      c.restore();
    }

    function getCullBounds(zoom) {
      try {
        const b = map.getBounds && map.getBounds();
        if (!b) return null;
        const sw = b.getSouthWest();
        const ne = b.getNorthEast();
        // Tight culling when zoomed out so only flyovers at the spot being viewed are rendered.
        const padFactor = (zoom || 17) >= 17 ? 0.25 : 0.08;
        const padMin = (zoom || 17) >= 17 ? 0.003 : 0.0012;
        const padLat = Math.max(padMin, (ne.lat() - sw.lat()) * padFactor);
        const padLng = Math.max(padMin, (ne.lng() - sw.lng()) * padFactor);
        return {
          s: sw.lat() - padLat,
          n: ne.lat() + padLat,
          w: sw.lng() - padLng,
          e: ne.lng() + padLng,
          cLat: (sw.lat() + ne.lat()) * 0.5,
          cLng: (sw.lng() + ne.lng()) * 0.5,
        };
      } catch (_) {
        return null;
      }
    }

    let scheduled = false;
    let rendering = false;
    function renderFrame() {
      if (rendering) return;
      rendering = true;
      try { render(); } finally { rendering = false; }
    }

    function render() {
      scheduled = false;
      rafId = null;
      const cv = ensureCanvas();
      if (!cv || !ctx) return;
      const vw = root.innerWidth || (map.getDiv() && map.getDiv().clientWidth) || 0;
      const vh = root.innerHeight || (map.getDiv() && map.getDiv().clientHeight) || 0;
      if (vw <= 0 || vh <= 0) return;

      const dpr = Math.min(2, root.devicePixelRatio || 1);
      const targetW = Math.round(vw * dpr);
      const targetH = Math.round(vh * dpr);
      if (cv.width !== targetW || cv.height !== targetH) {
        cv.width = targetW;
        cv.height = targetH;
      }

      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
      ctx.clearRect(0, 0, vw, vh);

      const zoom = map.getZoom() ?? 17;
      const available = zoom >= (zoomAvailable === false ? MIN_3D_ZOOM + 0.15 : MIN_3D_ZOOM);
      if (zoomAvailable !== available) {
        zoomAvailable = available;
        if (zoomListener) zoomListener(available);
      }
      const showDecks = enabled && available;
      const showStreetVehicles = zoom >= MIN_TRAFFIC_ZOOM && (trafficRoads.size > 0 || packRoads.size > 0);
      if (!mapVisible || (!showDecks && zoom < MIN_TRAFFIC_ZOOM)) {
        if (trafficProbeTimer !== null) clearTimeout(trafficProbeTimer);
        trafficProbeTimer = null;
        activeCarPools.clear();
        streetPools.clear();
        lastStreetSelectionMs = lastCarSelectionMs = -Infinity;
        streetSelectionDirty = true;
        lastCarTickMs = 0;
        setMapRiderVisible(true);
        setForegroundRoute(false);
        restorePins();
        return;
      }
      const projection = overlay.getProjection();
      if (!projection) {
        setMapRiderVisible(true);
        setForegroundRoute(false);
        restorePins();
        report('viaduct waiting: projection not ready');
        return;
      }

      const tiltDeg = map.getTilt() || 0;
      const usedLabels = Object.create(null);
      const cull = getCullBounds(zoom);

      let rider = null;
      if (riderProvider) {
        try { rider = riderProvider(); } catch (_) {}
      }
      let routeState = null;
      if (routeProvider) {
        try { routeState = routeProvider(); } catch (_) {}
      }
      syncRouteSnapOffsets(routeState);
      let visible = [];
      for (let i = 0; showDecks && i < bridges.length; i++) {
        const br = bridges[i];
        if (cull && br.bounds) {
          if (br.bounds.maxLat < cull.s || br.bounds.minLat > cull.n ||
              br.bounds.maxLng < cull.w || br.bounds.minLng > cull.e) {
            continue;
          }
        }
        visible.push(br);
      }

      // When zoomed out, focus rendering budget strictly on bridges closest to the viewport center.
      const maxBridges = zoom < 15.0 ? 80 : zoom < 15.8 ? 140 : zoom < 16.4 ? 220 : 0;
      if (maxBridges > 0 && cull && visible.length > maxBridges) {
        const cLat = cull.cLat;
        const cLng = cull.cLng;
        visible.sort(function (a, b) {
          const ab = a.bounds;
          const bb = b.bounds;
          const da = ab ? ((ab.minLat + ab.maxLat) * 0.5 - cLat) ** 2 + ((ab.minLng + ab.maxLng) * 0.5 - cLng) ** 2 : Infinity;
          const db = bb ? ((bb.minLat + bb.maxLat) * 0.5 - cLat) ** 2 + ((bb.minLng + bb.maxLng) * 0.5 - cLng) ** 2 : Infinity;
          return da - db;
        });
        visible = visible.slice(0, maxBridges);
      }

      // Consistent full 3D rendering across all active zooms — sorted lower-to-upper & shorter-to-longer
      visible.sort(function (a, b) {
        if (a.layer !== b.layer) return a.layer - b.layer;
        const la = a.totalLength || (a.rawPts ? a.rawPts.length : 0);
        const lb = b.totalLength || (b.rawPts ? b.rawPts.length : 0);
        return la - lb;
      });
      const nowMs = (typeof performance !== 'undefined' && performance.now) ? performance.now() : Date.now();
      const vehiclesOn = routeState?.vehiclesOn !== false;
      if (!showDecks || !vehiclesOn || routeState?.baseTraffic) {
        activeCarPools.clear();
        lastCarSelectionMs = -Infinity;
      } else if (nowMs - lastCarSelectionMs >= 180) {
        syncVisibleCarPools(visible, projection, vw, vh);
        lastCarSelectionMs = nowMs;
      }
      const dtSec = lastCarTickMs > 0 ? Math.min(0.08, Math.max(0, (nowMs - lastCarTickMs) / 1000)) : 0.016;
      lastCarTickMs = nowMs;

      if (!vehiclesOn || !showStreetVehicles) {
        streetPools.clear();
        lastStreetSelectionMs = -Infinity;
        streetSelectionDirty = true;
      } else if (streetSelectionDirty && nowMs - lastStreetSelectionMs >= 240) {
        syncStreetPools(projection, vw, vh, cull);
        lastStreetSelectionMs = nowMs;
        streetSelectionDirty = false;
      }
      let streetTrafficVisible = false;
      const sampling = vehiclesOn && showStreetVehicles && streetPools.size > 0 &&
        routeState?.baseTraffic && !routeState.navMode && trafficProbeListener;
      if (sampling) requestBrowseTraffic(routeState, nowMs);
      if (vehiclesOn && showStreetVehicles && streetPools.size) {
        streetTrafficVisible = drawStreetTraffic(ctx, projection, vw, vh, zoom, dtSec, routeState, nowMs);
      }
      if (trafficProbeTimer !== null) {
        clearTimeout(trafficProbeTimer);
        trafficProbeTimer = null;
      }
      if (sampling && nextTrafficProbeMs > nowMs && !streetTrafficVisible) {
        trafficProbeTimer = setTimeout(scheduleRender, nextTrafficProbeMs - nowMs);
      }

      // Smooth fade-in near the minimum drawing zoom (14.2 -> 14.6)
      const fadeAlpha = zoom < 14.6 ? Math.max(0.15, (zoom - MIN_3D_ZOOM) / 0.4) : 1.0;
      ctx.save();
      ctx.globalAlpha = fadeAlpha;
      const occluders = activeCarPools.size ? [] : null;
      const junctions = new Map();
      let rendered = 0;
      const byWay = new Map();
      for (let i = 0; i < visible.length; i++) {
        const pt = drawBridge(ctx, visible[i], projection, vw, vh, zoom, tiltDeg, usedLabels, routeState?.baseTraffic, junctions, occluders);
        if (i === visible.length - 1 || visible[i + 1].layer !== visible[i].layer) {
          drawDeckJunctions(ctx, junctions, visible[i].layer, routeState?.baseTraffic, occluders);
        }
        if (pt) {
          rendered++;
          if (!byWay.has(visible[i].wayId)) byWay.set(visible[i].wayId, []);
          byWay.get(visible[i].wayId).push(visible[i]);
        }
      }
      ctx.restore();

      if (occluders) drawMaskedGroundCars(projection, vw, vh, dpr, zoom, dtSec, fadeAlpha, occluders, routeState);

      const showRoute = rendered > 0 && routeState?.route?.length >= 2;
      if (showRoute) drawForegroundRoute(ctx, projection, byWay, zoom, tiltDeg, routeState, cull);
      setForegroundRoute(showRoute);
      const routeTrafficVisible = (showDecks || zoom >= MIN_TRAFFIC_ZOOM) && drawRouteVehicles(ctx, projection, byWay, routeState, vw, vh, zoom, tiltDeg, dtSec);
      if (rendered > 0 || routeTrafficVisible || streetTrafficVisible) {
        drawForegroundRider(ctx, byWay, projection, zoom, tiltDeg, rider, routeState);
        drawForegroundPins(projection, vw, vh);
      } else {
        setMapRiderVisible(true);
        restorePins();
      }

      if (rendered > 0) {
        report('viaduct draw: ' + rendered + '/' + bridges.length + ' visible z=' + zoom.toFixed(1) + ' tilt=' + Math.round(tiltDeg) + ' cars=' + activeCarPools.size);
      } else {
        report('viaduct draw: 0/' + bridges.length + ' in viewport z=' + zoom.toFixed(1));
      }

      // Keep animating only while there are vehicle streams in the view.
      if (activeCarPools.size > 0 || streetTrafficVisible || routeTrafficVisible ||
          (vehiclesOn && showStreetVehicles && streetSelectionDirty)) {
        scheduleRender();
      }
    }

    function scheduleRender() {
      if (scheduled) return;
      scheduled = true;
      rafId = requestAnimationFrame(renderFrame);
    }

    const overlay = new google.maps.OverlayView();
    overlay.onAdd = function () { ensureCanvas(); };
    overlay.draw = function () {
      // OverlayView supplies the projection for the map frame it just drew.
      // Draw in that callback instead of letting markings lag by another frame.
      if (rendering) return;
      if (rafId !== null) cancelAnimationFrame(rafId);
      renderFrame();
    };
    overlay.onRemove = function () {
      if (trafficProbeTimer !== null) clearTimeout(trafficProbeTimer);
      trafficProbeTimer = null;
      activeCarPools.clear();
      streetPools.clear();
      setMapRiderVisible(true);
      if (rafId !== null) { cancelAnimationFrame(rafId); rafId = null; }
      setForegroundRoute(false);
      restorePins();
      if (canvas && canvas.parentNode) canvas.parentNode.removeChild(canvas);
      canvas = null; ctx = null; sprites = null;
      carCanvas = null; carContext = null;
    };
    overlay.setMap(map);

    function cameraChanged() {
      if (!activeCarPools.size) lastCarSelectionMs = -Infinity;
      if (!streetPools.size) lastStreetSelectionMs = -Infinity;
      streetSelectionDirty = true;
      scheduleRender();
    }

    const extraListeners = [
      map.addListener('heading_changed', cameraChanged),
      map.addListener('tilt_changed', cameraChanged),
      map.addListener('zoom_changed', cameraChanged),
      map.addListener('center_changed', cameraChanged),
      map.addListener('bounds_changed', cameraChanged),
    ];
    if (root.addEventListener) root.addEventListener('resize', cameraChanged);

    const api = {};
    api.trafficMinZoom = MIN_TRAFFIC_ZOOM;
    api.setMapVisible = function (visible) {
      mapVisible = !!visible;
      if (!mapVisible) {
        if (trafficProbeTimer !== null) clearTimeout(trafficProbeTimer);
        trafficProbeTimer = null;
        if (rafId !== null) cancelAnimationFrame(rafId);
        renderFrame();
      } else {
        scheduleRender();
      }
    };
    api.setTrafficProbeListener = function (listener) { trafficProbeListener = listener; };
    api.setBrowseTraffic = function (samples) {
      const now = performance.now();
      for (const [id, dir, path, spans] of samples) {
        const road = trafficRoads.get(id) || packRoads.get(id);
        if (!road) continue;
        const groups = verifiedStreetGroups(road, dir, path, spans);
        if (!groups.length) continue;
        const key = id + ':' + dir;
        browseSamples.delete(key);
        browseSamples.set(key, { road, groups, expires: now + BROWSE_TRAFFIC_TTL });
      }
      while (browseSamples.size > 12) browseSamples.delete(browseSamples.keys().next().value);
      scheduleRender();
    };
    api.setTrafficRoads = function (roads) {
      trafficRoads = decodeGroundRoads(roads);
      streetSelectionDirty = true;
      lastStreetSelectionMs = -Infinity;
      scheduleRender();
    };
    api.setBridges = function (decks, roads) {
      nearbyBridges = decks;
      liveRoads = decodeGroundRoads(roads);
      streetSelectionDirty = true;
      rebuildBridges();
    };
    api.setPack = function (pack) {
      cachedPackWays = packWays(pack);
      packRoads = decodeGroundRoads(pack?.v === 5 ? pack.roads : []);
      for (const road of packRoads.values()) road.bounds = computeBounds(road.path);
      streetSelectionDirty = true;
      lastStreetSelectionMs = -Infinity;
      rebuildBridges();
      return bridges.length;
    };
    api.loadPackFromUrl = function (url) {
      const t0 = (typeof performance !== 'undefined' && performance.now) ? performance.now() : Date.now();
      report('viaduct fetch start: ' + url);
      return fetch(url, { cache: 'no-store' })
        .then(function (resp) {
          if (!resp.ok) throw new Error('HTTP ' + resp.status);
          return resp.json();
        })
        .then(function (pack) {
          const count = api.setPack(pack);
          const ms = Math.round(((typeof performance !== 'undefined' && performance.now) ? performance.now() : Date.now()) - t0);
          report('viaduct fetch ok: ' + count + ' flyovers ready in ' + ms + 'ms');
          return count;
        })
        .catch(function (err) {
          report('viaduct fetch FAIL: ' + (err && err.message ? err.message : err));
          return 0;
        });
    };
    api.setEnabled = function (on) {
      enabled = !!on;
      lastCarSelectionMs = lastStreetSelectionMs = -Infinity;
      streetSelectionDirty = true;
      if (!enabled) {
        activeCarPools.clear();
        setMapRiderVisible(true);
      }
      report('viaduct enabled=' + enabled + ' bridges=' + bridges.length);
      scheduleRender();
    };
    api.isEnabled = function () { return enabled; };
    api.isActive = function () { return enabled && zoomAvailable !== false; };
    api.setZoomListener = function (listener) { zoomListener = listener; scheduleRender(); };
    api.setRiderProvider = function (fn) {
      riderProvider = typeof fn === 'function' ? fn : null;
      scheduleRender();
    };
    api.setRouteProvider = function (fn) {
      routeProvider = typeof fn === 'function' ? fn : null;
      scheduleRender();
    };
    api.setRouteVisibility = function (fn) { routeVisibility = fn; };
    api.trackPin = function (marker) {
      pins.set(marker, null);
      marker.addListener('map_changed', () => {
        if (marker.getMap() === map || !pins.has(marker)) return;
        const el = pins.get(marker);
        if (el) {
          el.remove();
          marker.setVisible(true);
        }
        pins.delete(marker);
      });
      for (const event of ['position_changed', 'icon_changed', 'opacity_changed', 'title_changed']) {
        marker.addListener(event, () => { if (pins.has(marker)) scheduleRender(); });
      }
      scheduleRender();
      return marker;
    };
    api.refreshRider = scheduleRender;
    api.destroy = function () {
      activeCarPools.clear();
      streetPools.clear();
      trafficRoads.clear();
      setMapRiderVisible(true);
      extraListeners.forEach(function (l) { if (l && l.remove) l.remove(); });
      if (root.removeEventListener) root.removeEventListener('resize', cameraChanged);
      overlay.setMap(null);
      pins.clear();
    };
    report('viaduct overlay ready (OSM deck topology)');
    return api;
  }

  root.installFlyoverViaduct = installFlyoverViaduct;
  if (typeof module !== 'undefined' && module.exports) {
    module.exports = {
      MIN_3D_ZOOM,
      roadMarkOffsets,
      buildDeckTopology,
      packWays,
      decodeGroundRoads,
      groundCrossingFraction,
      deckGroundEdges,
      deckLayerAt,
      rampFactor,
      metresToPixels,
      computePierIndices,
      computeDeckLiftPx,
      computeDeckHalfWidthPx,
      simplifyPath,
      classifyShape,
      smoothLatLng,
      densifyLatLng,
      buildDeckGeometry,
      installFlyoverViaduct,
    };
  }
})(typeof window !== 'undefined' ? window : globalThis);
