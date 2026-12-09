"""DbsdwPulse data for the Plan plugin's web panel (plan.dbsdw.com).

The DbsdwPulse plugin registers a Plan DataExtension named "Pulse". When Plan asks it for a player's or the server's
values, the plugin fetches them here and hands them to Plan, which shows them on its own player and server pages
(a "Pulse" plugin tab). Everything is plain values and short labels: Plan cuts table cells and strings at 50
characters, so the model's long findings stay on staff.dbsdw.com.

    GET /pulse/plan/player?uuid=   one player's values, or {"found": false} (unknown or opted out)
    GET /pulse/plan/server         the server tab's values
    GET /pulse/plan/changed?since= players whose Plan values changed without them joining (a new model verdict,
                                   or the rule status moved on, e.g. to "Gestopt"), so the plugin can refresh them
"""
from __future__ import annotations

from collections import Counter

import pulse_stats as ps
from pulse_store import DAY_MS, STAY_REASONS, STOP_REASONS, PulseStore, day_of

# Labels for the model's choices; the same words as the site (site/static/js/pulse.js).
PLAYER_TYPES = {"builder": "Bouwer", "explorer": "Verkenner", "fighter": "Vechter", "socialiser": "Sociaal",
                "collector": "Verzamelaar", "competitor": "Competitief", "trader": "Handelaar"}
SUGGESTIONS = {"nothing": "Niets doen", "tip": "Tip geven", "quest_nudge": "Quest aanraden",
               "event_invite": "Uitnodigen voor event", "staff_talk": "Even praten",
               "fix_technical": "Technisch probleem oplossen",
               "reset_password": "Wachtwoord resetten"}
# Plan's limit for strings and table cells.
CELL = 50


def clip(s: str | None) -> str | None:
    if s is None:
        return None
    return s if len(s) <= CELL else s[:CELL - 1] + "…"


def _choice(verdict: dict | None, q: str, names: dict) -> str | None:
    t = verdict["top"].get(q) if verdict else None
    if not t or not t.get("confident") or t.get("choice") is None:
        return None
    return clip(names.get(t["choice"], t["choice"]))


def player(store: PulseStore, now: int, uuid: str) -> dict:
    p = store.db.one("SELECT * FROM players WHERE uuid = ?", (uuid,))
    if p is None or p["optout"]:
        return {"found": False}
    db = store.db
    since30 = now - 30 * DAY_MS
    sessions = db.query("""SELECT start, last, day, active_s, afk_s, alone_s, ping_avg, tps_min, brand, quit
                           FROM sessions WHERE uuid = ? ORDER BY start""", (uuid,))
    days = set()
    for s in sessions:
        days.add(s["day"])
        if s["last"] and day_of(s["last"]) != s["day"]:
            days.add(day_of(s["last"]))
    status, why = ps.status_of(p["first_seen"], days, p["last_seen"], now)
    recent = [s for s in sessions if (s["last"] or s["start"]) >= since30]
    total_s = sum((s["active_s"] or 0) + (s["afk_s"] or 0) for s in recent)
    pings = [s["ping_avg"] for s in recent if s["ping_avg"] is not None]
    tps = [s["tps_min"] for s in recent if s["tps_min"] is not None]
    brand = next((s["brand"] for s in reversed(sessions) if s["brand"]), None)
    today = day_of(now)

    row = db.one("SELECT * FROM verdicts WHERE uuid = ? AND t >= ? ORDER BY t DESC LIMIT 1", (uuid, since30))
    verdict = ps.verdict_row(row) if row else None

    counters = Counter()
    for r in db.query("""SELECT c.key, SUM(c.value) AS v FROM counters c JOIN sessions s ON s.id = c.session
                         WHERE s.uuid = ? AND s.last >= ? GROUP BY c.key""", (uuid, since30)):
        counters[r["key"]] = r["v"] or 0
    commands = sorted(((k[4:], v) for k, v in counters.items() if k.startswith("cmd:")), key=lambda x: (-x[1], x[0]))
    failed = sorted(((k[8:], v) for k, v in counters.items() if k.startswith("cmdfail:")), key=lambda x: (-x[1], x[0]))

    moments = Counter()
    for r in db.query("SELECT kind, COUNT(*) AS n FROM moments WHERE uuid = ? AND t >= ? GROUP BY kind", (uuid, since30)):
        moments[r["kind"]] = r["n"]
    frustration = [(ps.FRUSTRATION[k], n) for k, n in moments.most_common() if k in ps.FRUSTRATION]

    friends = db.query("""SELECT so.partner AS uuid, COALESCE(pp.name, MAX(so.partner_name)) AS name,
                          SUM(so.near_s) AS near_s, SUM(so.msgs) AS msgs
                          FROM social so JOIN sessions s ON s.id = so.session
                          LEFT JOIN players pp ON pp.uuid = so.partner AND pp.optout = 0
                          WHERE s.uuid = ? AND s.last >= ? GROUP BY so.partner
                          ORDER BY SUM(so.near_s) + 60 * SUM(so.msgs) DESC LIMIT 8""", (uuid, since30))

    return {
        "found": True, "uuid": uuid, "name": p["name"],
        "status": ps.STATUSES[status], "why": clip(why),
        "first_seen": p["first_seen"], "last_seen": p["last_seen"],
        "days_14": sum(1 for x in days if ps.gap(x, today) < 14),
        "sessions_30": len(recent),
        "active_ms_30": sum(s["active_s"] or 0 for s in recent) * 1000,
        "afk_share": round(sum(s["afk_s"] or 0 for s in recent) / total_s, 3) if total_s else None,
        "alone_share": round(sum(s["alone_s"] or 0 for s in recent) / total_s, 3) if total_s else None,
        "ping_avg": round(sum(pings) / len(pings)) if pings else None,
        "tps_min": round(min(tps), 1) if tps else None,
        "kicks_30": sum(1 for s in recent if s["quit"] == "kick"),
        "brand": clip(brand),
        "risk": ps.risk_of(verdict),
        "stop_reason": _choice(verdict, "stop_reason", STOP_REASONS),
        "stay_reason": _choice(verdict, "stay_reason", STAY_REASONS),
        "player_type": _choice(verdict, "player_type", PLAYER_TYPES),
        "suggestion": _choice(verdict, "suggestion", SUGGESTIONS),
        "checked": verdict["t"] if verdict else None,
        "frustration_30": sum(n for _, n in frustration),
        "frustration": [[clip(label), n] for label, n in frustration],
        "commands": [[clip("/" + c), n] for c, n in commands[:10]],
        "failed": [[clip("/" + c), n] for c, n in failed[:6]],
        "friends": [{"uuid": r["uuid"], "name": clip(r["name"]), "near_min": round((r["near_s"] or 0) / 60),
                     "msgs": r["msgs"] or 0} for r in friends if r["name"]],
    }


