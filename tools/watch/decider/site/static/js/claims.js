// DbsdwClaims on the live map: the "Basissen" panel (detections with Confirm / Deny) and the chunk outlines on the
// 2D map. Pending detections are yellow, confirmed blue, claimed chunks green, denied grey; chunks that are not
// offered (blocks of another team, next to a protected area, claimed by someone else) are hatched red. Clicking a
// chunk of the open pending detection ticks it off or on before confirming.
import { get, post } from "./api.js";
import { btn, confirmDialog, h, num, toast } from "./ui.js";

export const COLORS = { pending: "#f1c40f", confirmed: "#4ea3e8", claimed: "#46d17f", denied: "#97a3a0", declined: "#97a3a0",
  expired: "#97a3a0", failed: "#ef5a4b" };
const STATUS = { pending: "Wacht op staff", confirmed: "Aangeboden", claimed: "Geclaimd", denied: "Geweigerd",
  declined: "Speler zei nee", expired: "Verlopen", failed: "Mislukt" };
const WORLDS = { world: "Overworld", world_nether: "Nether", world_the_end: "End" };
const REASONS = { "foreign-blocks": "blokken van een ander team", "near-region": "naast een beschermd gebied", taken: "al geclaimd" };
const FILTERS = [["pending", "Wachtend"], ["confirmed", "Aangeboden"], ["", "Alles"]];
const parse = (k) => { const p = k.split(":"); return { w: p.slice(0, -2).join(":"), x: +p[p.length - 2], z: +p[p.length - 1] }; };
const worldName = (w) => WORLDS[w] || w;
const money = (v) => (v == null || v < 0 ? "te duur" : v === 0 ? "gratis" : "$" + num(Math.round(v)));
const ownerLabel = (d) => d.ownerName || (d.owner.startsWith("team:") ? "team " : "speler ") + d.owner.split(":")[1].slice(0, 8);

