"""DbsdwPulse and the decision model: why does a player stay, why did they stop, what could staff try?

How the work is split (Jev-style models are weak at counting, sums and dates, and the 0.8B model reads short plain
sentences best):

- pulse_stats computes every number; the status (new, active, cooling off, stopped, back) is a rule, not a guess.
- This module writes those numbers as a few plain English "findings" and asks the model judgement questions
  (choice and score) about them, through the shared scheduler at the lowest priority ("low").
- Strong evidence also gives a rule score per option (e.g. "left 40 s after dying and losing 23 items" points to
  frustration). Like the anticheat's rule score it sits *under* the model: an option never ends below its rule
  score, the others keep their proportions. Both are stored, so the site shows what the model said by itself.
- The model also picks when to look at the player again (``next_check``).

Nothing here acts on a player. Answers feed the site, the weekly report and staff, who decide.
"""
from __future__ import annotations

import json
import sys
import threading
import time
import traceback
from collections import Counter
from datetime import datetime
from pathlib import Path

import pulse_stats as ps
from pulse_store import DAY_MS, LOCAL, STAY_REASONS, STOP_REASONS, PulseStore, day_of, dumps

MAX_STATE_CHARS = 2800
BATCH_MAX = 400
NIGHT_START, NIGHT_END = 3, 7  # local hours in which the nightly batch may run

RULES = [
    "You read facts about one Minecraft player on a school server with survival and minigames.",
    "The status line was computed from play days; trust it and the numbers.",
    "Pick the answer the findings support best; when nothing points anywhere, pick other or the middle level.",
]

STOP_REASON = {
    "type": "choice",
    "instructions": "Why did this player play less or stop? Use only the findings.",
    "criteria": {
        "progress_wall": "had done most things or made no progress for weeks; nothing new left to do",
        "friends_left": "the players they usually played with stopped first",
        "frustration": "left soon after dying, losing items, losing a match or being griefed",
        "lag_or_technical": "high ping, lag spikes or low TPS around their last sessions",
        "false_alarm_kick": "was kicked by the anticheat and did not come back",
        "losing_streak": "lost many minigame matches in a row before stopping",
        "confused_start": "new player who left early without finding quests or the basics",
        "outside_game": "school holidays or exams explain the break; nothing in the game went wrong",
        "sanction": "was banned, muted or kicked by staff",
        "forgot_password": "cannot log in: wrong passwords or gave up at the login screen since the last real visit",
        "other": "none of these fit the findings",
    },
}
STAY_REASON = {
    "type": "choice",
    "instructions": "What keeps this player coming back? Use only the findings.",
    "criteria": {
        "friends": "plays most of the time near or with the same friends",
        "quests_progress": "claims quests and climbs ranks regularly",
        "collections": "keeps discovering collection entries",
        "minigame_competition": "plays many minigame matches",
        "economy_trading": "trades, sells and earns money a lot",
        "building": "places many blocks; builds",
        "exploring": "travels far and visits new places",
        "other": "none of these fit the findings",
    },
}
PLAYER_TYPE = {
    "type": "choice",
    "instructions": "Which kind of player is this, judged by what they spend their time on?",
    "criteria": {
        "builder": "places far more blocks than anything else",
        "explorer": "travels long distances",
        "fighter": "kills many mobs or players",
        "socialiser": "spends most time near others and sends many messages",
        "collector": "focuses on collections and quests",
        "competitor": "focuses on minigame matches",
        "trader": "focuses on the shop, bazaar and money",
    },
}
RISK = {
    "type": "score",
    "instructions": "How likely is it that this player does not play at all next week?",
    "criteria": [
        "almost certainly plays next week: plays most days",
        "probably plays: regular, no warning signs",
        "could go either way",
        "probably not: playing less, or bad experiences recently",
        "almost certainly not: stopped or many warning signs",
    ],
}
SUGGESTION = {
    "type": "choice",
    "instructions": "What could staff try for this player? Pick the most useful one.",
    "criteria": {
        "nothing": "doing fine; leave them be",
        "tip": "a tip about a feature they never used",
        "quest_nudge": "point them to quests or goals that fit them",
        "event_invite": "invite them to the next event or minigame with others",
        "staff_talk": "a staff member should talk to them (bad experience, sanction, confusion)",
        "fix_technical": "a technical problem (lag, kicks, client) needs fixing",
        "reset_password": "the player cannot log in: staff should reset their password and tell them",
    },
}
NEXT_CHECK = {
    "type": "choice",
    "instructions": "When should this player be looked at again?",
    "criteria": {
        "after_next_session": "something may change soon: after their next session",
        "tomorrow": "status is changing now: tomorrow",
        "in_a_week": "stable: in a week",
    },
}
NEXT_DELAY = {"tomorrow": DAY_MS, "in_a_week": 7 * DAY_MS}