def server(store: PulseStore, now: int) -> dict:
    o = ps.overview(store, now)
    f = ps.funnel(store, now)
    fr = ps.frustration(store, now)
    churn = ps.churn(store, now, 10)
    risk = ps.at_risk(store, now, 10)
    report = store.db.one("SELECT week, t FROM reports ORDER BY week DESC LIMIT 1")
    return {
        "today": o["today"], "week": o["week"], "month": o["month"],
        "new_week": o["new_week"], "new_month": o["new_month"],
        "stickiness": o["stickiness"], "hours_month": o["hours_month"],
        "session_median_min": o["session_median_min"], "sessions_month": o["sessions_month"],
        "statuses": [[ps.STATUSES[k], o["statuses"].get(k, 0)] for k in ps.STATUSES],
        "at_risk": [{"uuid": r["uuid"], "name": clip(r["name"]), "risk": r["risk"],
                     "status": ps.STATUSES.get(r["status"], r["status"]),
                     "reason": _top_label(r["stop_reason"], STOP_REASONS)} for r in risk],
        "churn": [{"uuid": r["uuid"], "name": clip(r["name"]), "away_days": r["away_days"],
                   "days_before": r["days_before"], "reason": _top_label(r["reason"], STOP_REASONS)} for r in churn],
        "frustration": [[clip(k["label"]), k["count"], k["previous"]] for k in fr["kinds"]],
        "funnel": [[clip(s["label"]), s["passed"], s["pool"]] for s in f["steps"]],
        "biggest_drop": clip(f["biggest_drop"]),
        "report_week": report["week"] if report else None,
    }


def _top_label(top: dict | None, names: dict) -> str | None:
    if not top or not top.get("confident") or top.get("choice") is None:
        return None
    return clip(names.get(top["choice"], top["choice"]))


def changed(store: PulseStore, now: int, since: int) -> dict:
    """Players to refresh in Plan: a verdict newer than `since`, or a rule status that moved on since then
    without the player joining (joins refresh Plan by themselves). Opted-out players are left out: the plugin
    refreshes them itself when they opt out."""
    since = max(since, now - 7 * DAY_MS)
    out = {}
    for r in store.db.query("""SELECT DISTINCT v.uuid, p.name FROM verdicts v JOIN players p ON p.uuid = v.uuid
                               WHERE v.t > ? AND p.optout = 0""", (since,)):
        out[r["uuid"]] = r["name"]
    d = ps.Data(store, now, 60)
    for u, p in d.players.items():
        if u in out or p["last_seen"] > since:
            continue
        days = d.days.get(u, set())
        if ps.status_of(p["first_seen"], days, p["last_seen"], since)[0] != \
                ps.status_of(p["first_seen"], days, p["last_seen"], now)[0]:
            out[u] = p["name"]
    return {"now": now, "players": [{"uuid": u, "name": n} for u, n in sorted(out.items(), key=lambda x: x[1].lower())]}
