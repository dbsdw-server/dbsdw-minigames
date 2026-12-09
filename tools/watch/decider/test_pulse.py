"""Tests for DbsdwPulse in the container: ingest, numbers, model job and weekly report."""
from __future__ import annotations

import json
import shutil
import tempfile
import unittest
import uuid as uuidlib
from datetime import datetime
from pathlib import Path

import engine as engines
import pulse_model as pm
import pulse_report as pr
import pulse_stats as ps
from pulse_store import DAY_MS, LOCAL, PulseError, PulseStore, day_of
from scheduler import Scheduler

# Wednesday 2026-12-09 12:00 local
NOW = int(datetime(2026, 12, 9, 12, 0, tzinfo=LOCAL).timestamp() * 1000)


def uid(n: int) -> str:
    return str(uuidlib.UUID(int=n))


class Clock:
    def __init__(self, t=NOW):
        self.t = t

    def __call__(self):
        return self.t


def session(n, player, start, minutes=60, final=True, server="survival", **extra):
    s = {"id": f"s{n}", "uuid": uid(player), "name": f"Player{player}", "server": server, "start": start,
         "end": start + minutes * 60000 if final else None, "final": final, "quit": "quit" if final else None,
         "active_s": minutes * 50, "afk_s": minutes * 10, "alone_s": 0, "ping_avg": 40, "ping_max": 90, "tps_min": 19.8,
         "counters": {"cmd:quests": 2, "stat:walk_cm": 100000 * minutes}, "moments": [], "social": {}, "snapshots": {}}
    s.update(extra)
    if s["end"] is not None and s["end"] > NOW:
        s["end"] = NOW  # a session that would end in the future ends now
    return s


class StoreTest(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())
        self.clock = Clock()
        self.store = PulseStore(self.dir / "pulse.db", self.clock)

    def tearDown(self):
        shutil.rmtree(self.dir)

    def test_partial_uploads_merge_and_a_final_session_is_frozen(self):
        start = NOW - 3600_000
        a = session(1, 1, start, final=False, counters={"cmd:quests": 1, "death": 1})
        self.assertEqual(self.store.ingest({"server": "survival", "sessions": [a]})["stored"], 1)
        b = session(1, 1, start, final=True, counters={"cmd:quests": 3, "cmd:home": 2, "death": 1})
        self.store.ingest({"server": "survival", "sessions": [b]})
        rows = {r["key"]: r["value"] for r in self.store.db.query("SELECT key, value FROM counters WHERE session = 's1'")}
        self.assertEqual(rows, {"cmd:quests": 3, "cmd:home": 2, "death": 1})
        late = session(1, 1, start, final=True, counters={"cmd:quests": 99})
        self.store.ingest({"server": "survival", "sessions": [late]})
        self.assertEqual(self.store.db.one("SELECT value FROM counters WHERE session='s1' AND key='cmd:quests'")["value"], 3)
        firsts = {r["key"] for r in self.store.db.query("SELECT key FROM firsts")}
        self.assertIn("cmd:home", firsts)
        self.assertIn("server:survival", firsts)

    def test_bad_sessions_are_skipped_and_named(self):
        bad = session(2, 2, NOW - 1000)
        bad["uuid"] = "nope"
        out = self.store.ingest({"server": "survival", "sessions": [bad, session(3, 3, NOW - 5000)]})
        self.assertEqual(out["stored"], 1)
        self.assertEqual(out["skipped"][0]["error"], "bad uuid")
        with self.assertRaises(PulseError):
            self.store.ingest({"server": "Survival!", "sessions": []})

    def test_another_players_session_id_cannot_be_overwritten(self):
        self.store.ingest({"server": "survival", "sessions": [session(1, 1, NOW - 9000, final=False)]})
        self.store.ingest({"server": "survival", "sessions": [session(1, 2, NOW - 9000, final=False, counters={"x:y": 5})]})
        self.assertEqual(self.store.db.one("SELECT uuid FROM sessions WHERE id='s1'")["uuid"], uid(1))
        self.assertIsNone(self.store.db.one("SELECT 1 FROM counters WHERE key='x:y'"))

    def test_welcome_back_once_per_break(self):
        self.store.ingest({"server": "survival", "sessions": [session(1, 1, NOW - 20 * DAY_MS)]})
        first = self.store.join({"uuid": uid(1)})
        self.assertTrue(first["welcome_back"])
        self.assertEqual(first["away_days"], 19)
        self.assertFalse(self.store.join({"uuid": uid(1)})["welcome_back"])
        self.assertEqual(self.store.label(uid(1), "outside_game", "welcome_back") > 0, True)
        with self.assertRaises(PulseError):
            self.store.label(uid(1), "made_up", "welcome_back")
        self.store.ingest({"server": "survival", "sessions": [session(2, 1, NOW - 2 * DAY_MS)]})
        self.assertFalse(self.store.join({"uuid": uid(1)})["welcome_back"])

    def test_optout_deletes_everything_and_refuses_new_data(self):
        friend = session(2, 2, NOW - 7200_000, social={uid(1): {"name": "Player1", "near_s": 600, "msgs": 2}})
        self.store.ingest({"server": "survival", "sessions": [session(1, 1, NOW - 7200_000), friend]})
        self.store.optout(uid(1), "Player1", True)
        self.assertEqual(self.store.db.one("SELECT COUNT(*) AS n FROM sessions WHERE uuid = ?", (uid(1),))["n"], 0)
        self.assertEqual(self.store.db.one("SELECT COUNT(*) AS n FROM social WHERE partner = ?", (uid(1),))["n"], 0)
        out = self.store.ingest({"server": "survival", "sessions": [session(3, 1, NOW - 100_000)]})
        self.assertEqual(out["optout"], 1)
        self.assertTrue(self.store.join({"uuid": uid(1)})["optout"])
        self.store.optout(uid(1), "Player1", False)
        self.assertEqual(self.store.ingest({"server": "survival", "sessions": [session(4, 1, NOW - 100_000)]})["stored"], 1)

    def test_purge_drops_old_sessions_then_old_players(self):
        self.store.ingest({"server": "survival", "sessions": [session(1, 1, NOW - 95 * DAY_MS)]})
        self.store.ingest({"server": "survival", "sessions": [session(2, 2, NOW - DAY_MS)]})
        self.assertEqual(self.store.purge()["sessions"], 1)
        self.assertIsNotNone(self.store.find_player("Player1"))
        self.clock.t = NOW + 400 * DAY_MS
        self.assertEqual(self.store.purge()["players"], 2)


