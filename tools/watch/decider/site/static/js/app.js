// staff.dbsdw.com app: a tiny History-API router and one function per page (Cheats here, Pulse in pulse.js).
import { get, post } from "./api.js";
import { pulseRoutes } from "./pulse.js";
import { mapRoutes } from "./map.js";
import { bars, hideTip, weather } from "./charts.js";
import {
  ago, avatar, banEnds, btn, categoryOf, checkTag, clock, confirmDialog, copy, empty, fixed, h, lengthDialog, lengthLabel,
  linkDialog, num, pct, spinner,
  statusTag, svg, toast, verdict, when, whenSec,
} from "./ui.js";

const ME = { user: document.body.dataset.user, role: document.body.dataset.role };
const RANK = { viewer: 0, staff: 1, admin: 2 };
const can = (role) => RANK[ME.role] >= RANK[role];
const main = document.getElementById("main");
let cleanup = [];

// ---------------------------------------------------------------- router
const routes = [
  [/^\/$/, overview, "overview"],
  [/^\/cases$/, cases, "cases"],
  [/^\/cases\/([A-Za-z0-9_.-]+)(\/3d)?$/, casePage, "cases"],
  [/^\/flags$/, flagsPage, "flags"],
  [/^\/players$/, players, "players"],
  [/^\/players\/([0-9a-fA-F-]{32,36})$/, playerPage, "players"],
  [/^\/users$/, users, "users"],
  [/^\/audit$/, audit, "users"],
  [/^\/account$/, account, "account"],
];
// Pulse pages get the shared helpers here (no import cycle).
routes.push(...pulseRoutes({ page, go, can, notesPanel }));
routes.push(...mapRoutes({ page, onLeave: (f) => cleanup.push(f) }));

export function go(url, replace = false) {
  if (url === location.pathname + location.search) return render();
  history[replace ? "replaceState" : "pushState"]({}, "", url);
  render();
}

async function render() {
  cleanup.forEach((f) => { try { f(); } catch { /* ignore */ } });
  cleanup = [];
  hideTip();
  const path = location.pathname;
  for (const [re, fn, nav] of routes) {
    const m = path.match(re);
    if (!m) continue;
    document.querySelectorAll(".rail a[data-nav]").forEach((a) => {
      if (a.dataset.nav === nav) a.setAttribute("aria-current", "page"); else a.removeAttribute("aria-current");
    });
    main.replaceChildren(spinner());
    try {
      await fn(...m.slice(1));
    } catch (e) {
      main.replaceChildren(h("div", { class: "page" }, empty("Dit lukte niet", e.message)));
    }
    main.focus({ preventScroll: true });
    return;
  }
  main.replaceChildren(h("div", { class: "page" }, empty("Niet gevonden", "Deze pagina bestaat niet.")));
}

document.addEventListener("click", (e) => {
  const a = e.target.closest("a[href]");
  if (!a || a.target || e.metaKey || e.ctrlKey || e.shiftKey || e.button !== 0) return;
  const url = new URL(a.href);
  if (url.origin !== location.origin || url.pathname.startsWith("/media/") || url.pathname.startsWith("/static/")) return;
  e.preventDefault();
  go(url.pathname + url.search);
  window.scrollTo(0, 0);
});
window.addEventListener("popstate", render);

function page(title, sub, ...content) {
  const p = h("div", { class: "page" }, h("header", { class: "page-head" }, h("div", {}, h("h1", {}, title), sub ? h("p", {}, sub) : null)), ...content);
  main.replaceChildren(p);
  document.title = `${title} · DBSDW Staff`;
  return p;
}

const playerLink = (uuid, name) => h("a", { href: `/players/${uuid}` }, name || uuid);

// ---------------------------------------------------------------- overview
async function overview() {
  const d = await get("/api/overview");
  setBadge(d.open_cases);
  const t = d.totals;
  const tally = h("div", { class: "tally" },
    h("div", { class: d.open_cases ? "alert" : "" }, h("b", {}, num(d.open_cases)), h("span", {}, d.open_cases === 1 ? "case wacht op een beslissing" : "cases wachten op een beslissing")),
    h("div", {}, h("b", {}, num(t.day)), h("span", {}, "flags vandaag (24 u)")),
    h("div", {}, h("b", {}, num(t.players_day)), h("span", {}, "spelers geflagd")),
    h("div", {}, h("b", {}, num(t.week)), h("span", {}, "flags deze week")));
  const sky = h("section", { class: "panel" }, h("h2", {}, "Flag-weer", h("small", {}, "per uur, laatste 7 dagen. Tik een uur om die flags te zien.")),
    weather(d.hours, (start) => go(`/flags?since=${start}&until=${start + 3600000}`)));
  const caseList = h("ul", { class: "rows" }, d.cases.length ? d.cases.map((c) => h("li", {},
    h("a", { href: `/cases/${c.id}` }, avatar(c.player, c.uuid), h("span", { class: "grow" }, h("b", {}, c.player), " ", h("span", { class: "muted" }, ago(c.time))),
      verdict(c.real_cheat, c.false_alarm), statusTag(c.status_group, c.status))))
    : h("li", {}, empty("Nog geen cases", "Als het model iemand als cheater ziet, verschijnt die hier en in Discord.")));
  const maxP = Math.max(1, ...d.top_players.map((p) => p.count));
  const topPlayers = h("ul", { class: "rows" }, d.top_players.length ? d.top_players.map((p) => h("li", {},
    h("a", { href: `/players/${p.uuid}` }, avatar(p.name, p.uuid), h("span", { class: "grow" }, p.name, h("span", { class: "faint" }, ` · ${p.checks} checks`)),
      meterBar(p.count / maxP), h("span", { class: "num" }, num(p.count)))))
    : h("li", {}, empty("Rustig", "Geen flags in de laatste 24 uur.")));
  const maxC = Math.max(1, ...d.top_checks.map((c) => c.count));
  const topChecks = h("ul", { class: "rows" }, d.top_checks.length ? d.top_checks.map((c) => h("li", {},
    h("a", { href: `/flags?check=${encodeURIComponent(c.name)}` }, h("span", { class: "grow" }, checkTag(c.name, c.category), h("span", { class: "faint" }, ` · ${c.players} spelers`)),
      meterBar(c.count / maxC, categoryOf(c.name, c.category)), h("span", { class: "num" }, num(c.count)))))
    : h("li", {}, empty("Rustig", "Geen flags in de laatste 24 uur.")));
  const live = liveFeed();
  page("Overzicht", null, tally, sky, live.el,
    h("div", { class: "grid-3" },
      h("section", { class: "panel" }, h("h2", {}, "Laatste cases", h("small", {}, h("a", { href: "/cases" }, "alle cases"))), caseList),
      h("section", { class: "panel" }, h("h2", {}, "Meest geflagd", h("small", {}, "24 u")), topPlayers),
      h("section", { class: "panel" }, h("h2", {}, "Checks", h("small", {}, "24 u")), topChecks)));
  const timer = setInterval(() => { if (document.visibilityState === "visible" && location.pathname === "/") get("/api/overview").then((x) => setBadge(x.open_cases)).catch(() => {}); }, 60000);
  cleanup.push(() => clearInterval(timer), live.stop);
}

