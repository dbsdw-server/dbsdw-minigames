// Charts without a library: the 7x24 "flag weather" grid and a stacked bar chart on canvas (crisp on retina).
import { h, num, when } from "./ui.js";

const DAYS = ["zo", "ma", "di", "wo", "do", "vr", "za"];

// Colour ramp from bark (none) through moss-gold to coral (a lot), on a square-root scale so quiet hours still show.
function heat(v, max) {
  if (!v) return "#26342c";
  const x = Math.sqrt(v / Math.max(1, max));
  const stops = [[0, [60, 84, 64]], [0.35, [138, 139, 66]], [0.7, [233, 168, 68]], [1, [239, 112, 92]]];
  for (let i = 1; i < stops.length; i++) {
    if (x <= stops[i][0]) {
      const [a, ca] = stops[i - 1], [b, cb] = stops[i];
      const f = (x - a) / (b - a);
      const c = ca.map((v0, k) => Math.round(v0 + (cb[k] - v0) * f));
      return `rgb(${c[0]},${c[1]},${c[2]})`;
    }
  }
  return "rgb(239,112,92)";
}

let tip;
function showTip(x, y, text) {
  if (!tip) { tip = h("div", { class: "chart-tip", role: "tooltip" }); document.body.append(tip); }
  tip.textContent = text;
  tip.style.left = x + "px";
  tip.style.top = y + "px";
  tip.hidden = false;
}
export function hideTip() { if (tip) tip.hidden = true; }

/** hours: [[hourStartMs, total, movement, combat], ...] covering 7 days. onPick(hourStart) when a cell is chosen. */
export function weather(hours, onPick) {
  const byHour = new Map(hours.map((r) => [r[0], r]));
  const max = Math.max(1, ...hours.map((r) => r[1]));
  const now = Date.now();
  const today = new Date(); today.setHours(0, 0, 0, 0);
  const grid = h("div", { class: "weather", role: "grid", "aria-label": "Flags per uur, laatste 7 dagen" });
  for (let d = 6; d >= 0; d--) {
    const day = new Date(today.getTime() - d * 86400000);
    grid.append(h("span", { class: "day" }, d === 0 ? "vand." : DAYS[day.getDay()]));
    for (let hr = 0; hr < 24; hr++) {
      const start = new Date(day); start.setHours(hr);
      const t = start.getTime();
      const row = byHour.get(t) || [t, 0, 0, 0];
      const future = t > now;
      const cell = h("button", {
        class: "cell" + (now >= t && now < t + 3600000 ? " now" : ""), type: "button", disabled: future,
        "aria-label": `${when(t)}: ${row[1]} flags`,
        onclick: () => !future && onPick && onPick(t),
        onpointerenter: (e) => { const r = e.target.getBoundingClientRect(); showTip(r.left + r.width / 2, r.top, `${when(t)} · ${num(row[1])} flags (${num(row[2])} movement, ${num(row[3])} combat)`); },
        onpointerleave: hideTip,
      });
      cell.style.background = future ? "transparent" : heat(row[1], max);
      grid.append(cell);
    }
  }
  grid.append(h("span", {}));
  for (let hr = 0; hr < 24; hr++) grid.append(h("span", { class: "hours" }, hr % 6 === 0 ? String(hr).padStart(2, "0") : ""));
  const legend = h("div", { class: "weather-legend" }, "minder",
    ...[0, 0.1, 0.3, 0.6, 1].map((f) => { const i = h("i"); i.style.background = heat(f * max, max); return i; }), "meer",
    h("span", { class: "faint" }, ` · max ${num(max)} per uur`));
  return h("div", {}, grid, legend);
}

/** Stacked bars of [t, total, movement, combat]; label(t) formats the x value. */
export function bars(rows, { height = 160, label = when } = {}) {
  const wrap = h("div", { class: "chart-wrap" });
  const canvas = h("canvas", { class: "chart", role: "img", "aria-label": "Flags per dag" });
  wrap.append(canvas);
  const max = Math.max(1, ...rows.map((r) => r[1]));
  function draw() {
    const w = wrap.clientWidth || 600, dpr = window.devicePixelRatio || 1;
    canvas.width = w * dpr; canvas.height = height * dpr; canvas.style.height = height + "px";
    const g = canvas.getContext("2d");
    g.scale(dpr, dpr);
    g.clearRect(0, 0, w, height);
    const bottom = height - 18, gap = 2, bw = Math.max(2, (w - 30) / rows.length - gap);
    g.strokeStyle = "#2a382f"; g.fillStyle = "#6d7f73"; g.font = "11px Plex, sans-serif"; g.lineWidth = 1;
    for (const f of [0.5, 1]) {
      const y = Math.round(bottom - (bottom - 8) * f) + 0.5;
      g.beginPath(); g.moveTo(30, y); g.lineTo(w, y); g.stroke();
      g.fillText(num(Math.round(max * f)), 0, y + 4);
    }
    rows.forEach((r, i) => {
      const x = 30 + i * (bw + gap);
      const hm = (bottom - 8) * (r[2] / max), hc = (bottom - 8) * (r[3] / max), ho = (bottom - 8) * ((r[1] - r[2] - r[3]) / max);
      let y = bottom;
      for (const [hh, c] of [[hm, "#7fb6ea"], [hc, "#ef7f6c"], [ho, "#9aab9f"]]) {
        if (hh > 0) { g.fillStyle = c; g.fillRect(x, y - hh, bw, hh); y -= hh; }
      }
      if (i % Math.ceil(rows.length / 6) === 0) { g.fillStyle = "#6d7f73"; g.fillText(label(r[0]), x, height - 4); }
    });
    canvas.onpointermove = (e) => {
      const rect = canvas.getBoundingClientRect();
      const i = Math.floor((e.clientX - rect.left - 30) / (bw + gap));
      if (i >= 0 && i < rows.length) showTip(e.clientX, rect.top + 10, `${label(rows[i][0])}: ${num(rows[i][1])} flags (${num(rows[i][2])} movement, ${num(rows[i][3])} combat)`);
      else hideTip();
    };
    canvas.onpointerleave = hideTip;
  }
  new ResizeObserver(draw).observe(wrap);
  return wrap;
}