class StatsTest(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())
        self.store = PulseStore(self.dir / "pulse.db", Clock(NOW + 10 * DAY_MS))
        # Player 1: plays daily for 40 days. Player 2: regular, stops 12 days ago. Player 3: new, 2 days.
        # Players 10-29: joined 60-40 days ago; the even ones used collections in week 1 and stayed.
        rows, n = [], 0
        for day in range(40):
            n += 1
            rows.append(session(n, 1, NOW - day * DAY_MS - 3 * 3600_000))
        for day in range(12, 40, 2):
            n += 1
            rows.append(session(n, 2, NOW - day * DAY_MS))
        for day in (0, 1):
            n += 1
            rows.append(session(n, 3, NOW - day * DAY_MS, minutes=8, counters={"cmdfail:unknown:spawn": 3}))
        for p in range(10, 30):
            first = NOW - (40 + p) * DAY_MS
            n += 1
            extra = {"counters": {"cmd:collections": 1}} if p % 2 == 0 else {}
            rows.append(session(n, p, first, **extra))
            if p % 2 == 0:
                for later in (2, 10, 30, 31):
                    n += 1
                    rows.append(session(n, p, first + later * DAY_MS))
        self.store.clock = Clock(NOW)
        for i in range(0, len(rows), 50):
            out = self.store.ingest({"server": "survival", "sessions": rows[i:i + 50]})
            self.assertEqual(out["skipped"], [])

    def tearDown(self):
        shutil.rmtree(self.dir)

    def test_status_rules(self):
        d = ps.Data(self.store, NOW, 90)
        self.assertEqual(d.status(uid(1))[0], "active")
        self.assertEqual(d.status(uid(2))[0], "stopped")
        self.assertEqual(d.status(uid(3))[0], "new")

    def test_status_cooling_and_back(self):
        today = day_of(NOW)
        cooling = {ps.add_days(today, -x) for x in (3, 15, 16, 17, 18, 20, 22)}
        self.assertEqual(ps.status_of(NOW - 60 * DAY_MS, cooling, NOW - 3 * DAY_MS, NOW)[0], "cooling_off")
        back = {ps.add_days(today, -x) for x in (1, 30, 31)}
        self.assertEqual(ps.status_of(NOW - 60 * DAY_MS, back, NOW - DAY_MS, NOW)[0], "back_after_break")

    def test_overview_and_features(self):
        ov = ps.overview(self.store, NOW)
        self.assertEqual(ov["today"], 2)  # players 1 and 3
        self.assertEqual(ov["new_week"], 1)
        self.assertEqual(len(ov["series"]), 30)
        self.assertEqual(len(ov["hours"]), 7 * 24)
        f = ps.features(self.store, NOW, 14)
        self.assertEqual(dict(f["failed"])["unknown:spawn"], 1)
        self.assertEqual(next(x for x in f["features"] if x["label"] == "Quests")["users"], 2)

    def test_predictors_find_collections(self):
        pr_ = ps.predictors(self.store, NOW)
        self.assertTrue(pr_["enough"])
        top = pr_["rows"][0]
        self.assertEqual(top["key"], "cmd:collections")
        self.assertEqual(top["did_rate"], 1.0)
        self.assertLess(top["not_rate"], 0.1)  # only player 1 stayed without it

    def test_funnel_and_cohorts(self):
        fun = ps.funnel(self.store, NOW, 120)
        self.assertEqual(fun["steps"][0]["passed"], fun["newcomers"])
        self.assertEqual(fun["steps"][6]["passed"], 12)  # 3rd session: the 10 even players plus players 1 and 2
        coh = ps.cohorts(self.store, NOW, 12)
        self.assertTrue(any(c["w1"]["eligible"] for c in coh))

    def test_churn_lists_the_regular_who_stopped(self):
        names = [x["name"] for x in ps.churn(self.store, NOW)]
        self.assertIn("Player2", names)
        self.assertNotIn("Player1", names)

    def test_player_and_card(self):
        p = ps.player(self.store, NOW, uid(1))
        self.assertEqual(p["status"], "active")
        self.assertEqual(len(p["per_day"]), 30)
        c = ps.card(self.store, NOW, "player1")
        self.assertEqual(c["name"], "Player1")
        self.assertIsNone(ps.card(self.store, NOW, "nobody"))


