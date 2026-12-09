"""The weekly Pulse report: built on Monday morning for the week before, kept in pulse.db (shown on the site) and
posted to the staff channel #pulse by the review bot when PULSE_CHANNEL_ID is set. Text in Dutch, like the site.

Every line carries the numbers it rests on; model answers are only counted when they are confident
(pulse_stats.CONFIDENT), and the report says how many players that covers.
"""
from __future__ import annotations

import json
import os
from datetime import datetime, timedelta

import pulse_stats as ps
from pulse_store import DAY_MS, LOCAL, STAY_REASONS, STOP_REASONS, PulseStore, day_of, dumps

REPORT_HOUR = 9  # Monday, local time
SUGGESTIONS = {"nothing": "niets", "tip": "tip geven", "quest_nudge": "quest aanraden", "event_invite": "uitnodigen voor event",
               "staff_talk": "even praten", "fix_technical": "technisch probleem oplossen",
               "reset_password": "wachtwoord resetten"}
TYPES = {"builder": "bouwer", "explorer": "verkenner", "fighter": "vechter", "socialiser": "sociale speler",
         "collector": "verzamelaar", "competitor": "competitief", "trader": "handelaar"}


def week_bounds(now: int) -> tuple[int, int, str]:
    """The last full Monday-Sunday week before ``now`` (epoch ms, local midnight to midnight) and its ISO name."""
    local = datetime.fromtimestamp(now / 1000, LOCAL)
    monday = (local - timedelta(days=local.weekday())).replace(hour=0, minute=0, second=0, microsecond=0)
    start = monday - timedelta(days=7)
    y, w, _ = start.isocalendar()
    return int(start.timestamp() * 1000), int(monday.timestamp() * 1000), f"{y}-W{w:02d}"


def build(store: PulseStore, now: int) -> dict:
    start, end, week = week_bounds(now)
    ov_now, ov_prev = ps.overview(store, end), ps.overview(store, start)
    fun = ps.funnel(store, end, 60)
    fr = ps.frustration(store, end, 7)
    rs = ps.reasons(store, end, 14)
    feats = ps.features(store, end, 7)
    risk = ps.at_risk(store, end, 8)
    gone = ps.churn(store, end, 10)
    coh = [c for c in ps.cohorts(store, end, 6) if c["w1"]["eligible"]]
    pred = ps.predictors(store, end)
    lock = ps.lockouts(store, end)
    return {"lockouts": {"locked": [{k: x[k] for k in ("uuid", "name", "level", "attempts", "gave_up", "last")}
                                    for x in lock["locked"][:10]],
                         "now_locked": lock["now_locked"], "gave_up": lock["gave_up"], "recovered_n": lock["recovered_n"],
                         "register_bounce_n": lock["register_bounce_n"], "tries_week": lock["tries_week"]},"week": week, "start": start, "end": end, "built": now,
            "players": ov_now["week"], "players_prev": ov_prev["week"], "new": ov_now["new_week"],
            "new_prev": ov_prev["new_week"], "hours": round(sum(x["hours"] for x in ov_now["series"][-7:]), 1),
            "hours_prev": round(sum(x["hours"] for x in ov_prev["series"][-7:]), 1),
            "session_median_min": ov_now["session_median_min"], "statuses": ov_now["statuses"],
            "funnel": fun, "frustration": fr, "reasons": rs, "failed": feats["failed"][:5], "features": feats["features"],
            "at_risk": risk, "gone": gone, "cohorts": coh[:3], "predictors": pred["rows"][:3] if pred["enough"] else []}


def change(a, b) -> str:
    if b in (None, 0):
        return ""
    d = (a - b) / b
    arrow = "▲" if d > 0.02 else "▼" if d < -0.02 else "="
    return f" ({arrow} {abs(round(100 * d))}% t.o.v. vorige week)" if arrow != "=" else " (gelijk)"


