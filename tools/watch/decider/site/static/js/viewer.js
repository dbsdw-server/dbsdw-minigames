// The 3D replay of a case: the real blocks around the player, the recorded movement, Vulcan's flags, setbacks
// and hits on one timeline. three.js (vendored), OrbitControls for mouse and touch. Renders only when something
// changed and only while visible.
import * as THREE from "../vendor/three.module.min.js";
import { OrbitControls } from "../vendor/OrbitControls.js";
import { KIND, decode, style } from "./blocks.js";
import { buildFar, buildNear, loadAtlas, makeMaterials } from "./world3d.js";
import { ICONS, btn, categoryOf, clock, fixed, h, svg } from "./ui.js";

const T = 0, X = 1, Y = 2, Z = 3, YAW = 4, PITCH = 5, VY = 7, GROUND = 9, ATTACK = 11, TDX = 12, TDY = 13, TDZ = 14;
const SPEEDS = [0.25, 0.5, 1, 2];
const COLORS = { movement: 0x7fb6ea, combat: 0xef7f6c, setback: 0xf2b544, hit: 0xef7f6c, path: 0x9aab9f };
const CAMS = [["follow", "Volgen"], ["free", "Vrij"], ["eyes", "Ogen"], ["top", "Boven"]];
const EYE = 1.62;
const SKY = 0x9db8cf;