class ModelTest(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())
        self.store = PulseStore(self.dir / "pulse.db", Clock(NOW))
        rows = []
        for day in range(20, 40, 2):
            rows.append(session(day, 1, NOW - day * DAY_MS,
                                social={uid(2): {"name": "Player2", "near_s": 2400, "msgs": 4}}))
        last = NOW - 12 * DAY_MS
        rows.append(session(99, 1, last, minutes=30, quit="quit", moments=[
            {"t": last + 29 * 60000, "kind": "death_loss", "detail": "lava, 23 items", "last10": True},
            {"t": last + 30 * 60000, "kind": "rage_quit", "detail": "40 s after death", "last10": True}]))
        for day in range(25, 45, 2):
            rows.append(session(200 + day, 2, NOW - day * DAY_MS))
        self.store.ingest({"server": "survival", "sessions": rows})
        self.sched = Scheduler(engines.FakeEngine(), idle=lambda: 100.0)
        self.model = pm.PulseModel(self.store, self.sched, "fake-rules", self.dir, clock=Clock(NOW))

    def tearDown(self):
        shutil.rmtree(self.dir)

    def test_findings_explain_the_stop(self):
        d = ps.Data(self.store, NOW, 60)
        facts = pm.player_facts(self.store, d, uid(1), NOW)
        lines, rule = pm.findings(facts)
        self.assertEqual(facts["status"], "stopped")
        self.assertTrue(any("bad moment" in x for x in lines))
        self.assertTrue(any("main partner Player2 stopped" in x for x in lines), lines)
        self.assertGreaterEqual(rule["stop_reason"]["frustration"], 0.5)
        self.assertGreaterEqual(rule["stop_reason"]["friends_left"], 0.5)
        self.assertLessEqual(len(" ".join(pm.state_for(lines)["findings"])), pm.MAX_STATE_CHARS)

    def test_blend_keeps_floors_and_proportions(self):
        out = pm.blend({"a": 0.6, "b": 0.3, "c": 0.1}, {"c": 0.5})
        self.assertAlmostEqual(out["c"], 0.5)
        self.assertAlmostEqual(out["a"] / out["b"], 2.0)
        self.assertAlmostEqual(sum(out.values()), 1.0)
        self.assertAlmostEqual(sum(pm.blend({"a": 0.5, "b": 0.5}, {"a": 0.9, "b": 0.9}).values()), 1.0)
        self.assertEqual(pm.score_value({"0": 0, "1": 0, "2": 0, "3": 0, "4": 1}, 5), 1.0)

    def test_batch_stores_verdicts_and_cadence(self):
        out = self.model.batch()
        self.assertEqual(out["done"], 2)
        v = ps.latest_verdicts(self.store, 0)[uid(1)]
        self.assertEqual(v["status"], "stopped")
        self.assertIn("stop_reason", v["answers"])
        self.assertNotIn("risk_next_week", v["answers"])
        self.assertEqual(v["top"]["stop_reason"]["choice"] in ("frustration", "friends_left"), True)
        self.assertIsNotNone(self.store.db.one("SELECT next_check FROM players WHERE uuid = ?", (uid(1),))["next_check"])
        self.assertEqual(self.model.batch()["due"], 0)  # nothing due again right away

    def test_calendar(self):
        (self.dir / "pulse-calendar.json").write_text(json.dumps(
            [{"from": 20261207, "to": 20261218, "label": "the December exams"}]))
        self.assertEqual(pm.Calendar(self.dir / "pulse-calendar.json").at(day_of(NOW)), ["the December exams"])


