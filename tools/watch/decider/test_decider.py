import json
import tempfile
import threading
import time
import unittest
import urllib.error
import urllib.request
from http.server import ThreadingHTTPServer
from pathlib import Path

import app
import engine
import prompt
import scheduler

TOKEN = "t" * 20

CHECKPOINT = {
    "id": "survival-12345678-3", "server": "survival", "uuid": "12345678-aaaa-bbbb-cccc-000000000000",
    "player": "Steve", "time": 1, "level": "normal",
    "summary": {"flags": 8, "checks": {"Jump A": {"count": 8, "max_vl": 4, "punish_vl": 20}},
                "excuses": {"ice": 8}, "speed_ratio_max": 0.9, "brand": "fabric"},
    "flags": [{"check": "Jump A", "vl": 4, "speed": 0.5, "situation": "ice", "info": "x" * 200}],
}


class PromptTest(unittest.TestCase):
    def test_fabric_is_no_excuse_for_step_bursts(self):
        summary = {"flags": 8, "brand": "fabric", "rates": {"last_minute": 8},
                   "checks": {"jump A": {"count": 3, "max_vl": 3, "punish_vl": 25, "category": "movement"},
                              "step C": {"count": 5, "max_vl": 5, "punish_vl": 15, "category": "movement"}}}
        lines, strong, weak = prompt.findings(summary, None)
        self.assertFalse(any("KNOWN FALSE ALARM" in l for l in lines), lines)
        self.assertGreaterEqual(strong, 2, lines)

    def test_air_place_is_strong_even_at_low_vl(self):
        summary = {"flags": 2, "brand": "fabric", "rates": {"last_minute": 2},
                   "checks": {"airplace A": {"count": 2, "max_vl": 2, "punish_vl": 10, "category": "player"}}}
        lines, strong, weak = prompt.findings(summary, None)
        self.assertEqual(strong, 1, lines)
        self.assertFalse(any(l.startswith("WEAK: airplace") for l in lines), lines)

    def test_low_jump_flags_on_fabric_stay_a_known_false_alarm(self):
        summary = {"flags": 3, "brand": "fabric", "rates": {"last_minute": 3},
                   "checks": {"jump A": {"count": 3, "max_vl": 3, "punish_vl": 25, "category": "movement"}}}
        lines, strong, weak = prompt.findings(summary, None)
        self.assertTrue(any("KNOWN FALSE ALARM" in l for l in lines), lines)
        self.assertEqual(strong, 0)

    def test_state_keeps_summary_and_short_flags(self):
        s = prompt.state(CHECKPOINT, {"approved": 0, "denied": 2})
        self.assertEqual(s["player"]["brand"], "fabric")
        self.assertEqual(s["player"]["staff_history"]["denied"], 2)
        self.assertEqual(s["player"]["watch_level"], "normal")
        self.assertIn("[ice]", s["recent_flags"][0])
        self.assertLess(len(s["recent_flags"][0]), 120)

    def test_compact_state_keeps_findings_and_shrinks(self):
        cp = dict(CHECKPOINT)
        cp["summary"] = dict(CHECKPOINT["summary"], checks={f"check{i} A": {"count": i, "max_vl": i, "punish_vl": 20}
                                                            for i in range(12)})
        full = json.dumps(prompt.state(cp))
        small = prompt.state(cp, compact=3)
        self.assertLess(len(json.dumps(small)), len(full))
        self.assertTrue(small["findings"])
        self.assertLessEqual(len(small["player"]["checks"]), 2)
        self.assertEqual(small["recent_flags"], [])

    def test_clip_question_numbers_windows(self):
        q = prompt.clip_question([{"summary": "a"}, {"summary": "b"}])
        self.assertEqual(list(q["criteria"]), ["1", "2"])


class FloorTest(unittest.TestCase):
    def test_clear_cheat_is_watched_closely_even_if_next_check_is_flat(self):
        n = app.floor_next_check({"false_alarm": 0.16, "real_cheat": 0.71, "unsure": 0.13},
                                 {"rest": 0.300, "normal": 0.123, "alert": 0.279, "close": 0.299})
        self.assertEqual(max(n, key=n.get), "close")
        self.assertAlmostEqual(sum(n.values()), 1.0)

    def test_false_alarm_keeps_the_model_choice(self):
        nc = {"rest": 0.4, "normal": 0.3, "alert": 0.2, "close": 0.1}
        out = app.floor_next_check({"false_alarm": 0.7, "real_cheat": 0.1, "unsure": 0.2}, nc)
        for k, v in nc.items():
            self.assertAlmostEqual(out[k], v)

    def test_real_cheat_on_top_goes_at_least_to_alert(self):
        n = app.floor_next_check({"false_alarm": 0.37, "real_cheat": 0.39, "unsure": 0.24},
                                 {"rest": 0.6, "normal": 0.2, "alert": 0.1, "close": 0.1})
        self.assertEqual(max(n, key=n.get), "alert")

    def test_unsure_goes_at_least_to_alert(self):
        n = app.floor_next_check({"false_alarm": 0.2, "real_cheat": 0.2, "unsure": 0.6},
                                 {"rest": 0.7, "normal": 0.3, "alert": 0.0, "close": 0.0})
        self.assertEqual(max(n, key=n.get), "alert")


