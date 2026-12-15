// DbsdwClaims on the live map: the "Basissen" panel (detections with Confirm / Deny) and the chunk outlines on the
// 2D map. Pending detections are yellow, confirmed blue, claimed chunks green, denied grey; chunks that are not
// offered (blocks of another team, next to a protected area, claimed by someone else) are hatched red. Clicking a
// chunk of the open pending detection ticks it off or on before confirming; clicking a chunk next to the open base
// (waiting or protected) adds it, a dashed outline with a plus until it is confirmed or saved.
import { get, post } from "./api.js";
import { btn, confirmDialog, copy, h, num, toast } from "./ui.js";

export const COLORS = { pending: "#f1c40f", confirmed: "#4ea3e8", claimed: "#46d17f", denied: "#97a3a0", declined: "#97a3a0",
  expired: "#97a3a0", failed: "#ef5a4b", merged: "#97a3a0" };
const STATUS = { pending: "Wacht op staff", confirmed: "Beschermd", claimed: "Geclaimd", denied: "Geweigerd",
  declined: "Speler zei nee", expired: "Verlopen", failed: "Mislukt", merged: "Samengevoegd" };
const WORLDS = { world: "Overworld", world_nether: "Nether", world_the_end: "End" };
const REASONS = { "foreign-blocks": "blokken van een ander team", "near-region": "naast een beschermd gebied", taken: "al geclaimd" };
// The blocks that make a base (beds, storage, furnaces...): drawn on the 2D map over the open base, with a letter.
// Groups share a colour (GROUP_COLORS for the canvas, .bases-spot i[data-g] in the CSS for the list).
const GROUP_COLORS = { bed: "#ef5a4b", store: "#c99a4e", shulker: "#b07be0", oven: "#aab4b8", wood: "#c08552", magic: "#6c8cff", metal: "#8e979b", other: "#f2f6f0" };
const SPOTS = { BED: ["bed", "B", "bed"], CHEST: ["store", "K", "kist"], TRAPPED_CHEST: ["store", "K", "valkist"],
  BARREL: ["store", "T", "ton"], SHULKER_BOX: ["shulker", "S", "shulker"], FURNACE: ["oven", "O", "oven"],
  BLAST_FURNACE: ["oven", "O", "hoogoven"], SMOKER: ["oven", "O", "roker"], CRAFTING_TABLE: ["wood", "W", "werkbank"],
  DOOR: ["wood", "D", "deur"], ENCHANTING_TABLE: ["magic", "E", "betoveringstafel"], ANVIL: ["metal", "A", "aambeeld"],
  CHIPPED_ANVIL: ["metal", "A", "aambeeld"], DAMAGED_ANVIL: ["metal", "A", "aambeeld"], BREWING_STAND: ["magic", "Br", "brouwstandaard"],
  HOPPER: ["metal", "H", "trechter"], RESPAWN_ANCHOR: ["magic", "R", "respawn-anker"] };
const spot = (name) => SPOTS[name] || ["other", name[0], name.toLowerCase().replace(/_/g, " ")];
const FILTERS = [["pending", "Wachtend"], ["confirmed", "Beschermd"], ["denied", "Geweigerd"], ["", "Alles"]];
const parse = (k) => { const p = k.split(":"); return { w: p.slice(0, -2).join(":"), x: +p[p.length - 2], z: +p[p.length - 1] }; };
const worldName = (w) => WORLDS[w] || w;
const near8 = (a, b) => { const p = parse(a), q = parse(b); return p.w === q.w && a !== b && Math.abs(p.x - q.x) <= 1 && Math.abs(p.z - q.z) <= 1; };
const baseChunks = (d) => (d.status === "confirmed" && d.offered ? d.offered : [...d.chunks, ...(d.added || [])]);
const ownerLabel = (d) => d.ownerName || (d.owner.startsWith("team:") ? "team " : "speler ") + d.owner.split(":")[1].slice(0, 8);