class PlanTest(unittest.TestCase):
    """The values DbsdwPulse hands to the Plan plugin's "Pulse" tab."""

    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())
        self.store = PulseStore(self.dir / "pulse.db", Clock(NOW))
        rows = []
        for day in range(13, 33, 2):
            rows.append(session(day, 1, NOW - day * DAY_MS, counters={"cmd:quests": 2, "cmdfail:hme": 1},
                                social={uid(2): {"name": "Player2", "near_s": 2400, "msgs": 4}}))
        last = NOW - 12 * DAY_MS
        rows.append(session(99, 1, last, minutes=30, moments=[
            {"t": last + 29 * 60000, "kind": "death_loss", "detail": "lava, 23 items", "last10": True},
            {"t": last + 30 * 60000, "kind": "rage_quit", "detail": "40 s after death", "last10": True}]))
        for day in range(1, 20, 3):
            rows.append(session(200 + day, 2, NOW - day * DAY_MS, brand="fabric"))
        # Player 3 played last 10.25 days ago: still "active" yesterday, "stopped" (10+ days away) today.
        for day in range(10, 30, 4):
            rows.append(session(300 + day, 3, NOW - day * DAY_MS - 6 * 3600_000, minutes=30))
        self.store.ingest({"server": "survival", "sessions": rows})

    def tearDown(self):
        shutil.rmtree(self.dir)

    def test_player_values(self):
        import pulse_plan as pp
        v = pp.player(self.store, NOW, uid(1))
        self.assertTrue(v["found"])
        self.assertEqual(v["status"], "Gestopt")
        self.assertEqual(v["frustration_30"], 2)
        self.assertEqual(v["commands"], [["/quests", 20]])  # 9 sessions in the last 30 days and the last one
        self.assertEqual(v["failed"], [["/hme", 9]])
        self.assertEqual(v["friends"][0]["name"], "Player2")
        self.assertIsNone(v["checked"])  # no model verdict yet
        self.assertAlmostEqual(v["afk_share"], 10 / 60, places=2)
        self.assertEqual(pp.player(self.store, NOW, uid(2))["brand"], "fabric")
        self.assertEqual(pp.player(self.store, NOW, uid(9)), {"found": False})
        self.store.optout(uid(1), "Player1", True)
        self.assertEqual(pp.player(self.store, NOW, uid(1)), {"found": False})

    def test_values_fit_plans_cells(self):
        import pulse_plan as pp
        self.assertEqual(len(pp.clip("x" * 80)), 50)
        self.assertEqual(pp.clip("kort"), "kort")
        for label, _, _ in pp.server(self.store, NOW)["frustration"]:
            self.assertLessEqual(len(label), 50)

    def test_server_values(self):
        import pulse_plan as pp
        v = pp.server(self.store, NOW)
        self.assertEqual([x[0] for x in v["statuses"]], list(ps.STATUSES.values()))
        self.assertEqual(len(v["frustration"]), len(ps.FRUSTRATION))
        self.assertEqual(len(v["funnel"]), len(ps.FUNNEL))
        self.assertIn("Player1", [x["name"] for x in v["churn"]])
        self.assertIsNone(v["report_week"])

    def test_changed_lists_new_verdicts_and_status_moves(self):
        import pulse_plan as pp
        names = [x["name"] for x in pp.changed(self.store, NOW, NOW - DAY_MS)["players"]]
        self.assertEqual(names, ["Player3"])
        model = pm.PulseModel(self.store, Scheduler(engines.FakeEngine(), idle=lambda: 100.0), "fake-rules", self.dir,
                              clock=Clock(NOW))
        model.batch()
        names = [x["name"] for x in pp.changed(self.store, NOW + 1, NOW - 3600_000)["players"]]
        self.assertIn("Player1", names)
        self.assertIsNotNone(pp.player(self.store, NOW, uid(1))["checked"])


