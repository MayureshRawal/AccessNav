// Raised 3D pillar-based flyover viaduct renderer using a fixed 2D <canvas> overlay.
// Intentionally avoids google.maps.WebGLOverlayView (broke 3D/test-ride rotation on device)
// AND avoids panes.overlayLayer (hidden/clipped behind Google Maps JS VECTOR WebGL tiles).
// Mounted on document.body with pointer-events:none so all gestures pass straight through.
(function (root) {
  function rampFactor(distFromStart, totalLength, rampLength) {
    if (totalLength <= 0) return 0;
    const r = Math.min(rampLength, totalLength * 0.38);
    if (r <= 0) return 1;
    const d = Math.max(0, Math.min(distFromStart, totalLength - distFromStart));
    const t = Math.min(1, d / r);
    return t * t * (3 - 2 * t);
  }

  function metresToPixels(metres, latDeg, zoom) {
    const rad = (latDeg * Math.PI) / 180;
    const mpp = (156543.03392 * Math.cos(rad)) / Math.pow(2, zoom);
    return mpp > 0 ? metres / mpp : 0;
  }

  function computePierIndices(cumDist, totalLength, spacingMetres, rampMetres) {
    const indices = [];
    if (!cumDist || cumDist.length < 3 || totalLength < 42) return indices;
    const minEnd = Math.min(rampMetres * 0.45, totalLength * 0.18);
    let next = Math.max(minEnd, spacingMetres * 0.55);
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
      const latScale = 111320;
      const lonScale = 111320 * Math.cos(((a.lat + b.lat) * 0.5 * Math.PI) / 180);
      const segLen = Math.hypot((b.lng - a.lng) * lonScale, (b.lat - a.lat) * latScale);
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

  function installFlyoverViaduct(map) {
    if (!map || !root.google || !root.google.maps || !root.google.maps.OverlayView) return null;

    let canvas = null;
    let ctx = null;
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
      return canvas;
    }

    function computeCumDist(path) {
      const cum = [0];
      for (let i = 1; i < path.length; i++) {
        const a = path[i - 1];
        const b = path[i];
        const latScale = 111320;
        const lonScale = 111320 * Math.cos(((a.lat + b.lat) * 0.5 * Math.PI) / 180);
        cum.push(cum[i - 1] + Math.hypot((b.lng - a.lng) * lonScale, (b.lat - a.lat) * latScale));
      }
      return cum;
    }

    function buildBridgeList(rawItems) {
      return (rawItems || [])
        .map(function (item) {
          const slice = Array.isArray(item) ? item : (item && item.pts ? item.pts : null);
          const name = (item && typeof item.name === 'string') ? item.name.trim() : '';
          const oneWay = !!(item && item.oneWay);
          const lanes = (item && Number(item.lanes)) ? Number(item.lanes) : 0;
          const onRoute = !!(item && item.onRoute);
          if (!slice || slice.length < 2) return null;
          const smoothed = smoothLatLng(slice, 2);
          const path = densifyLatLng(smoothed, 14);
          const cum = computeCumDist(path);
          const totalLength = cum[cum.length - 1] || 0;
          // Drop tiny disconnected fragments unless they belong to the active route.
          const minLen = onRoute ? 20 : 38;
          return totalLength >= minLen ? { path, cum, totalLength, name, oneWay, lanes, onRoute } : null;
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
      const size = Math.max(4.5, Math.min(8, realHalfW * 0.6));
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
        c.fillStyle = 'rgba(248, 250, 252, 0.85)';
        c.beginPath();
        c.moveTo(size * 0.9, 0);
        c.lineTo(-size * 0.7, -size * 0.58);
        c.lineTo(-size * 0.35, 0);
        c.lineTo(-size * 0.7, size * 0.58);
        c.closePath();
        c.fill();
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

    function drawPierColumn(c, bx, by, norm, pierHalfW, lift, deckThick, shadowDx, shadowDy, h) {
      const shaftTopY = by - lift + deckThick * 0.72;
      const shaftBotY = by + 2;
      if (shaftBotY <= shaftTopY + 2) return;

      const plx = bx + norm.x * pierHalfW;
      const ply = by + norm.y * pierHalfW;
      const prx = bx - norm.x * pierHalfW;
      const pry = by - norm.y * pierHalfW;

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

      // Lit concrete shaft
      c.fillStyle = '#CBD5E1';
      traceQuad(
        c,
        { x: plx, y: shaftTopY + (ply - by) * 0.25 },
        { x: prx, y: shaftTopY + (pry - by) * 0.25 },
        { x: prx, y: shaftBotY },
        { x: plx, y: shaftBotY }
      );
      c.fill();

      // Shaded right half for cylindrical 3D depth
      c.fillStyle = '#475569';
      traceQuad(
        c,
        { x: bx, y: shaftTopY },
        { x: prx, y: shaftTopY + (pry - by) * 0.25 },
        { x: prx, y: shaftBotY },
        { x: bx, y: shaftBotY }
      );
      c.fill();

      // Thin base plinth outline
      c.strokeStyle = 'rgba(15, 23, 42, 0.48)';
      c.lineWidth = 0.9;
      c.beginPath();
      c.moveTo(plx, shaftBotY);
      c.lineTo(prx, shaftBotY);
      c.stroke();
    }

    function drawBridge(c, bridge, projection, vw, vh, zoom, tiltDeg, usedLabels) {
      const rawPts = [];
      let anyVisible = false;
      const margin = 160;
      const total = bridge.totalLength;
      const rampLen = 50;

      for (let i = 0; i < bridge.path.length; i++) {
        const pt = bridge.path[i];
        const cp = projection.fromLatLngToContainerPixel(new google.maps.LatLng(pt.lat, pt.lng));
        if (!cp || !Number.isFinite(cp.x) || !Number.isFinite(cp.y)) continue;
        if (cp.x >= -margin && cp.x <= vw + margin && cp.y >= -margin && cp.y <= vh + margin) {
          anyVisible = true;
        }
        rawPts.push({ x: cp.x, y: cp.y, h: rampFactor(bridge.cum[i], total, rampLen) });
      }
      if (!anyVisible || rawPts.length < 2) return null;

      const midLat = bridge.path[Math.floor(bridge.path.length / 2)].lat;
      const isOneWay = !!bridge.oneWay;
      const nominalHalfM = isOneWay ? 4.8 : 8.2;
      const minHalfW = isOneWay ? (zoom >= 15.5 ? 6.0 : 4.5) : (zoom >= 15.5 ? 9.0 : 6.5);
      const maxHalfW = isOneWay ? 16 : 24;
      const realHalfW = Math.max(minHalfW, Math.min(maxHalfW, metresToPixels(nominalHalfM, midLat, zoom)));
      const tiltBoost = 0.78 + 0.42 * Math.min(1, tiltDeg / 45);
      const liftPx = Math.max(16, Math.min(44, (isOneWay ? 22 : 28) * tiltBoost * (zoom >= 17 ? 1.1 : 0.92)));
      const deckThickPx = Math.max(4.5, Math.min(8.5, liftPx * 0.24));
      const shadowDx = realHalfW * 0.75;
      const shadowDy = Math.max(8, liftPx * 0.42);

      const geom = buildDeckGeometry(rawPts, realHalfW, liftPx, deckThickPx, shadowDx, shadowDy);
      if (!geom) return null;

      // 1. Soft cast shadow on ground under the elevated viaduct (shows gap below road)
      c.save();
      c.fillStyle = 'rgba(2, 6, 23, 0.34)';
      traceRibbon(c, geom.leftShadow, geom.rightShadow);
      c.fill();
      c.restore();

      // 2. Open-air concrete support piers / pillars rising from ground to deck soffit
      const pierIndices = computePierIndices(bridge.cum, total, 44, rampLen);
      const pierHalfW = Math.max(2.6, Math.min(5.2, realHalfW * (isOneWay ? 0.28 : 0.2)));
      for (let k = 0; k < pierIndices.length; k++) {
        const idx = pierIndices[k];
        const p = rawPts[idx];
        if (!p || p.h < 0.28) continue;
        const norm = geom.normals[idx];
        const lift = liftPx * p.h;
        const deckThick = deckThickPx * Math.min(1, p.h * 1.6);
        if (isOneWay) {
          drawPierColumn(c, p.x, p.y, norm, pierHalfW, lift, deckThick, shadowDx, shadowDy, p.h);
        } else {
          for (const side of [-0.46, 0.46]) {
            const bx = p.x + norm.x * realHalfW * side;
            const by = p.y + norm.y * realHalfW * side;
            drawPierColumn(c, bx, by, norm, pierHalfW, lift, deckThick, shadowDx, shadowDy, p.h);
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

      // 3. Thin concrete deck slab fascia (leaves underside open so pillars stay visible!)
      for (let i = 0; i < rawPts.length - 1; i++) {
        if ((rawPts[i].h + rawPts[i + 1].h) * 0.5 <= 0.03) continue;
        c.fillStyle = '#475569';
        traceQuad(c, geom.leftTop[i], geom.leftTop[i + 1], geom.leftFascia[i + 1], geom.leftFascia[i]);
        c.fill();
        c.fillStyle = '#94A3B8';
        traceQuad(c, geom.rightTop[i], geom.rightTop[i + 1], geom.rightFascia[i + 1], geom.rightFascia[i]);
        c.fill();
        c.strokeStyle = 'rgba(15, 23, 42, 0.68)';
        c.lineWidth = 1.0;
        c.beginPath();
        c.moveTo(geom.leftFascia[i].x, geom.leftFascia[i].y);
        c.lineTo(geom.leftFascia[i + 1].x, geom.leftFascia[i + 1].y);
        c.moveTo(geom.rightFascia[i].x, geom.rightFascia[i].y);
        c.lineTo(geom.rightFascia[i + 1].x, geom.rightFascia[i + 1].y);
        c.stroke();
      }

      // 4. Elevated dark slate asphalt deck surface
      c.fillStyle = '#2F3B4C';
      traceRibbon(c, geom.leftTop, geom.rightTop);
      c.fill();
      const innerL = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.14));
      const innerR = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.86));
      c.fillStyle = '#3B485B';
      traceRibbon(c, innerL, innerR);
      c.fill();

      // 5. Outer bright concrete curbs + green strips + lane markings (1-way vs 2-way)
      const curbW = Math.max(1.5, realHalfW * 0.15);
      const greenW = Math.max(1.3, realHalfW * 0.12);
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
      if (bridge.name && realHalfW >= 8) {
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
      const rampLen = 50;

      for (let b = 0; b < bridges.length; b++) {
        const bridge = bridges[b];
        if (!bridge.onRoute) continue;
        const maxDistM = bridge.oneWay ? 9.5 : 13.5;
        const isOneWay = !!bridge.oneWay;
        const tiltBoost = 0.78 + 0.42 * Math.min(1, tiltDeg / 45);
        const liftPx = Math.max(16, Math.min(44, (isOneWay ? 22 : 28) * tiltBoost * (zoom >= 17 ? 1.1 : 0.92)));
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
          const px = ax + dx * t;
          const py = ay + dy * t;
          const dist = Math.hypot(px, py);
          if (dist <= maxDistM) {
            const distAlong = bridge.cum[i] + (bridge.cum[i + 1] - bridge.cum[i]) * t;
            const h = rampFactor(distAlong, bridge.totalLength, rampLen);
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
      if (zoom < 13.5) {
        setMapRiderVisible(true);
        report('viaduct hidden: zoom ' + zoom.toFixed(1) + ' < 13.5');
        return;
      }
      const tiltDeg = map.getTilt() || 0;
      const usedLabels = Object.create(null);

      let rendered = 0;
      let samplePt = null;
      for (let i = 0; i < bridges.length; i++) {
        const pt = drawBridge(ctx, bridges[i], projection, vw, vh, zoom, tiltDeg, usedLabels);
        if (pt) {
          rendered++;
          if (!samplePt) samplePt = pt;
        }
      }

      // Draw rider ON TOP of elevated flyover deck whenever route puts them on a flyover
      drawElevatedRider(ctx, projection, zoom, tiltDeg);

      if (rendered > 0 && samplePt) {
        report('viaduct draw: ' + rendered + '/' + bridges.length + ' visible @ (' + Math.round(samplePt.x) + ',' + Math.round(samplePt.y) + ') z=' + zoom.toFixed(1) + ' tilt=' + Math.round(tiltDeg));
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
      routeBridges = buildBridgeList(slices);
      bridges = nearbyBridges.length > 0 ? nearbyBridges : routeBridges;
      scheduleRender();
    };
    api.setBridges = function (decks) {
      nearbyBridges = buildBridgeList(decks || []);
      bridges = nearbyBridges.length > 0 ? nearbyBridges : routeBridges;
      report('viaduct data: ' + bridges.length + ' bridge(s) (' + nearbyBridges.length + ' nearby, ' + routeBridges.length + ' on-route) enabled=' + enabled);
      scheduleRender();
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
    report('viaduct overlay ready (fixed canvas)');
    return api;
  }

  root.installFlyoverViaduct = installFlyoverViaduct;
  if (typeof module !== 'undefined' && module.exports) {
    module.exports = {
      rampFactor,
      metresToPixels,
      computePierIndices,
      smoothLatLng,
      densifyLatLng,
      buildDeckGeometry,
      installFlyoverViaduct,
    };
  }
})(typeof window !== 'undefined' ? window : globalThis);
