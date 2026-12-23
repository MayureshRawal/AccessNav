// Two-finger twist-to-rotate controller for Google Maps JS Vector Maps in Android WebView.
// Maps JS only offers mouse/keyboard heading gestures natively, so this listens to raw touch
// events in capture phase without preventing native pinch-zoom, pan, or tap handling.
(function (root) {
  function normHeading(deg) {
    if (!Number.isFinite(deg)) return 0;
    return ((deg % 360) + 360) % 360;
  }

  function shortestAngleDelta(fromDeg, toDeg) {
    return ((((toDeg - fromDeg + 540) % 360) + 360) % 360) - 180;
  }

  function touchAngleAndDist(a, b) {
    const dx = b.clientX - a.clientX;
    const dy = b.clientY - a.clientY;
    return {
      angle: (Math.atan2(dy, dx) * 180) / Math.PI,
      dist: Math.hypot(dx, dy),
    };
  }

  function findTouchById(touches, id) {
    for (let i = 0; i < touches.length; i++) {
      if (touches[i].identifier === id) return touches[i];
    }
    return null;
  }

  /**
   * Pure state machine for two-finger twist rotation (reused by unit tests).
   * Screen Y points downward, so a clockwise finger twist yields a positive angle delta
   * and decreases the Google Maps camera heading so the map visually turns with the fingers.
   */
  function createRotateTracker(options) {
    const thresholdDeg = (options && options.thresholdDeg != null) ? options.thresholdDeg : 6;
    const minDistancePx = (options && options.minDistancePx != null) ? options.minDistancePx : 28;
    let idA = null;
    let idB = null;
    let lastAngle = null;
    let totalTwist = 0;
    let engaged = false;
    let anchorHeading = 0;
    let anchorTwist = 0;
    let currentHeading = 0;

    function reset() {
      idA = null;
      idB = null;
      lastAngle = null;
      totalTwist = 0;
      engaged = false;
      anchorTwist = 0;
    }

    function update(touches, readCurrentHeading) {
      if (!touches || touches.length < 2) {
        const wasEngaged = engaged;
        reset();
        return { active: false, ended: wasEngaged, started: false, heading: null };
      }

      let a = idA !== null ? findTouchById(touches, idA) : null;
      let b = idB !== null ? findTouchById(touches, idB) : null;
      if (!a || !b) {
        a = touches[0];
        b = touches[1];
        idA = a.identifier;
        idB = b.identifier;
        const m = touchAngleAndDist(a, b);
        lastAngle = m.dist >= minDistancePx ? m.angle : null;
        totalTwist = 0;
        if (engaged) {
          anchorHeading = currentHeading;
          anchorTwist = 0;
        }
        return { active: engaged, ended: false, started: false, heading: null };
      }

      const m = touchAngleAndDist(a, b);
      if (m.dist < minDistancePx) {
        lastAngle = null;
        return { active: engaged, ended: false, started: false, heading: null };
      }
      if (lastAngle === null) {
        lastAngle = m.angle;
        return { active: engaged, ended: false, started: false, heading: null };
      }

      const step = shortestAngleDelta(lastAngle, m.angle);
      lastAngle = m.angle;
      totalTwist += step;

      if (!engaged) {
        if (Math.abs(totalTwist) < thresholdDeg) {
          return { active: false, ended: false, started: false, heading: null };
        }
        engaged = true;
        anchorHeading = normHeading(readCurrentHeading ? readCurrentHeading() : 0);
        anchorTwist = totalTwist;
        currentHeading = anchorHeading;
        return { active: true, ended: false, started: true, heading: anchorHeading };
      }

      const nextHeading = normHeading(anchorHeading - (totalTwist - anchorTwist));
      currentHeading = nextHeading;
      return { active: true, ended: false, started: false, heading: nextHeading };
    }

    return {
      update,
      reset,
      isEngaged: function () { return engaged; },
    };
  }

  function installTwoFingerRotate(touchEl, map, hooks) {
    if (!touchEl || !map) return null;
    const rotateEl = (hooks && hooks.rotateEl) || touchEl;
    const tracker = createRotateTracker(hooks);
    const onRotateStart = hooks && hooks.onRotateStart;
    const onHeading = hooks && hooks.onHeading;
    const onTwoFinger = hooks && hooks.onTwoFinger;
    let rafId = null;
    let pendingHeading = null;
    let cssHeading = 0;
    let cssActive = false;

    function isRasterMap() {
      try {
        return !!(
          map.getRenderingType &&
          root.google &&
          root.google.maps &&
          root.google.maps.RenderingType &&
          map.getRenderingType() === root.google.maps.RenderingType.RASTER
        );
      } catch (_) {
        return false;
      }
    }

    function applyCssRotation(heading) {
      const norm = normHeading(heading);
      cssHeading = norm;
      if (Math.abs(shortestAngleDelta(0, norm)) < 0.25) {
        cssHeading = 0;
        if (cssActive) {
          cssActive = false;
          rotateEl.style.width = '100%';
          rotateEl.style.height = '100%';
          rotateEl.style.left = '0';
          rotateEl.style.top = '0';
          rotateEl.style.position = '';
          rotateEl.style.transform = '';
          rotateEl.style.transformOrigin = '';
          rotateEl.style.willChange = '';
        }
        return 0;
      }
      const vw = touchEl.clientWidth || root.innerWidth || 0;
      const vh = touchEl.clientHeight || root.innerHeight || 0;
      const side = Math.ceil(Math.hypot(vw, vh));
      if (side > 0) {
        rotateEl.style.position = 'absolute';
        rotateEl.style.width = side + 'px';
        rotateEl.style.height = side + 'px';
        rotateEl.style.left = '50%';
        rotateEl.style.top = '50%';
      }
      rotateEl.style.transformOrigin = '50% 50%';
      rotateEl.style.willChange = 'transform';
      rotateEl.style.transform = 'translate(-50%, -50%) rotate(' + (-norm) + 'deg)';
      cssActive = true;
      return norm;
    }

    function clearCssRotation() {
      if (cssActive || cssHeading !== 0) {
        applyCssRotation(0);
      }
    }

    function readNativeHeading() {
      try {
        return map.getHeading() || 0;
      } catch (_) {
        return 0;
      }
    }

    function readHeading() {
      if (cssActive || isRasterMap()) return cssHeading;
      return normHeading(readNativeHeading());
    }

    function applyHeading(heading, allowCss) {
      if (heading === null || heading === undefined) return;
      const norm = normHeading(heading);
      if (!isRasterMap()) {
        clearCssRotation();
        try {
          map.moveCamera({ heading: norm });
        } catch (_) {}
        const actual = normHeading(readNativeHeading());
        if (onHeading) onHeading(actual);
        return;
      }
      // On RASTER maps Google Maps JS ignores moveCamera({ heading }), so rotate the
      // oversized map layer around the viewport center with a GPU CSS transform.
      if (allowCss !== false) {
        const applied = applyCssRotation(norm);
        if (onHeading) onHeading(applied);
      } else if (onHeading) {
        onHeading(cssHeading);
      }
    }

    function scheduleHeading(heading) {
      pendingHeading = heading;
      if (rafId !== null) return;
      rafId = requestAnimationFrame(function () {
        rafId = null;
        const h = pendingHeading;
        pendingHeading = null;
        if (h !== null) applyHeading(h, true);
      });
    }

    function flushHeading() {
      if (rafId !== null) {
        cancelAnimationFrame(rafId);
        rafId = null;
      }
      if (pendingHeading !== null) {
        const h = pendingHeading;
        pendingHeading = null;
        applyHeading(h, true);
      }
    }

    function handleTouch(ev) {
      const touches = ev.touches || [];
      if (touches.length >= 2 && onTwoFinger) onTwoFinger();
      const res = tracker.update(touches, readHeading);
      if (res.started && onRotateStart) onRotateStart(res.heading);
      if (res.active && res.heading !== null) scheduleHeading(res.heading);
      if (res.ended) flushHeading();
    }

    function handleCancel() {
      tracker.reset();
      flushHeading();
    }

    function handleResize() {
      if (cssActive) applyCssRotation(cssHeading);
    }

    const opts = { capture: true, passive: true };
    touchEl.addEventListener('touchstart', handleTouch, opts);
    touchEl.addEventListener('touchmove', handleTouch, opts);
    touchEl.addEventListener('touchend', handleTouch, opts);
    touchEl.addEventListener('touchcancel', handleCancel, opts);
    if (root.addEventListener) root.addEventListener('resize', handleResize);

    return {
      uninstall: function () {
        handleCancel();
        clearCssRotation();
        touchEl.removeEventListener('touchstart', handleTouch, opts);
        touchEl.removeEventListener('touchmove', handleTouch, opts);
        touchEl.removeEventListener('touchend', handleTouch, opts);
        touchEl.removeEventListener('touchcancel', handleCancel, opts);
        if (root.removeEventListener) root.removeEventListener('resize', handleResize);
      },
      setHeading: function (deg) {
        if (isRasterMap()) {
          return applyCssRotation(deg);
        }
        clearCssRotation();
        return normHeading(deg);
      },
      getHeading: readHeading,
      isCssActive: function () { return cssActive; },
      isEngaged: tracker.isEngaged,
    };
  }

  root.installTwoFingerRotate = installTwoFingerRotate;
  root.createRotateTracker = createRotateTracker;
  if (typeof module !== 'undefined' && module.exports) {
    module.exports = {
      normHeading,
      shortestAngleDelta,
      createRotateTracker,
      installTwoFingerRotate,
    };
  }
})(typeof window !== 'undefined' ? window : globalThis);