def text_parts(r: dict) -> dict:
    """Title, description and fields for a Discord embed (and the site's report page)."""
    s = datetime.fromtimestamp(r["start"] / 1000, LOCAL)
    e = datetime.fromtimestamp((r["end"] - 1) / 1000, LOCAL)
    title = f"📈 Pulse · week {r['week'][-2:]} ({s.day}/{s.month} – {e.day}/{e.month})"
    desc = (f"**{r['players']}** spelers actief{change(r['players'], r['players_prev'])}, **{r['new']}** nieuw, "
            f"**{r['hours']:g}** speeluren" + (f", sessie meestal ±{r['session_median_min']:g} min" if r["session_median_min"] else "") + ".")
    fields = []
    st = r["statuses"]
    if st:
        fields.append(("Status (30 d)", " · ".join(f"{ps.STATUSES.get(k, k)} {v}" for k, v in sorted(st.items(), key=lambda x: -x[1]))))
    fun = r["funnel"]
    if fun["newcomers"]:
        lines = [f"{x['label']}: {round(100 * x['rate'])}% ({x['passed']}/{x['pool']})" for x in fun["steps"] if x["rate"] is not None]
        drop = f"\nGrootste drop: **{fun['biggest_drop']}** (−{round(100 * fun['biggest_drop_pts'])} pt)" if fun["biggest_drop"] else ""
        fields.append((f"Start van nieuwe spelers ({fun['newcomers']} in 60 d)", "\n".join(lines[1:6]) + drop))
    if r["cohorts"]:
        fields.append(("Komen nieuwe spelers terug?", "\n".join(
            f"{c['week']}: {c['n']} nieuw, {c['w1']['back']}/{c['w1']['eligible']} terug binnen 7 d" for c in r["cohorts"])))
    rs = r["reasons"]
    stop = rs["dist"].get("stop_reason") or []
    if stop:
        fields.append(("Waarom ze stoppen (model)", "\n".join(f"{STOP_REASONS.get(k, k)}: {n}" for k, n in stop[:4])
                       + (f"\n_{rs['unsure'].get('stop_reason', 0)} onduidelijk_" if rs["unsure"].get("stop_reason") else "")))
    stay = rs["dist"].get("stay_reason") or []
    if stay:
        fields.append(("Wat ze vasthoudt (model)", "\n".join(f"{STAY_REASONS.get(k, k)}: {n}" for k, n in stay[:4])))
    if rs["label_total"]:
        acc = f", model had {rs['model_agrees']}/{rs['model_compared']} juist" if rs["model_compared"] else ""
        fields.append(("Wat spelers zelf zeiden", ", ".join(f"{STOP_REASONS.get(k, k)} {n}" for k, n in rs["labels"][:4]) + acc))
    fr = r["frustration"]
    bad = [f"{k['label']}: {k['count']}" + (f" (vorige week {k['previous']})" if k["previous"] != k["count"] else "")
           for k in fr["kinds"] if k["count"] or k["previous"]]
    if fr["kicked_not_back"]:
        bad.append(f"Gekickt en niet teruggekomen: {', '.join(x['name'] for x in fr['kicked_not_back'][:5])}")
    if bad:
        fields.append(("Frustratie en techniek", "\n".join(bad[:7])))
    lk = r.get("lockouts")  # reports from before the login detector have none
    if lk and (lk["locked"] or lk["recovered_n"] or lk["register_bounce_n"]):
        rows = [f"{x['name']} · {x['attempts']} pogingen" + (" · gaf op" if x["gave_up"] else "")
                + (" · zeker" if x["level"] == "sure" else " · misschien") for x in lk["locked"][:6]]
        tail = f"{lk['recovered_n']} raakten toch weer binnen"
        if lk["register_bounce_n"]:
            tail += f", {lk['register_bounce_n']} nieuwe spelers haakten af bij het registreren"
        fields.append((f"Raken niet binnen (wachtwoord vergeten): {lk['now_locked']} nu, {lk['gave_up']} gaven op",
                       "\n".join(rows + [tail + "."]) + "\n_Reset: /authme changepassword <naam> <nieuw wachtwoord>_"))
    if r["failed"]:
        fields.append(("Commands die niet werken", ", ".join(f"/{k.split(':')[-1]} ({n} spelers)" for k, n in r["failed"]) +
                       "\n_Ontbrekende alias of verkeerde tip?_"))
    if r["at_risk"]:
        fields.append(("Dreigen te stoppen", "\n".join(
            f"{x['name']} · risico {round(100 * x['risk'])}%" + (f" · {SUGGESTIONS.get(x['suggestion']['choice'], '')}" if x.get("suggestion") and x["suggestion"].get("choice") else "")
            for x in r["at_risk"][:6])))
    if r["gone"]:
        fields.append(("Vaste spelers weg (7+ d)", "\n".join(
            f"{x['name']} · {x['away_days']} d" + (f" · {STOP_REASONS.get(x['reason']['choice'], '')}" if x.get("reason") and x["reason"].get("choice") else "")
            for x in r["gone"][:6])))
    if r["predictors"]:
        fields.append(("Wie dit in week 1 doet, blijft vaker", "\n".join(
            f"{p['label']}: {round(100 * p['did_rate'])}% vs {round(100 * p['not_rate'])}% ({p['did']} vs {p['not']} spelers)"
            for p in r["predictors"]) + "\n_Samenhang, geen bewijs van oorzaak._"))
    fields = [(n, v[:1024]) for n, v in fields][:25]
    # Discord refuses an embed over 6000 characters in total: drop the last fields until it fits.
    while fields and len(title) + len(desc) + sum(len(n) + len(v) for n, v in fields) > 5800:
        fields.pop()
    return {"title": title, "description": desc, "fields": fields}