// The newest flags as they come in (polls every 4 s while the tab is visible).
function liveFeed() {
  const list = h("ul", { class: "rows live-list" });
  const state = h("span", { class: "live-dot", title: "Live" });
  const el = h("section", { class: "panel" }, h("h2", {}, state, "Live", h("small", {}, "nieuwste flags, ververst vanzelf"),
    h("small", { class: "push" }, h("a", { href: "/flags" }, "alle flags"))), list);
  let after = null, stopped = false, timer = null;
  const row = (f, fresh) => h("li", { class: fresh ? "new" : "" }, h("a", { href: `/players/${f.uuid}` },
    avatar(f.player, f.uuid), h("span", { class: "grow" }, h("b", {}, f.player), " ", checkTag(f.check, f.category),
      h("span", { class: "faint hide-s" }, f.info ? ` ${f.info}` : "")),
    h("span", { class: "muted nowrap" }, `VL ${f.vl ?? "?"}`), h("span", { class: "faint nowrap" }, clock(f.t))));
  async function tick(first) {
    if (stopped) return;
    if (document.visibilityState === "visible") {
      try {
        const d = await get("/api/flags", after ? { after, limit: 50 } : { limit: 12 });
        if (d.flags.length) {
          after = d.flags[0].id;
          list.prepend(...d.flags.map((f) => row(f, !first)));
          while (list.children.length > 12) list.lastChild.remove();
        } else if (first) {
          list.replaceChildren(h("li", {}, empty("Nog stil", "Nieuwe flags verschijnen hier meteen.")));
          after = 0;
        }
        if (list.querySelector(".empty") && list.children.length > 1) list.querySelector(".empty").closest("li").remove();
        state.classList.remove("off");
      } catch { state.classList.add("off"); }
    }
    timer = setTimeout(() => tick(false), 4000);
  }
  tick(true);
  return { el, stop: () => { stopped = true; clearTimeout(timer); } };
}

function meterBar(f, cat) {
  const i = h("i");
  i.style.width = Math.max(3, Math.round(f * 100)) + "%";
  return h("span", { class: "bar hide-s " + (cat || "") }, i);
}

function setBadge(n) {
  const b = document.getElementById("open-badge");
  b.hidden = !n;
  b.textContent = n > 99 ? "99+" : String(n || "");
}

// ---------------------------------------------------------------- cases
async function cases() {
  const params = new URLSearchParams(location.search);
  const status = params.get("status") || "open";
  const d = await get("/api/cases", status === "all" ? {} : { status });
  const seg = h("div", { class: "segmented", role: "group", "aria-label": "Status" },
    ...[["open", "Open"], ["approved", "Goedgekeurd"], ["denied", "Afgewezen"], ["all", "Alle"]].map(([k, l]) =>
      h("button", { type: "button", "aria-pressed": String(k === status), onclick: () => go(`/cases?status=${k}`, true) }, l)));
  if (status === "open") setBadge(d.cases.length);
  const table = d.cases.length ? h("div", { class: "table-wrap" }, h("table", {},
    h("thead", {}, h("tr", {}, h("th", {}, "Speler"), h("th", {}, "Oordeel"), h("th", { class: "hide-s" }, "Checks"), h("th", {}, "Status"), h("th", { class: "hide-s" }, "Wanneer"))),
    h("tbody", {}, d.cases.map((c) => h("tr", { class: "click", onclick: () => go(`/cases/${c.id}`) },
      h("td", {}, h("span", { class: "name-cell" }, h("a", { href: `/cases/${c.id}` }, h("b", {}, c.player)), c.has_blocks ? h("span", { class: "chip", title: "3D met blokken" }, svg("M12 2 3 7v10l9 5 9-5V7z"), "3D") : null)),
      h("td", {}, verdict(c.real_cheat, c.false_alarm)),
      h("td", { class: "hide-s" }, h("div", { class: "chips" }, c.checks.slice(0, 4).map(([k, n]) => h("span", { class: "chip" }, `${k} ×${n}`)))),
      h("td", {}, statusTag(c.status_group, c.status), c.decided_by ? h("div", { class: "faint" }, c.decided_by) : null),
      h("td", { class: "hide-s nowrap" }, when(c.time)))))))
    : empty(status === "open" ? "Niets te beslissen" : "Geen cases", status === "open" ? "Alle cases zijn afgehandeld." : "Er zijn nog geen cases met deze status.");
  page("Cases", "Spelers die het model als waarschijnlijke cheater zag. Niets wordt automatisch gebanned.",
    seg, h("section", { class: "panel flush" }, table));
}

