import json
import math
import tempfile
import unittest
from pathlib import Path

import app
import clips
import engine
import review
import scheduler

STAFF = {"111": "MineBird3"}


def recording(n=400, fast_from=200):
    rec, x = [], 0.0
    for i in range(n):
        x += 0.9 if i >= fast_from else 0.2
        attack = 1 if i % 50 == 0 else 0
        rec.append([1000 + 50 * i, x, 64.0, 0.0, (i * 7) % 360, 0.0, 0.2, 0.0, 0.0, 1, attack, attack,
                    4.2 if attack else 0, 0, 0])
    return rec


def case_body(rec=None):
    rec = recording() if rec is None else rec
    return {"checkpoint": {"id": "survival-abcd1234-7", "server": "survival", "uuid": "u-1", "player": "Speedy",
                           "summary": {"flags": 9, "checks": {"Speed B": {"count": 9, "max_vl": 12, "punish_vl": 20,
                                                                          "category": "movement"}},
                                       "ping_avg": 40, "brand": "vanilla", "speed_ratio_max": 1.9},
                           "flags": [{"t": rec[300][0] if rec else 0, "check": "Speed B", "vl": 12}]},
            "answer": {"false_alarm": 0.05, "real_cheat": 0.93, "unsure": 0.02}, "recording": rec}


class ClipsTest(unittest.TestCase):
    def test_windows_and_pick_prefer_the_flagged_fast_part(self):
        rec = recording()
        ws = clips.windows(rec, [rec[300][0]])
        self.assertGreater(len(ws), 1)
        w = ws[clips.fallback_pick(ws)]
        self.assertTrue(w["start"] <= 300 < w["end"])
        self.assertIn("faster than sprinting", w["summary"])

    def test_setbacks_are_found_and_not_counted_as_speed(self):
        rec = recording(50, 100)
        rec[20][1] -= 6  # Vulcan pulled the player 6 blocks back (old recording without the column)
        marked = [row + [0] for row in recording(50, 100)]
        marked[30][15] = 1
        self.assertIn(20, clips.setbacks(rec))
        self.assertEqual(clips.speeds(rec)[20], 0.0)
        self.assertEqual(clips.setbacks(marked), [30])
        self.assertEqual(clips.stats(rec, [])["setbacks"], len(clips.setbacks(rec)))
        self.assertIn("pulled back", clips.describe(clips.stats(rec, [])))

    def test_yaw_delta_wraps(self):
        self.assertAlmostEqual(clips.yaw_delta(350, 10), 20)
        self.assertAlmostEqual(clips.yaw_delta(10, 350), -20)


class ReviewTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.store = app.Store(Path(self.dir.name))
        self.rendered = []

        def fake_render(rec, flags, caption, out):
            self.rendered.append((len(rec), caption))
            out.write_bytes(b"mp4")
            return out

        self.timelines = []

        def fake_timeline(flags, checks, caption, reason, out):
            self.timelines.append((len(flags), sorted(checks), reason))
            out.write_bytes(b"mp4")
            return out

        self.review = review.Review(self.store, scheduler.Scheduler(engine.FakeEngine(), idle=lambda: 100.0), fake_render,
                                    staff=dict(STAFF), ban_duration="30d", mem=lambda: 4000, timeline_fn=fake_timeline)
        self.decider = app.Decider(engine.FakeEngine(), self.store)
        self.decider.review = self.review

    def tearDown(self):
        self.dir.cleanup()

    def test_new_case_is_rendered_once(self):
        self.decider.escalate(case_body())
        # the same id again while the case is open is evidence for it, never a second post
        self.assertEqual(self.decider.escalate(case_body()).get("appended"), True)
        self.assertEqual(self.review.process_new(), 1)
        case = self.store.load_case("survival-abcd1234-7")
        self.assertEqual(case["status"], "rendered")
        self.assertEqual(case["clip"], "survival-abcd1234-7.mp4")
        self.assertLessEqual(self.rendered[0][0], clips.WINDOW_TICKS)
        self.assertIn("Speedy", self.rendered[0][1][0])
        self.assertEqual(self.review.process_new(), 0)

    def test_low_memory_postpones_rendering(self):
        self.review.mem = lambda: 100
        self.decider.escalate(case_body())
        self.assertEqual(self.review.process_new(), 0)
        self.assertEqual(self.store.load_case("survival-abcd1234-7")["status"], "new")

    def test_case_without_recording_gets_the_flag_timeline_video(self):
        self.decider.escalate(case_body(rec=[]))
        self.review.process_new()
        case = self.store.load_case("survival-abcd1234-7")
        self.assertEqual(case["status"], "rendered")
        self.assertEqual((case["clip"], case["clip_kind"]), ("survival-abcd1234-7.mp4", "timeline"))
        self.assertEqual(len(self.timelines), 1)
        self.assertIn("flag timeline", dict(review.embed_fields(case)["fields"])["Clip"])

    def test_failed_motion_clip_falls_back_to_the_timeline(self):
        def broken(*a):
            raise RuntimeError("ffmpeg died")
        self.review.render_fn = broken
        self.decider.escalate(case_body())
        self.review.process_new()
        case = self.store.load_case("survival-abcd1234-7")
        self.assertEqual((case["status"], case["clip_kind"]), ("rendered", "timeline"))
        self.assertIn("ffmpeg died", case["clip_error"])

    def test_backfill_gives_old_cases_a_video_and_marks_the_post(self):
        self.decider.escalate(case_body(rec=[]))
        case = self.store.load_case("survival-abcd1234-7")
        case.update(status="posted", message_id=42, clip_error="no recording")
        self.store.save_case("survival-abcd1234-7", case)
        self.assertEqual(self.review.backfill(), 1)
        case = self.store.load_case("survival-abcd1234-7")
        self.assertEqual((case["status"], case["clip_kind"]), ("posted", "timeline"))
        self.assertTrue(case["video_unposted"] and case["needs_update"])
        self.assertEqual(self.review.backfill(), 0)  # it has a video now

    def test_approve_queues_ban_in_staff_name_and_labels(self):
        self.decider.escalate(case_body())
        case = self.review.approve("survival-abcd1234-7", "111")
        self.assertEqual(case["status"], "approved")
        cmd = self.store.pop_commands("survival")[0]
        self.assertEqual((cmd["type"], cmd["player"], cmd["staff"], cmd["duration"]),
                         ("ban", "Speedy", "MineBird3", "30d"))
        self.assertIn("survival-abcd1234-7", cmd["reason"])
        labels = (Path(self.dir.name) / "labels.jsonl").read_text()
        self.assertIn('"label":"approved"', labels)
        # a second approve does not ban twice
        self.review.approve("survival-abcd1234-7", "111")
        self.assertEqual(self.store.pop_commands("survival"), [])
        # the plugin's result lands on the case
        self.assertEqual(self.review.command_result({"id": cmd["id"], "case": cmd["case"], "ok": True}),
                         "survival-abcd1234-7")
        case = self.store.load_case("survival-abcd1234-7")
        self.assertEqual(case["ban"]["state"], "done")
        self.assertTrue(case["needs_update"])
        self.assertIn("banned (30d)", review.embed_fields(case)["footer"])
        # a confirmed ban is queued for #punishments, in the style of the posts there
        post = self.store.pop_punishments()
        self.assertEqual(len(post), 1)
        self.assertIn("**Speedy** was banned by <@111> due to:\n\u2022 Cheating (staff review, case survival-abcd1234-7)", post[0]["text"])
        self.assertIn("Their punishment will expire <t:", post[0]["text"])

    def test_strangers_cannot_act(self):
        self.decider.escalate(case_body())
        for act in (self.review.approve, self.review.deny, self.review.more_info):
            with self.assertRaises(PermissionError):
                act("survival-abcd1234-7", "999")
        self.assertEqual(self.store.pop_commands("survival"), [])
        self.assertIn("refused", (Path(self.dir.name) / "review-log.jsonl").read_text())

    def test_a_reused_id_of_a_decided_case_is_a_new_case_not_dropped(self):
        self.decider.escalate(case_body())
        self.review.deny("survival-abcd1234-7", "111")
        out = self.decider.escalate(case_body())
        self.assertNotEqual(out["case"], "survival-abcd1234-7")
        self.assertTrue(out["case"].startswith("survival-abcd1234-7-r"))
        self.assertEqual(self.store.load_case(out["case"])["status"], "new")

    def test_follows_adds_evidence_to_the_open_case(self):
        self.decider.escalate(case_body())
        later = case_body()
        later["checkpoint"]["id"] = "survival-abcd1234-8"
        later["follows"] = "survival-abcd1234-7"
        self.assertEqual(self.decider.escalate(later), {"case": "survival-abcd1234-7", "appended": True})
        case = self.store.load_case("survival-abcd1234-7")
        self.assertEqual(case["evidence"][0]["id"], "survival-abcd1234-8")
        self.assertFalse(self.store.has_case("survival-abcd1234-8"))
        names = [k for k, _ in review.embed_fields(case)["fields"]]
        self.assertIn("More evidence", names)

    def test_threshold_case_holds_and_deny_releases(self):
        body = case_body()
        body["checkpoint"]["trip"] = {"score": 312, "threshold": 150, "window_seconds": 120}
        body["answer"] = {"false_alarm": 0, "real_cheat": 1.0, "unsure": 0, "model": "threshold"}
        body["hold"] = {"uuid": "u-1", "player": "Speedy", "case": "survival-abcd1234-7", "kinds": ["movement"],
                        "trip": True, "since": 1, "server": "survival", "active": True}
        self.decider.escalate(body)
        case = self.store.load_case("survival-abcd1234-7")
        self.assertEqual(case["hold"]["state"], "active")
        e = review.embed_fields(case)
        self.assertTrue(e["title"].startswith("AUTO threshold"))
        self.assertIn("model was skipped", dict(e["fields"])["Real cheat"])
        self.assertIn("ACTIVE", dict(e["fields"])["Hold"])
        self.assertIn("THRESHOLD 312", review.caption(case)[0])
        case = self.review.deny("survival-abcd1234-7", "111")
        cmd = self.store.pop_commands("survival")[0]
        self.assertEqual((cmd["type"], cmd["uuid"], cmd["staff"]), ("release", "u-1", "MineBird3"))
        self.assertEqual(case["hold"]["state"], "release_sent")
        self.review.command_result({"id": cmd["id"], "case": cmd["case"], "type": "release", "ok": True})
        self.assertEqual(self.store.load_case("survival-abcd1234-7")["hold"]["state"], "released")

    def test_evidence_with_a_new_hold_after_a_release_shows_it(self):
        body = case_body()
        body["hold"] = {"uuid": "u-1", "player": "Speedy", "kinds": ["combat"], "server": "survival", "active": True}
        self.decider.escalate(body)
        self.review.release_site("survival-abcd1234-7", "blowiek3008")
        later = case_body()
        later["checkpoint"]["id"] = "survival-abcd1234-9"
        later["follows"] = "survival-abcd1234-7"
        later["hold"] = {"uuid": "u-1", "player": "Speedy", "kinds": ["movement"], "server": "survival", "active": True}
        self.decider.escalate(later)
        case = self.store.load_case("survival-abcd1234-7")
        self.assertEqual((case["hold"]["state"], case["hold"]["kinds"]), ("active", ["movement"]))
        self.assertEqual(case["hold_history"][0]["state"], "release_sent")

    def test_site_release_without_deciding_and_reminder_after_a_day(self):
        body = case_body()
        body["hold"] = {"uuid": "u-1", "player": "Speedy", "kinds": ["combat"], "trip": False, "since": 1,
                        "server": "survival", "active": True}
        self.decider.escalate(body)
        self.assertEqual(self.review.remind_holds(), 1)
        self.assertEqual(self.review.remind_holds(), 0, "one reminder per case")
        self.assertIn("Speedy", self.store.pop_notices()[0]["text"])
        case = self.review.release_site("survival-abcd1234-7", "blowiek3008")
        self.assertEqual(case["status"], "new")
        self.assertEqual(self.store.pop_commands("survival")[0]["type"], "release")
        with self.assertRaises(ValueError):
            self.review.release_site("survival-abcd1234-7", "blowiek3008")

    def test_deny_labels_false_alarm_and_more_info_watches_closely(self):
        self.decider.escalate(case_body())
        self.review.more_info("survival-abcd1234-7", "111")
        cmd = self.store.pop_commands("survival")[0]
        self.assertEqual((cmd["type"], cmd["level"], cmd["uuid"]), ("level", "close", "u-1"))
        case = self.review.deny("survival-abcd1234-7", "111")
        self.assertEqual(case["status"], "denied")
        self.assertIn("false alarm", review.embed_fields(case)["footer"])
        self.assertEqual(self.store.staff_history("u-1"), {"approved": 0, "denied": 1})

    def test_site_ban_with_own_length_then_change_then_unban(self):
        self.decider.escalate(case_body())
        case = self.review.approve_site("survival-abcd1234-7", "blowiek3008", "7d")
        first = self.store.pop_commands("survival")[0]
        self.assertEqual((first["type"], first["duration"], first["staff"]), ("ban", "7d", "blowiek3008"))
        self.assertEqual(case["decided_via"], "site")
        self.review.command_result({"id": first["id"], "case": first["case"], "ok": True})
        case = self.review.change_ban_site("survival-abcd1234-7", "MineBird3", "permanent")
        change = self.store.pop_commands("survival")[0]
        self.assertEqual((change["type"], change["duration"], change["staff"]), ("ban", "permanent", "MineBird3"))
        self.assertEqual([b["duration"] for b in case["ban_history"]], ["7d"])
        self.assertEqual((case["ban"]["state"], case["ban"]["kind"]), ("sent", "change"))
        self.review.command_result({"id": change["id"], "case": change["case"], "ok": True})
        case = self.review.unban_site("survival-abcd1234-7", "MineBird3")
        unban = self.store.pop_commands("survival")[0]
        self.assertEqual((unban["type"], unban["player"], unban["staff"]), ("unban", "Speedy", "MineBird3"))
        self.assertNotIn("duration", unban)
        self.review.unban_site("survival-abcd1234-7", "MineBird3")  # pressing twice sends one unban
        self.assertEqual(self.store.pop_commands("survival"), [])
        self.review.command_result({"id": unban["id"], "case": unban["case"], "ok": True})
        case = self.store.load_case("survival-abcd1234-7")
        self.assertEqual((case["status"], case["ban"]["state"]), ("approved", "unbanned"))
        self.assertIn("unbanned by MineBird3", review.embed_fields(case)["footer"])
        log = (Path(self.dir.name) / "review-log.jsonl").read_text()
        self.assertIn('"action":"ban_change"', log)
        self.assertIn('"action":"unban"', log)

    def test_ban_changes_need_an_approved_case_and_a_valid_length(self):
        self.decider.escalate(case_body())
        with self.assertRaises(ValueError):
            self.review.unban_site("survival-abcd1234-7", "MineBird3")
        self.review.approve_site("survival-abcd1234-7", "MineBird3")
        for bad in ("", "30 days", "forever", "99999d"):
            with self.assertRaises(ValueError):
                self.review.change_ban_site("survival-abcd1234-7", "MineBird3", bad)
        with self.assertRaises(ValueError):
            self.review.approve_site("survival-abcd1234-7", "MineBird3", "soon")

    def test_bad_ban_duration_is_refused(self):
        with self.assertRaises(ValueError):
            review.Review(self.store, None, None, staff={}, ban_duration="30 days")


