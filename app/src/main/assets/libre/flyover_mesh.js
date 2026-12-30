/* Continuous MapLibre road surfaces. Heights are estimated from OSM layers. */
(function (root) {
  'use strict';

  const EARTH_METRES = 40075016.686;
  const GROUP_DEGREES = 0.04;
  const THICKNESS = 1.25;
  const radians = Math.PI / 180;

  function unit(x, y) {
    const length = Math.hypot(x, y);
    return length > 1e-9 ? [x / length, y / length] : [0, 0];
  }

  function mercator(point) {
    const latitude = Math.max(-85.05, Math.min(85.05, point.lat)) * radians;
    return [(point.lng + 180) / 360, (1 - Math.asinh(Math.tan(latitude)) / Math.PI) / 2];
  }

  function buildSurface(pack, topology) {
    const parts = topology.buildDeckTopology(topology.packWays(pack).filter(way => way.layer > 0));
    const ribbons = [];
    const joints = new Map();
    for (const part of parts) {
      const source = part.pts.filter((p, i, items) => i === 0 ||
        p.lat !== items[i - 1].lat || p.lng !== items[i - 1].lng);
      if (source.length < 2) continue;
      const longitudeScale = 111320 * Math.max(0.01, Math.cos(source[0].lat * radians));
      const metreXY = p => [(p.lng - source[0].lng) * longitudeScale, (p.lat - source[0].lat) * 111320];
      const xy = source.map(metreXY);
      const distances = [0];
      for (let i = 1; i < xy.length; i++) {
        distances.push(distances[i - 1] + Math.hypot(xy[i][0] - xy[i - 1][0], xy[i][1] - xy[i - 1][1]));
      }
      const total = distances[distances.length - 1];
      if (total <= 0.01) continue;
      const profile = { ...part, totalLength: total };
      const height = d => 6 * topology.deckLayerAt(profile, d, 82, 82);
      const ramp = Math.min(82, total * 0.38);
      const samples = [...distances];
      for (const [joint, at] of [[part.startJoint, d => d], [part.endJoint, d => total - d]]) {
        if (joint?.layer === part.layer) continue;
        // Tessellate the slope only. Every original bend stays at its mapped coordinates.
        const segments = Math.max(3, Math.ceil(ramp / 4));
        for (let i = 1; i <= segments; i++) samples.push(at(i * ramp / segments));
      }
      samples.sort((a, b) => a - b);
      const halfWidth = Math.min(7.5, Math.max(2.6, (part.lanes || (part.oneWay ? 2 : 4)) * 1.45 + 0.45));
      const sections = [];
      let index = 0;
      for (const distance of samples) {
        if (distance - (sections.at(-1)?.distance ?? -1) < 0.001) continue;
        while (index + 2 < xy.length && distance > distances[index + 1] + 1e-8) index++;
        const a = xy[index], b = xy[index + 1];
        const t = Math.min(1, Math.max(0, (distance - distances[index]) / (distances[index + 1] - distances[index])));
        const x = a[0] + t * (b[0] - a[0]);
        const y = a[1] + t * (b[1] - a[1]);
        const center = { lng: source[0].lng + x / longitudeScale, lat: source[0].lat + y / 111320 };
        const dir = unit(b[0] - a[0], b[1] - a[1]);
        const next = t > 0.999999 ? xy[index + 2] : null;
        const nextDir = next ? unit(next[0] - b[0], next[1] - b[1]) : dir;
        const miter = unit(-dir[1] - nextDir[1], dir[0] + nextDir[0]);
        const normal = miter[0] || miter[1] ? miter : [-dir[1], dir[0]];
        const width = halfWidth / Math.max(0.55, normal[0] * -dir[1] + normal[1] * dir[0]);
        const bottom = height(distance);
        const top = bottom + THICKNESS * Math.min(1, bottom / 2);
        sections.push(makeSection(center, normal, width, bottom, top, distance));
      }
      if (sections.length < 2) continue;
      for (const [joint, first] of [[part.startJoint, true], [part.endJoint, false]]) {
        if (!joint) continue;
        const section = first ? sections[0] : sections.at(-1);
        const other = first ? sections[1] : sections.at(-2);
        if (!joints.has(joint.node)) joints.set(joint.node, []);
        const normal = [section.normal[0], section.normal[1]];
        const direction = unit((other.center.lng - section.center.lng) * longitudeScale,
          (other.center.lat - section.center.lat) * 111320);
        joints.get(joint.node).push({ section, direction, halfWidth, normal });
      }
      ribbons.push({ part, source, sections, total, height });
    }

    const patches = [];
    for (const ends of joints.values()) {
      if (ends.length < 2) continue;
      const [a, b] = ends;
      const dot = a.direction[0] * b.direction[0] + a.direction[1] * b.direction[1];
      if (ends.length === 2 && dot < 0.3) {
        // Both ways use the same two vertices. Even different lane counts meet flush.
        const dir = unit(a.direction[0] - b.direction[0], a.direction[1] - b.direction[1]);
        const normal = [-dir[1], dir[0]];
        const width = (a.halfWidth + b.halfWidth) / 2 / Math.max(0.65, Math.sqrt((1 - dot) / 2));
        const q = a.section;
        const shared = makeSection(q.center, normal, width, q.bottom, q.top, q.distance);
        for (const end of ends) {
          const forward = dotProduct(end.normal, normal) >= 0;
          end.section.edges = forward ? shared.edges : [...shared.edges].reverse();
        }
      } else {
        // A same-node fork needs a junction surface between the incident road edges.
        patches.push({ center: a.section.center, edges: hull(ends.flatMap(e => e.section.edges)) });
      }
    }
    return { ribbons, patches };
  }

  const dotProduct = (a, b) => a[0] * b[0] + a[1] * b[1];

  function makeSection(center, normal, width, bottom, top, distance) {
    const shift = sign => ({
      lng: center.lng + sign * normal[0] * width / (111320 * Math.max(0.01, Math.cos(center.lat * radians))),
      lat: center.lat + sign * normal[1] * width / 111320,
      bottom, top,
    });
    return { center, normal, bottom, top, distance, edges: [shift(1), shift(-1)] };
  }

  function hull(points) {
    points.sort((a, b) => a.lng - b.lng || a.lat - b.lat);
    const cross = (o, a, b) => (a.lng - o.lng) * (b.lat - o.lat) - (a.lat - o.lat) * (b.lng - o.lng);
    function chain(items) {
      const out = [];
      for (const next of items) {
        while (out.length >= 2 && cross(out.at(-2), out.at(-1), next) <= 0) out.pop();
        out.push(next);
      }
      return out.slice(0, -1);
    }
    return chain(points).concat(chain([...points].reverse()));
  }

  function meshBatches(surface) {
    const batches = new Map();
    function at(point) {
      const x = Math.floor(point.lng / GROUP_DEGREES);
      const y = Math.floor(point.lat / GROUP_DEGREES);
      const key = x + '/' + y;
      if (!batches.has(key)) {
        const minLng = x * GROUP_DEGREES, minLat = y * GROUP_DEGREES;
        batches.set(key, { origin: mercator({lng: minLng, lat: minLat}), data: [],
          west: Infinity, south: Infinity, east: -Infinity, north: -Infinity });
      }
      return batches.get(key);
    }
    function vertex(batch, point, top, shade) {
      const xy = mercator(point);
      batch.west = Math.min(batch.west, point.lng);
      batch.south = Math.min(batch.south, point.lat);
      batch.east = Math.max(batch.east, point.lng);
      batch.north = Math.max(batch.north, point.lat);
      const height = top ? point.top : point.bottom;
      batch.data.push(xy[0] - batch.origin[0], xy[1] - batch.origin[1],
        height / (EARTH_METRES * Math.max(0.01, Math.cos(point.lat * radians))), shade);
    }
    function quad(batch, a, b, c, d, zA, zB, zC, zD, shade) {
      vertex(batch, a, zA, shade); vertex(batch, b, zB, shade); vertex(batch, c, zC, shade);
      vertex(batch, a, zA, shade); vertex(batch, c, zC, shade); vertex(batch, d, zD, shade);
    }
    for (const { sections } of surface.ribbons) {
      for (let i = 1; i < sections.length; i++) {
        const [a, b] = sections[i - 1].edges;
        const [c, d] = sections[i].edges;
        const batch = at(sections[i - 1].center);
        quad(batch, a, b, d, c, true, true, true, true, 1);
        quad(batch, a, c, d, b, false, false, false, false, 0.60);
        quad(batch, a, c, c, a, true, true, false, false, 0.79);
        quad(batch, b, d, d, b, true, true, false, false, 0.72);
      }
    }
    for (const { center, edges } of surface.patches) {
      if (edges.length < 3) continue;
      const batch = at(center);
      for (let i = 1; i < edges.length - 1; i++) {
        for (const point of [edges[0], edges[i], edges[i + 1]]) vertex(batch, point, true, 1);
      }
    }
    return Array.from(batches.values(), batch => ({ ...batch, data: new Float32Array(batch.data) }));
  }

  function shader(gl, type, source) {
    const result = gl.createShader(type);
    gl.shaderSource(result, source);
    gl.compileShader(result);
    if (gl.getShaderParameter(result, gl.COMPILE_STATUS)) return result;
    const message = gl.getShaderInfoLog(result);
    gl.deleteShader(result);
    throw new Error(message || 'Flyover shader failed');
  }

  function customLayer(getBatches, isVisible, getColor) {
    let map, program, position, shade, matrixUniform, colorUniform, loaded, buffers = [];
    const translated = new Float32Array(16);
    function clearBuffers(gl) {
      for (const batch of buffers) gl.deleteBuffer(batch.buffer);
      buffers = [];
      loaded = null;
    }
    return {
      id: 'flyover-smooth-surface',
      type: 'custom',
      renderingMode: '3d',
      onAdd(instance, gl) {
        map = instance;
        const vs = shader(gl, gl.VERTEX_SHADER,
          'attribute vec3 position; attribute float shade; uniform mat4 matrix; varying float light; void main(){light=shade;gl_Position=matrix*vec4(position,1.0); }');
        const fs = shader(gl, gl.FRAGMENT_SHADER,
          'precision mediump float; uniform vec3 color; varying float light; void main(){gl_FragColor=vec4(color*light,1.0); }');
        program = gl.createProgram();
        gl.attachShader(program, vs);
        gl.attachShader(program, fs);
        gl.linkProgram(program);
        gl.deleteShader(vs);
        gl.deleteShader(fs);
        if (!gl.getProgramParameter(program, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(program));
        position = gl.getAttribLocation(program, 'position');
        shade = gl.getAttribLocation(program, 'shade');
        matrixUniform = gl.getUniformLocation(program, 'matrix');
        colorUniform = gl.getUniformLocation(program, 'color');
      },
      render(gl, matrix) {
        const batches = getBatches();
        if (!program || !batches || !isVisible() || map.getZoom() < 13.5) return;
        if (loaded !== batches) {
          clearBuffers(gl);
          loaded = batches;
          buffers = batches.map(batch => ({ ...batch, buffer: null }));
        }
        gl.useProgram(program);
        const hex = parseInt(getColor().slice(1), 16);
        gl.uniform3f(colorUniform, (hex >> 16) / 255, ((hex >> 8) & 255) / 255, (hex & 255) / 255);
        gl.disable(gl.CULL_FACE);
        gl.enableVertexAttribArray(position);
        gl.enableVertexAttribArray(shade);
        translated.set(matrix);
        const bounds = map.getBounds();
        const west = bounds.getWest() - 0.006, east = bounds.getEast() + 0.006;
        const south = bounds.getSouth() - 0.006, north = bounds.getNorth() + 0.006;
        for (const batch of buffers) {
          if (batch.east < west || batch.west > east || batch.north < south || batch.south > north) continue;
          if (!batch.buffer) {
            batch.buffer = gl.createBuffer();
            gl.bindBuffer(gl.ARRAY_BUFFER, batch.buffer);
            gl.bufferData(gl.ARRAY_BUFFER, batch.data, gl.STATIC_DRAW);
          } else {
            gl.bindBuffer(gl.ARRAY_BUFFER, batch.buffer);
          }
          const [x, y] = batch.origin;
          for (let i = 0; i < 4; i++) translated[12 + i] = matrix[i] * x + matrix[4 + i] * y + matrix[12 + i];
          gl.uniformMatrix4fv(matrixUniform, false, translated);
          gl.vertexAttribPointer(position, 3, gl.FLOAT, false, 16, 0);
          gl.vertexAttribPointer(shade, 1, gl.FLOAT, false, 16, 12);
          gl.drawArrays(gl.TRIANGLES, 0, batch.data.length / 4);
        }
        gl.disableVertexAttribArray(position);
        gl.disableVertexAttribArray(shade);
      },
      onRemove(_, gl) {
        clearBuffers(gl);
        if (program) gl.deleteProgram(program);
        program = null;
      },
    };
  }

  const api = { buildSurface, meshBatches, customLayer };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  else root.FlyoverMesh = api;
})(typeof window !== 'undefined' ? window : globalThis);
