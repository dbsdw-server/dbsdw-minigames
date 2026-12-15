// The world of the 3D replay with Minecraft's own block textures and levels of detail.
//
// near: every block around the case (128 x up to 192 x 128), meshed per 32x32 column with hidden faces removed.
//       Each column is a THREE.LOD: textured up close, a 2x coarser flat-coloured version further away.
// far:  the surface out to 1024 blocks from the saved world, in square levels of 1, 2, 4 and 8 blocks per cell.
//       Level 1 (to 128 blocks) is textured; the coarser levels are flat colour (each texture's average colour).
// The atlas (/mc/atlas.png + atlas.json) is baked on the server from the official client jar and only served to
// logged-in staff. Without it everything falls back to flat colours.
import * as THREE from "../vendor/three.module.min.js";
import { KIND, decode, parse, style } from "./blocks.js";

const MISSING = -32768;
const COLUMN = 32;
const TILE_CELLS = 64;
const NEAR_COARSE_AT = 140;
// directions in atlas order: +x, -x, +y, -y, +z, -z
const DIRS = [[1, 0, 0], [-1, 0, 0], [0, 1, 0], [0, -1, 0], [0, 0, 1], [0, 0, -1]];
// default property values: 26.x leaves them out of the saved world
const DEFAULTS = { axis: "y", facing: "north", half: "bottom", type: "bottom", shape: "straight", snowy: "false", lit: "false",
  open: "false", powered: "false", waterlogged: "false", face: "wall", hinge: "left", attachment: "floor", rotation: "0",
  age: "0", level: "0", layers: "1", north: "false", east: "false", south: "false", west: "false", up: "false", down: "false" };

// ------------------------------------------------------------------ atlas
/** Where the atlas metadata lives for this deploy (a worker fetches the same URL from the browser cache). */
export const atlasUrl = () => `/mc/atlas.json?v=${encodeURIComponent(document.body.dataset.v || "")}`;

export async function loadAtlas() {
  try {
    // versioned per deploy: browsers keep the atlas a day, a new viewer may need a newer atlas
    const v = encodeURIComponent(document.body.dataset.v || "");
    const res = await fetch(atlasUrl(), { credentials: "same-origin" });
    if (!res.ok) return null;
    const meta = await res.json();
    const tex = await new THREE.TextureLoader().loadAsync(`/mc/atlas.png?v=${v}`);
    tex.colorSpace = THREE.SRGBColorSpace;
    tex.magFilter = THREE.NearestFilter;
    tex.minFilter = THREE.NearestMipmapLinearFilter;
    tex.generateMipmaps = true;
    tex.anisotropy = 4;
    return { ...atlasData(meta), tex };
  } catch (e) {
    console.warn("no block textures", e);
    return null;
  }
}

/** The texture-free part of the atlas: tile corners in the texture and each tile's average colour. */
export function atlasData(meta) {
  const [W, H] = meta.size, pad = (meta.cell - meta.tile) / 2;
  const uv = new Float32Array(meta.colours.length * 4);
  meta.colours.forEach((_, i) => {
    const ox = (i % meta.cols) * meta.cell + pad, oy = Math.floor(i / meta.cols) * meta.cell + pad;
    uv[i * 4] = ox / W; uv[i * 4 + 1] = 1 - (oy + meta.tile) / H; uv[i * 4 + 2] = (ox + meta.tile) / W; uv[i * 4 + 3] = 1 - oy / H;
  });
  const linear = meta.colours.map(([r, g, b]) => new THREE.Color().setRGB(r / 255, g / 255, b / 255, THREE.SRGBColorSpace));
  return { meta, tex: null, uv, linear };
}

// What a block state looks like: six face tiles, a plant tile, flat colours for top and sides, opaque or not.
function lookOf(atlas, state, st) {
  const { name, props } = parse(state);
  const flat = new THREE.Color().setHex(st.colour, THREE.SRGBColorSpace);
  const plain = { f: [0, 0, 0, 0, 0, 0], x: 0, top: flat, side: flat.clone().multiplyScalar(0.8), tint: flat, opaque: !!st.solid };
  if (!atlas) return plain;
  const list = atlas.meta.blocks[name];
  if (!list || !list.length) return plain;
  let best = list[0], bestScore = -Infinity;
  for (const v of list) {
    let s = 0;
    for (const [k, val] of Object.entries(v.when || {})) {
      if (props[k] !== undefined) s += props[k] === val ? 4 : -50;
      else if (DEFAULTS[k] === val) s += 1;
    }
    if (s > bestScore) { bestScore = s; best = v; }
  }
  const alpha = atlas.meta.alpha;
  const f = best.f.map((t) => (t < 0 ? 0 : t));
  const white = new THREE.Color(1, 1, 1);
  return {
    f, x: best.x, top: atlas.linear[f[2]], side: atlas.linear[f[0]],
    tint: f.every((t) => t === 0) ? flat : white,
    opaque: !!st.solid && f.every((t) => alpha[t] === 0),
    translucent: f.some((t) => alpha[t] === 2),
  };
}