class Reporter:
    def __init__(self, store: PulseStore):
        self.store = store

    def maybe_weekly(self, now: int) -> dict | None:
        local = datetime.fromtimestamp(now / 1000, LOCAL)
        if local.weekday() != 0 or local.hour < REPORT_HOUR:
            return None
        _, _, week = week_bounds(now)
        if self.store.db.one("SELECT 1 FROM reports WHERE week = ?", (week,)):
            return None
        return self.make(now)

    def make(self, now: int, replace: bool = False) -> dict:
        r = build(self.store, now)
        with self.store.db.write() as c:
            if replace:
                c.execute("DELETE FROM reports WHERE week = ?", (r["week"],))
            c.execute("INSERT OR IGNORE INTO reports (t, week, data) VALUES (?, ?, ?)", (now, r["week"], dumps(r)))
        return r

    def pending(self) -> list[dict]:
        return [{"id": row["id"], "week": row["week"], "data": json.loads(row["data"])}
                for row in self.store.db.query("SELECT * FROM reports WHERE posted IS NULL ORDER BY t")]

    def mark_posted(self, report_id: int, message_id: int | None) -> None:
        with self.store.db.write() as c:
            c.execute("UPDATE reports SET posted = ? WHERE id = ?", (message_id or 0, report_id))

    # ---------------------------------------------------------------- #pulse alerts: a player cannot log in
    def lockout_alerts(self, now: int) -> list[dict]:
        """Sure lockouts (pulse_stats.lockout_of) not posted yet, at most 2 days after the last try. Each lockout is
        posted once, keyed by its first failed try; a new lockout after a good login gets its own post."""
        out = []
        for r in ps.lockouts(self.store, now)["locked"]:
            if r["level"] != "sure" or now - r["last"] > 2 * DAY_MS:
                continue
            if self.store.db.one("SELECT 1 FROM auth_alerts WHERE uuid = ? AND since = ?", (r["uuid"], r["since"])):
                continue
            out.append(r)
        return out

    def mark_alert(self, uuid: str, since: int, message_id: int | None, now: int) -> None:
        with self.store.db.write() as c:
            c.execute("""INSERT OR IGNORE INTO auth_alerts (uuid, since, t, posted, message_id) VALUES (?,?,?,?,?)""",
                      (uuid, since, now, now, message_id))

    def solved_alerts(self) -> list[dict]:
        """Posted lockout alerts whose player logged in since (an ok try or a session after the first failed try)."""
        return [dict(r) for r in self.store.db.query(
            """SELECT a.uuid, a.since, a.message_id, MIN(e.t) AS back FROM auth_alerts a
               JOIN auth_events e ON e.uuid = a.uuid AND e.kind = 'ok' AND e.t > a.since
               WHERE a.resolved IS NULL GROUP BY a.uuid, a.since
               UNION SELECT a.uuid, a.since, a.message_id, p.last_seen AS back FROM auth_alerts a
               JOIN players p ON p.uuid = a.uuid AND p.last_seen > a.since
               WHERE a.resolved IS NULL""")]

    def mark_solved(self, uuid: str, since: int, now: int) -> None:
        with self.store.db.write() as c:
            c.execute("UPDATE auth_alerts SET resolved = ? WHERE uuid = ? AND since = ?", (now, uuid, since))

    def list(self, limit: int = 30) -> list[dict]:
        return [{"id": r["id"], "week": r["week"], "t": r["t"], "posted": r["posted"], "data": json.loads(r["data"])}
                for r in self.store.db.query("SELECT * FROM reports ORDER BY week DESC LIMIT ?", (limit,))]


def lockout_text(r: dict) -> str:
    """The #pulse line for a player who cannot log in."""
    tries = ", ".join(f"{n}× {label.lower()}" for _, label, n in r["kinds"])
    first = "" if r["known"] else " (nieuw account, nog nooit binnen geweest met Pulse)"
    return (f"🔑 **{r['name']}** raakt niet binnen{first}: {tries}"
            + (", klikte op *Wachtwoord vergeten?*" if r["forgot"] else "") + ".\n"
            + f"Help: `/authme changepassword {r['name']} <nieuw wachtwoord>` en laat het de speler weten "
            + "(e-mailherstel staat niet aan).")


def channel_id() -> int | None:
    v = os.environ.get("PULSE_CHANNEL_ID", "").strip()
    return int(v) if v.isdigit() else None
