// Approximate bridge geometry for tagged route sections. Heights are illustrative.
function installFlyoverDeck(map) {
  // Reports each change of state to the app log (Troubleshooting) so a missing deck can be diagnosed.
  let lastReport = '';
  function report(message) {
    if (message === lastReport) return;
    lastReport = message;
    try { if (typeof AccessBridge !== 'undefined' && AccessBridge.onDeckStatus) AccessBridge.onDeckStatus(message); } catch (_) {}
  }
  if (!google.maps.WebGLOverlayView) { report('unsupported: WebGLOverlayView missing'); return null; }
  const overlay = new google.maps.WebGLOverlayView();
  let context = null, program = null, matrix = null, vao = null;
  let route, levels, meshes = [];
  let dirty = false;

  function compile(gl, type, source) {
    const shader = gl.createShader(type);
    gl.shaderSource(shader, source);
    gl.compileShader(shader);
    if (gl.getShaderParameter(shader, gl.COMPILE_STATUS)) return shader;
    gl.deleteShader(shader);
    return null;
  }

  function makeMesh(path) {
    const origin = path[0];
    const lonScale = 111320 * Math.cos(origin.lat * Math.PI / 180);
    const xy = path.map(p => [(p.lng - origin.lng) * lonScale, (p.lat - origin.lat) * 111320]);
    const distances = [0];
    for (let i = 1; i < xy.length; i++) {
      distances.push(distances[i - 1] + Math.hypot(xy[i][0] - xy[i - 1][0], xy[i][1] - xy[i - 1][1]));
    }
    const total = distances[distances.length - 1];
    if (total < 18) return null;
    const data = [];
    const deck = [0.03, 0.52, 0.49], side = [0.02, 0.29, 0.34], edge = [0.41, 0.96, 0.84];
    function quad(a, b, c, d, color) {
      for (const p of [a, b, c, a, c, d]) data.push(...p, ...color);
    }
    const joints = xy.map((p, i) => {
      const a = xy[Math.max(0, i - 1)], b = xy[Math.min(xy.length - 1, i + 1)];
      const dx = b[0] - a[0], dy = b[1] - a[1], size = Math.hypot(dx, dy) || 1;
      const height = 0.4 + Math.min(9, distances[i] * 0.12, (total - distances[i]) * 0.12);
      return {x:p[0], y:p[1], nx:-dy / size, ny:dx / size, h:height};
    });
    const vertex = (p, offset, dz) => [p.x + p.nx * offset, p.y + p.ny * offset, p.h + dz];
    for (let i = 1; i < joints.length; i++) {
      const a = joints[i - 1], b = joints[i];
      quad(vertex(a,-6.5,0), vertex(b,-6.5,0), vertex(b,6.5,0), vertex(a,6.5,0), deck);
      for (const sign of [-1,1]) {
        quad(vertex(a,sign*6.5,-0.2), vertex(b,sign*6.5,-0.2),
          vertex(b,sign*6.5,-3.2), vertex(a,sign*6.5,-3.2), side);
        quad(vertex(a,sign*6.5,0.08), vertex(b,sign*6.5,0.08),
          vertex(b,sign*5.8,0.08), vertex(a,sign*5.8,0.08), edge);
      }
    }
    return {origin, vertices:new Float32Array(data), buffer:null};
  }

  function densify(path) {
    const points = [path[0]];
    for (let i = 1; i < path.length; i++) {
      const a = path[i - 1], b = path[i];
      const pieces = Math.max(1, Math.ceil(Math.hypot(b.lat - a.lat, b.lng - a.lng) * 111320 / 20));
      for (let part = 1; part <= pieces; part++) {
        const t = part / pieces;
        points.push({lat:a.lat + (b.lat - a.lat)*t, lng:a.lng + (b.lng - a.lng)*t});
      }
    }
    return points;
  }

  overlay.onContextRestored = ({gl}) => {
    if (!gl.createVertexArray) { report('unsupported: WebGL2 missing'); return; }
    context = gl;
    const vertex = compile(gl, gl.VERTEX_SHADER, 'attribute vec3 pos;attribute vec3 color;uniform mat4 world;varying vec3 tint;void main(){tint=color;gl_Position=world*vec4(pos,1.0);}');
    const fragment = compile(gl, gl.FRAGMENT_SHADER, 'precision mediump float;varying vec3 tint;void main(){gl_FragColor=vec4(tint,1.0);}');
    if (!vertex || !fragment) { report('shader compile failed'); return; }
    program = gl.createProgram();
    gl.attachShader(program, vertex);
    gl.attachShader(program, fragment);
    gl.bindAttribLocation(program, 0, 'pos');
    gl.bindAttribLocation(program, 1, 'color');
    gl.linkProgram(program);
    gl.deleteShader(vertex);
    gl.deleteShader(fragment);
    if (!gl.getProgramParameter(program, gl.LINK_STATUS)) {
      gl.deleteProgram(program);
      program = null;
      report('shader link failed');
      return;
    }
    report('ready');
    vao = gl.createVertexArray();
    matrix = gl.getUniformLocation(program, 'world');
    dirty = true;
  };

  overlay.onContextLost = () => {
    context = program = matrix = vao = null;
    for (const mesh of meshes) mesh.buffer = null;
  };

  overlay.onDraw = ({gl, transformer}) => {
    if (!program || !vao) return;
    if (!meshes.length) { report('ready, no flyover on this route'); return; }
    if (!(map.getTilt() > 0)) { report('flyover hidden: map is not tilted (' + meshes.length + ' ahead)'); return; }
    report('drawing ' + meshes.length + ' flyover(s)');
    const oldProgram = gl.getParameter(gl.CURRENT_PROGRAM);
    const oldBuffer = gl.getParameter(gl.ARRAY_BUFFER_BINDING);
    const oldVao = gl.getParameter(gl.VERTEX_ARRAY_BINDING);
    const cull = gl.isEnabled(gl.CULL_FACE);
    const depth = gl.isEnabled(gl.DEPTH_TEST);
    try {
      gl.useProgram(program);
      gl.bindVertexArray(vao);
      gl.disable(gl.CULL_FACE);
      gl.enable(gl.DEPTH_TEST);
      gl.enableVertexAttribArray(0);
      gl.enableVertexAttribArray(1);
      for (const mesh of meshes) {
        if (!mesh.buffer) {
          mesh.buffer = gl.createBuffer();
          gl.bindBuffer(gl.ARRAY_BUFFER, mesh.buffer);
          gl.bufferData(gl.ARRAY_BUFFER, mesh.vertices, gl.STATIC_DRAW);
        } else gl.bindBuffer(gl.ARRAY_BUFFER, mesh.buffer);
        gl.vertexAttribPointer(0, 3, gl.FLOAT, false, 24, 0);
        gl.vertexAttribPointer(1, 3, gl.FLOAT, false, 24, 12);
        gl.uniformMatrix4fv(matrix, false, new Float32Array(transformer.fromLatLngAltitude(
          {lat:mesh.origin.lat, lng:mesh.origin.lng, altitude:0})));
        gl.drawArrays(gl.TRIANGLES, 0, mesh.vertices.length / 6);
      }
    } finally {
      if (cull) gl.enable(gl.CULL_FACE);
      if (!depth) gl.disable(gl.DEPTH_TEST);
      gl.bindVertexArray(oldVao);
      gl.bindBuffer(gl.ARRAY_BUFFER, oldBuffer);
      gl.useProgram(oldProgram);
    }
    dirty = false;
  };

  overlay.setMap(map);
  return (points, spans) => {
    if (route === points && levels === spans && !dirty) return;
    report('route has ' + (spans || []).filter(s => s.k === 'bridge').length + ' bridge section(s)');
    route = points;
    levels = spans;
    if (context && !context.isContextLost()) {
      for (const mesh of meshes) if (mesh.buffer) context.deleteBuffer(mesh.buffer);
    }
    meshes = (spans || []).filter(s => s.k === 'bridge').map(s => {
      const path = (points || []).slice(s.s, s.e + 2);
      return path.length >= 2 ? makeMesh(densify(path)) : null;
    }).filter(Boolean);
    overlay.requestRedraw();
  };
}