class FakeEngineTest(unittest.TestCase):
    def test_excused_flags_are_false_alarms(self):
        out = engine.FakeEngine().decide(prompt.state(CHECKPOINT),
                                         {"verdict": prompt.VERDICT, "next_check": prompt.NEXT_CHECK})
        v = out["verdict"]
        self.assertAlmostEqual(sum(v.values()), 1.0)
        self.assertGreater(v["false_alarm"], v["real_cheat"])
        self.assertEqual(max(out["next_check"], key=out["next_check"].get), "rest")


class ServerTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.store = app.Store(Path(self.dir.name))
        self.decider = decider = app.Decider(engine.FakeEngine(), self.store)
        self.httpd = ThreadingHTTPServer(("127.0.0.1", 0), app.make_handler(decider, TOKEN))
        threading.Thread(target=self.httpd.serve_forever, daemon=True).start()
        self.base = f"http://127.0.0.1:{self.httpd.server_address[1]}"

    def tearDown(self):
        self.httpd.shutdown()
        self.dir.cleanup()

    def call(self, path, body=None, token=TOKEN):
        data = json.dumps(body).encode() if body is not None else None
        req = urllib.request.Request(self.base + path, data=data, method="POST" if data else "GET")
        if token:
            req.add_header("Authorization", f"Bearer {token}")
        req.add_header("Content-Type", "application/json")
        with urllib.request.urlopen(req) as r:
            return json.loads(r.read())

    def test_health_needs_no_token(self):
        self.assertTrue(self.call("/health", token=None)["ok"])

    def test_pulse_plan_routes(self):
        from pulse_store import PulseStore
        self.decider.pulse = PulseStore(self.store.root / "pulse.db")
        self.assertEqual(self.call("/pulse/plan/player?uuid=00000000-0000-0000-0000-000000000009"), {"found": False})
        self.assertIn("statuses", self.call("/pulse/plan/server"))
        self.assertEqual(self.call("/pulse/plan/changed?since=0")["players"], [])
        for bad in ("/pulse/plan/player?uuid=x", "/pulse/plan/changed?since=-1", "/pulse/plan/nope"):
            with self.assertRaises(urllib.error.HTTPError) as e:
                self.call(bad)
            self.assertIn(e.exception.code, (400, 404), bad)
        with self.assertRaises(urllib.error.HTTPError) as e:
            self.call("/pulse/plan/server", token="nope")
        self.assertEqual(e.exception.code, 401)

    def test_wrong_token_is_refused(self):
        with self.assertRaises(urllib.error.HTTPError) as e:
            self.call("/checkpoint", CHECKPOINT, token="nope")
        self.assertEqual(e.exception.code, 401)

    def test_checkpoint_answer_and_log(self):
        a = self.call("/checkpoint", CHECKPOINT)
        self.assertEqual(set(a["verdict"]), {"false_alarm", "real_cheat", "unsure"})
        self.assertEqual(set(a["next_check"]), {"rest", "normal", "alert", "close"})
        self.assertTrue((Path(self.dir.name) / "decisions.jsonl").read_text().strip())

    def test_escalate_stores_case_and_rejects_bad_ids(self):
        self.assertEqual(self.call("/escalate", {"checkpoint": CHECKPOINT})["case"], CHECKPOINT["id"])
        self.assertTrue((Path(self.dir.name) / "cases" / "survival-12345678-3.json").exists())
        with self.assertRaises(urllib.error.HTTPError) as e:
            self.call("/escalate", {"checkpoint": {"id": "../../etc/passwd"}})
        self.assertEqual(e.exception.code, 400)

    def test_commands_are_handed_out_once(self):
        self.store.push_command("survival", {"type": "level", "uuid": "u", "level": "close"})
        self.assertEqual(len(self.call("/commands?server=survival")), 1)
        self.assertEqual(self.call("/commands?server=survival"), [])

    def test_generic_decide_for_other_plugins(self):
        a = self.call("/v1/decide", {
            "client": "DbsdwQuests", "priority": "low", "state": {"player": "Steve", "quests_done": 3},
            "questions": {
                "stay": {"type": "noul", "instructions": "Will this player come back tomorrow?"},
                "mood": {"type": "score", "instructions": "How happy?", "criteria": ["sad", "ok", "happy"]},
                "next": {"type": "choice", "instructions": "Which quest next?",
                         "criteria": {"fishing": None, "mining": "deep caves"}},
            }})
        self.assertEqual(set(a["answers"]), {"stay", "mood", "next"})
        self.assertIn(a["answers"]["next"]["choice"], {"fishing", "mining"})
        self.assertAlmostEqual(sum(a["answers"]["mood"]["probabilities"].values()), 1.0)
        self.assertIn("DbsdwQuests", (Path(self.dir.name) / "calls.jsonl").read_text())

    def test_generic_decide_rejects_bad_requests(self):
        bad = [
            {"client": "x", "state": "s", "questions": {}},
            {"client": "x", "state": "s" * 3500, "questions": {"q": {"type": "noul", "instructions": "?"}}},
            {"client": "x", "state": "s", "priority": "checkpoint",
             "questions": {"q": {"type": "noul", "instructions": "?"}}},
            {"client": "x", "state": "s", "questions": {"q": {"type": "box", "instructions": "?"}}},
            {"client": "x", "state": "s", "questions": {"q": {"type": "choice", "instructions": "?",
                                                              "criteria": {"only": None}}}},
            {"client": "../x", "state": "s", "questions": {"q": {"type": "noul", "instructions": "?"}}},
        ]
        for body in bad:
            with self.assertRaises(urllib.error.HTTPError) as e:
                self.call("/v1/decide", body)
            self.assertEqual(e.exception.code, 400, body)

    def test_staff_history_counts_labels(self):
        self.store.append("labels.jsonl", {"uuid": CHECKPOINT["uuid"], "label": "denied"})
        self.assertEqual(self.store.staff_history(CHECKPOINT["uuid"]), {"approved": 0, "denied": 1})


