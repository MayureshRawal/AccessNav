'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const zlib = require('node:zlib');
const { buildDeckTopology, packWays, deckLayerAt, computeDeckLiftPx, buildDeckGeometry,
  installFlyoverViaduct, decodeGroundRoads, deckGroundEdges, groundCrossingFraction, roadMarkOffsets } =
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
assert.deepEqual(roadMarkOffsets(0, 39, 11, 2), [2, 13, 24, 35]);
assert.deepEqual(roadMarkOffsets(17, 22, 11, 2).map(d => d + 17), [24, 35],
  'splitting a bridge way preserves the along-road phase of its markings');
assert.deepEqual(packWays(legacy), []);
assert.deepEqual(buildDeckTopology([way(103, [1, 2, 3], [a, null, c])]), []);

const [before, after, ramp, unrelated] = buildDeckTopology(
  [trunk, crossing], [side, way(100, [1, 2], [a, d])],
).sort((x, y) => x.wayId - y.wayId);
assert.deepEqual(before.pts, [a, b]);
assert.deepEqual(after.pts, [b, c]);
assert.deepEqual(ramp.pts, [b, d]);
assert.equal(ramp.startJoint.fork, true, 'shared three-way joins get a clear lane merge');
const footprint = deckGroundEdges([a, b], 4);
assert.ok(Math.abs(Math.abs(footprint[0][0].lat - footprint[0][1].lat) * 111320 - 8) < 0.001);
assert.equal(groundCrossingFraction(a, b, point(-0.0001, 0.00005), point(0.0001, 0.00005)), 0.5);
assert.equal(groundCrossingFraction(a, b, point(-0.00001, -0.0001), point(0.00001, 0.0002)), null, 'near-parallel roads are not treated as crossings');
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