async function casePage(id, threeD) {
  const c = await get(`/api/cases/${id}`);
  document.title = `${c.player} · case · DBSDW Cheats`;
  const actions = h("div", { class: "case-actions" });
  const decision = h("div");
  const renderDecision = (x) => {
    actions.replaceChildren();
    if (x.status_group === "open" && can("staff")) {
      actions.append(
        btn("Meer info", { kind: "ghost", title: "Speler extra goed volgen; een nieuwe case komt als hij blijft flaggen", onclick: () => act("more") }),
        btn("Vals alarm", { kind: "good", onclick: () => act("deny") }),
        btn("Ban…", { kind: "danger", onclick: () => act("approve") }));
    }
    // one card, one row per topic: what was decided, what the player may not do, why the case exists
    const rows = [];
    const row = (label, ...body) => rows.push(h("div", { class: "dec-row" }, h("span", { class: "dec-k" }, label), h("div", { class: "dec-v" }, ...body)));
    if (x.status_group !== "open") {
      const banText = x.status_group === "approved" ? banLine(x.ban) : null;
      const buttons = x.status_group === "approved" ? banButtons(id, x, (y) => { Object.assign(c, y); renderDecision(y); }) : [];
      row("Beslissing",
        h("div", { class: "dec-line" }, statusTag(x.status_group, x.status),
          h("span", { class: "muted" }, `door ${x.decided_by || "?"}${x.decided_via ? ` via ${x.decided_via === "site" ? "de site" : "Discord"}` : ""}, ${when(x.decided_at)}`)),
        banText ? h("div", { class: "dec-line" }, banText) : null,
        buttons.length ? h("div", { class: "decision-actions" }, buttons) : null);
    }
    const hl = holdLine(x.hold);
    if (hl) {
      const activeHold = x.hold && (x.hold.state === "active" || x.hold.state === "release_failed");
      row("Beperking", h("div", { class: "dec-line" }, h("span", { class: activeHold ? "verdict cheat" : "muted" }, hl)),
        activeHold && can("staff") ? h("div", { class: "decision-actions" }, btn("Beperkingen opheffen", { kind: "ghost small", onclick: release })) : null);
    }
    if (x.trip || x.evidence) {
      row("Aanleiding",
        x.trip ? h("div", { class: "dec-line" }, h("span", { class: "verdict cheat" }, `Automatisch: ${x.trip.score} gewogen flags in ${x.trip.window_seconds} s (grens ${x.trip.threshold})`)) : null,
        x.trip ? h("div", { class: "dec-line muted small" }, "Drempel overschreden, het model is overgeslagen.") : null,
        x.evidence ? h("div", { class: "dec-line muted small" }, `${x.evidence} latere checkpoint(s) met een hoge score bij deze case gevoegd`) : null);
    }
    decision.replaceChildren(...(rows.length ? [h("section", { class: "panel decisions" }, rows)] : []));
  };
  async function release() {
    if (!(await confirmDialog({ title: `Beperkingen van ${c.player} opheffen?`, text: "De speler kan weer alles (of gaat uit de reviewbox terug naar de lobby). De case blijft open.", ok: "Opheffen", kind: "good" }))) return;
    try {
      const x = await post(`/api/cases/${id}/release`, {});
      Object.assign(c, x);
      renderDecision(x);
      toast("Opheffen verstuurd");
    } catch (e) { toast(e.message, true); }
  }
  async function act(kind) {
    let body = {};
    if (kind === "approve") {
      const duration = await lengthDialog({ title: `${c.player} bannen?`, initial: c.ban_duration || "30d", ok: `Ban ${c.player}`,
        text: `De ban gaat via LiteBans in jouw naam (${ME.user}). Je kunt de bantijd later nog wijzigen of de ban opheffen.` });
      if (!duration) return;
      body = { duration };
    } else {
      const text = {
        deny: ["Vals alarm?", `De case wordt gesloten als vals alarm. Het model leert hiervan voor ${c.player}.`, "Vals alarm", "good"],
        more: ["Meer info vragen?", `${c.player} wordt de komende checks extra goed gevolgd. Blijft hij flaggen, dan komt er een nieuwe case.`, "Extra volgen", "primary"],
      }[kind];
      if (!(await confirmDialog({ title: text[0], text: text[1], ok: text[2], kind: text[3] }))) return;
    }
    try {
      const x = await post(`/api/cases/${id}/${kind}`, body);
      Object.assign(c, x);
      renderDecision(x);
      toast(kind === "approve" ? `Ban (${lengthLabel(body.duration)}) verstuurd` : kind === "deny" ? "Gesloten als vals alarm" : "Speler wordt extra gevolgd");
    } catch (e) { toast(e.message, true); }
  }
  renderDecision(c);
  // a ban/unban/release waits for the server (it polls every 15 s): refresh until it is done
  const pending = (x) => (x.ban && (x.ban.state === "sent" || x.ban.state === "unban_sent")) || (x.hold && x.hold.state === "release_sent");
  const poll = setInterval(async () => {
    if (!pending(c) || document.visibilityState !== "visible") return;
    try { const x = await get(`/api/cases/${id}`); Object.assign(c, x); renderDecision(x); } catch { /* next round */ }
  }, 5000);
  cleanup.push(() => clearInterval(poll));

  const head = h("header", { class: "case-head" }, avatar(c.player, c.uuid, true),
    h("div", {}, h("h1", {}, c.player),
      h("div", { class: "meta" }, verdict(c.real_cheat, c.false_alarm), statusTag(c.status_group, c.status),
        h("span", {}, c.server), h("span", {}, when(c.time)), h("a", { href: `/players/${c.uuid}` }, "spelerspagina"))),
    actions);

  const replayBox = h("div", { class: "replay-host" });
  const videoBox = c.video
    ? h("video", { controls: true, preload: "metadata", playsinline: true, src: `/media/${id}.mp4` })
    : empty("Geen video", c.clip_error || "Er is geen clip gemaakt voor deze case.");
  const tabs = tabSet([["3d", "3D-replay", replayBox], ["video", "Video", videoBox]], threeD ? "3d" : (c.has_recording ? "3d" : "video"));

  const meterEl = h("div", { class: "meter", title: `cheat ${pct(c.real_cheat)} · twijfel ${pct(c.unsure)} · vals alarm ${pct(c.false_alarm)}` },
    ...[c.real_cheat, c.unsure, c.false_alarm].map((v) => { const i = h("i"); i.style.width = Math.round((v || 0) * 100) + "%"; return i; }));
  const model = h("section", { class: "panel" }, h("h2", {}, "Wat het model zag"),
    meterEl, h("p", { class: "muted" }, `echte cheat ${pct(c.real_cheat)}, twijfel ${pct(c.unsure)}, vals alarm ${pct(c.false_alarm)}`),
    c.findings.length ? h("ul", { class: "findings" }, c.findings.map((f) => h("li", {}, f))) : h("p", { class: "muted" }, "Geen bevindingen."),
    h("div", { class: "kv" }, c.embed.filter(([k]) => k !== "Real cheat").map(([k, v]) => h("div", { class: k === "Checks" || k === "Clip" ? "full" : "" }, h("span", {}, dutch(k)), h("b", {}, v)))));
  const flagTable = flagRows(c.checkpoint_flags.slice().reverse(), { player: false });
  const flagsPanel = h("section", { class: "panel flush" }, h("h2", {}, "Flags in deze case", h("small", {}, `${c.checkpoint_flags.length}`)), flagTable);

  const p = page(c.player, null);
  p.replaceChildren(head, decision, h("section", {}, tabs.el), h("div", { class: "grid-2" }, model, flagsPanel), notesPanel("case", id));
  if (c.has_recording) {
    // the far terrain is big (about 0.6 MB): it loads next to the replay and the viewer adds it when it arrives
    const terrain = fetch(`/api/cases/${id}/terrain`, { credentials: "same-origin" }).then((r) => (r.ok ? r.json() : null)).catch(() => null);
    const { mountReplay } = await import(`./viewer.js?v=${document.body.dataset.v}`);
    const data = await get(`/api/cases/${id}/replay`);
    const startT = Number(new URLSearchParams(location.search).get("t"));
    const viewer = mountReplay(replayBox, data, {
      terrain,
      start: Number.isFinite(startT) && startT > 0 ? startT * 1000 : null,
      full: !!threeD,
      onFull: (on) => history.replaceState({}, "", (on ? `/cases/${id}/3d` : `/cases/${id}`) + location.search),
      onShare: (ms) => copy(`${location.origin}/cases/${id}/3d?t=${(ms / 1000).toFixed(1)}`, "Link naar dit moment gekopieerd"),
    });
    cleanup.push(() => viewer.destroy());
    tabs.onShow = (k) => viewer.setActive(k === "3d");
  } else {
    replayBox.append(empty("Geen 3D-replay", "Deze speler werd nog niet opgenomen toen de case ontstond (opname start pas bij alert of close)."));
  }
}

