// Raised 3D-style flyover viaduct renderer using a 2D <canvas> OverlayView.
// Intentionally avoids google.maps.WebGLOverlayView, which broke 3D and test-ride
// map rotation on Android WebView (bisected between v1.0.85 and v1.0.87).
// Mounted inside overlayLayer so the viaduct sits above base roads/service roads
// while the rider icon, pins, and turn cues stay cleanly on top.
(function (root) {
  function rampFactor(distFromStart, totalLength, rampLength) {
    if (totalLength <= 0) return 0;
    const r = Math.min(rampLength, totalLength * 0.35);
    if (r <= 0) return 1;
    const d = Math.max(0, Math.min(distFromStart, totalLength - distFromStart));
    const t = Math.min(1, d / r);
    // Smoothstep for natural approach/exit ramps
    return t * t * (3 - 2 * t);
  }

  function metresToPixels(metres, latDeg, zoom) {
    const rad = (latDeg * Math.PI) / 180;
    const mpp = (156543.03392 * Math.cos(rad)) / Math.pow(2, zoom);
    return mpp > 0 ? metres / mpp : 0;
  }

  function computePierIndices(cumDist, totalLength, spacingMetres, rampMetres) {
    const indices = [];
    if (!cumDist || cumDist.length < 3 || totalLength < 30) return indices;
    const minEnd = Math.min(rampMetres * 0.45, totalLength * 0.2);
    let next = Math.max(minEnd, spacingMetres * 0.5);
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

  function densifyLatLng(path, stepMetres) {
    if (!path || path.length < 2) return [];
    const out = [{ lat: path[0].lat, lng: path[0].lng }];
    const step = stepMetres || 16;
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

  function buildDeckGeometry(screenPts, halfWidthPx, liftPx, shadowDx, shadowDy) {
    const n = screenPts.length;
    if (n < 2) return null;
    const leftTop = new Array(n);
    const rightTop = new Array(n);
    const leftBot = new Array(n);
    const rightBot = new Array(n);
    const centerTop = new Array(n);
    const centerBot = new Array(n);
    const leftShadow = new Array(n);
    const rightShadow = new Array(n);
    const normals = new Array(n);

    for (let i = 0; i < n; i++) {
      const p = screenPts[i];
      const prev = screenPts[Math.max(0, i - 1)];
      const next = screenPts[Math.min(n - 1, i + 1)];
      const tx = next.x - prev.x;
      const ty = next.y - prev.y;
      const len = Math.hypot(tx, ty) || 1;
      const nx = -ty / len;
      const ny = tx / len;
      normals[i] = { x: nx, y: ny };

      const h = p.h;
      const lift = liftPx * h;
      const lx = p.x + nx * halfWidthPx;
      const ly = p.y + ny * halfWidthPx;
      const rx = p.x - nx * halfWidthPx;
      const ry = p.y - ny * halfWidthPx;

      leftBot[i] = { x: lx, y: ly };
      rightBot[i] = { x: rx, y: ry };
      centerBot[i] = { x: p.x, y: p.y };

      leftTop[i] = { x: lx, y: ly - lift };
      rightTop[i] = { x: rx, y: ry - lift };
      centerTop[i] = { x: p.x, y: p.y - lift };

      leftShadow[i] = { x: lx + shadowDx * h, y: ly + shadowDy * h };
      rightShadow[i] = { x: rx + shadowDx * h, y: ry + shadowDy * h };
    }

    return { leftTop, rightTop, leftBot, rightBot, centerTop, centerBot, leftShadow, rightShadow, normals };
  }

  function installFlyoverViaduct(map) {
    if (!map || !root.google || !root.google.maps || !root.google.maps.OverlayView) return null;

    let canvas = null;
    let ctx = null;
    let bridges = [];
    let rafId = null;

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

    function drawBridge(c, bridge, projection, offsetX, offsetY, vw, vh, zoom, tiltDeg) {
      const rawPts = [];
      let anyVisible = false;
      const margin = 120;
      const total = bridge.totalLength;
      const rampLen = 48;

      for (let i = 0; i < bridge.path.length; i++) {
        const pt = bridge.path[i];
        const cp = projection.fromLatLngToContainerPixel(new google.maps.LatLng(pt.lat, pt.lng));
        if (!cp) return;
        const x = cp.x - offsetX;
        const y = cp.y - offsetY;
        if (x >= -margin && x <= vw + margin && y >= -margin && y <= vh + margin) {
          anyVisible = true;
        }
        rawPts.push({ x, y, h: rampFactor(bridge.cum[i], total, rampLen) });
      }
      if (!anyVisible || rawPts.length < 2) return;

      const midLat = bridge.path[Math.floor(bridge.path.length / 2)].lat;
      const realHalfW = Math.max(7, Math.min(26, metresToPixels(8.5, midLat, zoom)));
      // Stronger visual lift when tilted (3D mode), subtle crisp elevation when overhead
      const tiltBoost = 0.55 + 0.45 * Math.min(1, tiltDeg / 45);
      const liftPx = Math.max(6, Math.min(26, realHalfW * 1.15)) * tiltBoost;
      const shadowDx = realHalfW * 0.42;
      const shadowDy = Math.max(4, liftPx * 0.32);

      const geom = buildDeckGeometry(rawPts, realHalfW, liftPx, shadowDx, shadowDy);
      if (!geom) return;

      // 1. Soft cast shadow on ground / service roads beneath the viaduct
      c.save();
      c.fillStyle = 'rgba(2, 6, 23, 0.46)';
      traceRibbon(c, geom.leftShadow, geom.rightShadow);
      c.fill();
      c.restore();

      // 2. Concrete support piers underneath the deck
      const pierIndices = computePierIndices(bridge.cum, total, 38, rampLen);
      const pierHalfW = Math.max(2.6, realHalfW * 0.22);
      const pierDepth = Math.max(3, liftPx * 0.42);
      for (let k = 0; k < pierIndices.length; k++) {
        const idx = pierIndices[k];
        const p = rawPts[idx];
        if (p.h < 0.25) continue;
        const n = geom.normals[idx];
        const lift = liftPx * p.h;
        for (const side of [-0.52, 0.52]) {
          const bx = p.x + n.x * realHalfW * side;
          const by = p.y + n.y * realHalfW * side;
          // Pier body (vertical column below deck soffit)
          const tx = bx;
          const ty = by - lift * 0.92;
          const plx = bx + n.x * pierHalfW;
          const ply = by + n.y * pierHalfW;
          const prx = bx - n.x * pierHalfW;
          const pry = by - n.y * pierHalfW;

          // Ground shadow foot
          c.fillStyle = 'rgba(2, 6, 23, 0.38)';
          c.beginPath();
          c.ellipse(bx + shadowDx * 0.35 * p.h, by + shadowDy * 0.35 * p.h, pierHalfW * 1.4, pierHalfW * 0.85, 0, 0, Math.PI * 2);
          c.fill();

          // Lit concrete column face
          c.fillStyle = '#64748B';
          traceQuad(
            c,
            { x: plx, y: ply - lift * 0.92 },
            { x: prx, y: pry - lift * 0.92 },
            { x: prx, y: pry + pierDepth * 0.12 },
            { x: plx, y: ply + pierDepth * 0.12 }
          );
          c.fill();

          // Darker bevel edge for depth
          c.fillStyle = '#334155';
          traceQuad(
            c,
            { x: tx, y: ty },
            { x: prx, y: pry - lift * 0.92 },
            { x: prx, y: pry + pierDepth * 0.12 },
            { x: tx, y: by + pierDepth * 0.12 }
          );
          c.fill();
        }
      }

      // 3. Extruded concrete side fascia / parapet walls connecting bottom to deck edge
      for (let i = 0; i < rawPts.length - 1; i++) {
        const hAvg = (rawPts[i].h + rawPts[i + 1].h) * 0.5;
        if (hAvg <= 0.02) continue;
        // Left concrete wall (shaded)
        c.fillStyle = '#475569';
        traceQuad(c, geom.leftTop[i], geom.leftTop[i + 1], geom.leftBot[i + 1], geom.leftBot[i]);
        c.fill();
        // Right concrete wall (lit)
        c.fillStyle = '#6B7280';
        traceQuad(c, geom.rightTop[i], geom.rightTop[i + 1], geom.rightBot[i + 1], geom.rightBot[i]);
        c.fill();
        // Subtle dark soffit bottom line for crisp separation from roads underneath
        c.strokeStyle = 'rgba(15, 23, 42, 0.72)';
        c.lineWidth = 1.2;
        c.beginPath();
        c.moveTo(geom.leftBot[i].x, geom.leftBot[i].y);
        c.lineTo(geom.leftBot[i + 1].x, geom.leftBot[i + 1].y);
        c.moveTo(geom.rightBot[i].x, geom.rightBot[i].y);
        c.lineTo(geom.rightBot[i + 1].x, geom.rightBot[i + 1].y);
        c.stroke();
      }

      // 4. Elevated dark asphalt deck surface (sits cleanly over cross-roads & service roads)
      c.fillStyle = '#2F3B4C';
      traceRibbon(c, geom.leftTop, geom.rightTop);
      c.fill();

      // Subtle inner carriageway shading for dual-deck realism
      const innerL = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.14));
      const innerR = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.86));
      c.fillStyle = '#3B485B';
      traceRibbon(c, innerL, innerR);
      c.fill();

      // 5. Crisp concrete outer parapet curbs + bright green raised edge strips (matches mockup)
      const strokePath = (pts, color, width, dash) => {
        c.save();
        c.strokeStyle = color;
        c.lineWidth = width;
        c.lineCap = 'round';
        c.lineJoin = 'round';
        if (dash) c.setLineDash(dash);
        c.beginPath();
        c.moveTo(pts[0].x, pts[0].y);
        for (let i = 1; i < pts.length; i++) c.lineTo(pts[i].x, pts[i].y);
        c.stroke();
        c.restore();
      };

      const curbW = Math.max(1.8, realHalfW * 0.18);
      const greenW = Math.max(1.6, realHalfW * 0.14);
      const gLeft = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.1));
      const gRight = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.9));
      const mLeft = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.45));
      const mRight = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.55));
      const laneL = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.27));
      const laneR = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.73));

      // Outer concrete parapet walls
      strokePath(geom.leftTop, '#CBD5E1', curbW, null);
      strokePath(geom.rightTop, '#E2E8F0', curbW, null);

      // Green carriageway edge & median strips
      strokePath(gLeft, '#4ADE80', greenW, null);
      strokePath(gRight, '#4ADE80', greenW, null);
      if (realHalfW >= 12) {
        strokePath(mLeft, '#4ADE80', Math.max(1.2, greenW * 0.85), null);
        strokePath(mRight, '#4ADE80', Math.max(1.2, greenW * 0.85), null);
      } else {
        strokePath(geom.centerTop, '#4ADE80', Math.max(1.4, greenW * 0.95), null);
      }

      // White dashed lane dividers
      const dashLen = Math.max(5, realHalfW * 0.55);
      const dashGap = Math.max(5, realHalfW * 0.5);
      const dashW = Math.max(1.1, realHalfW * 0.085);
      if (realHalfW >= 10) {
        strokePath(laneL, 'rgba(248, 250, 252, 0.92)', dashW, [dashLen, dashGap]);
        strokePath(laneR, 'rgba(248, 250, 252, 0.92)', dashW, [dashLen, dashGap]);
      } else {
        strokePath(geom.centerTop, 'rgba(248, 250, 252, 0.9)', dashW, [dashLen, dashGap]);
      }
    }

    function render() {
      rafId = null;
      if (!canvas || !ctx) return;
      const projection = overlay.getProjection();
      const div = map.getDiv();
      if (!projection || !div) return;
      const vw = div.clientWidth || 0;
      const vh = div.clientHeight || 0;
      if (vw <= 0 || vh <= 0) return;

      const dpr = Math.min(2, root.devicePixelRatio || 1);
      const targetW = Math.round(vw * dpr);
      const targetH = Math.round(vh * dpr);
      if (canvas.width !== targetW || canvas.height !== targetH) {
        canvas.width = targetW;
        canvas.height = targetH;
        canvas.style.width = vw + 'px';
        canvas.style.height = vh + 'px';
      }

      // Keep the overlayLayer canvas pinned to the visible viewport rectangle
      const topLeft = projection.fromContainerPixelToDivPixel(new google.maps.Point(0, 0));
      if (topLeft) {
        canvas.style.left = topLeft.x + 'px';
        canvas.style.top = topLeft.y + 'px';
      }

      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
      ctx.clearRect(0, 0, vw, vh);
      if (!bridges.length) return;

      const zoom = map.getZoom() || 17;
      if (zoom < 13.5) return;
      const tiltDeg = map.getTilt() || 0;

      for (let i = 0; i < bridges.length; i++) {
        drawBridge(ctx, bridges[i], projection, 0, 0, vw, vh, zoom, tiltDeg);
      }
    }

    function scheduleRender() {
      if (rafId !== null) return;
      rafId = requestAnimationFrame(render);
    }

    const overlay = new google.maps.OverlayView();
    overlay.onAdd = function () {
      canvas = document.createElement('canvas');
      canvas.style.cssText = 'position:absolute;left:0;top:0;pointer-events:none;';
      ctx = canvas.getContext('2d');
      const panes = this.getPanes();
      if (panes && panes.overlayLayer) {
        panes.overlayLayer.appendChild(canvas);
      }
    };
    overlay.draw = scheduleRender;
    overlay.onRemove = function () {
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
      map.addListener('bounds_changed', scheduleRender),
    ];

    let lastReport = '';
    function report(message) {
      if (message === lastReport) return;
      lastReport = message;
      try {
        if (typeof AccessBridge !== 'undefined' && AccessBridge.onDeckStatus) {
          AccessBridge.onDeckStatus(message);
        }
      } catch (_) {}
    }

    let nearbyBridges = [];
    let routeBridges = [];

    function buildBridgeList(rawPaths) {
      return (rawPaths || [])
        .map(function (slice) {
          if (!slice || slice.length < 2) return null;
          const path = densifyLatLng(slice, 16);
          const cum = computeCumDist(path);
          const totalLength = cum[cum.length - 1] || 0;
          return totalLength >= 18 ? { path, cum, totalLength } : null;
        })
        .filter(Boolean);
    }

    const api = function (points, spans) {
      const slices = (spans || [])
        .filter(function (s) { return s && s.k === 'bridge'; })
        .map(function (s) {
          const start = Math.max(0, Number(s.s) || 0);
          const end = Math.min((points || []).length - 2, Number(s.e) || 0);
          if (end < start) return null;
          return (points || []).slice(start, end + 2);
        })
        .filter(Boolean);
      routeBridges = buildBridgeList(slices);
      bridges = nearbyBridges.length > 0 ? nearbyBridges : routeBridges;
      report('viaduct: ' + bridges.length + ' bridge(s) (' + nearbyBridges.length + ' nearby, ' + routeBridges.length + ' on-route)');
      scheduleRender();
    };
    api.setBridges = function (decks) {
      const slices = (decks || [])
        .map(function (d) { return d && Array.isArray(d.pts) ? d.pts : null; })
        .filter(function (pts) { return pts && pts.length >= 2; });
      nearbyBridges = buildBridgeList(slices);
      bridges = nearbyBridges.length > 0 ? nearbyBridges : routeBridges;
      report('viaduct: ' + bridges.length + ' bridge(s) (' + nearbyBridges.length + ' nearby, ' + routeBridges.length + ' on-route)');
      scheduleRender();
    };
    api.destroy = function () {
      extraListeners.forEach(function (l) { if (l && l.remove) l.remove(); });
      overlay.setMap(null);
    };
    report('viaduct overlay ready');
    return api;
  }

  root.installFlyoverViaduct = installFlyoverViaduct;
  if (typeof module !== 'undefined' && module.exports) {
    module.exports = {
      rampFactor,
      metresToPixels,
      computePierIndices,
      densifyLatLng,
      buildDeckGeometry,
      installFlyoverViaduct,
    };
  }
})(typeof window !== 'undefined' ? window : globalThis);