export function createBases({ onFocus, onOpen3d, onChange }) {
  let data = { enabled: true, detections: [], owners: [] };
  let filter = "pending", openId = null, loaded = false;
  const unticked = new Map(); // detection id -> Set of chunk keys
  const list = h("div", { class: "map-list bases-list" });
  const count = h("span", { class: "chip" }, "–");
  const select = h("select", { class: "bases-filter", "aria-label": "Welke basissen", onchange: () => { filter = select.value; render(); } },
    FILTERS.map(([v, l]) => h("option", { value: v }, l)));
  const section = h("section", { class: "bases" }, h("header", {}, h("h2", {}, "Basissen"), h("span", { class: "row" }, select, count)), list);

  const byId = (id) => data.detections.find((d) => d.id === id);
  const shown = () => data.detections.filter((d) => !filter || d.status === filter);

  async function load() {
    try {
      data = await get("/api/claims");
      loaded = true;
    } catch (e) {
      list.replaceChildren(h("p", { class: "map-empty" }, e.message));
      return;
    }
    render(); onChange?.();
  }

  function offered(d) {
    const off = unticked.get(d.id) || new Set();
    return d.chunks.filter((k) => !off.has(k));
  }

  async function decide(d, action) {
    const chunks = offered(d);
    const ok = await confirmDialog(action === "confirm"
      ? { title: `${chunks.length} chunks aanbieden?`, text: `${ownerLabel(d)} krijgt in het spel de vraag om deze basis te claimen (${worldName(d.world)}). Het model gaf alleen advies; jij beslist.`, ok: "Bevestigen", kind: "primary" }
      : { title: "Weigeren?", text: `${ownerLabel(d)} krijgt geen aanbod voor deze basis. Dezelfde chunks komen pas terug na 50 nieuwe blokken.`, ok: "Weigeren", kind: "danger" });
    if (!ok) return;
    try {
      const got = await post(`/api/claims/${encodeURIComponent(d.id)}/${action}`, action === "confirm" ? { unticked: [...(unticked.get(d.id) || [])] } : {});
      Object.assign(d, got);
      toast(action === "confirm" ? "Aanbod verstuurd naar de server." : "Geweigerd.");
    } catch (e) { toast(e.message, true); }
    render(); onChange?.();
  }

  function row(d) {
    const open = d.id === openId, pending = d.status === "pending";
    const markers = Object.entries(d.markers || {}).map(([k, n]) => `${n}× ${k.toLowerCase().replace(/_/g, " ")}`).join(", ") || "geen";
    const head = h("button", { type: "button", class: "who", onclick: () => openDetection(d.id, true) },
      h("i", { class: "bases-dot", dataset: { s: d.status } }),
      h("span", { class: "nm" }, h("b", {}, ownerLabel(d), d.kind === "expansion" ? " · uitbreiding" : ""),
        h("small", {}, `${worldName(d.world)} · ${d.chunks.length} chunks · ${money(d.price)} · ${Math.round((d.score || 0) * 100)}%`)));
    const out = h("div", { class: "map-player bases-row", "aria-selected": String(open) }, head);
    if (!open) return out;
    const refused = Object.entries(d.refused || {});
    const off = unticked.get(d.id) || new Set();
    out.append(h("div", { class: "bases-detail" },
      h("p", {}, h("b", {}, STATUS[d.status] || d.status), d.decidedBy ? ` door ${String(d.decidedBy).replace(/^(site|discord):/, "")}` : ""),
      h("p", {}, `${num(d.blocks)} blokken · markers: ${markers}`),
      d.ai ? h("p", { class: "muted" }, `Model: ${d.ai} (alleen advies)`) : null,
      refused.length ? h("p", { class: "muted" }, "Niet aangeboden: ", refused.map(([k, r]) => `${parse(k).x * 16 + 8}, ${parse(k).z * 16 + 8} (${REASONS[r] || r})`).join("; ")) : null,
      pending && d.world === "world" ? h("p", { class: "muted" }, off.size ? `${off.size} chunk(s) uitgevinkt. Klik op een chunk om hem aan of uit te vinken.` : "Klik op een chunk op de kaart om hem uit te vinken.") : null,
      h("div", { class: "row" },
        pending ? btn(`Bevestigen (${offered(d).length})`, { kind: "primary small", disabled: !offered(d).length, onclick: () => decide(d, "confirm") }) : null,
        pending ? btn("Weigeren", { kind: "danger small", onclick: () => decide(d, "deny") }) : null,
        btn("3D", { kind: "ghost small", icon: "cube", onclick: () => onOpen3d?.(d) }))));
    return out;
  }

  function render() {
    if (!data.enabled) { list.replaceChildren(h("p", { class: "map-empty" }, "Claims staan uit op deze decider.")); count.textContent = "–"; return; }
    const rows = shown();
    count.textContent = String(data.detections.filter((d) => d.status === "pending").length);
    if (!rows.length) { list.replaceChildren(h("p", { class: "map-empty" }, loaded ? "Geen basissen hier." : "Laden…")); return; }
    list.replaceChildren(...rows.map(row));
    list.querySelector('[aria-selected="true"]')?.scrollIntoView({ block: "nearest" });
  }

  function openDetection(id, focus = false) {
    const d = byId(id);
    if (!d) return false;
    if (filter && d.status !== filter) { filter = ""; select.value = ""; }
    openId = openId === id && !focus ? null : id;
    render();
    if (focus || openId) {
      const [x, y, z] = d.center || [0, 64, 0];
      if (d.world === "world") onFocus?.(x, z, d); else onOpen3d?.(d);
      history.replaceState({}, "", `${location.pathname}${location.search}#claim=${encodeURIComponent(id)}`);
      void y;
    }
    onChange?.();
    return true;
  }

  // ---------------------------------------------------------------- the 2D overlay
  function chunkRect(ctx, toScreen, k) {
    const c = parse(k), [sx, sz] = toScreen(c.x * 16, c.z * 16), [ex, ez] = toScreen(c.x * 16 + 16, c.z * 16 + 16);
    return [sx, sz, ex - sx, ez - sz];
  }
  function hatch(ctx, r) {
    ctx.save(); ctx.beginPath(); ctx.rect(...r); ctx.clip();
    ctx.strokeStyle = "rgba(239,90,75,.65)"; ctx.lineWidth = 1.5;
    const step = Math.max(5, r[2] / 6);
    ctx.beginPath();
    for (let i = -r[3]; i < r[2]; i += step) { ctx.moveTo(r[0] + i, r[1] + r[3]); ctx.lineTo(r[0] + i + r[3], r[1]); }
    ctx.stroke(); ctx.restore();
    ctx.strokeStyle = "rgba(239,90,75,.9)"; ctx.lineWidth = 1.5; ctx.strokeRect(...r);
  }
  function draw(ctx, toScreen, scale) {
    if (!loaded) return;
    ctx.save();
    // claimed chunks (the plugin's state)
    for (const o of data.owners || []) {
      ctx.fillStyle = o.status === "UNCLAIMING" ? "rgba(241,196,15,.16)" : "rgba(70,209,127,.18)";
      ctx.strokeStyle = o.status === "UNCLAIMING" ? "rgba(241,196,15,.7)" : "rgba(70,209,127,.75)";
      ctx.lineWidth = 1;
      for (const k of o.chunks || []) {
        if (parse(k).w !== "world") continue;
        const r = chunkRect(ctx, toScreen, k);
        ctx.fillRect(...r); ctx.strokeRect(...r);
      }
    }
    const visible = data.detections.filter((d) => d.world === "world" && (d.id === openId || !filter || d.status === filter));
    for (const d of visible) {
      const open = d.id === openId, off = unticked.get(d.id) || new Set();
      for (const [k] of Object.entries(d.refused || {})) hatch(ctx, chunkRect(ctx, toScreen, k));
      for (const k of d.offered || d.chunks) {
        const r = chunkRect(ctx, toScreen, k);
        if (off.has(k)) { ctx.setLineDash([4, 4]); ctx.strokeStyle = "rgba(200,200,200,.8)"; ctx.lineWidth = 1.5; ctx.strokeRect(...r); ctx.setLineDash([]); continue; }
        ctx.fillStyle = COLORS[d.status] + (open ? "40" : "22");
        ctx.fillRect(...r);
        ctx.strokeStyle = COLORS[d.status]; ctx.lineWidth = open ? 2.5 : 1.5; ctx.strokeRect(...r);
      }
      if (scale < 0.6 || open) { // a label so small bases can be found when zoomed out
        const [sx, sz] = toScreen(d.center[0], d.center[2]);
        ctx.font = "600 12px Plex, system-ui, sans-serif"; ctx.textAlign = "center";
        const t = ownerLabel(d), w = ctx.measureText(t).width + 12;
        ctx.fillStyle = "rgba(14,20,16,.85)"; ctx.beginPath(); ctx.roundRect(sx - w / 2, sz - 9, w, 18, 5); ctx.fill();
        ctx.strokeStyle = COLORS[d.status]; ctx.lineWidth = 1.5; ctx.stroke();
        ctx.fillStyle = "#f2f6f0"; ctx.fillText(t, sx, sz + 4);
      }
    }
    ctx.restore();
  }

  /** A click on the 2D map at world (x, z): ticks a chunk of the open detection or opens the detection there. */
  function pick(x, z) {
    if (!loaded) return false;
    const k = `world:${Math.floor(x / 16)}:${Math.floor(z / 16)}`;
    const cur = byId(openId);
    if (cur && cur.status === "pending" && cur.chunks.includes(k)) {
      const off = unticked.get(cur.id) || new Set();
      if (off.has(k)) off.delete(k); else off.add(k);
      unticked.set(cur.id, off);
      render(); onChange?.();
      return true;
    }
    const hit = data.detections.find((d) => d.world === "world" && (!filter || d.status === filter) && d.chunks.includes(k));
    if (hit) { openDetection(hit.id); return true; }
    return false;
  }

  return { section, load, draw, pick, open: openDetection, get data() { return data; }, get openId() { return openId; } };
}
