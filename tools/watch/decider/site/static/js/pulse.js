// Pulse: why players play, stay and stop (DbsdwPulse). Numbers come from the plugin, reasons from the local model.
// Pages get the shared helpers from app.js through pulseRoutes(ctx), so there is no import cycle.
import { get, post } from "./api.js";
import { hideTip } from "./charts.js";
import { ago, avatar, btn, confirmDialog, empty, h, num, pct, toast, when } from "./ui.js";

const STATUS = { new: "Nieuw", active: "Actief", cooling_off: "Koelt af", stopped: "Gestopt", back_after_break: "Terug na pauze" };
const TYPES = { builder: "Bouwer", explorer: "Verkenner", fighter: "Vechter", socialiser: "Sociaal", collector: "Verzamelaar",
  competitor: "Competitief", trader: "Handelaar" };
const SUGGEST = { nothing: "Niets doen", tip: "Tip geven", quest_nudge: "Quest aanraden", event_invite: "Uitnodigen voor event",
  staff_talk: "Even praten", fix_technical: "Technisch probleem oplossen", reset_password: "Wachtwoord resetten" };
const NEXT = { after_next_session: "na de volgende sessie", tomorrow: "morgen", in_a_week: "over een week" };
const RISK_LEVELS = ["speelt zeker", "speelt waarschijnlijk", "twijfel", "waarschijnlijk niet", "zeker niet"];
const MOMENTS = {
  death_loss: "Dood, items kwijt", death: "Dood", rage_quit: "Rage-quit", lag_quit: "Weg na lag", confused: "Verward",
  stuck: "Geen vooruitgang", alone: "Alleen online", kicked: "Gekickt", banned: "Gebanned", muted: "Gemute",
  advancement: "Advancement", first_join: "Eerste keer", lag_spike: "Lag", losing_streak: "Verliesreeks",
  world: "Andere wereld", welcome_back: "Welkom-terug", rank_up: "Nieuwe rank", menu_empty: "Menu leeg gesloten",
};
const QUESTIONS = { stop_reason: "Waarom gestopt of minder", stay_reason: "Wat houdt ze vast", player_type: "Soort speler",
  risk_next_week: "Kans dat ze volgende week niet spelen", suggestion: "Wat staff kan doen", next_check: "Volgende keer kijken" };

let ctx;
export function pulseRoutes(c) {
  ctx = c;
  return [
    [/^\/pulse$/, overview, "pulse"],
    [/^\/pulse\/players$/, players, "pulse-players"],
    [/^\/pulse\/players\/([0-9a-fA-F-]{32,36})$/, player, "pulse-players"],
    [/^\/pulse\/insights$/, insights, "pulse-insights"],
    [/^\/pulse\/reports$/, reports, "pulse-reports"],
    [/^\/pulse\/reports\/(\d{4}-W\d{2})$/, report, "pulse-reports"],
  ];
}

// ---------------------------------------------------------------- small charts (canvas, crisp on retina)
let tip;
function showTip(x, y, text) {
  if (!tip) { tip = h("div", { class: "chart-tip", role: "tooltip" }); document.body.append(tip); }
  tip.textContent = text; tip.style.left = x + "px"; tip.style.top = y + "px"; tip.hidden = false;
}

/** Columns of [label, a, b]: a stacked under b (b optional). tipText(row) for the tooltip. */
function columns(rows, { height = 150, colors = ["#6cc08b", "#f2b544"], tipText, aria }) {
  const wrap = h("div", { class: "chart-wrap" });
  const canvas = h("canvas", { class: "chart", role: "img", "aria-label": aria || "" });
  wrap.append(canvas);
  const max = Math.max(1, ...rows.map((r) => (r[1] || 0) + (r[2] || 0)));
  function draw() {
    const w = wrap.clientWidth || 600, dpr = window.devicePixelRatio || 1;
    canvas.width = w * dpr; canvas.height = height * dpr; canvas.style.height = height + "px";
    const g = canvas.getContext("2d");
    g.scale(dpr, dpr);
    const bottom = height - 18, gap = 2, bw = Math.max(2, (w - 30) / rows.length - gap);
    g.strokeStyle = "#2a382f"; g.fillStyle = "#6d7f73"; g.font = "11px Plex, sans-serif";
    for (const f of [0.5, 1]) {
      const y = Math.round(bottom - (bottom - 8) * f) + 0.5;
      g.beginPath(); g.moveTo(30, y); g.lineTo(w, y); g.stroke();
      g.fillText(num(Math.round(max * f * 10) / 10), 0, y + 4);
    }
    rows.forEach((r, i) => {
      const x = 30 + i * (bw + gap);
      let y = bottom;
      [r[1] || 0, r[2] || 0].forEach((v, k) => {
        const hh = (bottom - 8) * (v / max);
        if (hh > 0) { g.fillStyle = colors[k]; g.fillRect(x, y - hh, bw, hh); y -= hh; }
      });
      if (i % Math.ceil(rows.length / 7) === 0) { g.fillStyle = "#6d7f73"; g.fillText(r[0], x, height - 4); }
    });
    canvas.onpointermove = (e) => {
      const rect = canvas.getBoundingClientRect();
      const i = Math.floor((e.clientX - rect.left - 30) / (bw + gap));
      if (i >= 0 && i < rows.length) showTip(e.clientX, rect.top + 10, tipText(rows[i])); else hideTip();
    };
    canvas.onpointerleave = hideTip;
  }
  new ResizeObserver(draw).observe(wrap);
  return wrap;
}