class SchedulerTest(unittest.TestCase):
    def test_busy_cpu_makes_checks_wait_and_warns_once(self):
        readings = iter([5, 5, 5, 5, 5, 60])  # busy for a while, then calm
        notices = []
        clock = {"t": 0.0}
        real = time.monotonic
        scheduler.time.monotonic = lambda: clock["t"]
        try:
            class E:
                name = "e"

                def decide(self, state, questions):
                    return {"ok": {"x": 1.0}}

            def fake_sleep(s):
                clock["t"] += s

            s = scheduler.Scheduler(E(), idle=lambda: next(readings), notify=lambda k, i: notices.append((k, i)),
                                    sleep=fake_sleep)
            self.assertEqual(s.decide("st", {}, "checkpoint"), {"ok": {"x": 1.0}})
        finally:
            scheduler.time.monotonic = real
        self.assertEqual([k for k, _ in notices], ["busy", "resumed"])
        self.assertEqual(notices[0][1]["cpu_used"], 95)

    def test_store_notices_are_handed_out_once(self):
        with tempfile.TemporaryDirectory() as d:
            store = app.Store(Path(d))
            store.push_notice("hello")
            self.assertEqual([n["text"] for n in store.pop_notices()], ["hello"])
            self.assertEqual(store.pop_notices(), [])

    def test_checkpoints_jump_the_queue(self):
        order = []
        gate = threading.Event()

        class Slow:
            name = "slow"

            def decide(self, state, questions):
                if state == "first":
                    gate.wait(5)
                order.append(state)
                return {}

        s = scheduler.Scheduler(Slow(), idle=lambda: 100.0)
        threads = [threading.Thread(target=s.decide, args=("first", {}, "low"))]
        threads[0].start()
        time.sleep(0.1)  # "first" is running and blocks the engine
        for name, prio in (("batch", "low"), ("plugin", "normal"), ("cp", "checkpoint")):
            t = threading.Thread(target=s.decide, args=(name, {}, prio))
            t.start()
            threads.append(t)
            time.sleep(0.05)
        gate.set()
        for t in threads:
            t.join(5)
        self.assertEqual(order, ["first", "cp", "plugin", "batch"])

    def test_full_queue_is_refused(self):
        class Never:
            name = "never"

            def decide(self, state, questions):
                time.sleep(10)

        s = scheduler.Scheduler(Never(), idle=lambda: 100.0)
        old = scheduler.QUEUE_CAP[1]
        scheduler.QUEUE_CAP[1] = 0
        try:
            with self.assertRaises(scheduler.Busy):
                s.decide("x", {}, "normal")
        finally:
            scheduler.QUEUE_CAP[1] = old


if __name__ == "__main__":
    unittest.main()
