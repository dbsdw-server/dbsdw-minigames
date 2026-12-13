"""DbsdwPulse numbers: everything here is plain counting over pulse.db, no model.

Decision models are weak at sums, ratios and dates, so this module does all of that; pulse_model.py only turns
the results into short sentences for the model, and the site and the weekly report show the numbers themselves.
All days are local calendar days (Europe/Brussels), written as yyyymmdd integers.
"""
from __future__ import annotations

import json
from collections import Counter, defaultdict
from datetime import date, datetime, timedelta

from pulse_store import AUTH_FAILS, AUTH_KINDS, DAY_MS, LOCAL, STAY_REASONS, STOP_REASONS, PulseStore, day_of

STATUSES = {
    "new": "Nieuw", "active": "Actief", "cooling_off": "Koelt af", "stopped": "Gestopt",
    "back_after_break": "Terug na pauze",
}
# A model answer counts in the totals only when its top option is at least this likely.
CONFIDENT = 0.4

# Moments that explain quits. The plugin writes them; see the Java Frustration class.
FRUSTRATION = {
    "rage_quit": "Rage-quit (weg kort na dood of verlies)",
    "lag_quit": "Weg kort na lag",
    "confused": "Verward (mislukte commands, lege menu's)",
    "stuck": "Lang actief zonder vooruitgang",
    "alone": "Alleen online (10+ min)",
    "death_loss": "Dood met itemverlies",
    "kicked": "Gekickt",
}

# Funnel for new players: (label, test). Tests get (player row, firsts {key: t}, days set, n sessions).
FUNNEL = [
    ("Eerste keer gejoind", lambda p, f, d, n: True),
    ("10 min actief gespeeld", lambda p, f, d, n: "active_10m" in f),
    ("/quests geopend", lambda p, f, d, n: "cmd:quests" in f),
    ("Eerste quest geclaimd", lambda p, f, d, n: "has:quests_claimed" in f),
    ("Collection ontdekt", lambda p, f, d, n: "has:collections_discovered" in f),
    ("Minigame gespeeld", lambda p, f, d, n: "server:minigames" in f),
    ("3e sessie", lambda p, f, d, n: n >= 3),
    ("Week 2 nog actief", lambda p, f, d, n: any(7 <= gap(day_of(p["first_seen"]), x) <= 13 for x in d)),
]
FUNNEL_NEEDS_DAYS = {7: 14}  # step index -> the player must be at least this many days old to count

# Features whose use we follow (commands are recorded under their main name, aliases resolved by the plugin).
FEATURES = [
    ("Quests", ("cmd:quests",)), ("Collections", ("cmd:collections",)), ("Profiel", ("cmd:profile",)),
    ("Tips", ("cmd:tips", "cmd:tutorial")), ("Homes", ("cmd:home", "cmd:sethome", "cmd:homes")),
    ("Teleport naar vrienden", ("cmd:tpa", "cmd:tpaccept", "cmd:tpahere")), ("Bazaar", ("cmd:bazaar", "cmd:bz")),
    ("Shop", ("cmd:shop",)), ("Minigames", ("server:minigames",)), ("Privéberichten", ("cmd:msg", "cmd:r")),
    ("Museum", ("cmd:museum",)), ("Discord koppelen", ("cmd:link",)),
]


KEY_NAMES = {"has:quests_claimed": "Een quest geclaimd", "has:collections_discovered": "Een collection ontdekt",
             "server:minigames": "Minigames gespeeld", "server:survival": "Survival gespeeld", "active_10m": "10 min actief"}


def key_label(key: str) -> str:
    """A readable Dutch name for a firsts key (predictors, report)."""
    if key in KEY_NAMES:
        return KEY_NAMES[key]
    if key.startswith("cmd:"):
        return f"/{key[4:]} gebruikt"
    if key.startswith("has:mg:"):
        return f"{key.split(':')[2].capitalize()} gespeeld"
    if key.startswith("world:"):
        return f"In de {key[6:]} geweest"
    if key.startswith("menu:"):
        return f"Menu {key[5:]} geopend"
    return key