const WEEKDAYS = ["ma", "di", "wo", "do", "vr", "za", "zo"];
/** 7x24 grid of average players online per hour (cells [weekday 0=mon, hour, avg]). */
function hourGrid(cells) {
  const max = Math.max(0.01, ...cells.map((c) => c[2]));
  const grid = h("div", { class: "weather", role: "grid", "aria-label": "Gemiddeld aantal spelers per uur" });
  for (let d = 0; d < 7; d++) {
    grid.append(h("span", { class: "day" }, WEEKDAYS[d]));
    for (let hr = 0; hr < 24; hr++) {
      const v = cells[d * 24 + hr][2];
      const cell = h("span", { class: "cell", role: "gridcell", "aria-label": `${WEEKDAYS[d]} ${hr}u: ${v} spelers`,
        onpointerenter: (e) => { const r = e.target.getBoundingClientRect(); showTip(r.left + r.width / 2, r.top, `${WEEKDAYS[d]} ${String(hr).padStart(2, "0")}:00 · gem. ${num(v)} spelers`); },
        onpointerleave: hideTip });
      const x = Math.sqrt(v / max);
      cell.style.background = v ? `rgba(108, 192, 139, ${0.15 + 0.85 * x})` : "#26342c";
      grid.append(cell);
    }
  }
  grid.append(h("span", {}));
  for (let hr = 0; hr < 24; hr++) grid.append(h("span", { class: "hours" }, hr % 6 === 0 ? String(hr).padStart(2, "0") : ""));
  return grid;
}

/** A labelled horizontal bar: share 0..1 with a caption on the right. */
function hbar(label, share, caption, kind = "") {
  const fill = h("i");
  fill.style.width = Math.max(0, Math.min(1, share || 0)) * 100 + "%";
  return h("div", { class: "hbar " + kind }, h("span", { class: "hbar-label" }, label), h("span", { class: "hbar-track" }, fill),
    h("span", { class: "hbar-num" }, caption));
}

function dayLabel(d) {
  const s = String(d);
  return `${+s.slice(6, 8)}/${+s.slice(4, 6)}`;
}

function statusTag(s) {
  return h("span", { class: `pstatus ${s}` }, STATUS[s] || s);
}

// A player who cannot log in (AuthMe): "sure" or "maybe" from pulse_stats.lockout_of.
function lockTag(level) {
  if (!level) return null;
  return h("span", { class: `plock ${level}`, title: level === "sure" ? "Wachtwoord zeker vergeten: raakt niet binnen"
    : "Wachtwoord misschien vergeten" }, "🔑 ", level === "sure" ? "Raakt niet binnen" : "Misschien");
}
const resetCmd = (name) => `/authme changepassword ${name} <nieuw wachtwoord>`;

function riskTag(r) {
  if (r === null || r === undefined) return h("span", { class: "faint" }, "–");
  const k = r >= 0.65 ? "high" : r >= 0.45 ? "mid" : "low";
  return h("span", { class: `prisk ${k}`, title: "Kans dat de speler volgende week niet speelt (model)" }, pct(r));
}

const SNAP_NAMES = { quests_claimed: "Quests geclaimd", collections_discovered: "Collections ontdekt", rank: "Survival-rank",
  balance: "Geld", play_hours: "Speeluren (rank)", advancements: "Advancements" };
const STAT_NAMES = { wins: "gewonnen", losses: "verloren", draws: "gelijk", kills: "kills", deaths: "keer geraakt", xp: "XP", matches: "potjes" };
function snapName(k) {
  if (SNAP_NAMES[k]) return SNAP_NAMES[k];
  const m = k.match(/^mg:([a-z0-9_-]+):([a-z0-9_]+)$/);
  if (m) return `${m[1][0].toUpperCase()}${m[1].slice(1)} ${STAT_NAMES[m[2]] || m[2].replaceAll("_", " ")}`;
  return k.replaceAll("_", " ");
}
const playerLink = (uuid, name) => h("a", { href: `/pulse/players/${uuid}` }, name);
const choice = (t) => (t && t.choice ? t : null);

function subnav(active) {
  const items = [["/pulse", "Overzicht", "pulse"], ["/pulse/players", "Spelers", "pulse-players"],
    ["/pulse/insights", "Inzichten", "pulse-insights"], ["/pulse/reports", "Rapporten", "pulse-reports"]];
  return h("nav", { class: "segmented subnav", "aria-label": "Pulse" }, items.map(([href, label, key]) =>
    h("a", { href, "aria-current": key === active ? "page" : null }, label)));
}

