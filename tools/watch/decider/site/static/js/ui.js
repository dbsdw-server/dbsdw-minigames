// Small DOM and formatting helpers. No framework: pages build DOM with h() and never use innerHTML for data.

export function h(tag, attrs = {}, ...children) {
  const el = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs || {})) {
    if (v === undefined || v === null || v === false) continue;
    if (k === "class") el.className = v;
    else if (k === "dataset") Object.assign(el.dataset, v);
    else if (k.startsWith("on") && typeof v === "function") el.addEventListener(k.slice(2), v);
    else if (k === "text") el.textContent = v;
    else if (v === true) el.setAttribute(k, "");
    else el.setAttribute(k, v);
  }
  append(el, children);
  return el;
}

export function append(el, children) {
  for (const c of children.flat(Infinity)) {
    if (c === undefined || c === null || c === false) continue;
    el.append(c instanceof Node ? c : document.createTextNode(String(c)));
  }
  return el;
}

const SVG_NS = "http://www.w3.org/2000/svg";
export function svg(path, viewBox = "0 0 24 24") {
  const s = document.createElementNS(SVG_NS, "svg");
  s.setAttribute("viewBox", viewBox);
  s.setAttribute("aria-hidden", "true");
  const p = document.createElementNS(SVG_NS, "path");
  p.setAttribute("d", path);
  s.append(p);
  return s;
}

export const ICONS = {
  play: "M8 5.5v13l11-6.5z",
  pause: "M7 5h4v14H7zm6 0h4v14h-4z",
  back: "M6 6h2v12H6zm3.5 6 8.5 6V6z",
  fwd: "M16 6h2v12h-2zM6 18l8.5-6L6 6z",
  full: "M5 5h5v2H7v3H5zm9 0h5v5h-2V7h-3zM5 14h2v3h3v2H5zm12 3v-3h2v5h-5v-2z",
  unfull: "M8 5h2v5H5V8h3zm6 0h2v3h3v2h-5zM5 14h5v5H8v-3H5zm9 0h5v2h-3v3h-2z",
  layers: "m12 3 10 5-10 5L2 8zm-7.6 8.2L12 15l7.6-3.8L22 12.4 12 17.4 2 12.4zm0 4.4L12 19.4l7.6-3.8L22 16.8l-10 5-10-5z",
  reset: "M12 5V2L7 6l5 4V7a5 5 0 1 1-5 5H5a7 7 0 1 0 7-7",
  link: "M10.6 13.4a1 1 0 0 1 0-1.4l3.5-3.5a1 1 0 1 1 1.4 1.4L12 13.4a1 1 0 0 1-1.4 0M8.5 18a3.5 3.5 0 0 1-2.5-6l2-2 1.4 1.4-2 2a1.5 1.5 0 0 0 2.1 2.1l2-2L13 15l-2 2a3.5 3.5 0 0 1-2.5 1m7-3.1L14.1 13.5l2-2a1.5 1.5 0 0 0-2.1-2.1l-2 2L10.6 10l2-2a3.5 3.5 0 0 1 5 5z",
  cube: "M12 2 3 7v10l9 5 9-5V7zm0 2.3 6.5 3.6L12 11.5 5.5 7.9zM5 9.6l6 3.3v6.6l-6-3.3zm8 9.9v-6.6l6-3.3v6.6z",
};

export function btn(label, opts = {}) {
  const b = h("button", { type: "button", class: "btn " + (opts.kind || ""), onclick: opts.onclick, title: opts.title,
    "aria-label": opts.aria, disabled: opts.disabled });
  if (opts.icon) b.append(svg(ICONS[opts.icon] || opts.icon));
  if (label) b.append(label);
  return b;
}

