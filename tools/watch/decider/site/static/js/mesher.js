// A worker that turns the 3D map's terrain payload into raw mesh arrays (world3d.js nearCore and farParts), so the
// page stays smooth and several cores build at once. meshpool.js runs a few of these.
//
// Messages in (handled strictly in order):
//   {t: "atlas", url}                     the atlas metadata to fetch (null: flat colours only)
//   {t: "world", id, text, off}           a new payload (JSON text) and the scene offset; drops the previous one
//   {t: "set", id, list: [[x,y,z,state]]} live block changes for world id
//   {t: "col", id, key: [cx0, cz0], hash} mesh one column; when its hash equals `hash` the old meshes can stay
//   {t: "far", id, pick, only}            mesh a share of the far surface (world3d.js farParts)
// Every "col" and "far" gets exactly one answer, {id, ...}; an error answers {id, error}, also every task after
// a failed "atlas" or "world".
import { atlasData, farParts, nearCore } from "./world3d.js";

let atlas = null, atlasError = null;
let world = null; // {id, terrain, off, near, rect}
let chain = Promise.resolve();

const buffersOf = (parts, list) => {
  for (const raw of Object.values(parts)) if (raw) list.push(raw.p.buffer, raw.n.buffer, raw.uv.buffer, raw.c.buffer);
  return list;
};

async function handle(m) {
  if (m.t === "atlas") {
    atlas = null; atlasError = null;
    if (m.url) {
      const res = await fetch(m.url, { credentials: "same-origin" });
      if (!res.ok) throw new Error(`atlas ${res.status}`);
      atlas = atlasData(await res.json());
    }
    return;
  }
  if (m.t === "world") {
    const terrain = JSON.parse(m.text);
    const near = nearCore(terrain.near, m.off, atlas, { skipBottom: true }); // the map never looks at the box from below
    world = { id: m.id, terrain, off: m.off, near };
    return;
  }
  if (m.t === "set") {
    if (world && world.id === m.id) for (const [x, y, z, state] of m.list) world.near.setBlock(x, y, z, state);
    return;
  }
  if (!world || world.id !== m.id) { postMessage({ id: m.id, stale: true }); return; }
  if (atlasError) throw new Error(`textures: ${atlasError}`);
  if (world.error) throw new Error(`payload: ${world.error}`);
  if (m.t === "col") {
    const [cx0, cz0] = m.key;
    const hash = world.near.columnHash(cx0, cz0);
    if (m.hash && m.hash === hash) { postMessage({ id: m.id, key: m.key, hash, same: true }); return; }
    const parts = world.near.columnParts(cx0, cz0);
    postMessage({ id: m.id, key: m.key, hash, parts }, parts ? buffersOf(parts, []) : []);
    return;
  }
  if (m.t === "far") {
    const list = farParts(world.terrain, world.off, atlas, world.near.rect, m.pick, m.only);
    const transfer = [];
    for (const p of list) buffersOf(p, transfer);
    postMessage({ id: m.id, list }, transfer);
    return;
  }
  throw new Error(`unknown message ${m.t}`);
}

self.onmessage = ({ data: m }) => {
  chain = chain.then(() => handle(m)).catch((e) => {
    // only tasks wait for an answer; a failed atlas, world or set shows up as errors on the tasks that follow
    const msg = String((e && e.message) || e);
    if (m.t === "col" || m.t === "far") postMessage({ id: m.id, error: msg });
    else if (m.t === "atlas") atlasError = msg;
    else if (m.t === "world") world = { id: m.id, error: msg };
    else console.error("mesher", m.t, e);
  });
};