// ---------------------------------------------------------------- overview
async function overview() {
  const d = await get("/api/pulse/overview");
  const tally = h("div", { class: "tally" },
    h("div", {}, h("b", {}, num(d.today)), h("span", {}, "spelers vandaag")),
    h("div", {}, h("b", {}, num(d.week)), h("span", {}, "spelers deze week")),
    h("div", {}, h("b", {}, num(d.month)), h("span", {}, "spelers in 30 dagen")),
    h("div", {}, h("b", {}, num(d.new_week)), h("span", {}, "nieuw deze week")),
    h("div", {}, h("b", {}, num(d.hours_month)), h("span", {}, "speeluren in 30 dagen")),
    h("div", {}, h("b", {}, d.session_median_min ? num(d.session_median_min) + " min" : "–"), h("span", {}, "gewone sessie")));
  const series = columns(d.series.map((x) => [dayLabel(x.day), x.players - x.new, x.new, x]),
    { aria: "Spelers per dag", tipText: (r) => `${r[0]}: ${num(r[3].players)} spelers (${num(r[3].new)} nieuw), ${num(r[3].hours)} uur gespeeld` });
  const statusChips = h("div", { class: "chips" }, Object.entries(d.statuses).sort((a, b) => b[1] - a[1]).map(([k, n]) =>
    h("a", { class: "chip", href: `/pulse/players?status=${k}` }, statusTag(k), " ", num(n))));
  const fun = d.funnel;
  const funnelEl = fun.newcomers ? h("div", { class: "hbars" }, fun.steps.map((s) =>
    hbar(s.label, s.rate, s.rate === null ? "–" : `${pct(s.rate)} · ${num(s.passed)}/${num(s.pool)}`, s.label === fun.biggest_drop ? "warn" : "")))
    : empty("Nog geen nieuwe spelers", "De funnel vult zich met spelers die na de start van Pulse voor het eerst joinen.");
  const rs = d.reasons;
  const reasonBars = (q, names) => {
    const rows = rs.dist[q] || [];
    const total = rows.reduce((a, [, n]) => a + n, 0);
    return rows.length ? h("div", { class: "hbars" }, rows.slice(0, 6).map(([k, n]) => hbar(names[k] || k, n / total, num(n))),
      rs.unsure[q] ? h("p", { class: "faint small" }, `${num(rs.unsure[q])} spelers: model niet zeker genoeg`) : null)
      : h("p", { class: "muted" }, "Nog geen antwoorden van het model.");
  };
  const riskRows = d.at_risk.length ? h("ul", { class: "rows" }, d.at_risk.map((x) => h("li", {},
    h("a", { href: `/pulse/players/${x.uuid}` }, avatar(x.name, x.uuid), h("span", { class: "grow" }, h("b", {}, x.name), " ",
      h("span", { class: "faint" }, choice(x.suggestion) ? SUGGEST[x.suggestion.choice] : "")), statusTag(x.status), riskTag(x.risk)))))
    : h("p", { class: "muted" }, "Niemand met een hoog risico.");
  const goneRows = d.gone.length ? h("ul", { class: "rows" }, d.gone.slice(0, 10).map((x) => h("li", {},
    h("a", { href: `/pulse/players/${x.uuid}` }, avatar(x.name, x.uuid), h("span", { class: "grow" }, h("b", {}, x.name), " ",
      h("span", { class: "faint" }, choice(x.reason) ? rs.names.stop_reason[x.reason.choice] : "")), h("span", { class: "num" }, `${x.away_days} d weg`)))))
    : h("p", { class: "muted" }, "Geen vaste spelers die weg zijn.");
  const lk = d.lockouts;
  const lockRows = lk.locked.length ? h("ul", { class: "rows" }, lk.locked.slice(0, 8).map((x) => h("li", {},
    h("a", { href: `/pulse/players/${x.uuid}`, title: x.kinds.map(([, l, n]) => `${n}× ${l.toLowerCase()}`).join(", ") },
      avatar(x.name, x.uuid), h("span", { class: "grow" }, h("b", {}, x.name), " ",
        h("span", { class: "faint" }, `${num(x.attempts)} pogingen${x.forgot ? ", klikte op vergeten" : ""}`)),
      x.gave_up ? h("span", { class: "pstatus stopped" }, "gaf op") : lockTag(x.level), h("span", { class: "num" }, ago(x.last))))))
    : h("p", { class: "muted" }, "Niemand die vastzit aan het loginscherm.");
  const lockPanel = h("section", { class: "panel" }, h("h2", {}, "Raken niet binnen", h("small", {}, "wachtwoord vergeten · 30 dagen")),
    lockRows,
    h("p", { class: "faint small" }, `${num(lk.recovered_n)} raakten toch weer binnen`,
      lk.register_bounce_n ? `, ${num(lk.register_bounce_n)} nieuwe spelers haakten af bij het registreren` : "", ". ",
      "Helpen: ", h("code", {}, resetCmd("<naam>")), " en de speler verwittigen (e-mailherstel staat niet aan)."));
  const fr = d.frustration;
  const frRows = h("ul", { class: "rows" }, fr.kinds.map((k) => h("li", {}, h("div", { class: "row" },
    h("span", { class: "grow" }, k.label), h("span", { class: "faint" }, `vorige week ${num(k.previous)}`), h("span", { class: "num" }, num(k.count))))));
  const batch = d.last_batch;
  const modelLine = h("p", { class: "faint small" }, batch
    ? `Model keek laatst ${ago(batch.t)} naar ${num(batch.done)} van ${num(batch.due)} spelers (${num(batch.seconds)} s).`
    : "Het model heeft nog niet gekeken; dat gebeurt 's nachts tussen 3 en 7 u.",
    ctx.can("admin") ? btn("Nu laten kijken", { kind: "ghost small", onclick: async () => {
      try { toast((await post("/api/pulse/run")).message); } catch (x) { toast(x.message, true); }
    } }) : null);
  ctx.page("Pulse", "Waarom spelers spelen, blijven en stoppen. Cijfers van de plugin, redenen van het lokale model.",
    subnav("pulse"), tally, lk.now_locked ? lockPanel : null,
    h("section", { class: "panel" }, h("h2", {}, "Spelers per dag", h("small", {}, "30 dagen · groen = terugkerend, amber = nieuw")), series),
    h("div", { class: "grid-2" },
      h("section", { class: "panel" }, h("h2", {}, "Start van nieuwe spelers", h("small", {}, `${num(fun.newcomers)} nieuw in ${fun.days} dagen`)), funnelEl,
        fun.biggest_drop ? h("p", { class: "small" }, "Grootste drop: ", h("b", {}, fun.biggest_drop), ` (−${Math.round(fun.biggest_drop_pts * 100)} pt)`) : null),
      h("div", { class: "stack" },
        h("section", { class: "panel" }, h("h2", {}, "Status", h("small", {}, "spelers van de laatste 30 dagen")), statusChips),
        h("section", { class: "panel" }, h("h2", {}, "Wanneer ze spelen", h("small", {}, "gemiddeld per uur, 4 weken")), hourGrid(d.hours)))),
    h("div", { class: "grid-2" },
      h("section", { class: "panel" }, h("h2", {}, "Waarom ze stoppen", h("small", {}, "model, laatste 30 dagen")), reasonBars("stop_reason", rs.names.stop_reason)),
      h("section", { class: "panel" }, h("h2", {}, "Wat ze vasthoudt", h("small", {}, "model")), reasonBars("stay_reason", rs.names.stay_reason))),
    h("div", { class: "grid-3" },
      h("section", { class: "panel" }, h("h2", {}, "Dreigen te stoppen", h("small", {}, "risico ≥ 55%")), riskRows),
      h("section", { class: "panel" }, h("h2", {}, "Vaste spelers weg", h("small", {}, "7+ dagen")), goneRows),
      h("section", { class: "panel" }, h("h2", {}, "Frustratie", h("small", {}, "deze week")), frRows)),
    lk.now_locked ? null : lockPanel, modelLine);
}