def questions_for(status: str) -> dict:
    q = {"player_type": PLAYER_TYPE, "suggestion": SUGGESTION, "next_check": NEXT_CHECK}
    if status in ("cooling_off", "stopped"):
        q["stop_reason"] = STOP_REASON
    if status in ("active", "back_after_break", "new", "cooling_off"):
        q["stay_reason"] = STAY_REASON
    if status != "stopped":
        q["risk_next_week"] = RISK
    return q


# ---------------------------------------------------------------------- findings
DEFAULT_CALENDAR = Path(__file__).with_name("pulse-calendar.default.json")


class Calendar:
    """School holidays and exams: data/pulse-calendar.json when it exists (staff can add exam weeks there without a new
    image), else the Flemish school holidays shipped with the image (pulse-calendar.default.json).
    Format: [{"from": 20261221, "to": 20270103, "label": "the Christmas school holidays"}]."""

    def __init__(self, path: Path, fallback: Path = DEFAULT_CALENDAR):
        self.path, self.fallback = path, fallback

    def periods(self) -> list:
        try:
            path = self.path if self.path.exists() else self.fallback
            rows = json.loads(path.read_text(encoding="utf-8"))
            return [r for r in rows if isinstance(r, dict) and isinstance(r.get("from"), int) and isinstance(r.get("to"), int)]
        except (OSError, ValueError):
            return []

    def at(self, day: int) -> list[str]:
        return [str(r.get("label", "a school break")) for r in self.periods() if r["from"] <= day <= r["to"]]