@unittest.skipUnless(__import__("importlib").util.find_spec("PIL"), "Pillow not installed")
class RenderTest(unittest.TestCase):
    def test_real_clip(self):
        import render
        rec = recording(240, 100)
        with tempfile.TemporaryDirectory() as d:
            out = render.render(rec, [rec[150][0]], ["Speedy on survival · real cheat 93%", "Speed B VL 12/20"],
                                Path(d) / "c.mp4")
            size = out.stat().st_size
            self.assertGreater(size, 10_000)
            self.assertLess(size, 8_000_000)
            render.Clip(rec, [rec[150][0]], ["a", "b"]).frame(150).save(Path(d) / "f.png")

    def test_timeline_video(self):
        import render
        flags = [{"t": 1000 + i * 700, "check": ("Speed B", "Flight C")[i % 2], "vl": i, "info": "x=1"}
                 for i in range(12)]
        checks = {"Speed B": {"count": 6, "max_vl": 11, "punish_vl": 20}, "Flight C": {"count": 6, "max_vl": 10, "punish_vl": 30}}
        with tempfile.TemporaryDirectory() as d:
            out = render.render_timeline(flags, checks, ["Speedy · real cheat 90%", "Speed B 11/20"], "no recording",
                                         Path(d) / "t.mp4")
            self.assertGreater(out.stat().st_size, 5_000)
            render.render_timeline([], checks, ["a"], "none", Path(d) / "e.mp4")  # summary only