// ---------------------------------------------------------------- players
async function players() {
  const params = new URLSearchParams(location.search);
  const q = params.get("q") || "", sort = params.get("sort") || "recent", status = params.get("status") || "";
  const url = (over) => { const p = new URLSearchParams({ q, sort, status, ...over }); for (const [k, v] of [...p]) if (!v) p.delete(k); return `/pulse/players?${p}`; };
  const input = h("input", { type: "search", value: q, placeholder: "Zoek een speler", autocapitalize: "none", spellcheck: "false", "aria-label": "Zoek een speler" });
  let t;
  input.addEventListener("input", () => { clearTimeout(t); t = setTimeout(() => ctx.go(url({ q: input.value.trim() }), true), 300); });
  const seg = h("div", { class: "segmented", role: "group", "aria-label": "Sorteren" },
    ...[["recent", "Recent"], ["risk", "Risico"], ["hours", "Speeltijd"], ["new", "Nieuwste"], ["name", "Naam"]].map(([k, l]) =>
      h("button", { type: "button", "aria-pressed": String(k === sort), onclick: () => ctx.go(url({ sort: k }), true) }, l)));
  const sel = h("select", { "aria-label": "Status", onchange: (e) => ctx.go(url({ status: e.target.value }), true) },
    h("option", { value: "" }, "Elke status"), Object.entries(STATUS).map(([k, l]) => h("option", { value: k, selected: k === status }, l)),
    h("option", { value: "locked_out", selected: status === "locked_out" }, "🔑 Raakt niet binnen"));
  const d = await get("/api/pulse/players", { q, sort, status });
  const list = d.players.length ? h("div", { class: "table-wrap" }, h("table", {},
    h("thead", {}, h("tr", {}, h("th", {}, "Speler"), h("th", {}, "Status"), h("th", {}, "Risico"), h("th", { class: "hide-s" }, "Dagen (30)"),
      h("th", { class: "hide-s" }, "Uren (30)"), h("th", { class: "hide-s" }, "Type"), h("th", {}, "Laatst"))),
    h("tbody", {}, d.players.map((p) => h("tr", { class: "click", onclick: () => ctx.go(`/pulse/players/${p.uuid}`) },
      h("td", {}, h("a", { href: `/pulse/players/${p.uuid}` }, h("b", {}, p.name))), h("td", { title: p.why }, statusTag(p.status), p.lockout ? [" ", lockTag(p.lockout)] : null),
      h("td", {}, riskTag(p.risk)), h("td", { class: "hide-s" }, num(p.days_30)), h("td", { class: "hide-s" }, num(p.hours_30)),
      h("td", { class: "hide-s" }, TYPES[p.type] || "–"), h("td", {}, ago(p.last_seen)))))))
    : empty(q ? "Niemand gevonden" : "Nog geen spelers", q ? `Geen speler met "${q}" in de naam.` : "Spelers verschijnen na hun eerste sessie met DbsdwPulse.");
  ctx.page("Spelers", `${num(d.total)} spelers.`, subnav("pulse-players"), h("div", { class: "filters" }, input, seg, sel),
    h("section", { class: "panel flush" }, list));
  if (q) { input.focus(); input.setSelectionRange(q.length, q.length); }
}