export function mountReplay(host, data, opts = {}) {
  const ticks = data.ticks || [];
  if (!ticks.length) {
    host.append(h("div", { class: "empty" }, h("strong", {}, "Geen opname"), "Deze case heeft geen bewegingen."));
    return { destroy() {}, setActive() {} };
  }
  const t0 = ticks[0][T], duration = Math.max(1, ticks[ticks.length - 1][T] - t0);
  const times = ticks.map((r) => r[T] - t0);
  // Everything is drawn relative to the first sample, so big world coordinates keep float precision.
  const ox = Math.floor(ticks[0][X]), oy = Math.floor(ticks[0][Y]), oz = Math.floor(ticks[0][Z]);
  const P = (x, y, z) => new THREE.Vector3(x - ox, y - oy, z - oz);
  const events = data.events || [];
  const flags = events.filter((e) => e.type === "flag");
  const maxAllowed = (i) => {
    let best = null, bd = Infinity;
    for (const f of flags) if (typeof f.max_speed === "number") { const d = Math.abs(f.tick - i); if (d < bd) { bd = d; best = f.max_speed; } }
    return best;
  };

  // ------------------------------------------------------------------ DOM
  const canvasHost = h("div", { class: "replay-stage", tabindex: "0", "aria-label": "3D-replay. Sleep om te draaien, knijp of scroll om te zoomen. Spatie speelt af." });
  const labels = h("div", { class: "replay-labels" });
  const readout = h("div", { class: "hud readout", "aria-live": "off" });
  const camBar = h("div", { class: "hud cam", role: "group", "aria-label": "Camera" });
  const layersBtn = btn("", { kind: "icon ghost", icon: "layers", aria: "Lagen", title: "Lagen en weergave", onclick: () => layersPanel.classList.toggle("open") });
  const fullBtn = btn("", { kind: "icon ghost", icon: "full", aria: "Volledig scherm (F)", title: "Volledig scherm (F)", onclick: () => setFull(!full) });
  const top = h("div", { class: "replay-top" }, camBar, h("div", { class: "hud cam tools" }, layersBtn, fullBtn));
  const layersPanel = h("div", { class: "hud layers" });
  const note = h("div", { class: "replay-note" });
  canvasHost.append(labels, readout, top, layersPanel, note);

  const playBtn = btn("", { kind: "play", icon: "play", aria: "Afspelen (spatie)", onclick: () => toggle() });
  const backBtn = btn("", { kind: "icon ghost", icon: "back", aria: "Vorige tick (←)", title: "Vorige tick (←), shift: 1 s", onclick: () => step(-1) });
  const fwdBtn = btn("", { kind: "icon ghost", icon: "fwd", aria: "Volgende tick (→)", title: "Volgende tick (→), shift: 1 s", onclick: () => step(1) });
  const timeEl = h("span", { class: "time" });
  const speedBar = h("div", { class: "speed", role: "group", "aria-label": "Snelheid" });
  const clipBtn = btn("Clipmoment", { kind: "ghost", title: "Naar het stuk dat in de video staat", onclick: () => { seek(times[Math.min(win.start, ticks.length - 1)]); } });
  const shareBtn = opts.onShare ? btn("", { kind: "icon ghost", icon: "link", aria: "Link naar dit moment kopiëren", title: "Link naar dit moment kopiëren", onclick: () => opts.onShare(current) }) : null;
  const lanesCanvas = h("canvas", { "aria-hidden": "true" });
  const lanes = h("div", { class: "lanes", role: "slider", tabindex: "0", "aria-label": "Tijdlijn", "aria-valuemin": "0", "aria-valuemax": String(Math.round(duration / 100) / 10) }, lanesCanvas);
  const legend = h("div", { class: "lane-legend" },
    ...[["#7fb6ea", "movement-flag"], ["#ef7f6c", "combat-flag"], ["#f2b544", "setback"], ["#b48ef0", "pakket-burst"], ["#ffffff", "hit"], ["#3d5446", "clip in de video"]].map(([c, l]) => { const i = h("i"); i.style.background = c; return h("span", {}, i, l); }));
  const transport = h("div", { class: "transport" },
    h("div", { class: "transport-row" }, backBtn, playBtn, fwdBtn, timeEl, h("span", { class: "spacer" }), speedBar, shareBtn, clipBtn), lanes, legend);
  const root = h("div", { class: "replay" }, canvasHost, transport);

  const eventList = h("ul", { class: "rows event-list" });
  const eventsPanel = h("section", { class: "panel" }, h("h2", {}, "Gebeurtenissen", h("small", {}, `${flags.length} flags · ${events.filter((e) => e.type === "setback").length} setbacks · ${events.filter((e) => e.type === "hit").length} hits`)), eventList);
  host.append(root, eventsPanel);

  // ------------------------------------------------------------------ three.js
  const renderer = new THREE.WebGLRenderer({ antialias: true, powerPreference: "high-performance" });
  renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
  renderer.localClippingEnabled = true;
  renderer.outputColorSpace = THREE.SRGBColorSpace;
  canvasHost.prepend(renderer.domElement);
  const scene = new THREE.Scene();
  scene.background = new THREE.Color(0x0e1411);
  scene.fog = new THREE.Fog(0x0e1411, 70, 160);
  const camera = new THREE.PerspectiveCamera(60, 1, 0.05, 400);
  scene.add(new THREE.HemisphereLight(0xdfeaff, 0x3a3226, 1.25));
  const sun = new THREE.DirectionalLight(0xffffff, 1.6);
  sun.position.set(0.45, 1, 0.3);
  scene.add(sun);
  const controls = new OrbitControls(camera, renderer.domElement);
  controls.enableDamping = true;
  controls.dampingFactor = 0.12;
  controls.screenSpacePanning = true;
  controls.minDistance = 1.5;
  controls.maxDistance = 140;
  controls.maxPolarAngle = Math.PI * 0.98;
  controls.touches = { ONE: THREE.TOUCH.ROTATE, TWO: THREE.TOUCH.DOLLY_PAN };

  const clipPlane = new THREE.Plane(new THREE.Vector3(0, -1, 0), 1e6);
  const blockMats = [];
  let worldGroup = null, blockInfo = null, grid = null;
  if (data.blocks && data.blocks.rle) {
    const built = buildWorld(data.blocks, P, clipPlane, blockMats);
    worldGroup = built.group;
    blockInfo = built;
    scene.add(worldGroup);
  } else {
    const minY = Math.min(...ticks.map((r) => r[Y]));
    grid = new THREE.GridHelper(80, 80, 0x3d5446, 0x26342c);
    grid.position.set(0, Math.floor(minY) - oy, 0);
    scene.add(grid);
    note.textContent = "Deze case is van voor de blok-opname: alleen het pad, op een raster.";
  }

  // path, coloured by speed against what is allowed
  // the ticks are what the server saw; data.lag.smooth has the same ticks with lag freezes smoothed out
  // (clips.smooth_lag), offered as a toggle: a freeze can be network lag but also Blink/FakeLag/Timer
  const rawSpeeds = data.speeds || ticks.map(() => 0);
  const lag = data.lag || { smooth: [], speeds: null };
  let speeds = rawSpeeds, smoothShown = false;
  const pathPositions = new Float32Array(ticks.length * 3), pathColors = new Float32Array(ticks.length * 3);
  const sbTicks = new Set(events.filter((e) => e.type === "setback").map((e) => e.tick));
  function fillPath() {
    ticks.forEach((r, i) => {
      const v = P(r[X], r[Y] + 0.05, r[Z]);
      pathPositions.set([v.x, v.y, v.z], i * 3);
      const allowed = maxAllowed(i) || 0.62;
      const f = speeds[i] / allowed;
      const c = new THREE.Color(f > 1.15 ? 0xe5544b : f > 0.9 ? 0xf2b544 : 0x6cc08b);
      pathColors.set([c.r, c.g, c.b], i * 3);
    });
  }
  fillPath();
  function showSmooth(on) {
    if (on === smoothShown) return;
    smoothShown = on;
    for (const e of lag.smooth) { // swap the smoothed and the raw values in place
      const r = ticks[e[0]];
      if (!r) continue;
      [r[X], e[1]] = [e[1], r[X]]; [r[Y], e[2]] = [e[2], r[Y]]; [r[Z], e[3]] = [e[3], r[Z]];
      [r[YAW], e[4]] = [e[4], r[YAW]]; [r[PITCH], e[5]] = [e[5], r[PITCH]];
    }
    speeds = on && lag.speeds ? lag.speeds : rawSpeeds;
    fillPath();
    pathGeo.attributes.position.needsUpdate = true;
    pathGeo.attributes.color.needsUpdate = true;
    update(); drawLanes(); kick();
  }
  const pathGeo = new THREE.BufferGeometry();
  pathGeo.setAttribute("position", new THREE.BufferAttribute(pathPositions, 3));
  pathGeo.setAttribute("color", new THREE.BufferAttribute(pathColors, 3));
  const futurePath = new THREE.Line(pathGeo, new THREE.LineBasicMaterial({ vertexColors: true, transparent: true, opacity: 0.28, depthTest: false }));
  const pastPath = new THREE.Line(pathGeo, new THREE.LineBasicMaterial({ vertexColors: true, depthTest: false }));
  futurePath.renderOrder = pastPath.renderOrder = 5;
  scene.add(futurePath, pastPath);

  // player figure
  const player = buildPlayer();
  scene.add(player.group);
  const dropLine = new THREE.Line(new THREE.BufferGeometry().setFromPoints([new THREE.Vector3(), new THREE.Vector3()]),
    new THREE.LineDashedMaterial({ color: 0xf2b544, dashSize: 0.25, gapSize: 0.15, depthTest: false, transparent: true }));
  dropLine.renderOrder = 6;
  const shadow = new THREE.Mesh(new THREE.CircleGeometry(0.42, 24), new THREE.MeshBasicMaterial({ color: 0x000000, transparent: true, opacity: 0.45, depthWrite: false }));
  shadow.rotation.x = -Math.PI / 2;
  scene.add(dropLine, shadow);
  const lookLine = new THREE.Line(new THREE.BufferGeometry().setFromPoints([new THREE.Vector3(), new THREE.Vector3(0, 0, 4)]),
    new THREE.LineBasicMaterial({ color: 0xffffff, transparent: true, opacity: 0.55 }));
  player.head.add(lookLine);
  lookLine.position.set(0, 0, 0.26);

  // setbacks: amber arrows from where the player was to where Vulcan put them
  const setbackGroup = new THREE.Group();
  const setbackObjs = [];
  for (const e of events.filter((x) => x.type === "setback")) {
    const a = P(...e.from), b = P(...e.to);
    a.y += 0.9; b.y += 0.9;
    const dir = b.clone().sub(a);
    const len = Math.max(0.3, dir.length());
    const arrow = new THREE.ArrowHelper(dir.normalize(), a, len, COLORS.setback, Math.min(0.6, len * 0.35), Math.min(0.35, len * 0.2));
    arrow.line.material.depthTest = false; arrow.cone.material.depthTest = false;
    arrow.renderOrder = 7;
    const ghost = player.ghost();
    ghost.position.copy(P(...e.from));
    setbackGroup.add(arrow, ghost);
    setbackObjs.push({ e, arrow, ghost });
  }
  scene.add(setbackGroup);

  // hits: a line from the eyes to the target, and a ghost box where the target stood
  const hitGroup = new THREE.Group();
  const hitObjs = [];
  for (const e of events.filter((x) => x.type === "hit")) {
    const r = ticks[e.tick];
    const eye = P(r[X], r[Y] + EYE, r[Z]);
    const target = eye.clone().add(new THREE.Vector3(r[TDX], r[TDY], r[TDZ]));
    const line = new THREE.Line(new THREE.BufferGeometry().setFromPoints([eye, target]), new THREE.LineBasicMaterial({ color: COLORS.hit, depthTest: false, transparent: true }));
    line.renderOrder = 7;
    const box = new THREE.Mesh(new THREE.BoxGeometry(0.6, 1.8, 0.6), new THREE.MeshBasicMaterial({ color: COLORS.hit, wireframe: true, transparent: true }));
    box.position.copy(target).add(new THREE.Vector3(0, -0.6, 0));
    hitGroup.add(line, box);
    hitObjs.push({ e, line, box });
  }
  scene.add(hitGroup);

  // flags: a ring on the path where each flag happened
  const flagGroup = new THREE.Group();
  const flagObjs = [];
  const ringGeo = new THREE.RingGeometry(0.35, 0.5, 24);
  for (const e of flags) {
    const r = ticks[e.tick];
    const ring = new THREE.Mesh(ringGeo, new THREE.MeshBasicMaterial({ color: COLORS[categoryOf(e.check, e.category)], side: THREE.DoubleSide, transparent: true, depthTest: false }));
    ring.rotation.x = -Math.PI / 2;
    ring.position.copy(P(r[X], r[Y] + 0.06, r[Z]));
    ring.renderOrder = 8;
    flagGroup.add(ring);
    flagObjs.push({ e, ring });
  }
  scene.add(flagGroup);

  // ------------------------------------------------------------------ state
  const win = data.window || { start: 0, end: ticks.length };
  let current = typeof opts.start === "number" ? Math.max(0, Math.min(duration, opts.start)) : (times[Math.min(win.start, ticks.length - 1)] || 0);
  let playing = false, speed = 1, cam = "follow", full = false, active = true, visible = true, dirty = true;
  let raf = 0, last = 0, lastTarget = null, destroyed = false, farRadius = 0;
  // with the far terrain the fog follows the camera's distance, so zooming out shows the whole area
  function fitFog() {
    if (!farRadius) return;
    const d = camera.position.distanceTo(controls.target);
    scene.fog.near = Math.max(160, d * 0.8);
    scene.fog.far = d + farRadius * 1.1;
  }
  const layers = { path: true, flags: true, setbacks: true, hits: true, look: true, labels: true };

  // layer toggles, slice and world opacity
  const layerDefs = [["path", "Pad (kleur = snelheid)"], ["flags", "Flags"], ["setbacks", "Setbacks"], ["hits", "Hits"], ["look", "Kijkrichting"], ["labels", "Labels"]];
  for (const [k, l] of layerDefs) {
    const cb = h("input", { type: "checkbox", checked: true, onchange: (e) => { layers[k] = e.target.checked; applyLayers(); } });
    layersPanel.append(h("label", {}, l, cb));
  }
  if (lag.smooth.length) {
    const cb = h("input", { type: "checkbox", onchange: (e) => showSmooth(e.target.checked) });
    layersPanel.append(h("label", { title: `${lag.smooth.length} ticks stil en dan een inhaalsprong. Kan lag zijn, maar ook Blink, FakeLag of Timer: daarom staat dit standaard uit.` }, "Lag gladstrijken", cb));
  }
  const worldControls = h("div", { class: "world-controls" });
  layersPanel.append(worldControls);
  function setupWorldControls(extra) {
    worldControls.replaceChildren();
    if (!worldGroup) return;
    clipPlane.constant = 1e6;
    const maxCut = blockInfo.maxY - oy + 1, minCut = blockInfo.minY - oy;
    const cut = h("input", { type: "range", min: String(minCut), max: String(maxCut), step: "1", "aria-label": "Snijhoogte" });
    cut.value = String(maxCut);
    cut.addEventListener("input", () => { const v = Number(cut.value); clipPlane.constant = v >= maxCut ? 1e6 : v; dirty = true; kick(); });
    const ghost = h("input", { type: "range", min: "0.1", max: "1", step: "0.05", "aria-label": "Doorzichtigheid wereld" });
    ghost.value = "1";
    ghost.addEventListener("input", () => {
      const v = Number(ghost.value);
      for (const m of blockMats) { m.transparent = v < 1 || m.userData.baseTransparent; m.opacity = Math.min(m.userData.baseOpacity, v); m.depthWrite = v >= 1 && !m.userData.baseTransparent; m.needsUpdate = true; }
      dirty = true; kick();
    });
    worldControls.append(h("label", {}, "Snijden (bovenkant)"), cut, h("label", {}, "Wereld zichtbaar"), ghost);
    if (extra) worldControls.append(h("p", { class: "faint small" }, extra));
  }
  setupWorldControls();

  // The full world (real textures, levels of detail, terrain out to 1 km) loads after the first picture.
  function disposeGroup(g) {
    g.traverse((o) => { if (o.geometry) o.geometry.dispose(); });
  }
  function swapWorld(terrain, atlas) {
    const src = terrain && terrain.near ? terrain.near : data.blocks;
    if (!src || !src.rle) return;
    const mats = [];
    const M = makeMaterials(atlas, clipPlane, mats);
    const off = { x: ox, y: oy, z: oz };
    const near = buildNear(src, off, M, atlas);
    const group = new THREE.Group();
    group.add(near.group);
    let extra = null;
    if (terrain && terrain.levels && terrain.levels.length) {
      group.add(buildFar(terrain, off, M, atlas, near.rect));
      const r = terrain.radius || 1024;
      farRadius = r;
      scene.background.setHex(SKY);
      scene.fog.color.setHex(SKY);
      fitFog();
      camera.far = r * 3; camera.updateProjectionMatrix();
      controls.maxDistance = Math.min(900, r);
      extra = `Omgeving tot ${r} blokken uit de laatste wereldopslag; de blokken dicht bij de speler zijn van het moment van de case.`;
    }
    if (worldGroup) { scene.remove(worldGroup); disposeGroup(worldGroup); }
    if (grid) { scene.remove(grid); grid.geometry.dispose(); grid = null; }
    for (const m of blockMats) m.dispose();
    blockMats.length = 0;
    blockMats.push(...mats);
    worldGroup = group;
    blockInfo = near;
    scene.add(group);
    if (note.dataset.loading) { note.textContent = ""; delete note.dataset.loading; }
    setupWorldControls(extra);
    update();
    dirty = true; kick();
  }
  if (opts.terrain || data.blocks) {
    if (!data.blocks) { note.textContent = "Wereld laden…"; note.dataset.loading = "1"; }
    Promise.all([opts.terrain ? opts.terrain.catch(() => null) : null, loadAtlas()]).then(([terrain, atlas]) => {
      if (destroyed) return;
      if (terrain || atlas) swapWorld(terrain, atlas);
      else if (note.dataset.loading) { note.textContent = "Deze case is van voor de blok-opname: alleen het pad, op een raster."; delete note.dataset.loading; }
    }).catch((e) => console.warn("world", e));
  }
  function applyLayers() {
    futurePath.visible = pastPath.visible = layers.path;
    flagGroup.visible = layers.flags;
    setbackGroup.visible = layers.setbacks;
    hitGroup.visible = layers.hits;
    lookLine.visible = layers.look;
    labels.hidden = !layers.labels;
    dirty = true;
  }

  for (const [k, l] of CAMS) camBar.append(h("button", { type: "button", "aria-pressed": String(k === cam), title: `${l} (${CAMS.findIndex((c) => c[0] === k) + 1})`, onclick: () => setCam(k) }, l));
  for (const s of SPEEDS) speedBar.append(h("button", { type: "button", "aria-pressed": String(s === speed), onclick: () => setSpeed(s) }, `${String(s).replace(".", ",")}×`));

  // ------------------------------------------------------------------ playback
  function indexAt(t) {
    let lo = 0, hi = times.length - 1;
    while (lo < hi) { const mid = (lo + hi + 1) >> 1; if (times[mid] <= t) lo = mid; else hi = mid - 1; }
    return lo;
  }
  function sampleAt(t) {
    const i = indexAt(t), j = Math.min(i + 1, ticks.length - 1);
    const a = ticks[i], b = ticks[j];
    const span = times[j] - times[i];
    // no smoothing across a setback: the jump is the point
    const f = span > 0 && !sbTicks.has(j) ? Math.min(1, Math.max(0, (t - times[i]) / span)) : 0;
    const lerp = (k) => a[k] + (b[k] - a[k]) * f;
    let dyaw = ((b[YAW] - a[YAW]) % 360 + 540) % 360 - 180;
    return { i, x: lerp(X), y: lerp(Y), z: lerp(Z), yaw: a[YAW] + dyaw * f, pitch: lerp(PITCH), row: a };
  }

  function seek(t) {
    current = Math.max(0, Math.min(duration, t));
    dirty = true;
    update();
  }
  function step(dir, big = false) {
    playing = false; syncPlay();
    if (big) return seek(current + dir * 1000);
    const i = indexAt(current);
    seek(times[Math.max(0, Math.min(ticks.length - 1, i + dir))]);
  }
  function toggle() {
    if (!playing && current >= duration) current = 0;
    playing = !playing;
    last = performance.now();
    syncPlay();
    kick();
  }
  function syncPlay() {
    playBtn.replaceChildren(svg(ICONS[playing ? "pause" : "play"]));
    playBtn.setAttribute("aria-label", playing ? "Pauze (spatie)" : "Afspelen (spatie)");
  }
  function setSpeed(s) {
    speed = s;
    speedBar.querySelectorAll("button").forEach((b, k) => b.setAttribute("aria-pressed", String(SPEEDS[k] === s)));
  }
  function setCam(k) {
    cam = k;
    camBar.querySelectorAll("button").forEach((b, n) => b.setAttribute("aria-pressed", String(CAMS[n][0] === k)));
    controls.enabled = k !== "eyes";
    player.group.visible = k !== "eyes";
    shadow.material.visible = dropLine.material.visible = k !== "eyes";
    const s = sampleAt(current), at = P(s.x, s.y + 1, s.z);
    if (k === "top") { camera.position.copy(at).add(new THREE.Vector3(0.01, 28, 0.01)); controls.target.copy(at); }
    if (k === "follow" || k === "free") {
      if (k === "follow" && camera.position.distanceTo(at) > 40) camera.position.copy(at).add(new THREE.Vector3(-7, 5, -7));
      controls.target.copy(at);
    }
    lastTarget = at.clone();
    dirty = true;
  }
  function setFull(on) {
    full = on;
    root.classList.toggle("full", on);
    fullBtn.replaceChildren(svg(ICONS[on ? "unfull" : "full"]));
    document.body.style.overflow = on ? "hidden" : "";
    if (opts.onFull) opts.onFull(on);
    resize();
  }

  // ------------------------------------------------------------------ per-frame update
  const tmpV = new THREE.Vector3();
  function update() {
    const s = sampleAt(current);
    const pos = P(s.x, s.y, s.z);
    player.group.position.copy(pos);
    player.group.rotation.y = -THREE.MathUtils.degToRad(s.yaw);
    player.head.rotation.x = THREE.MathUtils.degToRad(s.pitch);
    const r = s.row;
    player.arm.rotation.x = r[ATTACK] || r[10] ? -1.2 : 0;
    pastPath.geometry.setDrawRange(0, s.i + 1);

    // height above the ground under the player (from the snapshot)
    const ground = blockInfo ? blockInfo.groundBelow(s.x, s.y, s.z) : null;
    const air = ground === null ? null : s.y - ground;
    if (ground !== null) {
      shadow.visible = true;
      shadow.position.set(pos.x, ground - oy + 0.02, pos.z);
      shadow.material.opacity = Math.max(0.12, 0.5 - air * 0.06);
      const showDrop = air > 1.3;
      dropLine.visible = showDrop;
      if (showDrop) {
        dropLine.geometry.setFromPoints([pos.clone(), new THREE.Vector3(pos.x, ground - oy, pos.z)]);
        dropLine.computeLineDistances();
      }
    } else { shadow.visible = false; dropLine.visible = false; }

    // events near now light up
    for (const o of flagObjs) { const d = (current - (o.e.t - t0)); const on = d >= -50 && d < 1500; o.ring.material.opacity = on ? 1 : 0.35; o.ring.scale.setScalar(on ? 1 + Math.max(0, 1 - d / 400) * 0.8 : 0.8); }
    for (const o of setbackObjs) { const d = current - (o.e.t - t0); const on = d >= -200 && d < 2500; o.arrow.visible = on || !playing; o.ghost.visible = on; }
    for (const o of hitObjs) { const d = current - (o.e.t - t0); const on = d >= -50 && d < 900; o.line.material.opacity = on ? 1 : 0.18; o.box.visible = on; }

    // camera
    const target = P(s.x, s.y + 1, s.z);
    if (cam === "follow" || cam === "top") {
      if (lastTarget) camera.position.add(tmpV.copy(target).sub(lastTarget));
      controls.target.copy(target);
    } else if (cam === "eyes") {
      const eye = P(s.x, s.y + EYE, s.z);
      camera.position.copy(eye);
      const yaw = THREE.MathUtils.degToRad(s.yaw), pitch = THREE.MathUtils.degToRad(s.pitch);
      camera.lookAt(eye.x - Math.sin(yaw) * Math.cos(pitch), eye.y - Math.sin(pitch), eye.z + Math.cos(yaw) * Math.cos(pitch));
    }
    lastTarget = target;

    // readout
    const sp = speeds[s.i] || 0, allowed = maxAllowed(s.i);
    const lastFlag = [...flags].reverse().find((f) => f.t - t0 <= current + 50);
    const near = lastFlag && current - (lastFlag.t - t0) < 3000;
    // the fourth value marks rows left out on a phone, where the stage is small
    const rows = [
      ["snelheid", `${fixed(sp, 2)} b/t`, allowed && sp > allowed * 1.15 ? "over" : ""],
      ["toegestaan", allowed ? `${fixed(allowed, 2)} b/t` : "–", "", true],
      ["verticaal", `${fixed(r[VY], 2)}`, "", true],
      ["grond", r[GROUND] ? "ja" : "nee", r[GROUND] ? "ok" : "", true],
    ];
    if (air !== null) rows.push(["boven grond", `${fixed(Math.max(0, air), 1)} m`, air > 3 && !r[GROUND] ? "over" : ""]);
    rows.push(["flag", near ? `${lastFlag.check} (VL ${lastFlag.vl ?? "?"})` : "–", near ? "over" : ""]);
    readout.replaceChildren(...rows.flatMap(([k, v, c, phone]) => [h("span", { class: phone ? "hide-s" : "" }, k), h("b", { class: (c || "") + (phone ? " hide-s" : "") }, v)]));

    const sec = (ms) => `${Math.floor(ms / 60000)}:${String(Math.floor((ms % 60000) / 1000)).padStart(2, "0")},${Math.floor((ms % 1000) / 100)}`;
    timeEl.replaceChildren(sec(current), h("small", {}, ` / ${sec(duration)} · ${clock(t0 + current)}`));
    lanes.setAttribute("aria-valuenow", String(Math.round(current / 100) / 10));
    lanes.setAttribute("aria-valuetext", sec(current));
    drawLanes();
    syncEventList();
    dirty = true;
  }

  // ------------------------------------------------------------------ labels (HTML over the canvas)
  const nameTag = h("div", { class: "tag name" }, data.player || "");
  labels.append(nameTag);
  const flagTags = flagObjs.map((o) => { const t = h("div", { class: "tag flag " + categoryOf(o.e.check, o.e.category) }, `${o.e.check} · VL ${o.e.vl ?? "?"}`); t.hidden = true; labels.append(t); return t; });
  const sbTags = setbackObjs.map((o) => { const t = h("div", { class: "tag setback" }, `setback ${fixed(o.e.distance, 1)} m`); t.hidden = true; labels.append(t); return t; });
  function placeLabels() {
    if (!layers.labels) return;
    const w = canvasHost.clientWidth, hgt = canvasHost.clientHeight;
    const shown = []; // [el, x, y] in screen pixels; stacked afterwards so tags never sit on top of each other
    const place = (el, v) => {
      const p = v.clone().project(camera);
      const on = p.z < 1 && p.x > -1.1 && p.x < 1.1 && p.y > -1.1 && p.y < 1.1;
      el.hidden = !on;
      if (on) shown.push([el, ((p.x + 1) / 2) * w, ((1 - p.y) / 2) * hgt]);
    };
    if (cam !== "eyes") place(nameTag, player.group.position.clone().add(new THREE.Vector3(0, 2.25, 0))); else nameTag.hidden = true;
    // all flags of this moment in one tag: one line per check (newest VL, how many fired), at the newest flag
    const byCheck = new Map();
    let at = -1;
    flagObjs.forEach((o, k) => {
      flagTags[k].hidden = true;
      const d = current - (o.e.t - t0);
      if (!(d >= -50 && d < 1500 && layers.flags)) return;
      const prev = byCheck.get(o.e.check);
      byCheck.delete(o.e.check);
      byCheck.set(o.e.check, { n: (prev ? prev.n : 0) + 1, vl: Math.max(prev ? prev.vl : 0, o.e.vl ?? 0), combat: categoryOf(o.e.check, o.e.category) === "combat" });
      at = k;
    });
    if (at >= 0) {
      const lines = [...byCheck].reverse();
      const t = flagTags[at];
      t.replaceChildren(...lines.slice(0, 3).map(([check, { n, vl }]) => h("div", {}, `${check} · VL ${vl || "?"}${n > 1 ? ` (${n}×)` : ""}`)),
        ...(lines.length > 3 ? [h("div", { class: "more" }, `+${lines.length - 3} meer`)] : []));
      t.className = "tag flag " + (lines.some(([, v]) => v.combat) ? "combat" : "movement");
      place(t, flagObjs[at].ring.position.clone().add(new THREE.Vector3(0, 2.7, 0)));
    }
    let sb = -1;
    setbackObjs.forEach((o, k) => {
      sbTags[k].hidden = true;
      const d = current - (o.e.t - t0);
      if (d >= -200 && d < 2500 && layers.setbacks) sb = k;
    });
    if (sb >= 0) place(sbTags[sb], P(...setbackObjs[sb].e.to).add(new THREE.Vector3(0, 2.1, 0)));
    // push overlapping tags upwards, bottom one first
    shown.sort((a, b) => b[2] - a[2]);
    const placed = [];
    for (const s of shown) {
      const [el, x] = s;
      const tw = el.offsetWidth || 120, th = (el.offsetHeight || 22) + 3;
      let y = s[2];
      for (let moved = true; moved;) {
        moved = false;
        for (const q of placed) {
          if (Math.abs(q.x - x) < (q.w + tw) / 2 && y > q.y - th && y < q.y + q.h) { y = q.y - th; moved = true; }
        }
      }
      const minY = th + 52; // keep clear of the camera bar
      if (y < minY) y = Math.max(minY, ...placed.filter((q) => Math.abs(q.x - x) < (q.w + tw) / 2).map((q) => q.y + th));
      placed.push({ x, y, w: tw, h: th });
      el.style.left = el.style.top = "0";
      el.style.transform = `translate(${x}px, ${y}px) translate(-50%, -100%)`;
    }
  }

  // ------------------------------------------------------------------ timeline lanes
  const LANES = [["speed", 30], ["movement", 14], ["combat", 14], ["setback", 12], ["burst", 10], ["hit", 12]];
  const laneH = LANES.reduce((a, l) => a + l[1] + 3, 0) + 14;
  function drawLanes() {
    const w = lanes.clientWidth || 600, dpr = window.devicePixelRatio || 1;
    if (lanesCanvas.width !== Math.round(w * dpr)) { lanesCanvas.width = Math.round(w * dpr); lanesCanvas.height = Math.round(laneH * dpr); lanesCanvas.style.height = laneH + "px"; }
    const g = lanesCanvas.getContext("2d");
    g.setTransform(dpr, 0, 0, dpr, 0, 0);
    g.clearRect(0, 0, w, laneH);
    const xOf = (ms) => (ms / duration) * (w - 2) + 1;
    // clip window band
    const ws = times[Math.min(win.start, ticks.length - 1)], we = times[Math.min(Math.max(win.end - 1, 0), ticks.length - 1)];
    g.fillStyle = "#26342c";
    g.fillRect(xOf(ws), 0, Math.max(2, xOf(we) - xOf(ws)), laneH - 12);
    let y = 0;
    for (const [name, lh] of LANES) {
      g.fillStyle = "rgba(255,255,255,.03)";
      g.fillRect(0, y, w, lh);
      if (name === "speed") {
        const maxS = Math.max(0.8, ...speeds);
        g.beginPath();
        g.moveTo(xOf(0), y + lh);
        ticks.forEach((r, i) => g.lineTo(xOf(times[i]), y + lh - (speeds[i] / maxS) * (lh - 2)));
        g.lineTo(xOf(duration), y + lh);
        g.closePath();
        g.fillStyle = "rgba(108,192,139,.35)";
        g.fill();
        const allowed = maxAllowed(0) || 0.62;
        g.strokeStyle = "rgba(229,84,75,.7)"; g.setLineDash([3, 3]);
        g.beginPath(); const ay = y + lh - (allowed / maxS) * (lh - 2); g.moveTo(0, ay); g.lineTo(w, ay); g.stroke(); g.setLineDash([]);
      } else {
        for (const e of events) {
          const lane = e.type === "flag" ? categoryOf(e.check, e.category) : e.type;
          if (lane !== name) continue;
          g.fillStyle = name === "movement" ? "#7fb6ea" : name === "combat" ? "#ef7f6c" : name === "setback" ? "#f2b544" : name === "burst" ? "#b48ef0" : "#ffffff";
          g.fillRect(Math.round(xOf(e.t - t0)) - 1, y + 2, 3, lh - 4);
        }
      }
      y += lh + 3;
    }
    // time ticks
    g.fillStyle = "#6d7f73"; g.font = "11px Plex, sans-serif";
    const stepS = duration > 60000 ? 10 : duration > 20000 ? 5 : 2;
    for (let s = 0; s * 1000 <= duration; s += stepS) g.fillText(`${s}s`, Math.min(w - 18, xOf(s * 1000) + 2), laneH - 2);
    // playhead
    const px = Math.round(xOf(current)) + 0.5;
    g.strokeStyle = "#f2b544"; g.lineWidth = 2;
    g.beginPath(); g.moveTo(px, 0); g.lineTo(px, laneH - 12); g.stroke();
    g.fillStyle = "#f2b544"; g.beginPath(); g.moveTo(px - 5, 0); g.lineTo(px + 5, 0); g.lineTo(px, 6); g.fill();
  }
  let scrubbing = false;
  const scrubTo = (ev) => { const r = lanes.getBoundingClientRect(); seek(((ev.clientX - r.left) / r.width) * duration); };
  lanes.addEventListener("pointerdown", (ev) => { scrubbing = true; lanes.setPointerCapture(ev.pointerId); playing = false; syncPlay(); scrubTo(ev); });
  lanes.addEventListener("pointermove", (ev) => { if (scrubbing) scrubTo(ev); });
  lanes.addEventListener("pointerup", () => { scrubbing = false; });
  lanes.addEventListener("pointercancel", () => { scrubbing = false; });
  lanes.addEventListener("keydown", (ev) => { if (ev.key === "ArrowLeft" || ev.key === "ArrowRight") { ev.preventDefault(); step(ev.key === "ArrowLeft" ? -1 : 1, ev.shiftKey); } });

  // ------------------------------------------------------------------ event list
  const listItems = events.map((e) => {
    const off = e.t - t0;
    const what = e.type === "flag" ? h("span", { class: "check " + categoryOf(e.check, e.category) }, `${e.check}`)
      : e.type === "setback" ? h("span", { class: "check other" }, `Setback ${fixed(e.distance, 1)} m`)
        : e.type === "burst" ? h("span", { class: "check other" }, `Pakket-burst ${e.ticks} ticks`)
        : h("span", { class: "check combat" }, `Hit, reach ${fixed(e.reach, 2)}`);
    const detail = e.type === "flag" ? `VL ${e.vl ?? "?"}${e.info ? " · " + e.info : ""}` : e.type === "setback" ? "Vulcan zette de speler terug"
      : e.type === "burst" ? `${e.ticks - 1} ticks geen beweging, dan ${fixed(e.distance, 1)} m in één keer (lag of Blink/FakeLag)` : "";
    const li = h("li", {}, h("a", { tabindex: "0", onclick: () => { playing = false; syncPlay(); seek(Math.max(0, off - 400)); }, onkeydown: (ev) => { if (ev.key === "Enter") ev.target.click(); } },
      h("span", { class: "num" }, `${(off / 1000).toFixed(1).replace(".", ",")}s`), what, h("span", { class: "grow muted" }, detail)));
    eventList.append(li);
    return { li, off };
  });
  if (!events.length) eventList.append(h("li", {}, h("div", { class: "empty" }, "Geen gebeurtenissen in deze opname.")));
  let lastActive = -1;
  function syncEventList() {
    let k = -1;
    for (let n = 0; n < listItems.length; n++) if (listItems[n].off <= current + 50) k = n; else break;
    if (k === lastActive) return;
    if (lastActive >= 0 && listItems[lastActive]) listItems[lastActive].li.classList.remove("active");
    if (k >= 0) listItems[k].li.classList.add("active");
    lastActive = k;
  }

  // ------------------------------------------------------------------ loop, resize, keys
  function resize() {
    const w = canvasHost.clientWidth, hgt = canvasHost.clientHeight;
    if (!w || !hgt) return;
    renderer.setSize(w, hgt, false);
    camera.aspect = w / hgt;
    camera.updateProjectionMatrix();
    drawLanes();
    dirty = true;
    kick();
  }
  let inFrame = false;
  function frame() {
    raf = 0;
    if (!active || !visible) return;
    // performance.now(), not the rAF timestamp: kick() also writes `last`, and the two clocks differ a little
    const now = performance.now();
    inFrame = true;
    if (playing) {
      current += Math.max(0, Math.min(250, now - last)) * speed;
      if (current >= duration) { current = duration; playing = false; syncPlay(); }
      update();
    }
    last = now;
    const moved = controls.enabled ? controls.update() : false;
    if (dirty || moved) {
      fitFog();
      renderer.render(scene, camera);
      placeLabels();
      dirty = false;
    }
    inFrame = false;
    if ((playing || moved) && !raf) raf = requestAnimationFrame(frame);
  }
  function kick() {
    if (raf || inFrame || !active || !visible) return;
    last = performance.now();
    raf = requestAnimationFrame(frame);
  }
  controls.addEventListener("change", () => { dirty = true; kick(); });
  controls.addEventListener("start", () => { if (cam === "top") setCam("free"); });

  function onKey(ev) {
    if (!active || ev.target.closest("input, select, textarea") || ev.metaKey || ev.ctrlKey || ev.altKey) return;
    if (!full && !root.contains(document.activeElement) && document.activeElement !== document.body && document.activeElement !== document.getElementById("main")) return;
    if (ev.key === " ") { ev.preventDefault(); toggle(); }
    else if (ev.key === "ArrowLeft" || ev.key === "ArrowRight") { if (ev.target === lanes) return; ev.preventDefault(); step(ev.key === "ArrowLeft" ? -1 : 1, ev.shiftKey); }
    else if (ev.key >= "1" && ev.key <= "4") setCam(CAMS[Number(ev.key) - 1][0]);
    else if (ev.key === "f" || ev.key === "F") setFull(!full);
    else if (ev.key === "Escape" && full) setFull(false);
    else return;
    kick();
  }
  document.addEventListener("keydown", onKey);
  const ro = new ResizeObserver(resize);
  ro.observe(canvasHost);
  ro.observe(lanes);
  const io = new IntersectionObserver((entries) => { visible = entries[0].isIntersecting; if (visible) { dirty = true; kick(); } });
  io.observe(root);
  const onVis = () => { if (document.visibilityState === "visible") { dirty = true; kick(); } else playing = false; };
  document.addEventListener("visibilitychange", onVis);

  // start: camera behind the player at the clip moment
  const s0 = sampleAt(current);
  const yaw0 = THREE.MathUtils.degToRad(s0.yaw);
  controls.target.copy(P(s0.x, s0.y + 1, s0.z));
  camera.position.copy(controls.target).add(new THREE.Vector3(Math.sin(yaw0) * 7, 4.5, -Math.cos(yaw0) * 7));
  lastTarget = controls.target.clone();
  applyLayers();
  syncPlay();
  update();
  resize();
  if (opts.full) setFull(true);

  return {
    setActive(on) { active = on; if (on) { resize(); kick(); } else { playing = false; syncPlay(); } },
    destroy() {
      destroyed = true;
      cancelAnimationFrame(raf);
      document.removeEventListener("keydown", onKey);
      document.removeEventListener("visibilitychange", onVis);
      ro.disconnect(); io.disconnect();
      controls.dispose();
      scene.traverse((o) => { if (o.geometry) o.geometry.dispose(); if (o.material) [].concat(o.material).forEach((m) => m.dispose()); });
      renderer.dispose();
      renderer.forceContextLoss();
      document.body.style.overflow = "";
    },
  };
}