if __name__ == "__main__":
    unittest.main()


class LagTest(unittest.TestCase):
    @staticmethod
    def walk(xs):
        return [[1000 + i * 50, x, 64, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0] for i, x in enumerate(xs)]

    def test_one_tick_freeze_with_double_step_is_smoothed(self):
        rec = self.walk([0, 0.3, 0.6, 0.6, 1.2, 1.5])
        out, raw = clips.smooth_lag(rec, max_steps=3)
        self.assertEqual(list(raw), [3])
        self.assertAlmostEqual(out[3][1], 0.9)
        self.assertEqual(rec[3][1], 0.6)  # the input is not changed

    def test_real_stop_and_setback_are_kept(self):
        stop = self.walk([0, 0.3, 0.6, 0.6, 0.6, 0.7])  # stands still, then a small first step
        self.assertEqual(clips.smooth_lag(stop)[1], {})
        sb = self.walk([0, 0.3, 0.6, 0.6, 1.2])
        sb[4][15] = 1
        self.assertEqual(clips.smooth_lag(sb)[1], {})
        long = self.walk([0, 0.3] + [0.3] * 20 + [6.6])
        self.assertEqual(clips.smooth_lag(long)[1], {})

    def test_replay_marks_long_freezes_as_bursts_and_offers_them_smoothed(self):
        import replay
        xs = [round(i * 0.3, 3) for i in range(10)] + [2.7] * 6 + [round(2.7 + 0.3 * k, 3) for k in range(7, 15)]
        rec = self.walk(xs)
        rec[5][0] += 9  # scheduler jitter
        d = replay.build("c", {"recording": rec, "checkpoint": {}})
        bursts = [e for e in d["events"] if e["type"] == "burst"]
        self.assertEqual([(b["tick"], b["ticks"]) for b in bursts], [(16, 7)])
        self.assertEqual(d["ticks"][12][1], 2.7)  # shown as the server saw it
        self.assertEqual(len(d["lag"]["smooth"]), 6)
        dts = [b[0] - a[0] for a, b in zip(d["ticks"], d["ticks"][1:])]
        self.assertLess(max(dts) - min(dts), 9)  # timestamps evened out
        self.assertEqual(clips.groups([1, 2, 3, 7, 9, 10]), [(1, 3), (7, 7), (9, 10)])