// ---------------------------------------------------------------- one player
function answerPanel(v, names, uuid) {
  if (!v) return h("section", { class: "panel" }, h("h2", {}, "Model"), h("p", { class: "muted" }, "Het model heeft deze speler nog niet bekeken."));
  const optName = (q, k) => (q === "stop_reason" || q === "stay_reason" ? names[q][k] : q === "player_type" ? TYPES[k]
    : q === "suggestion" ? SUGGEST[k] : q === "next_check" ? NEXT[k] : k) || k;
  const blocks = Object.entries(v.answers).map(([q, a]) => {
    if (q === "risk_next_week") {
      const probs = a.probabilities;
      return h("div", { class: "answer" }, h("h3", {}, QUESTIONS[q], " ", riskTag(a.score)),
        h("div", { class: "hbars" }, Object.keys(probs).map((k) => hbar(RISK_LEVELS[+k] || k, probs[k], pct(probs[k])))));
    }
    const rows = Object.entries(a.probabilities).sort((x, y) => y[1] - x[1]).slice(0, 4);
    return h("div", { class: "answer" }, h("h3", {}, QUESTIONS[q] || q),
      h("div", { class: "hbars" }, rows.map(([k, p]) => {
        const rule = a.rule && a.rule[k];
        const own = a.model && a.model[k];
        return hbar(optName(q, k), p, pct(p) + (rule && rule > own ? ` (model ${pct(own)})` : ""), rule && rule > own ? "ruled" : "");
      })));
  });
  const labelSel = h("select", { "aria-label": "Echte reden" }, h("option", { value: "" }, "Echte reden kiezen…"),
    Object.entries(names.stop_reason).map(([k, l]) => h("option", { value: k }, l)));
  const label = async (field, value) => {
    try { await post(`/api/pulse/players/${uuid}/label`, { field, value, verdict: v.id }); toast("Bewaard: dit maakt het model beter meetbaar."); }
    catch (x) { toast(x.message, true); }
  };
  const staff = ctx.can("staff") ? h("div", { class: "label-bar" }, h("span", { class: "faint small" }, "Klopt dit?"),
    btn("Klopt", { kind: "ghost small", onclick: () => label("verdict", "right") }),
    btn("Klopt niet", { kind: "ghost small", onclick: () => label("verdict", "wrong") }),
    labelSel, btn("Reden bewaren", { kind: "ghost small", onclick: () => labelSel.value ? label("stop_reason", labelSel.value) : toast("Kies eerst een reden.", true) })) : null;
  return h("section", { class: "panel" }, h("h2", {}, "Model", h("small", {}, `${when(v.t)} · ${v.model || ""} · ${num(Math.round((v.ms || 0) / 1000))} s`)),
    h("div", { class: "answers" }, blocks),
    h("p", { class: "faint small" }, "Balk met stip: een regel uit de feiten zette die optie minstens zo hoog (zoals bij de anticheat); tussen haakjes wat het model zelf zei."),
    h("h3", {}, "Wat het model las"), h("ol", { class: "findings" }, v.findings.map((f) => h("li", {}, f))), staff);
}