// ------------------------------------------------------------------ world from the block snapshot
function buildWorld(blocks, P, clipPlane, mats) {
  const [sx, sy, sz] = blocks.size, [bx, by, bz] = blocks.origin;
  const idx = decode(blocks);
  const styles = blocks.palette.map((s) => style(s));
  const at = (x, y, z) => (x < 0 || y < 0 || z < 0 || x >= sx || y >= sy || z >= sz ? -1 : idx[x + sx * (z + sz * y)]);
  const solidAt = (x, y, z) => { const i = at(x, y, z); return i >= 0 && styles[i].solid; };
  const isWater = (x, y, z) => { const i = at(x, y, z); return i >= 0 && styles[i].kind === KIND.WATER; };

  const groups = { [KIND.FULL]: [], [KIND.CROSS]: [], [KIND.GLASS]: [], [KIND.WATER]: [], [KIND.LAVA]: [] };
  for (let y = 0; y < sy; y++) for (let z = 0; z < sz; z++) for (let x = 0; x < sx; x++) {
    const i = idx[x + sx * (z + sz * y)];
    const st = styles[i];
    if (st.kind === KIND.SKIP) continue;
    if (st.solid && solidAt(x + 1, y, z) && solidAt(x - 1, y, z) && solidAt(x, y + 1, z) && solidAt(x, y - 1, z) && solidAt(x, y, z + 1) && solidAt(x, y, z - 1)) continue;
    if (st.kind === KIND.WATER && isWater(x, y + 1, z)) continue; // only the surface of water
    groups[st.kind].push([x, y, z, st]);
  }

  const group = new THREE.Group();
  const m4 = new THREE.Matrix4(), q = new THREE.Quaternion(), col = new THREE.Color();
  const make = (kind, geo, mat) => {
    const list = groups[kind];
    if (!list.length) return;
    mat.clippingPlanes = [clipPlane];
    mat.userData.baseOpacity = mat.opacity;
    mat.userData.baseTransparent = mat.transparent;
    mats.push(mat);
    const mesh = new THREE.InstancedMesh(geo, mat, list.length);
    list.forEach(([x, y, z, st], n) => {
      const b = kind === KIND.FULL ? st.box : kind === KIND.WATER ? [0, 0, 0, 1, 0.88, 1] : [0, 0, 0, 1, 1, 1];
      const w = b[3] - b[0], hh = b[4] - b[1], d = b[5] - b[2];
      const pos = P(bx + x + (b[0] + b[3]) / 2, by + y + (b[1] + b[4]) / 2, bz + z + (b[2] + b[5]) / 2);
      m4.compose(pos, q, new THREE.Vector3(w, hh, d));
      mesh.setMatrixAt(n, m4);
      const jitter = 0.92 + (((x * 73856093) ^ (y * 19349663) ^ (z * 83492791)) >>> 0) % 1000 / 1000 * 0.14;
      col.setHex(st.colour).multiplyScalar(st.leaves ? jitter * 0.9 : jitter);
      mesh.setColorAt(n, col);
    });
    mesh.instanceMatrix.needsUpdate = true;
    if (mesh.instanceColor) mesh.instanceColor.needsUpdate = true;
    group.add(mesh);
  };
  const box = new THREE.BoxGeometry(1, 1, 1);
  make(KIND.FULL, box, new THREE.MeshLambertMaterial({ vertexColors: false }));
  make(KIND.CROSS, crossGeometry(), new THREE.MeshLambertMaterial({ side: THREE.DoubleSide, transparent: true, opacity: 0.95 }));
  make(KIND.GLASS, box, new THREE.MeshLambertMaterial({ transparent: true, opacity: 0.28, depthWrite: false }));
  make(KIND.WATER, box, new THREE.MeshLambertMaterial({ transparent: true, opacity: 0.5, depthWrite: false }));
  make(KIND.LAVA, box, new THREE.MeshLambertMaterial({ emissive: 0xf56b1a, emissiveIntensity: 0.6 }));

  // ground below a point: the top of the highest block under it that one can stand on
  const groundBelow = (wx, wy, wz) => {
    const x = Math.floor(wx) - bx, z = Math.floor(wz) - bz;
    if (x < 0 || z < 0 || x >= sx || z >= sz) return null;
    for (let y = Math.min(sy - 1, Math.floor(wy + 0.01) - by); y >= 0; y--) {
      const i = at(x, y, z);
      if (i < 0) continue;
      const st = styles[i];
      if (st.kind === KIND.SKIP || st.kind === KIND.CROSS) continue;
      if (blocks.palette[i] === "?") return null;
      const topY = by + y + (st.kind === KIND.FULL ? st.box[4] : st.kind === KIND.WATER ? 0.88 : 1);
      if (topY <= wy + 0.01) return topY;
    }
    return null;
  };
  return { group, groundBelow, minY: by, maxY: by + sy - 1 };
}