function dutch(k) {
  return { Server: "Server", Checks: "Checks", "Ping / TPS": "Ping / TPS", Client: "Client", Clip: "Clip", Hold: "Beperking", "More evidence": "Meer bewijs" }[k] || k;
}

function tabSet(items, active) {
  const bar = h("div", { class: "tabs", role: "tablist" });
  const panels = h("div");
  const api = { el: h("div", {}, bar, panels), onShow: null };
  const show = (key) => {
    for (const [k, , el] of items) el.hidden = k !== key;
    bar.querySelectorAll("button").forEach((b) => b.setAttribute("aria-selected", String(b.dataset.k === key)));
    if (api.onShow) api.onShow(key);
  };
  for (const [k, label, el] of items) {
    bar.append(h("button", { type: "button", role: "tab", dataset: { k }, onclick: () => show(k) }, label));
    panels.append(el);
  }
  show(active);
  return api;
}

// ---------------------------------------------------------------- holds
const KIND_NL = { combat: "geen PvP, naar spawn", movement: "geen elytra/pearls", packet: "geen kisten/droppen/pay/sell" };
function holdLine(hold) {
  if (!hold) return null;
  const state = { active: "Beperkt", shadow: "Shadow (niet toegepast)", release_sent: "Beperkingen worden opgeheven…",
    released: `Beperkingen opgeheven${hold.release && hold.release.by ? ` door ${hold.release.by}` : ""}`, release_failed: "Opheffen MISLUKT" }[hold.state] || hold.state;
  const box = hold.server && hold.server !== "survival" && hold.trip;
  const what = box ? "uit het spel, in de reviewbox" : [...(hold.kinds || []).map((k) => KIND_NL[k] || k), "geen /tpa"].join(", ");
  return hold.state === "active" || hold.state === "shadow" ? `${state}: ${what}` : `${state} (${what})`;
}

// ---------------------------------------------------------------- bans
function banLine(ban) {
  ban = ban || {};
  const len = lengthLabel(ban.duration);
  const ends = banEnds(ban.done_at || ban.at, ban.duration);
  const by = ban.by ? ` door ${ban.by}` : "";
  const text = {
    sent: ban.duration ? `ban (${len}) wordt uitgevoerd…` : "ban wordt uitgevoerd…",
    done: !ban.duration ? "gebanned" : ban.duration === "permanent" ? "permanent gebanned"
      : `gebanned voor ${len}${ends ? `, tot ${when(ends)}` : ""}${ban.kind === "change" ? ` (gewijzigd${by})` : ""}`,
    failed: `ban MISLUKT: ${ban.detail || ""}`,
    unban_sent: "unban wordt uitgevoerd…",
    unbanned: `ban opgeheven${by}, ${when(ban.done_at || ban.at)}`,
    unban_failed: `unban MISLUKT: ${ban.detail || ""}`,
  }[ban.state];
  if (!text) return null;
  const bad = ban.state === "failed" || ban.state === "unban_failed";
  return h("span", { class: bad ? "verdict cheat" : "muted" }, text);
}

/** Unban / change length / ban again for an approved case, for staff. onDone(caseDetail) after a change. */
function banButtons(caseId, x, onDone) {
  if (!can("staff")) return [];
  const ban = x.ban || {};
  // waiting for the server (it polls every 15 s); after two minutes staff may try again
  const busy = (ban.state === "sent" || ban.state === "unban_sent") && Date.now() - (ban.at || 0) < 120000;
  const run = async (path, body, msg) => {
    try { const y = await post(`/api/cases/${caseId}/${path}`, body); toast(msg); onDone(y); } catch (e) { toast(e.message, true); }
  };
  const length = async (again) => {
    const duration = await lengthDialog({
      title: again ? `${x.player} opnieuw bannen?` : `Bantijd van ${x.player} wijzigen`,
      text: again ? `Een nieuwe ban via LiteBans, in jouw naam (${ME.user}).`
        : `LiteBans vervangt de huidige ban door een nieuwe met deze lengte, vanaf nu, in jouw naam (${ME.user}).`,
      ok: again ? "Opnieuw bannen" : "Bantijd opslaan", initial: ban.duration || "30d" });
    if (duration) run("ban-length", { duration }, `Nieuwe bantijd (${lengthLabel(duration)}) verstuurd`);
  };
  const unban = async () => {
    if (!(await confirmDialog({ title: `${x.player} unbannen?`, text: `De ban wordt opgeheven via LiteBans, in jouw naam (${ME.user}). De case blijft als cheat gemarkeerd.`, ok: "Unban", kind: "good" }))) return;
    run("unban", {}, "Unban verstuurd");
  };
  if (ban.state === "unbanned") return [btn("Opnieuw bannen…", { kind: "ghost small", onclick: () => length(true) })];
  return [btn("Bantijd wijzigen…", { kind: "ghost small", disabled: busy, onclick: () => length(false) }),
    btn("Unban", { kind: "good small", disabled: busy, onclick: unban })];
}