export function createBases({ onFocus, onOpen3d, onChange }) {
  let data = { enabled: true, detections: [], owners: [] };
  let filter = "pending", openId = null, loaded = false;
  // Staff clicks were lost: the 20 s poll rebuilt every button (a click across the rebuild never fires), and a poll
  // that left before a decision came back after it and showed the base as waiting again. Now a poll only redraws
  // when something changed, a poll older than the last decision is dropped, and a decision lands on the current
  // copy of the base. busy = a decision on its way: its buttons are off so a second click cannot send it twice.
  let gen = 0, seen = "", busy = null;
  const unticked = new Map(); // detection id -> Set of chunk keys
  const added = new Map(); // detection id -> Set of chunk keys staff clicked next to the base
  const list = h("div", { class: "map-list bases-list" });
  const count = h("span", { class: "chip" }, "–");
  const select = h("select", { class: "bases-filter", "aria-label": "Welke basissen", onchange: () => { filter = select.value; render(); } },
    FILTERS.map(([v, l]) => h("option", { value: v }, l)));
  const section = h("section", { class: "bases" }, h("header", {}, h("h2", {}, "Basissen"), h("span", { class: "row" }, select, count)), list);

  const byId = (id) => data.detections.find((d) => d.id === id);
  const shown = () => data.detections.filter((d) => !filter || d.status === filter);

  async function load() {
    const mine = gen;
    let got;
    try {
      got = await get("/api/claims");
    } catch (e) {
      if (!loaded) list.replaceChildren(h("p", { class: "map-empty" }, e.message));
      return;
    }
    if (mine !== gen) return; // a decision went out meanwhile: this answer may predate it
    const sig = JSON.stringify(got);
    if (loaded && sig === seen) return;
    data = got; seen = sig; loaded = true;
    render(); onChange?.();
  }

  /** Sends one staff action for detection d; its buttons stay off until the answer. The answer is put on the
   * current copy of d (a poll may have replaced the list meanwhile). */
  async function act(d, send, done) {
    if (busy) return;
    busy = d.id; gen++; render();
    try {
      const got = await send();
      const cur = byId(d.id) || d;
      done(cur, got);
      seen = "";
    } catch (e) { toast(e.message, true); }
    finally { busy = null; gen++; }
    render(); onChange?.();
  }

  function offered(d) {
    const off = unticked.get(d.id) || new Set();
    return baseChunks(d).filter((k) => !off.has(k));
  }

  async function decide(d, action) {
    const chunks = offered(d), extra = [...(added.get(d.id) || [])];
    const ok = await confirmDialog(action === "confirm"
      ? { title: `${chunks.length + extra.length} chunks beschermen?`, text: `De basis van ${ownerLabel(d)} (${worldName(d.world)}) wordt beschermd tegen spelers die claimden. Het model gaf alleen advies; jij beslist.`, ok: "Bevestigen", kind: "primary" }
      : { title: "Weigeren?", text: `${ownerLabel(d)} wordt niet beschermd. De detector stelt dezelfde chunks pas weer voor na 50 nieuwe blokken of een nieuwe kist, bed, oven of deur; jij kunt hem altijd heropenen.`, ok: "Weigeren", kind: "danger" });
    if (!ok) return;
    await act(d, () => post(`/api/claims/${encodeURIComponent(d.id)}/${action}`, action === "confirm" ? { unticked: [...(unticked.get(d.id) || [])], added: extra } : {}),
      (cur, got) => {
        Object.assign(cur, got);
        added.delete(d.id);
        toast(action === "confirm" ? "Bevestigd: de server beschermt de basis." : "Geweigerd.");
      });
  }

  async function teleport(d) {
    try {
      const { request } = await post(`/api/claims/${encodeURIComponent(d.id)}/tp`, {});
      toast("Verstuurd: de server zoekt een veilige plek…");
      for (let i = 0; i < 20; i++) {
        await new Promise((r) => setTimeout(r, 1000));
        const got = await get(`/api/claims/tp/${request}`);
        if (got.status === "done") { toast(`Geteleporteerd (${got.detail}).`); return; }
        if (got.status === "failed") { toast(`Niet geteleporteerd: ${got.detail}`, true); return; }
      }
      toast("De server antwoordde niet binnen 20 s.", true);
    } catch (e) { toast(e.message, true); }
  }

  async function editChunks(d) {
    const extra = [...(added.get(d.id) || [])], off = [...(unticked.get(d.id) || [])];
    const ok = await confirmDialog({ title: `Basis aanpassen: +${extra.length} / −${off.length} chunks?`, text: `De beschermde basis van ${ownerLabel(d)} wordt ${baseChunks(d).length - off.length + extra.length} chunks. Spelers die claimden mogen daar niet breken.`, ok: "Opslaan", kind: "primary" });
    if (!ok) return;
    await act(d, () => post(`/api/claims/${encodeURIComponent(d.id)}/edit`, { added: extra, removed: off }), (cur, got) => {
      Object.assign(cur, got);
      added.delete(d.id); unticked.delete(d.id);
      toast("Opgeslagen: de server neemt het binnen enkele seconden over.");
    });
  }

  async function reopen(d) {
    const ok = await confirmDialog({ title: "Heropenen?", text: d.status === "confirmed"
      ? `De basis van ${ownerLabel(d)} gaat terug naar Wachtend en uit de lijst beschermde basissen van de server. Zolang hij wacht telt hij nog als basis; pas hem aan en bevestig opnieuw.`
      : `De geweigerde basis van ${ownerLabel(d)} gaat terug naar Wachtend. Pas hem aan en bevestig of weiger hem opnieuw.`, ok: "Heropenen", kind: "primary" });
    if (!ok) return;
    await act(d, () => post(`/api/claims/${encodeURIComponent(d.id)}/reopen`, {}), (cur, got) => {
      for (const k of ["decidedBy", "decidedAt", "offered", "unticked"]) delete cur[k];
      Object.assign(cur, got);
      added.delete(d.id); unticked.delete(d.id);
      if (filter && filter !== "pending") { filter = "pending"; select.value = "pending"; }
      toast("Heropend: de basis wacht weer op staff.");
    });
  }

  function row(d) {
    const open = d.id === openId, pending = d.status === "pending";
    const markers = Object.entries(d.markers || {}).map(([k, n]) => `${n}× ${k.toLowerCase().replace(/_/g, " ")}`).join(", ") || "geen";
    const head = h("button", { type: "button", class: "who", onclick: () => openDetection(d.id, true) },
      h("i", { class: "bases-dot", dataset: { s: d.status } }),
      h("span", { class: "nm" }, h("b", {}, ownerLabel(d), d.kind === "expansion" ? " · uitbreiding" : ""),
        h("small", {}, `${worldName(d.world)} · ${baseChunks(d).length} chunks · ${Math.round((d.score || 0) * 100)}%`)));
    const out = h("div", { class: "map-player bases-row", "aria-selected": String(open) }, head);
    if (!open) return out;
    const refused = Object.entries(d.refused || {});
    const off = unticked.get(d.id) || new Set(), plus = added.get(d.id) || new Set();
    const confirmed = d.status === "confirmed", denied = d.status === "denied", onMap = d.world === "world";
    const wait = busy === d.id;
    const reopened = (d.history || []).filter((x) => x.reopened).pop();
    const changes = off.size || plus.size ? `${off.size} eraf, ${plus.size} erbij. ` : "";
    const hint = denied ? "Heropen deze basis om hem aan te passen en later te bevestigen."
      : !onMap ? null
      : pending ? changes + "Klik op een chunk van de basis om hem uit te vinken, op een chunk ernaast om hem toe te voegen."
      : confirmed ? changes + "Klik op een chunk van de basis om hem eraf te halen, op een chunk ernaast om hem toe te voegen." : null;
    out.append(h("div", { class: "bases-detail" },
      h("p", {}, h("b", {}, STATUS[d.status] || d.status), d.decidedBy ? ` door ${String(d.decidedBy).replace(/^(site|discord):/, "")}` : ""),
      pending && reopened ? h("p", { class: "muted" }, `Heropend door ${String(reopened.by).replace(/^(site|discord|console):/, "")} (was ${STATUS[reopened.reopened] || reopened.reopened})`) : null,
      h("p", {}, `${num(d.blocks)} blokken · markers: ${markers}`),
      d.ai ? h("p", { class: "muted" }, `Model: ${d.ai} (alleen advies)`) : null,
      refused.length ? h("p", { class: "muted" }, "Niet beschermd: ", refused.map(([k, r]) => `${parse(k).x * 16 + 8}, ${parse(k).z * 16 + 8} (${REASONS[r] || r})`).join("; ")) : null,
      (data.features || []).includes("tp")
        ? h("div", { class: "bases-tp" }, btn("Teleporteer mij", { kind: "small", disabled: !data.online, title: data.online ? "Naar een veilige plek bij de basis" : "Je bent niet online op survival", onclick: () => teleport(d) }),
          data.online ? null : h("small", { class: "muted" }, "Alleen als je online bent op survival."))
        : d.tpCommand ? h("div", {}, h("div", { class: "bases-tp" }, h("code", {}, d.tpCommand),
          btn("Kopieer", { kind: "ghost small", onclick: () => copy(d.tpCommand, "Teleport-commando gekopieerd") })),
          h("small", { class: "muted" }, "De teleport-knop komt met de volgende herstart van survival.")) : null,
      spotList(d),
      hint ? h("p", { class: "muted" }, hint) : null,
      h("div", { class: "row" },
        pending ? btn(`Bevestigen (${offered(d).length + plus.size})`, { kind: "primary small", disabled: wait || (!offered(d).length && !plus.size), onclick: () => decide(d, "confirm") }) : null,
        confirmed && (plus.size || off.size) ? btn(`Opslaan (+${plus.size} −${off.size})`, { kind: "primary small", disabled: wait || (off.size >= baseChunks(d).length && !plus.size), onclick: () => editChunks(d) }) : null,
        plus.size || off.size ? btn("Wissen", { kind: "ghost small", onclick: () => { added.delete(d.id); unticked.delete(d.id); render(); onChange?.(); } }) : null,
        pending ? btn("Weigeren", { kind: "danger small", disabled: wait, onclick: () => decide(d, "deny") }) : null,
        confirmed || denied ? btn("Heropenen", { kind: "ghost small", disabled: wait, onclick: () => reopen(d) }) : null,
        btn("3D", { kind: "ghost small", icon: "cube", onclick: () => onOpen3d?.(d) }))));
    return out;
  }

  function spotList(d) {
    const spots = d.spots || [];
    if (!spots.length) return null;
    const shown = spots.slice(0, 8);
    return h("div", { class: "bases-spots" }, h("b", {}, "Belangrijke blokken"),
      h("ul", {}, shown.map(([x, y, z, name]) => {
        const [group, letter, label] = spot(name);
        return h("li", {}, h("button", { type: "button", class: "bases-spot", title: "Toon op de kaart", onclick: () => d.world === "world" && onFocus?.(x, z, d) },
          h("i", { dataset: { g: group } }, letter), `${label} `, h("small", {}, `${x}, ${y}, ${z}`)));
      })),
      spots.length > shown.length ? h("small", { class: "muted" }, `en nog ${spots.length - shown.length}`) : null);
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
      for (const k of baseChunks(d)) {
        const r = chunkRect(ctx, toScreen, k);
        if (off.has(k)) { ctx.setLineDash([4, 4]); ctx.strokeStyle = "rgba(200,200,200,.8)"; ctx.lineWidth = 1.5; ctx.strokeRect(...r); ctx.setLineDash([]); continue; }
        ctx.fillStyle = COLORS[d.status] + (open ? "40" : "22");
        ctx.fillRect(...r);
        ctx.strokeStyle = COLORS[d.status]; ctx.lineWidth = open ? 2.5 : 1.5; ctx.strokeRect(...r);
      }
      for (const k of (open && added.get(d.id)) || []) { // staged by staff: dashed, with a plus
        const r = chunkRect(ctx, toScreen, k);
        ctx.fillStyle = COLORS[d.status] + "1a"; ctx.fillRect(...r);
        ctx.setLineDash([6, 4]); ctx.strokeStyle = COLORS[d.status]; ctx.lineWidth = 2; ctx.strokeRect(...r); ctx.setLineDash([]);
        const cx = r[0] + r[2] / 2, cz = r[1] + r[3] / 2, a = Math.max(3, Math.min(r[2], r[3]) / 5);
        ctx.beginPath(); ctx.moveTo(cx - a, cz); ctx.lineTo(cx + a, cz); ctx.moveTo(cx, cz - a); ctx.lineTo(cx, cz + a); ctx.stroke();
      }
      if (scale < 0.6 || open) { // a label so small bases can be found when zoomed out
        let [sx, sz] = toScreen(d.center[0], d.center[2]);
        if (open && (d.spots || []).length) { // above the base, so the important blocks stay visible
          sz = Math.min(...baseChunks(d).map((k) => chunkRect(ctx, toScreen, k)[1])) - 14;
        }
        ctx.font = "600 12px Plex, system-ui, sans-serif"; ctx.textAlign = "center";
        const t = ownerLabel(d), w = ctx.measureText(t).width + 12;
        ctx.fillStyle = "rgba(14,20,16,.85)"; ctx.beginPath(); ctx.roundRect(sx - w / 2, sz - 9, w, 18, 5); ctx.fill();
        ctx.strokeStyle = COLORS[d.status]; ctx.lineWidth = 1.5; ctx.stroke();
        ctx.fillStyle = "#f2f6f0"; ctx.fillText(t, sx, sz + 4);
      }
      if (open) { // the important blocks of the open base, drawn last so the name label never hides them
        const size = Math.max(12, Math.min(22, scale * 1.6));
        ctx.font = `700 ${Math.round(size * 0.62)}px Plex, system-ui, sans-serif`; ctx.textAlign = "center"; ctx.textBaseline = "middle";
        for (const [x, , z, name] of d.spots || []) {
          const [group, letter] = spot(name), [sx, sz] = toScreen(x + 0.5, z + 0.5);
          ctx.fillStyle = GROUP_COLORS[group]; ctx.strokeStyle = "rgba(14,20,16,.9)"; ctx.lineWidth = 1.5;
          ctx.beginPath(); ctx.roundRect(sx - size / 2, sz - size / 2, size, size, 3); ctx.fill(); ctx.stroke();
          ctx.fillStyle = "#0e1410"; ctx.fillText(letter, sx, sz + 0.5);
        }
        ctx.textBaseline = "alphabetic";
      }
    }
    ctx.restore();
  }

  /** A click on the 2D map at world (x, z): ticks a chunk of the open detection off or on, adds or drops a chunk next
   * to the open base, or opens the detection there. The decider checks added chunks again (claimed, someone else's
   * base, next to a protected area). */
  function pick(x, z) {
    if (!loaded) return false;
    const k = `world:${Math.floor(x / 16)}:${Math.floor(z / 16)}`;
    const cur = byId(openId);
    if (cur && (cur.status === "pending" || cur.status === "confirmed") && baseChunks(cur).includes(k)) { // untick / take off
      const off = unticked.get(cur.id) || new Set();
      if (off.has(k)) off.delete(k); else off.add(k);
      unticked.set(cur.id, off);
      render(); onChange?.();
      return true;
    }
    const growable = cur && cur.world === "world" && (cur.status === "pending" || cur.status === "confirmed");
    if (growable) {
      const plus = added.get(cur.id) || new Set();
      if (plus.has(k)) { plus.delete(k); render(); onChange?.(); return true; }
      const mine = [...baseChunks(cur), ...plus];
      const elsewhere = data.detections.some((d) => d.id !== cur.id && (d.status === "pending" || d.status === "confirmed") && baseChunks(d).includes(k));
      if (!mine.includes(k) && !elsewhere && mine.some((m) => near8(m, k))) {
        plus.add(k); added.set(cur.id, plus);
        render(); onChange?.();
        return true;
      }
    }
    const hit = data.detections.find((d) => d.world === "world" && (!filter || d.status === filter) && baseChunks(d).includes(k));
    if (hit) { openDetection(hit.id); return true; }
    return false;
  }

  return { section, load, draw, pick, open: openDetection, get data() { return data; }, get openId() { return openId; } };
}
