// The 3D view of the live map. It draws the world exactly like the 3D replay of a cheat case: real Minecraft block
// models and textures close to the camera (world3d.js buildNear), the surface out to 1 km in levels of detail
// (buildFar), around wherever the camera looks. The terrain payload comes from /api/map/<server>/world?x=&z=
// (livemap.py WorldBuilder -> terrain.build_around) and is fetched again when the camera has moved far enough.
// Blocks that are placed or broken are patched into the near blocks live (only the touched 32x32 columns are rebuilt),
// players are glowing pins with name tags and every change shoots a beam of light. Renders only when something moves.
import * as THREE from "../vendor/three.module.min.js";
import { OrbitControls } from "../vendor/OrbitControls.js";
import { createPool } from "./meshpool.js";
import { atlasUrl, disposeObject, loadAtlas, makeMaterials, nearCore, partsObject } from "./world3d.js";

const SKY = 0x9db8cf;
const DIM_SKY = { world_nether: 0x2a1513, world_the_end: 0x17131f };
const DIM_NAME = { world_nether: "Nether", world_the_end: "End" };
const BASE_COLORS = { pending: 0xf1c40f, confirmed: 0x4ea3e8, claimed: 0x46d17f, denied: 0x97a3a0, declined: 0x97a3a0, expired: 0x97a3a0, failed: 0xef5a4b };
const MAIN = "world";
// The blocks that make a base (detector markers), highlighted when staff open a base in 3D: the proof.
const SPOT_COLORS = { BED: 0xef5a4b, CHEST: 0xc99a4e, TRAPPED_CHEST: 0xc99a4e, BARREL: 0xc99a4e, SHULKER_BOX: 0xb07be0,
  FURNACE: 0xaab4b8, BLAST_FURNACE: 0xaab4b8, SMOKER: 0xaab4b8, CRAFTING_TABLE: 0xc08552, DOOR: 0x9b7653,
  ENCHANTING_TABLE: 0x6c8cff, BREWING_STAND: 0xe0b84e, RESPAWN_ANCHOR: 0x7b4fd0, ANVIL: 0x8e979b, CHIPPED_ANVIL: 0x8e979b,
  DAMAGED_ANVIL: 0x8e979b, HOPPER: 0x8e979b };
const SPOT_NAMES = { BED: "bed", CHEST: "kist", TRAPPED_CHEST: "valkist", BARREL: "ton", SHULKER_BOX: "shulker",
  FURNACE: "oven", BLAST_FURNACE: "hoogoven", SMOKER: "roker", CRAFTING_TABLE: "werkbank", DOOR: "deur",
  ENCHANTING_TABLE: "betoveringstafel", BREWING_STAND: "brouwstandaard", RESPAWN_ANCHOR: "respawn-anker", ANVIL: "aambeeld",
  CHIPPED_ANVIL: "aambeeld", DAMAGED_ANVIL: "aambeeld", HOPPER: "trechter" };
const baseChunks = (d) => (d.status === "confirmed" && d.offered ? d.offered : [...d.chunks, ...(d.added || [])]);

/** The level that shows the proof of a base: just above the floor that holds most of its important blocks, so the
 * cut opens the rooms with the beds and chests; without them the top of the base. null: nothing to cut. */
export function proofLevel(d) {
  const ys = (d.spots || []).map((s) => s[1]);
  if (ys.length) {
    const n = new Map();
    for (const y of ys) n.set(y, (n.get(y) || 0) + 1);
    const floor = [...n.entries()].sort((a, b) => b[1] - a[1] || a[0] - b[0])[0][0];
    return floor + 2;
  }
  return d.yRange ? d.yRange[1] + 1 : null;
}
const RELOAD_AT = 56;           // blocks the camera may drift from the loaded centre before the world is fetched again
const NEAR = 224;               // side of the box of real blocks around the camera
const LEVEL_DEPTH = 160;        // blocks shown under the top of a level (livemap.py LEVEL_DEPTH)
const LEVEL_MIN = -64, LEVEL_MAX = 319;
// the cut sits a hair above the top faces of the level: exactly on them, rounding clipped random pixels of every
// top face away (about a fifth of the ground showed as noise and streaks)
const CUT_ABOVE = 1.01;
const FINE_TO = Infinity;       // real blocks always in full detail: the coarse stand-in had another water colour and showed as light patches
const RING = { place: 0x7ee0a0, break: 0xff8f7a, burn: 0xffb347, explode: 0xff6b5a, fade: 0x9ad46b, form: 0x7fb6ea, other: 0xcfd8d2 };

const hue = (s) => { let x = 0; for (const c of s) x = (x * 31 + c.charCodeAt(0)) >>> 0; return x % 360; };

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