// ---------------------------------------------------------------- staff notes
function notesPanel(kind, target, title = "Notities") {
  const list = h("ul", { class: "rows notes" });
  const text = h("textarea", { rows: "2", maxlength: "2000", placeholder: kind === "case" ? "Wat zag je in de replay?" : "Iets dat andere staff moet weten over deze speler", "aria-label": "Nieuwe notitie" });
  const form = h("form", { class: "note-form", onsubmit: async (e) => {
    e.preventDefault();
    if (!text.value.trim()) return;
    try { await post("/api/notes", { kind, target, text: text.value }); text.value = ""; load(); } catch (x) { toast(x.message, true); }
  } }, text, h("button", { class: "btn primary", type: "submit" }, "Notitie bewaren"));
  text.addEventListener("keydown", (e) => { if (e.key === "Enter" && (e.ctrlKey || e.metaKey)) form.requestSubmit(); });
  const count = h("small", {});
  async function load() {
    const d = await get("/api/notes", { kind, target });
    count.textContent = d.notes.length ? String(d.notes.length) : "";
    list.replaceChildren(...(d.notes.length ? d.notes.map((n) => h("li", {}, h("div", { class: "row note" },
      avatar(n.user), h("div", { class: "grow wrap" }, h("div", {}, h("b", {}, n.user), h("span", { class: "faint" }, ` · ${when(n.t)}`)), h("p", {}, n.text)),
      (n.user.toLowerCase() === ME.user.toLowerCase() || can("admin")) ? btn("Wissen", { kind: "ghost small", onclick: async () => {
        if (!(await confirmDialog({ title: "Notitie wissen?", text: n.text.slice(0, 140), ok: "Wissen", kind: "danger" }))) return;
        try { await post(`/api/notes/${n.id}/delete`); load(); } catch (x) { toast(x.message, true); }
      } }) : null)))
      : [h("li", {}, h("p", { class: "muted" }, "Nog geen notities."))]));
  }
  load();
  return h("section", { class: "panel" }, h("h2", {}, title, count), list, can("staff") ? form : null);
}

// ---------------------------------------------------------------- flags
function flagRows(flags, { player = true } = {}) {
  if (!flags.length) return empty("Geen flags", "Niets gevonden met deze filters.");
  const body = h("tbody");
  for (const f of flags) {
    const sit = (Array.isArray(f.situation) ? f.situation : String(f.situation || "").split(",")).filter((s) => s && s !== "none");
    const row = h("tr", { class: "click", tabindex: "0", "aria-expanded": "false" },
      h("td", { class: "nowrap" }, whenSec(f.t)),
      player ? h("td", {}, h("a", { href: `/players/${f.uuid}`, onclick: (e) => e.stopPropagation() }, f.player)) : null,
      h("td", {}, checkTag(f.check, f.category)),
      h("td", { class: "nowrap" }, f.vl ?? "–", f.max_vl ? h("span", { class: "faint" }, `/${f.max_vl}`) : null),
      h("td", { class: "hide-s" }, sit.length ? h("div", { class: "chips" }, sit.slice(0, 3).map((s) => h("span", { class: "chip" }, s))) : h("span", { class: "faint" }, "–")),
      h("td", { class: "info hide-s", title: f.info || "" }, f.info || ""));
    const toggle = () => {
      const open = row.classList.toggle("open");
      row.setAttribute("aria-expanded", String(open));
      if (open) row.after(flagDetail(f, player ? 6 : 5));
      else if (row.nextSibling && row.nextSibling.classList.contains("detail-row")) row.nextSibling.remove();
    };
    row.addEventListener("click", toggle);
    row.addEventListener("keydown", (e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); toggle(); } });
    body.append(row);
  }
  return h("div", { class: "table-wrap" }, h("table", {},
    h("thead", {}, h("tr", {}, h("th", {}, "Tijd"), player ? h("th", {}, "Speler") : null, h("th", {}, "Check"), h("th", {}, "VL"),
      h("th", { class: "hide-s" }, "Situatie"), h("th", { class: "hide-s" }, "Info"))), body));
}

function flagDetail(f, cols) {
  const kv = (k, v) => (v === undefined || v === null || v === "" ? null : h("div", {}, h("span", {}, k), h("b", {}, String(v))));
  const sit = Array.isArray(f.situation) ? f.situation.join(", ") : f.situation;
  return h("tr", { class: "detail-row" }, h("td", { colspan: String(cols) }, h("div", { class: "kv" },
    h("div", { class: "full" }, h("span", {}, "Vulcan"), h("b", {}, f.info || "–")),
    kv("Snelheid", f.speed !== undefined ? `${fixed(f.speed, 3)} b/t` : null), kv("Toegestaan", f.max_speed !== undefined ? `${fixed(f.max_speed, 3)} b/t` : null),
    kv("ΔY", f.dy !== undefined ? fixed(f.dy, 3) : null), kv("Op de grond", f.ground === undefined ? null : f.ground ? "ja" : "nee"),
    kv("Ping", f.ping !== undefined ? `${f.ping} ms` : null), kv("Transactie-ping", f.tping !== undefined ? `${f.tping} ms` : null),
    kv("TPS", f.tps !== undefined ? fixed(f.tps, 1) : null), kv("Reach", f.reach !== undefined ? fixed(f.reach, 2) : null),
    kv("CPS", f.cps !== undefined ? fixed(f.cps, 1) : null), kv("Hoofdsnap", f.yaw_snap !== undefined ? `${fixed(f.yaw_snap, 0)}°` : null),
    kv("Client", f.brand ? `${f.brand}${f.protocol ? ` (protocol ${f.protocol})` : ""}` : null), kv("Gamemode", f.gamemode),
    kv("Situatie", sit || null), kv("Positie", f.x !== undefined ? `${f.world || ""} ${Math.round(f.x)} ${Math.round(f.y)} ${Math.round(f.z)}` : null),
    f.experimental ? kv("Check", "experimenteel") : null, kv("Server", f.server))));
}