// ------------------------------------------------------------------ geometry buffers
// Quads in growable typed arrays: raw() gives plain arrays a worker can hand over without copying, geometryOf()
// turns them into a BufferGeometry. Normals are bytes (always axis or model normals, 1/127 is plenty).
export class Buf {
  constructor(cap = 256) { this.q = 0; this.alloc(cap); }
  alloc(cap) {
    const old = this.p ? [this.p, this.n, this.uv, this.c] : null;
    this.cap = cap;
    this.p = new Float32Array(cap * 12); this.n = new Int8Array(cap * 12); this.uv = new Float32Array(cap * 8); this.c = new Float32Array(cap * 12);
    if (old) { this.p.set(old[0]); this.n.set(old[1]); this.uv.set(old[2]); this.c.set(old[3]); }
  }
  get empty() { return this.q === 0; }
  quad(v, nx, ny, nz, uvs, col) {
    if (this.q === this.cap) this.alloc(this.cap * 2);
    const q = this.q++, o3 = q * 12, o2 = q * 8, p = this.p, n = this.n, c = this.c, uv = this.uv;
    const bx = Math.round(nx * 127), by = Math.round(ny * 127), bz = Math.round(nz * 127), r = col.r, g = col.g, b = col.b;
    for (let k = 0; k < 12; k += 3) {
      p[o3 + k] = v[k]; p[o3 + k + 1] = v[k + 1]; p[o3 + k + 2] = v[k + 2];
      n[o3 + k] = bx; n[o3 + k + 1] = by; n[o3 + k + 2] = bz;
      c[o3 + k] = r; c[o3 + k + 1] = g; c[o3 + k + 2] = b;
    }
    for (let k = 0; k < 8; k++) uv[o2 + k] = uvs[k];
  }
  raw() {
    const q = this.q;
    return { q, p: this.p.slice(0, q * 12), n: this.n.slice(0, q * 12), uv: this.uv.slice(0, q * 8), c: this.c.slice(0, q * 12) };
  }
  geometry() { return geometryOf(this.raw()); }
}

const INDEX16 = new Map(), INDEX32 = new Map();
// every quad is two triangles over its four corners: the same index list for every geometry of q quads
function quadIndex(q) {
  const big = q * 4 > 65535, cache = big ? INDEX32 : INDEX16;
  let a = cache.get(q);
  if (!a) {
    a = big ? new Uint32Array(q * 6) : new Uint16Array(q * 6);
    for (let i = 0, b = 0; i < q * 6; i += 6, b += 4) { a[i] = b; a[i + 1] = b + 1; a[i + 2] = b + 2; a[i + 3] = b; a[i + 4] = b + 2; a[i + 5] = b + 3; }
    if (q < 4096) cache.set(q, a);
  }
  return a;
}

export function geometryOf(raw) {
  const g = new THREE.BufferGeometry();
  g.setAttribute("position", new THREE.BufferAttribute(raw.p, 3));
  g.setAttribute("normal", new THREE.BufferAttribute(raw.n, 3, true));
  g.setAttribute("uv", new THREE.BufferAttribute(raw.uv, 2));
  g.setAttribute("color", new THREE.BufferAttribute(raw.c, 3));
  g.setIndex(new THREE.BufferAttribute(quadIndex(raw.q), 1));
  if (raw.sphere) g.boundingSphere = new THREE.Sphere(new THREE.Vector3(raw.sphere[0], raw.sphere[1], raw.sphere[2]), raw.sphere[3]);
  else g.computeBoundingSphere();
  return g;
}

const V = new Float32Array(12), UV = new Float32Array(8);
const clamp01 = (v) => (v < 0 ? 0 : v > 1 ? 1 : v);
// One face of the box [x0,x1]x[y0,y1]x[z0,z1]; (s, t) per corner picks the matching part of the tile.
function face(buf, d, x0, y0, z0, x1, y1, z1, tile, uvTab, col, bx = 0, by = 0, bz = 0) {
  // local box coordinates inside the block (0..1) for cropping partial blocks
  const lx0 = x0 - bx, lx1 = x1 - bx, ly0 = y0 - by, ly1 = y1 - by, lz0 = z0 - bz, lz1 = z1 - bz;
  const u0 = uvTab ? uvTab[tile * 4] : 0, v0 = uvTab ? uvTab[tile * 4 + 1] : 0;
  const du = uvTab ? uvTab[tile * 4 + 2] - u0 : 0, dv = uvTab ? uvTab[tile * 4 + 3] - v0 : 0;
  const put = (k, x, y, z, s, t) => {
    V[k * 3] = x; V[k * 3 + 1] = y; V[k * 3 + 2] = z;
    UV[k * 2] = u0 + clamp01(s) * du; UV[k * 2 + 1] = v0 + clamp01(t) * dv;
  };
  switch (d) {
    case 0: put(0, x1, y0, z1, 1 - lz1, ly0); put(1, x1, y0, z0, 1 - lz0, ly0); put(2, x1, y1, z0, 1 - lz0, ly1); put(3, x1, y1, z1, 1 - lz1, ly1); break;
    case 1: put(0, x0, y0, z0, lz0, ly0); put(1, x0, y0, z1, lz1, ly0); put(2, x0, y1, z1, lz1, ly1); put(3, x0, y1, z0, lz0, ly1); break;
    case 2: put(0, x0, y1, z1, lx0, 1 - lz1); put(1, x1, y1, z1, lx1, 1 - lz1); put(2, x1, y1, z0, lx1, 1 - lz0); put(3, x0, y1, z0, lx0, 1 - lz0); break;
    case 3: put(0, x0, y0, z0, lx0, lz0); put(1, x1, y0, z0, lx1, lz0); put(2, x1, y0, z1, lx1, lz1); put(3, x0, y0, z1, lx0, lz1); break;
    case 4: put(0, x0, y0, z1, lx0, ly0); put(1, x1, y0, z1, lx1, ly0); put(2, x1, y1, z1, lx1, ly1); put(3, x0, y1, z1, lx0, ly1); break;
    default: put(0, x1, y0, z0, 1 - lx1, ly0); put(1, x0, y0, z0, 1 - lx0, ly0); put(2, x0, y1, z0, 1 - lx0, ly1); put(3, x1, y1, z0, 1 - lx1, ly1);
  }
  const n = DIRS[d];
  buf.quad(V, n[0], n[1], n[2], UV, col);
}

