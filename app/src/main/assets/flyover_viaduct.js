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

  // Ramer-Douglas-Peucker simplification to keep straight flyovers crisp without micro-jitter.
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

  // Classify road geometry shape: straight, left_turn, right_turn, u_turn, or roundabout.
  function classifyShape(path) {
    if (!path || path.length < 3) return 'straight';
    const closed = path.length >= 6 && distMeters(path[0], path[path.length - 1]) <= 22;
    if (closed) return 'roundabout';
    let totalSignedTurn = 0;
    let totalAbsTurn = 0;
    let prevAng = null;
    for (let i = 1; i < path.length; i++) {
      if (distMeters(path[i - 1], path[i]) < 2.5) continue;
      const ang = bearingRad(path[i - 1], path[i]);
      if (prevAng !== null) {
        const d = signedAngleDelta(prevAng, ang);
        totalSignedTurn += d;
        totalAbsTurn += Math.abs(d);
      }
      prevAng = ang;
    }
    const absNet = Math.abs(totalSignedTurn);
    if (absNet >= (135 * Math.PI) / 180) return 'u_turn';
    if (absNet >= (26 * Math.PI) / 180) return totalSignedTurn > 0 ? 'left_turn' : 'right_turn';
    if (totalAbsTurn < (20 * Math.PI) / 180) return 'straight';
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

  // Merge split OSM bridge ways that meet end-to-end with matching direction into one continuous viaduct.
  // Eliminates fake mid-flyover roller-coaster dips when a single flyover is split into multiple OSM ways.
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
        onRoute: !!(it && it.onRoute),
        connectedStart: false,
        connectedEnd: false,
      });
    }

    const used = new Array(items.length).fill(false);
    const merged = [];
    const joinDistM = 20;
    const maxAngleRad = (38 * Math.PI) / 180;

    function tailAngle(pts) {
      const n = pts.length;
      return bearingRad(pts[Math.max(0, n - 2)], pts[n - 1]);
    }
    function headAngle(pts) {
      return bearingRad(pts[0], pts[Math.min(pts.length - 1, 1)]);
    }

    for (let i = 0; i < items.length; i++) {
      if (used[i]) continue;
      used[i] = true;
      const chain = {
        pts: items[i].pts.slice(),
        name: items[i].name,
        oneWay: items[i].oneWay,
        lanes: items[i].lanes,
        onRoute: items[i].onRoute,
        connectedStart: false,
        connectedEnd: false,
      };

      let extended = true;
      while (extended) {
        extended = false;
        const cEnd = chain.pts[chain.pts.length - 1];
        const cStart = chain.pts[0];
        const cEndAng = tailAngle(chain.pts);
        const cStartAng = headAngle(chain.pts);

        for (let j = 0; j < items.length; j++) {
          if (used[j]) continue;
          const cand = items[j];
          if (cand.oneWay !== chain.oneWay) continue;
          const candStart = cand.pts[0];
          const candEnd = cand.pts[cand.pts.length - 1];

          // Append cand after chain
          if (distMeters(cEnd, candStart) <= joinDistM &&
              angleDelta(cEndAng, headAngle(cand.pts)) <= maxAngleRad) {
            const skipFirst = distMeters(cEnd, candStart) < 2.0 ? 1 : 0;
            chain.pts = chain.pts.concat(cand.pts.slice(skipFirst));
            if (!chain.name && cand.name) chain.name = cand.name;
            chain.lanes = Math.max(chain.lanes, cand.lanes);
            chain.onRoute = chain.onRoute || cand.onRoute;
            used[j] = true;
            extended = true;
            break;
          }
          // Prepend cand before chain
          if (distMeters(candEnd, cStart) <= joinDistM &&
              angleDelta(tailAngle(cand.pts), cStartAng) <= maxAngleRad) {
            const skipLast = distMeters(candEnd, cStart) < 2.0 ? cand.pts.length - 1 : cand.pts.length;
            chain.pts = cand.pts.slice(0, skipLast).concat(chain.pts);
            if (!chain.name && cand.name) chain.name = cand.name;
            chain.lanes = Math.max(chain.lanes, cand.lanes);
            chain.onRoute = chain.onRoute || cand.onRoute;
            used[j] = true;
            extended = true;
            break;
          }
        }
      }
      merged.push(chain);
    }

    // Mark ends that touch another bridge deck (e.g. a ramp joining a main viaduct)
    // so they stay elevated at the junction instead of dipping to the ground.
    const touchDistM = 22;
    for (let i = 0; i < merged.length; i++) {
      const a = merged[i];
      const aStart = a.pts[0];
      const aEnd = a.pts[a.pts.length - 1];
      for (let j = 0; j < merged.length; j++) {
        if (i === j) continue;
        const b = merged[j];
        for (let k = 0; k < b.pts.length; k++) {
          const p = b.pts[k];
          if (!a.connectedStart && distMeters(aStart, p) <= touchDistM) a.connectedStart = true;
          if (!a.connectedEnd && distMeters(aEnd, p) <= touchDistM) a.connectedEnd = true;
          if (a.connectedStart && a.connectedEnd) break;
        }
        if (a.connectedStart && a.connectedEnd) break;
      }
    }

    return merged;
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

      // Thin concrete slab fascia directly under the deck so the piers underneath stay visible.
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

  // Reusable offscreen sprite/pattern textures built once for instant, low-cost rendering.
  function createSprites(mainCtx) {
    const sprites = { pier: null, arrow: null, asphaltPattern: null };
    if (typeof document === 'undefined' || !document.createElement) return sprites;
    try {
      // 1. Pre-shaded cylindrical concrete pier sprite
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
        pc.fillStyle = 'rgba(15, 23, 42, 0.5)';
        pc.fillRect(0, 60, 24, 4);
        sprites.pier = pierCv;
      }

      // 2. Reusable crisp white one-way forward chevron arrow sprite
      const arrCv = document.createElement('canvas');
      arrCv.width = 20;
      arrCv.height = 20;
      const ac = arrCv.getContext('2d');
      if (ac) {
        ac.fillStyle = 'rgba(248, 250, 252, 0.90)';
        ac.beginPath();
        ac.moveTo(19, 10);
        ac.lineTo(3, 3);
        ac.lineTo(7, 10);
        ac.lineTo(3, 17);
        ac.closePath();
        ac.fill();
        sprites.arrow = arrCv;
      }

      // 3. Reusable subtle asphalt deck grain pattern
      const tileCv = document.createElement('canvas');
      tileCv.width = 16;
      tileCv.height = 16;
      const tc = tileCv.getContext('2d');
      if (tc && mainCtx && mainCtx.createPattern) {
        tc.fillStyle = '#334155';
        tc.fillRect(0, 0, 16, 16);
        tc.fillStyle = 'rgba(255, 255, 255, 0.035)';
        tc.fillRect(2, 3, 2, 2);
        tc.fillRect(10, 8, 2, 2);
        tc.fillRect(6, 13, 2, 2);
        tc.fillStyle = 'rgba(2, 6, 23, 0.08)';
        tc.fillRect(11, 2, 2, 2);
        tc.fillRect(3, 10, 2, 2);
        sprites.asphaltPattern = mainCtx.createPattern(tileCv, 'repeat');
      }
    } catch (_) {}
    return sprites;
  }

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
    let riderImg = null;
    let riderImgSrc = '';
    let riderHiddenOnMap = false;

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
        : (rawShape === 'straight' ? simplifyPath(br.rawPts, 3.0) : smoothLatLng(br.rawPts, rawShape === 'roundabout' ? 1 : 2));
      const stepM = rawShape === 'straight' ? 18 : 10;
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
              onRoute: !!(it && it.onRoute),
              shape: (it && typeof it.shape === 'string') ? it.shape : null,
              connectedStart: !!(it && it.cs),
              connectedEnd: !!(it && it.ce),
              rampStartM: (it && Number(it.rs) > 0) ? Number(it.rs) : 0,
              rampEndM: (it && Number(it.re) > 0) ? Number(it.re) : 0,
            };
          })
        : stitchRawBridges(rawItems);
      return items
        .map(function (item) {
          if (!item.pts || item.pts.length < 2) return null;
          return {
            rawPts: item.pts,
            path: null,
            cum: null,
            totalLength: 0,
            bounds: computeBounds(item.pts),
            name: item.name,
            oneWay: item.oneWay,
            lanes: item.lanes,
            onRoute: item.onRoute,
            shape: item.shape,
            skipStitch: !!skipStitch,
            connectedStart: !!item.connectedStart,
            connectedEnd: !!item.connectedEnd,
            rampStartM: item.rampStartM || 0,
            rampEndM: item.rampEndM || 0,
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

    function drawOneWayArrows(c, centerTop, realHalfW) {
      const size = Math.max(8, Math.min(13, realHalfW * 1.15));
      const arrowSprite = sprites && sprites.arrow;
      let distAccum = 28;
      for (let i = 1; i < centerTop.length; i++) {
        const a = centerTop[i - 1];
        const b = centerTop[i];
        const seg = Math.hypot(b.x - a.x, b.y - a.y);
        if (seg < 2) continue;
        distAccum += seg;
        if (distAccum < 58) continue;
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
          c.fillStyle = 'rgba(248, 250, 252, 0.90)';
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
      if (spanPx < 120) return;
      let angle = Math.atan2(b.y - a.y, b.x - a.x);
      if (angle > Math.PI / 2) angle -= Math.PI;
      if (angle < -Math.PI / 2) angle += Math.PI;
      if (usedLabels) usedLabels[key] = true;
      c.save();
      c.translate(m.x, m.y);
      c.rotate(angle);
      c.font = '700 11px system-ui, -apple-system, sans-serif';
      c.textAlign = 'center';
      c.textBaseline = 'middle';
      c.lineWidth = 3.5;
      c.strokeStyle = 'rgba(15, 23, 42, 0.92)';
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

      // Ground shadow under pillar foot
      c.fillStyle = 'rgba(2, 6, 23, 0.44)';
      c.beginPath();
      c.ellipse(
        bx + shadowDx * 0.25 * h,
        by + shadowDy * 0.25 * h,
        pierHalfW * 1.55,
        pierHalfW * 0.85,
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

      // Fallback vector shaft when running in a minimal mock context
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

    function drawBridge(c, bridge, projection, vw, vh, zoom, tiltDeg, usedLabels) {
      ensurePrepared(bridge);
      const rawPts = [];
      let anyVisible = false;
      const margin = 160;
      const total = bridge.totalLength;
      if (total < (bridge.onRoute ? 20 : 28)) return null;
      const defaultRamp = Math.min(84, Math.max(42, total * 0.24));
      const startRampM = bridge.rampStartM > 0 ? Math.max(36, bridge.rampStartM) : defaultRamp;
      const endRampM = bridge.rampEndM > 0 ? Math.max(36, bridge.rampEndM) : defaultRamp;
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
      const nominalHalfM = isOneWay ? 4.3 : 7.8;
      const minHalfW = isOneWay ? (zoom >= 15.5 ? 5.6 : 4.2) : (zoom >= 15.5 ? 8.6 : 6.2);
      const maxHalfW = isOneWay ? 16 : 24;
      const realHalfW = Math.max(minHalfW, Math.min(maxHalfW, metresToPixels(nominalHalfM, midLat, zoom)));
      const tiltBoost = 0.78 + 0.42 * Math.min(1, tiltDeg / 45);
      const liftPx = Math.max(16, Math.min(44, (isOneWay ? 22 : 28) * tiltBoost * (zoom >= 17 ? 1.1 : 0.92)));
      const deckThickPx = Math.max(4.5, Math.min(8.5, liftPx * 0.24));
      const shadowDx = realHalfW * 0.75;
      const shadowDy = Math.max(8, liftPx * 0.42);

      const geom = buildDeckGeometry(rawPts, realHalfW, liftPx, deckThickPx, shadowDx, shadowDy);
      if (!geom) return null;

      // 1. Soft cast shadow on ground under the elevated viaduct (shows open gap below road)
      c.save();
      c.fillStyle = 'rgba(2, 6, 23, 0.36)';
      traceRibbon(c, geom.leftShadow, geom.rightShadow);
      c.fill();
      c.restore();

      // 1b. Ground touchdown asphalt apron at unconnected entry/exit ramp ends
      const drawApron = function (idx, dirSign) {
        const p = rawPts[idx];
        const nextIdx = Math.max(0, Math.min(rawPts.length - 1, idx + dirSign));
        const q = rawPts[nextIdx];
        if (!p || !q) return;
        const tx = q.x - p.x;
        const ty = q.y - p.y;
        const tLen = Math.hypot(tx, ty) || 1;
        const ux = (tx / tLen) * Math.min(26, realHalfW * 2.4);
        const uy = (ty / tLen) * Math.min(26, realHalfW * 2.4);
        const norm = geom.normals[idx];
        const w = realHalfW * 1.02;
        c.save();
        c.fillStyle = 'rgba(47, 59, 76, 0.85)';
        traceQuad(
          c,
          { x: p.x + norm.x * w, y: p.y + norm.y * w },
          { x: p.x - norm.x * w, y: p.y - norm.y * w },
          { x: p.x - ux - norm.x * w * 0.88, y: p.y - uy - norm.y * w * 0.88 },
          { x: p.x - ux + norm.x * w * 0.88, y: p.y - uy + norm.y * w * 0.88 }
        );
        c.fill();
        // Crisp white chevron bar marking ground-level ramp mouth
        c.strokeStyle = 'rgba(226, 232, 240, 0.65)';
        c.lineWidth = 1.4;
        c.beginPath();
        c.moveTo(p.x + norm.x * w * 0.82, p.y + norm.y * w * 0.82);
        c.lineTo(p.x - norm.x * w * 0.82, p.y - norm.y * w * 0.82);
        c.stroke();
        c.restore();
      };
      if (!bridge.connectedStart) drawApron(0, 1);
      if (!bridge.connectedEnd) drawApron(rawPts.length - 1, -1);

      // 2. Open-air concrete support piers / pillars rising from ground to deck soffit
      //    (placed along the raised middle span where h >= 0.78; sloped ends use retaining walls)
      const pierIndices = computePierIndices(bridge.cum, total, 44, maxRampM, bridge.connectedStart, bridge.connectedEnd);
      const pierHalfW = Math.max(2.6, Math.min(5.2, realHalfW * (isOneWay ? 0.28 : 0.2)));
      for (let k = 0; k < pierIndices.length; k++) {
        const idx = pierIndices[k];
        const p = rawPts[idx];
        if (!p || p.h < 0.78) continue;
        const norm = geom.normals[idx];
        const lift = liftPx * p.h;
        const deckThick = deckThickPx * Math.min(1, p.h * 1.6);
        if (isOneWay) {
          drawPierColumn(c, p.x, p.y, pierHalfW, lift, deckThick, shadowDx, shadowDy, p.h);
        } else {
          for (const side of [-0.46, 0.46]) {
            const bx = p.x + norm.x * realHalfW * side;
            const by = p.y + norm.y * realHalfW * side;
            drawPierColumn(c, bx, by, pierHalfW, lift, deckThick, shadowDx, shadowDy, p.h);
          }
        }
        // Horizontal concrete pier cap crossbeam right beneath the deck soffit
        const capTopY = p.y - lift + deckThick * 0.52;
        const capBotY = p.y - lift + deckThick * 1.38;
        const capHalfW = realHalfW * 0.88;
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

      // 2b. Solid tapered concrete retaining walls (abutments) on sloped entry/exit ramps ONLY (h < 0.78)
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
        // Vertical concrete expansion joint rib along the ramp retaining wall
        c.strokeStyle = 'rgba(15, 23, 42, 0.42)';
        c.lineWidth = 0.9;
        c.beginPath();
        c.moveTo(geom.leftTop[i].x, geom.leftTop[i].y);
        c.lineTo(geom.leftBot[i].x, geom.leftBot[i].y);
        c.moveTo(geom.rightTop[i].x, geom.rightTop[i].y);
        c.lineTo(geom.rightBot[i].x, geom.rightBot[i].y);
        c.stroke();
      }

      // 3. Thin concrete deck slab fascia (leaves middle underside open so pillars stay visible!)
      for (let i = 0; i < rawPts.length - 1; i++) {
        if ((rawPts[i].h + rawPts[i + 1].h) * 0.5 <= 0.03) continue;
        c.fillStyle = '#475569';
        traceQuad(c, geom.leftTop[i], geom.leftTop[i + 1], geom.leftFascia[i + 1], geom.leftFascia[i]);
        c.fill();
        c.fillStyle = '#94A3B8';
        traceQuad(c, geom.rightTop[i], geom.rightTop[i + 1], geom.rightFascia[i + 1], geom.rightFascia[i]);
        c.fill();
        c.strokeStyle = 'rgba(15, 23, 42, 0.72)';
        c.lineWidth = 1.1;
        c.beginPath();
        c.moveTo(geom.leftFascia[i].x, geom.leftFascia[i].y);
        c.lineTo(geom.leftFascia[i + 1].x, geom.leftFascia[i + 1].y);
        c.moveTo(geom.rightFascia[i].x, geom.rightFascia[i].y);
        c.lineTo(geom.rightFascia[i + 1].x, geom.rightFascia[i + 1].y);
        c.stroke();
      }

      // 4. Elevated dark slate asphalt deck surface using reusable pre-baked pattern
      c.fillStyle = (sprites && sprites.asphaltPattern) ? sprites.asphaltPattern : '#2F3B4C';
      traceRibbon(c, geom.leftTop, geom.rightTop);
      c.fill();
      const innerL = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.14));
      const innerR = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.86));
      c.fillStyle = 'rgba(71, 85, 105, 0.35)';
      traceRibbon(c, innerL, innerR);
      c.fill();

      // 5. Outer bright concrete curbs + green strips + lane markings (1-way vs 2-way)
      const curbW = Math.max(1.4, realHalfW * 0.14);
      const greenW = Math.max(1.2, realHalfW * 0.11);
      const gLeft = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.11));
      const gRight = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.89));

      strokePath(c, geom.leftTop, '#CBD5E1', curbW, null, 'butt');
      strokePath(c, geom.rightTop, '#E2E8F0', curbW, null, 'butt');
      strokePath(c, gLeft, '#4ADE80', greenW, null, 'butt');
      strokePath(c, gRight, '#4ADE80', greenW, null, 'butt');

      const dashLen = Math.max(5, realHalfW * 0.55);
      const dashGap = Math.max(5, realHalfW * 0.5);
      const dashW = Math.max(1.1, realHalfW * 0.09);

      if (isOneWay) {
        if (bridge.lanes >= 2 && realHalfW >= 8) {
          strokePath(c, geom.centerTop, 'rgba(248, 250, 252, 0.90)', dashW, [dashLen, dashGap], 'butt');
        }
        drawOneWayArrows(c, geom.centerTop, realHalfW);
      } else {
        const laneL = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.28));
        const laneR = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.72));
        strokePath(c, geom.centerTop, '#4ADE80', Math.max(1.4, greenW * 0.95), null, 'butt');
        if (realHalfW >= 9) {
          strokePath(c, laneL, 'rgba(248, 250, 252, 0.92)', dashW, [dashLen, dashGap], 'butt');
          strokePath(c, laneR, 'rgba(248, 250, 252, 0.92)', dashW, [dashLen, dashGap], 'butt');
        } else {
          strokePath(c, geom.centerTop, 'rgba(248, 250, 252, 0.92)', dashW, [dashLen, dashGap], 'butt');
        }
      }

      // 6. Road/flyover name label rendered once per unique name per frame
      if (bridge.name && realHalfW >= 7.5) {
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

    function findRiderDeckLift(riderLat, riderLng, zoom, tiltDeg) {
      let bestLift = 0;
      const latScale = 111320;
      const lonScale = 111320 * Math.cos((riderLat * Math.PI) / 180);
      const rampLen = 78;

      for (let b = 0; b < bridges.length; b++) {
        const bridge = bridges[b];
        if (!bridge.onRoute) continue;
        ensurePrepared(bridge);
        const maxDistM = bridge.oneWay ? 9.5 : 13.5;
        const isOneWay = !!bridge.oneWay;
        const tiltBoost = 0.78 + 0.42 * Math.min(1, tiltDeg / 45);
        const liftPx = Math.max(16, Math.min(44, (isOneWay ? 22 : 28) * tiltBoost * (zoom >= 17 ? 1.1 : 0.92)));
        const total = bridge.totalLength;
        const defaultRamp = Math.min(84, Math.max(42, total * 0.24));
        const startRampM = bridge.rampStartM > 0 ? Math.max(36, bridge.rampStartM) : defaultRamp;
        const endRampM = bridge.rampEndM > 0 ? Math.max(36, bridge.rampEndM) : defaultRamp;
        for (let i = 0; i < bridge.path.length - 1; i++) {
          const a = bridge.path[i];
          const c = bridge.path[i + 1];
          const ax = (a.lng - riderLng) * lonScale;
          const ay = (a.lat - riderLat) * latScale;
          const bx = (c.lng - riderLng) * lonScale;
          const by = (c.lat - riderLat) * latScale;
          const dx = bx - ax;
          const dy = by - ay;
          const lenSq = dx * dx + dy * dy;
          let t = 0;
          if (lenSq > 0.001) {
            t = Math.max(0, Math.min(1, -(ax * dx + ay * dy) / lenSq));
          }
          const dist = Math.hypot(ax + dx * t, ay + dy * t);
          if (dist <= maxDistM) {
            const distAlong = bridge.cum[i] + (bridge.cum[i + 1] - bridge.cum[i]) * t;
            const h = rampFactor(distAlong, total, startRampM, bridge.connectedStart, bridge.connectedEnd, endRampM);
            const lift = liftPx * h;
            if (lift > bestLift) bestLift = lift;
          }
        }
      }
      return bestLift;
    }

    function drawElevatedRider(c, projection, zoom, tiltDeg) {
      if (!riderProvider) return;
      let r = null;
      try { r = riderProvider(); } catch (_) { return; }
      if (!r || !Number.isFinite(r.lat) || !Number.isFinite(r.lng) || !r.svgUrl) {
        setMapRiderVisible(true);
        return;
      }
      const lift = findRiderDeckLift(r.lat, r.lng, zoom, tiltDeg);
      if (lift < 2) {
        setMapRiderVisible(true);
        return;
      }
      const cp = projection.fromLatLngToContainerPixel(new google.maps.LatLng(r.lat, r.lng));
      if (!cp || !Number.isFinite(cp.x) || !Number.isFinite(cp.y)) {
        setMapRiderVisible(true);
        return;
      }

      if (riderImgSrc !== r.svgUrl) {
        riderImgSrc = r.svgUrl;
        const img = new Image();
        img.onload = function () {
          if (riderImgSrc === r.svgUrl) scheduleRender();
        };
        img.src = r.svgUrl;
        riderImg = img;
      }
      if (!riderImg || !riderImg.complete) {
        setMapRiderVisible(true);
        return;
      }

      setMapRiderVisible(false);
      // Contact shadow directly on the elevated deck under the scooter
      c.save();
      c.fillStyle = 'rgba(2, 6, 23, 0.42)';
      c.beginPath();
      c.ellipse(cp.x, cp.y - lift + 7, 15, 9, 0, 0, Math.PI * 2);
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
        // Mid-zoom simplified elevated ribbon + soft shadow
        const w = zoom >= 14.0 ? (bridge.oneWay ? 5.5 : 8.5) : (bridge.oneWay ? 3.5 : 5.5);
        c.save();
        c.lineCap = 'round';
        c.lineJoin = 'round';
        c.strokeStyle = 'rgba(2, 6, 23, 0.35)';
        c.lineWidth = w + 1.5;
        c.beginPath();
        c.moveTo(pts[0].x + 2, pts[0].y + 3);
        for (let i = 1; i < pts.length; i++) c.lineTo(pts[i].x + 2, pts[i].y + 3);
        c.stroke();

        c.strokeStyle = '#334155';
        c.lineWidth = w;
        c.beginPath();
        c.moveTo(pts[0].x, pts[0].y - 3);
        for (let i = 1; i < pts.length; i++) c.lineTo(pts[i].x, pts[i].y - 3);
        c.stroke();

        c.strokeStyle = '#4ADE80';
        c.lineWidth = Math.max(1.2, w * 0.24);
        c.beginPath();
        c.moveTo(pts[0].x, pts[0].y - 3);
        for (let i = 1; i < pts.length; i++) c.lineTo(pts[i].x, pts[i].y - 3);
        c.stroke();
        c.restore();
      } else {
        // Low-zoom (100-150 km overview): crisp glowing flyover marker line
        const w = zoom >= 10.0 ? 2.6 : 1.9;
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
        const padLat = Math.max(0.004, (ne.lat() - sw.lat()) * 0.2);
        const padLng = Math.max(0.004, (ne.lng() - sw.lng()) * 0.2);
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
        setMapRiderVisible(true);
        return;
      }
      const projection = overlay.getProjection();
      if (!projection) {
        setMapRiderVisible(true);
        report('viaduct waiting: projection not ready');
        return;
      }
      const zoom = map.getZoom() || 17;
      const tiltDeg = map.getTilt() || 0;
      const usedLabels = Object.create(null);
      const cull = getCullBounds();

      let rendered = 0;
      let samplePt = null;
      const fullDetail = zoom >= 15.0;
      for (let i = 0; i < bridges.length; i++) {
        const br = bridges[i];
        if (cull && br.bounds) {
          if (br.bounds.maxLat < cull.s || br.bounds.minLat > cull.n ||
              br.bounds.maxLng < cull.w || br.bounds.minLng > cull.e) {
            continue;
          }
        }
        const pt = fullDetail
          ? drawBridge(ctx, br, projection, vw, vh, zoom, tiltDeg, usedLabels)
          : drawOverviewLine(ctx, br, projection, vw, vh, zoom);
        if (pt) {
          rendered++;
          if (!samplePt) samplePt = pt;
        }
      }

      // Draw rider ON TOP of elevated flyover deck whenever route puts them on a flyover
      if (fullDetail) {
        drawElevatedRider(ctx, projection, zoom, tiltDeg);
      } else {
        setMapRiderVisible(true);
      }

      if (rendered > 0 && samplePt) {
        report('viaduct draw: ' + rendered + '/' + bridges.length + ' visible @ (' + Math.round(samplePt.x) + ',' + Math.round(samplePt.y) + ') z=' + zoom.toFixed(1) + ' lod=' + (fullDetail ? '3d' : (zoom >= 12 ? 'ribbon' : 'overview')));
      } else {
        report('viaduct draw: 0/' + bridges.length + ' in viewport z=' + zoom.toFixed(1));
      }
    }

    function scheduleRender() {
      if (scheduled) return;
      scheduled = true;
      rafId = requestAnimationFrame(render);
    }

    const overlay = new google.maps.OverlayView();
    overlay.onAdd = function () {
      ensureCanvas();
    };
    overlay.draw = scheduleRender;
    overlay.onRemove = function () {
      setMapRiderVisible(true);
      if (rafId !== null) {
        cancelAnimationFrame(rafId);
        rafId = null;
      }
      if (canvas && canvas.parentNode) canvas.parentNode.removeChild(canvas);
      canvas = null;
      ctx = null;
      sprites = null;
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
      report('viaduct data: ' + bridges.length + ' bridge(s) (' + nearbyBridges.length + ' nearby, ' + routeBridges.length + ' on-route) enabled=' + enabled);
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
          shape: d.s || null,
          cs: d.cs === 1,
          ce: d.ce === 1,
          rs: d.rs || 0,
          re: d.re || 0,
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
      if (!enabled) setMapRiderVisible(true);
      report('viaduct enabled=' + enabled + ' bridges=' + bridges.length);
      scheduleRender();
    };
    api.isEnabled = function () { return enabled; };
    api.setRiderProvider = function (fn) {
      riderProvider = typeof fn === 'function' ? fn : null;
      scheduleRender();
    };
    api.refreshRider = scheduleRender;
    api.destroy = function () {
      setMapRiderVisible(true);
      extraListeners.forEach(function (l) { if (l && l.remove) l.remove(); });
      if (root.removeEventListener) root.removeEventListener('resize', scheduleRender);
      overlay.setMap(null);
    };
    report('viaduct overlay ready (fixed canvas + sprites + stitch)');
    return api;
  }

  root.installFlyoverViaduct = installFlyoverViaduct;
  if (typeof module !== 'undefined' && module.exports) {
    module.exports = {
      rampFactor,
      metresToPixels,
      computePierIndices,
      simplifyPath,
      classifyShape,
      stitchRawBridges,
      smoothLatLng,
      densifyLatLng,
      buildDeckGeometry,
      installFlyoverViaduct,
    };
  }
})(typeof window !== 'undefined' ? window : globalThis);
