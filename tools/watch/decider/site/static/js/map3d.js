// The 3D view of the live map: the same saved world as a stepped height field (one column per cell, walls where the
// ground drops), players as glowing pins with name tags, and every placed or broken block as a cube and a beam of
// light, live. three.js (vendored) with OrbitControls; renders only when something moves.
//
// Terrain comes from /api/map/<server>/mesh/<rx>/<rz>?z=2|4|8 (livemap.py Tiles.mesh): "M3", version, z, n, then n*n
// int16 heights and n*n*3 colour bytes. Regions near the camera get the finer grid, far ones the coarse one.
import * as THREE from "../vendor/three.module.min.js";
import { OrbitControls } from "../vendor/OrbitControls.js";

const REGION = 512;
const MISSING = -32768;
const RADIUS = 2800;            // regions further than this from the camera target are not loaded
const FETCHES = 4;
const MAX_CUBES = 4000;
const MAIN = "world";
const LEVEL_AT = [[450, 2], [1400, 4], [Infinity, 8]];
const RING = { place: 0x7ee0a0, break: 0xff8f7a, burn: 0xffb347, explode: 0xff6b5a, fade: 0x9ad46b, form: 0x7fb6ea, other: 0xcfd8d2 };

const lin = new Float32Array(256).map((_, i) => { const c = i / 255; return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4); });
const hue = (s) => { let x = 0; for (const c of s) x = (x * 31 + c.charCodeAt(0)) >>> 0; return x % 360; };
const levelFor = (dist) => LEVEL_AT.find(([d]) => dist < d)[1];

/** The geometry of one region's height grid: a top quad per cell and a wall wherever the next cell is lower. */
function buildGeometry(buf, rx, rz) {
  const dv = new DataView(buf);
  if (dv.getUint8(0) !== 77 || dv.getUint8(1) !== 51) throw new Error("bad mesh");
  const z = dv.getUint8(3), n = dv.getUint16(4, true);
  const heights = new Int16Array(buf, 6, n * n);
  const colors = new Uint8Array(buf, 6 + n * n * 2, n * n * 3);
  const at = (i, j) => (i < 0 || j < 0 || i >= n || j >= n ? MISSING : heights[j * n + i]);
  let quads = 0;
  for (let j = 0; j < n; j++) {
    for (let i = 0; i < n; i++) {
      const hh = heights[j * n + i];
      if (hh === MISSING) continue;
      quads++;
      for (const [di, dj] of [[1, 0], [-1, 0], [0, 1], [0, -1]]) {
        const o = at(i + di, j + dj);
        if (o !== MISSING && o < hh) quads++;
      }
    }
  }
  const pos = new Float32Array(quads * 12), nor = new Float32Array(quads * 12), col = new Float32Array(quads * 12);
  const idx = new Uint32Array(quads * 6);
  let q = 0;
  const x0 = rx * REGION, z0 = rz * REGION;
  const quad = (a, b, c, d, nx, ny, nz, r, g, bl) => {
    const v = q * 4;
    [a, b, c, d].forEach((p, k) => {
      const o = (v + k) * 3;
      pos[o] = p[0]; pos[o + 1] = p[1]; pos[o + 2] = p[2];
      nor[o] = nx; nor[o + 1] = ny; nor[o + 2] = nz;
      col[o] = r; col[o + 1] = g; col[o + 2] = bl;
    });
    // wind the triangles so the front side faces along the given normal, whatever the corner order
    const e1 = [b[0] - a[0], b[1] - a[1], b[2] - a[2]], e2 = [c[0] - a[0], c[1] - a[1], c[2] - a[2]];
    const gx = e1[1] * e2[2] - e1[2] * e2[1], gy = e1[2] * e2[0] - e1[0] * e2[2], gz = e1[0] * e2[1] - e1[1] * e2[0];
    if (gx * nx + gy * ny + gz * nz >= 0) idx.set([v, v + 1, v + 2, v, v + 2, v + 3], q * 6);
    else idx.set([v, v + 2, v + 1, v, v + 3, v + 2], q * 6);
    q++;
  };
  for (let j = 0; j < n; j++) {
    for (let i = 0; i < n; i++) {
      const hh = heights[j * n + i];
      if (hh === MISSING) continue;
      const k = (j * n + i) * 3, r = lin[colors[k]], g = lin[colors[k + 1]], b = lin[colors[k + 2]];
      const xa = x0 + i * z, xb = xa + z, za = z0 + j * z, zb = za + z, y = hh + 1;
      quad([xa, y, za], [xa, y, zb], [xb, y, zb], [xb, y, za], 0, 1, 0, r, g, b);
      const wall = (o, ...args) => { if (o !== MISSING && o < hh) quad(...args); };
      const yo = (o) => o + 1;
      let o = at(i + 1, j); // east wall
      wall(o, [xb, y, za], [xb, y, zb], [xb, yo(o), zb], [xb, yo(o), za], 1, 0, 0, r * .8, g * .8, b * .8);
      o = at(i - 1, j);     // west
      wall(o, [xa, y, zb], [xa, y, za], [xa, yo(o), za], [xa, yo(o), zb], -1, 0, 0, r * .72, g * .72, b * .72);
      o = at(i, j + 1);     // south
      wall(o, [xb, y, zb], [xa, y, zb], [xa, yo(o), zb], [xb, yo(o), zb], 0, 0, 1, r * .86, g * .86, b * .86);
      o = at(i, j - 1);     // north
      wall(o, [xa, y, za], [xb, y, za], [xb, yo(o), za], [xa, yo(o), za], 0, 0, -1, r * .66, g * .66, b * .66);
    }
  }
  const geo = new THREE.BufferGeometry();
  geo.setAttribute("position", new THREE.BufferAttribute(pos, 3));
  geo.setAttribute("normal", new THREE.BufferAttribute(nor, 3));
  geo.setAttribute("color", new THREE.BufferAttribute(col, 3));
  geo.setIndex(new THREE.BufferAttribute(idx, 1));
  geo.computeBoundingSphere();
  return geo;
}

