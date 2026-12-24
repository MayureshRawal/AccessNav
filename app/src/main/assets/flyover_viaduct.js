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

  function stitchRawBridges(rawItems) {
    const items = [];
    for (let i = 0; i < (rawItems || []).length; i++) {
      const it = rawItems[i];
      const slice = Array.isArray(it) ? it : (it && it.pts ? it.pts : null);
      if (!slice || slice.length < 2) continue;
      const pts = slice
        .map(function (p) { return { lat: Number(p.lat), lng: Number(p.lng) }; })
        .filter(function (p) { return Number.isFinite(p.lat) && Number.isFinite(p.lng); });
      if (pts.length < 2) continue;
      items.push({
        pts: pts,
        name: (it && typeof it.name === 'string') ? it.name.trim() : '',
        oneWay: !!(it && it.oneWay),
        lanes: (it && Number(it.lanes)) ? Number(it.lanes) : 0,
        layer: (it && Number(it.layer)) ? Number(it.layer) : 1,
        onRoute: !!(it && it.onRoute),
        connectedStart: false,
        connectedEnd: false,
        crossings: (it && Array.isArray(it.x)) ? it.x : [],
      });
    }
    return items;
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
      const lift = liftPx * h;
      const thick = deckThickPx * Math.min(1, h * 1.6);
      const lx = p.x + norm.x * halfWidthPx;
      const ly = p.y + norm.y * halfWidthPx;
      const rx = p.x - norm.x * halfWidthPx;
      const ry = p.y - norm.y * halfWidthPx;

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

  function computeDeckLiftPx(isOneWay, layer, zoom, tiltDeg) {
    // Low/zero tilt keeps the deck snapped dead-center right on the road line.
    // Steep 3D tilt raises it moderately in metres-equivalent pixels so it stays
    // aligned with the road strip across zooms and never drifts sideways off diagonal roads.
    const tiltRatio = Math.max(0, Math.min(1, tiltDeg / 45));
    const tiltBoost = 0.12 + 0.88 * tiltRatio;
    const basePx = isOneWay ? 12 : 14;
    const zoomScale = zoom >= 19 ? 1.25 : (zoom >= 18 ? 1.12 : (zoom >= 17 ? 1.0 : (zoom >= 16 ? 0.85 : 0.70)));
    const layerBonus = layer >= 2 ? 10 * tiltBoost * zoomScale : 0;
    return Math.max(2, Math.min(34, basePx * tiltBoost * zoomScale + layerBonus));
  }

  function computeDeckHalfWidthPx(bridge, midLat, zoom) {
    const isOneWay = !!bridge.oneWay;
    // Match Google Maps India vector road widths closely (no artificially tiny maxHalfW cap).
    const lanes = bridge.lanes || 0;
    const halfM = isOneWay
      ? (lanes === 1 ? 3.5 : (lanes >= 3 ? 6.0 : 4.8))
      : (lanes >= 4 ? 9.2 : 7.4);
    const px = metresToPixels(halfM, midLat, zoom);
    const minPx = isOneWay ? 3.2 : 5.0;
    return Math.max(minPx, Math.min(48, px));
  }

  function createSprites(mainCtx) {
    const sprites = { pier: null, arrow: null, asphaltPattern: null };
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

      const tileCv = document.createElement('canvas');
      tileCv.width = 16;
      tileCv.height = 16;
      const tc = tileCv.getContext('2d');
      if (tc && mainCtx && mainCtx.createPattern) {
        tc.fillStyle = '#334155';
        tc.fillRect(0, 0, 16, 16);
        tc.fillStyle = 'rgba(255, 255, 255, 0.03)';
        tc.fillRect(2, 3, 2, 2);
        tc.fillRect(10, 8, 2, 2);
        tc.fillStyle = 'rgba(2, 6, 23, 0.08)';
        tc.fillRect(11, 2, 2, 2);
        sprites.asphaltPattern = mainCtx.createPattern(tileCv, 'repeat');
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
    let routeBridges = [];
    let rafId = null;
    let lastReport = '';
    let riderProvider = null;
    let routeProvider = null;
    let riderImg = null;
    let riderImgSrc = '';
    let riderHiddenOnMap = false;

    // Ephemeral pool of animated 3D cars beneath nearby flyovers in nav mode ONLY.
    // Created when rider enters <= 320m of a flyover; discarded immediately past 360m or when nav ends.
    const activeCarPools = new Map();
    let lastCarTickMs = 0;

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
      if (!sprites) sprites = createSprites(ctx);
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
      const prepped = br.skipStitch
        ? (rawShape === 'straight' ? br.rawPts : smoothLatLng(br.rawPts, rawShape === 'roundabout' ? 1 : 2))
        : (rawShape === 'straight' ? simplifyPath(br.rawPts, 2.5) : smoothLatLng(br.rawPts, rawShape === 'roundabout' ? 1 : 2));
      const stepM = rawShape === 'straight' ? 16 : 10;
      const path = densifyLatLng(prepped, stepM);
      const cum = computeCumDist(path);
      br.path = path;
      br.cum = cum;
      br.totalLength = cum[cum.length - 1] || 0;
      br.shape = rawShape;
      br.connectedStart = br.connectedStart || rawShape === 'roundabout';
      br.connectedEnd = br.connectedEnd || rawShape === 'roundabout';
      return br;
    }

    function buildBridgeList(rawItems, skipStitch) {
      const items = skipStitch
        ? (rawItems || []).map(function (it) {
            return {
              pts: (it && it.pts) || [],
              name: (it && typeof it.name === 'string') ? it.name.trim() : '',
              oneWay: !!(it && it.oneWay),
              lanes: (it && Number(it.lanes)) ? Number(it.lanes) : 0,
              layer: (it && Number(it.layer)) ? Number(it.layer) : 1,
              onRoute: !!(it && it.onRoute),
              shape: (it && typeof it.shape === 'string') ? it.shape : null,
              connectedStart: !!(it && it.cs),
              connectedEnd: !!(it && it.ce),
              rampStartM: (it && Number(it.rs) > 0) ? Number(it.rs) : 0,
              rampEndM: (it && Number(it.re) > 0) ? Number(it.re) : 0,
              crossings: (it && Array.isArray(it.x)) ? it.x : [],
            };
          })
        : stitchRawBridges(rawItems);
      return items
        .map(function (item, idx) {
          if (!item.pts || item.pts.length < 2) return null;
          return {
            id: idx,
            rawPts: item.pts,
            path: null,
            cum: null,
            totalLength: 0,
            bounds: computeBounds(item.pts),
            name: item.name,
            oneWay: item.oneWay,
            lanes: item.lanes,
            layer: item.layer || 1,
            onRoute: item.onRoute,
            shape: item.shape,
            skipStitch: !!skipStitch,
            connectedStart: !!item.connectedStart,
            connectedEnd: !!item.connectedEnd,
            rampStartM: item.rampStartM || 0,
            rampEndM: item.rampEndM || 0,
            crossings: item.crossings || [],
          };
        })
        .filter(Boolean);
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
      for (let i = 0; i < cum.length - 1; i++) {
        if (distM >= cum[i] && distM <= cum[i + 1]) {
          const span = cum[i + 1] - cum[i] || 1;
          const t = (distM - cum[i]) / span;
          return {
            lat: path[i].lat + (path[i + 1].lat - path[i].lat) * t,
            lng: path[i].lng + (path[i + 1].lng - path[i].lng) * t,
          };
        }
      }
      return path[path.length - 1];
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

    function bridgeDistanceToPointM(bridge, lat, lng) {
      const b = bridge.bounds;
      if (!b) return Infinity;
      const cLat = Math.max(b.minLat, Math.min(b.maxLat, lat));
      const cLng = Math.max(b.minLng, Math.min(b.maxLng, lng));
      return distMeters({ lat: lat, lng: lng }, { lat: cLat, lng: cLng });
    }

    function getRampLengths(bridge) {
      const total = bridge.totalLength;
      const defaultRamp = Math.min(82, Math.max(40, total * 0.24));
      return {
        startRampM: bridge.rampStartM > 0 ? Math.max(36, bridge.rampStartM) : defaultRamp,
        endRampM: bridge.rampEndM > 0 ? Math.max(36, bridge.rampEndM) : defaultRamp,
      };
    }

    // Nearest point on a bridge centerline + heading alignment cos.
    function projectOntoBridge(bridge, lat, lng, headingDeg) {
      ensurePrepared(bridge);
      if (!bridge.path || bridge.path.length < 2) return null;
      const latScale = 111320;
      const lonScale = 111320 * Math.cos((lat * Math.PI) / 180);
      let bestDist = Infinity;
      let bestDistAlong = 0;
      let bestAlign = 1;
      for (let i = 0; i < bridge.path.length - 1; i++) {
        const a = bridge.path[i];
        const b = bridge.path[i + 1];
        const ax = (a.lng - lng) * lonScale;
        const ay = (a.lat - lat) * latScale;
        const bx = (b.lng - lng) * lonScale;
        const by = (b.lat - lat) * latScale;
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

    function drawMiniCar3D(c, x, y, angleRad, color, scale) {
      const len = 11.5 * scale;
      const wid = 5.4 * scale;
      c.save();
      c.translate(x, y);
      c.rotate(angleRad);
      // Ground shadow
      c.fillStyle = 'rgba(2, 6, 23, 0.45)';
      c.fillRect(-len * 0.52, -wid * 0.36 + 1.5, len * 1.04, wid * 1.02);
      // Lower body chassis
      c.fillStyle = color;
      c.fillRect(-len * 0.5, -wid * 0.5, len, wid);
      // Raised roof / cabin
      c.fillStyle = 'rgba(15, 23, 42, 0.65)';
      c.fillRect(-len * 0.22, -wid * 0.38, len * 0.46, wid * 0.76);
      c.fillStyle = color;
      c.fillRect(-len * 0.14, -wid * 0.30, len * 0.28, wid * 0.60);
      // Headlights & taillights
      c.fillStyle = '#FEF08A';
      c.fillRect(len * 0.44, -wid * 0.42, 1.8 * scale, 1.4 * scale);
      c.fillRect(len * 0.44, wid * 0.28, 1.8 * scale, 1.4 * scale);
      c.fillStyle = '#EF4444';
      c.fillRect(-len * 0.5, -wid * 0.42, 1.5 * scale, 1.4 * scale);
      c.fillRect(-len * 0.5, wid * 0.28, 1.5 * scale, 1.4 * scale);
      c.restore();
    }

    function updateAndDrawCarsBeneath(c, bridge, projection, zoom, nowMs, dtSec) {
      const pool = activeCarPools.get(bridge.id);
      if (!pool || !pool.length) return;
      const scale = zoom >= 18 ? 1.05 : (zoom >= 17 ? 0.92 : 0.78);
      for (let i = 0; i < pool.length; i++) {
        const car = pool[i];
        car.pos += car.speed * car.dir * dtSec;
        if (car.pos > car.halfRun) car.pos = -car.halfRun;
        if (car.pos < -car.halfRun) car.pos = car.halfRun;

        const rad = (car.bearingDeg * Math.PI) / 180;
        const fwdLat = Math.cos(rad);
        const fwdLng = Math.sin(rad);
        const sideLat = -fwdLng;
        const sideLng = fwdLat;
        const cosLat = Math.cos((car.lat * Math.PI) / 180);
        const lat = car.lat + (fwdLat * car.pos + sideLat * car.laneOffset) / 111320;
        const lng = car.lng + (fwdLng * car.pos + sideLng * car.laneOffset) / (111320 * cosLat);
        const p0 = projection.fromLatLngToContainerPixel(new google.maps.LatLng(lat, lng));
        const p1 = projection.fromLatLngToContainerPixel(
          new google.maps.LatLng(lat + (fwdLat * car.dir * 4) / 111320, lng + (fwdLng * car.dir * 4) / (111320 * cosLat))
        );
        if (!p0 || !p1 || !Number.isFinite(p0.x) || !Number.isFinite(p0.y)) continue;
        const scrAng = Math.atan2(p1.y - p0.y, p1.x - p0.x);
        drawMiniCar3D(c, p0.x, p0.y, scrAng, car.color, scale);
      }
    }

    function syncCarPoolsForNav(visibleBridges, navMode, rider) {
      if (!navMode || !rider || !Number.isFinite(rider.lat) || !Number.isFinite(rider.lng)) {
        if (activeCarPools.size > 0) activeCarPools.clear();
        return;
      }
      const keepIds = new Set();
      for (let i = 0; i < visibleBridges.length; i++) {
        const br = visibleBridges[i];
        if (!br.crossings || !br.crossings.length) continue;
        const d = bridgeDistanceToPointM(br, rider.lat, rider.lng);
        const existing = activeCarPools.get(br.id);
        if (d > (existing ? 360 : 320)) {
          // Discard car pool as soon as rider leaves the flyover
          if (existing) activeCarPools.delete(br.id);
          continue;
        }
        keepIds.add(br.id);
        if (!existing) {
          ensurePrepared(br);
          const cars = [];
          for (let k = 0; k < br.crossings.length; k++) {
            const cross = br.crossings[k];
            const crossPt = interpolateLatLngAtDist(br, cross[0]);
            if (!crossPt) continue;
            const bearingDeg = cross[1];
            const halfRun = Math.max(24, Math.min(40, (cross[2] || 6) * 5));
            const laneOff = Math.max(2.0, (cross[2] || 6) * 0.42);
            // 2 opposing lanes under each real crossing street
            for (const dir of [-1, 1]) {
              const seed = (br.id * 31 + k * 17 + (dir > 0 ? 7 : 3));
              cars.push({
                lat: crossPt.lat,
                lng: crossPt.lng,
                bearingDeg: bearingDeg,
                dir: dir,
                laneOffset: dir * laneOff,
                halfRun: halfRun,
                pos: ((seed % 100) / 100 - 0.5) * halfRun * 1.6,
                speed: 5.5 + (seed % 5) * 1.1,
                color: CAR_COLORS[seed % CAR_COLORS.length],
              });
            }
          }
          if (cars.length > 0) activeCarPools.set(br.id, cars);
        }
      }
      // Clean out any pools for bridges no longer visible in viewport
      for (const id of Array.from(activeCarPools.keys())) {
        if (!keepIds.has(id)) activeCarPools.delete(id);
      }
    }

    function drawOneWayArrows(c, centerTop, realHalfW) {
      const size = Math.max(6.5, Math.min(10.5, realHalfW * 1.15));
      const arrowSprite = sprites && sprites.arrow;
      let distAccum = 28;
      for (let i = 1; i < centerTop.length; i++) {
        const a = centerTop[i - 1];
        const b = centerTop[i];
        const seg = Math.hypot(b.x - a.x, b.y - a.y);
        if (seg < 2) continue;
        distAccum += seg;
        if (distAccum < 60) continue;
        distAccum = 0;
        const mx = (a.x + b.x) * 0.5;
        const my = (a.y + b.y) * 0.5;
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
          return sp.c === 2
            ? { core: '#EF4444', casing: '#7F1D1D' }
            : { core: '#FBBF24', casing: '#78350F' };
        }
      }
      return null;
    }

    // Draw active route + live traffic indicator lines ON TOP of the elevated flyover deck.
    function drawElevatedRouteAndTraffic(c, bridge, projection, liftPx, routeState, realHalfW) {
      if (!routeState || !Array.isArray(routeState.route) || routeState.route.length < 2) return;
      const route = routeState.route;
      const b = bridge.bounds;
      const pad = 0.00025;
      const ramps = getRampLengths(bridge);
      const split = typeof routeState.progressSegIdx === 'number' ? routeState.progressSegIdx : -1;
      const activeCore = routeState.activeColor || '#4F7CFF';
      const activeCasing = routeState.casingColor || '#0D1B3E';
      const coreW = Math.max(3.6, Math.min(6.4, realHalfW * 0.62));
      const casingW = coreW + 2.4;

      let curRun = [];
      let curStyle = null;
      const flush = function () {
        if (curRun.length >= 2 && curStyle) {
          strokePath(c, curRun, curStyle.casing, casingW, null, 'round');
          strokePath(c, curRun, curStyle.core, coreW, null, 'round');
        }
        curRun = [];
        curStyle = null;
      };

      const liftAt = function (lat, lng, hdgDeg) {
        const proj = projectOntoBridge(bridge, lat, lng, hdgDeg);
        if (!proj || proj.dist > 14 || proj.align < 0.72) return null;
        const h = rampFactor(proj.distAlong, bridge.totalLength, ramps.startRampM, bridge.connectedStart, bridge.connectedEnd, ramps.endRampM);
        return liftPx * h;
      };

      for (let i = 0; i < route.length - 1; i++) {
        const a = route[i];
        const d = route[i + 1];
        if ((a.lat < b.minLat - pad && d.lat < b.minLat - pad) ||
            (a.lat > b.maxLat + pad && d.lat > b.maxLat + pad) ||
            (a.lng < b.minLng - pad && d.lng < b.minLng - pad) ||
            (a.lng > b.maxLng + pad && d.lng > b.maxLng + pad)) {
          flush();
          continue;
        }
        const segHdg = compassBearingDeg(a, d);
        const la = liftAt(a.lat, a.lng, segHdg);
        const ld = liftAt(d.lat, d.lng, segHdg);
        if (la === null || ld === null) {
          flush();
          continue;
        }
        const pa = projection.fromLatLngToContainerPixel(new google.maps.LatLng(a.lat, a.lng));
        const pd = projection.fromLatLngToContainerPixel(new google.maps.LatLng(d.lat, d.lng));
        if (!pa || !pd || !Number.isFinite(pa.x) || !Number.isFinite(pd.x)) {
          flush();
          continue;
        }
        const completed = split >= 0 && i < split;
        const tCol = completed ? null : getTrafficColorForSeg(i, routeState.spans);
        const style = completed
          ? { core: '#64748B', casing: '#1E293B' }
          : (tCol || { core: activeCore, casing: activeCasing });
        const ptA = { x: pa.x, y: pa.y - la };
        const ptD = { x: pd.x, y: pd.y - ld };
        if (curStyle && (curStyle.core !== style.core || curStyle.casing !== style.casing)) {
          curRun.push(ptA);
          flush();
        }
        if (curRun.length === 0) curRun.push(ptA);
        curRun.push(ptD);
        curStyle = style;
      }
      flush();
    }

    function drawBridge(c, bridge, projection, vw, vh, zoom, tiltDeg, usedLabels, routeState, nowMs, dtSec) {
      ensurePrepared(bridge);
      const rawPts = [];
      let anyVisible = false;
      const margin = 160;
      const total = bridge.totalLength;
      if (total < (bridge.onRoute ? 20 : 28)) return null;
      const ramps = getRampLengths(bridge);
      const startRampM = ramps.startRampM;
      const endRampM = ramps.endRampM;
      const maxRampM = Math.max(startRampM, endRampM);

      for (let i = 0; i < bridge.path.length; i++) {
        const pt = bridge.path[i];
        const cp = projection.fromLatLngToContainerPixel(new google.maps.LatLng(pt.lat, pt.lng));
        if (!cp || !Number.isFinite(cp.x) || !Number.isFinite(cp.y)) continue;
        if (cp.x >= -margin && cp.x <= vw + margin && cp.y >= -margin && cp.y <= vh + margin) {
          anyVisible = true;
        }
        rawPts.push({
          x: cp.x,
          y: cp.y,
          h: rampFactor(bridge.cum[i], total, startRampM, bridge.connectedStart, bridge.connectedEnd, endRampM),
        });
      }
      if (!anyVisible || rawPts.length < 2) return null;

      const midLat = bridge.path[Math.floor(bridge.path.length / 2)].lat;
      const isOneWay = !!bridge.oneWay;
      const realHalfW = computeDeckHalfWidthPx(bridge, midLat, zoom);
      const liftPx = computeDeckLiftPx(isOneWay, bridge.layer, zoom, tiltDeg);
      const deckThickPx = Math.max(2.6, Math.min(5.5, liftPx * 0.22));
      const shadowDx = realHalfW * 0.42;
      const shadowDy = Math.max(3, liftPx * 0.34);

      const geom = buildDeckGeometry(rawPts, realHalfW, liftPx, deckThickPx, shadowDx, shadowDy);
      if (!geom) return null;

      // 1. Subtle soft cast shadow on ground under the elevated viaduct
      c.save();
      c.fillStyle = 'rgba(2, 6, 23, 0.22)';
      traceRibbon(c, geom.leftShadow, geom.rightShadow);
      c.fill();
      c.restore();

      // 1b. Animated 3D cars beneath crossing roads (ONLY in nav mode and when rider is close)
      if (activeCarPools.has(bridge.id)) {
        updateAndDrawCarsBeneath(c, bridge, projection, zoom, nowMs, dtSec);
      }

      // 2. Open-air concrete support piers (NEVER placed on a crossing road beneath!)
      const pierIndices = computePierIndices(bridge.cum, total, 44, maxRampM, bridge.connectedStart, bridge.connectedEnd);
      const pierHalfW = Math.max(2.1, Math.min(4.2, realHalfW * (isOneWay ? 0.27 : 0.20)));
      for (let k = 0; k < pierIndices.length; k++) {
        const idx = pierIndices[k];
        const p = rawPts[idx];
        if (!p || p.h < 0.78) continue;
        if (isPierBlockedByRoad(bridge, bridge.cum[idx])) continue;
        const norm = geom.normals[idx];
        const lift = liftPx * p.h;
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

      // 2b. Solid tapered concrete retaining abutment walls on sloped entry/exit ramps ONLY (h < 0.78)
      c.save();
      c.globalAlpha = 0.86;
      for (let i = 0; i < rawPts.length - 1; i++) {
        const hMid = (rawPts[i].h + rawPts[i + 1].h) * 0.5;
        if (hMid <= 0.015 || hMid >= 0.78) continue;
        const dStart = bridge.cum[i];
        const dEnd = total - bridge.cum[i + 1];
        const inStartRamp = !bridge.connectedStart && dStart <= startRampM;
        const inEndRamp = !bridge.connectedEnd && dEnd <= endRampM;
        if (!inStartRamp && !inEndRamp) continue;
        c.fillStyle = '#475569';
        traceQuad(c, geom.leftTop[i], geom.leftTop[i + 1], geom.leftBot[i + 1], geom.leftBot[i]);
        c.fill();
        c.fillStyle = '#94A3B8';
        traceQuad(c, geom.rightTop[i], geom.rightTop[i + 1], geom.rightBot[i + 1], geom.rightBot[i]);
        c.fill();
        c.strokeStyle = 'rgba(15, 23, 42, 0.36)';
        c.lineWidth = 0.75;
        c.beginPath();
        c.moveTo(geom.leftTop[i].x, geom.leftTop[i].y);
        c.lineTo(geom.leftBot[i].x, geom.leftBot[i].y);
        c.moveTo(geom.rightTop[i].x, geom.rightTop[i].y);
        c.lineTo(geom.rightBot[i].x, geom.rightBot[i].y);
        c.stroke();
      }

      // 3. Thin concrete deck slab fascia (open underside so piers & roads beneath show clearly)
      for (let i = 0; i < rawPts.length - 1; i++) {
        if ((rawPts[i].h + rawPts[i + 1].h) * 0.5 <= 0.03) continue;
        c.fillStyle = '#475569';
        traceQuad(c, geom.leftTop[i], geom.leftTop[i + 1], geom.leftFascia[i + 1], geom.leftFascia[i]);
        c.fill();
        c.fillStyle = '#94A3B8';
        traceQuad(c, geom.rightTop[i], geom.rightTop[i + 1], geom.rightFascia[i + 1], geom.rightFascia[i]);
        c.fill();
      }
      c.restore();

      // 4. Translucent elevated dark slate asphalt deck (lets road lines & 3D cars beneath show through)
      c.save();
      c.globalAlpha = c.globalAlpha * (bridge.layer >= 2 ? 0.82 : 0.78);
      c.fillStyle = (sprites && sprites.asphaltPattern) ? sprites.asphaltPattern : '#2F3B4C';
      traceRibbon(c, geom.leftTop, geom.rightTop);
      c.fill();

      // 5. Crisp uniform curbs + green edge strips + lane dividers
      const curbStart = (bridge.connectedStart && geom.leftTop.length >= 4) ? 1 : 0;
      const curbEnd = (bridge.connectedEnd && geom.leftTop.length >= 4) ? geom.leftTop.length - 1 : geom.leftTop.length;
      const lCurbPts = geom.leftTop.slice(curbStart, curbEnd);
      const rCurbPts = geom.rightTop.slice(curbStart, curbEnd);
      const curbW = Math.max(1.0, Math.min(2.6, realHalfW * 0.11));
      const greenW = Math.max(0.95, Math.min(2.4, realHalfW * 0.10));
      const gLeft = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.11));
      const gRight = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.89));

      strokePath(c, lCurbPts, '#CBD5E1', curbW, null, 'butt');
      strokePath(c, rCurbPts, '#E2E8F0', curbW, null, 'butt');
      strokePath(c, gLeft, '#4ADE80', greenW, null, 'butt');
      strokePath(c, gRight, '#4ADE80', greenW, null, 'butt');

      const dashLen = Math.max(5, Math.min(18, realHalfW * 0.65));
      const dashGap = Math.max(5, Math.min(16, realHalfW * 0.55));
      const dashW = Math.max(0.95, Math.min(2.2, realHalfW * 0.08));

      if (isOneWay) {
        if (bridge.lanes >= 2 && realHalfW >= 6.5) {
          strokePath(c, geom.centerTop, 'rgba(248, 250, 252, 0.88)', dashW, [dashLen, dashGap], 'butt');
        }
        drawOneWayArrows(c, geom.centerTop, realHalfW);
      } else {
        const laneL = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.28));
        const laneR = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.72));
        strokePath(c, geom.centerTop, '#4ADE80', Math.max(1.1, greenW * 0.92), null, 'butt');
        if (realHalfW >= 7.5) {
          strokePath(c, laneL, 'rgba(248, 250, 252, 0.88)', dashW, [dashLen, dashGap], 'butt');
          strokePath(c, laneR, 'rgba(248, 250, 252, 0.88)', dashW, [dashLen, dashGap], 'butt');
        } else {
          strokePath(c, geom.centerTop, 'rgba(248, 250, 252, 0.88)', dashW, [dashLen, dashGap], 'butt');
        }
      }
      c.restore();

      // 6. Active route + live traffic indicator lines ON TOP of the elevated flyover deck
      if (routeState && routeState.route && routeState.route.length >= 2) {
        drawElevatedRouteAndTraffic(c, bridge, projection, liftPx, routeState, realHalfW);
      }

      // 7. Flyover name label
      if (bridge.name && realHalfW >= 6) {
        drawBridgeLabel(c, geom.centerTop, bridge.name, vw, vh, usedLabels);
      }

      return geom.centerTop[Math.floor(geom.centerTop.length / 2)];
    }

    function setMapRiderVisible(visible) {
      if (!riderProvider) return;
      try {
        const r = riderProvider();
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

    // Works for ALL prebuilt flyovers (not just OSM onRoute tags) when navigating or test riding!
    function findRiderDeckLift(visibleBridges, rider, zoom, tiltDeg) {
      let bestLift = 0;
      const list = visibleBridges && visibleBridges.length ? visibleBridges : bridges;
      for (let b = 0; b < list.length; b++) {
        const bridge = list[b];
        const maxDistM = bridge.oneWay ? 14.5 : 17.5;
        const proj = projectOntoBridge(bridge, rider.lat, rider.lng, rider.heading);
        if (!proj || proj.dist > maxDistM || proj.align < 0.68) continue;
        const ramps = getRampLengths(bridge);
        const h = rampFactor(proj.distAlong, bridge.totalLength, ramps.startRampM, bridge.connectedStart, bridge.connectedEnd, ramps.endRampM);
        const lift = computeDeckLiftPx(!!bridge.oneWay, bridge.layer, zoom, tiltDeg) * h;
        if (lift > bestLift) bestLift = lift;
      }
      return bestLift;
    }

    function drawElevatedRider(c, visibleBridges, projection, zoom, tiltDeg, rider) {
      if (!rider || !Number.isFinite(rider.lat) || !Number.isFinite(rider.lng) || !rider.svgUrl) {
        setMapRiderVisible(true);
        return;
      }
      const lift = findRiderDeckLift(visibleBridges, rider, zoom, tiltDeg);
      if (lift < 1.5) {
        setMapRiderVisible(true);
        return;
      }
      const cp = projection.fromLatLngToContainerPixel(new google.maps.LatLng(rider.lat, rider.lng));
      if (!cp || !Number.isFinite(cp.x) || !Number.isFinite(cp.y)) {
        setMapRiderVisible(true);
        return;
      }

      if (riderImgSrc !== rider.svgUrl) {
        riderImgSrc = rider.svgUrl;
        const img = new Image();
        img.onload = function () {
          if (riderImgSrc === rider.svgUrl) scheduleRender();
        };
        img.src = rider.svgUrl;
        riderImg = img;
      }
      if (!riderImg || !riderImg.complete) {
        setMapRiderVisible(true);
        return;
      }

      setMapRiderVisible(false);
      c.save();
      c.fillStyle = 'rgba(2, 6, 23, 0.42)';
      c.beginPath();
      c.ellipse(cp.x, cp.y - lift + 7, 14, 8, 0, 0, Math.PI * 2);
      c.fill();
      c.drawImage(riderImg, cp.x - 29, cp.y - lift - 29, 58, 58);
      c.restore();
    }

    function drawOverviewLine(c, bridge, projection, vw, vh, zoom) {
      const pts = [];
      let anyVisible = false;
      const margin = 40;
      const src = bridge.rawPts || bridge.path;
      if (!src || src.length < 2) return null;
      const step = src.length > 16 ? Math.ceil(src.length / 16) : 1;
      for (let i = 0; i < src.length; i += step) {
        const pt = src[i];
        const cp = projection.fromLatLngToContainerPixel(new google.maps.LatLng(pt.lat, pt.lng));
        if (!cp || !Number.isFinite(cp.x) || !Number.isFinite(cp.y)) continue;
        if (cp.x >= -margin && cp.x <= vw + margin && cp.y >= -margin && cp.y <= vh + margin) anyVisible = true;
        pts.push(cp);
      }
      if (src.length > 1 && (src.length - 1) % step !== 0) {
        const last = src[src.length - 1];
        const cp = projection.fromLatLngToContainerPixel(new google.maps.LatLng(last.lat, last.lng));
        if (cp && Number.isFinite(cp.x) && Number.isFinite(cp.y)) {
          if (cp.x >= -margin && cp.x <= vw + margin && cp.y >= -margin && cp.y <= vh + margin) anyVisible = true;
          pts.push(cp);
        }
      }
      if (!anyVisible || pts.length < 2) return null;

      if (zoom >= 12.0) {
        const w = zoom >= 14.0 ? (bridge.oneWay ? 4.4 : 6.8) : (bridge.oneWay ? 2.8 : 4.4);
        c.save();
        c.globalAlpha = 0.85;
        c.lineCap = 'round';
        c.lineJoin = 'round';
        c.strokeStyle = 'rgba(2, 6, 23, 0.30)';
        c.lineWidth = w + 1.2;
        c.beginPath();
        c.moveTo(pts[0].x + 1.5, pts[0].y + 2);
        for (let i = 1; i < pts.length; i++) c.lineTo(pts[i].x + 1.5, pts[i].y + 2);
        c.stroke();

        c.strokeStyle = '#334155';
        c.lineWidth = w;
        c.beginPath();
        c.moveTo(pts[0].x, pts[0].y - 2);
        for (let i = 1; i < pts.length; i++) c.lineTo(pts[i].x, pts[i].y - 2);
        c.stroke();

        c.strokeStyle = '#4ADE80';
        c.lineWidth = Math.max(1.0, w * 0.24);
        c.beginPath();
        c.moveTo(pts[0].x, pts[0].y - 2);
        for (let i = 1; i < pts.length; i++) c.lineTo(pts[i].x, pts[i].y - 2);
        c.stroke();
        c.restore();
      } else {
        const w = zoom >= 10.0 ? 2.4 : 1.8;
        c.save();
        c.lineCap = 'round';
        c.lineJoin = 'round';
        c.strokeStyle = bridge.onRoute ? 'rgba(56, 189, 248, 0.95)' : 'rgba(74, 222, 128, 0.85)';
        c.lineWidth = w;
        c.beginPath();
        c.moveTo(pts[0].x, pts[0].y);
        for (let i = 1; i < pts.length; i++) c.lineTo(pts[i].x, pts[i].y);
        c.stroke();
        c.restore();
      }
      return pts[Math.floor(pts.length / 2)];
    }

    function getCullBounds() {
      try {
        const b = map.getBounds && map.getBounds();
        if (!b) return null;
        const sw = b.getSouthWest();
        const ne = b.getNorthEast();
        // Generous padding accounts for tilted 3D perspective showing ramps near top/bottom edges.
        const padLat = Math.max(0.008, (ne.lat() - sw.lat()) * 0.65);
        const padLng = Math.max(0.008, (ne.lng() - sw.lng()) * 0.65);
        return {
          s: sw.lat() - padLat,
          n: ne.lat() + padLat,
          w: sw.lng() - padLng,
          e: ne.lng() + padLng,
        };
      } catch (_) {
        return null;
      }
    }

    let autoOffSent = false;
    let scheduled = false;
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

      if (!enabled || !bridges.length) {
        activeCarPools.clear();
        setMapRiderVisible(true);
        autoOffSent = false;
        return;
      }
      const projection = overlay.getProjection();
      if (!projection) {
        setMapRiderVisible(true);
        report('viaduct waiting: projection not ready');
        return;
      }

      const zoom = map.getZoom() || 17;
      if (zoom < MIN_3D_ZOOM) {
        // Automatically turn 3D mode OFF when zoomed out very high so the map never lags drawing 150km of data.
        activeCarPools.clear();
        setMapRiderVisible(true);
        enabled = false;
        if (!autoOffSent) {
          autoOffSent = true;
          report('viaduct auto-off: zoom ' + zoom.toFixed(1) + ' < ' + MIN_3D_ZOOM);
          try {
            if (typeof AccessBridge !== 'undefined' && AccessBridge.onFlyoverAutoOff) {
              AccessBridge.onFlyoverAutoOff(zoom);
            }
          } catch (_) {}
        }
        return;
      }
      autoOffSent = false;

      const tiltDeg = map.getTilt() || 0;
      const usedLabels = Object.create(null);
      const cull = getCullBounds();

      let rider = null;
      if (riderProvider) {
        try { rider = riderProvider(); } catch (_) {}
      }
      let routeState = null;
      if (routeProvider) {
        try { routeState = routeProvider(); } catch (_) {}
      }
      const navMode = !!(routeState && routeState.navMode);

      const visible = [];
      for (let i = 0; i < bridges.length; i++) {
        const br = bridges[i];
        if (cull && br.bounds) {
          if (br.bounds.maxLat < cull.s || br.bounds.minLat > cull.n ||
              br.bounds.maxLng < cull.w || br.bounds.minLng > cull.e) {
            continue;
          }
        }
        visible.push(br);
      }

      // Consistent full 3D rendering across all active zooms — sorted lower-to-upper & shorter-to-longer
      visible.sort(function (a, b) {
        if ((a.layer || 1) !== (b.layer || 1)) return (a.layer || 1) - (b.layer || 1);
        const la = a.totalLength || (a.rawPts ? a.rawPts.length : 0);
        const lb = b.totalLength || (b.rawPts ? b.rawPts.length : 0);
        return la - lb;
      });
      syncCarPoolsForNav(visible, navMode, rider);

      const nowMs = (typeof performance !== 'undefined' && performance.now) ? performance.now() : Date.now();
      const dtSec = lastCarTickMs > 0 ? Math.min(0.08, Math.max(0.008, (nowMs - lastCarTickMs) / 1000)) : 0.016;
      lastCarTickMs = nowMs;

      // Smooth fade-in only right at the auto-off boundary (14.2 -> 14.6)
      const fadeAlpha = zoom < 14.6 ? Math.max(0.15, (zoom - MIN_3D_ZOOM) / 0.4) : 1.0;
      ctx.save();
      ctx.globalAlpha = fadeAlpha;
      let rendered = 0;
      let samplePt = null;
      for (let i = 0; i < visible.length; i++) {
        const pt = drawBridge(ctx, visible[i], projection, vw, vh, zoom, tiltDeg, usedLabels, routeState, nowMs, dtSec);
        if (pt) {
          rendered++;
          if (!samplePt) samplePt = pt;
        }
      }
      ctx.restore();

      // Draw rider ON TOP of elevated flyover deck whenever aligned along any flyover!
      drawElevatedRider(ctx, visible, projection, zoom, tiltDeg, rider);

      if (rendered > 0 && samplePt) {
        report('viaduct draw: ' + rendered + '/' + bridges.length + ' visible z=' + zoom.toFixed(1) + ' tilt=' + Math.round(tiltDeg) + ' cars=' + activeCarPools.size);
      } else {
        report('viaduct draw: 0/' + bridges.length + ' in viewport z=' + zoom.toFixed(1));
      }

      // Keep animating ONLY while nav mode cars beneath a nearby flyover are active
      if (enabled && activeCarPools.size > 0) {
        scheduleRender();
      }
    }

    function scheduleRender() {
      if (scheduled) return;
      scheduled = true;
      rafId = requestAnimationFrame(render);
    }

    const overlay = new google.maps.OverlayView();
    overlay.onAdd = function () { ensureCanvas(); };
    overlay.draw = scheduleRender;
    overlay.onRemove = function () {
      activeCarPools.clear();
      setMapRiderVisible(true);
      if (rafId !== null) { cancelAnimationFrame(rafId); rafId = null; }
      if (canvas && canvas.parentNode) canvas.parentNode.removeChild(canvas);
      canvas = null; ctx = null; sprites = null;
    };
    overlay.setMap(map);

    const extraListeners = [
      map.addListener('heading_changed', scheduleRender),
      map.addListener('tilt_changed', scheduleRender),
      map.addListener('zoom_changed', scheduleRender),
      map.addListener('center_changed', scheduleRender),
      map.addListener('bounds_changed', scheduleRender),
    ];
    if (root.addEventListener) root.addEventListener('resize', scheduleRender);

    const api = function (points, spans) {
      const slices = (spans || [])
        .filter(function (s) { return s && s.k === 'bridge'; })
        .map(function (s) {
          const start = Math.max(0, Number(s.s) || 0);
          const end = Math.min((points || []).length - 2, Number(s.e) || 0);
          if (end < start) return null;
          return { pts: (points || []).slice(start, end + 2), name: '', onRoute: true, oneWay: false, lanes: 0 };
        })
        .filter(Boolean);
      routeBridges = buildBridgeList(slices, false);
      bridges = nearbyBridges.length > 0 ? nearbyBridges : routeBridges;
      scheduleRender();
    };
    api.setBridges = function (decks, skipStitch) {
      nearbyBridges = buildBridgeList(decks || [], !!skipStitch);
      bridges = nearbyBridges.length > 0 ? nearbyBridges : routeBridges;
      report('viaduct data: ' + bridges.length + ' bridge(s) enabled=' + enabled);
      scheduleRender();
    };
    api.setPack = function (pack) {
      const t0 = (typeof performance !== 'undefined' && performance.now) ? performance.now() : Date.now();
      const rawDecks = (pack && Array.isArray(pack.decks)) ? pack.decks : [];
      const converted = new Array(rawDecks.length);
      let kept = 0;
      for (let i = 0; i < rawDecks.length; i++) {
        const d = rawDecks[i];
        const flat = d && d.p;
        if (!flat || flat.length < 4) continue;
        const pts = new Array(Math.floor(flat.length / 2));
        let k = 0;
        for (let j = 0; j + 1 < flat.length; j += 2) {
          pts[k++] = { lat: flat[j], lng: flat[j + 1] };
        }
        converted[kept++] = {
          pts: pts,
          name: d.n || '',
          oneWay: d.o === 1,
          lanes: d.l || 0,
          layer: d.y || 1,
          shape: d.s || null,
          cs: d.cs === 1,
          ce: d.ce === 1,
          rs: d.rs || 0,
          re: d.re || 0,
          x: Array.isArray(d.x) ? d.x : [],
          onRoute: false,
        };
      }
      converted.length = kept;
      nearbyBridges = buildBridgeList(converted, true);
      bridges = nearbyBridges.length > 0 ? nearbyBridges : routeBridges;
      const ms = Math.round(((typeof performance !== 'undefined' && performance.now) ? performance.now() : Date.now()) - t0);
      report('viaduct pack loaded: ' + bridges.length + ' prebuilt flyovers (v' + ((pack && pack.v) || 0) + ') in ' + ms + 'ms enabled=' + enabled);
      scheduleRender();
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
      autoOffSent = false;
      if (!enabled) {
        activeCarPools.clear();
        setMapRiderVisible(true);
      }
      report('viaduct enabled=' + enabled + ' bridges=' + bridges.length);
      scheduleRender();
    };
    api.isEnabled = function () { return enabled; };
    api.setRiderProvider = function (fn) {
      riderProvider = typeof fn === 'function' ? fn : null;
      scheduleRender();
    };
    api.setRouteProvider = function (fn) {
      routeProvider = typeof fn === 'function' ? fn : null;
      scheduleRender();
    };
    api.refreshRider = scheduleRender;
    api.destroy = function () {
      activeCarPools.clear();
      setMapRiderVisible(true);
      extraListeners.forEach(function (l) { if (l && l.remove) l.remove(); });
      if (root.removeEventListener) root.removeEventListener('resize', scheduleRender);
      overlay.setMap(null);
    };
    report('viaduct overlay ready (v4 consistent+google-width+auto-off)');
    return api;
  }

  root.installFlyoverViaduct = installFlyoverViaduct;
  if (typeof module !== 'undefined' && module.exports) {
    module.exports = {
      MIN_3D_ZOOM,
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
