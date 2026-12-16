// The live world map: tiles drawn from the saved world (livemap.py) and, over a WebSocket, the players and every
// block that is placed or broken, the moment it happens. One canvas, no dependencies.
import { get } from "./api.js";
import { createBases } from "./claims.js";
import { avatar, h, num } from "./ui.js";

const SERVERS = [["survival", "Survival"], ["minigames", "Minigames"]];
const REGION = 512;
const MIN_SCALE = 1 / 24, MAX_SCALE = 24;
const ACTION = { place: "plaatste", break: "brak", burn: "verbrandde", explode: "blies op", fade: "verloor", form: "vormde", other: "wijzigde" };
const RING = { place: "#7ee0a0", break: "#ff8f7a", burn: "#ffb347", explode: "#ff6b5a", fade: "#9ad46b", form: "#7fb6ea", other: "#cfd8d2" };
const MAIN = "world";

// The site's CSP forbids style attributes; the CSSOM (el.style.x = ...) is allowed.
const styled = (el, css) => { Object.assign(el.style, css); return el; };
const nice = (b) => (b || "").replace(/_/g, " ");
const hue = (s) => { let x = 0; for (const c of s) x = (x * 31 + c.charCodeAt(0)) >>> 0; return x % 360; };
const clamp = (v, a, b) => Math.min(b, Math.max(a, v));
const levelFor = (scale) => (scale >= 0.5 ? 1 : scale >= 0.22 ? 2 : scale >= 0.1 ? 4 : 8);

export function mapRoutes({ page, onLeave }) {
  return [[/^\/map$/, (...a) => mapPage(page, onLeave, ...a), "map"]];
}