def auth(player, t, kind, registered=True, forgot=False, name=None):
    return {"uuid": uid(player), "name": name or f"Player{player}", "server": "survival", "t": t, "kind": kind,
            "registered": registered, "forgot": forgot}


class LockoutTest(unittest.TestCase):
    """The forgotten-password detector: AuthMe login attempts from DbsdwPulse's AuthWatch."""

    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())
        self.store = PulseStore(self.dir / "pulse.db", Clock(NOW))
        # Players 1-4 played survival before; 5 is a newcomer who never got in.
        self.store.ingest({"server": "survival", "sessions": [session(p * 10 + i, p, NOW - (12 + i) * DAY_MS)
                                                               for p in (1, 2, 3, 4) for i in range(4)]})
        h = 3600_000
        for a in [auth(1, NOW - 5 * h, "wrong_password"), auth(1, NOW - 4 * h, "wrong_password", forgot=True),
                  auth(2, NOW - 5 * DAY_MS, "wrong_password"), auth(2, NOW - 5 * DAY_MS + h, "closed"),
                  auth(3, NOW - 2 * DAY_MS, "wrong_password"), auth(3, NOW - 2 * DAY_MS + h, "ok"),
                  auth(4, NOW - h, "closed"),
                  auth(5, NOW - h, "register_cancel", registered=False), auth(5, NOW - h + 60_000, "closed", registered=False)]:
            self.assertEqual(self.store.auth(a)["stored"], 1)

    def tearDown(self):
        shutil.rmtree(self.dir)

    def test_bad_events_are_refused(self):
        for bad in [auth(1, NOW, "dance"), auth(1, NOW - 40 * DAY_MS, "ok"), dict(auth(1, NOW, "ok"), uuid="x")]:
            with self.assertRaises(PulseError):
                self.store.auth(bad)
        self.store.auth(auth(1, NOW - 5 * 3600_000, "wrong_password"))  # a repeat is stored once
        self.assertEqual(self.store.db.one("SELECT COUNT(*) AS n FROM auth_events WHERE uuid = ?", (uid(1),))["n"], 2)

    def test_lockouts(self):
        lk = ps.lockouts(self.store, NOW)
        by = {r["name"]: r for r in lk["locked"]}
        self.assertEqual(set(by), {"Player1", "Player2"})  # 3 got back in, 4 closed the screen once (noise)
        self.assertEqual((by["Player1"]["level"], by["Player1"]["forgot"], by["Player1"]["gave_up"]), ("sure", True, False))
        self.assertEqual((by["Player2"]["level"], by["Player2"]["gave_up"]), ("sure", True))
        self.assertEqual((lk["now_locked"], lk["gave_up"], lk["recovered_n"], lk["register_bounce_n"]), (1, 1, 1, 1))
        self.assertEqual(lk["recovered"][0]["name"], "Player3")
        # A real session after the failed tries ends the lockout.
        self.store.ingest({"server": "survival", "sessions": [session(900, 1, NOW - 3 * 3600_000, minutes=30)]})
        self.assertNotIn("Player1", {r["name"] for r in ps.lockouts(self.store, NOW)["locked"]})

    def test_player_page_card_list_and_model(self):
        self.assertEqual(ps.player(self.store, NOW, uid(1))["auth"]["lockout"]["wrong"], 2)
        self.assertEqual(ps.card(self.store, NOW, "Player1")["lockout"], ps.LEVELS["sure"])
        rows = ps.players(self.store, NOW, status="locked_out")["players"]
        self.assertEqual({r["name"] for r in rows}, {"Player1", "Player2"})
        d = ps.Data(self.store, NOW, 60)
        lines, rule = pm.findings(pm.player_facts(self.store, d, uid(2), NOW))
        self.assertTrue(lines[1].startswith("Cannot log in: 2 failed logins"), lines)
        self.assertGreaterEqual(rule["stop_reason"]["forgot_password"], 0.85)
        self.assertGreaterEqual(rule["suggestion"]["reset_password"], 0.9)
        model = pm.PulseModel(self.store, Scheduler(engines.FakeEngine(), idle=lambda: 100.0), "fake-rules", self.dir,
                              clock=Clock(NOW))
        model.batch()
        v = ps.latest_verdicts(self.store, 0)[uid(2)]
        self.assertEqual(v["top"]["stop_reason"]["choice"], "forgot_password")
        self.assertEqual(v["top"]["suggestion"]["choice"], "reset_password")
        self.assertEqual(model.batch()["due"], 0)
        self.store.auth(auth(2, NOW + 60_000, "wrong_password"))  # a new try makes the player due again
        self.assertIn(uid(2), model.due(ps.Data(self.store, NOW + 120_000, 60), NOW + 120_000))

    def test_alerts_once_then_solved(self):
        rep = pr.Reporter(self.store)
        due = rep.lockout_alerts(NOW)
        self.assertEqual([r["name"] for r in due], ["Player1"])  # Player2's last try is 5 days old
        self.assertIn("/authme changepassword Player1", pr.lockout_text(due[0]))
        rep.mark_alert(uid(1), due[0]["since"], 55, NOW)
        self.assertEqual(rep.lockout_alerts(NOW), [])
        self.assertEqual(rep.solved_alerts(), [])
        self.store.auth(auth(1, NOW - 60_000, "ok"))
        solved = rep.solved_alerts()
        self.assertEqual((solved[0]["message_id"], solved[0]["back"]), (55, NOW - 60_000))
        rep.mark_solved(uid(1), due[0]["since"], NOW)
        self.assertEqual(rep.solved_alerts(), [])

    def test_report_and_optout(self):
        r = pr.build(self.store, NOW)
        self.assertEqual(len(r["lockouts"]["locked"]), 2)
        fields = dict(pr.text_parts(r)["fields"])
        self.assertTrue(any(k.startswith("Raken niet binnen") for k in fields), fields.keys())
        self.store.optout(uid(1), "Player1", True)
        self.assertEqual(self.store.auth(auth(1, NOW, "wrong_password"))["stored"], 0)
        self.assertNotIn("Player1", {r["name"] for r in ps.lockouts(self.store, NOW)["locked"]})