# ---------------------------------------------------------------------- day helpers
def to_date(d: int) -> date:
    return date(d // 10000, d // 100 % 100, d % 100)


def from_date(x: date) -> int:
    return x.year * 10000 + x.month * 100 + x.day


def gap(a: int, b: int) -> int:
    """Days from day a to day b."""
    return (to_date(b) - to_date(a)).days


def add_days(d: int, n: int) -> int:
    return from_date(to_date(d) + timedelta(days=n))


def week_start(d: int) -> int:
    x = to_date(d)
    return from_date(x - timedelta(days=x.weekday()))


def iso_week(d: int) -> str:
    y, w, _ = to_date(d).isocalendar()
    return f"{y}-W{w:02d}"


# ---------------------------------------------------------------------- status by rules
def status_of(first_seen: int, days: set[int], last_ms: int, now: int) -> tuple[str, str]:
    """The player's status from activity alone (no model). Returns (status, a short Dutch reason)."""
    today = day_of(now)
    since_last = (now - last_ms) / DAY_MS
    age = (now - first_seen) / DAY_MS
    if age < 7 and since_last < 5:
        return "new", f"eerste keer {int(age)} d geleden"
    if (age < 7 and since_last >= 5) or (age >= 7 and since_last >= 10):
        return "stopped", f"{int(since_last)} d niet gespeeld"
    ordered = sorted(days)
    if ordered:
        last_day = ordered[-1]
        before = [x for x in ordered if x < last_day]
        if gap(last_day, today) <= 7 and before and gap(before[-1], last_day) >= 14:
            return "back_after_break", f"terug na {gap(before[-1], last_day)} d"
    recent = sum(1 for x in days if gap(x, today) < 14)
    prior = sum(1 for x in days if 14 <= gap(x, today) < 28)
    if prior >= 3 and recent * 2 <= prior and since_last >= 3:
        return "cooling_off", f"{recent} speeldagen in 2 weken, ervoor {prior}"
    return "active", f"{recent} speeldagen in 2 weken"


# ---------------------------------------------------------------------- loading
class Data:
    """Sessions and players of a time window, loaded once per request or job."""

    def __init__(self, store: PulseStore, now: int, days: int = 120):
        self.store, self.now = store, now
        self.since = now - days * DAY_MS
        db = store.db
        self.players = {r["uuid"]: r for r in db.query("SELECT * FROM players WHERE optout = 0")}
        self.sessions = [r for r in db.query(
            "SELECT id, uuid, server, start, end, last, day, final, quit, quit_detail, active_s, afk_s, alone_s, "
            "ping_avg, ping_max, tps_min, brand FROM sessions WHERE last >= ? ORDER BY start", (self.since,))
            if r["uuid"] in self.players]
        self.days: dict[str, set[int]] = defaultdict(set)
        self.by_player: dict[str, list] = defaultdict(list)
        for s in self.sessions:
            self.by_player[s["uuid"]].append(s)
            self.days[s["uuid"]].add(s["day"])
            if s["last"] and day_of(s["last"]) != s["day"]:
                self.days[s["uuid"]].add(day_of(s["last"]))
        self.firsts: dict[str, dict[str, int]] = defaultdict(dict)
        for r in db.query("SELECT uuid, key, t FROM firsts"):
            self.firsts[r["uuid"]][r["key"]] = r["t"]
        # "10 minutes of real play" is a funnel step: derived here from active time per player.
        active_total = Counter()
        for s in self.sessions:
            active_total[s["uuid"]] += s["active_s"]
        for uuid, secs in active_total.items():
            if secs >= 600:
                self.firsts[uuid].setdefault("active_10m", 0)

    def last_ms(self, uuid: str) -> int:
        return self.players[uuid]["last_seen"]

    def status(self, uuid: str) -> tuple[str, str]:
        p = self.players[uuid]
        return status_of(p["first_seen"], self.days.get(uuid, set()), p["last_seen"], self.now)


def latest_verdicts(store: PulseStore, since: int) -> dict[str, dict]:
    out = {}
    for r in store.db.query("""SELECT v.* FROM verdicts v JOIN (SELECT uuid, MAX(t) AS t FROM verdicts WHERE t >= ?
                               GROUP BY uuid) x ON v.uuid = x.uuid AND v.t = x.t""", (since,)):
        out[r["uuid"]] = verdict_row(r)
    return out


def verdict_row(r) -> dict:
    answers = json.loads(r["answers"])
    return {"id": r["id"], "t": r["t"], "status": r["status"], "answers": answers,
            "findings": json.loads(r["findings"]), "model": r["model"], "ms": r["ms"],
            "top": {q: top(a) for q, a in answers.items() if isinstance(a, dict) and a.get("probabilities")}}


def top(answer: dict) -> dict:
    probs = answer.get("probabilities") or {}
    if not probs:
        return {"choice": None, "p": 0.0}
    k = max(probs, key=probs.get)
    return {"choice": k, "p": round(probs[k], 3), "confident": probs[k] >= CONFIDENT}


def risk_of(verdict: dict | None) -> float | None:
    if not verdict:
        return None
    r = verdict["answers"].get("risk_next_week")
    return None if not isinstance(r, dict) or r.get("score") is None else r["score"]


# ---------------------------------------------------------------------- overview
def overview(store: PulseStore, now: int) -> dict:
    d = Data(store, now, 60)
    today = day_of(now)
    series = []
    for i in range(29, -1, -1):
        day = add_days(today, -i)
        players = {u for u, ds in d.days.items() if day in ds}
        new = sum(1 for p in d.players.values() if day_of(p["first_seen"]) == day)
        secs = sum(s["active_s"] for s in d.sessions if s["day"] == day)
        series.append({"day": day, "players": len(players), "new": new, "hours": round(secs / 3600, 1)})

    def unique(days_back: int) -> int:
        return sum(1 for ds in d.days.values() if any(gap(x, today) < days_back for x in ds))

    finished = [s for s in d.sessions if s["final"] and s["start"] >= now - 30 * DAY_MS]
    lengths = sorted(((s["end"] or s["last"]) - s["start"]) / 60000 for s in finished)
    servers = Counter()
    for s in d.sessions:
        if s["start"] >= now - 30 * DAY_MS:
            servers[s["server"]] += 1
    dau = [x["players"] for x in series[-7:]]
    mau = unique(30)
    statuses = Counter(d.status(u)[0] for u in d.players if d.last_ms(u) >= now - 30 * DAY_MS)
    return {
        "now": now, "today": unique(1), "week": unique(7), "month": mau,
        "new_week": sum(1 for p in d.players.values() if p["first_seen"] >= now - 7 * DAY_MS),
        "new_month": sum(1 for p in d.players.values() if p["first_seen"] >= now - 30 * DAY_MS),
        "stickiness": round(sum(dau) / len(dau) / mau, 3) if mau else None,
        "hours_month": round(sum(s["active_s"] for s in d.sessions if s["start"] >= now - 30 * DAY_MS) / 3600, 1),
        "session_median_min": round(lengths[len(lengths) // 2], 1) if lengths else None,
        "session_avg_min": round(sum(lengths) / len(lengths), 1) if lengths else None,
        "sessions_month": len(finished),
        "servers": dict(servers), "series": series, "statuses": dict(statuses), "hours": hour_grid(d, now),
    }


def hour_grid(d: Data, now: int) -> list:
    """Players online per weekday and hour over the last 4 weeks, averaged per week: [[weekday 0=mon, hour, avg]]."""
    seen = defaultdict(set)
    since = now - 28 * DAY_MS
    for s in d.sessions:
        start, end = max(s["start"], since), (s["end"] or s["last"])
        t = start - start % 3_600_000
        while t <= end:
            x = datetime.fromtimestamp(t / 1000, LOCAL)
            seen[(x.weekday(), x.hour, x.date())].add(s["uuid"])
            t += 3_600_000
    total = defaultdict(int)
    for (wd, hr, _), players in seen.items():
        total[(wd, hr)] += len(players)
    return [[wd, hr, round(total[(wd, hr)] / 4, 2)] for wd in range(7) for hr in range(24)]


# ---------------------------------------------------------------------- retention
def cohorts(store: PulseStore, now: int, weeks: int = 8) -> list:
    d = Data(store, now, weeks * 7 + 45)
    today = day_of(now)
    groups = defaultdict(list)
    for u, p in d.players.items():
        if p["first_seen"] >= now - weeks * 7 * DAY_MS:
            groups[week_start(day_of(p["first_seen"]))].append(u)
    windows = [("d1", 1, 1), ("w1", 1, 7), ("w2", 8, 14), ("m1", 28, 35)]
    out = []
    for ws in sorted(groups, reverse=True):
        members = groups[ws]
        row = {"week": iso_week(ws), "start": ws, "n": len(members)}
        for key, lo, hi in windows:
            eligible = [u for u in members if gap(day_of(d.players[u]["first_seen"]), today) > hi]
            back = sum(1 for u in eligible if any(lo <= gap(day_of(d.players[u]["first_seen"]), x) <= hi
                                                  for x in d.days.get(u, ())))
            row[key] = {"eligible": len(eligible), "back": back,
                        "rate": round(back / len(eligible), 3) if eligible else None}
        out.append(row)
    return out


def funnel(store: PulseStore, now: int, days: int = 60) -> dict:
    d = Data(store, now, days + 30)
    newcomers = [u for u, p in d.players.items() if now - days * DAY_MS <= p["first_seen"] <= now - DAY_MS]
    steps = []
    for i, (label, test) in enumerate(FUNNEL):
        need = FUNNEL_NEEDS_DAYS.get(i, 0)
        pool = [u for u in newcomers if (now - d.players[u]["first_seen"]) / DAY_MS >= need]
        passed = [u for u in pool if test(d.players[u], d.firsts.get(u, {}), d.days.get(u, set()),
                                          len(d.by_player.get(u, ())))]
        steps.append({"label": label, "pool": len(pool), "passed": len(passed),
                      "rate": round(len(passed) / len(pool), 3) if pool else None})
    worst, drop = None, 0.0
    for a, b in zip(steps, steps[1:]):
        if a["rate"] and b["rate"] is not None and a["pool"] >= 5:
            loss = a["rate"] - b["rate"]
            if loss > drop:
                worst, drop = b["label"], loss
    return {"days": days, "newcomers": len(newcomers), "steps": steps, "biggest_drop": worst,
            "biggest_drop_pts": round(drop, 3)}


def features(store: PulseStore, now: int, days: int = 14) -> dict:
    since = now - days * DAY_MS
    active = {r["uuid"] for r in store.db.query(
        "SELECT DISTINCT s.uuid FROM sessions s JOIN players p ON p.uuid = s.uuid WHERE s.last >= ? AND p.optout = 0",
        (since,))}
    users = defaultdict(set)
    for r in store.db.query("""SELECT s.uuid, c.key FROM counters c JOIN sessions s ON s.id = c.session
                               WHERE s.last >= ? AND (c.key LIKE 'cmd:%' OR c.key LIKE 'cmdfail:%')""", (since,)):
        users[r["key"]].add(r["uuid"])
    for r in store.db.query("SELECT DISTINCT uuid, 'server:' || server AS key FROM sessions WHERE last >= ?", (since,)):
        users[r["key"]].add(r["uuid"])
    n = len(active)
    feats = []
    for label, keys in FEATURES:
        who = set().union(*(users.get(k, set()) for k in keys)) & active
        feats.append({"label": label, "users": len(who), "share": round(len(who) / n, 3) if n else None})
    commands = sorted(((k[4:], len(v & active)) for k, v in users.items() if k.startswith("cmd:")),
                      key=lambda x: -x[1])[:20]
    failed = sorted(((k[8:], len(v & active)) for k, v in users.items() if k.startswith("cmdfail:")),
                    key=lambda x: -x[1])[:15]
    return {"days": days, "active": n, "features": feats, "commands": commands, "failed": failed}


def predictors(store: PulseStore, now: int) -> dict:
    """What new players did in their first week, against whether they were still playing a month later.
    Correlation, not cause: shown with the counts it rests on."""
    d = Data(store, now, 200)
    pool = [u for u, p in d.players.items() if now - 180 * DAY_MS <= p["first_seen"] <= now - 35 * DAY_MS]
    if len(pool) < 20:
        return {"pool": len(pool), "enough": False, "rows": []}
    retained = {u for u in pool if any(28 <= gap(day_of(d.players[u]["first_seen"]), x) <= 56
                                       for x in d.days.get(u, ()))}
    did = defaultdict(set)
    for u in pool:
        first = d.players[u]["first_seen"]
        for key, t in d.firsts.get(u, {}).items():
            if key.startswith(("cmd:", "has:", "server:", "world:", "menu:")) and t - first <= 7 * DAY_MS:
                did[key].add(u)
    rows = []
    for key, users in did.items():
        n_d, n_n = len(users), len(pool) - len(users)
        if n_d < 5 or n_n < 5:
            continue
        r_d = len(users & retained) / n_d
        r_n = len((set(pool) - users) & retained) / n_n
        rows.append({"key": key, "label": key_label(key), "did": n_d, "did_rate": round(r_d, 3), "not": n_n, "not_rate": round(r_n, 3),
                     "lift": round(r_d / r_n, 2) if r_n else None, "diff": round(r_d - r_n, 3)})
    rows.sort(key=lambda r: -r["diff"])
    return {"pool": len(pool), "retained": len(retained), "enough": True,
            "rate": round(len(retained) / len(pool), 3), "rows": rows[:12], "worst": rows[-5:][::-1] if len(rows) > 12 else []}


# ---------------------------------------------------------------------- frustration and churn
def frustration(store: PulseStore, now: int, days: int = 7) -> dict:
    def window(a: int, b: int) -> Counter:
        c = Counter()
        for r in store.db.query("""SELECT m.kind, COUNT(*) AS n, COUNT(DISTINCT m.uuid) AS u FROM moments m
                                   JOIN players p ON p.uuid = m.uuid WHERE p.optout = 0 AND m.t >= ? AND m.t < ?
                                   GROUP BY m.kind""", (a, b)):
            c[r["kind"]] = r["n"]
        return c
    cur, prev = window(now - days * DAY_MS, now), window(now - 2 * days * DAY_MS, now - days * DAY_MS)
    kinds = [{"kind": k, "label": label, "count": cur.get(k, 0), "previous": prev.get(k, 0)} for k, label in FRUSTRATION.items()]
    kicks = Counter()
    for r in store.db.query("SELECT quit_detail FROM sessions WHERE quit = 'kick' AND start >= ?", (now - days * DAY_MS,)):
        kicks[r["quit_detail"] or "onbekend"] += 1
    lag = store.db.one("""SELECT AVG(ping_avg) AS ping, MIN(tps_min) AS tps,
                          SUM(CASE WHEN ping_max >= 300 THEN 1 ELSE 0 END) AS high_ping, COUNT(*) AS n
                          FROM sessions WHERE start >= ?""", (now - days * DAY_MS,))
    # Kicked and never back: the worst outcome of a kick (e.g. an anticheat false alarm).
    lost = store.db.query("""SELECT s.uuid, p.name, s.quit_detail, s.end FROM sessions s JOIN players p ON p.uuid = s.uuid
                             WHERE s.quit = 'kick' AND s.end >= ? AND s.end < ? AND p.optout = 0
                               AND NOT EXISTS (SELECT 1 FROM sessions s2 WHERE s2.uuid = s.uuid AND s2.start > s.end)""",
                          (now - 30 * DAY_MS, now - 2 * DAY_MS))
    return {"days": days, "kinds": kinds, "kicks": kicks.most_common(10),
            "ping_avg": round(lag["ping"]) if lag and lag["ping"] is not None else None,
            "tps_min": lag["tps"] if lag else None, "high_ping_sessions": lag["high_ping"] if lag else 0,
            "kicked_not_back": [{"uuid": r["uuid"], "name": r["name"], "reason": r["quit_detail"], "t": r["end"]}
                                for r in lost]}


def churn(store: PulseStore, now: int, limit: int = 25) -> list:
    """Regulars (3+ play days in the 4 weeks before) who have now been away for 7+ days."""
    d = Data(store, now, 60)
    today = day_of(now)
    verdicts = latest_verdicts(store, now - 30 * DAY_MS)
    out = []
    for u, p in d.players.items():
        if p["last_seen"] >= now - 7 * DAY_MS:
            continue
        before = [x for x in d.days.get(u, ()) if 7 <= gap(x, today) <= 35]
        if len(before) < 3:
            continue
        v = verdicts.get(u)
        reason = v["top"].get("stop_reason") if v else None
        out.append({"uuid": u, "name": p["name"], "last_seen": p["last_seen"], "days_before": len(before),
                    "away_days": int((now - p["last_seen"]) / DAY_MS), "reason": reason})
    out.sort(key=lambda r: -r["last_seen"])
    return out[:limit]


def at_risk(store: PulseStore, now: int, limit: int = 15) -> list:
    d = Data(store, now, 40)
    verdicts = latest_verdicts(store, now - 8 * DAY_MS)
    out = []
    for u, v in verdicts.items():
        if u not in d.players:
            continue
        r = risk_of(v)
        status = d.status(u)[0]
        if r is None or status == "stopped" or r < 0.55:
            continue
        out.append({"uuid": u, "name": d.players[u]["name"], "risk": r, "status": status,
                    "suggestion": v["top"].get("suggestion"), "stop_reason": v["top"].get("stop_reason")})
    out.sort(key=lambda x: -x["risk"])
    return out[:limit]


def reasons(store: PulseStore, now: int, days: int = 30) -> dict:
    verdicts = latest_verdicts(store, now - days * DAY_MS)
    dist = {q: Counter() for q in ("stop_reason", "stay_reason", "player_type", "suggestion")}
    unsure = Counter()
    for v in verdicts.values():
        for q in dist:
            t = v["top"].get(q)
            if not t or t["choice"] is None:
                continue
            if t["confident"]:
                dist[q][t["choice"]] += 1
            else:
                unsure[q] += 1
    labels = store.db.query("""SELECT l.uuid, l.value, l.t, l.source FROM labels l JOIN players p ON p.uuid = l.uuid
                               WHERE l.field = 'stop_reason' AND l.value != 'skip' AND l.t >= ?""", (now - 90 * DAY_MS,))
    label_counts = Counter(r["value"] for r in labels)
    agree = total = 0
    for r in labels:
        v = store.db.one("""SELECT answers FROM verdicts WHERE uuid = ? AND t <= ? ORDER BY t DESC LIMIT 1""",
                         (r["uuid"], r["t"]))
        if v is None:
            continue
        a = json.loads(v["answers"]).get("stop_reason")
        if not a:
            continue
        total += 1
        agree += 1 if top(a)["choice"] == r["value"] else 0
    checks = store.db.query("SELECT value, COUNT(*) AS n FROM labels WHERE field = 'verdict' AND t >= ? GROUP BY value",
                            (now - 90 * DAY_MS,))
    staff = {r["value"]: r["n"] for r in checks}
    return {"days": days, "players": len(verdicts), "dist": {q: c.most_common() for q, c in dist.items()},
            "unsure": dict(unsure), "labels": label_counts.most_common(), "label_total": len(labels),
            "model_agrees": agree, "model_compared": total, "staff_right": staff.get("right", 0),
            "staff_wrong": staff.get("wrong", 0),
            "names": {"stop_reason": STOP_REASONS, "stay_reason": STAY_REASONS}}


# ---------------------------------------------------------------------- forgotten passwords (AuthMe)
LOCK_DAYS = 30        # attempts older than this no longer count
GAVE_UP_DAYS = 3      # locked out and no new try for this long: the player gave up
LEVELS = {"sure": "Wachtwoord zeker vergeten", "maybe": "Wachtwoord misschien vergeten"}


def lockout_of(events: list, last_seen: int | None) -> dict | None:
    """Is this player locked out of their account? ``events`` are one player's auth_events rows, oldest first.

    Only the attempts after the last successful login count (an ``ok`` event or a later session). "sure": the player
    pressed "Wachtwoord vergeten?", typed a wrong password twice, or a wrong one plus another failed try; "maybe": one
    wrong password, or two visits that ended at the login screen without one (closed, waited, cancelled). One closed
    login screen alone is noise. Newcomers who never registered are not locked out (see ``register_bounces``).
    """
    last_ok = max([e["t"] for e in events if e["kind"] == "ok"] + [last_seen or 0])
    streak = [e for e in events if e["t"] > last_ok and e["kind"] in AUTH_FAILS and e["registered"]]
    if not streak:
        return None
    wrong = sum(1 for e in streak if e["kind"] == "wrong_password")
    forgot = any(e["forgot"] for e in streak)
    other = len(streak) - wrong
    if forgot or wrong >= 2 or (wrong and other):
        level = "sure"
    elif wrong or other >= 2:
        level = "maybe"
    else:
        return None
    kinds = Counter(e["kind"] for e in streak)
    return {"level": level, "label": LEVELS[level], "since": streak[0]["t"], "last": streak[-1]["t"],
            "attempts": len(streak), "wrong": wrong, "forgot": forgot,
            "kinds": [[k, AUTH_KINDS[k], n] for k, n in kinds.most_common()]}


def _auth_rows(store: PulseStore, since: int, uuid: str | None = None) -> dict[str, list]:
    sql = """SELECT a.uuid, a.name, a.server, a.t, a.kind, a.registered, a.forgot, a.waited_s, p.last_seen, p.optout
             FROM auth_events a LEFT JOIN players p ON p.uuid = a.uuid WHERE a.t >= ?"""
    args: tuple = (since,)
    if uuid:
        sql += " AND a.uuid = ?"
        args += (uuid,)
    by: dict[str, list] = defaultdict(list)
    for r in store.db.query(sql + " ORDER BY a.t", args):
        if not r["optout"]:
            by[r["uuid"]].append(r)
    return by


def lockouts(store: PulseStore, now: int, days: int = LOCK_DAYS) -> dict:
    """Players who cannot log in (forgotten AuthMe password), who gave up because of it, who got back in, and
    newcomers who left at the register screen. Plain counting over auth_events; nothing acts by itself."""
    by = _auth_rows(store, now - days * DAY_MS)
    locked, recovered, bounced = [], [], []
    tries = Counter()
    for uuid, evs in by.items():
        last_seen = evs[0]["last_seen"]
        name = evs[-1]["name"]
        for e in evs:
            if e["t"] >= now - 7 * DAY_MS:
                tries[e["kind"]] += 1
        lo = lockout_of(evs, last_seen)
        if lo:
            lo.update(uuid=uuid, name=name, known=last_seen is not None, last_seen=last_seen,
                      gave_up=now - lo["last"] >= GAVE_UP_DAYS * DAY_MS,
                      away_days=int((now - last_seen) / DAY_MS) if last_seen else None)
            locked.append(lo)
            continue
        # Got in again after a wrong password or the forgot button: a lockout that ended well.
        bad = [e for e in evs if e["registered"] and (e["kind"] == "wrong_password" or e["forgot"])]
        if bad:
            later_ok = [e["t"] for e in evs if e["kind"] == "ok" and e["t"] > bad[0]["t"]]
            if later_ok or (last_seen and last_seen > bad[0]["t"]):
                back = min(later_ok) if later_ok else last_seen
                recovered.append({"uuid": uuid, "name": name, "t": back, "hours": round((back - bad[0]["t"]) / 3_600_000, 1)})
        if not any(e["registered"] for e in evs) and last_seen is None and not any(e["kind"] == "ok" for e in evs):
            bounced.append({"uuid": uuid, "name": name, "t": evs[-1]["t"], "attempts": len(evs)})
    locked.sort(key=lambda r: (r["gave_up"], r["level"] != "sure", -r["last"]))
    recovered.sort(key=lambda r: -r["t"])
    bounced.sort(key=lambda r: -r["t"])
    return {"days": days, "locked": locked, "now_locked": sum(1 for r in locked if not r["gave_up"]),
            "gave_up": sum(1 for r in locked if r["gave_up"]), "recovered": recovered[:20],
            "recovered_n": len(recovered), "register_bounce": bounced[:20], "register_bounce_n": len(bounced),
            "tries_week": [[k, AUTH_KINDS[k], tries[k]] for k in AUTH_KINDS if tries[k]],
            "names": AUTH_KINDS}


def player_auth(store: PulseStore, now: int, uuid: str) -> dict:
    """One player's login attempts (30 days) and their lockout, for the player page and the model."""
    evs = _auth_rows(store, now - LOCK_DAYS * DAY_MS, uuid).get(uuid, [])
    last_seen = evs[0]["last_seen"] if evs else None
    lo = lockout_of(evs, last_seen) if evs else None
    if lo:
        lo["gave_up"] = now - lo["last"] >= GAVE_UP_DAYS * DAY_MS
    return {"lockout": lo, "events": [{"t": e["t"], "kind": e["kind"], "label": AUTH_KINDS[e["kind"]],
                                       "server": e["server"], "forgot": bool(e["forgot"]), "waited_s": e["waited_s"]}
                                      for e in reversed(evs[-40:])]}


# ---------------------------------------------------------------------- players
def players(store: PulseStore, now: int, q: str = "", sort: str = "recent", status: str = "", limit: int = 100) -> dict:
    d = Data(store, now, 60)
    verdicts = latest_verdicts(store, now - 30 * DAY_MS)
    locks = {r["uuid"]: r["level"] for r in lockouts(store, now)["locked"]}
    today = day_of(now)
    rows = []
    for u, p in d.players.items():
        if q and q.lower() not in p["name"].lower():
            continue
        st, why = d.status(u)
        if status == "locked_out":
            if u not in locks:
                continue
        elif status and st != status:
            continue
        v = verdicts.get(u)
        secs = sum(s["active_s"] for s in d.by_player.get(u, ()) if s["start"] >= now - 30 * DAY_MS)
        rows.append({"uuid": u, "name": p["name"], "first_seen": p["first_seen"], "last_seen": p["last_seen"],
                     "days_30": sum(1 for x in d.days.get(u, ()) if gap(x, today) < 30), "hours_30": round(secs / 3600, 1),
                     "status": st, "why": why, "risk": risk_of(v), "lockout": locks.get(u),
                     "type": v["top"].get("player_type", {}).get("choice") if v else None})
    keys = {"recent": lambda r: -r["last_seen"], "risk": lambda r: -(r["risk"] or -1), "hours": lambda r: -r["hours_30"],
            "new": lambda r: -r["first_seen"], "name": lambda r: r["name"].lower()}
    rows.sort(key=keys.get(sort, keys["recent"]))
    return {"total": len(rows), "players": rows[:limit]}


def player(store: PulseStore, now: int, uuid: str) -> dict | None:
    p = store.db.one("SELECT * FROM players WHERE uuid = ? AND optout = 0", (uuid,))
    if p is None:
        return None
    db = store.db
    sessions = [dict(r) for r in db.query("""SELECT id, server, start, end, last, final, quit, quit_detail, brand,
                    protocol, ping_avg, ping_max, tps_min, active_s, afk_s, alone_s FROM sessions WHERE uuid = ?
                    ORDER BY start DESC LIMIT 200""", (uuid,))]
    days = set()
    for s in sessions:
        days.add(day_of(s["start"]))
    st, why = status_of(p["first_seen"], days, p["last_seen"], now)
    today = day_of(now)
    per_day = []
    for i in range(29, -1, -1):
        day = add_days(today, -i)
        per_day.append([day, round(sum(s["active_s"] for s in sessions if day_of(s["start"]) == day) / 60)])
    totals = Counter()
    for r in db.query("""SELECT c.key, SUM(c.value) AS v FROM counters c JOIN sessions s ON s.id = c.session
                         WHERE s.uuid = ? GROUP BY c.key""", (uuid,)):
        totals[r["key"]] = r["v"]
    commands = sorted(((k[4:], v) for k, v in totals.items() if k.startswith("cmd:")), key=lambda x: -x[1])[:15]
    failed = sorted(((k[8:], v) for k, v in totals.items() if k.startswith("cmdfail:")), key=lambda x: -x[1])[:8]
    stats = {k[5:]: v for k, v in totals.items() if k.startswith("stat:")}
    other = {k: v for k, v in totals.items() if not k.startswith(("cmd:", "cmdfail:", "stat:"))}
    friends = [dict(r) for r in db.query("""SELECT so.partner AS uuid, COALESCE(pp.name, MAX(so.partner_name)) AS name,
                     SUM(so.near_s) AS near_s, SUM(so.msgs) AS msgs, MAX(sp.last) AS partner_last
                     FROM social so JOIN sessions s ON s.id = so.session
                     LEFT JOIN players pp ON pp.uuid = so.partner AND pp.optout = 0
                     LEFT JOIN sessions sp ON sp.uuid = so.partner
                     WHERE s.uuid = ? GROUP BY so.partner ORDER BY SUM(so.near_s) + 60 * SUM(so.msgs) DESC LIMIT 8""",
                                         (uuid,))]
    moments = [dict(r) for r in db.query("""SELECT t, kind, detail, last10, session FROM moments WHERE uuid = ?
                                            ORDER BY t DESC LIMIT 150""", (uuid,))]
    snaps = {}
    for r in db.query("""SELECT sn.key, sn.start_v, sn.end_v, s.start FROM snapshots sn JOIN sessions s ON s.id = sn.session
                         WHERE s.uuid = ? ORDER BY s.start""", (uuid,)):
        snaps[r["key"]] = r["end_v"] if r["end_v"] is not None else r["start_v"]
    verdicts = [verdict_row(r) for r in db.query("SELECT * FROM verdicts WHERE uuid = ? ORDER BY t DESC LIMIT 10", (uuid,))]
    labels = [dict(r) for r in db.query("SELECT * FROM labels WHERE uuid = ? ORDER BY t DESC LIMIT 20", (uuid,))]
    firsts = sorted(((k, t) for k, t in ((r["key"], r["t"]) for r in db.query(
        "SELECT key, t FROM firsts WHERE uuid = ?", (uuid,)))), key=lambda x: x[1])
    return {"player": dict(p), "status": st, "why": why, "sessions": sessions[:40], "session_count": len(sessions),
            "per_day": per_day, "play_hours": round(sum(s["active_s"] for s in sessions) / 3600, 1),
            "commands": commands, "failed": failed, "stats": stats, "counters": dict(sorted(other.items(), key=lambda x: -x[1])[:40]),
            "friends": friends, "moments": moments, "snapshots": snaps, "verdicts": verdicts, "labels": labels,
            "firsts": firsts[-40:], "risk": risk_of(verdicts[0]) if verdicts else None,
            "auth": player_auth(store, now, uuid)}


def card(store: PulseStore, now: int, name: str) -> dict | None:
    """The short card for /pulse <player> in game (plain values; the plugin words them)."""
    p = store.find_player(name)
    if p is None or p["optout"]:
        return None
    d = Data(store, now, 60)
    if p["uuid"] not in d.players:
        return None
    today = day_of(now)
    st, why = d.status(p["uuid"])
    v = latest_verdicts(store, now - 30 * DAY_MS).get(p["uuid"])
    friends = store.db.query("""SELECT COALESCE(pp.name, MAX(so.partner_name)) AS name FROM social so
                                JOIN sessions s ON s.id = so.session LEFT JOIN players pp ON pp.uuid = so.partner
                                WHERE s.uuid = ? AND s.start >= ? GROUP BY so.partner ORDER BY SUM(so.near_s) DESC LIMIT 3""",
                             (p["uuid"], now - 30 * DAY_MS))
    secs = sum(s["active_s"] for s in d.by_player.get(p["uuid"], ()) if s["start"] >= now - 30 * DAY_MS)

    def pick(q):
        t = v["top"].get(q) if v else None
        return t["choice"] if t and t.get("confident") else None
    lo = player_auth(store, now, p["uuid"])["lockout"]
    return {"lockout": lo["label"] if lo else None, "lockout_attempts": lo["attempts"] if lo else 0,
            "uuid": p["uuid"], "name": p["name"], "status": st, "status_label": STATUSES[st], "why": why,
            "first_seen": p["first_seen"], "last_seen": p["last_seen"],
            "days_14": sum(1 for x in d.days.get(p["uuid"], ()) if gap(x, today) < 14),
            "hours_30": round(secs / 3600, 1), "risk": risk_of(v),
            "stop_reason": STOP_REASONS.get(pick("stop_reason")) if pick("stop_reason") else None,
            "stay_reason": STAY_REASONS.get(pick("stay_reason")) if pick("stay_reason") else None,
            "player_type": pick("player_type"), "suggestion": pick("suggestion"),
            "friends": [r["name"] for r in friends if r["name"]], "checked": v["t"] if v else None}