async function flagsPage() {
  const params = new URLSearchParams(location.search);
  const facets = await get("/api/facets");
  let liveBtn, liveTimer = null;
  const state = Object.fromEntries(["player", "check", "category", "situation", "since", "until"].map((k) => [k, params.get(k) || ""]));
  const sel = (name, label, options) => h("label", {}, label, h("select", { name, onchange: (e) => update(name, e.target.value) },
    h("option", { value: "" }, "alle"), options.map(([v, l]) => h("option", { value: v, selected: v === state[name] }, l))));
  const playerInput = h("input", { name: "player", value: state.player, placeholder: "naam", autocapitalize: "none", spellcheck: "false", "aria-label": "Speler" });
  playerInput.addEventListener("change", () => update("player", playerInput.value.trim()));
  const range = h("label", {}, "Periode", h("select", { onchange: (e) => {
    const v = e.target.value;
    state.until = "";
    state.since = v ? String(Date.now() - Number(v) * 3600000) : "";
    apply();
  } }, [["", "altijd"], ["1", "laatste uur"], ["24", "24 uur"], ["168", "7 dagen"], ["720", "30 dagen"]].map(([v, l]) => h("option", { value: v }, l))));
  const filters = h("form", { class: "filters", onsubmit: (e) => { e.preventDefault(); update("player", playerInput.value.trim()); } },
    h("label", {}, "Speler", playerInput),
    sel("check", "Check", facets.checks.map((c) => [c.name, `${c.name} (${num(c.count)})`])),
    sel("category", "Categorie", facets.categories.map((c) => [c.name, `${c.name || "?"} (${num(c.count)})`])),
    sel("situation", "Situatie", facets.situations.map((s) => [s.name, `${s.name} (${num(s.count)})`])),
    range,
    state.since && state.until ? h("span", { class: "chip" }, `${when(Number(state.since))} – ${clock(Number(state.until))}`) : null,
    Object.values(state).some(Boolean) ? btn("Wissen", { kind: "ghost", onclick: () => go("/flags", true) }) : null,
    h("span", { class: "spacer" }),
    liveBtn = btn("Live", { kind: "ghost", title: "Nieuwe flags vanzelf bovenaan tonen", onclick: () => toggleLive() }),
    h("a", { class: "btn ghost", href: "/api/flags.csv?" + new URLSearchParams(Object.entries(state).filter(([, v]) => v)), download: "" }, "CSV"));
  function update(k, v) { state[k] = v; apply(); }
  function apply() {
    const q = new URLSearchParams(Object.entries(state).filter(([, v]) => v));
    go("/flags" + (q.toString() ? "?" + q : ""), true);
  }
  const panel = h("section", { class: "panel flush" });
  const pager = h("div", { class: "pager" });
  page("Flags", "Elke Vulcan-flag op survival, met wat er rond de speler gebeurde. Tik een rij voor alle details.", filters, panel, pager);
  let next = null;
  let all = [];
  function draw() {
    panel.replaceChildren(h("h2", {}, "Resultaten", h("small", {}, `${num(all.length)}${next ? "+" : ""}`)), flagRows(all));
  }
  async function load(before) {
    const d = await get("/api/flags", { ...state, before, limit: 100 });
    all = all.concat(d.flags);
    next = d.next;
    draw();
    pager.replaceChildren(next ? btn("Meer laden", { onclick: () => load(next) }) : h("span", { class: "faint" }, all.length ? "Einde van de lijst" : ""));
  }
  async function poll() {
    if (document.visibilityState === "visible") {
      try {
        const d = await get("/api/flags", { ...state, after: all.length ? all[0].id : 0, limit: 200 });
        if (d.flags.length) {
          all = d.flags.concat(all);
          draw();
          panel.querySelectorAll("tbody tr").forEach((tr, i) => { if (i < d.flags.length) tr.classList.add("new"); });
        }
      } catch { /* next round */ }
    }
    liveTimer = setTimeout(poll, 4000);
  }
  function toggleLive() {
    const on = liveTimer === null;
    if (on) poll(); else { clearTimeout(liveTimer); liveTimer = null; }
    liveBtn.setAttribute("aria-pressed", String(on));
    liveBtn.classList.toggle("on", on);
  }
  cleanup.push(() => { clearTimeout(liveTimer); liveTimer = null; });
  await load();
}

// ---------------------------------------------------------------- players
async function players() {
  const params = new URLSearchParams(location.search);
  const q = params.get("q") || "", sort = params.get("sort") || "recent";
  const input = h("input", { type: "search", value: q, placeholder: "Zoek een speler", autocapitalize: "none", spellcheck: "false", "aria-label": "Zoek een speler" });
  let t;
  input.addEventListener("input", () => { clearTimeout(t); t = setTimeout(() => go(`/players?q=${encodeURIComponent(input.value.trim())}&sort=${sort}`, true), 300); });
  const seg = h("div", { class: "segmented", role: "group", "aria-label": "Sorteren" },
    ...[["recent", "Recent"], ["week", "Deze week"], ["flags", "Meeste flags"], ["name", "Naam"]].map(([k, l]) =>
      h("button", { type: "button", "aria-pressed": String(k === sort), onclick: () => go(`/players?q=${encodeURIComponent(q)}&sort=${k}`, true) }, l)));
  const d = await get("/api/players", { q, sort, limit: 100 });
  const list = d.players.length ? h("div", { class: "table-wrap" }, h("table", {},
    h("thead", {}, h("tr", {}, h("th", {}, "Speler"), h("th", {}, "Deze week"), h("th", {}, "Totaal"), h("th", { class: "hide-s" }, "Laatst geflagd"), h("th", { class: "hide-s" }, "Eerst gezien"))),
    h("tbody", {}, d.players.map((p) => h("tr", { class: "click", onclick: () => go(`/players/${p.uuid}`) },
      h("td", {}, h("a", { href: `/players/${p.uuid}` }, h("b", {}, p.name))), h("td", {}, num(p.week)), h("td", {}, num(p.flags)),
      h("td", { class: "hide-s" }, ago(p.last_seen)), h("td", { class: "hide-s" }, when(p.first_seen)))))))
    : empty(q ? "Niemand gevonden" : "Nog geen spelers", q ? `Geen geflagde speler met "${q}" in de naam.` : "Spelers verschijnen hier na hun eerste flag.");
  page("Spelers", `${num(d.total)} spelers met minstens één flag.`, h("div", { class: "filters" }, input, seg), h("section", { class: "panel flush" }, list));
  if (q) { input.focus(); input.setSelectionRange(q.length, q.length); }
}