async function player(uuid) {
  const d = await get(`/api/pulse/players/${uuid}`);
  const p = d.player;
  const v = d.verdicts[0];
  const minutes = columns(d.per_day.map(([day, m]) => [dayLabel(day), m]), { height: 120, aria: "Minuten per dag",
    tipText: (r) => `${r[0]}: ${num(r[1])} min actief` });
  const sessions = h("div", { class: "table-wrap" }, h("table", {},
    h("thead", {}, h("tr", {}, h("th", {}, "Start"), h("th", {}, "Server"), h("th", {}, "Duur"), h("th", { class: "hide-s" }, "Actief"),
      h("th", { class: "hide-s" }, "Ping"), h("th", {}, "Einde"))),
    h("tbody", {}, d.sessions.map((s) => h("tr", {}, h("td", {}, when(s.start)), h("td", {}, s.server),
      h("td", {}, `${num(Math.round(((s.end || s.last) - s.start) / 60000))} min`), h("td", { class: "hide-s" }, `${num(Math.round(s.active_s / 60))} min`),
      h("td", { class: "hide-s" }, s.ping_avg !== null ? `${s.ping_avg} / ${s.ping_max} ms` : "–"),
      h("td", {}, s.final ? (s.quit === "kick" ? h("span", { class: "pstatus stopped" }, `kick: ${s.quit_detail || "?"}`) : s.quit || "–") : h("span", { class: "pstatus active" }, "online")))))));
  const cmdRows = d.commands.length ? h("div", { class: "chips" }, d.commands.map(([c, n]) => h("span", { class: "chip" }, `/${c} ×${num(n)}`)),
    d.failed.map(([c, n]) => h("span", { class: "chip bad", title: "Werkte niet (onbekend of geen rechten)" }, `/${c.split(":").pop()} ✕${num(n)}`)))
    : h("p", { class: "muted" }, "Nog geen commands.");
  const friends = d.friends.length ? h("ul", { class: "rows" }, d.friends.map((f) => h("li", {}, h("a", { href: `/pulse/players/${f.uuid}` },
    avatar(f.name || "?", f.uuid), h("span", { class: "grow" }, h("b", {}, f.name || f.uuid.slice(0, 8)), " ",
      h("span", { class: "faint" }, f.partner_last ? `speelde ${ago(f.partner_last)}` : "")),
    h("span", { class: "num" }, `${num(Math.round(f.near_s / 60))} min samen`)))))
    : h("p", { class: "muted" }, "Speelt (nog) niet bij anderen in de buurt.");
  const timeline = d.moments.length ? h("ul", { class: "rows timeline" }, d.moments.slice(0, 60).map((m) => h("li", {}, h("div", { class: "row" },
    h("span", { class: "faint" }, when(m.t)), h("span", { class: `mtag ${m.kind}` }, MOMENTS[m.kind] || m.kind),
    h("span", { class: "grow" }, m.detail), m.last10 ? h("span", { class: "chip", title: "In de 10 minuten voor het verlaten" }, "voor quit") : null))))
    : h("p", { class: "muted" }, "Geen bijzondere momenten.");
  const st = d.stats;
  const km = ((st.walk_cm || 0) + (st.sprint_cm || 0) + (st.swim_cm || 0) + (st.fly_cm || 0) + (st.boat_cm || 0) + (st.horse_cm || 0)) / 100000;
  const tally = h("div", { class: "tally" },
    h("div", {}, h("b", {}, num(d.play_hours)), h("span", {}, "uur actief (90 d)")),
    h("div", {}, h("b", {}, num(d.session_count)), h("span", {}, "sessies")),
    h("div", {}, h("b", {}, num(Math.round(km * 10) / 10)), h("span", {}, "km afgelegd")),
    h("div", {}, h("b", {}, num((d.counters["place:building"] || 0) + (d.counters["place:other"] || 0))), h("span", {}, "blokken geplaatst")),
    h("div", {}, h("b", {}, num(st.mob_kills || 0)), h("span", {}, "mobs gedood")),
    h("div", {}, h("b", {}, num(st.deaths || 0)), h("span", {}, "keer dood")));
  const snaps = Object.entries(d.snapshots);
  const au = d.auth, lo = au.lockout;
  const authPanel = au.events.length ? h("section", { class: "panel" + (lo ? " warn" : "") },
    h("h2", {}, "Inloggen", h("small", {}, "AuthMe-loginscherm · 30 dagen")),
    lo ? h("div", { class: "lockout" }, h("p", {}, lockTag(lo.level), " ",
      h("b", {}, lo.gave_up ? "Gaf het op" : "Raakt niet binnen"), ` sinds ${when(lo.since)}: `,
      lo.kinds.map(([, l, n]) => `${n}× ${l.toLowerCase()}`).join(", "), lo.forgot ? ", klikte op de knop Wachtwoord vergeten" : "", "."),
      h("p", { class: "small" }, "Helpen: ", h("code", {}, resetCmd(p.name)), " en de speler laten weten (via Discord of school). E-mailherstel staat niet aan, dus de knop Wachtwoord vergeten? helpt de speler niet."))
      : null,
    h("ul", { class: "rows" }, au.events.slice(0, 12).map((e) => h("li", {}, h("div", { class: "row" },
      h("span", { class: "faint" }, when(e.t)), h("span", { class: `mtag auth ${e.kind}` }, e.label),
      h("span", { class: "grow faint" }, [e.forgot ? "klikte op vergeten" : "", e.waited_s ? `${num(e.waited_s)} s op het scherm` : ""].filter(Boolean).join(" · ")))))))
    : null;
  const pg = ctx.page(p.name, [STATUS[d.status], d.why, `eerst ${when(p.first_seen)}`, `laatst ${ago(p.last_seen)}`].filter(Boolean).join(" · "),
    subnav("pulse-players"), authPanel && lo ? authPanel : null, tally,
    h("section", { class: "panel" }, h("h2", {}, "Minuten per dag", h("small", {}, "30 dagen")), minutes),
    h("div", { class: "grid-2" }, answerPanel(v, d.names, p.uuid),
      h("div", { class: "stack" },
        h("section", { class: "panel" }, h("h2", {}, "Speelt met"), friends),
        h("section", { class: "panel" }, h("h2", {}, "Commands"), cmdRows),
        snaps.length ? h("section", { class: "panel" }, h("h2", {}, "Voortgang", h("small", {}, "laatste stand")),
          h("ul", { class: "rows" }, snaps.map(([k, val]) => h("li", {}, h("div", { class: "row" }, h("span", { class: "grow" }, snapName(k)), h("span", { class: "num" }, val)))))) : null,
        d.labels.length ? h("section", { class: "panel" }, h("h2", {}, "Labels"), h("ul", { class: "rows" }, d.labels.map((l) => h("li", {}, h("div", { class: "row" },
          h("span", { class: "grow" }, l.field === "verdict" ? (l.value === "right" ? "Model klopte" : "Model klopte niet") : (d.names.stop_reason[l.value] || l.value)),
          h("span", { class: "faint" }, `${l.source === "welcome_back" ? "speler zelf" : l.by_user} · ${when(l.t)}`)))))) : null)),
    h("section", { class: "panel" }, h("h2", {}, "Momenten"), timeline),
    authPanel && !lo ? authPanel : null,
    ctx.notesPanel("player", p.uuid, "Notities over deze speler"),
    h("section", { class: "panel flush" }, h("h2", {}, "Sessies", h("small", {}, `laatste ${d.sessions.length}`)), sessions));
  pg.querySelector(".page-head").prepend(avatar(p.name, p.uuid, true));
  pg.querySelector(".page-head").classList.add("with-avatar");
}