// ---------- formatting (Dutch) ----------
const nf = new Intl.NumberFormat("nl-BE");
export const num = (n) => (n === undefined || n === null ? "–" : nf.format(n));
export const pct = (p) => (typeof p === "number" ? Math.round(p * 100) + "%" : "–");
export function fixed(v, d = 2) {
  return typeof v === "number" ? v.toFixed(d).replace(".", ",") : "–";
}
const dtf = new Intl.DateTimeFormat("nl-BE", { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" });
const dtsf = new Intl.DateTimeFormat("nl-BE", { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit", second: "2-digit" });
const tf = new Intl.DateTimeFormat("nl-BE", { hour: "2-digit", minute: "2-digit", second: "2-digit" });
export const when = (t) => (t ? dtf.format(new Date(t)) : "–");
export const whenSec = (t) => (t ? dtsf.format(new Date(t)) : "–");
export const clock = (t) => (t ? tf.format(new Date(t)) : "–");
export function ago(t) {
  if (!t) return "–";
  const s = Math.round((Date.now() - t) / 1000);
  if (s < 60) return "net nu";
  if (s < 3600) return Math.round(s / 60) + " min geleden";
  if (s < 86400) return Math.round(s / 3600) + " u geleden";
  if (s < 86400 * 14) return Math.round(s / 86400) + " d geleden";
  return when(t);
}

export function categoryOf(check, category) {
  if (category === "combat" || category === "movement") return category;
  const c = (check || "").toLowerCase().replace(/\s/g, "");
  return /^(killaura|reach|aim|autoclicker|criticals|hitbox|velocity|fastbow|noswing)/.test(c) ? "combat" : "movement";
}

export function checkTag(check, category) {
  return h("span", { class: "check " + categoryOf(check, category) }, check || "?");
}

export function verdict(realCheat, falseAlarm) {
  if (typeof realCheat !== "number") return h("span", { class: "muted" }, "–");
  const kind = realCheat >= 0.6 ? "cheat" : (falseAlarm || 0) >= 0.6 ? "clear" : "unsure";
  const label = kind === "cheat" ? "cheat " : kind === "clear" ? "vals alarm " : "twijfel ";
  return h("span", { class: "verdict " + kind, title: `echte cheat ${pct(realCheat)}` }, label + pct(realCheat));
}

export function statusTag(group, status) {
  const label = { open: "open", approved: "goedgekeurd", denied: "afgewezen" }[group] || status;
  return h("span", { class: "status " + group }, label);
}

// A player's Minecraft head (proxied and cached by the site), or the first letter when there is none.
export function avatar(name, uuid, big = false) {
  const letter = (name || "?").replace(/^[._]/, "").slice(0, 1).toUpperCase();
  const box = h("span", { class: "avatar" + (big ? " big" : ""), "aria-hidden": "true" }, letter);
  if (uuid && /^[0-9a-fA-F-]{32,36}$/.test(uuid) && !/^0{8}/.test(uuid)) {
    const img = h("img", { alt: "", loading: "lazy", decoding: "async", src: `/avatar/${uuid}.png` });
    img.addEventListener("load", () => box.replaceChildren(img), { once: true });
  }
  return box;
}

export async function copy(text, done = "Gekopieerd") {
  try { await navigator.clipboard.writeText(text); toast(done); } catch { prompt("Kopieer deze link:", text); }
}

export function empty(title, text) {
  return h("div", { class: "empty" }, h("strong", {}, title), text);
}

export function spinner() {
  return h("div", { class: "spinner", role: "progressbar", "aria-label": "Laden" });
}

let toastTimer;
export function toast(text, err = false) {
  const box = document.getElementById("toast");
  const t = h("div", { class: err ? "err" : "" }, text);
  box.append(t);
  clearTimeout(toastTimer);
  setTimeout(() => t.remove(), err ? 7000 : 3500);
}

export function confirmDialog({ title, text, ok, kind = "primary" }) {
  return new Promise((resolve) => {
    const d = h("dialog", {},
      h("h2", {}, title), h("p", {}, text),
      h("div", { class: "row" },
        btn("Annuleren", { kind: "ghost", onclick: () => d.close("no") }),
        btn(ok, { kind, onclick: () => d.close("yes") })));
    d.addEventListener("close", () => { resolve(d.returnValue === "yes"); d.remove(); });
    document.body.append(d);
    d.showModal();
  });
}

export function linkDialog(title, text, link) {
  const input = h("input", { value: link, readonly: true, "aria-label": "Setup-link" });
  const copy = btn("Kopiëren", { kind: "primary", onclick: async () => {
    input.select();
    try { await navigator.clipboard.writeText(link); toast("Link gekopieerd"); } catch { document.execCommand("copy"); }
  } });
  const d = h("dialog", {}, h("h2", {}, title), h("p", {}, text), h("div", { class: "link-box" }, input, copy),
    h("div", { class: "row" }, btn("Sluiten", { kind: "ghost", onclick: () => d.close() })));
  d.style.minWidth = "min(520px, 92vw)";
  d.addEventListener("close", () => d.remove());
  document.body.append(d);
  d.showModal();
  input.select();
}

// ---------- ban lengths ----------
export const BAN_LENGTHS = [["1d", "1 dag"], ["3d", "3 dagen"], ["7d", "1 week"], ["14d", "2 weken"], ["30d", "30 dagen"],
  ["90d", "3 maanden"], ["180d", "6 maanden"], ["1y", "1 jaar"], ["permanent", "permanent"]];
const UNIT_MS = { s: 1e3, m: 6e4, h: 36e5, d: 864e5, w: 6048e5, M: 2592e6, y: 31536e6 };

export function lengthLabel(d) {
  const hit = BAN_LENGTHS.find(([k]) => k === d);
  return hit ? hit[1] : d || "?";
}

/** When a ban of this length, started at t, ends; null for permanent or unknown. */
export function banEnds(t, d) {
  const m = /^(\d{1,4})([smhdwMy])$/.exec(d || "");
  return m && t ? t + Number(m[1]) * UNIT_MS[m[2]] : null;
}

/** Asks for a ban length; resolves to e.g. "30d" or "permanent", or null when cancelled. */
export function lengthDialog({ title, text, ok, initial = "30d", kind = "danger" }) {
  return new Promise((resolve) => {
    const known = BAN_LENGTHS.some(([k]) => k === initial);
    const select = h("select", { "aria-label": "Bantijd" }, BAN_LENGTHS.map(([k, l]) => h("option", { value: k, selected: k === initial }, l)),
      h("option", { value: "custom", selected: !known }, "anders…"));
    const custom = h("input", { value: known ? "" : initial, placeholder: "bv. 45d, 12h, 2w", "aria-label": "Eigen bantijd", hidden: known });
    const err = h("p", { class: "form-error", role: "alert" });
    select.addEventListener("change", () => { custom.hidden = select.value !== "custom"; if (!custom.hidden) custom.focus(); });
    const value = () => (select.value === "custom" ? custom.value.trim() : select.value);
    const d = h("dialog", {}, h("h2", {}, title), h("p", {}, text),
      h("div", { class: "stack" }, h("label", {}, "Bantijd", select), custom, err),
      h("div", { class: "row" },
        btn("Annuleren", { kind: "ghost", onclick: () => d.close("no") }),
        btn(ok, { kind, onclick: () => {
          if (!/^(permanent|\d{1,4}[smhdwMy])$/.test(value())) { err.textContent = "Gebruik een getal met s, m, h, d, w, M of y (bv. 45d), of permanent."; return; }
          d.close("yes");
        } })));
    d.addEventListener("close", () => { resolve(d.returnValue === "yes" ? value() : null); d.remove(); });
    document.body.append(d);
    d.showModal();
  });
}