def player_facts(store: PulseStore, d: ps.Data, uuid: str, now: int, calendar: Calendar | None = None) -> dict:
    """Everything the findings need for one player, computed (no model)."""
    db = store.db
    p = d.players[uuid]
    sessions = d.by_player.get(uuid, [])
    today = day_of(now)
    days = d.days.get(uuid, set())
    status, why = d.status(uuid)
    last = sessions[-1] if sessions else None
    recent = [s for s in sessions if s["start"] >= now - 30 * DAY_MS]
    ids = [s["id"] for s in recent] or [""]
    marks = ",".join("?" * len(ids))
    totals = Counter()
    for r in db.query(f"SELECT key, SUM(value) AS v FROM counters WHERE session IN ({marks}) GROUP BY key", ids):
        totals[r["key"]] = r["v"]
    moments = db.query(f"SELECT t, kind, detail, last10, session FROM moments WHERE session IN ({marks}) ORDER BY t", ids)
    social = db.query(f"""SELECT so.partner, COALESCE(pp.name, MAX(so.partner_name)) AS name, SUM(so.near_s) AS near_s,
                          SUM(so.msgs) AS msgs, pp.last_seen AS partner_last FROM social so
                          LEFT JOIN players pp ON pp.uuid = so.partner AND pp.optout = 0
                          WHERE so.session IN ({marks}) GROUP BY so.partner ORDER BY SUM(so.near_s) DESC LIMIT 5""", ids)
    # Snapshot deltas over the recent sessions (quests claimed, collections, minigame wins and losses, money...).
    deltas, latest = Counter(), {}
    for r in db.query(f"""SELECT sn.key, sn.start_v, sn.end_v FROM snapshots sn JOIN sessions s ON s.id = sn.session
                          WHERE sn.session IN ({marks}) ORDER BY s.start""", ids):
        a, b = _num(r["start_v"]), _num(r["end_v"])
        if a is not None and b is not None:
            deltas[r["key"]] += b - a
        if r["end_v"] is not None or r["start_v"] is not None:
            latest[r["key"]] = r["end_v"] if r["end_v"] is not None else r["start_v"]
    two_weeks = [s["id"] for s in sessions if s["start"] >= now - 14 * DAY_MS] or [""]
    quests_2w = 0.0
    for r in db.query(f"""SELECT start_v, end_v FROM snapshots WHERE key = 'quests_claimed'
                          AND session IN ({','.join('?' * len(two_weeks))})""", two_weeks):
        a, b = _num(r["start_v"]), _num(r["end_v"])
        if a is not None and b is not None:
            quests_2w += b - a
    labels = db.query("""SELECT value, t FROM labels WHERE uuid = ? AND field = 'stop_reason' AND value != 'skip'
                         ORDER BY t DESC LIMIT 1""", (uuid,))
    return {
        "uuid": uuid, "name": p["name"], "status": status, "why": why, "now": now,
        "age_days": int((now - p["first_seen"]) / DAY_MS), "away_days": round((now - p["last_seen"]) / DAY_MS, 1),
        "days_14": sum(1 for x in days if ps.gap(x, today) < 14),
        "days_prev_14": sum(1 for x in days if 14 <= ps.gap(x, today) < 28),
        "sessions_30": len(recent), "active_h_30": round(sum(s["active_s"] for s in recent) / 3600, 1),
        "afk_h_30": round(sum(s["afk_s"] for s in recent) / 3600, 1),
        "alone_share": (sum(s["alone_s"] for s in recent) / max(1, sum(s["active_s"] + s["afk_s"] for s in recent))),
        "last": dict(last) if last else None, "servers": Counter(s["server"] for s in recent),
        "totals": totals, "moments": [dict(m) for m in moments], "social": [dict(s) for s in social],
        "deltas": deltas, "latest": latest, "quests_2w": quests_2w, "firsts": d.firsts.get(uuid, {}),
        "ping_max": max((s["ping_max"] or 0 for s in recent), default=0),
        "tps_min": min((s["tps_min"] for s in recent if s["tps_min"] is not None), default=None),
        "calendar": calendar.at(today) if calendar else [],
        "label": dict(labels[0]) if labels else None,
        "auth": ps.player_auth(store, now, uuid)["lockout"],
    }


