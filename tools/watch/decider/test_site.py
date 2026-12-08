"""Tests for the flag archive, the accounts and the cheats.dbsdw.com website (run: python -m unittest test_site)."""
from __future__ import annotations

import http.client
import json
import shutil
import tempfile
import threading
import time
import unittest
import uuid as uuidlib
from pathlib import Path
from urllib.parse import urlencode

import accounts as acc
import archive as arch
import replay
import web
from avatars import Avatars
from app import Store
from db import Database

U1 = "11111111-2222-3333-4444-555555555555"


def flag(t, check="Speed B", **kw):
    return dict({"t": t, "uuid": U1, "player": "Steve", "check": check, "category": "movement", "vl": 3,
                 "max_vl": 20, "info": "speed=1.2", "ping": 40, "situation": ["ice"], "speed": 1.2,
                 "max_speed": 0.62, "ground": True, "x": 10.5, "y": 64, "z": -3, "world": "world"}, **kw)


class ArchiveTest(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())
        self.db = Database(self.dir / "site.db")
        self.a = arch.Archive(self.db)

    def tearDown(self):
        shutil.rmtree(self.dir)

    def test_ingest_cleans_and_counts(self):
        now = arch.now_ms()
        r = self.a.add({"server": "survival", "flags": [flag(now), flag(now + 1, "Jump A"), {"t": "x"},
                                                         flag(now + 2, player="bad name!")]})
        self.assertEqual(r, {"stored": 2, "skipped": 2})
        p = self.a.players()["players"][0]
        self.assertEqual((p["name"], p["flags"]), ("Steve", 2))

    def test_duplicates_are_ignored(self):
        now = arch.now_ms()
        self.a.add({"server": "survival", "flags": [flag(now)]})
        r = self.a.add({"server": "survival", "flags": [flag(now)]})
        self.assertEqual(r["stored"], 0)
        self.assertEqual(self.a.players()["players"][0]["flags"], 1)

    def test_bad_batches_are_refused(self):
        for bad in ({"server": "x y", "flags": []}, {"server": "s", "flags": "no"}, []):
            with self.assertRaises(ValueError):
                self.a.add(bad)

    def test_filters_and_paging(self):
        now = arch.now_ms()
        self.a.add({"server": "survival", "flags": [flag(now + i, "Speed B" if i % 2 else "Fly A") for i in range(30)]})
        page = self.a.flags(check="Fly A", limit=10)
        self.assertEqual(len(page["flags"]), 10)
        self.assertTrue(all(f["check"] == "Fly A" for f in page["flags"]))
        rest = self.a.flags(check="Fly A", before_id=page["next"], limit=10)
        self.assertEqual(len(rest["flags"]), 5)
        self.assertIsNone(rest["next"])
        self.assertEqual(len(self.a.flags(player="steve", situation="ice")["flags"]), 30)
        self.assertEqual(self.a.flags(situation="ic")["flags"], [])  # whole words only

    def test_overview_and_player(self):
        now = arch.now_ms()
        self.a.add({"server": "survival", "flags": [flag(now - 1000), flag(now - 2000, "KillAura A", category="combat")]})
        o = self.a.overview(now)
        self.assertEqual(o["totals"]["day"], 2)
        self.assertEqual(len(o["hours"]), 7 * 24 + 1)
        self.assertEqual(sum(h[3] for h in o["hours"]), 1)
        p = self.a.player(U1)
        self.assertEqual({c["name"] for c in p["checks"]}, {"Speed B", "KillAura A"})
        self.assertEqual(p["client"]["ping"], 40)
        self.assertIsNone(self.a.player("00000000-0000-0000-0000-000000000000"))

    def test_import_from_cases_runs_once(self):
        store = Store(self.dir / "data")
        store.save_case("survival-x-1", {"checkpoint": {"id": "survival-x-1", "server": "survival", "uuid": U1,
                                                         "player": "Steve", "flags": [{"t": 5, "check": "Fly A", "vl": 2,
                                                                                       "situation": "knockback, ice"}]}})
        self.assertEqual(self.a.import_cases(store), 1)
        self.assertEqual(self.a.import_cases(store), 0)
        f = self.a.flags()["flags"][0]
        self.assertEqual(f["situation"], ["ice", "knockback"])
        self.assertEqual(f["source"], "case")