async function mapPage(page, onLeave) {
  const params = new URLSearchParams(location.search);
  let server = SERVERS.some(([k]) => k === params.get("server")) ? params.get("server") : "survival";

  // ---------------------------------------------------------------- state
  const view = { cx: 0, cz: 0, scale: 1 };
  let regions = new Map();   // "x,z" -> {x, z, v}
  let progress = {};
  let tiles = new Map();     // "z:rx:rz" -> {canvas, v, at, loading}
  let players = new Map();   // uuid -> {…, sx, sz (drawn), trail: []}
  let feed = [];
  let totals = { placed: 0, broken: 0 };
  let effects = [];
  let selected = null, following = false, online = false, socket = null, retry = 0, closed = false, raf = 0;
  let three = null, mode3d = false, baseStatus = "";
  let cursor = null, drag = null, fitted = false;
  const opts = { names: true, trails: true, grid: false, feed: true };
  const pointers = new Map();

  // ---------------------------------------------------------------- DOM
  const canvas = h("canvas", { class: "map-canvas", tabindex: 0, "aria-label": "Wereldkaart" });
  const ctx = canvas.getContext("2d");
  const pill = h("span", { class: "live-pill off" }, h("i"), h("b", {}, "Verbinden"));
  const status = h("span", { class: "map-status" });
  const coords = h("div", { class: "map-coords" }, "–");
  const playerList = h("div", { class: "map-list" });
  const feedList = h("ol", { class: "map-feed" });
  const countChip = h("span", { class: "chip" }, "0 online");
  const totalChip = h("span", { class: "chip" });
  const seg = h("div", { class: "segmented", role: "group", "aria-label": "Server" },
    SERVERS.map(([key, label]) => h("button", { type: "button", "aria-pressed": String(key === server), dataset: { s: key },
      onclick: () => switchServer(key) }, label)));
  const toggle = (key, label) => {
    const b = h("button", { type: "button", class: "btn ghost small", "aria-pressed": String(opts[key]), onclick: () => {
      opts[key] = !opts[key]; b.setAttribute("aria-pressed", String(opts[key]));
      if (key === "feed") stage.classList.toggle("no-side", !opts.feed);
      resize(); draw();
    } }, label);
    return b;
  };
  const xrayBtn = h("button", { type: "button", class: "btn ghost small", "aria-pressed": "false", hidden: true,
    title: "Kijk door de grond: steen, aarde, water en bladeren in de chunks van de basis weg, wat gebouwd is blijft", onclick: () => setXray(!three?.xray) }, "Doorkijk");
  // See-through: the open base's natural ground goes, and the cut moves above its highest important block so every
  // floor shows; off: back to the level of its busiest floor.
  const setXray = (on) => {
    if (!three) return;
    const d = bases.data.detections?.find((x) => x.id === bases.openId);
    xrayBtn.setAttribute("aria-pressed", String(three.setXray(on && !!d)));
    if (d && d.world === "world") {
      // see-through: just above the highest important block, so every floor of the base shows and the surface far
      // above a cave base (an ocean, say) does not; without important blocks the top of the base
      const top = (d.spots || []).length ? Math.max(...d.spots.map((t) => t[1])) + 3 : d.yRange ? d.yRange[1] + 1 : null;
      const y = on ? top : three.proofLevel(d);
      levelRange.value = String(y ?? LEVEL_ALL); setLevel(true);
    }
  };
  const mode3dBtn = h("button", { type: "button", class: "btn ghost small", "aria-pressed": "false", title: "Wissel tussen bovenaanzicht en 3D", onclick: () => set3d(!mode3d) }, "3D");
  // ---- levels (3D only): look into the ground from a height down
  const LEVEL_ALL = 320; // the slider's top: everything
  const levelOut = h("output", { class: "map-level-y", "aria-live": "polite" }, "Alles");
  const levelRange = h("input", { type: "range", min: "-64", max: String(LEVEL_ALL), step: "1", value: String(LEVEL_ALL),
    "aria-label": "Laag: het hoogste blok dat je ziet", title: "Sleep omlaag om onder de grond te kijken" });
  const levelOf = () => (Number(levelRange.value) >= LEVEL_ALL ? null : Number(levelRange.value));
  const showLevel = () => { const y = levelOf(); levelOut.textContent = y == null ? "Alles" : `y ${y}`; levelAll.disabled = y == null; };
  const setLevel = (final) => { showLevel(); if (three) three.setLevel(levelOf(), final); };
  levelRange.addEventListener("input", () => setLevel(false));
  levelRange.addEventListener("change", () => setLevel(true));
  const levelStep = (dir, e) => {
    let y = levelOf();
    if (y == null) y = dir < 0 ? (three?.groundY() ?? 64) : LEVEL_ALL; // the first step down starts at the ground
    else y += dir * (e.shiftKey ? 8 : 1);
    levelRange.value = String(Math.max(-64, Math.min(LEVEL_ALL, y)));
    setLevel(true);
  };
  const levelAll = h("button", { type: "button", class: "btn ghost small", title: "Alles tonen", onclick: () => { levelRange.value = String(LEVEL_ALL); setLevel(true); } }, "Alles");
  const levelPanel = h("div", { class: "map-level", role: "group", "aria-label": "Laag", hidden: true },
    h("span", { class: "map-level-title" }, "Laag"), levelOut,
    h("button", { type: "button", class: "btn ghost small", title: "Laag hoger (Shift: 8)", "aria-label": "Laag hoger", onclick: (e) => levelStep(1, e) }, "▲"),
    levelRange,
    h("button", { type: "button", class: "btn ghost small", title: "Laag lager (Shift: 8)", "aria-label": "Laag lager", onclick: (e) => levelStep(-1, e) }, "▼"),
    levelAll);
  showLevel();
  const followBtn = h("button", { type: "button", class: "btn ghost small", onclick: () => { following = !following; syncFollow(); } }, "Volg");
  const zoomBtn = (label, f, title) => h("button", { type: "button", class: "btn ghost small zoom", title, "aria-label": title, onclick: () => (mode3d ? three.zoom(f) : zoomAt(canvas.clientWidth / 2, canvas.clientHeight / 2, f)) }, label);
  const bases = createBases({
    onFocus: (x, z) => {
      following = false;
      if (mode3d) { three.showOverworld(); three.focus(x, z, 90); levelPanel.hidden = false; }
      else { view.cx = x; view.cz = z; view.scale = Math.max(view.scale, 3); }
      syncFollow(); request();
    },
    onOpen3d: (d) => openBase3d(d),
    onChange: () => { if (three) three.setBases(bases.data); request(); },
  });
  const stage = h("div", { class: "map-stage" },
    h("div", { class: "map-view" },
      canvas,
      h("div", { class: "map-top" }, seg, pill, status),
      levelPanel,
      h("div", { class: "map-tools" }, toggle("names", "Namen"), toggle("trails", "Sporen"), toggle("grid", "Raster"), toggle("feed", "Paneel"),
        mode3dBtn, xrayBtn, followBtn, zoomBtn("+", 1.5, "Inzoomen"), zoomBtn("−", 1 / 1.5, "Uitzoomen")),
      coords),
    h("aside", { class: "map-side" },
      bases.section,
      h("section", {}, h("header", {}, h("h2", {}, "Spelers"), countChip), playerList),
      h("section", { class: "grow" }, h("header", {}, h("h2", {}, "Live bouwactiviteit"), totalChip), feedList)));
  page("Wereldkaart", "Spelers en blokken, live. Alleen voor staff.", stage).classList.add("wide");

  // ---------------------------------------------------------------- canvas plumbing
  let dpr = 1, W = 0, H = 0;
  function resize() {
    const r = canvas.getBoundingClientRect();
    dpr = window.devicePixelRatio || 1;
    W = r.width; H = r.height;
    canvas.width = Math.max(1, Math.round(W * dpr)); canvas.height = Math.max(1, Math.round(H * dpr));
    request();
  }
  const ro = new ResizeObserver(resize);
  ro.observe(canvas);
  const toScreen = (x, z) => [(x - view.cx) * view.scale + W / 2, (z - view.cz) * view.scale + H / 2];
  const toWorld = (sx, sz) => [(sx - W / 2) / view.scale + view.cx, (sz - H / 2) / view.scale + view.cz];

  function request() { if (!raf) raf = requestAnimationFrame(frame); }

  // ---------------------------------------------------------------- tiles
  const tileUrl = (z, rx, rz, v) => `/api/map/${server}/tile/${rx}/${rz}.png?z=${z}&v=${encodeURIComponent(v)}`;
  function tileFor(z, rx, rz, region) {
    const key = `${z}:${rx}:${rz}`;
    let t = tiles.get(key);
    if (t && (t.v === region.v || t.loading)) return t;
    if (t && Date.now() - t.at < 15000) return t; // a hot region is not refetched more than every 15 s
    const next = t || { canvas: null, v: null, at: 0, loading: false };
    tiles.set(key, next);
    next.loading = true;
    const img = new Image();
    img.onload = () => {
      const c = document.createElement("canvas");
      c.width = img.naturalWidth; c.height = img.naturalHeight;
      c.getContext("2d").drawImage(img, 0, 0);
      next.canvas = c; next.v = region.v; next.at = Date.now(); next.loading = false; request();
    };
    img.onerror = () => { next.loading = false; next.at = Date.now(); };
    img.src = tileUrl(z, rx, rz, region.v);
    return next;
  }

  function patchTiles(e) {
    if (e.w !== MAIN) return;
    const rx = Math.floor(e.x / REGION), rz = Math.floor(e.z / REGION);
    const col = `rgb(${e.c[0]},${e.c[1]},${e.c[2]})`;
    for (const z of [1, 2, 4, 8]) {
      let t = tiles.get(`${z}:${rx}:${rz}`);
      if (!t && !regions.has(`${rx},${rz}`)) { // a region the map has not read yet: keep the changes on a blank tile
        const c = document.createElement("canvas"); c.width = c.height = REGION / z;
        t = { canvas: c, v: null, at: Date.now(), loading: false, local: true };
        tiles.set(`${z}:${rx}:${rz}`, t);
      }
      if (!t || !t.canvas) continue;
      const g = t.canvas.getContext("2d");
      g.fillStyle = col;
      g.fillRect(Math.floor((e.x - rx * REGION) / z), Math.floor((e.z - rz * REGION) / z), 1, 1);
    }
  }

  // ---------------------------------------------------------------- drawing
  function drawTiles() {
    const lvl = levelFor(view.scale);
    const [x0, z0] = toWorld(0, 0), [x1, z1] = toWorld(W, H);
    for (let rz = Math.floor(z0 / REGION); rz <= Math.floor(z1 / REGION); rz++) {
      for (let rx = Math.floor(x0 / REGION); rx <= Math.floor(x1 / REGION); rx++) {
        const region = regions.get(`${rx},${rz}`);
        if (!region) continue;
        let t = tileFor(lvl, rx, rz, region);
        if (!t.canvas) { // nothing at this detail yet: show any other level that is already there
          for (const alt of [1, 2, 4, 8]) { const a = tiles.get(`${alt}:${rx}:${rz}`); if (a && a.canvas) { t = a; break; } }
        }
        if (!t.canvas) continue;
        const [sx, sz] = toScreen(rx * REGION, rz * REGION);
        ctx.drawImage(t.canvas, sx, sz, REGION * view.scale, REGION * view.scale);
      }
    }
  }

  function drawLocalTiles(lvl) {
    for (const [key, t] of tiles) {
      if (!t.local || !t.canvas) continue;
      const [z, rx, rz] = key.split(":").map(Number);
      if (z !== lvl || regions.has(`${rx},${rz}`)) continue;
      const [sx, sz] = toScreen(rx * REGION, rz * REGION);
      ctx.drawImage(t.canvas, sx, sz, REGION * view.scale, REGION * view.scale);
    }
  }

  function drawGrid() {
    ctx.save();
    ctx.lineWidth = 1;
    const [x0, z0] = toWorld(0, 0), [x1, z1] = toWorld(W, H);
    const step = view.scale >= 4 ? 16 : REGION;
    if (step === 16 || opts.grid) {
      ctx.strokeStyle = view.scale >= 4 ? "rgba(255,255,255,.10)" : "rgba(255,255,255,.18)";
      ctx.beginPath();
      for (let x = Math.floor(x0 / step) * step; x <= x1; x += step) { const [sx] = toScreen(x, 0); ctx.moveTo(Math.round(sx) + .5, 0); ctx.lineTo(Math.round(sx) + .5, H); }
      for (let z = Math.floor(z0 / step) * step; z <= z1; z += step) { const [, sz] = toScreen(0, z); ctx.moveTo(0, Math.round(sz) + .5); ctx.lineTo(W, Math.round(sz) + .5); }
      ctx.stroke();
    }
    ctx.restore();
  }

  function drawEffects(now) {
    effects = effects.filter((f) => now - f.t < 1800);
    for (const f of effects) {
      const k = (now - f.t) / 1800, [sx, sz] = toScreen(f.x + .5, f.z + .5);
      ctx.strokeStyle = f.color; ctx.globalAlpha = (1 - k) * .9; ctx.lineWidth = 2;
      ctx.beginPath(); ctx.arc(sx, sz, 5 + k * 26, 0, Math.PI * 2); ctx.stroke();
      ctx.globalAlpha = (1 - k) * .55; ctx.fillStyle = f.color;
      ctx.beginPath(); ctx.arc(sx, sz, 3.5, 0, Math.PI * 2); ctx.fill();
    }
    ctx.globalAlpha = 1;
  }

  function drawPlayers(now) {
    for (const p of players.values()) {
      if (p.w !== MAIN) continue;
      const [sx, sz] = toScreen(p.sx, p.sz);
      if (sx < -80 || sz < -80 || sx > W + 80 || sz > H + 80) continue;
      const hsl = `hsl(${hue(p.n)} 80% 62%)`;
      if (opts.trails && p.trail.length > 1) {
        ctx.lineWidth = 2; ctx.lineJoin = "round";
        for (let i = 1; i < p.trail.length; i++) {
          const a = p.trail[i - 1], b = p.trail[i], age = (now - b.t) / 60000;
          if (age > 1) continue;
          const [ax, az] = toScreen(a.x, a.z), [bx, bz] = toScreen(b.x, b.z);
          ctx.strokeStyle = `hsla(${hue(p.n)} 80% 62% / ${(1 - age) * .6})`;
          ctx.beginPath(); ctx.moveTo(ax, az); ctx.lineTo(bx, bz); ctx.stroke();
        }
      }
      const a = (p.r || 0) * Math.PI / 180, dx = -Math.sin(a), dz = Math.cos(a), sel = p.u === selected;
      ctx.save(); ctx.translate(sx, sz);
      if (sel) { ctx.strokeStyle = "#fff"; ctx.lineWidth = 2; ctx.beginPath(); ctx.arc(0, 0, 13, 0, Math.PI * 2); ctx.stroke(); }
      ctx.fillStyle = "rgba(0,0,0,.45)"; ctx.beginPath(); ctx.arc(0, 1.5, 8, 0, Math.PI * 2); ctx.fill();
      ctx.rotate(Math.atan2(dz, dx));
      ctx.fillStyle = hsl; ctx.strokeStyle = "#101712"; ctx.lineWidth = 2;
      ctx.beginPath(); ctx.moveTo(12, 0); ctx.lineTo(-6, 7); ctx.lineTo(-3, 0); ctx.lineTo(-6, -7); ctx.closePath(); ctx.stroke(); ctx.fill();
      ctx.restore();
      if (opts.names) {
        ctx.font = "600 12px Plex, system-ui, sans-serif"; ctx.textAlign = "center";
        const w = ctx.measureText(p.n).width + 10;
        ctx.fillStyle = "rgba(14,20,16,.82)"; ctx.beginPath(); ctx.roundRect(sx - w / 2, sz - 28, w, 17, 5); ctx.fill();
        ctx.fillStyle = "#f2f6f0"; ctx.fillText(p.n, sx, sz - 15.5);
        if (p.h < 20) { // a health bar under hurt players
          ctx.fillStyle = "rgba(0,0,0,.6)"; ctx.fillRect(sx - 14, sz + 12, 28, 4);
          ctx.fillStyle = p.h < 7 ? "#ef5a4b" : "#7ee0a0"; ctx.fillRect(sx - 14, sz + 12, 28 * clamp(p.h / 20, 0, 1), 4);
        }
      }
    }
  }

  function frame() {
    raf = 0;
    const now = performance.now();
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.fillStyle = "#0f1612"; ctx.fillRect(0, 0, W, H);
    ctx.imageSmoothingEnabled = view.scale < 1;
    ctx.imageSmoothingQuality = "high";
    drawTiles(); drawLocalTiles(levelFor(view.scale)); drawGrid();
    if (server === "survival") bases.draw(ctx, toScreen, view.scale);
    // players glide to their latest position
    let moving = false;
    for (const p of players.values()) {
      const k = 1 - Math.pow(0.0015, (now - (p.lastFrame || now)) / 1000);
      p.lastFrame = now;
      const dx = p.x - p.sx, dz = p.z - p.sz;
      if (Math.abs(dx) + Math.abs(dz) > 0.02) { p.sx += dx * k; p.sz += dz * k; moving = true; } else { p.sx = p.x; p.sz = p.z; }
    }
    if (following && selected && players.get(selected)?.w === MAIN) {
      const p = players.get(selected);
      view.cx += (p.sx - view.cx) * 0.18; view.cz += (p.sz - view.cz) * 0.18; moving = true;
    }
    drawEffects(now); drawPlayers(now);
    if (moving || effects.length) request();
  }

  // ---------------------------------------------------------------- input
  function zoomAt(sx, sz, f) {
    const [wx, wz] = toWorld(sx, sz);
    view.scale = clamp(view.scale * f, MIN_SCALE, MAX_SCALE);
    view.cx = wx - (sx - W / 2) / view.scale; view.cz = wz - (sz - H / 2) / view.scale;
    request();
  }
  canvas.addEventListener("wheel", (e) => { e.preventDefault(); const r = canvas.getBoundingClientRect(); zoomAt(e.clientX - r.left, e.clientY - r.top, Math.exp(-e.deltaY * 0.0016)); }, { passive: false });
  canvas.addEventListener("dblclick", (e) => { const r = canvas.getBoundingClientRect(); zoomAt(e.clientX - r.left, e.clientY - r.top, 2); });
  canvas.addEventListener("pointerdown", (e) => {
    canvas.setPointerCapture(e.pointerId);
    pointers.set(e.pointerId, { x: e.clientX, y: e.clientY });
    drag = { x: e.clientX, y: e.clientY, cx: view.cx, cz: view.cz, moved: false, pinch: pointers.size === 2 ? dist() : 0, scale: view.scale };
  });
  const dist = () => { const [a, b] = [...pointers.values()]; return Math.hypot(a.x - b.x, a.y - b.y); };
  canvas.addEventListener("pointermove", (e) => {
    const r = canvas.getBoundingClientRect();
    cursor = [e.clientX - r.left, e.clientY - r.top];
    updateCoords();
    if (!pointers.has(e.pointerId)) return;
    pointers.set(e.pointerId, { x: e.clientX, y: e.clientY });
    if (!drag) return;
    if (pointers.size === 2 && drag.pinch) {
      view.scale = clamp(drag.scale * dist() / drag.pinch, MIN_SCALE, MAX_SCALE); request(); return;
    }
    const dx = e.clientX - drag.x, dy = e.clientY - drag.y;
    if (Math.abs(dx) + Math.abs(dy) > 3) { drag.moved = true; following = false; syncFollow(); }
    if (drag.moved) { view.cx = drag.cx - dx / view.scale; view.cz = drag.cz - dy / view.scale; request(); }
  });
  const up = (e) => {
    pointers.delete(e.pointerId);
    if (drag && !drag.moved && pointers.size === 0) pick(e);
    if (pointers.size === 0) drag = null;
  };
  canvas.addEventListener("pointerup", up);
  canvas.addEventListener("pointercancel", (e) => { pointers.delete(e.pointerId); drag = null; });
  canvas.addEventListener("pointerleave", () => { cursor = null; updateCoords(); });
  canvas.addEventListener("keydown", (e) => {
    const step = 80 / view.scale;
    const k = { ArrowLeft: [-step, 0], ArrowRight: [step, 0], ArrowUp: [0, -step], ArrowDown: [0, step] }[e.key];
    if (k) { view.cx += k[0]; view.cz += k[1]; following = false; syncFollow(); request(); e.preventDefault(); }
    else if (e.key === "+" || e.key === "=") zoomAt(W / 2, H / 2, 1.4);
    else if (e.key === "-") zoomAt(W / 2, H / 2, 1 / 1.4);
    else if (e.key.toLowerCase() === "f" && selected) { following = !following; syncFollow(); }
  });

  function pick(e) {
    const r = canvas.getBoundingClientRect(), mx = e.clientX - r.left, my = e.clientY - r.top;
    let best = null, bd = 18;
    for (const p of players.values()) {
      if (p.w !== MAIN) continue;
      const [sx, sz] = toScreen(p.sx, p.sz), d = Math.hypot(sx - mx, sz - my);
      if (d < bd) { bd = d; best = p; }
    }
    if (!best && server === "survival") {
      const [x, z] = toWorld(mx, my);
      if (bases.pick(x, z)) { request(); return; }
    }
    select(best ? best.u : null);
  }

  function updateCoords() {
    if (mode3d) { const c = three.center(); coords.textContent = `3D · kijkt naar x ${Math.round(c.x)}   z ${Math.round(c.z)}`; return; }
    if (!cursor) { coords.textContent = `${Math.round(view.cx)}, ${Math.round(view.cz)}`; return; }
    const [x, z] = toWorld(cursor[0], cursor[1]);
    coords.textContent = `x ${Math.floor(x)}   z ${Math.floor(z)}   ·   chunk ${Math.floor(x / 16)}, ${Math.floor(z / 16)}`;
  }

  // ---------------------------------------------------------------- players and feed
  function select(uuid, center = false) {
    selected = uuid === selected && !center ? null : uuid;
    if (!selected) following = false;
    if (center && selected) {
      const p = players.get(selected);
      if (p && p.w === MAIN) { if (mode3d) three.focus(p.x, p.z, 70); else { view.cx = p.x; view.cz = p.z; view.scale = Math.max(view.scale, 2); } }
    }
    syncFollow(); renderPlayers(); request();
  }
  function syncFollow() {
    followBtn.setAttribute("aria-pressed", String(following));
    if (mode3d) three.follow(following && selected ? selected : null);
    followBtn.disabled = !selected; followBtn.textContent = following && selected ? `Volgt ${players.get(selected)?.n || ""}` : "Volg";
    request();
  }

  function renderPlayers() {
    const rows = [...players.values()].sort((a, b) => a.n.localeCompare(b.n));
    countChip.textContent = `${rows.length} online`;
    if (!rows.length) {
      playerList.replaceChildren(h("p", { class: "map-empty" }, online ? "Niemand online." : "De server stuurt (nog) niets."));
      return;
    }
    playerList.replaceChildren(...rows.map((p) => h("div", { class: "map-player", "aria-selected": String(p.u === selected) },
      h("button", { type: "button", class: "who", onclick: () => select(p.u, true), title: "Zoom naar speler" },
        avatar(p.n, p.u),
        h("span", { class: "nm" }, h("b", {}, p.n),
          h("small", {}, p.w === MAIN ? `${Math.round(p.x)}, ${Math.round(p.y)}, ${Math.round(p.z)}` : `in ${p.w.replace("world_", "")}`)),
        p.m && p.m !== "survival" ? h("span", { class: "chip" }, p.m) : null),
      h("a", { class: "pl", href: `/pulse/players/${p.u}`, "data-link": "", title: "Pulse-kaart", "aria-label": `Pulse-kaart van ${p.n}` }, "›"),
      h("span", { class: "hp", title: `${p.h} hartjes-punten` }, styled(h("i"), { width: `${clamp(p.h / 20, 0, 1) * 100}%` })))));
  }

  function setPlayers(list, initial = false) {
    const seen = new Set();
    const now = performance.now();
    for (const q of list) {
      seen.add(q.u);
      let p = players.get(q.u);
      if (!p) { p = { ...q, sx: q.x, sz: q.z, trail: [] }; players.set(q.u, p); }
      else Object.assign(p, q);
      const last = p.trail[p.trail.length - 1];
      if (!last || Math.hypot(last.x - q.x, last.z - q.z) >= 1.5) { p.trail.push({ x: q.x, z: q.z, t: Date.now() }); if (p.trail.length > 90) p.trail.shift(); }
    }
    for (const id of [...players.keys()]) if (!seen.has(id)) { players.delete(id); if (selected === id) { selected = null; following = false; } }
    if (initial && !fitted && list.length) { const p = list.find((x) => x.w === MAIN); if (p) { view.cx = p.x; view.cz = p.z; view.scale = 2; fitted = true; } }
    if (mode3d) three.setPlayers(players);
    renderPlayers(); syncFollow(); request(); void now;
  }

  function addFeed(e, live = true) {
    feed.unshift(e);
    if (feed.length > 80) feed.pop();
    if (live) {
      effects.push({ x: e.x, z: e.z, t: performance.now(), color: RING[e.a] || RING.other });
      if (e.a === "place") totals.placed++; else totals.broken++;
      patchTiles(e);
    }
  }
  const clockTime = (ts) => new Date(ts).toLocaleTimeString("nl-BE", { hour: "2-digit", minute: "2-digit", second: "2-digit" });
  function renderFeed() {
    totalChip.textContent = `${num(totals.placed)} geplaatst · ${num(totals.broken)} gebroken`;
    if (!feed.length) { feedList.replaceChildren(h("li", { class: "map-empty" }, "Nog niets gebouwd sinds de kaart luistert.")); return; }
    feedList.replaceChildren(...feed.slice(0, 60).map((e) => h("li", { class: "ev " + e.a },
      h("button", { type: "button", onclick: () => {
        following = false;
        if (mode3d) three.focus(e.x, e.z, 60);
        else { view.cx = e.x; view.cz = e.z; view.scale = Math.max(view.scale, 4); effects.push({ x: e.x, z: e.z, t: performance.now(), color: "#fff" }); }
        syncFollow(); request();
      } },
        styled(h("i", { class: "sw" }), { background: `rgb(${e.c[0]},${e.c[1]},${e.c[2]})` }),
        h("span", { class: "tx" }, h("b", {}, e.p || "Iets"), ` ${ACTION[e.a] || ACTION.other} `, h("em", {}, nice(e.pb)),
          h("small", {}, `${e.x}, ${e.py}, ${e.z}${e.w !== MAIN ? ` · ${e.w}` : ""}`)),
        h("time", {}, clockTime(e.ts))))));
  }
  let feedTimer = 0;
  const queueFeed = () => { if (!feedTimer) feedTimer = setTimeout(() => { feedTimer = 0; renderFeed(); }, 250); };

  // ---------------------------------------------------------------- live socket
  function setLive(state, text) {
    pill.className = "live-pill " + state; pill.querySelector("b").textContent = text;
  }
  function connect() {
    if (closed) return;
    setLive("off", retry ? "Opnieuw verbinden…" : "Verbinden");
    const ws = new WebSocket(`${location.protocol === "https:" ? "wss" : "ws"}://${location.host}/api/live?server=${server}`);
    socket = ws;
    ws.onmessage = (ev) => {
      let m; try { m = JSON.parse(ev.data); } catch { return; }
      if (m.t === "hello") {
        retry = 0; online = m.online; totals = { placed: m.totals.placed, broken: m.totals.broken };
        feed = []; m.events.forEach((e) => addFeed(e, false));
        players.clear(); setPlayers(m.players, true); renderFeed(); showStatus();
      } else if (m.t === "p") setPlayers(m.players);
      else if (m.t === "b") { m.blocks.forEach((e) => addFeed(e)); if (mode3d) three.addBlocks(m.blocks); queueFeed(); request(); }
      else if (m.t === "s") { online = m.online; showStatus(); renderPlayers(); }
    };
    ws.onclose = () => {
      if (socket !== ws || closed) return;
      online = false; setLive("off", "Verbroken");
      retry++; setTimeout(connect, Math.min(15000, 800 * 2 ** Math.min(retry, 5)));
    };
    ws.onerror = () => ws.close();
  }
  function showStatus() { setLive(online ? "on" : "off", online ? "LIVE" : "Server stil"); }

  // ---------------------------------------------------------------- regions
  async function loadRegions() {
    try {
      const d = await get(`/api/map/${server}/regions`);
      regions = new Map(d.regions.map((r) => [`${r.x},${r.z}`, r])); progress = d.progress || {};
      const p = progress;
      baseStatus = p.total && p.built < p.total ? `Kaart wordt gebouwd: ${p.built}/${p.total} gebieden` : (regions.size ? `${regions.size} gebieden` : "Nog geen kaartdata");
      if (!mode3d || !status.textContent.startsWith("3D")) status.textContent = baseStatus;
      if (!fitted && regions.size) fitToRegions();
      if (mode3d) three.refresh();
      request();
    } catch (e) { status.textContent = e.message; }
  }
  function fitToRegions() {
    const rs = [...regions.values()];
    if (!rs.length) return;
    const x0 = Math.min(...rs.map((r) => r.x)) * REGION, x1 = (Math.max(...rs.map((r) => r.x)) + 1) * REGION;
    const z0 = Math.min(...rs.map((r) => r.z)) * REGION, z1 = (Math.max(...rs.map((r) => r.z)) + 1) * REGION;
    view.cx = (x0 + x1) / 2; view.cz = (z0 + z1) / 2;
    view.scale = clamp(Math.min((W || 800) / (x1 - x0), (H || 600) / (z1 - z0)) * 0.9, MIN_SCALE, 2);
    fitted = true;
  }

  function switchServer(key) {
    if (key === server) return;
    server = key; fitted = false; tiles = new Map(); regions = new Map(); players = new Map(); feed = []; effects = [];
    selected = null; following = false;
    seg.querySelectorAll("button").forEach((b) => b.setAttribute("aria-pressed", String(b.dataset.s === key)));
    history.replaceState({}, "", `/map?server=${key}`);
    if (socket) { const s = socket; socket = null; s.close(); }
    if (three) three.reset(key);
    levelRange.value = String(LEVEL_ALL); showLevel();
    bases.section.hidden = key !== "survival";
    retry = 0; connect(); loadRegions(); renderFeed(); renderPlayers();
  }

  // ---------------------------------------------------------------- 3D
  async function set3d(on) {
    if (on === mode3d) return;
    try {
      if (on) {
        if (!three) {
          const { create3d } = await import(`./map3d.js?v=${document.body.dataset.v}`);
          three = create3d({ host: canvas.parentElement, getServer: () => server, getOptions: () => opts, onStatus: (t) => { status.textContent = t || baseStatus; },
            onPick: (id) => select(id), onCamera: (user) => { if (user && following) { following = false; syncFollow(); } updateCoords(); } });
        }
        mode3d = true; canvas.style.display = "none";
        three.show({ cx: view.cx, cz: view.cz, scale: view.scale, width: W });
        three.setLevel(levelOf(), true);
        three.setPlayers(players);
        three.setBases(bases.data);
        three.follow(following && selected ? selected : null);
        const open = bases.data.detections?.find((d) => d.id === bases.openId);
        if (open && !opening) { mode3dBtn.setAttribute("aria-pressed", "true"); levelPanel.hidden = false; xrayBtn.hidden = false; openBase3d(open); return; }
      } else {
        const v = three.hide(W);
        Object.assign(view, v); mode3d = false; canvas.style.display = ""; following = following && !!selected;
        request();
      }
    } catch (e) {
      mode3d = false; canvas.style.display = "";
      status.textContent = on ? "3D lukt niet in deze browser (WebGL nodig)" : e.message;
    }
    mode3dBtn.setAttribute("aria-pressed", String(mode3d));
    levelPanel.hidden = !mode3d;
    xrayBtn.hidden = !mode3d;
    syncFollow(); updateCoords();
  }

  /** A base in 3D: the overworld around it, or a box of the Nether or End cut off just above it. */
  let opening = false;
  async function openBase3d(d) {
    if (!mode3d) { opening = true; try { await set3d(true); } finally { opening = false; } }
    if (!mode3d) return;
    following = false; syncFollow();
    const y = three.openBase(d); // the proof: important blocks highlighted, the level cut just above their floor
    levelPanel.hidden = d.world !== "world"; // a Nether or End base is one box already cut off above it
    if (d.world === "world") { levelRange.value = String(y ?? LEVEL_ALL); showLevel(); }
    if (d.world === "world") setXray(true); // see-through by default: the natural ground of the base goes
  }

  // ---------------------------------------------------------------- start
  resize(); renderPlayers(); renderFeed(); syncFollow(); updateCoords();
  bases.section.hidden = server !== "survival";
  await loadRegions();
  connect();
  await bases.load();
  const wanted = /^#claim=([A-Za-z0-9_.-]{1,80})$/.exec(location.hash);
  if (wanted) bases.open(decodeURIComponent(wanted[1]), true);
  const timer = setInterval(() => { loadRegions(); if (server === "survival") bases.load(); }, 20000);
  const coordTimer = setInterval(() => { if (!cursor) updateCoords(); }, 500);
  onLeave(() => { closed = true; clearInterval(timer); clearInterval(coordTimer); ro.disconnect(); if (socket) socket.close(); cancelAnimationFrame(raf); three?.destroy(); });
}