async function playerPage(uuid) {
  const d = await get(`/api/players/${uuid}`);
  const p = d.player;
  const maxC = Math.max(1, ...d.checks.map((c) => c.count));
  const checks = h("ul", { class: "rows" }, d.checks.map((c) => h("li", {},
    h("a", { href: `/flags?player=${encodeURIComponent(p.name)}&check=${encodeURIComponent(c.name)}` },
      h("span", { class: "grow" }, checkTag(c.name, c.category), h("span", { class: "faint" }, ` · max VL ${c.max_vl ?? "–"} · ${ago(c.last)}`)),
      meterBar(c.count / maxC, categoryOf(c.name, c.category)), h("span", { class: "num" }, num(c.count))))));
  const caseRow = (c) => {
    const li = h("li");
    const draw = (x) => li.replaceChildren(
      h("a", { href: `/cases/${x.id}` }, h("span", { class: "grow" }, when(x.time)), verdict(x.real_cheat, x.false_alarm), statusTag(x.status_group, x.status)),
      x.status_group === "approved" ? h("div", { class: "ban-row" }, banLine(x.ban), h("span", { class: "decision-actions" },
        banButtons(x.id, x, (y) => draw(Object.assign(x, { ban: y.ban, status: y.status, status_group: y.status_group }))))) : null);
    draw(c);
    return li;
  };
  const caseRows = d.cases.length ? h("ul", { class: "rows" }, d.cases.map(caseRow)) : h("p", { class: "muted" }, "Geen cases.");
  const c = d.client || {};
  const client = [c.brand ? `${c.brand}${c.protocol ? ` (protocol ${c.protocol})` : ""}` : null, c.ping !== null && c.ping !== undefined ? `ping ±${c.ping} ms` : null].filter(Boolean).join(", ");
  const pg = page(p.name, [`${num(p.flags)} flags`, `eerst ${when(p.first_seen)}`, `laatst ${ago(p.last_seen)}`, client].filter(Boolean).join(" · "),
    h("section", { class: "panel" }, h("h2", {}, "Flags per dag", h("small", {}, "30 dagen")),
      bars(d.days, { label: (t) => new Date(t).toLocaleDateString("nl-BE", { day: "numeric", month: "short" }) })),
    h("div", { class: "grid-2" },
      h("section", { class: "panel" }, h("h2", {}, "Checks"), checks),
      h("div", { class: "stack" },
        h("section", { class: "panel" }, h("h2", {}, "Cases"), caseRows),
        h("section", { class: "panel" }, h("h2", {}, "Situaties"), d.situations.length
          ? h("div", { class: "chips" }, d.situations.map(([s, n]) => h("a", { class: "chip", href: `/flags?player=${encodeURIComponent(p.name)}&situation=${encodeURIComponent(s)}` }, `${s} ×${num(n)}`)))
          : h("p", { class: "muted" }, "Geen bijzondere situaties.")))),
    can("staff") ? levelPanel(p) : null,
    notesPanel("player", p.uuid, "Notities over deze speler"),
    h("section", { class: "panel flush" }, h("h2", {}, "Laatste flags", h("small", {}, h("a", { href: `/flags?player=${encodeURIComponent(p.name)}` }, "alle flags"),
      " · ", h("a", { href: `/api/flags.csv?uuid=${p.uuid}`, download: "" }, "CSV"))), flagRows(d.recent, { player: false })));
  pg.querySelector(".page-head").prepend(avatar(p.name, p.uuid, true));
  pg.querySelector(".page-head").classList.add("with-avatar");
}

function levelPanel(p) {
  const levels = [["rest", "Rust", "pas na 10 flags of 15 min"], ["normal", "Normaal", "8 flags of 10 min"],
    ["alert", "Alert", "4 flags of 2 min, met opname"], ["close", "Close", "elke minuut, opname bewaard"]];
  const seg = h("div", { class: "segmented", role: "group", "aria-label": "Volgniveau" }, levels.map(([k, l, hint]) =>
    h("button", { type: "button", title: hint, onclick: async () => {
      if (!(await confirmDialog({ title: `${p.name} op ${l.toLowerCase()} zetten?`, text: `DbsdwWatch kijkt dan ${hint}. Het model kan dit later zelf weer aanpassen.`, ok: `Zet op ${l.toLowerCase()}` }))) return;
      try { const r = await post(`/api/players/${p.uuid}/level`, { level: k }); toast(r.message); } catch (x) { toast(x.message, true); }
    } }, l)));
  return h("section", { class: "panel" }, h("h2", {}, "Volgen", h("small", {}, "hoe vaak het model naar deze speler kijkt")), seg,
    h("p", { class: "faint small" }, "Alert en close nemen de bewegingen op; een case krijgt dan een 3D-replay."));
}