// ---------------------------------------------------------------- insights
async function insights() {
  const d = await get("/api/pulse/insights");
  const fun = d.funnel;
  const coh = d.cohorts.length ? h("div", { class: "table-wrap" }, h("table", {},
    h("thead", {}, h("tr", {}, h("th", {}, "Week"), h("th", {}, "Nieuw"), h("th", {}, "Dag 1"), h("th", {}, "Week 1"), h("th", {}, "Week 2"), h("th", {}, "Maand 1"))),
    h("tbody", {}, d.cohorts.map((c) => h("tr", {}, h("td", { class: "nowrap", title: c.week }, "W" + c.week.slice(-2)), h("td", {}, num(c.n)),
      ["d1", "w1", "w2", "m1"].map((k) => h("td", { title: `${c[k].back} van ${c[k].eligible}` }, c[k].rate === null ? h("span", { class: "faint" }, "nog niet") : pct(c[k].rate))))))))
    : empty("Nog geen nieuwe spelers", "Cohorten verschijnen na de eerste week.");
  const f = d.features;
  const feats = h("div", { class: "hbars" }, f.features.map((x) => hbar(x.label, x.share, x.share === null ? "–" : `${pct(x.share)} · ${num(x.users)}`)));
  const cmds = h("div", { class: "chips" }, f.commands.map(([c, n]) => h("span", { class: "chip" }, `/${c} · ${num(n)}`)));
  const failed = f.failed.length ? h("ul", { class: "rows" }, f.failed.map(([c, n]) => h("li", {}, h("div", { class: "row" },
    h("span", { class: "grow" }, "/" + c.split(":").pop(), h("span", { class: "faint" }, c.startsWith("noperm") ? " · geen rechten" : " · bestaat niet")),
    h("span", { class: "num" }, `${num(n)} spelers`)))))
    : h("p", { class: "muted" }, "Geen mislukte commands.");
  const pr = d.predictors;
  const preds = pr.enough ? h("div", { class: "table-wrap" }, h("table", {},
    h("thead", {}, h("tr", {}, h("th", {}, "In week 1"), h("th", {}, "Bleef (deed het)"), h("th", {}, "Bleef (niet)"), h("th", {}, "Verschil"))),
    h("tbody", {}, pr.rows.map((r) => h("tr", {}, h("td", { title: r.key }, r.label), h("td", {}, `${pct(r.did_rate)} (${num(r.did)})`),
      h("td", {}, `${pct(r.not_rate)} (${num(r.not)})`), h("td", {}, h("b", {}, (r.diff > 0 ? "+" : "") + Math.round(r.diff * 100) + " pt")))))))
    : empty("Nog te weinig data", `Dit vraagt minstens 20 spelers die 5 tot 25 weken geleden begonnen (nu ${num(pr.pool)}).`);
  const rs = d.reasons;
  const acc = rs.model_compared ? `${num(rs.model_agrees)} van ${num(rs.model_compared)} keer gaf het model dezelfde reden als de speler zelf.` : "Nog geen antwoorden van spelers om mee te vergelijken.";
  const fr = d.frustration;
  ctx.page("Inzichten", "Wat nieuwe spelers doen, wat ze vasthoudt en waar het misgaat.", subnav("pulse-insights"),
    h("div", { class: "grid-2" },
      h("section", { class: "panel" }, h("h2", {}, "Start van nieuwe spelers", h("small", {}, `${num(fun.newcomers)} in ${fun.days} d`)),
        h("div", { class: "hbars" }, fun.steps.map((s) => hbar(s.label, s.rate, s.rate === null ? "–" : `${pct(s.rate)} · ${num(s.passed)}/${num(s.pool)}`, s.label === fun.biggest_drop ? "warn" : "")))),
      h("section", { class: "panel" }, h("h2", {}, "Komen ze terug?", h("small", {}, "per week van eerste join")), coh)),
    h("section", { class: "panel" }, h("h2", {}, "Wie dit in week 1 doet, blijft vaker", h("small", {}, "nog actief na een maand · samenhang, geen bewijs van oorzaak")), preds),
    h("div", { class: "grid-2" },
      h("section", { class: "panel" }, h("h2", {}, "Gebruik van features", h("small", {}, `actieve spelers, ${f.days} d`)), feats,
        h("h3", {}, "Meest gebruikte commands"), cmds),
      h("section", { class: "panel" }, h("h2", {}, "Commands die niet werken", h("small", {}, "ontbrekende alias of verkeerde tip?")), failed)),
    h("div", { class: "grid-2" },
      h("section", { class: "panel" }, h("h2", {}, "Frustratie en techniek", h("small", {}, `${fr.days} d`)),
        h("ul", { class: "rows" }, fr.kinds.map((k) => h("li", {}, h("div", { class: "row" }, h("span", { class: "grow" }, k.label),
          h("span", { class: "faint" }, `ervoor ${num(k.previous)}`), h("span", { class: "num" }, num(k.count)))))),
        h("p", { class: "small" }, `Ping gemiddeld ${fr.ping_avg ?? "–"} ms · laagste TPS ${fr.tps_min ?? "–"} · ${num(fr.high_ping_sessions)} sessies met ping ≥ 300 ms`),
        fr.kicked_not_back.length ? h("p", { class: "small" }, "Gekickt en niet teruggekomen: ",
          fr.kicked_not_back.map((x, i) => [i ? ", " : "", playerLink(x.uuid, x.name), ` (${x.reason || "?"})`])) : null),
      h("section", { class: "panel" }, h("h2", {}, "Klopt het model?"),
        h("p", {}, acc),
        h("p", { class: "small" }, `Staff: ${num(rs.staff_right)}× klopt, ${num(rs.staff_wrong)}× klopt niet (90 d).`),
        rs.labels.length ? h("div", { class: "hbars" }, rs.labels.map(([k, n]) => hbar(rs.names.stop_reason[k] || k, n / rs.label_total, num(n)))) : null,
        h("p", { class: "faint small" }, "Antwoorden komen uit de welkom-terug-vraag aan spelers die 14+ dagen weg waren, en uit staff-labels op de spelerspagina."))));
}