function crossGeometry() {
  const a = new THREE.PlaneGeometry(0.85, 0.9);
  a.rotateY(Math.PI / 4);
  const b = new THREE.PlaneGeometry(0.85, 0.9);
  b.rotateY(-Math.PI / 4);
  const pos = [...a.attributes.position.array, ...b.attributes.position.array];
  const nor = [...a.attributes.normal.array, ...b.attributes.normal.array];
  const ia = a.index.array, ib = b.index.array, n = a.attributes.position.count;
  const g = new THREE.BufferGeometry();
  g.setAttribute("position", new THREE.Float32BufferAttribute(pos, 3));
  g.setAttribute("normal", new THREE.Float32BufferAttribute(nor, 3));
  g.setIndex([...ia, ...[...ib].map((v) => v + n)]);
  g.translate(0, -0.05, 0);
  return g;
}

// ------------------------------------------------------------------ the player figure
function buildPlayer() {
  const group = new THREE.Group();
  const mat = (c) => new THREE.MeshLambertMaterial({ color: c });
  const legs = new THREE.Mesh(new THREE.BoxGeometry(0.5, 0.75, 0.25), mat(0x2f3f8f));
  legs.position.y = 0.375;
  const body = new THREE.Mesh(new THREE.BoxGeometry(0.5, 0.75, 0.25), mat(0x23a3a8));
  body.position.y = 1.125;
  const arm = new THREE.Group();
  const armMesh = new THREE.Mesh(new THREE.BoxGeometry(0.2, 0.7, 0.2), mat(0xc69c6d));
  armMesh.position.y = -0.3;
  arm.add(armMesh);
  arm.position.set(0.36, 1.45, 0);
  const arm2 = new THREE.Mesh(new THREE.BoxGeometry(0.2, 0.7, 0.2), mat(0xc69c6d));
  arm2.position.set(-0.36, 1.15, 0);
  const head = new THREE.Group();
  head.position.y = 1.62;
  const skull = new THREE.Mesh(new THREE.BoxGeometry(0.5, 0.5, 0.5), mat(0xc69c6d));
  const face = new THREE.Mesh(new THREE.BoxGeometry(0.34, 0.08, 0.02), mat(0x1d2a6b));
  face.position.set(0, 0.04, 0.26);
  const hair = new THREE.Mesh(new THREE.BoxGeometry(0.52, 0.14, 0.52), mat(0x4a2f1a));
  hair.position.y = 0.2;
  head.add(skull, face, hair);
  group.add(legs, body, arm, arm2, head);
  // outline so the player stands out against busy terrain
  const outline = new THREE.Mesh(new THREE.BoxGeometry(0.66, 1.92, 0.66), new THREE.MeshBasicMaterial({ color: 0xf2b544, wireframe: true, transparent: true, opacity: 0.35, depthTest: false }));
  outline.position.y = 0.95;
  outline.renderOrder = 9;
  group.add(outline);
  const ghostGeo = new THREE.BoxGeometry(0.6, 1.8, 0.6);
  const ghostMat = new THREE.MeshBasicMaterial({ color: 0xf2b544, transparent: true, opacity: 0.18, depthWrite: false });
  return {
    group, head, arm,
    ghost() { const w = new THREE.Group(); const g = new THREE.Mesh(ghostGeo, ghostMat); g.position.y = 0.9; w.add(g); return w; },
  };
}