// ---------------------------------------------------------------- accounts
async function users() {
  if (!can("admin")) return page("Accounts", null, empty("Alleen voor admins", "Vraag een admin als je iets aan accounts wil veranderen."));
  const d = await get("/api/users");
  const name = h("input", { placeholder: "Minecraft-naam", autocapitalize: "none", spellcheck: "false", required: true, pattern: "[A-Za-z0-9_]{3,16}", "aria-label": "Minecraft-naam" });
  const role = h("select", { "aria-label": "Rol" }, h("option", { value: "viewer" }, "viewer (alleen kijken)"), h("option", { value: "staff", selected: true }, "staff (mag beslissen)"), h("option", { value: "admin" }, "admin (ook accounts)"));
  const add = h("form", { class: "filters", onsubmit: async (e) => {
    e.preventDefault();
    try {
      const r = await post("/api/users", { action: "add", user: name.value.trim(), role: role.value });
      linkDialog(`Account ${r.user} gemaakt`, "Stuur deze link naar de persoon. Ze werkt één keer en 24 uur; daar kiest die een wachtwoord.", r.link);
      users();
    } catch (err) { toast(err.message, true); }
  } }, h("label", {}, "Nieuw account", name), h("label", {}, "Rol", role), h("button", { class: "btn primary", type: "submit" }, "Account maken"));
  const rows = d.users.map((u) => h("tr", {},
    h("td", {}, h("b", {}, u.name), u.name.toLowerCase() === ME.user.toLowerCase() ? h("span", { class: "faint" }, " (jij)") : null),
    h("td", {}, h("select", { "aria-label": `Rol van ${u.name}`, onchange: async (e) => {
      try { const r = await post("/api/users", { action: "role", user: u.name, role: e.target.value }); toast(r.message); } catch (err) { toast(err.message, true); users(); }
    } }, ["viewer", "staff", "admin"].map((r) => h("option", { value: r, selected: r === u.role }, r)))),
    h("td", {}, u.active ? h("span", { class: "status denied" }, "actief") : h("span", { class: "status open" }, "setup open")),
    h("td", { class: "hide-s" }, u.last_login ? ago(u.last_login) : "nooit"),
    h("td", { class: "hide-s faint" }, `${when(u.created)} door ${u.created_by}`),
    h("td", { class: "nowrap" },
      btn("Nieuwe link", { kind: "ghost", onclick: async () => {
        if (!(await confirmDialog({ title: `Nieuwe setup-link voor ${u.name}?`, text: "Het oude wachtwoord blijft werken tot de link gebruikt wordt; alle sessies worden nu uitgelogd.", ok: "Link maken" }))) return;
        try { const r = await post("/api/users", { action: "reset", user: u.name }); linkDialog(`Setup-link voor ${u.name}`, "Werkt één keer, 24 uur.", r.link); } catch (err) { toast(err.message, true); }
      } }),
      u.name.toLowerCase() === ME.user.toLowerCase() ? null : btn("Verwijderen", { kind: "ghost", onclick: async () => {
        if (!(await confirmDialog({ title: `${u.name} verwijderen?`, text: "Het account en alle sessies verdwijnen meteen.", ok: "Verwijderen", kind: "danger" }))) return;
        try { const r = await post("/api/users", { action: "remove", user: u.name }); toast(r.message); users(); } catch (err) { toast(err.message, true); }
      } }))));
  page("Accounts", "Wie op deze site mag. In game kan het ook: /watch site add <naam> [viewer|staff|admin].",
    h("section", { class: "panel" }, add),
    h("section", { class: "panel flush" }, h("div", { class: "table-wrap" }, h("table", {},
      h("thead", {}, h("tr", {}, h("th", {}, "Naam"), h("th", {}, "Rol"), h("th", {}, "Status"), h("th", { class: "hide-s" }, "Laatst ingelogd"), h("th", { class: "hide-s" }, "Gemaakt"), h("th", {}, ""))),
      h("tbody", {}, rows)))),
    h("p", {}, h("a", { href: "/audit" }, "Logboek bekijken")));
}

async function audit() {
  if (!can("admin")) return page("Logboek", null, empty("Alleen voor admins", ""));
  const d = await get("/api/audit", { limit: 300 });
  const label = { login: "ingelogd", logout: "uitgelogd", login_failed: "inloggen mislukt", login_blocked: "inloggen geblokkeerd", setup_done: "wachtwoord ingesteld",
    password_change: "wachtwoord gewijzigd", user_add: "account gemaakt", user_reset: "setup-link gemaakt", user_role: "rol gewijzigd", user_remove: "account verwijderd",
    case_approve: "ban goedgekeurd", case_deny: "vals alarm", case_more: "meer info gevraagd", case_unban: "unban", case_release: "beperkingen opgeheven",
    case_ban_length: "bantijd gewijzigd", note_add: "notitie geschreven",
    note_delete: "notitie gewist", player_level: "volgniveau gezet", flags_export: "flags geëxporteerd" };
  page("Logboek", "Logins, accountwijzigingen en beslissingen op de site.",
    h("section", { class: "panel flush" }, h("div", { class: "table-wrap" }, h("table", {},
      h("thead", {}, h("tr", {}, h("th", {}, "Tijd"), h("th", {}, "Wie"), h("th", {}, "Wat"), h("th", {}, "Waarop"), h("th", { class: "hide-s" }, "IP"))),
      h("tbody", {}, d.audit.map((a) => h("tr", {}, h("td", { class: "nowrap" }, whenSec(a.t)), h("td", {}, a.user || "–"),
        h("td", { class: a.action.includes("fail") || a.action.includes("block") ? "verdict cheat" : "" }, label[a.action] || a.action),
        h("td", {}, a.target && /^survival-/.test(a.target) ? h("a", { href: `/cases/${a.target}` }, a.target) : (a.target || ""), a.detail ? h("span", { class: "faint" }, ` ${a.detail}`) : null),
        h("td", { class: "hide-s faint" }, a.ip || ""))))))));
}

async function account() {
  const old = h("input", { type: "password", autocomplete: "current-password", required: true });
  const nw = h("input", { type: "password", autocomplete: "new-password", minlength: "10", required: true });
  const again = h("input", { type: "password", autocomplete: "new-password", minlength: "10", required: true });
  const err = h("p", { class: "form-error", role: "alert" });
  const form = h("form", { class: "stack", onsubmit: async (e) => {
    e.preventDefault();
    err.textContent = "";
    if (nw.value !== again.value) { err.textContent = "De twee nieuwe wachtwoorden zijn niet gelijk."; return; }
    try { const r = await post("/api/account/password", { old: old.value, new: nw.value }); toast(r.message); form.reset(); } catch (x) { err.textContent = x.message; }
  } }, h("label", {}, "Huidig wachtwoord", old), h("label", {}, "Nieuw wachtwoord (min. 10 tekens)", nw), h("label", {}, "Nog eens", again), err,
  h("button", { class: "btn primary", type: "submit" }, "Wachtwoord wijzigen"));
  const logout = h("form", { method: "post", action: "/logout" }, h("input", { type: "hidden", name: "csrf", value: document.body.dataset.csrf }),
    h("button", { class: "btn", type: "submit" }, "Uitloggen"));
  page(ME.user, `Ingelogd als ${ME.role}.`,
    h("div", { class: "grid-2" }, h("section", { class: "panel" }, h("h2", {}, "Wachtwoord"), form),
      h("section", { class: "panel" }, h("h2", {}, "Sessie"), h("p", { class: "muted" }, "Je blijft 14 dagen ingelogd op dit toestel zolang je de site gebruikt."), logout,
        can("admin") ? h("p", {}, h("a", { href: "/users" }, "Accounts beheren"), " · ", h("a", { href: "/audit" }, "Logboek")) : null)));
}

// ---------------------------------------------------------------- start
document.getElementById("me-avatar").textContent = (ME.user || "?").slice(0, 1).toUpperCase();
if (can("staff")) document.querySelectorAll("[data-staff]").forEach((e) => { e.hidden = false; });
if (can("admin")) document.querySelectorAll("[data-admin]").forEach((e) => { e.hidden = false; });
render();
get("/api/cases", { status: "open" }).then((d) => setBadge(d.cases.length)).catch(() => {});