class AccountsTest(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())
        self.acc = acc.Accounts(Database(self.dir / "site.db"), "https://cheats.test")

    def tearDown(self):
        shutil.rmtree(self.dir)

    def token(self, link):
        return link.rsplit("/", 1)[1]

    def test_add_setup_login(self):
        r = self.acc.add("MineBird3", "admin", "console:CONSOLE")
        self.assertTrue(r["link"].startswith("https://cheats.test/setup/"))
        self.assertIsNone(self.acc.verify("MineBird3", "whatever"))
        with self.assertRaises(acc.AccountError):
            self.acc.finish_setup(self.token(r["link"]), "short")
        self.acc.finish_setup(self.token(r["link"]), "a good long password")
        self.assertIsNotNone(self.acc.verify("minebird3", "a good long password"))
        self.assertIsNone(self.acc.verify("MineBird3", "wrong password!!"))
        with self.assertRaises(acc.AccountError):  # one use
            self.acc.finish_setup(self.token(r["link"]), "another long password")

    def test_expired_setup(self):
        r = self.acc.add("Alex_1", "staff", "console")
        with self.acc.db.write() as c:
            c.execute("UPDATE users SET setup_expires = 1")
        self.assertIsNone(self.acc.setup_user(self.token(r["link"])))

    def test_names_roles_and_last_admin(self):
        with self.assertRaises(acc.AccountError):
            self.acc.add("no", "staff", "x")
        with self.assertRaises(acc.AccountError):
            self.acc.add("Valid_Name", "god", "x")
        self.acc.add("Boss", "admin", "console")
        with self.assertRaises(acc.AccountError):
            self.acc.set_role("Boss", "viewer", "site:Boss")
        with self.assertRaises(acc.AccountError):
            self.acc.remove("Boss", "site:Boss")
        self.acc.remove("Boss", "console:CONSOLE")

    def test_sessions_and_reset(self):
        r = self.acc.add("Steve", "staff", "console")
        self.acc.finish_setup(self.token(r["link"]), "correct horse battery")
        sid, csrf = self.acc.create_session("Steve", "1.2.3.4", "ua")
        s = self.acc.session(sid)
        self.assertEqual((s["user"], s["role"], s["csrf"]), ("Steve", "staff", csrf))
        self.assertIsNone(self.acc.session("nope"))
        self.acc.reset("Steve", "console")
        self.assertIsNone(self.acc.session(sid), "reset logs every session out")

    def test_command_api(self):
        r = self.acc.command({"action": "add", "user": "Steve", "role": "viewer", "by": "CONSOLE"})
        self.assertIn("link", r)
        listed = self.acc.command({"action": "list", "by": "CONSOLE"})
        self.assertEqual(listed["users"], ["Steve (viewer, setup open)"])
        self.assertEqual(self.acc.audit_log()[0]["user"], "console:CONSOLE")

    def test_limiter(self):
        lim = acc.Limiter(limit=3, window=60)
        for _ in range(3):
            self.assertEqual(lim.blocked("ip:1"), 0)
            lim.fail("ip:1")
        self.assertGreater(lim.blocked("ip:1"), 0)
        lim.clear("ip:1")
        self.assertEqual(lim.blocked("ip:1"), 0)


class FakeReview:
    ban_duration = "30d"

    def __init__(self, store):
        self.store = store
        self.calls = []

    def approve_site(self, case_id, user):
        self.calls.append(("approve", case_id, user))
        case = self.store.load_case(case_id)
        case.update(status="approved", decided_by=user, decided_via="site")
        self.store.save_case(case_id, case)
        return case

    deny_site = more_info_site = approve_site

    def unban_site(self, case_id, user):
        self.calls.append(("unban", case_id, user))
        return self.store.load_case(case_id)

    def change_ban_site(self, case_id, user, duration):
        if duration != "7d":
            raise ValueError("Bantijd: ...")
        self.calls.append(("ban-length", case_id, user, duration))
        return self.store.load_case(case_id)


class WebTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.dir = Path(tempfile.mkdtemp())
        cls.store = Store(cls.dir)
        rec = [[1000 + i * 50, i * 0.3, 64 + (i > 10) * 2, 0, 0, 0, 0, 0, 0, 1, 0, int(i == 5), 0.5, 0.2, 2.9, int(i == 12)]
               for i in range(40)]
        cls.store.save_case("survival-abc-1", {
            "checkpoint": {"id": "survival-abc-1", "server": "survival", "uuid": U1, "player": "Steve", "time": 2000,
                           "summary": {"checks": {"Fly A": {"count": 3, "max_vl": 5, "punish_vl": 20}}},
                           "flags": [{"t": 1300, "check": "Fly A", "vl": 3}]},
            "answer": {"real_cheat": 0.9, "false_alarm": 0.05, "unsure": 0.05}, "recording": rec, "status": "posted",
            "clip": "survival-abc-1.mp4", "window": {"start": 0, "end": 40}})
        (cls.dir / "cases" / "survival-abc-1.mp4").write_bytes(bytes(range(256)) * 4)
        db = Database(cls.dir / "site.db")
        cls.archive = arch.Archive(db)
        cls.accounts = acc.Accounts(db, "http://localhost")
        cls.review = FakeReview(cls.store)
        cls.fetched = []
        cls.site = web.Site(cls.store, cls.archive, cls.accounts, cls.review, insecure=True, trust_proxy=True,
                            avatars=Avatars(cls.dir / "avatars", fetch=lambda u: cls.fetched.append(u) or (b"\x89PNG\r\n\x1a\nfake")))
        cls.archive.add({"server": "survival", "flags": [flag(arch.now_ms() - i * 1000) for i in range(5)]})
        cls.server = web.Server(("127.0.0.1", 0), web.make_handler(cls.site))
        cls.port = cls.server.server_address[1]
        threading.Thread(target=cls.server.serve_forever, daemon=True).start()
        for name, role in (("Viewer1", "viewer"), ("Staff1", "staff"), ("Admin1", "admin")):
            link = cls.accounts.add(name, role, "console")["link"]
            cls.accounts.finish_setup(link.rsplit("/", 1)[1], "long enough password")

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        shutil.rmtree(cls.dir)

    def req(self, method, path, body=None, headers=None, cookie=None):
        c = http.client.HTTPConnection("127.0.0.1", self.port, timeout=10)
        hd = dict(headers or {})
        if cookie:
            hd["Cookie"] = cookie
        if isinstance(body, dict):
            body = json.dumps(body)
            hd.setdefault("Content-Type", "application/json")
        c.request(method, path, body=body, headers=hd)
        r = c.getresponse()
        data = r.read()
        c.close()
        return r, data

    def login(self, user, ip="10.0.0.9", pw="long enough password"):
        r, _ = self.req("POST", "/login", urlencode({"user": user, "password": pw, "next": "/cases"}),
                        {"Content-Type": "application/x-www-form-urlencoded", "X-Real-IP": ip})
        if r.status != 303:
            return None, None
        cookie = r.getheader("Set-Cookie").split(";")[0]
        r, data = self.req("GET", "/api/me", cookie=cookie)
        return cookie, json.loads(data)["csrf"]

    def test_everything_needs_a_login(self):
        r, _ = self.req("GET", "/cases")
        self.assertEqual((r.status, r.getheader("Location")), (303, "/login?next=/cases"))
        for path in ("/api/overview", "/api/cases/survival-abc-1/replay", "/media/survival-abc-1.mp4"):
            r, _ = self.req("GET", path)
            self.assertEqual(r.status, 401, path)
        r, _ = self.req("GET", "/login")
        self.assertEqual(r.status, 200)
        self.assertIn("frame-ancestors 'none'", r.getheader("Content-Security-Policy"))

    def test_login_flow_and_pages(self):
        cookie, csrf = self.login("Viewer1")
        r, html = self.req("GET", "/cases/survival-abc-1", cookie=cookie)
        self.assertEqual(r.status, 200)
        self.assertIn(b'data-csrf="' + csrf.encode() + b'"', html)
        r, data = self.req("GET", "/api/cases/survival-abc-1", cookie=cookie)
        d = json.loads(data)
        self.assertEqual((d["player"], d["status_group"], d["video"]), ("Steve", "open", True))
        r, data = self.req("GET", "/api/cases/survival-abc-1/replay", cookie=cookie)
        rp = json.loads(data)
        self.assertEqual(len(rp["ticks"]), 40)
        self.assertEqual({e["type"] for e in rp["events"]}, {"flag", "hit", "setback"})

    def test_cookie_flags(self):
        r, _ = self.req("POST", "/login", urlencode({"user": "Viewer1", "password": "long enough password"}),
                        {"Content-Type": "application/x-www-form-urlencoded", "X-Real-IP": "10.0.0.8"})
        sc = r.getheader("Set-Cookie")
        self.assertIn("HttpOnly", sc)
        self.assertIn("SameSite=Strict", sc)

    def test_wrong_password_and_lockout(self):
        for _ in range(8):
            self.assertEqual(self.login("Staff1", ip="10.9.9.9", pw="wrong wrong wrong")[0], None)
        r, html = self.req("POST", "/login", urlencode({"user": "Staff1", "password": "long enough password"}),
                           {"Content-Type": "application/x-www-form-urlencoded", "X-Real-IP": "10.9.9.9"})
        self.assertEqual(r.status, 429)
        self.assertIn("Te veel".encode(), html)
        self.site.limiter.clear("ip:10.9.9.9", "user:staff1")

    def test_posts_need_csrf_and_role(self):
        cookie, csrf = self.login("Viewer1")
        r, _ = self.req("POST", "/api/cases/survival-abc-1/deny", {}, cookie=cookie)
        self.assertEqual(r.status, 403)  # no csrf
        r, _ = self.req("POST", "/api/cases/survival-abc-1/deny", {}, {"X-CSRF": csrf}, cookie=cookie)
        self.assertEqual(r.status, 403)  # viewer
        cookie, csrf = self.login("Staff1")
        r, _ = self.req("POST", "/api/cases/survival-abc-1/deny", {}, {"X-CSRF": csrf, "Origin": "http://evil.example"},
                        cookie=cookie)
        self.assertEqual(r.status, 403)  # cross-origin
        r, _ = self.req("POST", "/api/users", {"action": "add", "user": "Nope1"}, {"X-CSRF": csrf}, cookie=cookie)
        self.assertEqual(r.status, 403)  # staff is not admin

    def test_staff_decides_in_own_name(self):
        cookie, csrf = self.login("Staff1")
        r, data = self.req("POST", "/api/cases/survival-abc-1/more", {}, {"X-CSRF": csrf}, cookie=cookie)
        self.assertEqual(r.status, 200, data)
        self.assertEqual(self.review.calls[-1][1:], ("survival-abc-1", "Staff1"))
        self.assertEqual(self.accounts.audit_log()[0]["action"], "case_more")

    def test_unban_and_ban_length_routes(self):
        cookie, csrf = self.login("Staff1")
        r, _ = self.req("POST", "/api/cases/survival-abc-1/unban", {}, {"X-CSRF": csrf}, cookie=cookie)
        self.assertEqual(r.status, 200)
        self.assertEqual(self.review.calls[-1], ("unban", "survival-abc-1", "Staff1"))
        r, _ = self.req("POST", "/api/cases/survival-abc-1/ban-length", {"duration": "7d"}, {"X-CSRF": csrf}, cookie=cookie)
        self.assertEqual(r.status, 200)
        self.assertEqual(self.review.calls[-1], ("ban-length", "survival-abc-1", "Staff1", "7d"))
        r, data = self.req("POST", "/api/cases/survival-abc-1/ban-length", {"duration": "lang"}, {"X-CSRF": csrf}, cookie=cookie)
        self.assertEqual(r.status, 400)
        vcookie, vcsrf = self.login("Viewer1")
        r, _ = self.req("POST", "/api/cases/survival-abc-1/unban", {}, {"X-CSRF": vcsrf}, cookie=vcookie)
        self.assertEqual(r.status, 403)

    def test_admin_manages_users(self):
        cookie, csrf = self.login("Admin1")
        r, data = self.req("POST", "/api/users", {"action": "add", "user": "NewOne", "role": "viewer"}, {"X-CSRF": csrf},
                           cookie=cookie)
        self.assertEqual(r.status, 200, data)
        self.assertIn("/setup/", json.loads(data)["link"])
        r, data = self.req("POST", "/api/users", {"action": "remove", "user": "Admin1"}, {"X-CSRF": csrf}, cookie=cookie)
        self.assertEqual(r.status, 400)
        r, data = self.req("GET", "/api/users", cookie=cookie)
        self.assertIn("NewOne", [u["name"] for u in json.loads(data)["users"]])

    def test_setup_page(self):
        link = self.accounts.add("Fresh1", "viewer", "console")["link"]
        token = link.rsplit("/", 1)[1]
        r, html = self.req("GET", f"/setup/{token}")
        self.assertEqual(r.status, 200)
        self.assertIn(b"Fresh1", html)
        r, html = self.req("POST", f"/setup/{token}", urlencode({"password": "abcdefghijk1", "again": "different!!!!"}),
                           {"Content-Type": "application/x-www-form-urlencoded"})
        self.assertEqual(r.status, 400)
        r, _ = self.req("POST", f"/setup/{token}", urlencode({"password": "abcdefghijk1", "again": "abcdefghijk1"}),
                        {"Content-Type": "application/x-www-form-urlencoded"})
        self.assertEqual((r.status, r.getheader("Location")), (303, "/"))
        r, _ = self.req("GET", f"/setup/{token}")
        self.assertEqual(r.status, 410)

    def test_video_ranges(self):
        cookie, _ = self.login("Viewer1")
        r, data = self.req("GET", "/media/survival-abc-1.mp4", headers={"Range": "bytes=10-19"}, cookie=cookie)
        self.assertEqual((r.status, data, r.getheader("Content-Range")), (206, bytes(range(10, 20)), "bytes 10-19/1024"))
        r, data = self.req("GET", "/media/survival-abc-1.mp4", headers={"Range": "bytes=-4"}, cookie=cookie)
        self.assertEqual(data, bytes(range(252, 256)))
        r, _ = self.req("GET", "/media/survival-abc-1.mp4", headers={"Range": "bytes=5000-"}, cookie=cookie)
        self.assertEqual(r.status, 416)
        r, _ = self.req("GET", "/media/../site.db", cookie=cookie)
        self.assertEqual(r.status, 404)

    def test_static_and_traversal(self):
        r, _ = self.req("GET", "/static/js/app.js?v=1")
        self.assertEqual(r.status, 200)
        self.assertIn("immutable", r.getheader("Cache-Control"))
        r, _ = self.req("GET", "/static/../web.py")
        self.assertEqual(r.status, 404)
        r, _ = self.req("GET", "/static/%2e%2e/web.py")
        self.assertEqual(r.status, 404)

    def test_next_is_never_offsite(self):
        self.assertEqual(web.safe_next("//evil.example/"), "/")
        self.assertEqual(web.safe_next("https://evil.example/"), "/")
        self.assertEqual(web.safe_next("/cases/survival-abc-1"), "/cases/survival-abc-1")
        self.assertEqual(web.safe_next("/api/users"), "/")