def findings(f: dict) -> tuple[list[str], dict]:
    """Plain sentences for the model (most important first) and rule scores per question option."""
    lines: list[str] = []
    rule: dict[str, dict[str, float]] = {"stop_reason": {}, "stay_reason": {}, "player_type": {}, "suggestion": {}}

    def hint(q: str, option: str, score: float) -> None:
        rule[q][option] = max(rule[q].get(option, 0.0), score)

    status_words = {"new": "new player", "active": "active", "cooling_off": "playing less than before",
                    "stopped": "stopped playing", "back_after_break": "came back after a break"}
    lines.append(f"Status: {status_words[f['status']]}.")
    lines.append(f"First joined {f['age_days']} days ago. Played on {f['days_14']} of the last 14 days "
                 f"and on {f['days_prev_14']} of the 14 days before.")
    last, tot, mom = f["last"], f["totals"], f["moments"]
    if last:
        length = round(((last["end"] or last["last"]) - last["start"]) / 60000)
        lines.append(f"Last session: {f['away_days']:g} days ago, {length} minutes, on {last['server']}.")
    if f["calendar"]:
        lines.append("Right now it is " + " and ".join(f["calendar"]) + " for the students.")
        hint("stop_reason", "outside_game", 0.3)

    # How the last session ended (the strongest clue for a stop).
    end = [m for m in mom if last and m["session"] == last["id"] and m["last10"]]
    kinds = {m["kind"] for m in end}
    if "rage_quit" in kinds or ("death_loss" in kinds and last and last["quit"] == "quit"):
        lost = next((m["detail"] for m in end if m["kind"] in ("death_loss", "rage_quit")), "")
        lines.append("Left the game right after a bad moment" + (f" ({lost})." if lost else "."))
        hint("stop_reason", "frustration", 0.55)
        hint("suggestion", "staff_talk", 0.3)
    if "lag_quit" in kinds:
        lines.append("Left right after heavy lag.")
        hint("stop_reason", "lag_or_technical", 0.55)
        hint("suggestion", "fix_technical", 0.4)
    if last and last["quit"] == "kick":
        reason = last["quit_detail"] or "unknown reason"
        lines.append(f"The last session ended with a kick ({reason}).")
        if "anticheat" in reason or "vulcan" in reason.lower():
            hint("stop_reason", "false_alarm_kick", 0.6)
            hint("suggestion", "fix_technical", 0.4)
        elif any(w in reason.lower() for w in ("ban", "staff", "mute")):
            hint("stop_reason", "sanction", 0.6)
    lo = f.get("auth")
    if lo:
        tries = ", ".join(f"{n}x {k.replace('_', ' ')}" for k, _, n in lo["kinds"])
        ago = max(0, round((f["now"] - lo["last"]) / DAY_MS))
        lines.insert(1, f"Cannot log in: {lo['attempts']} failed logins since the last real visit ({tries})"
                     + (", pressed the forgot-password button" if lo["forgot"] else "")
                     + f"; last try {ago} days ago" + (", then stopped trying." if lo.get("gave_up") else "."))
        sure = lo["level"] == "sure"
        hint("stop_reason", "forgot_password", 0.85 if sure else 0.55)
        hint("suggestion", "reset_password", 0.9 if sure else 0.6)
    if any(m["kind"] in ("banned", "muted") for m in mom):
        lines.append("Got a ban or mute in the last 30 days.")
        hint("stop_reason", "sanction", 0.5)

    # Frustration and confusion over the month.
    month = Counter(m["kind"] for m in mom)
    bad = [f"{month[k]} {w}" for k, w in (("rage_quit", "quits right after dying or losing"),
                                           ("death_loss", "deaths with lost items"), ("lag_quit", "quits after lag"),
                                           ("confused", "moments of failed commands"), ("kicked", "kicks"))
           if month[k]]
    if bad:
        lines.append("Last 30 days: " + ", ".join(bad) + ".")
    if month["rage_quit"] >= 2:
        hint("stop_reason", "frustration", 0.45)
    failed = sorted(((k[8:], v) for k, v in tot.items() if k.startswith("cmdfail:")), key=lambda x: -x[1])
    if sum(v for _, v in failed) >= 4:
        lines.append(f"Typed {sum(v for _, v in failed)} commands that did not work, like "
                     + ", ".join("/" + k.split(":")[-1] for k, _ in failed[:3]) + ".")
        hint("suggestion", "tip", 0.3)
    if f["ping_max"] >= 400 or (f["tps_min"] is not None and f["tps_min"] < 12):
        lines.append(f"Saw ping up to {f['ping_max']} ms" + (f" and server TPS down to {f['tps_min']:g}" if f["tps_min"] is not None and f["tps_min"] < 12 else "") + ".")
        hint("stop_reason", "lag_or_technical", 0.35)

    # Start of the game for new players.
    firsts = f["firsts"]
    if f["age_days"] <= 21:
        found = [w for k, w in (("cmd:quests", "quests"), ("has:quests_claimed", "a claimed quest"),
                                ("cmd:collections", "collections"), ("server:minigames", "minigames")) if k in firsts]
        lines.append("Found so far: " + (", ".join(found) if found else "none of quests, collections or minigames") + ".")
        if f["status"] in ("stopped", "cooling_off") and f["active_h_30"] < 1.5 and "has:quests_claimed" not in firsts:
            hint("stop_reason", "confused_start", 0.55)
            hint("suggestion", "tip", 0.4)

    # Progress.
    claimed = _num(f["latest"].get("quests_claimed"))
    if claimed is not None:
        lines.append(f"Quests claimed in total: {int(claimed)}; in the last 14 days: {int(f['quests_2w'])}.")
        if claimed >= 20 and f["quests_2w"] == 0 and f["status"] in ("cooling_off", "stopped"):
            hint("stop_reason", "progress_wall", 0.45)
        if f["deltas"].get("quests_claimed", 0) >= 5:
            hint("stay_reason", "quests_progress", 0.45)
            hint("player_type", "collector", 0.3)
    disc = f["deltas"].get("collections_discovered", 0)
    if disc:
        lines.append(f"Discovered {int(disc)} new collection entries this month.")
        if disc >= 10:
            hint("stay_reason", "collections", 0.4)
            hint("player_type", "collector", 0.35)
    if f["latest"].get("rank"):
        lines.append(f"Survival rank: {f['latest']['rank']}.")

    # Friends.
    near_total = sum(s["near_s"] for s in f["social"])
    played_s = max(1, f["active_h_30"] * 3600)
    if f["social"]:
        names = ", ".join(s["name"] or "someone" for s in f["social"][:3])
        lines.append(f"Plays most with {names}; near other players {min(100, round(100 * near_total / played_s))}% of the time.")
        if near_total / played_s >= 0.4:
            hint("stay_reason", "friends", 0.4)
            hint("player_type", "socialiser", 0.3)
        main = f["social"][0]
        if f["status"] in ("cooling_off", "stopped") and main["partner_last"] and last \
                and main["partner_last"] < (last["end"] or last["last"]) - 3 * DAY_MS and f["now"] - main["partner_last"] > 7 * DAY_MS:
            lines.append(f"Their main partner {main['name'] or 'someone'} stopped playing "
                         f"{int((f['now'] - main['partner_last']) / DAY_MS)} days ago, before this player.")
            hint("stop_reason", "friends_left", 0.55)
            hint("suggestion", "event_invite", 0.3)
    elif f["alone_share"] > 0.6:
        lines.append(f"Was the only player online {round(100 * f['alone_share'])}% of the time.")

    # Minigames.
    wins = sum(v for k, v in f["deltas"].items() if k.startswith("mg:") and k.endswith(":wins"))
    losses = sum(v for k, v in f["deltas"].items() if k.startswith("mg:") and k.endswith(":losses"))
    if wins + losses:
        lines.append(f"Minigames this month: {int(wins + losses)} matches, {int(wins)} won, {int(losses)} lost.")
        if wins + losses >= 8:
            hint("stay_reason", "minigame_competition", 0.45)
            hint("player_type", "competitor", 0.4)
    streak = max((int(m["detail"].split()[0]) for m in mom if m["kind"] == "losing_streak"
                  and m["detail"][:1].isdigit()), default=0)
    if streak >= 4:
        lines.append(f"Lost {streak} minigame matches in a row.")
        hint("stop_reason", "losing_streak", 0.4 + min(0.2, 0.03 * streak))

    # What they spend their time on (for the player type).
    placed = tot.get("place:building", 0) + tot.get("place:other", 0)
    broken = sum(v for k, v in tot.items() if k.startswith("break:"))
    km = (tot.get("stat:walk_cm", 0) + tot.get("stat:sprint_cm", 0) + tot.get("stat:fly_cm", 0)
          + tot.get("stat:boat_cm", 0) + tot.get("stat:horse_cm", 0) + tot.get("stat:swim_cm", 0)) / 100000
    mobs, pvp = tot.get("stat:mob_kills", 0), tot.get("stat:player_kills", 0)
    trades = tot.get("stat:villager_trades", 0) + tot.get("cmd:bazaar", 0) + tot.get("cmd:shop", 0) + tot.get("cmd:sell", 0)
    msgs = tot.get("msg", 0)
    lines.append(f"This month: placed {placed} blocks, broke {broken}, travelled {km:.1f} km, killed {mobs} mobs and "
                 f"{pvp} players, {trades} trades or shop visits, {msgs} private messages, "
                 f"{f['active_h_30']:g} hours active, {f['afk_h_30']:g} hours AFK.")
    hours = max(0.5, f["active_h_30"])
    rates = {"builder": placed / hours / 400, "explorer": km / hours / 3, "fighter": (mobs + 5 * pvp) / hours / 60,
             "trader": trades / hours / 6}
    for opt, r in rates.items():
        if r >= 1:
            hint("player_type", opt, min(0.5, 0.25 + 0.1 * r))
    if rates["builder"] >= 1:
        hint("stay_reason", "building", 0.35)
    if rates["explorer"] >= 1:
        hint("stay_reason", "exploring", 0.3)
    if rates["trader"] >= 1:
        hint("stay_reason", "economy_trading", 0.35)

    if f["label"]:
        lines.append(f"Asked why they were away, the player answered: {f['label']['value'].replace('_', ' ')}.")
        hint("stop_reason", f["label"]["value"], 0.8)
    return lines, {q: v for q, v in rule.items() if v}