// ---------------------------------------------------------------- reports
function reportCard(r, full = false) {
  return h("article", { class: "panel report" }, h("h2", {}, full ? r.title : h("a", { href: `/pulse/reports/${r.week}` }, r.title),
    h("small", {}, r.posted ? "in #pulse gepost" : "nog niet gepost")), h("p", {}, md(r.description)),
    (full ? r.fields : r.fields.slice(0, 3)).map(([name, value]) => h("div", { class: "report-field" }, h("h3", {}, name),
      value.split("\n").map((line) => h("p", {}, md(line))))));
}

// Discord's **bold** and _italic_ only, as DOM (never innerHTML).
function md(text) {
  const out = [];
  const re = /\*\*([^*]+)\*\*|_([^_]+)_/g;
  let last = 0, m;
  while ((m = re.exec(text))) {
    if (m.index > last) out.push(text.slice(last, m.index));
    out.push(m[1] !== undefined ? h("b", {}, m[1]) : h("i", {}, m[2]));
    last = re.lastIndex;
  }
  if (last < text.length) out.push(text.slice(last));
  return out;
}

async function reports() {
  const d = await get("/api/pulse/reports");
  const rebuild = ctx.can("admin") ? btn("Rapport vorige week opnieuw maken", { kind: "ghost small", onclick: async () => {
    if (!(await confirmDialog({ title: "Rapport opnieuw maken?", text: "Het rapport van vorige week wordt opnieuw berekend en opnieuw in #pulse gepost.", ok: "Opnieuw maken" }))) return;
    try { toast((await post("/api/pulse/reports/rebuild")).message); ctx.go("/pulse/reports", true); } catch (x) { toast(x.message, true); }
  } }) : null;
  ctx.page("Rapporten", "Elke maandag om 9 u: de week ervoor, ook in #pulse op Discord.", subnav("pulse-reports"),
    rebuild ? h("div", { class: "filters" }, rebuild) : null,
    d.reports.length ? d.reports.map((r) => reportCard(r)) : h("section", { class: "panel" }, empty("Nog geen rapporten", "Het eerste rapport komt maandag om 9 u.")));
}

async function report(week) {
  const r = await get(`/api/pulse/reports/${week}`);
  ctx.page(`Rapport ${week}`, `Gemaakt ${when(r.t)}.`, subnav("pulse-reports"), reportCard(r, true));
}