class ReportTest(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())
        self.store = PulseStore(self.dir / "pulse.db", Clock(NOW))
        rows = [session(i, 1 + i % 5, NOW - (i % 20) * DAY_MS) for i in range(60)]
        self.store.ingest({"server": "survival", "sessions": rows})

    def tearDown(self):
        shutil.rmtree(self.dir)

    def test_week_bounds_and_text(self):
        start, end, week = pr.week_bounds(NOW)
        self.assertEqual(week, "2026-W49")
        self.assertEqual(end - start, 7 * DAY_MS)
        rep = pr.Reporter(self.store)
        self.assertIsNone(rep.maybe_weekly(NOW))  # Wednesday: not report day
        monday = int(datetime(2026, 12, 14, 9, 30, tzinfo=LOCAL).timestamp() * 1000)
        r = rep.maybe_weekly(monday)
        self.assertEqual(r["week"], "2026-W50")
        self.assertIsNone(rep.maybe_weekly(monday + 3600_000))
        parts = pr.text_parts(r)
        self.assertTrue(parts["title"].startswith("📈 Pulse"))
        self.assertLessEqual(len(parts["title"]) + len(parts["description"]) + sum(len(a) + len(b) for a, b in parts["fields"]), 5800)
        self.assertEqual(len(rep.pending()), 1)
        rep.mark_posted(rep.pending()[0]["id"], 123)
        self.assertEqual(rep.pending(), [])