def state_for(lines: list[str], compact: int = 0) -> dict:
    keep = lines if not compact else lines[: max(4, len(lines) - 3 * compact)]
    text = " ".join(keep)
    while len(text) > MAX_STATE_CHARS and len(keep) > 4:
        keep = keep[:-1]
        text = " ".join(keep)
    return {"rules": RULES, "findings": keep}


def blend(probs: dict, rule: dict | None) -> dict:
    """Puts the rule scores under the model's probabilities: no option ends below its rule score; the other
    options share what is left in their own proportions."""
    if not rule:
        return dict(probs)
    floors = {k: v for k, v in rule.items() if k in probs and v > probs[k]}
    if not floors:
        return dict(probs)
    fixed = sum(floors.values())
    if fixed >= 1:
        return {k: (floors.get(k, 0.0) / fixed) for k in probs}
    rest = {k: v for k, v in probs.items() if k not in floors}
    rest_total = sum(rest.values())
    out = dict(floors)
    for k, v in rest.items():
        out[k] = (v / rest_total * (1 - fixed)) if rest_total > 0 else (1 - fixed) / max(1, len(rest))
    return out


def score_value(probs: dict, levels: int) -> float:
    """A score question's answer as 0..1: the probability-weighted level."""
    total = sum(probs.values()) or 1.0
    return round(sum(int(k) * v for k, v in probs.items()) / total / max(1, levels - 1), 3)