const file = path.join(__dirname, '../data/flyovers/mumbai_thane_150km_v5.json.gz');
const pack = JSON.parse(zlib.gunzipSync(fs.readFileSync(file)));
const ways = packWays(pack);
const roads = decodeGroundRoads(pack.roads);
assert.ok(roads.size > 100, 'the offline pack contains real ground road paths');
for (const deck of pack.decks) {
  for (const crossing of deck.x || []) assert.ok(roads.has(crossing[3]), 'every crossing references a mapped road');
}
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
const paints = [];
const colorStops = [];
const elements = [];
function node(tag) {
  return {
    tag, style: {}, dataset: {}, children: [], getContext: () => ctx,
    appendChild(child) { this.children.push(child); },
    replaceChildren() { this.children = []; },
    setAttribute() {},
    addEventListener(event, callback) { this[event] = callback; },
    remove() { this.removed = true; },
  };
}
let zoom = 19;
let tilt = 48;
let heading = 0;
const canvasStack = [];
const ctx = new Proxy({ globalAlpha: 1, globalCompositeOperation: 'source-over' }, {
  get(target, prop) {
    if (prop === 'save') return () => canvasStack.push({ globalAlpha: target.globalAlpha, globalCompositeOperation: target.globalCompositeOperation });
    if (prop === 'restore') return () => Object.assign(target, canvasStack.pop());
    if (prop === 'fill') return () => { painted++; paints.push(['fill', target.fillStyle, target.globalAlpha, target.globalCompositeOperation]); };
    if (prop === 'fillRect') return (x, y, w, h) => paints.push(['rect', x, y, w, h, target.fillStyle]);
    if (prop === 'stroke') return () => paints.push(['stroke', target.strokeStyle]);
    if (prop === 'translate') return (x, y) => paints.push(['translate', x, y]);
    if (prop === 'rotate') return angle => paints.push(['rotate', angle]);
    if (prop === 'drawImage') return (image, x, y) => paints.push(['image', image.src, x, y, target.globalCompositeOperation]);
    if (prop === 'createLinearGradient') return () => ({ addColorStop: (offset, color) => colorStops.push([offset, color]) });
    return target[prop] ?? (() => {});
  },
});
global.document = {
  getElementById: () => null,
  body: { appendChild: el => elements.push(el) },
  createElement: node,
  createElementNS: (_, tag) => node(tag),
};
global.innerWidth = 400;
global.innerHeight = 400;
let frameId = 0;
global.requestAnimationFrame = callback => {
  callback.frameId = ++frameId;
  frames.push(callback);
  return frameId;
};
global.cancelAnimationFrame = id => {
  const index = frames.findIndex(frame => frame.frameId === id);
  if (index >= 0) frames.splice(index, 1);
};
global.Image = class { complete = true; naturalWidth = 58; };
let pinClick, mapOverlay;
global.google = { maps: {
  event: { trigger: (marker, type) => { pinClick = [marker, type]; } },
  LatLng: class { constructor(lat, lng) { Object.assign(this, { lat, lng }); } },
  OverlayView: class {
    constructor() { mapOverlay = this; }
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
const map = {
  addListener(event, cb) { listeners[event] = cb; return { remove() {} }; },
  getBounds: () => null,
  getZoom: () => zoom,
  getTilt: () => tilt,
};
const overlay = installFlyoverViaduct(map);
painted = 0;
const zoomEvents = [];
overlay.setZoomListener(available => zoomEvents.push(available));
overlay.setEnabled(true);
overlay.setPack(legacy);
frames.shift()();
assert.equal(painted, 0, 'legacy packs cannot render decks');
overlay.setBridges([trunk, side]);
frames.shift()();
assert.ok(painted > 0, 'verified live ways render without waiting for a regional pack');
for (const [z, pitch, rotation, active] of [[13, 48, 0.2, false], [14.25, 48, 0, false], [17.5, 60, 1, true], [20, 20, 2, true]]) {
  [zoom, tilt, heading] = [z, pitch, rotation];
  painted = 0;
  listeners.zoom_changed();
  frames.shift()();
  assert.equal(overlay.isEnabled(), true);
  assert.equal(overlay.isActive(), active);
  assert.equal(painted > 0, active);
}
assert.deepEqual(zoomEvents, [true, false, true], 'zoom listeners fire once per transition');
painted = 0;
paints.length = 0;
listeners.heading_changed();
mapOverlay.draw();
assert.ok(painted > 0 && frames.length === 0, 'map rotation paints immediately from the overlay camera frame');
assert.ok(!paints.some(([type, color]) => type === 'stroke' && color === '#4ADE80'),
  'baked-in green edge markings do not imitate traffic');
assert.ok(colorStops.some(([offset, color]) => offset === 0 && color === 'transparent'),
  'on-ramp starts transparent at the mapped road');
assert.ok(colorStops.some(([offset, color]) => offset === 1 && color === 'transparent'),
  'off-ramp ends transparent at the mapped road');

let nativeRoute = true;
let nativeRider = true;
let nativePin = true;
overlay.setRouteVisibility(active => { nativeRoute = !active; });
overlay.setRouteProvider(() => ({
  route: [a, b, c], spans: [{ s: 0, e: 1, c: 2 }], levels: [],
  navMode: true, progressSegIdx: 0, activeColor: '#4F7CFF', casingColor: '#0D1B3E', baseTraffic: true,
}));
overlay.setRiderProvider(() => ({
  marker: { setVisible: visible => { nativeRider = visible; } },
  ...b, svgUrl: 'rider.svg',
}));
const pin = overlay.trackPin({
  getMap: () => map, getPosition: () => b, getIcon: () => null, getLabel: () => null,
  getTitle: () => 'Dropped pin', getOpacity: () => 1, getZIndex: () => 900, getClickable: () => true,
  addListener() {}, setVisible: visible => { nativePin = visible; },
});
paints.length = 0;
frames.shift()();
assert.equal(nativeRoute, false);
assert.equal(nativeRider, false);
assert.equal(nativePin, false);
const traffic = paints.findIndex(([type, color]) => type === 'stroke' && color === '#EF4444');
const baseDeck = paints.findIndex(([type, color, opacity]) => type === 'fill' && color === '#334155' && opacity === 0.69);
const rider = paints.findIndex(([type, url]) => type === 'image' && url === 'rider.svg');
assert.ok(baseDeck >= 0 && traffic > baseDeck && rider > traffic,
  'base traffic is visible through the deck and route traffic and rider paint above it even without a bridge match');
const foregroundPin = elements.find(el => el.title === 'Dropped pin');
assert.ok(foregroundPin.style.zIndex > 2);
foregroundPin.click({ stopPropagation() {} });
assert.deepEqual(pinClick, [pin, 'click']);

overlay.setEnabled(false);
frames.shift()();
assert.equal(nativeRoute, true);
assert.equal(nativeRider, true);
assert.equal(nativePin, true);
assert.equal(foregroundPin.removed, true);
[zoom, tilt, heading] = [18, 48, 0];
let clock = 1000;
global.performance = { now: () => clock };
const ground = [500, 1, [-0.0006, 0.0002, -0.0003, 0.0005, 0.0003, 0.0005, 0.0006, 0.0008]];
const flyover = way(200, [20, 21], [a, point(0, 0.001)]);
overlay.setBridges([flyover], [ground]);
overlay.setRiderProvider(null);
overlay.setRouteProvider(null);
overlay.setEnabled(true);

function trafficFrame() {
  paints.length = 0;
  clock += 80;
  frames.shift()();
  const index = paints.findIndex(([type]) => type === 'translate');
  if (index < 0) return null;

  assert.ok(paints.some(([type, , , blend]) => type === 'fill' && blend === 'destination-out'),
    'bridge surfaces mask simulated cars before compositing');
  assert.ok(paints.some(([type, , , , blend]) => type === 'image' && blend === 'destination-over'),
    'only the unoccluded part of the car layer is composited behind the deck');
  return paints.flatMap(([type, x, y], i) =>
    type === 'translate' ? [{ x, y, angle: paints[i + 1][1] }] : []);
}

const preview = trafficFrame();
assert.ok(preview?.length >= 2, '3D preview shows vehicles without a rider or planned route');
assert.ok(preview.some(car => car.x < 224.6), 'a bike travels farther left of the road centerline');
for (let frame = 0; frame < 20; frame++) trafficFrame();
const beforeRefresh = trafficFrame()[0];
overlay.setBridges([flyover], [structuredClone(ground)]);
const afterRefresh = trafficFrame()[0];
assert.ok(afterRefresh.y > beforeRefresh.y && afterRefresh.y - beforeRefresh.y < 0.5,
  'refreshing the same road geometry only advances the current car by one frame');
overlay.setRouteProvider(() => ({ navMode: true }));
assert.ok(trafficFrame()[0].y > afterRefresh.y, 'entering navigation preserves the preview car');

const vertices = [];
for (let i = 0; i < ground[2].length; i += 2) vertices.push(ground[2].slice(i, i + 2));
let sawTurn = false;
for (let frame = 0; frame < 310; frame++) {
  if (frame === 80) {
    heading = 0.64;
    listeners.heading_changed();
  }
  for (const car of trafficFrame() || []) {
    const positions = vertices.map(([lat, lng]) => ({
      x: 200 + 50_000 * (lng * Math.cos(heading) - lat * Math.sin(heading)),
      y: 200 + 50_000 * (lng * Math.sin(heading) + lat * Math.cos(heading)),
    }));
    const segment = positions.slice(0, -1).findIndex((a, i) => {
      const b = positions[i + 1];
      const dx = b.x - a.x, dy = b.y - a.y;
      const t = ((car.x - a.x) * dx + (car.y - a.y) * dy) / (dx * dx + dy * dy);
      return t >= -0.04 && t <= 1.04 &&
        Math.hypot(car.x - a.x - t * dx, car.y - a.y - t * dy) < 1.3 &&
        Math.cos(car.angle - Math.atan2(dy, dx)) > 0.98;
    });
    assert.ok(segment >= 0, 'vehicles follow the road direction near the mapped centerline through bends and rotation');
    sawTurn ||= segment === 2;
  }
}
assert.ok(sawTurn, 'vehicles take the mapped bend');

heading = 0;
const routePoints = vertices.map(([lat, lng]) => ({ lat, lng }));
function measureTraffic(c, route = routePoints, levels = []) {
  const state = { route, spans: c ? [{ s: 0, e: route.length - 1, c }] : [], levels };
  overlay.setRouteProvider(() => ({ vehiclesOn: false }));
  assert.equal(trafficFrame(), null, 'the vehicles toggle clears the animation');
  overlay.setRouteProvider(() => state);
  const first = trafficFrame();
  const next = trafficFrame();
  return { count: first.length, movement: next[0].y - first[0].y };
}
const green = measureTraffic(0);
const yellow = measureTraffic(1);
const red = measureTraffic(2);
assert.ok(green.count < yellow.count && yellow.count < red.count, 'yellow and red progressively add vehicles');
assert.ok(green.movement > yellow.movement && yellow.movement > red.movement && red.movement > 0,
  'red traffic crawls in the permitted direction');
assert.equal(measureTraffic(2, routePoints.slice().reverse()).count, green.count,
  'the opposite direction does not inherit congestion');
assert.equal(measureTraffic(2, routePoints, [{ s: 0, e: 2, k: 'bridge', l: 1, w: [400, 400, 400] }]).count, green.count,
  'ground vehicles do not inherit congestion on a deck above');
const shortLink = [501, 1, [-0.00012, 0.0005, 0.00012, 0.0005]];
overlay.setBridges([flyover], [shortLink]);
assert.equal(trafficFrame(), null, 'short crossing fragments cannot loop cars through the bridge');
overlay.setBridges([flyover], []);
assert.equal(trafficFrame(), null, 'nothing animates when a crossing lacks verified road geometry');
// A planned route can animate on its own even before bridge data is available.
overlay.setBridges([], []);
const selectedPath = [point(-0.00055, 0.0005), point(0.00055, 0.0005)];
const vehicleState = { route: selectedPath, routeVehicles: true, spans: [], levels: [] };
overlay.setRouteProvider(() => vehicleState);
function selectedVehicles() {
  paints.length = 0;
  clock += 80;
  frames.shift()();
  return paints.filter(([action]) => action === 'translate');
}
const clearVehicles = selectedVehicles();
assert.equal(clearVehicles.length, 3, 'light traffic shows three cars on the chosen route');
const afterGreen = selectedVehicles();
vehicleState.spans = [{ s: 0, e: 1, c: 1 }];
const yellowVehicles = selectedVehicles();
vehicleState.spans = [{ s: 0, e: 1, c: 2 }];
const redVehicles = selectedVehicles();
const afterRed = selectedVehicles();
assert.ok(clearVehicles.length < yellowVehicles.length && yellowVehicles.length < redVehicles.length);
assert.ok(Math.hypot(afterRed[0][1] - redVehicles[0][1], afterRed[0][2] - redVehicles[0][2]) <
  Math.hypot(afterGreen[0][1] - clearVehicles[0][1], afterGreen[0][2] - clearVehicles[0][2]),
  'cars on the red section crawl');
vehicleState.levels = [{ s: 0, e: 0, k: 'tunnel', l: -1 }];
assert.equal(selectedVehicles().length, 0, 'no route vehicles are rendered above tunnels');
overlay.setEnabled(false);
zoom = 13;
frames.shift()();
zoom = 19;
listeners.zoom_changed();
frames.shift()();
assert.equal(overlay.isActive(), false, 'restoring zoom never overrides a manual off setting');
// Browsing the flat map uses visible real roads without a route or any decks.
tilt = 0;
overlay.setRouteProvider(() => ({ vehiclesOn: true }));
const street = [620, 1, [-0.006, 0, 0.006, 0]];
const distant = [621, 1, [-0.006, 0.01, 0.006, 0.01]];
overlay.setTrafficRoads([street, distant]);
const streetFirst = selectedVehicles();
assert.ok(streetFirst.length >= 2 && streetFirst.every(([, x, y]) => x === 200 && y >= 0 && y <= 400),
  'traffic-off vehicles stay on the mapped one-way centerline even when both way endpoints are off-screen');
assert.notDeepEqual(selectedVehicles(), streetFirst, 'flat map vehicles keep moving without a rider or route');
overlay.setTrafficRoads([[620, 0, street[2]]]);
assert.equal(selectedVehicles().length, 0, 'an unsigned road does not get speculative two-way traffic');
// Traffic advisories work without navigation and only affect the matched direction.
const parallel = [622, 1, [0.006, 0.0003, -0.006, 0.0003], 2];
const service = [623, 1, [-0.006, -0.00055, 0.006, -0.00055], 0];
overlay.setTrafficRoads([[...street, 2], parallel, service]);
overlay.setRouteProvider(() => ({ vehiclesOn: true, baseTraffic: true }));
let probes = [];
overlay.setTrafficProbeListener(request => { probes = request; });
const unsampledFleet = selectedVehicles();
assert.ok(unsampledFleet.length >= 3 && unsampledFleet.length <= 6 &&
  [145, 200, 230].every(x => unsampledFleet.some(([, px]) => Math.abs(x - px) < 0.001)),
  'roads with known directions get a sparse baseline while congestion is loading');
assert.deepEqual(probes.map(probe => probe.slice(0, 2)), [[620, 1], [622, 1]],
  'browsing requests traffic for both visible carriageways without navigation');
assert.ok(probes[0][2] < probes[0][6] && probes[1][2] > probes[1][6]);
const segment = [point(-0.002, 0.000045), point(0.002, 0.000045)];
const southSegment = [point(0.002, 0.0003), point(-0.002, 0.0003)];
overlay.setBrowseTraffic([[620, -1, segment.slice().reverse(), [{ s: 0, e: 1, c: 2 }]],
  [620, 1, southSegment.slice().reverse(), [{ s: 0, e: 1, c: 2 }]]]);
const afterRejected = selectedVehicles();
assert.equal(afterRejected.length, unsampledFleet.length, 'rejects reverse one-way samples and nearby parallel roads');
assert.ok(paints.flatMap(([action, x], i) => action === 'translate' && Math.abs(x - 200) < 0.001 ?
  [paints[i + 1][1]] : []).every(angle => Math.sin(angle) > 0.99),
  'vehicles on a one-way road never reverse');
overlay.setBrowseTraffic([[622, 1, southSegment, [{ s: 0, e: 1, c: 0 }]]]);
function streetProfile(code) {
  overlay.setBrowseTraffic([[620, 1, segment, [{ s: 0, e: 1, c: code }]]]);
  const measured = selectedVehicles();
  assert.ok(!paints.some(([action]) => action === 'stroke'),
    'browse vehicles do not render any traffic strokes');
  const types = paints.filter(([action, , , w]) => action === 'rect' && w > 20);
  const north = measured.filter(([, x]) => x > 190 && x < 210);
  const south = measured.filter(([, x]) => x > 210);
  assert.ok(north.every(([, x]) => Math.abs(x - 200) < 0.001),
    'traffic readings do not move vehicles off the mapped road centerline');
  assert.ok(measured.some(([, x]) => x < 150), 'the unsampled service road still carries vehicles');
  const next = selectedVehicles().filter(([, x]) => x > 190 && x < 210);
  return { north, south, types, movement: Math.abs(next[0][2] - north[0][2]) };
}
const streetGreen = streetProfile(0);
const streetYellow = streetProfile(1);
const streetRed = streetProfile(2);
assert.ok(streetGreen.north.length < streetYellow.north.length && streetYellow.north.length < streetRed.north.length,
  'browsing shows a substantially denser red queue');
assert.ok(streetGreen.movement > streetYellow.movement && streetYellow.movement > streetRed.movement,
  'green is quickest, yellow is slower and red crawls');
assert.ok(streetGreen.south.length > 0);
assert.equal(streetRed.south.length, streetGreen.south.length, 'the other carriageway keeps its own traffic');
assert.ok(streetRed.types.some(([, , , w]) => w > 26), 'the red queue includes long vehicle bodies');
const splitStreet = [point(-0.002, 0), point(0, 0), point(0.002, 0)];
overlay.setBrowseTraffic([[620, 1, splitStreet, [{ s: 0, e: 1, c: 2 }, { s: 1, e: 2, c: 0 }]]]);
const splitFleet = selectedVehicles().filter(([, x]) => x > 190 && x < 210);
assert.ok(splitFleet.filter(([, , y]) => y < 195).length > splitFleet.filter(([, , y]) => y > 205).length,
  'a red subsection queues vehicles only on that part of the road');
clock += 181_000;
const expiredFleet = selectedVehicles();
assert.ok(expiredFleet.length >= 3 && expiredFleet.length <= 6,
  'expired readings return known roads to the sparse baseline');
assert.ok(!paints.some(([action]) => action === 'stroke'), 'expiry never adds a browse traffic line');
overlay.setRouteProvider(() => ({ vehiclesOn: true }));
const busyView = Array.from({ length: 40 }, (_, i) => [700 + i, 1, [-0.006, i / 20000, 0.006, i / 20000]]);
overlay.setTrafficRoads(busyView);
const count = selectedVehicles().length;
assert.ok(count > 0 && count <= 32, 'the visible street fleet is capped');
overlay.setTrafficRoads([distant]);
assert.equal(selectedVehicles().length, 0, 'moving to roads outside the viewport discards the active fleet');
assert.equal(frames.length, 0, 'off-screen roads do not schedule animation');
overlay.setTrafficRoads([street]);
assert.ok(selectedVehicles().length > 0);
overlay.setMapVisible(false);
assert.equal(frames.length, 0, 'leaving Maps stops the animation');
overlay.setMapVisible(true);
overlay.setRouteProvider(() => ({ vehiclesOn: false }));
assert.equal(selectedVehicles().length, 0, 'Map Vehicles can be turned off with 3D manually off');
overlay.setRouteProvider(() => ({ vehiclesOn: true }));
zoom = overlay.trafficMinZoom - 1;
assert.equal(selectedVehicles().length, 0, 'street traffic pauses when zoomed out');
overlay.destroy();

console.log('Flyover topology, camera, and regional pack checks passed.');