if __name__ == "__main__":
    unittest.main()


class PulseWebTest(unittest.TestCase):
    """The Pulse part of the staff site: everything behind a login, labels for staff, the model run for admins."""

    @classmethod
    def setUpClass(cls):
        import threading
        import accounts as acc
        import archive as arch
        import web
        from app import Store
        from db import Database
        from test_site import WebTest
        cls.dir = Path(tempfile.mkdtemp())
        store = Store(cls.dir)
        db = Database(cls.dir / "site.db")
        cls.accounts = acc.Accounts(db, "http://localhost")
        cls.pulse = PulseStore(cls.dir / "pulse.db", Clock(NOW))
        cls.pulse.ingest({"server": "survival", "sessions": [session(i, 1 + i % 3, NOW - i * DAY_MS) for i in range(20)]})
        cls.model = pm.PulseModel(cls.pulse, Scheduler(engines.FakeEngine(), idle=lambda: 100.0), "fake-rules", cls.dir)
        cls.model.batch()
        site = web.Site(store, arch.Archive(db), cls.accounts, None, insecure=True, trust_proxy=True, pulse=cls.pulse,
                        pulse_model=cls.model, pulse_report=pr.Reporter(cls.pulse))
        cls.server = web.Server(("127.0.0.1", 0), web.make_handler(site))
        cls.port = cls.server.server_address[1]
        threading.Thread(target=cls.server.serve_forever, daemon=True).start()
        for name, role in (("Viewer1", "viewer"), ("Staff1", "staff"), ("Admin1", "admin")):
            link = cls.accounts.add(name, role, "console")["link"]
            cls.accounts.finish_setup(link.rsplit("/", 1)[1], "long enough password")
        cls.req, cls.login = WebTest.req, WebTest.login

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        shutil.rmtree(cls.dir)

    def test_pages_need_a_login_and_every_role_can_read(self):
        r, _ = self.req("GET", "/pulse")
        self.assertEqual(r.status, 303)
        r, _ = self.req("GET", "/api/pulse/overview")
        self.assertEqual(r.status, 401)
        cookie, _ = self.login("Viewer1")
        for path in ("/api/pulse/overview", "/api/pulse/players", f"/api/pulse/players/{uid(1)}", "/api/pulse/insights",
                     "/api/pulse/reports"):
            r, data = self.req("GET", path, cookie=cookie)
            self.assertEqual(r.status, 200, path)
        r, _ = self.req("GET", "/pulse/players/" + uid(1), cookie=cookie)
        self.assertEqual(r.status, 200)

    def test_labels_are_for_staff_and_the_run_for_admins(self):
        cookie, csrf = self.login("Viewer1")
        body = {"field": "stop_reason", "value": "frustration"}
        r, _ = self.req("POST", f"/api/pulse/players/{uid(1)}/label", body, {"X-CSRF": csrf}, cookie)
        self.assertEqual(r.status, 403)
        cookie, csrf = self.login("Staff1")
        r, _ = self.req("POST", f"/api/pulse/players/{uid(1)}/label", body, {"X-CSRF": csrf}, cookie)
        self.assertEqual(r.status, 200)
        r, _ = self.req("POST", f"/api/pulse/players/{uid(1)}/label", {"field": "stop_reason", "value": "nope"},
                        {"X-CSRF": csrf}, cookie)
        self.assertEqual(r.status, 400)
        r, _ = self.req("POST", "/api/pulse/run", {}, {"X-CSRF": csrf}, cookie)
        self.assertEqual(r.status, 403)
        cookie, csrf = self.login("Admin1")
        r, _ = self.req("POST", "/api/pulse/run", {}, {"X-CSRF": csrf}, cookie)
        self.assertEqual(r.status, 200)
        r, _ = self.req("POST", "/api/pulse/reports/rebuild", {}, {"X-CSRF": csrf}, cookie)
        self.assertEqual(r.status, 200)
        r, data = self.req("GET", "/api/pulse/reports", cookie=cookie)
        self.assertEqual(len(json.loads(data)["reports"]), 1)