# ---------------------------------------------------------------------- the job
class PulseModel:
    def __init__(self, store: PulseStore, scheduler, engine_name: str, data_dir: Path, report=None,
                 clock=lambda: int(time.time() * 1000)):
        self.store, self.scheduler, self.engine_name = store, scheduler, engine_name
        self.calendar = Calendar(data_dir / "pulse-calendar.json")
        self.report = report  # pulse_report.Reporter, set by app.main
        self.clock = clock
        self._run_now = threading.Event()
        self._lock = threading.Lock()
        self.last_batch: dict = {}

    def due(self, d: ps.Data, now: int) -> list[str]:
        verdicts = {r["uuid"]: r for r in self.store.db.query(
            """SELECT v.uuid, v.t, v.status FROM verdicts v JOIN (SELECT uuid, MAX(t) AS t FROM verdicts GROUP BY uuid) x
               ON v.uuid = x.uuid AND v.t = x.t""")}
        # A new failed login changes nothing in the sessions, so a lockout newer than the last verdict makes it due.
        locked = {r["uuid"]: r["last"] for r in ps.lockouts(self.store, now)["locked"]}
        out = []
        for u, p in d.players.items():
            if p["last_seen"] < now - 45 * DAY_MS and u not in locked:
                continue
            v = verdicts.get(u)
            if u in locked and (v is None or v["t"] < locked[u]):
                out.append(u)
                continue
            nc = p["next_check"]
            status = d.status(u)[0]
            if (v is None or nc is None or (nc > 0 and nc <= now) or (nc == -1 and p["last_seen"] > v["t"])
                    or v["status"] != status):
                out.append(u)
        out.sort(key=lambda u: -d.players[u]["last_seen"])
        return out[:BATCH_MAX]

    def decide_player(self, d: ps.Data, uuid: str, now: int) -> dict:
        facts = player_facts(self.store, d, uuid, now, self.calendar)
        lines, rule = findings(facts)
        questions = questions_for(facts["status"])
        started = time.time()
        for compact in range(4):
            state = state_for(lines, compact)
            try:
                raw = self.scheduler.decide(state, questions, "low")
                break
            except ValueError as e:
                if "tokens" not in str(e) or compact == 3:
                    raise
        answers = {}
        for q, probs in raw.items():
            blended = blend(probs, rule.get(q))
            a = {"probabilities": blended, "model": probs, "rule": rule.get(q) or {}}
            if questions[q]["type"] == "score":
                a = {"probabilities": blended, "model": probs, "score": score_value(blended, len(questions[q]["criteria"]))}
            answers[q] = a
        nc = ps.top(answers["next_check"])["choice"]
        next_at = -1 if nc == "after_next_session" else now + NEXT_DELAY.get(nc, 7 * DAY_MS)
        ms = round((time.time() - started) * 1000)
        with self.store.db.write() as c:
            if c.execute("SELECT optout FROM players WHERE uuid = ?", (uuid,)).fetchone()["optout"]:
                return {}
            c.execute("INSERT INTO verdicts (t, uuid, status, answers, findings, model, ms) VALUES (?,?,?,?,?,?,?)",
                      (now, uuid, facts["status"], dumps(answers), dumps(lines), self.engine_name, ms))
            c.execute("UPDATE players SET next_check = ? WHERE uuid = ?", (next_at, uuid))
        return answers

    def batch(self, limit: int | None = None) -> dict:
        """Looks at every player who is due. Stops early when the scheduler is too busy (tried again later)."""
        if not self._lock.acquire(blocking=False):
            return {"running": True}
        try:
            now = self.clock()
            d = ps.Data(self.store, now, 60)
            todo = self.due(d, now)[:limit] if limit else self.due(d, now)
            done = failed = 0
            started = time.time()
            for uuid in todo:
                try:
                    self.decide_player(d, uuid, self.clock())
                    done += 1
                except Exception as e:  # Busy, engine failure: stop, the rest stays due
                    failed += 1
                    print(f"pulse: model stopped at {uuid}: {e!r}", file=sys.stderr)
                    break
            self.last_batch = {"t": now, "due": len(todo), "done": done, "failed": failed,
                               "seconds": round(time.time() - started)}
            self.store.db.set_meta("last_batch", dumps(self.last_batch))
            print(f"pulse: batch {self.last_batch}", file=sys.stderr)
            return self.last_batch
        finally:
            self._lock.release()

    def run_now(self) -> None:
        self._run_now.set()

    def loop(self) -> None:
        """Nightly: purge old data, look at due players, and on Monday morning build and post the weekly report."""
        while True:
            try:
                now = self.clock()
                local = datetime.fromtimestamp(now / 1000, LOCAL)
                today = str(day_of(now))
                if self._run_now.is_set():
                    self._run_now.clear()
                    self.batch()
                elif NIGHT_START <= local.hour < NIGHT_END and self.store.db.meta("night_done") != today:
                    self.store.purge()
                    self.batch()
                    self.store.db.set_meta("night_done", today)
                if self.report is not None:
                    self.report.maybe_weekly(now)
            except Exception:
                print("pulse: loop error\n" + traceback.format_exc(), file=sys.stderr)
            self._run_now.wait(300)

    def start(self) -> threading.Thread:
        t = threading.Thread(target=self.loop, name="pulse", daemon=True)
        t.start()
        return t


def _num(v):
    if v is None:
        return None
    try:
        return float(str(v).replace(",", ""))
    except ValueError:
        return None
