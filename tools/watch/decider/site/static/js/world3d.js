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
export async function loadAtlas() {
  try {
    const res = await fetch("/mc/atlas.json", { credentials: "same-origin" });
    if (!res.ok) return null;
    const meta = await res.json();
    const tex = await new THREE.TextureLoader().loadAsync("/mc/atlas.png");
    tex.colorSpace = THREE.SRGBColorSpace;
    tex.magFilter = THREE.NearestFilter;
    tex.minFilter = THREE.NearestMipmapLinearFilter;
    tex.generateMipmaps = true;
    tex.anisotropy = 4;
    const [W, H] = meta.size, pad = (meta.cell - meta.tile) / 2;
    const uv = new Float32Array(meta.colours.length * 4);
    meta.colours.forEach((_, i) => {
      const ox = (i % meta.cols) * meta.cell + pad, oy = Math.floor(i / meta.cols) * meta.cell + pad;
      uv[i * 4] = ox / W; uv[i * 4 + 1] = 1 - (oy + meta.tile) / H; uv[i * 4 + 2] = (ox + meta.tile) / W; uv[i * 4 + 3] = 1 - oy / H;
    });
    const linear = meta.colours.map(([r, g, b]) => new THREE.Color().setRGB(r / 255, g / 255, b / 255, THREE.SRGBColorSpace));
    return { meta, tex, uv, linear };
  } catch (e) {
    console.warn("no block textures", e);
    return null;
  }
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
class Buf {
  constructor() { this.p = []; this.n = []; this.uv = []; this.c = []; this.i = []; }
  get empty() { return this.i.length === 0; }
  quad(v, nx, ny, nz, uvs, col) {
    const base = this.p.length / 3;
    for (let k = 0; k < 4; k++) {
      this.p.push(v[k * 3], v[k * 3 + 1], v[k * 3 + 2]);
      this.n.push(nx, ny, nz);
      this.uv.push(uvs[k * 2], uvs[k * 2 + 1]);
      this.c.push(col.r, col.g, col.b);
    }
    this.i.push(base, base + 1, base + 2, base, base + 2, base + 3);
  }
  geometry() {
    const g = new THREE.BufferGeometry();
    g.setAttribute("position", new THREE.Float32BufferAttribute(this.p, 3));
    g.setAttribute("normal", new THREE.Float32BufferAttribute(this.n, 3));
    g.setAttribute("uv", new THREE.Float32BufferAttribute(this.uv, 2));
    g.setAttribute("color", new THREE.Float32BufferAttribute(this.c, 3));
    g.setIndex(this.p.length / 3 > 65535 ? new THREE.Uint32BufferAttribute(this.i, 1) : new THREE.Uint16BufferAttribute(this.i, 1));
    g.computeBoundingSphere();
    return g;
  }
}

const V = new Float32Array(12), UV = new Float32Array(8);
// One face of the box [x0,x1]x[y0,y1]x[z0,z1]; (s, t) per corner picks the matching part of the tile.
function face(buf, d, x0, y0, z0, x1, y1, z1, tile, uvTab, col, bx = 0, by = 0, bz = 0) {
  // local box coordinates inside the block (0..1) for cropping partial blocks
  const lx0 = x0 - bx, lx1 = x1 - bx, ly0 = y0 - by, ly1 = y1 - by, lz0 = z0 - bz, lz1 = z1 - bz;
  let c;
  switch (d) {
    case 0: c = [x1, y0, z1, 1 - lz1, ly0, x1, y0, z0, 1 - lz0, ly0, x1, y1, z0, 1 - lz0, ly1, x1, y1, z1, 1 - lz1, ly1]; break;
    case 1: c = [x0, y0, z0, lz0, ly0, x0, y0, z1, lz1, ly0, x0, y1, z1, lz1, ly1, x0, y1, z0, lz0, ly1]; break;
    case 2: c = [x0, y1, z1, lx0, 1 - lz1, x1, y1, z1, lx1, 1 - lz1, x1, y1, z0, lx1, 1 - lz0, x0, y1, z0, lx0, 1 - lz0]; break;
    case 3: c = [x0, y0, z0, lx0, lz0, x1, y0, z0, lx1, lz0, x1, y0, z1, lx1, lz1, x0, y0, z1, lx0, lz1]; break;
    case 4: c = [x0, y0, z1, lx0, ly0, x1, y0, z1, lx1, ly0, x1, y1, z1, lx1, ly1, x0, y1, z1, lx0, ly1]; break;
    default: c = [x1, y0, z0, 1 - lx1, ly0, x0, y0, z0, 1 - lx0, ly0, x0, y1, z0, 1 - lx0, ly1, x1, y1, z0, 1 - lx1, ly1];
  }
  const u0 = uvTab ? uvTab[tile * 4] : 0, v0 = uvTab ? uvTab[tile * 4 + 1] : 0;
  const du = uvTab ? uvTab[tile * 4 + 2] - u0 : 0, dv = uvTab ? uvTab[tile * 4 + 3] - v0 : 0;
  for (let k = 0; k < 4; k++) {
    V[k * 3] = c[k * 5]; V[k * 3 + 1] = c[k * 5 + 1]; V[k * 3 + 2] = c[k * 5 + 2];
    const s = Math.min(1, Math.max(0, c[k * 5 + 3])), t = Math.min(1, Math.max(0, c[k * 5 + 4]));
    UV[k * 2] = u0 + s * du; UV[k * 2 + 1] = v0 + t * dv;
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

// ------------------------------------------------------------------ materials
export function makeMaterials(atlas, clipPlane, mats) {
  const reg = (m) => { m.clippingPlanes = [clipPlane]; m.userData.baseOpacity = m.opacity; m.userData.baseTransparent = m.transparent; mats.push(m); return m; };
  const map = atlas ? atlas.tex : null;
  return {
    solid: reg(new THREE.MeshLambertMaterial({ map, vertexColors: true, alphaTest: map ? 0.5 : 0 })),
    cross: reg(new THREE.MeshLambertMaterial({ map, vertexColors: true, alphaTest: map ? 0.5 : 0, side: THREE.DoubleSide })),
    glass: reg(new THREE.MeshLambertMaterial({ map, vertexColors: true, transparent: true, opacity: map ? 1 : 0.35, depthWrite: false })),
    water: reg(new THREE.MeshLambertMaterial({ map, vertexColors: true, transparent: true, opacity: 0.8, depthWrite: false })),
    flat: reg(new THREE.MeshLambertMaterial({ vertexColors: true })),
  };
}

// ------------------------------------------------------------------ near: every block
export function buildNear(blocks, off, M, atlas) {
  const [sx, sy, sz] = blocks.size, [bx, by, bz] = blocks.origin;
  const idx = decode(blocks);
  const styles = blocks.palette.map((s) => style(s));
  const looks = blocks.palette.map((s, i) => lookOf(atlas, s, styles[i]));
  const uvTab = atlas ? atlas.uv : null;
  const at = (x, y, z) => (x < 0 || y < 0 || z < 0 || x >= sx || y >= sy || z >= sz ? 0 : idx[x + sx * (z + sz * y)]);
  // a neighbour hides a face when it is an opaque full block, or the same see-through block (leaves, glass, water)
  const hides = (self, other) => {
    if (other === self) return styles[other].kind !== KIND.CROSS && styles[other].box[4] === 1 && (styles[other].solid || styles[other].kind !== KIND.FULL);
    return looks[other].opaque && styles[other].kind === KIND.FULL;
  };
  const ax = bx - off.x, ay = by - off.y, az = bz - off.z;
  const group = new THREE.Group();
  const water = new THREE.Color(0.25, 0.45, 0.95);

  for (let cz0 = 0; cz0 < sz; cz0 += COLUMN) for (let cx0 = 0; cx0 < sx; cx0 += COLUMN) {
    const solid = new Buf(), cross = new Buf(), glass = new Buf(), wet = new Buf();
    for (let y = 0; y < sy; y++) for (let z = cz0; z < Math.min(sz, cz0 + COLUMN); z++) for (let x = cx0; x < Math.min(sx, cx0 + COLUMN); x++) {
      const i = idx[x + sx * (z + sz * y)];
      const st = styles[i];
      if (st.kind === KIND.SKIP) continue;
      const lk = looks[i];
      const wx = ax + x, wy = ay + y, wz = az + z;
      if (st.kind === KIND.CROSS) { crossQuads(cross, wx, wy, wz, lk.x, uvTab, lk.tint); continue; }
      const b = st.kind === KIND.WATER ? [0, 0, 0, 1, at(x, y + 1, z) === i ? 1 : 0.875, 1] : st.kind === KIND.FULL ? st.box : [0, 0, 0, 1, 1, 1];
      const buf = st.kind === KIND.WATER ? wet : (st.kind === KIND.GLASS || lk.translucent) ? glass : solid;
      const col = st.kind === KIND.WATER && !atlas ? water : lk.tint;
      const full = b[0] === 0 && b[1] === 0 && b[2] === 0 && b[3] === 1 && b[4] === 1 && b[5] === 1;
      for (let d = 0; d < 6; d++) {
        const [dx, dy, dz] = DIRS[d];
        if (full || (d === 3 && b[1] === 0) || (d === 2 && b[4] === 1)) {
          const n = at(x + dx, y + dy, z + dz);
          if (n !== 0 && hides(i, n)) continue;
          if (st.kind === KIND.WATER && n !== 0 && styles[n].kind === KIND.WATER) continue;
        }
        face(buf, d, wx + b[0], wy + b[1], wz + b[2], wx + b[3], wy + b[4], wz + b[5], lk.f[d], uvTab, col, wx, wy, wz);
      }
    }
    const fine = new THREE.Group();
    if (!solid.empty) fine.add(new THREE.Mesh(solid.geometry(), M.solid));
    if (!cross.empty) fine.add(new THREE.Mesh(cross.geometry(), M.cross));
    if (!glass.empty) { const m = new THREE.Mesh(glass.geometry(), M.glass); m.renderOrder = 1; fine.add(m); }
    if (!wet.empty) { const m = new THREE.Mesh(wet.geometry(), M.water); m.renderOrder = 2; fine.add(m); }
    if (!fine.children.length) continue;
    const coarse = coarseColumn(idx, sx, sy, sz, cx0, cz0, styles, looks, ax, ay, az, M);
    const lod = new THREE.LOD();
    lod.addLevel(fine, 0);
    if (coarse) lod.addLevel(coarse, NEAR_COARSE_AT);
    // LOD measures from the object's position: put it at the column's centre
    lod.position.set(ax + cx0 + COLUMN / 2, 0, az + cz0 + COLUMN / 2);
    for (const c of [fine, coarse]) if (c) c.position.set(-(ax + cx0 + COLUMN / 2), 0, -(az + cz0 + COLUMN / 2));
    group.add(lod);
  }

  const groundBelow = (wx, wy, wz) => {
    const x = Math.floor(wx) - bx, z = Math.floor(wz) - bz;
    if (x < 0 || z < 0 || x >= sx || z >= sz) return null;
    for (let y = Math.min(sy - 1, Math.floor(wy + 0.01) - by); y >= 0; y--) {
      const i = at(x, y, z);
      const st = styles[i];
      if (st.kind === KIND.SKIP || st.kind === KIND.CROSS) continue;
      if (blocks.palette[i] === "?") return null;
      const topY = by + y + (st.kind === KIND.FULL ? st.box[4] : st.kind === KIND.WATER ? 0.88 : 1);
      if (topY <= wy + 0.01) return topY;
    }
    return null;
  };
  return { group, groundBelow, minY: by, maxY: by + sy - 1, rect: { x0: bx, z0: bz, x1: bx + sx, z1: bz + sz } };
}

// 2x2x2 blocks per cube, the most common visible block, flat colour.
function coarseColumn(idx, sx, sy, sz, cx0, cz0, styles, looks, ax, ay, az, M) {
  const w = COLUMN / 2, hgt = Math.ceil(sy / 2);
  const grid = new Int32Array(w * w * hgt).fill(-1);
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
  }
  const g = (x, y, z) => (x < 0 || y < 0 || z < 0 || x >= w || y >= hgt || z >= w ? -1 : grid[x + w * (z + w * y)]);
  const buf = new Buf();
  for (let y = 0; y < hgt; y++) for (let z = 0; z < w; z++) for (let x = 0; x < w; x++) {
    const i = g(x, y, z);
    if (i < 0) continue;
    const lk = looks[i];
    const X = ax + cx0 + x * 2, Y = ay + y * 2, Z = az + cz0 + z * 2;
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

export function buildFar(terrain, off, M, atlas, nearRect) {
  const group = new THREE.Group();
  const names = terrain.names || [];
  const looks = names.map((n) => lookOf(atlas, n, style(n)));
  const isWater = names.map((n) => n === "water" || n === "bubble_column" || n.includes("kelp") || n.includes("seagrass"));
  const uvTab = atlas ? atlas.uv : null;
  let hole = nearRect;
  const holes = (lk, d) => (atlas && atlas.meta.alpha[lk.f[d]] === 1 ? [0, d === 2 ? lk.top : lk.side] : [lk.f[d], lk.tint]);
  const tmp = new THREE.Color();
  for (const L of terrain.levels || []) {
    const n = L.n, cell = L.cell;
    const H = b64(L.h, Int16Array), B = b64(L.b, Uint16Array), D = b64(L.d, Uint8Array);
    const inHole = (i, j) => {
      const x = L.x0 + i * cell, z = L.z0 + j * cell;
      return hole && x >= hole.x0 && x + cell <= hole.x1 && z >= hole.z0 && z + cell <= hole.z1;
    };
    const known = (i, j) => i >= 0 && j >= 0 && i < n && j < n && H[j * n + i] !== MISSING && !inHole(i, j);
    const topOf = (k) => H[k] + (isWater[B[k]] ? 0.875 : 1);
    const colourOf = (k, side) => {
      const lk = looks[B[k]];
      tmp.copy(side ? lk.side : lk.top);
      if (isWater[B[k]] && !side) tmp.multiplyScalar(1 - Math.min(D[k], 24) / 48);
      // a little variation per cell so large flat areas do not look painted
      const j = 0.94 + (((k * 2654435761) >>> 0) % 1000) / 1000 * 0.12;
      return tmp.multiplyScalar(j);
    };
    for (let tj = 0; tj < n; tj += TILE_CELLS) for (let ti = 0; ti < n; ti += TILE_CELLS) {
      const flat = new Buf();
      const tex = cell === 1 && atlas ? new Buf() : null;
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
          face(flat, 2, x0, top - off.y, z0, x1, top - off.y, z1, 0, null, colourOf(k, false).clone());
          for (let q = i; q < r; q++) {
            const kq = j * n + q;
            const qx0 = L.x0 + q * cell - off.x, qx1 = qx0 + cell;
            const tq = topOf(kq);
            if (tex) {
              const lk = looks[B[kq]];
              // see-through tiles (leaves) would show the sky through a single surface: flat colour there
              const [tile, col] = holes(lk, 2);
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
          face(flatBuf, d, xa, low - off.y, za, xb, top - off.y, zb, 0, null, colourOf(k, true).clone());
          if (texBuf && !isWater[B[k]]) {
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
      if (flat.empty) continue;
      // level 1 sits right outside the near box: textured, no flat copy; coarser levels are flat colour
      if (tex && !tex.empty) {
        group.add(new THREE.Mesh(tex.geometry(), M.solid));
        if (!texWet.empty) { const m = new THREE.Mesh(texWet.geometry(), M.water); m.renderOrder = 2; group.add(m); }
      } else {
        group.add(new THREE.Mesh(flat.geometry(), M.flat));
      }
    }
    hole = { x0: L.x0, z0: L.z0, x1: L.x0 + n * cell, z1: L.z0 + n * cell };
  }
  return group;
}
