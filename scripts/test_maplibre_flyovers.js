'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const zlib = require('node:zlib');
const topology = require('../app/src/main/assets/flyover_viaduct.js');
const mesh = require('../app/src/main/assets/libre/flyover_mesh.js');

const deck = (id, nd, p, y = 1, l = 2) => ({ id, nd, p, y, l });
const pack = decks => ({ v: 5, source: 'osm-bridge-ways', decks });
const loop = pack([
  deck(11, [1, 2], [19, 72.8, 19.001, 72.8]),
  deck(12, [2, 3], [19.001, 72.8, 19.002, 72.8003], 2, 4),
  deck(13, [8, 9], [19.001, 72.8, 19.002, 72.7997]),
]);
const { ribbons, patches } = mesh.buildSurface(loop, topology);
const a = ribbons[0].sections, b = ribbons[1].sections, c = ribbons[2].sections;
assert.equal(a[0].top, 0, 'the exposed ramp reaches the ground');
assert.equal(b.at(-1).top, 0, 'the downhill ramp reaches the ground');
assert.ok(a.slice(1, 4).every((section, i) => section.top > a[i].top), 'ramp vertices rise continuously');
assert.equal(a.at(-1).top, 7.25);
assert.ok(b.some(section => section.top === 13.25), 'the connection climbs to the upper deck');
assert.deepEqual(a.at(-1).edges, b[0].edges, 'both ways share identical edge positions and heights');
assert.equal(c[0].top, 0, 'coincident coordinates do not connect unrelated roads');
assert.equal(patches.length, 0);

const fork = mesh.buildSurface(pack([...loop.decks, deck(14, [2, 6], [19.001, 72.8, 19.0013, 72.7995])]), topology);
assert.equal(fork.patches.length, 1);
assert.ok(fork.patches[0].edges.length >= 3, 'a merge has a surface between its incident road edges');
assert.ok(fork.patches[0].edges.every(point => point.top === 7.25));

const file = path.join(__dirname, '../data/flyovers/mumbai_thane_150km_v5.json.gz');
const actual = JSON.parse(zlib.gunzipSync(fs.readFileSync(file)));
const surface = mesh.buildSurface(actual, topology);
const batches = mesh.meshBatches(surface);
assert.equal(new Set(surface.ribbons.map(r => r.part.wayId)).size, actual.decks.filter(way => way.y > 0).length);
assert.ok(batches.every(batch => batch.data.length % 12 === 0 && batch.data.every(Number.isFinite)));
assert.ok(batches.reduce((sum, batch) => sum + batch.data.byteLength, 0) < 65_000_000);
console.log(`MapLibre ramps, joins and ${new Set(surface.ribbons.map(r => r.part.wayId)).size} bundled flyovers verified across ${batches.length} mesh batches.`);