export function create3d({ host, getServer, getOptions, onPick, onCamera, onStatus }) {
  const renderer = new THREE.WebGLRenderer({ antialias: true, powerPreference: "high-performance" });
  renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
  renderer.localClippingEnabled = true;
  renderer.outputColorSpace = THREE.SRGBColorSpace;
  const canvas = renderer.domElement;
  canvas.className = "map-canvas map-3d";
  canvas.tabIndex = 0;
  canvas.setAttribute("aria-label", "Wereldkaart in 3D");
  host.append(canvas);

  const scene = new THREE.Scene();
  scene.background = new THREE.Color(SKY);
  scene.fog = new THREE.Fog(SKY, 200, 1500);
  const camera = new THREE.PerspectiveCamera(60, 1, 0.3, 3200);
  scene.add(new THREE.HemisphereLight(0xdfeaff, 0x3a3226, 1.25));
  const sun = new THREE.DirectionalLight(0xffffff, 1.6);
  sun.position.set(0.45, 1, 0.3);
  scene.add(sun);
  const controls = new OrbitControls(camera, canvas);
  controls.enableDamping = true; controls.dampingFactor = 0.12;
  controls.screenSpacePanning = false;
  controls.minDistance = 5; controls.maxDistance = 1100; controls.maxPolarAngle = Math.PI * 0.49;
  controls.touches = { ONE: THREE.TOUCH.ROTATE, TWO: THREE.TOUCH.DOLLY_PAN };
  const clipPlane = new THREE.Plane(new THREE.Vector3(0, -1, 0), 1e6);

  // scene coordinates are world coordinates minus `off`, so the numbers stay small whatever the position
  let off = { x: 0, y: 0, z: 0 };
  let world = null;             // {id, group, far, cols: "x,z" -> {obj, hash}, core, off, center, server, dim, level}
  let M = null;                 // block materials, made once the atlas is known; every world shares them
  const mats = [];
  let pool = null, loadId = 0;
  let level = null;             // the top block of the level on show, null = everything
  let atlas, atlasTried = false;
  let loading = false, destroyed = false, active = false, raf = 0, lastCheck = 0, lastLoad = 0, failed = 0;
  let pending = [];             // block changes that arrived while the world was loading
  const patching = [];          // block changes sent to the workers whose columns are not back yet
  let server = getServer();
  const beams = [];
  // the dimension on show: the overworld around the camera, or one box of a Nether or End base (DbsdwClaims)
  let dim = "world", dimBox = null;
  let basesData = null;
  const basesGroup = new THREE.Group();
  scene.add(basesGroup);
  const proofGroup = new THREE.Group(); // the open base's important blocks (openBase), drawn through the ground
  scene.add(proofGroup);
  let proofId = null;
  // see-through (owner 2026-12-16: "I want to look through the blocks"): the world turns to glass and the blocks the
  // base's owners placed stand solid in their own colour, every floor of the base at once, not cut by the level
  let xray = false, placed = null, placedMesh = null;
  const placedMat = new THREE.MeshLambertMaterial({ vertexColors: false });
  function applyXray() {
    for (const m of mats) {
      const on = xray && dim === "world";
      m.transparent = on || m.userData.baseTransparent;
      m.opacity = on ? Math.min(m.userData.baseOpacity, 0.2) : m.userData.baseOpacity;
      m.depthWrite = !on && !m.userData.baseTransparent;
      m.needsUpdate = true;
    }
    if (placedMesh) placedMesh.visible = xray && dim === "world";
    request();
  }
  function drawPlaced() {
    if (placedMesh) { proofGroup.remove(placedMesh); placedMesh.geometry.dispose(); placedMesh.dispose?.(); placedMesh = null; }
    if (!placed || placed.id !== proofId || !placed.blocks.length) return;
    const geo = new THREE.BoxGeometry(0.98, 0.98, 0.98);
    const mesh = new THREE.InstancedMesh(geo, placedMat, placed.blocks.length);
    const mx = new THREE.Matrix4(), col = new THREE.Color();
    placed.blocks.forEach(([x, y, z, i], n) => {
      mx.makeTranslation(x + 0.5 - off.x, y + 0.5 - off.y, z + 0.5 - off.z);
      mesh.setMatrixAt(n, mx);
      const c = placed.colors?.[i] || [170, 150, 120];
      mesh.setColorAt(n, col.setRGB(c[0] / 255, c[1] / 255, c[2] / 255, THREE.SRGBColorSpace));
    });
    mesh.renderOrder = 3;
    mesh.visible = xray && dim === "world";
    placedMesh = mesh;
    proofGroup.add(mesh);
  }

  // ---------------------------------------------------------------- the world
  const worldTarget = () => ({ x: controls.target.x + off.x, y: controls.target.y + off.y, z: controls.target.z + off.z });
  function fitFog() {
    const d = camera.position.distanceTo(controls.target);
    scene.fog.near = Math.max(160, d * 0.8);
    scene.fog.far = d + 1024 * 1.1;
  }

  // Loads the payload around (wx, wz) and meshes it in the workers (meshpool.js): the far surface first, then the
  // columns of real blocks nearest the camera first. A first load shows while it builds, on a flat stand-in under the
  // near box; a later one keeps the old world on show until the new one is complete, and keeps every column whose
  // blocks did not change (the workers compare hashes), so moving the camera only builds what is new.
  async function loadWorld(wx, wz, first = false) {
    if (loading || destroyed) return;
    loading = true; lastLoad = performance.now();
    const id = ++loadId;
    for (const b of patching.splice(0)) pending.push(...b);
    const srv = server, wantDim = dim, box = dimBox, cut = wantDim === "world" ? level : null;
    const stale = () => destroyed || srv !== server || wantDim !== dim || box !== dimBox || id !== loadId;
    onStatus?.(world ? "" : "Wereld laden…");
    let fresh = null; // the new world while it is not on show yet
    try {
      if (!atlasTried) { atlasTried = true; atlas = await loadAtlas(); M = makeMaterials(atlas, clipPlane, mats); applyXray(); }
      if (!pool) pool = createPool(atlas ? atlasUrl() : null);
      // a move of the camera asks for the height range on show, so the columns that did not change can stay
      const keep = world && world.server === srv && world.dim === "world" && world.level == null ? `&keep=${world.core.minY},${world.core.maxY}` : "";
      const extra = wantDim !== "world" ? `&world=${wantDim}&y0=${box.y0}&y1=${box.y1}` : cut != null ? `&y0=${cut - LEVEL_DEPTH + 1}&y1=${cut}` : keep;
      const tf = performance.now();
      const res = await fetch(`/api/map/${srv}/world?x=${Math.round(wx)}&z=${Math.round(wz)}&n=${wantDim === "world" ? NEAR : 160}${extra}`, { credentials: "same-origin" });
      if (!res.ok) throw new Error((await res.json().catch(() => ({}))).error || `Fout ${res.status}`);
      const text = await res.text();
      if (stale()) return;
      const t0 = performance.now();
      const terrain = JSON.parse(text);
      const next = { x: terrain.center[0], y: 0, z: terrain.center[1] };
      const core = nearCore(terrain.near, next, atlas); // this page's copy: ground lookups and live changes
      const tp = performance.now();
      pool.drop((m) => m.id !== id);
      pool.broadcast({ t: "world", id, text, off: next });
      const group = new THREE.Group(), far = new THREE.Group();
      group.add(far);
      const neu = { id, group, far, cols: new Map(), core, off: next, center: terrain.center, server: srv, dim: wantDim, level: cut };
      const old = world && world.server === srv && world.dim === wantDim ? world : null;
      // a first load, or another level: the old world goes at once. Kept on show while the new level builds, the
      // surface of the old one (its water) came back over the cut for seconds (owner 2026-12-16).
      const showNow = !world || !old || old.level !== cut;
      if (showNow) swap(neu); else fresh = neu;
      if (showNow) onStatus?.("Blokken bouwen…");
      const jobs = [];
      const addParts = (into, list) => { for (const p of list) { const o = partsObject(p, M); if (o) into.add(o); } if (world === neu) request(); };
      let stand = null, tFar = 0;
      if (terrain.levels && terrain.levels.length) {
        if (showNow) { // the surface without the hole, a hair lower, so the columns still being built never show the sky
          stand = new THREE.Group(); stand.position.y = -0.05; group.add(stand);
          const [nx, , nz] = terrain.near.origin, [sx, , sz] = terrain.near.size;
          jobs.push(pool.run({ t: "far", id, only: { x0: nx, z0: nz, x1: nx + sx, z1: nz + sz } }).then((r) => { if (!r.stale) addParts(stand, r.list); }));
        }
        for (let k = 0; k < pool.size; k++) jobs.push(pool.run({ t: "far", id, pick: [k, pool.size] }).then((r) => { if (!r.stale) addParts(far, r.list); tFar = performance.now(); }));
      }
      const [bx, , bz] = core.origin;
      const t = worldTarget();
      const dist = ([cx0, cz0]) => Math.hypot(bx + cx0 + 16 - t.x, bz + cz0 + 16 - t.z);
      let kept = 0;
      for (const key of core.columns.slice().sort((a, b) => dist(a) - dist(b))) {
        const wkey = `${bx + key[0]},${bz + key[1]}`;
        const prev = old && old.level === cut && old.cols.get(wkey);
        jobs.push(pool.run({ t: "col", id, key, hash: prev ? prev.hash : null }).then((r) => {
          if (r.stale || stale()) return;
          if (r.same) { neu.cols.set(wkey, { obj: prev.obj, hash: r.hash, kept: true }); kept++; return; }
          const obj = r.parts ? partsObject(r.parts, M) : null;
          if (obj) group.add(obj);
          neu.cols.set(wkey, { obj, hash: r.hash });
          if (world === neu) request();
        }));
      }
      await Promise.all(jobs);
      if (stale()) return;
      const ms = (a, b) => Math.round(b - a);
      console.debug(`3D: ${terrain.near.size.join("x")} blocks, ${kept}/${core.columns.length} columns kept; fetch ${ms(tf, t0)} ms, read ${ms(t0, tp)} ms, far ${tFar ? ms(tp, tFar) : "-"} ms, built in ${ms(t0, performance.now())} ms`);
      if (stand) { group.remove(stand); disposeObject(stand); }
      if (!showNow) { swap(neu); fresh = null; }
      if ((first || (old && old.level !== cut)) && wantDim === "world") { // stand on the ground (or on the cut), not in the air
        const tt = worldTarget(), g = core.groundBelow(tt.x, cut != null ? cut + 1 : 400, tt.z);
        if (g != null) { const dy = g - off.y - controls.target.y; controls.target.y += dy; camera.position.y += dy; }
      }
      for (const e of pending.splice(0)) patch(e);
      failed = 0;
      drawBases();
      onStatus?.(wantDim !== "world" ? `3D · ${DIM_NAME[wantDim]}: alleen de basis, afgesneden boven het hoogste blok`
        : cut != null ? `3D · laag y ${cut} en ${LEVEL_DEPTH} blokken eronder` : "");
      fitFog();
    } catch (e) {
      failed++;
      if (!destroyed) onStatus?.(`3D-wereld laden mislukt: ${e.message}`);
    } finally {
      if (fresh) dropWorld(fresh);
      if (id === loadId) loading = false;
      request();
    }
  }

  // Shows a world: moves the numbers' origin to its offset (the view stays where it was) and hands over the
  // columns it kept from the world on show.
  function swap(neu) {
    const next = neu.off;
    const shift = new THREE.Vector3(off.x - next.x, off.y - next.y, off.z - next.z);
    camera.position.add(shift); controls.target.add(shift);
    for (const b of beams) { b.beam.position.add(shift); b.ring.position.add(shift); }
    basesGroup.position.add(shift);
    proofGroup.position.add(shift);
    off = next;
    for (const c of neu.cols.values()) {
      if (!c.kept || !c.obj) continue;
      c.obj.parent?.remove(c.obj);
      c.obj.position.add(shift);
      neu.group.add(c.obj);
      c.kept = false;
    }
    if (world) { scene.remove(world.group); disposeObject(world.group); }
    world = neu;
    scene.add(neu.group);
    clipPlane.constant = level == null || dim !== "world" ? 1e6 : level + CUT_ABOVE - off.y;
  }

  // A world that never went on show: its own meshes go, the columns it would have kept stay with the world on show.
  function dropWorld(w) {
    for (const c of w.cols.values()) if (c.kept && c.obj) c.obj.parent?.remove(c.obj);
    disposeObject(w.group);
  }

  function checkReload() {
    lastCheck = performance.now();
    if (loading || destroyed) return;
    const t = worldTarget();
    if (!world) { if (performance.now() - lastLoad > 4000 * (failed + 1)) loadWorld(dim === "world" ? t.x : dimBox.x, dim === "world" ? t.z : dimBox.z, true); return; }
    if (dim !== "world") return; // one fixed box around the base
    if (world.level !== level) { if (performance.now() - lastLoad > 4000 * failed) loadWorld(t.x, t.z); return; }
    const d = Math.hypot(t.x - world.center[0], t.z - world.center[1]);
    if (d > RELOAD_AT && performance.now() - lastLoad > 1200) loadWorld(t.x, t.z);
  }

  // ---------------------------------------------------------------- players
  const pins = new Map();
  const coneGeo = new THREE.ConeGeometry(0.45, 1.5, 10).rotateX(Math.PI / 2); // tip towards +z (south) = yaw 0
  const beamGeo = new THREE.CylinderGeometry(0.035, 0.035, 90, 6).translate(0, 45, 0);
  function makePin(p) {
    const color = new THREE.Color(`hsl(${hue(p.n)}, 80%, 62%)`);
    const group = new THREE.Group();
    const cone = new THREE.Mesh(coneGeo, new THREE.MeshBasicMaterial({ color, depthTest: false, transparent: true }));
    cone.renderOrder = 9;
    const beam = new THREE.Mesh(beamGeo, new THREE.MeshBasicMaterial({ color, transparent: true, opacity: 0.4, depthWrite: false }));
    const label = nameSprite(p.n, `hsl(${hue(p.n)} 80% 62%)`);
    group.add(beam, cone, label);
    const geo = new THREE.BufferGeometry();
    geo.setAttribute("position", new THREE.BufferAttribute(new Float32Array(60 * 3), 3));
    geo.setDrawRange(0, 0);
    const trail = new THREE.Line(geo, new THREE.LineBasicMaterial({ color, transparent: true, opacity: 0.85, depthTest: false }));
    trail.frustumCulled = false; trail.renderOrder = 8;
    scene.add(group, trail);
    return { group, cone, beam, label, trail, x: p.x, y: p.y, z: p.z, cx: p.x, cy: p.y, cz: p.z, pts: [], last: performance.now(), p };
  }
  function setPlayers(players) {
    const seen = new Set();
    for (const p of players.values()) {
      if (p.w !== MAIN) continue;
      seen.add(p.u);
      let pin = pins.get(p.u);
      if (!pin) { pin = makePin(p); pins.set(p.u, pin); }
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
  const beamMat = (c) => new THREE.MeshBasicMaterial({ color: c, transparent: true, opacity: 0.8, depthWrite: false, blending: THREE.AdditiveBlending });
  let flushTimer = 0;
  let batch = { events: [], list: [], keys: new Map() };
  function patch(e) {
    if (!world || e.w !== MAIN || dim !== "world") return;
    const state = e.a === "place" ? e.pb : "air";
    const keys = world.core.setBlock(e.x, e.py, e.z, state);
    if (!keys) return;
    batch.events.push(e); batch.list.push([e.x, e.py, e.z, state]);
    for (const k of keys) batch.keys.set(k.join(","), k);
    if (!flushTimer) flushTimer = setTimeout(flushPatches, 220);
  }
  // The changed columns are meshed again in the workers; a load that starts meanwhile takes the changes over.
  function flushPatches() {
    flushTimer = 0;
    const b = batch, w = world;
    batch = { events: [], list: [], keys: new Map() };
    if (!w || !b.events.length) return;
    if (loading) { pending.push(...b.events); return; }
    patching.push(b.events);
    let left = b.keys.size;
    const done = () => { if (--left === 0) { const i = patching.indexOf(b.events); if (i >= 0) patching.splice(i, 1); } };
    pool.broadcast({ t: "set", id: w.id, list: b.list });
    const [bx, , bz] = w.core.origin;
    for (const key of b.keys.values()) {
      pool.run({ t: "col", id: w.id, key }).then((r) => {
        done();
        if (r.stale || world !== w || loading) return;
        const wkey = `${bx + key[0]},${bz + key[1]}`;
        const prev = w.cols.get(wkey);
        if (prev && prev.obj) { prev.obj.parent?.remove(prev.obj); disposeObject(prev.obj); }
        const obj = r.parts ? partsObject(r.parts, M) : null;
        if (obj) w.group.add(obj);
        w.cols.set(wkey, { obj, hash: r.hash });
        request();
      }, (err) => { done(); onStatus?.(`3D bijwerken mislukt: ${err.message}`); });
    }
  }
  function dropBeam(o) {
    scene.remove(o.beam, o.ring);
    o.beam.geometry.dispose(); o.ring.geometry.dispose(); o.beam.material.dispose(); o.ring.material.dispose();
  }
  function addBlocks(events) {
    for (const e of events) {
      if (e.w !== MAIN || dim !== "world") continue;
      if (loading || !world) pending.push(e); else patch(e);
      const col = RING[e.a] || RING.other;
      const beam = new THREE.Mesh(new THREE.CylinderGeometry(0.12, 0.12, 60, 6).translate(0, 30, 0), beamMat(col));
      beam.position.set(e.x + 0.5 - off.x, e.py + 0.5 - off.y, e.z + 0.5 - off.z);
      const ring = new THREE.Mesh(new THREE.RingGeometry(0.5, 0.75, 28).rotateX(-Math.PI / 2), beamMat(col));
      ring.position.set(e.x + 0.5 - off.x, e.py + 0.55 - off.y, e.z + 0.5 - off.z);
      scene.add(beam, ring);
      beams.push({ beam, ring, t0: performance.now() });
      if (beams.length > 100) dropBeam(beams.shift());
    }
    if (pending.length > 2000) pending = pending.slice(-1000);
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
  let followTarget = null;
  controls.addEventListener("change", () => { onCamera?.(); request(); });
  controls.addEventListener("start", () => { followTarget = null; onCamera?.(true); });

  const ndc = new THREE.Vector2();
  let downAt = null;
  canvas.addEventListener("pointerdown", (e) => { downAt = [e.clientX, e.clientY]; });
  canvas.addEventListener("pointerup", (e) => {
    if (!downAt || Math.hypot(e.clientX - downAt[0], e.clientY - downAt[1]) > 4) return;
    const r = canvas.getBoundingClientRect();
    ndc.set(((e.clientX - r.left) / r.width) * 2 - 1, -((e.clientY - r.top) / r.height) * 2 + 1);
    let best = null, bd = Infinity;
    for (const [id, pin] of pins) { // a pin counts when its screen position is close to the click
      const v = pin.group.position.clone(); v.y += 1; v.project(camera);
      const d = Math.hypot((v.x - ndc.x) * r.width / 2, (v.y - ndc.y) * r.height / 2);
      if (v.z < 1 && d < 30 && d < bd) { bd = d; best = id; }
    }
    onPick?.(best);
  });

  function frame() {
    raf = 0;
    if (!active || destroyed) return;
    const now = performance.now();
    let busy = loading;
    const opts = getOptions();
    for (const pin of pins.values()) {
      const k = 1 - Math.pow(0.002, Math.min(0.25, (now - pin.last) / 1000));
      pin.last = now;
      pin.cx += (pin.x - pin.cx) * k; pin.cy += (pin.y - pin.cy) * k; pin.cz += (pin.z - pin.cz) * k;
      if (Math.abs(pin.x - pin.cx) + Math.abs(pin.z - pin.cz) > 0.03) busy = true; else { pin.cx = pin.x; pin.cy = pin.y; pin.cz = pin.z; }
      pin.group.position.set(pin.cx - off.x, pin.cy - off.y, pin.cz - off.z);
      pin.group.visible = dim === "world"; pin.trail.visible = dim === "world" && opts.trails;
      const a = (pin.p?.r || 0) * Math.PI / 180;
      pin.cone.rotation.set(0, -a, 0);
      const dist = camera.position.distanceTo(pin.group.position);
      const s = Math.max(1, dist / 55); // keeps the pin readable from far away
      pin.cone.scale.setScalar(s); pin.cone.position.set(0, 1 * s, 0); pin.beam.scale.set(s, 1, s);
      pin.label.position.set(0, 2.2 + 1.3 * s, 0);
      pin.label.scale.set(Math.max(2.6, dist / 7), Math.max(0.65, dist / 28), 1);
      pin.label.visible = opts.names;
      if (dim !== "world") pin.trail.visible = false; else pin.trail.visible = opts.trails;
      if (opts.trails && pin.pts.length > 1) {
        const arr = pin.trail.geometry.attributes.position.array;
        pin.pts.forEach((p, i) => { arr[i * 3] = p[0] - off.x; arr[i * 3 + 1] = p[1] - off.y; arr[i * 3 + 2] = p[2] - off.z; });
        pin.trail.geometry.setDrawRange(0, pin.pts.length);
        pin.trail.geometry.attributes.position.needsUpdate = true;
      }
    }
    for (let i = beams.length - 1; i >= 0; i--) {
      const b = beams[i], t = (now - b.t0) / 2200;
      if (t >= 1) { dropBeam(b); beams.splice(i, 1); continue; }
      busy = true;
      b.beam.material.opacity = 0.85 * (1 - t) ** 2; b.beam.scale.set(1 + t * 1.5, 1, 1 + t * 1.5);
      b.ring.material.opacity = 0.8 * (1 - t); b.ring.scale.setScalar(1 + t * 12);
    }
    if (followTarget) {
      const pin = pins.get(followTarget);
      if (pin) {
        const dx = pin.cx - off.x - controls.target.x, dy = pin.cy - off.y - controls.target.y, dz = pin.cz - off.z - controls.target.z;
        controls.target.x += dx * 0.12; controls.target.y += dy * 0.12; controls.target.z += dz * 0.12;
        camera.position.x += dx * 0.12; camera.position.y += dy * 0.12; camera.position.z += dz * 0.12;
        busy = true;
      }
    }
    const moved = controls.update();
    fitFog();
    if (now - lastCheck > 400) checkReload();
    renderer.render(scene, camera);
    if (busy || moved) request();
  }
  function request() { if (active && !raf && !destroyed) raf = requestAnimationFrame(frame); }

  // ---------------------------------------------------------------- bases (DbsdwClaims)
  function chunkBox(cx, cz, y0, y1, color, opacity) {
    const g = new THREE.BoxGeometry(16, Math.max(2, y1 - y0), 16);
    const m = new THREE.LineSegments(new THREE.EdgesGeometry(g), new THREE.LineBasicMaterial({ color, transparent: true, opacity, depthTest: false }));
    g.dispose();
    m.renderOrder = 7;
    m.position.set(cx * 16 + 8 - off.x, (y0 + y1) / 2 - off.y, cz * 16 + 8 - off.z);
    return m;
  }
  function drawBases() {
    for (const c of [...basesGroup.children]) { basesGroup.remove(c); c.geometry.dispose(); c.material.dispose(); }
    basesGroup.position.set(0, 0, 0);
    if (!basesData) return;
    const parse = (k) => { const p = k.split(":"); return [p.slice(0, -2).join(":"), +p[p.length - 2], +p[p.length - 1]]; };
    const ground = (cx, cz) => (world ? world.core.groundBelow(cx * 16 + 8, 400, cz * 16 + 8) : null) ?? 64;
    for (const o of basesData.owners || []) {
      for (const k of o.chunks || []) {
        const [w, cx, cz] = parse(k);
        if (w !== dim) continue;
        const g = ground(cx, cz);
        basesGroup.add(chunkBox(cx, cz, g - 2, g + 18, BASE_COLORS.claimed, 0.55));
      }
    }
    for (const d of basesData.detections || []) {
      if (d.world !== dim || !["pending", "confirmed"].includes(d.status)) continue;
      const [y0, y1] = d.yRange || [60, 80];
      for (const k of baseChunks(d)) {
        const [, cx, cz] = parse(k);
        basesGroup.add(chunkBox(cx, cz, y0 - 2, y1 + 3, BASE_COLORS[d.status], 0.9));
      }
      for (const k of Object.keys(d.refused || {})) {
        const [, cx, cz] = parse(k);
        basesGroup.add(chunkBox(cx, cz, y0 - 2, y1 + 3, 0xef5a4b, 0.6));
      }
    }
    drawProof();
    request();
  }
  function drawProof() {
    for (const c of [...proofGroup.children]) {
      proofGroup.remove(c);
      if (c === placedMesh) { c.geometry.dispose(); placedMesh = null; continue; }
      c.geometry?.dispose(); c.material.map?.dispose(); c.material.dispose();
    }
    proofGroup.position.set(0, 0, 0);
    drawPlaced();
    const d = proofId && (basesData?.detections || []).find((x) => x.id === proofId);
    if (!d || d.world !== dim) return;
    const box = new THREE.BoxGeometry(1.08, 1.08, 1.08), edges = new THREE.EdgesGeometry(box);
    const labelled = new Set();
    for (const [x, y, z, name] of d.spots || []) {
      const color = SPOT_COLORS[name] ?? 0xf2f6f0;
      const fill = new THREE.Mesh(box.clone(), new THREE.MeshBasicMaterial({ color, transparent: true, opacity: 0.38, depthTest: false }));
      const edge = new THREE.LineSegments(edges.clone(), new THREE.LineBasicMaterial({ color, depthTest: false }));
      for (const m of [fill, edge]) { m.position.set(x + 0.5 - off.x, y + 0.5 - off.y, z + 0.5 - off.z); m.renderOrder = 9; proofGroup.add(m); }
      if (!labelled.has(name) && labelled.size < 10) { // one tag per kind of block, so the picture stays readable
        labelled.add(name);
        const tag = nameSprite(SPOT_NAMES[name] || name.toLowerCase().replace(/_/g, " "), `#${color.toString(16).padStart(6, "0")}`);
        tag.scale.set(5, 1.25, 1);
        tag.position.set(x + 0.5 - off.x, y + 2.3 - off.y, z + 0.5 - off.z);
        proofGroup.add(tag);
      }
    }
    box.dispose(); edges.dispose();
    request();
  }
  function enterDim(next, box) {
    if (next === dim && (next === "world" || (dimBox && box && dimBox.x === box.x && dimBox.z === box.z))) return false;
    dim = next; dimBox = box;
    scene.background.set(DIM_SKY[dim] || SKY);
    scene.fog.color.set(DIM_SKY[dim] || SKY);
    if (world) { scene.remove(world.group); disposeObject(world.group); world = null; }
    clipPlane.constant = 1e6;
    pending = []; patching.length = 0; batch = { events: [], list: [], keys: new Map() };
    applyXray();
    return true;
  }

  return {
    get active() { return active; },
    /** Shows the 3D view looking at the 2D map's centre; {scale}: pixels per block of the 2D view. */
    show({ cx, cz, scale, width }) {
      active = true; canvas.style.display = "block";
      enterDim("world", null);
      size();
      const dist = Math.min(600, Math.max(30, (width / scale) / 1.5));
      // a world that is still loaded keeps its origin: moving `off` without its meshes put them out of place
      if (!world || world.server !== server) off = { x: Math.round(cx), y: 0, z: Math.round(cz) };
      const gy = (world && world.dim === "world" ? world.core.groundBelow(cx, level != null ? level + 1 : 400, cz) : null) ?? (level ?? 70);
      controls.target.set(cx - off.x, gy - off.y, cz - off.z);
      camera.position.set(cx - off.x + dist * 0.35, gy - off.y + dist * 0.62, cz - off.z + dist * 0.7);
      controls.update(); fitFog();
      if (!world || world.server !== server) {
        if (world) { scene.remove(world.group); disposeObject(world.group); world = null; }
        loadWorld(cx, cz, true);
      }
      request();
    },
    /** Hides it and tells where the camera looked, so the 2D map can take over. */
    hide(width) {
      active = false; canvas.style.display = "none";
      const t = worldTarget(), dist = camera.position.distanceTo(controls.target);
      return { cx: t.x, cz: t.z, scale: Math.min(24, Math.max(1 / 24, width / (dist * 1.5))) };
    },
    center() { const t = worldTarget(); return { x: t.x, z: t.z }; },
    zoom(f) {
      const v = camera.position.clone().sub(controls.target).multiplyScalar(1 / f);
      camera.position.copy(controls.target).add(v); controls.update(); request();
    },
    setPlayers, addBlocks,
    /** The claims and detections from /api/claims, drawn as chunk boxes. */
    setBases(data) { basesData = data; drawBases(); },
    /** Back to the overworld after looking at a Nether or End base. */
    showOverworld() {
      if (dim === "world") return;
      const t = worldTarget();
      enterDim("world", null);
      loadWorld(t.x, t.z, true);
    },
    /** Looks at a detected base and shows the proof: its important blocks highlighted through the ground and, in
     * the overworld, the level cut just above the floor that holds them (proofLevel). Returns the level set (null:
     * everything); a Nether or End base is a box of its dimension cut off just above it. */
    openBase(d) {
      const spots = d.spots || [];
      const mid = (i) => spots.reduce((a, s) => a + s[i], 0) / spots.length;
      const [x, y, z] = spots.length ? [mid(0), mid(1), mid(2)] : d.center || [0, 64, 0];
      const [lo, hi] = d.yRange || [y - 6, y + 6];
      proofId = d.id;
      const reach = Math.max(40, Math.min(140, 26 * Math.sqrt(baseChunks(d).length) + 20));
      if (d.world === "world") {
        level = proofLevel(d);
        if (level != null) level = Math.max(LEVEL_MIN, Math.min(LEVEL_MAX, level));
        clipPlane.constant = level == null ? 1e6 : level + CUT_ABOVE - off.y;
        followTarget = null;
        if (dim !== "world") enterDim("world", null);
        // look down at the cut from the south-east, close enough to see the blocks
        const ty = level != null ? Math.min(level, y + 1) : y;
        off = world ? off : { x: Math.round(x), y: 0, z: Math.round(z) };
        controls.target.set(x - off.x, ty - off.y, z - off.z);
        camera.position.set(x - off.x + reach * 0.45, ty - off.y + reach * 0.8, z - off.z + reach * 0.6);
        controls.update(); fitFog();
        loadWorld(x, z, true);
        drawProof();
        request();
        return level;
      }
      const box = { x, z, y0: lo - 12, y1: hi + 4 };
      enterDim(d.world, box);
      followTarget = null;
      off = { x: Math.round(x), y: 0, z: Math.round(z) };
      controls.target.set(x - off.x, y, z - off.z);
      camera.position.set(x - off.x + 28, hi + 34, z - off.z + 48);
      controls.update(); fitFog();
      onStatus?.(`3D · ${DIM_NAME[d.world] || d.world}-basis laden…`);
      loadWorld(x, z, true);
      drawProof();
      request();
      return null;
    },
    follow(id) { followTarget = id; request(); },
    /** See-through on or off: the world as glass, the open base's placed blocks solid (setPlaced). */
    setXray(on) { xray = !!on; applyXray(); return xray; },
    get xray() { return xray; },
    /** The blocks the owners of base id placed: {names, colors, blocks: [[x, y, z, name index]]}. */
    setPlaced(id, data) { placed = data ? { id, ...data } : null; drawProof(); applyXray(); },
    /** The level on show: y is its top block (null: everything). final = false only moves the cut, a quick preview
     * while dragging; final = true loads that level: the blocks from y down, nothing above them. */
    setLevel(y, final = true) {
      const v = y == null ? null : Math.max(LEVEL_MIN, Math.min(LEVEL_MAX, Math.round(y)));
      clipPlane.constant = v == null || dim !== "world" ? 1e6 : v + CUT_ABOVE - off.y;
      if (final) level = v;
      request();
      return v;
    },
    get level() { return level; },
    /** The highest block under the camera's centre (a level starts there), or null before the world is in. */
    groundY() {
      const t = worldTarget();
      const g = world && world.dim === "world" && world.level == null ? world.core.groundBelow(t.x, 400, t.z) : null;
      return g == null ? null : Math.ceil(g) - 1;
    },
    focus(x, z, dist = 60) {
      followTarget = null;
      const y = world ? (world.core.groundBelow(x, level != null ? level + 1 : 400, z) ?? 70) : 70;
      const dx = x - off.x - controls.target.x, dy = y - off.y - controls.target.y, dz = z - off.z - controls.target.z;
      controls.target.x += dx; controls.target.y += dy; controls.target.z += dz;
      camera.position.x += dx; camera.position.y += dy; camera.position.z += dz;
      const v = camera.position.clone().sub(controls.target);
      if (v.length() > dist * 1.6) camera.position.copy(controls.target).add(v.setLength(dist));
      request();
    },
    refresh() { /* terrain is fetched around the camera: nothing to do when the region list changes */ },
    reset(next) { // another server: drop its world, pins and effects
      server = next;
      enterDim("world", null);
      if (world) { scene.remove(world.group); disposeObject(world.group); world = null; }
      for (const pin of pins.values()) scene.remove(pin.group, pin.trail);
      pins.clear(); pending = []; patching.length = 0; batch = { events: [], list: [], keys: new Map() };
      level = null;
      for (const b of beams) dropBeam(b);
      beams.length = 0;
      if (active) { off = { x: 0, y: 0, z: 0 }; controls.target.set(0, 70, 0); camera.position.set(140, 160, 260); loadWorld(0, 0, true); }
    },
    destroy() {
      destroyed = true; active = false; ro.disconnect(); cancelAnimationFrame(raf); clearTimeout(flushTimer);
      if (world) disposeObject(world.group);
      pool?.destroy();
      mats.forEach((m) => m.dispose());
      controls.dispose(); renderer.dispose(); canvas.remove();
    },
  };
}
