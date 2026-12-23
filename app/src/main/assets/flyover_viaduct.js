// Raised 3D pillar-based flyover viaduct renderer using a fixed 2D <canvas> overlay.
// Intentionally avoids google.maps.WebGLOverlayView (broke 3D/test-ride rotation on device)
// AND avoids panes.overlayLayer (hidden/clipped behind Google Maps JS VECTOR WebGL tiles).
// Mounted on document.body with pointer-events:none so all gestures pass straight through.
(function (root) {
  function rampFactor(distFromStart, totalLength, rampLength) {
    if (totalLength <= 0) return 0;
    const r = Math.min(rampLength, totalLength * 0.35);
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
    if (!cumDist || cumDist.length < 3 || totalLength < 30) return indices;
    const minEnd = Math.min(rampMetres * 0.4, totalLength * 0.18);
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
    let enabled = false;
    let bridges = [];
    let nearbyBridges = [];
    let routeBridges = [];
    let rafId = null;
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
          if (!slice || slice.length < 2) return null;
          const path = densifyLatLng(slice, 16);
          const cum = computeCumDist(path);
          const totalLength = cum[cum.length - 1] || 0;
          return totalLength >= 18 ? { path, cum, totalLength, name } : null;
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

    function strokePath(c, pts, color, width, dash) {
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
    }

    function drawBridgeLabel(c, centerTop, name, vw, vh) {
      if (!name || centerTop.length < 3) return;
      const midIdx = Math.floor(centerTop.length / 2);
      const a = centerTop[Math.max(0, midIdx - 1)];
      const b = centerTop[Math.min(centerTop.length - 1, midIdx + 1)];
      const m = centerTop[midIdx];
      if (m.x < 20 || m.x > vw - 20 || m.y < 80 || m.y > vh - 80) return;
      const spanPx = Math.hypot(
        centerTop[centerTop.length - 1].x - centerTop[0].x,
        centerTop[centerTop.length - 1].y - centerTop[0].y
      );
      if (spanPx < 95) return;
      let angle = Math.atan2(b.y - a.y, b.x - a.x);
      if (angle > Math.PI / 2) angle -= Math.PI;
      if (angle < -Math.PI / 2) angle += Math.PI;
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

    function drawBridge(c, bridge, projection, vw, vh, zoom, tiltDeg) {
      const rawPts = [];
      let anyVisible = false;
      const margin = 160;
      const total = bridge.totalLength;
      const rampLen = 46;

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
      const minHalfW = zoom >= 15.5 ? 12 : 8.5;
      const realHalfW = Math.max(minHalfW, Math.min(30, metresToPixels(10.5, midLat, zoom)));
      const tiltBoost = 0.7 + 0.35 * Math.min(1, tiltDeg / 45);
      const liftPx = Math.max(10, Math.min(34, realHalfW * 1.45)) * tiltBoost;
      const shadowDx = realHalfW * 0.55;
      const shadowDy = Math.max(6, liftPx * 0.42);

      const geom = buildDeckGeometry(rawPts, realHalfW, liftPx, shadowDx, shadowDy);
      if (!geom) return null;

      // 1. Cast shadow on roads/service roads below the elevated flyover
      c.save();
      c.fillStyle = 'rgba(2, 6, 23, 0.52)';
      traceRibbon(c, geom.leftShadow, geom.rightShadow);
      c.fill();
      c.restore();

      // 2. Concrete support piers / pillars underneath the viaduct deck
      const pierIndices = computePierIndices(bridge.cum, total, 36, rampLen);
      const pierHalfW = Math.max(3.0, realHalfW * 0.24);
      for (let k = 0; k < pierIndices.length; k++) {
        const idx = pierIndices[k];
        const p = rawPts[idx];
        if (!p || p.h < 0.22) continue;
        const n = geom.normals[idx];
        const lift = liftPx * p.h;
        for (const side of [-0.52, 0.52]) {
          const bx = p.x + n.x * realHalfW * side;
          const by = p.y + n.y * realHalfW * side;
          const plx = bx + n.x * pierHalfW;
          const ply = by + n.y * pierHalfW;
          const prx = bx - n.x * pierHalfW;
          const pry = by - n.y * pierHalfW;

          // Ground shadow under pillar foot
          c.fillStyle = 'rgba(2, 6, 23, 0.48)';
          c.beginPath();
          c.ellipse(bx + shadowDx * 0.3 * p.h, by + shadowDy * 0.3 * p.h, pierHalfW * 1.5, pierHalfW * 0.9, 0, 0, Math.PI * 2);
          c.fill();

          // Lit concrete pillar shaft
          c.fillStyle = '#94A3B8';
          traceQuad(
            c,
            { x: plx, y: ply - lift * 0.92 },
            { x: prx, y: pry - lift * 0.92 },
            { x: prx, y: pry + 2 },
            { x: plx, y: ply + 2 }
          );
          c.fill();

          // Shaded right bevel face for real 3D pillar depth
          c.fillStyle = '#475569';
          traceQuad(
            c,
            { x: bx, y: by - lift * 0.92 },
            { x: prx, y: pry - lift * 0.92 },
            { x: prx, y: pry + 2 },
            { x: bx, y: by + 2 }
          );
          c.fill();

          // Concrete pier cap beam right under the soffit
          c.fillStyle = '#64748B';
          traceQuad(
            c,
            { x: plx - n.x * 1.5, y: ply - lift * 0.94 },
            { x: prx + n.x * 1.5, y: pry - lift * 0.94 },
            { x: prx + n.x * 1.5, y: pry - lift * 0.72 },
            { x: plx - n.x * 1.5, y: ply - lift * 0.72 }
          );
          c.fill();
        }
      }

      // 3. Solid concrete side parapet fascia walls connecting ground soffit to elevated deck
      for (let i = 0; i < rawPts.length - 1; i++) {
        if ((rawPts[i].h + rawPts[i + 1].h) * 0.5 <= 0.02) continue;
        c.fillStyle = '#475569';
        traceQuad(c, geom.leftTop[i], geom.leftTop[i + 1], geom.leftBot[i + 1], geom.leftBot[i]);
        c.fill();
        c.fillStyle = '#94A3B8';
        traceQuad(c, geom.rightTop[i], geom.rightTop[i + 1], geom.rightBot[i + 1], geom.rightBot[i]);
        c.fill();
        c.strokeStyle = 'rgba(15, 23, 42, 0.78)';
        c.lineWidth = 1.4;
        c.beginPath();
        c.moveTo(geom.leftBot[i].x, geom.leftBot[i].y);
        c.lineTo(geom.leftBot[i + 1].x, geom.leftBot[i + 1].y);
        c.moveTo(geom.rightBot[i].x, geom.rightBot[i].y);
        c.lineTo(geom.rightBot[i + 1].x, geom.rightBot[i + 1].y);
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

      // 5. Outer bright concrete curbs + green carriageway border/median strips + white dashed lanes
      const curbW = Math.max(2.0, realHalfW * 0.18);
      const greenW = Math.max(1.8, realHalfW * 0.15);
      const gLeft = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.10));
      const gRight = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.90));
      const mLeft = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.45));
      const mRight = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.55));
      const laneL = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.27));
      const laneR = geom.leftTop.map((p, i) => lerpPt(p, geom.rightTop[i], 0.73));

      strokePath(c, geom.leftTop, '#CBD5E1', curbW, null);
      strokePath(c, geom.rightTop, '#E2E8F0', curbW, null);
      strokePath(c, gLeft, '#4ADE80', greenW, null);
      strokePath(c, gRight, '#4ADE80', greenW, null);
      if (realHalfW >= 12) {
        strokePath(c, mLeft, '#4ADE80', Math.max(1.3, greenW * 0.85), null);
        strokePath(c, mRight, '#4ADE80', Math.max(1.3, greenW * 0.85), null);
      } else {
        strokePath(c, geom.centerTop, '#4ADE80', Math.max(1.5, greenW * 0.95), null);
      }

      const dashLen = Math.max(6, realHalfW * 0.55);
      const dashGap = Math.max(5, realHalfW * 0.5);
      const dashW = Math.max(1.2, realHalfW * 0.09);
      if (realHalfW >= 10) {
        strokePath(c, laneL, 'rgba(248, 250, 252, 0.94)', dashW, [dashLen, dashGap]);
        strokePath(c, laneR, 'rgba(248, 250, 252, 0.94)', dashW, [dashLen, dashGap]);
      } else {
        strokePath(c, geom.centerTop, 'rgba(248, 250, 252, 0.92)', dashW, [dashLen, dashGap]);
      }

      // 6. Road/flyover name label rendered along the deck
      if (bridge.name && realHalfW >= 11) {
        drawBridgeLabel(c, geom.centerTop, bridge.name, vw, vh);
      }

      return geom.centerTop[Math.floor(geom.centerTop.length / 2)];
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

      if (!enabled || !bridges.length) return;
      const projection = overlay.getProjection();
      if (!projection) {
        report('viaduct waiting: projection not ready');
        return;
      }
      const zoom = map.getZoom() || 17;
      if (zoom < 13.5) {
        report('viaduct hidden: zoom ' + zoom.toFixed(1) + ' < 13.5');
        return;
      }
      const tiltDeg = map.getTilt() || 0;

      let rendered = 0;
      let samplePt = null;
      for (let i = 0; i < bridges.length; i++) {
        const pt = drawBridge(ctx, bridges[i], projection, vw, vh, zoom, tiltDeg);
        if (pt) {
          rendered++;
          if (!samplePt) samplePt = pt;
        }
      }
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
          return { pts: (points || []).slice(start, end + 2), name: '' };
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
      report('viaduct enabled=' + enabled + ' bridges=' + bridges.length);
      scheduleRender();
    };
    api.isEnabled = function () { return enabled; };
    api.destroy = function () {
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
      densifyLatLng,
      buildDeckGeometry,
      installFlyoverViaduct,
    };
  }
})(typeof window !== 'undefined' ? window : globalThis);
