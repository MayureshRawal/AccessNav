'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const zlib = require('node:zlib');
const { buildDeckTopology, packWays, deckLayerAt, computeDeckLiftPx, buildDeckGeometry, installFlyoverViaduct } =
  require('../app/src/main/assets/flyover_viaduct.js');

const way = (id, nd, pts, layer = 1) => ({ id, nd, pts, layer });
const point = (lat, lng) => ({ lat, lng });
const a = point(0, 0);
const b = point(0, 0.0001);
const c = point(0.0001, 0.0002);
const d = point(-0.0001, 0.0001);
const trunk = way(100, [1, 2, 3], [a, b, c]);
const side = way(101, [2, 4], [point(0, 0.00011), d], 2);
const crossing = way(102, [5, 6], [b, point(0.0001, 0)]);
const legacy = { v: 3, decks: [{ p: [0, 0, 0, 1] }] };
assert.deepEqual(packWays(legacy), []);
assert.deepEqual(buildDeckTopology([way(103, [1, 2, 3], [a, null, c])]), []);

const [before, after, ramp, unrelated] = buildDeckTopology(
  [trunk, crossing], [side, way(100, [1, 2], [a, d])],
).sort((x, y) => x.wayId - y.wayId);
assert.deepEqual(before.pts, [a, b]);
assert.deepEqual(after.pts, [b, c]);
assert.deepEqual(ramp.pts, [b, d]);
assert.equal(unrelated.startJoint, undefined, 'coincident coordinates alone do not join roads');
for (const [part, at, key] of [[before, 10, 'endJoint'], [after, 0, 'startJoint'], [ramp, 0, 'startJoint']]) {
  assert.equal(part[key].node, 2);
  assert.equal(deckLayerAt({ ...part, totalLength: 10 }, at, 40, 40), 1);
}
assert.equal(computeDeckLiftPx(true, 0, 19, 55, 19), 0);
for (const zoom of [14.2, 16.5, 20]) {
  for (const tilt of [0, 48, 65]) {
    const lifts = [false, true].map(oneWay => computeDeckLiftPx(oneWay, 1, zoom, tilt, b.lat));
    assert.equal(lifts[0], lifts[1]);
    const first = buildDeckGeometry([{ x: 0, y: 10, h: 0 }, { x: 10, y: 20, h: 1, lift: lifts[0] }], 4, 1, 1, 0, 0);
    const next = buildDeckGeometry([{ x: 10, y: 20, h: 1, lift: lifts[1] }, { x: 15, y: 0, h: 0 }], 5, 1, 1, 0, 0);
    assert.deepEqual(first.centerTop[1], next.centerTop[0]);
  }
}

const file = path.join(__dirname, '../data/flyovers/mumbai_thane_150km_v4.json.gz');
const pack = JSON.parse(zlib.gunzipSync(fs.readFileSync(file)));
const ways = packWays(pack);
assert.equal(ways.length, pack.count);
const parts = buildDeckTopology(ways);
assert.equal(new Set(parts.map(part => part.wayId)).size, pack.count);

for (const name of [/wag(?:h)?bil/i, /patlipada/i, /king.s circle flyover/i]) {
  const examples = ways.filter(deck => name.test(deck.name));
  assert.ok(examples.length >= 2, 'pack includes both mapped carriageways for ' + name);
  assert.equal(new Set(examples.map(deck => deck.layer)).size, 1);
  for (const example of examples) {
    const reconstructed = parts.filter(part => part.wayId === example.id)
      .flatMap((part, i) => part.pts.slice(i === 0 ? 0 : 1));
    assert.deepEqual(reconstructed, example.pts, 'regression example keeps its exact mapped geometry');
  }
}
// Run the actual overlay render loop with deterministic camera projections.
const listeners = {};
const frames = [];
let painted = 0;
let zoom = 19;
let tilt = 48;
let heading = 0;
const ctx = new Proxy({}, {
  get(target, prop) {
    if (prop === 'fill') return () => painted++;
    if (prop === 'createLinearGradient') return () => ({ addColorStop() {} });
    return target[prop] ?? (() => {});
  },
});
global.document = {
  getElementById: () => null,
  body: { appendChild() {} },
  createElement: () => ({ style: {}, getContext: () => ctx }),
};
global.innerWidth = 400;
global.innerHeight = 400;
global.requestAnimationFrame = callback => frames.push(callback);
global.cancelAnimationFrame = () => {};
global.google = { maps: {
  LatLng: class { constructor(lat, lng) { Object.assign(this, { lat, lng }); } },
  OverlayView: class {
    setMap(map) { if (map) this.onAdd(); else this.onRemove(); }
    getProjection() {
      return {
        fromLatLngToContainerPixel({ lat, lng }) {
          const scale = 100_000 * 2 ** (zoom - 19);
          return {
            x: 200 + scale * (lng * Math.cos(heading) - lat * Math.sin(heading)),
            y: 200 + scale * (lng * Math.sin(heading) + lat * Math.cos(heading)),
          };
        },
      };
    }
  },
} };
const overlay = installFlyoverViaduct({
  addListener(event, cb) { listeners[event] = cb; return { remove() {} }; },
  getBounds: () => null,
  getZoom: () => zoom,
  getTilt: () => tilt,
});
painted = 0;
overlay.setEnabled(true);
overlay.setPack(legacy);
frames.shift()();
assert.equal(painted, 0, 'legacy packs cannot render decks');
overlay.setBridges([trunk, side]);
frames.shift()();
assert.ok(painted > 0, 'verified live ways render without waiting for a regional pack');
for ([zoom, tilt, heading] of [[13, 48, 0.2], [17.5, 60, 1], [20, 20, 2]]) {
  painted = 0;
  listeners.zoom_changed();
  frames.shift()();
  assert.equal(overlay.isEnabled(), true);
  assert.equal(painted > 0, zoom >= 14.2);
}
overlay.destroy();

console.log('Flyover topology, camera, and regional pack checks passed.');