function crossQuads(buf, x, y, z, tile, uvTab, col) {
  const a = 0.08, b = 0.92, top = y + 0.95;
  const u0 = uvTab ? uvTab[tile * 4] : 0, v0 = uvTab ? uvTab[tile * 4 + 1] : 0, u1 = uvTab ? uvTab[tile * 4 + 2] : 0, v1 = uvTab ? uvTab[tile * 4 + 3] : 0;
  const uvs = [u0, v0, u1, v0, u1, v1, u0, v1];
  buf.quad([x + a, y, z + a, x + b, y, z + b, x + b, top, z + b, x + a, top, z + a], 0.7, 0, -0.7, uvs, col);
  buf.quad([x + a, y, z + b, x + b, y, z + a, x + b, top, z + a, x + a, top, z + b], 0.7, 0, 0.7, uvs, col);
}

// Water gets darker with depth, the same way in the near box and in every far ring, so their edges match.
// depth counts the water blocks of the column from the surface down, the surface block included.
export const wetDark = (depth) => 1 - Math.min(depth, 24) / 48;
const WETTISH = /(^|:)(water|bubble_column)(\[|$)|kelp|seagrass/;

// ------------------------------------------------------------------ materials
export function makeMaterials(atlas, clipPlane, mats) {
  const reg = (m) => { m.clippingPlanes = [clipPlane]; m.userData.baseOpacity = m.opacity; m.userData.baseTransparent = m.transparent; mats.push(m); return m; };
  const map = atlas ? atlas.tex : null;
  return {
    solid: reg(new THREE.MeshLambertMaterial({ map, vertexColors: true, alphaTest: map ? 0.5 : 0 })),
    cross: reg(new THREE.MeshLambertMaterial({ map, vertexColors: true, alphaTest: map ? 0.5 : 0, side: THREE.DoubleSide })),
    glass: reg(new THREE.MeshLambertMaterial({ map, vertexColors: true, transparent: true, opacity: map ? 1 : 0.35, depthWrite: false })),
    water: reg(new THREE.MeshLambertMaterial({ map, vertexColors: true, transparent: true, opacity: 0.8, depthWrite: false })),
    // water in 3D: opaque (the far rings know only its surface, see-through would show the sky there)
    waterDeep: reg(new THREE.MeshLambertMaterial({ map, vertexColors: true })),
    flat: reg(new THREE.MeshLambertMaterial({ vertexColors: true })),
  };
}

// ------------------------------------------------------------------ real block models
// Corners per face direction (atlas order), as top-left, top-right, bottom-right, bottom-left seen from outside;
// each entry picks [x, y, z] from the element box: 0 = from, 1 = to.
const CORNERS = [
  [[1, 1, 1], [1, 1, 0], [1, 0, 0], [1, 0, 1]], // +x east
  [[0, 1, 0], [0, 1, 1], [0, 0, 1], [0, 0, 0]], // -x west
  [[0, 1, 0], [1, 1, 0], [1, 1, 1], [0, 1, 1]], // +y up
  [[0, 0, 1], [1, 0, 1], [1, 0, 0], [0, 0, 0]], // -y down
  [[0, 1, 1], [1, 1, 1], [1, 0, 1], [0, 0, 1]], // +z south
  [[1, 1, 0], [0, 1, 0], [0, 0, 0], [1, 0, 0]], // -z north
];
const rotX = ([x, y, z]) => [x, z, -y]; // x 90: up -> north
const rotY = ([x, y, z]) => [-z, y, x]; // y 90: north -> east
const dirIndex = (v) => DIRS.findIndex((d) => d[0] === Math.round(v[0]) && d[1] === Math.round(v[1]) && d[2] === Math.round(v[2]));
// wall sides default to "none" and the post to up=true; everything else uses DEFAULTS
const defaultOf = (name, k) => (name.endsWith("_wall") ? (k === "up" ? "true" : ["north", "east", "south", "west"].includes(k) ? "none" : DEFAULTS[k]) : DEFAULTS[k]);

function matches(when, name, props) {
  if (!when) return true;
  if (when.OR) return when.OR.some((w) => matches(w, name, props));
  if (when.AND) return when.AND.every((w) => matches(w, name, props));
  return Object.entries(when).every(([k, v]) => String(v).split("|").includes(props[k] !== undefined ? props[k] : defaultOf(name, k)));
}

// The quads of a block state from its real model, in block units (0..1), or null when the model has no geometry
// (water, lava, chests and other blocks the game draws as entities).
function modelQuads(atlas, state) {
  if (!atlas || !atlas.meta.shapes) return null;
  const { name, props } = parse(state);
  const sh = atlas.meta.shapes[name];
  if (!sh) return null;
  let parts = [];
  if (sh.v) {
    let best = null, bestScore = -Infinity;
    for (const [when, refs] of sh.v) {
      let sc = 0;
      for (const [k, v] of Object.entries(when)) sc += (props[k] !== undefined ? props[k] : defaultOf(name, k)) === v ? 4 : -50;
      if (sc > bestScore) { bestScore = sc; best = refs; }
    }
    parts = best || [];
  } else {
    parts = sh.m.filter(([when]) => matches(when, name, props)).map(([, m, x, y]) => [m, x, y]);
  }
  const quads = [];
  let full = false;
  for (const [m, rx, ry] of parts) {
    const els = atlas.meta.models[m] || [];
    if (els.length === 1 && els[0][6] === null && els[0][7].length === 6 && els[0].slice(0, 6).join() === "0,0,0,16,16,16") full = true;
    for (const el of els) {
      const from = el.slice(0, 3), to = el.slice(3, 6), rot = el[6];
      for (const [d, tile, u1, v1, u2, v2, frot, cull] of el[7]) {
        let pts = CORNERS[d].map((c) => [c[0] ? to[0] : from[0], c[1] ? to[1] : from[1], c[2] ? to[2] : from[2]]);
        if (rot) pts = pts.map((p) => rotateElement(p, rot));
        // the variant's rotation, around the block centre
        pts = pts.map((p) => {
          let v = [p[0] - 8, p[1] - 8, p[2] - 8];
          for (let k = 0; k < ((rx / 90) & 3); k++) v = rotX(v);
          for (let k = 0; k < ((ry / 90) & 3); k++) v = rotY(v);
          return [(v[0] + 8) / 16, (v[1] + 8) / 16, (v[2] + 8) / 16];
        });
        let cd = cull;
        if (cd >= 0) {
          let v = DIRS[cd];
          for (let k = 0; k < ((rx / 90) & 3); k++) v = rotX(v);
          for (let k = 0; k < ((ry / 90) & 3); k++) v = rotY(v);
          cd = dirIndex(v);
        }
        const uvc = [[u1, v1], [u2, v1], [u2, v2], [u1, v2]];
        const r = ((frot / 90) | 0) & 3;
        const uv = [0, 1, 2, 3].map((k) => uvc[(k - r + 4) & 3]);
        quads.push({ pts, uv, tile, cull: cd });
      }
    }
  }
  if (!quads.length) return null;
  const alpha = atlas.meta.alpha;
  const opaque = full && quads.every((q) => alpha[q.tile] === 0);
  return { quads, full, opaque };
}

function rotateElement(p, [ox, oy, oz, axis, angle, rescale]) {
  const a = (angle * Math.PI) / 180, c = Math.cos(a), s = Math.sin(a);
  let x = p[0] - ox, y = p[1] - oy, z = p[2] - oz;
  const k = rescale ? 1 / Math.cos(Math.abs(a)) : 1;
  if (axis === 0) { [y, z] = [y * c - z * s, y * s + z * c]; y *= k; z *= k; }
  else if (axis === 1) { [x, z] = [x * c + z * s, -x * s + z * c]; x *= k; z *= k; }
  else { [x, y] = [x * c - y * s, x * s + y * c]; x *= k; y *= k; }
  return [x + ox, y + oy, z + oz];
}

const P4 = new Float32Array(12), U4 = new Float32Array(8);
function modelQuad(buf, q, wx, wy, wz, uvTab, col) {
  // stored top-left, top-right, bottom-right, bottom-left; drawn bottom-left first so the winding faces out
  const order = [3, 2, 1, 0];
  const u0 = uvTab[q.tile * 4], v0 = uvTab[q.tile * 4 + 1], du = uvTab[q.tile * 4 + 2] - u0, dv = uvTab[q.tile * 4 + 3] - v0;
  for (let k = 0; k < 4; k++) {
    const p = q.pts[order[k]], t = q.uv[order[k]];
    P4[k * 3] = wx + p[0]; P4[k * 3 + 1] = wy + p[1]; P4[k * 3 + 2] = wz + p[2];
    U4[k * 2] = u0 + (t[0] / 16) * du; U4[k * 2 + 1] = v0 + (1 - t[1] / 16) * dv;
  }
  const ax = P4[3] - P4[0], ay = P4[4] - P4[1], az = P4[5] - P4[2];
  const bx = P4[9] - P4[0], by = P4[10] - P4[1], bz = P4[11] - P4[2];
  const nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx;
  const len = Math.hypot(nx, ny, nz) || 1;
  buf.quad(P4, nx / len, ny / len, nz / len, U4, col);
}

// ------------------------------------------------------------------ near: every block
const strHash = (str) => { let h = 2166136261; for (let i = 0; i < str.length; i++) h = Math.imul(h ^ str.charCodeAt(i), 16777619); return h >>> 0; };
const OUTSIDE = 0x9e3779b9;

/** The parts of one column or far tile as three.js meshes in a group, or null when there is nothing to draw.
 * parts: {solid, cross, glass, wet, flat}, each the raw() of a Buf or null. */
export function partsObject(parts, M) {
  const g = new THREE.Group();
  if (parts.solid) g.add(new THREE.Mesh(geometryOf(parts.solid), M.solid));
  if (parts.cross) g.add(new THREE.Mesh(geometryOf(parts.cross), M.cross));
  if (parts.glass) { const m = new THREE.Mesh(geometryOf(parts.glass), M.glass); m.renderOrder = 1; g.add(m); }
  // opaque and darker with depth, exactly like the far rings: see-through water showed the sand under it and
  // made light patches that ended in a hard line at the edge of the box
  if (parts.wet) g.add(new THREE.Mesh(geometryOf(parts.wet), M.waterDeep || M.water));
  if (parts.flat) g.add(new THREE.Mesh(geometryOf(parts.flat), M.flat));
  return g.children.length ? g : null;
}

/** Disposes the geometries under an object (materials are shared and stay). */
export function disposeObject(o) { o.traverse((c) => { if (c.geometry) c.geometry.dispose(); }); }

// The blocks of the near box and how to mesh one 32 x 32 column of it into plain arrays. No scene objects, so a
// worker (mesher.js) runs it as well as the page (buildNear). Columns sit on the box's own grid: key [cx0, cz0].
// skipBottom: leave out the faces under the box (the 3D map never looks at them from below; the replay can).
export function nearCore(blocks, off, atlas, { skipBottom = false } = {}) {
  const [sx, sy, sz] = blocks.size, [bx, by, bz] = blocks.origin;
  const idx = decode(blocks);
  const palette = blocks.palette;
  const styles = palette.map((s) => style(s));
  const looks = palette.map((s, i) => lookOf(atlas, s, styles[i]));
  // the real model where there is one (not for water and lava: the game draws fluids itself)
  const tplFor = (s, st) => (st.kind === KIND.WATER || st.kind === KIND.LAVA || st.kind === KIND.SKIP ? null : modelQuads(atlas, s));
  const tpls = palette.map((s, i) => tplFor(s, styles[i]));
  const hashes = palette.map(strHash);
  const wetIdx = palette.map((s, i) => styles[i].kind === KIND.WATER || WETTISH.test(s));
  const uvTab = atlas ? atlas.uv : null;
  const at = (x, y, z) => (x < 0 || y < 0 || z < 0 || x >= sx || y >= sy || z >= sz ? 0 : idx[x + sx * (z + sz * y)]);
  const alpha = atlas ? atlas.meta.alpha : null;
  // a neighbour hides a face when it is an opaque full block, or the same full see-through block (leaves, glass)
  const hides = (self, other) => {
    const t = tpls[other];
    if (t) return t.opaque || (other === self && t.full);
    if (other === self) return styles[other].kind !== KIND.CROSS && styles[other].box[4] === 1 && (styles[other].solid || styles[other].kind !== KIND.FULL);
    return looks[other].opaque && styles[other].kind === KIND.FULL;
  };
  const white = new THREE.Color(1, 1, 1);
  const ax = bx - off.x, ay = by - off.y, az = bz - off.z;
  const water = new THREE.Color(0.25, 0.45, 0.95);
  const depthAt = (x, y, z) => { let d = 0; while (y - d >= 0 && wetIdx[at(x, y - d, z)]) d++; return d; };
  const shade = new THREE.Color();
  const raw = (b) => (b.empty ? null : b.raw());

  // The meshes of one column as raw arrays {solid, cross, glass, wet}, or null when it is empty.
  const columnParts = (cx0, cz0) => {
    const solid = new Buf(), cross = new Buf(), glass = new Buf(), wet = new Buf();
    for (let y = 0; y < sy; y++) for (let z = cz0; z < Math.min(sz, cz0 + COLUMN); z++) for (let x = cx0; x < Math.min(sx, cx0 + COLUMN); x++) {
      const i = idx[x + sx * (z + sz * y)];
      const st = styles[i];
      if (st.kind === KIND.SKIP) continue;
      const lk = looks[i];
      const wx = ax + x, wy = ay + y, wz = az + z;
      const tpl = tpls[i];
      if (tpl) {
        for (const q of tpl.quads) {
          if (q.cull >= 0) {
            const dd = DIRS[q.cull];
            const n = at(x + dd[0], y + dd[1], z + dd[2]);
            if (n !== 0 && hides(i, n)) continue;
          }
          modelQuad(alpha[q.tile] === 2 ? glass : solid, q, wx, wy, wz, uvTab, white);
        }
        continue;
      }
      if (st.kind === KIND.CROSS) { crossQuads(cross, wx, wy, wz, lk.x, uvTab, lk.tint); continue; }
      const b = st.kind === KIND.WATER ? [0, 0, 0, 1, at(x, y + 1, z) === i ? 1 : 0.875, 1] : st.kind === KIND.FULL ? st.box : [0, 0, 0, 1, 1, 1];
      const buf = st.kind === KIND.WATER ? wet : (st.kind === KIND.GLASS || lk.translucent) ? glass : solid;
      const col = st.kind === KIND.WATER && !atlas ? water : lk.tint;
      const full = b[0] === 0 && b[1] === 0 && b[2] === 0 && b[3] === 1 && b[4] === 1 && b[5] === 1;
      for (let d = 0; d < 6; d++) {
        if (d === 3 && y === 0 && skipBottom) continue;
        const dd = DIRS[d], dx = dd[0], dy = dd[1], dz = dd[2];
        if (full || (d === 3 && b[1] === 0) || (d === 2 && b[4] === 1)) {
          const n = at(x + dx, y + dy, z + dz);
          if (n !== 0 && hides(i, n)) continue;
          if (st.kind === KIND.WATER && n !== 0 && styles[n].kind === KIND.WATER) continue;
        }
        if (st.kind === KIND.WATER) {
          // water only shows where it meets air: inner faces against stairs, slabs and plants made see-through stripes
          const n = at(x + dx, y + dy, z + dz);
          // the box edge is not air: the water goes on outside, so no wall of water there
          const ox = x + dx, oz = z + dz;
          if (ox < 0 || oz < 0 || ox >= sx || oz >= sz) continue;
          if (n !== 0 && styles[n].kind !== KIND.SKIP && !(d === 2 && styles[n].kind !== KIND.WATER && !tpls[n]?.full)) continue;
        }
        const c = st.kind === KIND.WATER && d === 2 ? shade.copy(col).multiplyScalar(wetDark(depthAt(x, y, z))) : col;
        face(buf, d, wx + b[0], wy + b[1], wz + b[2], wx + b[3], wy + b[4], wz + b[5], lk.f[d], uvTab, c, wx, wy, wz);
      }
    }
    if (solid.empty && cross.empty && glass.empty && wet.empty) return null;
    return { solid: raw(solid), cross: raw(cross), glass: raw(glass), wet: raw(wet) };
  };

  // What a column's meshes depend on: its blocks and the ring around it (by block state, so two payloads with
  // different palettes agree), and the box's height. Equal hashes: the old meshes can stay.
  const columnHash = (cx0, cz0) => {
    let h1 = 2166136261 ^ sy, h2 = 0x811c9dc5 ^ (by * 31);
    for (let y = 0; y < sy; y++) for (let z = cz0 - 1; z <= cz0 + COLUMN; z++) for (let x = cx0 - 1; x <= cx0 + COLUMN; x++) {
      const v = x < 0 || z < 0 || x >= sx || z >= sz ? OUTSIDE : hashes[idx[x + sx * (z + sz * y)]];
      h1 = Math.imul(h1 ^ v, 16777619);
      h2 = Math.imul(h2 + v, 2246822519) ^ (h2 >>> 13);
    }
    return `${by}:${sy}:${(h1 >>> 0).toString(36)}:${(h2 >>> 0).toString(36)}`;
  };

  const columns = [];
  for (let cz0 = 0; cz0 < sz; cz0 += COLUMN) for (let cx0 = 0; cx0 < sx; cx0 += COLUMN) columns.push([cx0, cz0]);

  // Live changes: set a block; returns the columns to mesh again (a neighbour too when it sits on the edge).
  const palIndex = new Map(palette.map((p, i) => [p, i]));
  const stateIndex = (state) => {
    let i = palIndex.get(state);
    if (i === undefined) {
      i = palette.length;
      palette.push(state); palIndex.set(state, i);
      const st = style(state);
      styles.push(st); looks.push(lookOf(atlas, state, st)); tpls.push(tplFor(state, st)); hashes.push(strHash(state));
      wetIdx.push(st.kind === KIND.WATER || WETTISH.test(state));
    }
    return i;
  };
  const setBlock = (wx, wy, wz, state) => {
    const x = Math.floor(wx) - bx, y = Math.floor(wy) - by, z = Math.floor(wz) - bz;
    if (x < 0 || y < 0 || z < 0 || x >= sx || y >= sy || z >= sz) return null;
    idx[x + sx * (z + sz * y)] = stateIndex(state);
    const out = new Map();
    for (const dx of [-1, 0, 1]) for (const dz of [-1, 0, 1]) {
      const X = x + dx, Z = z + dz;
      if (X < 0 || Z < 0 || X >= sx || Z >= sz) continue;
      const k = [Math.floor(X / COLUMN) * COLUMN, Math.floor(Z / COLUMN) * COLUMN];
      out.set(k.join(","), k);
    }
    return [...out.values()];
  };

  const groundBelow = (wx, wy, wz) => {
    const x = Math.floor(wx) - bx, z = Math.floor(wz) - bz;
    if (x < 0 || z < 0 || x >= sx || z >= sz) return null;
    for (let y = Math.min(sy - 1, Math.floor(wy + 0.01) - by); y >= 0; y--) {
      const i = at(x, y, z);
      const st = styles[i];
      if (st.kind === KIND.SKIP || st.kind === KIND.CROSS) continue;
      if (palette[i] === "?") return null;
      const topY = by + y + (st.kind === KIND.FULL ? st.box[4] : st.kind === KIND.WATER ? 0.88 : 1);
      if (topY <= wy + 0.01) return topY;
    }
    return null;
  };
  return { columnParts, columnHash, columns, setBlock, groundBelow, idx, styles, looks, size: [sx, sy, sz], origin: [bx, by, bz],
    shift: [ax, ay, az], minY: by, maxY: by + sy - 1, rect: { x0: bx, z0: bz, x1: bx + sx, z1: bz + sz } };
}

// The near box as three.js objects, built here on the page (the 3D replay). Each 32 x 32 column is a THREE.LOD:
// real blocks close by, a 2x coarser flat-coloured version further away.
// lazy = [worldX, worldZ]: build no column yet; step() builds the next one, nearest to that point first (for a view that
// should show the blocks around the camera before the rest, in slices that keep the page responsive).
export function buildNear(blocks, off, M, atlas, coarseAt = NEAR_COARSE_AT, lazy = null) {
  const core = nearCore(blocks, off, atlas);
  const [sx, sy, sz] = core.size, [bx, , bz] = core.origin, [ax, ay, az] = core.shift;
  const group = new THREE.Group();
  const buildColumn = (cx0, cz0) => {
    const parts = core.columnParts(cx0, cz0);
    const fine = parts && partsObject(parts, M);
    if (!fine) return null;
    const coarse = coarseAt < Infinity ? coarseColumn(core.idx, sx, sy, sz, cx0, cz0, core.styles, core.looks, ax, ay, az, M) : null;
    const lod = new THREE.LOD();
    lod.addLevel(fine, 0);
    if (coarse) lod.addLevel(coarse, coarseAt);
    // LOD measures from the object's position: put it at the column's centre
    lod.position.set(ax + cx0 + COLUMN / 2, 0, az + cz0 + COLUMN / 2);
    for (const c of [fine, coarse]) if (c) c.position.set(-(ax + cx0 + COLUMN / 2), 0, -(az + cz0 + COLUMN / 2));
    return lod;
  };
  const columns = new Map();
  const queue = core.columns.slice();
  const addColumn = (cx0, cz0) => {
    const key = `${cx0},${cz0}`;
    if (columns.has(key)) return;
    const lod = buildColumn(cx0, cz0);
    if (lod) { group.add(lod); columns.set(key, lod); }
  };
  const step = () => {
    const c = queue.shift();
    if (!c) return false;
    addColumn(c[0], c[1]);
    return true;
  };
  if (lazy) {
    const d = ([cx0, cz0]) => Math.hypot(bx + cx0 + COLUMN / 2 - lazy[0], bz + cz0 + COLUMN / 2 - lazy[1]);
    queue.sort((a, b) => d(a) - d(b));
  } else {
    while (step());
  }

  // Live changes: set a block and rebuild only the columns it touches.
  const dirty = new Map();
  const setBlock = (wx, wy, wz, state) => {
    const keys = core.setBlock(wx, wy, wz, state);
    if (!keys) return false;
    for (const k of keys) dirty.set(k.join(","), k);
    return true;
  };
  const flush = () => {
    const n = dirty.size;
    for (const [key, [cx0, cz0]] of dirty) {
      const old = columns.get(key);
      if (old) { group.remove(old); disposeObject(old); columns.delete(key); }
      const lod = buildColumn(cx0, cz0);
      if (lod) { group.add(lod); columns.set(key, lod); }
    }
    dirty.clear();
    return n;
  };
  return { group, groundBelow: core.groundBelow, setBlock, flush, step, remaining: () => queue.length, minY: core.minY, maxY: core.maxY, rect: core.rect };
}

// 2x2x2 blocks per cube, the most common visible block, flat colour.
function coarseColumn(idx, sx, sy, sz, cx0, cz0, styles, looks, ax, ay, az, M) {
  const w = COLUMN / 2, hgt = Math.ceil(sy / 2);
  const grid = new Int32Array(w * w * hgt).fill(-1);
  const wtop = new Float32Array(w * w * hgt);
  const counts = new Map();
  for (let y = 0; y < hgt; y++) for (let z = 0; z < w; z++) for (let x = 0; x < w; x++) {
    counts.clear();
    for (let k = 0; k < 8; k++) {
      const X = cx0 + x * 2 + (k & 1), Y = y * 2 + ((k >> 1) & 1), Z = cz0 + z * 2 + (k >> 2);
      if (X >= sx || Y >= sy || Z >= sz) continue;
      const i = idx[X + sx * (Z + sz * Y)];
      const kd = styles[i].kind;
      if (kd === KIND.SKIP || kd === KIND.CROSS) continue;
      counts.set(i, (counts.get(i) || 0) + 1);
    }
    let best = -1, bn = 0;
    for (const [i, n] of counts) if (n > bn) { bn = n; best = i; }
    grid[x + w * (z + w * y)] = best;
    if (best >= 0 && styles[best].kind === KIND.WATER) {
      // the surface of the water sits at 7/8 of its top block, like the real blocks: not a full cube
      let top = 0;
      for (let k = 0; k < 8; k++) {
        const X = cx0 + x * 2 + (k & 1), Y = y * 2 + ((k >> 1) & 1), Z = cz0 + z * 2 + (k >> 2);
        if (X < sx && Y < sy && Z < sz && styles[idx[X + sx * (Z + sz * Y)]].kind === KIND.WATER) top = Math.max(top, Y - y * 2 + 1);
      }
      wtop[x + w * (z + w * y)] = top - 0.125;
    }
  }
  const g = (x, y, z) => (x < 0 || y < 0 || z < 0 || x >= w || y >= hgt || z >= w ? -1 : grid[x + w * (z + w * y)]);
  const buf = new Buf();
  for (let y = 0; y < hgt; y++) for (let z = 0; z < w; z++) for (let x = 0; x < w; x++) {
    const i = g(x, y, z);
    if (i < 0) continue;
    const lk = looks[i];
    const X = ax + cx0 + x * 2, Y = ay + y * 2, Z = az + cz0 + z * 2;
    if (styles[i].kind === KIND.WATER) { // only a top, lower than a full cube: walls made a lighter, taller band
      if (g(x, y + 1, z) < 0) face(buf, 2, X, Y + wtop[x + w * (z + w * y)], Z, X + 2, Y + wtop[x + w * (z + w * y)], Z + 2, 0, null, lk.top);
      continue;
    }
    for (let d = 0; d < 6; d++) {
      const [dx, dy, dz] = DIRS[d];
      if (g(x + dx, y + dy, z + dz) >= 0) continue;
      face(buf, d, X, Y, Z, X + 2, Y + 2, Z + 2, 0, null, d === 2 ? lk.top : lk.side);
    }
  }
  return buf.empty ? null : new THREE.Mesh(buf.geometry(), M.flat);
}

// ------------------------------------------------------------------ far: the surface out to 1024 blocks
function b64(s, Type) {
  const bin = atob(s);
  const bytes = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
  return new Type(bytes.buffer);
}

// The far surface as raw parts, one {solid, wet, flat} per tile of 64 x 64 cells.
// pick = [k, n]: only every n-th tile from the k-th on (a share for one of n workers).
// only = rect: just the first level inside that rect, flat colour (a quick stand-in for the near box while it builds).
export function farParts(terrain, off, atlas, nearRect, pick = null, only = null) {
  const out = [];
  let tileNo = 0;
  const names = terrain.names || [];
  const looks = names.map((n) => lookOf(atlas, n, style(n)));
  const isWater = names.map((n) => n === "water" || n === "bubble_column" || n.includes("kelp") || n.includes("seagrass"));
  const uvTab = atlas ? atlas.uv : null;
  let hole = nearRect;
  const holes = (lk, d) => (atlas && atlas.meta.alpha[lk.f[d]] === 1 ? [0, d === 2 ? lk.top : lk.side] : [lk.f[d], lk.tint]);
  const tmp = new THREE.Color();
  for (const L of only ? (terrain.levels || []).slice(0, 1) : terrain.levels || []) {
    const n = L.n, cell = L.cell;
    const H = b64(L.h, Int16Array), B = b64(L.b, Uint16Array), D = b64(L.d, Uint8Array);
    const inHole = (i, j) => {
      const x = L.x0 + i * cell, z = L.z0 + j * cell;
      return hole && x >= hole.x0 && x + cell <= hole.x1 && z >= hole.z0 && z + cell <= hole.z1;
    };
    const inOnly = (i, j) => {
      const x = L.x0 + i * cell, z = L.z0 + j * cell;
      return x >= only.x0 && x + cell <= only.x1 && z >= only.z0 && z + cell <= only.z1;
    };
    const known = only ? (i, j) => i >= 0 && j >= 0 && i < n && j < n && H[j * n + i] !== MISSING && inOnly(i, j)
      : (i, j) => i >= 0 && j >= 0 && i < n && j < n && H[j * n + i] !== MISSING && !inHole(i, j);
    const topOf = (k) => H[k] + (isWater[B[k]] ? 0.875 : 1);
    const colourOf = (k, side) => {
      const lk = looks[B[k]];
      tmp.copy(side ? lk.side : lk.top);
      if (isWater[B[k]] && !side) tmp.multiplyScalar(wetDark(D[k]));
      // a little variation per cell so large flat areas do not look painted
      const j = 0.94 + (((k * 2654435761) >>> 0) % 1000) / 1000 * 0.12;
      return tmp.multiplyScalar(j);
    };
    for (let tj = 0; tj < n; tj += TILE_CELLS) for (let ti = 0; ti < n; ti += TILE_CELLS) {
      if (pick && tileNo++ % pick[1] !== pick[0]) continue;
      const flat = new Buf();
      const tex = cell === 1 && atlas && !only ? new Buf() : null;
      const texWet = tex ? new Buf() : null;
      for (let j = tj; j < Math.min(n, tj + TILE_CELLS); j++) {
        let i = ti;
        while (i < Math.min(n, ti + TILE_CELLS)) {
          const k = j * n + i;
          if (!known(i, j)) { i++; continue; }
          const top = topOf(k);
          // flat: merge a run of cells with the same height and block into one top quad
          let r = i + 1;
          while (r < Math.min(n, ti + TILE_CELLS) && known(r, j) && H[j * n + r] === H[k] && B[j * n + r] === B[k] && D[j * n + r] === D[k]) r++;
          const x0 = L.x0 + i * cell - off.x, x1 = L.x0 + r * cell - off.x, z0 = L.z0 + j * cell - off.z, z1 = z0 + cell;
          if (!tex) face(flat, 2, x0, top - off.y, z0, x1, top - off.y, z1, 0, null, colourOf(k, false));
          for (let q = i; q < r; q++) {
            const kq = j * n + q;
            const qx0 = L.x0 + q * cell - off.x, qx1 = qx0 + cell;
            const tq = topOf(kq);
            if (tex) {
              const lk = looks[B[kq]];
              // see-through tiles (leaves) would show the sky through a single surface: flat colour there
              const [tile, col0] = holes(lk, 2);
              const col = isWater[B[kq]] ? col0.clone().multiplyScalar(wetDark(D[kq])) : col0;
              face(isWater[B[kq]] ? texWet : tex, 2, qx0, tq - off.y, z0, qx1, tq - off.y, z1, tile, uvTab, col, qx0, H[kq] - off.y, z0);
            }
            walls(flat, tex, q, j, kq, qx0, z0, tq);
          }
          i = r;
        }
      }
      function walls(flatBuf, texBuf, i, j, k, x0, z0, top) {
        // each cell draws its own sides where the neighbour is lower, or a skirt where there is no neighbour
        const sides = [[1, 0, 0], [-1, 0, 1], [0, 1, 4], [0, -1, 5]];
        for (const [di, dj, d] of sides) {
          const ni = i + di, nj = j + dj;
          let low;
          if (known(ni, nj)) {
            const nk = nj * n + ni;
            low = topOf(nk);
            if (low >= top) continue;
          } else {
            low = top - 6 * cell;
          }
          const X0 = d === 0 ? x0 + cell : x0, X1 = d === 1 ? x0 : x0 + cell;
          const Z0 = d === 4 ? z0 + cell : z0, Z1 = d === 5 ? z0 : z0 + cell;
          const xa = Math.min(X0, X1), xb = Math.max(X0, X1), za = Math.min(Z0, Z1), zb = Math.max(Z0, Z1);
          if (!texBuf) face(flatBuf, d, xa, low - off.y, za, xb, top - off.y, zb, 0, null, colourOf(k, true));
          else if (!isWater[B[k]]) {
            const lk = looks[B[k]];
            // one textured quad per block of height, so the texture is not stretched
            for (let y = Math.floor(top) - 1, m = 0; y + 1 > low && m < 16; y--, m++) {
              const ya = Math.max(y, low), yb = Math.min(y + 1, top);
              const [tile, col] = holes(lk, 0);
              face(texBuf, d, xa, ya - off.y, za, xb, yb - off.y, zb, tile, uvTab, col, xa, y - off.y, za);
            }
          }
        }
      }
      if (flat.empty && (!tex || (tex.empty && texWet.empty))) continue;
      // level 1 sits right outside the near box: textured, no flat copy; coarser levels are flat colour
      if (tex) out.push({ solid: tex.empty ? null : tex.raw(), wet: texWet.empty ? null : texWet.raw() });
      else out.push({ flat: flat.raw() });
    }
    hole = { x0: L.x0, z0: L.z0, x1: L.x0 + n * cell, z1: L.z0 + n * cell };
  }
  return out;
}

/** The far surface as three.js objects (the 3D replay builds it on the page). */
export function buildFar(terrain, off, M, atlas, nearRect) {
  const group = new THREE.Group();
  for (const p of farParts(terrain, off, atlas, nearRect)) { const o = partsObject(p, M); if (o) group.add(o); }
  return group;
}