function nameSprite(name, hsl) {
  const c = document.createElement("canvas");
  c.width = 256; c.height = 64;
  const g = c.getContext("2d");
  g.font = "600 30px Plex, system-ui, sans-serif"; g.textAlign = "center"; g.textBaseline = "middle";
  const w = Math.min(244, g.measureText(name).width + 28);
  g.fillStyle = "rgba(14,20,16,.86)"; g.beginPath(); g.roundRect(128 - w / 2, 8, w, 48, 12); g.fill();
  g.strokeStyle = hsl; g.lineWidth = 3; g.stroke();
  g.fillStyle = "#f4f8f2"; g.fillText(name, 128, 33);
  const tex = new THREE.CanvasTexture(c);
  tex.colorSpace = THREE.SRGBColorSpace;
  const sp = new THREE.Sprite(new THREE.SpriteMaterial({ map: tex, depthTest: false, transparent: true }));
  sp.renderOrder = 10;
  return sp;
}

export function create3d({ host, getServer, getRegions, getOptions, onPick, onCamera }) {
  const renderer = new THREE.WebGLRenderer({ antialias: true, powerPreference: "high-performance" });
  renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
  renderer.outputColorSpace = THREE.SRGBColorSpace;
  const canvas = renderer.domElement;
  canvas.className = "map-canvas map-3d";
  canvas.tabIndex = 0;
  canvas.setAttribute("aria-label", "Wereldkaart in 3D");
  host.append(canvas);

  const SKY = new THREE.Color(0x0f1612).lerp(new THREE.Color(0x7aa6d6), 0.0);
  const scene = new THREE.Scene();
  scene.background = new THREE.Color(0x86b4e0);
  scene.fog = new THREE.Fog(0x86b4e0, 700, 3600);
  scene.add(new THREE.HemisphereLight(0xdcebff, 0x5a6a4c, 1.7));
  const sun = new THREE.DirectionalLight(0xfff1d6, 2.4);
  sun.position.set(-0.6, 1, 0.45);
  scene.add(sun);
  void SKY;

  const camera = new THREE.PerspectiveCamera(55, 1, 1, 9000);
  const controls = new OrbitControls(camera, canvas);
  controls.enableDamping = true; controls.dampingFactor = 0.12;
  controls.maxPolarAngle = Math.PI * 0.485; controls.minDistance = 12; controls.maxDistance = 4200;
  controls.zoomSpeed = 1.1; controls.screenSpacePanning = false;
  controls.target.set(0, 64, 0);
  camera.position.set(0, 420, 520);

  const terrainMat = new THREE.MeshLambertMaterial({ vertexColors: true });
  const regionsGroup = new THREE.Group();
  scene.add(regionsGroup);
  const chunks = new Map();          // "rx,rz" -> {mesh, z, v, loading, at}
  let inflight = 0, destroyed = false, active = false, raf = 0, lastUpdate = 0, server = getServer();

  // ---------------------------------------------------------------- terrain streaming
  function regionCenterDist(rx, rz) {
    const cx = (rx + 0.5) * REGION, cz = (rz + 0.5) * REGION;
    return Math.hypot(cx - controls.target.x, cz - controls.target.z);
  }
  function updateTerrain() {
    lastUpdate = performance.now();
    const regions = getRegions();
    const camDist = camera.position.distanceTo(controls.target);
    const want = [];
    for (const r of regions.values()) {
      const d = regionCenterDist(r.x, r.z);
      if (d > RADIUS + 400) continue;
      const lvl = levelFor(Math.max(0, d - REGION / 2) + camDist * 0.15);
      const c = chunks.get(`${r.x},${r.z}`);
      if (!c || (!c.loading && (c.z !== lvl || c.v !== r.v) && performance.now() - c.at > 12000)) want.push({ r, lvl, d });
    }
    want.sort((a, b) => a.d - b.d);
    for (const w of want) {
      if (inflight >= FETCHES) break;
      load(w.r, w.lvl);
    }
    for (const [key, c] of chunks) { // drop what is far away
      const [rx, rz] = key.split(",").map(Number);
      if (regionCenterDist(rx, rz) > RADIUS + 1200) { regionsGroup.remove(c.mesh); c.mesh?.geometry.dispose(); chunks.delete(key); }
    }
  }
  async function load(r, lvl) {
    const key = `${r.x},${r.z}`;
    const prev = chunks.get(key);
    const rec = prev || { mesh: null, z: 0, v: null, loading: false, at: 0 };
    rec.loading = true; chunks.set(key, rec);
    inflight++;
    const srv = server;
    try {
      const res = await fetch(`/api/map/${srv}/mesh/${r.x}/${r.z}?z=${lvl}&v=${encodeURIComponent(r.v)}`, { credentials: "same-origin" });
      if (!res.ok || destroyed || srv !== server) { rec.loading = false; rec.at = performance.now(); return; }
      const geo = buildGeometry(await res.arrayBuffer(), r.x, r.z);
      if (srv !== server || destroyed) { geo.dispose(); return; }
      if (rec.mesh) { regionsGroup.remove(rec.mesh); rec.mesh.geometry.dispose(); }
      rec.mesh = new THREE.Mesh(geo, terrainMat);
      rec.mesh.frustumCulled = true;
      regionsGroup.add(rec.mesh);
      rec.z = lvl; rec.v = r.v; rec.at = performance.now();
      request();
    } catch (e) {
      rec.at = performance.now();
    } finally {
      rec.loading = false; inflight--;
      if (!destroyed && active) setTimeout(updateTerrain, 0);
    }
  }

  // ---------------------------------------------------------------- players
  const pins = new Map();            // uuid -> {group, cone, beam, label, trail, x, y, z, hue}
  const coneGeo = new THREE.ConeGeometry(1.7, 5.5, 10).rotateX(Math.PI / 2); // points to -z before rotation
  const beamGeo = new THREE.CylinderGeometry(0.22, 0.22, 140, 6).translate(0, 70, 0);
  function makePin(p) {
    const color = new THREE.Color(`hsl(${hue(p.n)}, 80%, 62%)`);
    const group = new THREE.Group();
    const cone = new THREE.Mesh(coneGeo, new THREE.MeshBasicMaterial({ color, depthTest: false, transparent: true }));
    cone.renderOrder = 9;
    const beam = new THREE.Mesh(beamGeo, new THREE.MeshBasicMaterial({ color, transparent: true, opacity: 0.38, depthWrite: false }));
    const label = nameSprite(p.n, `hsl(${hue(p.n)} 80% 62%)`);
    label.position.set(0, 9, 0);
    group.add(beam, cone, label);
    const geo = new THREE.BufferGeometry();
    geo.setAttribute("position", new THREE.BufferAttribute(new Float32Array(60 * 3), 3));
    geo.setDrawRange(0, 0);
    const trail = new THREE.Line(geo, new THREE.LineBasicMaterial({ color, transparent: true, opacity: 0.8 }));
    trail.frustumCulled = false;
    scene.add(group, trail);
    return { group, cone, beam, label, trail, color, x: p.x, y: p.y, z: p.z, pts: [], last: performance.now() };
  }
  function setPlayers(players) {
    const seen = new Set();
    for (const p of players.values()) {
      if (p.w !== MAIN) continue;
      seen.add(p.u);
      let pin = pins.get(p.u);
      if (!pin) { pin = makePin(p); pins.set(p.u, pin); pin.cx = p.x; pin.cy = p.y; pin.cz = p.z; }
      pin.p = p; pin.x = p.x; pin.y = p.y; pin.z = p.z;
      const l = pin.pts[pin.pts.length - 1];
      if (!l || Math.hypot(l[0] - p.x, l[2] - p.z) > 1.5) { pin.pts.push([p.x, p.y + 1, p.z]); if (pin.pts.length > 60) pin.pts.shift(); }
    }
    for (const [id, pin] of pins) {
      if (!seen.has(id)) { scene.remove(pin.group, pin.trail); pin.trail.geometry.dispose(); pins.delete(id); }
    }
    request();
  }

  // ---------------------------------------------------------------- changed blocks
  const cubeGeo = new THREE.BoxGeometry(1, 1, 1);
  const cubes = new THREE.InstancedMesh(cubeGeo, new THREE.MeshLambertMaterial({ color: 0xffffff }), MAX_CUBES);
  cubes.count = 0; cubes.frustumCulled = false;
  scene.add(cubes);
  const slot = new Map();           // "x,y,z" -> instance index
  const owners = new Array(MAX_CUBES).fill(null);
  let nextSlot = 0, used = 0;
  const m4 = new THREE.Matrix4(), tmpC = new THREE.Color();
  const beams = [];                  // effects: {mesh, ring, t0, color}
  const beamMat = (c) => new THREE.MeshBasicMaterial({ color: c, transparent: true, opacity: 0.8, depthWrite: false, blending: THREE.AdditiveBlending });

  function setCube(i, x, y, z, color, s) {
    m4.compose(new THREE.Vector3(x + 0.5, y + 0.5, z + 0.5), new THREE.Quaternion(), new THREE.Vector3(s, s, s));
    cubes.setMatrixAt(i, m4);
    if (color) cubes.setColorAt(i, color);
    cubes.instanceMatrix.needsUpdate = true;
    if (cubes.instanceColor) cubes.instanceColor.needsUpdate = true;
  }
  function addBlocks(events) {
    for (const e of events) {
      if (e.w !== MAIN) continue;
      const key = `${e.x},${e.py},${e.z}`;
      const color = new THREE.Color().setRGB(lin[e.c[0]], lin[e.c[1]], lin[e.c[2]]);
      if (e.a === "place") {
        let i = slot.get(key);
        if (i === undefined) {
          i = nextSlot; nextSlot = (nextSlot + 1) % MAX_CUBES;
          if (owners[i]) slot.delete(owners[i]);
          owners[i] = key; slot.set(key, i); used = Math.min(MAX_CUBES, used + 1); cubes.count = used;
        }
        setCube(i, e.x, e.py, e.z, color, 1);
      } else {
        const i = slot.get(key);
        if (i !== undefined) { setCube(i, e.x, e.py, e.z, tmpC.set(0), 0.0001); slot.delete(key); owners[i] = null; }
      }
      // a beam of light and a ring where it happened
      const col = RING[e.a] || RING.other;
      const beam = new THREE.Mesh(new THREE.CylinderGeometry(0.35, 0.35, 70, 6).translate(0, 35, 0), beamMat(col));
      beam.position.set(e.x + 0.5, e.py + 0.5, e.z + 0.5);
      const ring = new THREE.Mesh(new THREE.RingGeometry(0.8, 1.2, 28).rotateX(-Math.PI / 2), beamMat(col));
      ring.position.set(e.x + 0.5, e.py + 0.6, e.z + 0.5);
      scene.add(beam, ring);
      beams.push({ beam, ring, t0: performance.now() });
      if (beams.length > 120) { const o = beams.shift(); scene.remove(o.beam, o.ring); o.beam.geometry.dispose(); o.ring.geometry.dispose(); o.beam.material.dispose(); o.ring.material.dispose(); }
    }
    request();
  }

  // ---------------------------------------------------------------- loop
  function size() {
    const w = Math.max(1, host.clientWidth), h = Math.max(1, host.clientHeight);
    renderer.setSize(w, h, false);
    camera.aspect = w / h; camera.updateProjectionMatrix();
    request();
  }
  const ro = new ResizeObserver(() => { if (active) size(); });
  ro.observe(host);
  controls.addEventListener("change", () => { onCamera?.(); request(); });
  controls.addEventListener("start", () => { followTarget = null; onCamera?.(true); });

  let followTarget = null;
  const ray = new THREE.Raycaster(), ndc = new THREE.Vector2();
  let downAt = null;
  canvas.addEventListener("pointerdown", (e) => { downAt = [e.clientX, e.clientY]; });
  canvas.addEventListener("pointerup", (e) => {
    if (!downAt || Math.hypot(e.clientX - downAt[0], e.clientY - downAt[1]) > 4) return;
    const r = canvas.getBoundingClientRect();
    ndc.set(((e.clientX - r.left) / r.width) * 2 - 1, -((e.clientY - r.top) / r.height) * 2 + 1);
    ray.setFromCamera(ndc, camera);
    let best = null, bd = Infinity;
    for (const [id, pin] of pins) { // a pin counts when its screen position is close to the click
      const v = new THREE.Vector3(pin.group.position.x, pin.group.position.y + 3, pin.group.position.z).project(camera);
      const dx = (v.x - ndc.x) * r.width / 2, dy = (v.y - ndc.y) * r.height / 2, d = Math.hypot(dx, dy);
      if (v.z < 1 && d < 28 && d < bd) { bd = d; best = id; }
    }
    onPick?.(best);
  });

  function frame() {
    raf = 0;
    if (!active || destroyed) return;
    const now = performance.now();
    let busy = false;
    const opts = getOptions();
    // pins glide, labels keep their size on screen
    for (const pin of pins.values()) {
      const k = 1 - Math.pow(0.002, Math.min(0.25, (now - pin.last) / 1000));
      pin.last = now;
      pin.cx += (pin.x - pin.cx) * k; pin.cy += (pin.y - pin.cy) * k; pin.cz += (pin.z - pin.cz) * k;
      if (Math.abs(pin.x - pin.cx) + Math.abs(pin.z - pin.cz) > 0.03) busy = true; else { pin.cx = pin.x; pin.cy = pin.y; pin.cz = pin.z; }
      pin.group.position.set(pin.cx, pin.cy + 1, pin.cz);
      const a = (pin.p?.r || 0) * Math.PI / 180;
      pin.cone.rotation.set(0, -a, 0); // the cone points south (+z) = yaw 0
      const dist = camera.position.distanceTo(pin.group.position);
      const s = Math.max(0.6, dist / 60);
      pin.cone.scale.setScalar(s); pin.beam.scale.set(s, 1, s);
      pin.label.position.set(0, 7 * s + 2, 0);
      pin.label.scale.set(dist / 7, dist / 28, 1);
      pin.label.visible = opts.names;
      pin.trail.visible = opts.trails;
      if (opts.trails && pin.pts.length > 1) {
        const arr = pin.trail.geometry.attributes.position.array;
        pin.pts.forEach((p, i) => { arr[i * 3] = p[0]; arr[i * 3 + 1] = p[1]; arr[i * 3 + 2] = p[2]; });
        pin.trail.geometry.setDrawRange(0, pin.pts.length);
        pin.trail.geometry.attributes.position.needsUpdate = true;
      }
    }
    // beams and rings fade out
    for (let i = beams.length - 1; i >= 0; i--) {
      const b = beams[i], t = (now - b.t0) / 2200;
      if (t >= 1) { scene.remove(b.beam, b.ring); b.beam.geometry.dispose(); b.ring.geometry.dispose(); b.beam.material.dispose(); b.ring.material.dispose(); beams.splice(i, 1); continue; }
      busy = true;
      b.beam.material.opacity = 0.85 * (1 - t) ** 2; b.beam.scale.set(1 + t * 1.2, 1, 1 + t * 1.2);
      b.ring.material.opacity = 0.8 * (1 - t); b.ring.scale.setScalar(1 + t * 16);
    }
    if (followTarget) {
      const pin = pins.get(followTarget);
      if (pin) {
        const dx = pin.cx - controls.target.x, dy = pin.cy - controls.target.y, dz = pin.cz - controls.target.z;
        controls.target.x += dx * 0.12; controls.target.y += dy * 0.12; controls.target.z += dz * 0.12;
        camera.position.x += dx * 0.12; camera.position.y += dy * 0.12; camera.position.z += dz * 0.12;
        busy = true;
      }
    }
    const moved = controls.update();
    if (now - lastUpdate > 400) updateTerrain();
    renderer.render(scene, camera);
    if (busy || moved) request();
  }
  function request() { if (active && !raf && !destroyed) raf = requestAnimationFrame(frame); }

  return {
    get active() { return active; },
    /** Shows the 3D view looking at the 2D map's centre; {scale}: pixels per block of the 2D view. */
    show({ cx, cz, scale, width }) {
      active = true; canvas.style.display = "block";
      size();
      const dist = Math.min(3500, Math.max(60, (width / scale) / 1.5));
      controls.target.set(cx, 64, cz);
      camera.position.set(cx + dist * 0.35, 64 + dist * 0.7, cz + dist * 0.75);
      controls.update(); updateTerrain(); request();
    },
    /** Hides it and tells where the camera looked, so the 2D map can take over. */
    hide(width) {
      active = false; canvas.style.display = "none";
      const dist = camera.position.distanceTo(controls.target);
      return { cx: controls.target.x, cz: controls.target.z, scale: Math.min(24, Math.max(1 / 24, width / (dist * 1.5))) };
    },
    center() { return { x: controls.target.x, z: controls.target.z }; },
    zoom(f) {
      const v = camera.position.clone().sub(controls.target).multiplyScalar(1 / f);
      camera.position.copy(controls.target).add(v); controls.update(); request();
    },
    setPlayers, addBlocks,
    follow(id) { followTarget = id; request(); },
    focus(x, z, dist = 90) {
      followTarget = null;
      controls.target.set(x, 64, z);
      camera.position.set(x + dist * 0.35, 64 + dist * 0.6, z + dist * 0.7);
      request();
    },
    refresh() { if (active) updateTerrain(); },
    reset(next) { // another server: drop its terrain, pins and cubes
      server = next;
      for (const c of chunks.values()) { if (c.mesh) { regionsGroup.remove(c.mesh); c.mesh.geometry.dispose(); } }
      chunks.clear();
      for (const pin of pins.values()) { scene.remove(pin.group, pin.trail); }
      pins.clear(); slot.clear(); owners.fill(null); used = 0; nextSlot = 0; cubes.count = 0;
      if (active) updateTerrain();
    },
    destroy() {
      destroyed = true; active = false; ro.disconnect(); cancelAnimationFrame(raf);
      for (const c of chunks.values()) c.mesh?.geometry.dispose();
      controls.dispose(); renderer.dispose(); canvas.remove();
    },
  };
}