class WebExtrasTest(WebTest):
    """Live polling, CSV, notes, watch levels and avatars (reuses WebTest's server; its own tests are skipped)."""

    def test_terrain_and_block_textures_need_a_login(self):
        import gzip
        (self.dir / "cases" / "survival-abc-1.terrain.json.gz").write_bytes(gzip.compress(b'{"v":1,"levels":[]}'))
        (self.dir / "mc").mkdir(exist_ok=True)
        (self.dir / "mc" / "atlas.json").write_text('{"tile":16}')
        for path in ("/api/cases/survival-abc-1/terrain", "/mc/atlas.json"):
            r, _ = self.req("GET", path)
            self.assertEqual(r.status, 401, path)
        cookie, _ = self.login("Viewer1")
        r, data = self.req("GET", "/api/cases/survival-abc-1/terrain", cookie=cookie)
        self.assertEqual((r.status, r.getheader("Content-Encoding")), (200, "gzip"))
        self.assertEqual(json.loads(gzip.decompress(data))["v"], 1)
        r, _ = self.req("GET", "/api/cases/nope/terrain", cookie=cookie)
        self.assertEqual(r.status, 404)
        r, data = self.req("GET", "/mc/atlas.json", cookie=cookie)
        self.assertEqual((r.status, json.loads(data)["tile"]), (200, 16))
        self.assertIn("private", r.getheader("Cache-Control"))
        r, _ = self.req("GET", "/mc/atlas.png", cookie=cookie)
        self.assertEqual(r.status, 404)
        r, _ = self.req("GET", "/mc/../site.db", cookie=cookie)
        self.assertNotEqual(r.status, 200)

    def test_live_polling_returns_only_newer_flags(self):
        cookie, _ = self.login("Viewer1")
        _, data = self.req("GET", "/api/flags?limit=2", cookie=cookie)
        top = json.loads(data)["flags"][0]["id"]
        _, data = self.req("GET", f"/api/flags?after={top}", cookie=cookie)
        self.assertEqual(json.loads(data)["flags"], [])
        self.archive.add({"server": "survival", "flags": [flag(arch.now_ms() + 5, "Fly A")]})
        _, data = self.req("GET", f"/api/flags?after={top}", cookie=cookie)
        self.assertEqual([f["check"] for f in json.loads(data)["flags"]], ["Fly A"])

    def test_csv_export(self):
        cookie, _ = self.login("Viewer1")
        r, data = self.req("GET", f"/api/flags.csv?uuid={U1}", cookie=cookie)
        self.assertEqual(r.status, 200)
        self.assertIn("attachment", r.getheader("Content-Disposition"))
        lines = data.decode("utf-8-sig").strip().splitlines()
        self.assertTrue(lines[0].startswith("t,time,server,player"))
        self.assertGreaterEqual(len(lines), 6)
        r, _ = self.req("GET", "/api/flags.csv")
        self.assertEqual(r.status, 401)

    def test_notes(self):
        cookie, csrf = self.login("Staff1")
        r, data = self.req("POST", "/api/notes", {"kind": "player", "target": U1, "text": "Fly bij spawn, zie case"},
                           {"X-CSRF": csrf}, cookie=cookie)
        self.assertEqual(r.status, 200, data)
        note = json.loads(data)
        _, data = self.req("GET", f"/api/notes?kind=player&target={U1.upper()}", cookie=cookie)
        self.assertEqual([n["text"] for n in json.loads(data)["notes"]], ["Fly bij spawn, zie case"])
        vcookie, vcsrf = self.login("Viewer1")
        r, _ = self.req("POST", "/api/notes", {"kind": "player", "target": U1, "text": "x"}, {"X-CSRF": vcsrf}, cookie=vcookie)
        self.assertEqual(r.status, 403)
        acookie, acsrf = self.login("Admin1")
        r, _ = self.req("POST", f"/api/notes/{note['id']}/delete", {}, {"X-CSRF": acsrf}, cookie=acookie)
        self.assertEqual(r.status, 200)
        r, _ = self.req("POST", "/api/notes", {"kind": "player", "target": U1, "text": "   "}, {"X-CSRF": csrf}, cookie=cookie)
        self.assertEqual(r.status, 400)

    def test_staff_sets_the_watch_level(self):
        cookie, csrf = self.login("Staff1")
        r, data = self.req("POST", f"/api/players/{U1}/level", {"level": "close"}, {"X-CSRF": csrf}, cookie=cookie)
        self.assertEqual(r.status, 200, data)
        cmds = self.store.pop_commands("survival")
        self.assertEqual((cmds[-1]["type"], cmds[-1]["level"], cmds[-1]["player"]), ("level", "close", "Steve"))
        r, _ = self.req("POST", f"/api/players/{U1}/level", {"level": "ban"}, {"X-CSRF": csrf}, cookie=cookie)
        self.assertEqual(r.status, 400)

    def test_avatars_are_cached_and_need_a_login(self):
        cookie, _ = self.login("Viewer1")
        r, _ = self.req("GET", f"/avatar/{U1}.png")
        self.assertEqual(r.status, 401)
        for _ in range(2):
            r, data = self.req("GET", f"/avatar/{U1}.png", cookie=cookie)
            self.assertEqual((r.status, r.getheader("Content-Type")), (200, "image/png"))
        self.assertEqual(len(self.fetched), 1)
        r, _ = self.req("GET", "/avatar/00000000-0000-0000-0009-01f2a3b4c5d6.png", cookie=cookie)
        self.assertEqual(r.status, 404)  # Bedrock: no Java head


class ReplayTest(unittest.TestCase):
    def test_events_point_at_ticks(self):
        rec = [[1000 + i * 50, i * 0.2, 64, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0] for i in range(20)]
        rec[10][1] += 8  # a jump of 8 blocks in one tick reads as a setback
        case = {"checkpoint": {"flags": [{"t": 1260, "check": "KillAura A", "vl": 1}]}, "recording": rec}
        r = replay.build("c", case)
        flag = next(e for e in r["events"] if e["type"] == "flag")
        self.assertEqual((flag["tick"], flag["category"]), (5, "combat"))
        sb = next(e for e in r["events"] if e["type"] == "setback")
        self.assertEqual(sb["tick"], 10)
        self.assertEqual(r["speeds"][10], 0.0)


if __name__ == "__main__":
    unittest.main()
