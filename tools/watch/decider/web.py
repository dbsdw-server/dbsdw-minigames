"""staff.dbsdw.com (formerly cheats.dbsdw.com): the staff website, served from the decider container on its own
port (8780). Two parts: Cheats (DbsdwWatch flags and cases) and Pulse (DbsdwPulse player analysis).

Separate from the plugin API on 8765 (token only, internal). nginx on node1 terminates TLS and proxies here;
the port is published on 127.0.0.1 only. Every page, JSON answer and video needs a staff session, except the
login page, setup links and static files.

Routes
    GET  /login, POST /login, POST /logout, GET|POST /setup/<token>
    GET  /, /flags, /players, /players/<uuid>, /cases, /cases/<id>, /cases/<id>/3d, /users, /account, /audit
         -> the app shell (app.html); the browser renders the page from the JSON API
    GET  /api/me, /api/overview, /api/facets, /api/flags, /api/players, /api/players/<uuid>, /api/cases,
         /api/cases/<id>, /api/cases/<id>/replay, /api/users (admin), /api/audit (admin)
    GET  /api/flags.csv (same filters as /api/flags), /api/notes?kind=player|case&target=...
    POST /api/cases/<id>/approve|deny|more|unban|ban-length|release (staff; approve and ban-length take {"duration"}),
         /api/users (admin), /api/account/password,
         /api/notes (staff), /api/notes/<id>/delete (writer or admin), /api/players/<uuid>/level (staff)
    GET  /pulse, /pulse/players, /pulse/players/<uuid>, /pulse/insights, /pulse/reports[/<week>] -> app shell
    GET  /api/pulse/overview, /api/pulse/players, /api/pulse/players/<uuid>, /api/pulse/insights,
         /api/pulse/reports, /api/pulse/reports/<week>
    POST /api/pulse/players/<uuid>/label (staff), /api/pulse/run (admin), /api/pulse/reports/rebuild (admin)
    GET  /media/<case>.mp4  (with Range, for Safari/iOS), /avatar/<uuid>.png (cached Minecraft head)
    GET  /api/cases/<id>/terrain (gzipped: the saved world around the case, terrain.py),
         /mc/atlas.png, /mc/atlas.json (Minecraft block textures, staff only, mcassets.py)
    GET  /static/...
"""
from __future__ import annotations

import csv
import hashlib
import hmac
import html
import io
import json
import mimetypes
import os
import re
import sys
import threading
import time
from http.cookies import SimpleCookie
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, quote, urlparse

import accounts as acc
import archive as arch
import detector
import livemap
import replay
import ws as websocket
from avatars import Avatars

SITE_DIR = Path(__file__).with_name("site")
STATIC_DIR = SITE_DIR / "static"
MAX_BODY = 64 * 1024
SAFE_ID = re.compile(r"^[A-Za-z0-9_.-]{1,80}$")
UUID_RE = re.compile(r"^[0-9a-fA-F-]{32,36}$")
LEVELS = ("rest", "normal", "alert", "close")
CSV_COLUMNS = ("t", "time", "server", "player", "uuid", "check", "category", "vl", "max_vl", "experimental", "info",
               "ping", "tping", "tps", "brand", "protocol", "gamemode", "situation", "speed", "max_speed", "dy",
               "ground", "reach", "cps", "yaw_snap", "world", "x", "y", "z", "source")
PAGES = re.compile(r"^/(|flags|players|players/[0-9a-fA-F-]{32,36}|cases|cases/[A-Za-z0-9_.-]{1,80}(/3d)?|users|account|audit"
                   r"|pulse|pulse/players|pulse/players/[0-9a-fA-F-]{32,36}|pulse/insights|pulse/reports"
                   r"|pulse/reports/\d{4}-W\d{2}|map)$")
PULSE_CACHE_S = 60

CSP = ("default-src 'self'; img-src 'self' data: blob:; style-src 'self'; script-src 'self'; connect-src 'self'; "
       "media-src 'self'; worker-src 'self' blob:; frame-ancestors 'none'; base-uri 'none'; form-action 'self'; "
       "object-src 'none'")


def static_version() -> str:
    h = hashlib.sha256()
    for p in sorted(STATIC_DIR.rglob("*")):
        if p.is_file():
            h.update(p.name.encode())
            h.update(str(p.stat().st_size).encode())
            h.update(str(int(p.stat().st_mtime)).encode())
    return h.hexdigest()[:10]


class Site:
    """Everything the handler needs, shared by all request threads."""

    def __init__(self, store, archive: arch.Archive, accounts: acc.Accounts, review=None,
                 insecure: bool = False, trust_proxy: bool = True, avatars: Avatars | None = None,
                 pulse=None, pulse_model=None, pulse_report=None, live=None, tiles=None, worlds=None, claims=None):
        self.store, self.archive, self.accounts, self.review = store, archive, accounts, review
        self.pulse, self.pulse_model, self.pulse_report = pulse, pulse_model, pulse_report
        self.live, self.tiles, self.worlds = live, tiles, worlds  # the live map (livemap.py); None = the map page says it is off
        self.claims = claims  # claims.ClaimsStore: base detections (None = the Bases tab says it is off)
        self._pulse_cache: dict[str, tuple[float, object]] = {}
        self.avatars = avatars or Avatars(store.root / "avatars")
        self.insecure, self.trust_proxy = insecure, trust_proxy
        self.cookie = "cheats_sid" if insecure else "__Host-cheats"
        self.limiter = acc.Limiter()
        self.version = static_version()
        self._summaries: dict[str, tuple[float, dict]] = {}
        self._lock = threading.Lock()
        self.templates = {n: (SITE_DIR / f"{n}.html").read_text(encoding="utf-8") for n in ("app", "login", "setup")}

    # -- cases --------------------------------------------------------------------------------------------------
    def case_summary(self, case_id: str) -> dict | None:
        """The list view of a case, cached by file mtime (case files hold the recording and blocks)."""
        path = self.store.root / "cases" / f"{case_id}.json"
        try:
            mtime = path.stat().st_mtime
        except OSError:
            return None
        with self._lock:
            hit = self._summaries.get(case_id)
        if hit and hit[0] == mtime:
            return hit[1]
        try:
            case = self.store.load_case(case_id)
        except (OSError, ValueError):
            return None
        s = summarise(case_id, case, self.store)
        with self._lock:
            self._summaries[case_id] = (mtime, s)
        return s

    def pulse_cached(self, key: str, make):
        """Pulse numbers are recomputed at most once a minute: node1's CPU belongs to the game servers."""
        now = time.time()
        with self._lock:
            hit = self._pulse_cache.get(key)
        if hit and now - hit[0] < PULSE_CACHE_S:
            return hit[1]
        value = make()
        with self._lock:
            self._pulse_cache[key] = (now, value)
            if len(self._pulse_cache) > 200:
                self._pulse_cache.clear()
        return value

    def cases(self, status: str | None = None, uuid: str | None = None) -> list[dict]:
        out = []
        for cid in reversed(self.store.case_ids()):
            s = self.case_summary(cid)
            if s is None or (status and s["status_group"] != status) or (uuid and s["uuid"] != uuid.lower()):
                continue
            out.append(s)
        return out


def summarise(case_id: str, case: dict, store) -> dict:
    cp = case.get("checkpoint") or {}
    a = case.get("answer") or {}
    s = cp.get("summary") or {}
    status = case.get("status", "new")
    group = "approved" if status == "approved" else "denied" if status == "denied" else "open"
    clip = case.get("clip")
    return {
        "id": case_id, "player": cp.get("player"), "uuid": str(cp.get("uuid", "")).lower(), "server": cp.get("server"),
        "time": cp.get("time") or case.get("received"), "received": case.get("received"),
        "status": status, "status_group": group,
        "real_cheat": a.get("real_cheat"), "false_alarm": a.get("false_alarm"), "unsure": a.get("unsure"),
        "checks": sorted(((k, v.get("count"), v.get("max_vl"), v.get("punish_vl")) for k, v in
                          (s.get("checks") or {}).items()), key=lambda c: -(c[1] or 0)),
        "flags": len(cp.get("flags") or []),
        "decided_by": case.get("decided_by"), "decided_at": case.get("decided_at"),
        "decided_via": case.get("decided_via") or ("discord" if case.get("decided_discord") else None),
        "ban": case.get("ban"),
        "video": bool(clip and (store.root / "cases" / clip).exists()),
        "has_recording": bool(case.get("recording")), "has_blocks": bool(case.get("blocks")),
        "shadow": bool(case.get("shadow")),
        "trip": cp.get("trip"),
        "hold": case.get("hold"),
        "evidence": len(case.get("evidence") or []),
    }


def case_detail(site: Site, case_id: str, case: dict) -> dict:
    import prompt
    import review as reviews
    cp = case.get("checkpoint") or {}
    s = cp.get("summary") or {}
    lines, strong, weak = prompt.findings(s, None)
    d = summarise(case_id, case, site.store)
    d.update({
        "findings": lines, "strong": strong, "weak": weak,
        "summary": s, "answer": case.get("answer"), "checkpoint_flags": cp.get("flags") or [],
        "window": case.get("window"), "clip_error": case.get("clip_error"),
        "more_info": case.get("more_info") or [], "embed": reviews.embed_fields(case)["fields"],
        "message_id": str(case["message_id"]) if case.get("message_id") else None,
        "ban_duration": site.review.ban_duration if site.review else None,
        "ban_history": case.get("ban_history") or [],
    })
    return d


def make_handler(site: Site):
    class Handler(BaseHTTPRequestHandler):
        server_version = "cheats"
        sys_version = ""
        protocol_version = "HTTP/1.1"

        def log_message(self, fmt, *args):
            pass

        # -- plumbing -------------------------------------------------------------------------------------------
        def ip(self) -> str:
            if site.trust_proxy:
                real = self.headers.get("X-Real-IP") or ""
                if re.match(r"^[0-9a-fA-F:.]{3,45}$", real):
                    return real
            return self.client_address[0]

        def headers_common(self, cache: str = "no-store") -> None:
            self.send_header("Content-Security-Policy", CSP)
            self.send_header("X-Content-Type-Options", "nosniff")
            self.send_header("Referrer-Policy", "same-origin")
            self.send_header("X-Frame-Options", "DENY")
            self.send_header("Permissions-Policy", "camera=(), microphone=(), geolocation=()")
            self.send_header("Cache-Control", cache)
            if not site.insecure:
                self.send_header("Strict-Transport-Security", "max-age=31536000")

        def send_bytes(self, status: int, body: bytes, ctype: str, cache: str = "no-store", extra=None) -> None:
            self.send_response(status)
            self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(len(body)))
            self.headers_common(cache)
            for k, v in (extra or {}).items():
                self.send_header(k, v)
            self.end_headers()
            if self.command != "HEAD":
                self.wfile.write(body)

        def send_json(self, status: int, obj) -> None:
            self.send_bytes(status, json.dumps(obj, separators=(",", ":")).encode(), "application/json; charset=utf-8")

        def send_html(self, status: int, text: str, extra=None) -> None:
            self.send_bytes(status, text.encode(), "text/html; charset=utf-8", extra=extra)

        def redirect(self, to: str, extra=None) -> None:
            self.send_response(303)
            self.send_header("Location", to)
            self.send_header("Content-Length", "0")
            self.headers_common()
            for k, v in (extra or {}).items():
                self.send_header(k, v)
            self.end_headers()

        def sid(self) -> str | None:
            c = SimpleCookie()
            try:
                c.load(self.headers.get("Cookie") or "")
            except Exception:
                return None
            m = c.get(site.cookie)
            return m.value if m else None

        def session(self):
            return site.accounts.session(self.sid())

        def cookie_header(self, value: str, max_age: int) -> str:
            flags = "Path=/; HttpOnly; SameSite=Strict" + ("" if site.insecure else "; Secure")
            return f"{site.cookie}={value}; Max-Age={max_age}; {flags}"

        def read_body(self) -> bytes:
            """Reads the whole body before anything else, so a refused request never leaves bytes on a
            keep-alive connection."""
            n = int(self.headers.get("Content-Length") or 0)
            if n < 0 or n > MAX_BODY:
                self.close_connection = True
                raise ValueError("body too large")
            return self.rfile.read(n) if n else b""

        def form(self) -> dict:
            raw = self._raw
            ctype = (self.headers.get("Content-Type") or "").split(";")[0].strip()
            if ctype == "application/json":
                data = json.loads(raw or b"{}")
                return data if isinstance(data, dict) else {}
            return {k: v[0] for k, v in parse_qs(raw.decode("utf-8", "replace"), keep_blank_values=True).items()}

        def same_origin(self) -> bool:
            """POSTs must come from our own pages (on top of SameSite=Strict and the CSRF token)."""
            origin = self.headers.get("Origin")
            if origin is None:
                return True
            host = self.headers.get("Host", "")
            return urlparse(origin).netloc == host

        def page(self, name: str, **values) -> str:
            text = site.templates[name].replace("{{v}}", site.version)
            for k, v in values.items():
                text = text.replace("{{" + k + "}}", html.escape(str(v), quote=True))
            return text

        # -- GET ------------------------------------------------------------------------------------------------
        def do_HEAD(self):
            self.do_GET()

        def do_GET(self):
            try:
                self.route_get()
            except BrokenPipeError:
                pass
            except Exception as e:  # never leak a trace to the browser
                print(f"site: GET {self.path.split('?')[0]} failed: {e!r}", file=sys.stderr)
                try:
                    self.send_json(500, {"error": "server error"})
                except Exception:
                    pass

        def route_get(self):
            url = urlparse(self.path)
            path, q = url.path, {k: v[0] for k, v in parse_qs(url.query).items()}
            if path.startswith("/static/"):
                return self.static(path[len("/static/"):])
            if path == "/favicon.ico":
                return self.static("favicon.svg")
            if path == "/healthz":
                return self.send_json(200, {"ok": True})
            if path == "/login":
                if self.session():
                    return self.redirect(safe_next(q.get("next")))
                return self.send_html(200, self.page("login", next=safe_next(q.get("next")), error="", user=""))
            m = re.match(r"^/setup/([A-Za-z0-9_-]{20,100})$", path)
            if m:
                u = site.accounts.setup_user(m.group(1))
                return self.send_html(200 if u else 410, self.page(
                    "setup", user=u["name"] if u else "", error="" if u else
                    "Deze setup-link is ongeldig of verlopen. Vraag een admin om een nieuwe (/watch site reset).",
                    token=m.group(1), state="ok" if u else "gone"))
            sess = self.session()
            if path.startswith("/api/"):
                if sess is None:
                    return self.send_json(401, {"error": "login"})
                return self.api_get(path, q, sess)
            m = re.match(r"^/mc/(atlas\.png|atlas\.json)$", path)
            if m:
                # Minecraft's block textures, baked from the client jar (mcassets.py): staff only, never public
                if sess is None:
                    return self.send_json(401, {"error": "login"})
                target = site.store.root / "mc" / m.group(1)
                if not target.is_file():
                    return self.send_json(404, {"error": "no textures"})
                ctype = "image/png" if m.group(1).endswith(".png") else "application/json; charset=utf-8"
                return self.send_bytes(200, target.read_bytes(), ctype, "private, max-age=86400")
            if path.startswith("/media/"):
                if sess is None:
                    return self.send_json(401, {"error": "login"})
                return self.media(path[len("/media/"):])
            m = re.match(r"^/avatar/([0-9a-fA-F-]{32,36})\.png$", path)
            if m:
                if sess is None:
                    return self.send_json(401, {"error": "login"})
                row = site.archive.db.one("SELECT name FROM players WHERE uuid = ?", (m.group(1).lower(),))
                data = site.avatars.get(m.group(1), row["name"] if row else None)
                if data is None:
                    return self.send_bytes(404, b"", "image/png", "private, max-age=3600")
                return self.send_bytes(200, data, "image/png", "private, max-age=86400")
            if PAGES.match(path):
                if sess is None:
                    return self.redirect("/login?next=" + quote(path))
                return self.send_html(200, self.page("app", user=sess["user"], role=sess["role"], csrf=sess["csrf"]))
            self.send_json(404, {"error": "not found"})

        def api_get(self, path: str, q: dict, sess: dict):
            if path == "/api/live":
                return self.live_ws(q, sess)
            if path.startswith("/api/map/"):
                return self.map_get(path, q, sess)
            if path.startswith("/api/pulse/"):
                return self.pulse_get(path, q)
            if path == "/api/claims":
                return self.claims_get(q, sess)
            m = re.match(r"^/api/claims/tp/([0-9a-f]{12})$", path)
            if m:
                return self.claims_tp_status(sess, m.group(1))
            m = re.match(r"^/api/claims/([A-Za-z0-9_.-]{1,80})/view$", path)
            if m:
                return self.claims_view(sess, m.group(1), q)
            if path == "/api/me":
                return self.send_json(200, {"user": sess["user"], "role": sess["role"], "csrf": sess["csrf"]})
            if path == "/api/overview":
                data = site.archive.overview()
                data["cases"] = site.cases()[:8]
                data["open_cases"] = sum(1 for c in site.cases() if c["status_group"] == "open")
                return self.send_json(200, data)
            if path == "/api/facets":
                return self.send_json(200, site.archive.facets())
            if path == "/api/flags":
                return self.send_json(200, site.archive.flags(**flag_filters(q), before_id=as_int(q.get("before")),
                                                              after_id=as_int(q.get("after")),
                                                              limit=as_int(q.get("limit")) or 100))
            if path == "/api/flags.csv":
                return self.flags_csv(q, sess)
            if path == "/api/notes":
                kind, target = q.get("kind", ""), q.get("target", "")
                if kind not in ("player", "case") or not SAFE_ID.match(target):
                    return self.send_json(400, {"error": "bad target"})
                return self.send_json(200, {"notes": site.archive.notes(kind, target)})
            if path == "/api/players":
                return self.send_json(200, site.archive.players(q.get("q") or None, q.get("sort") or "recent",
                                                                as_int(q.get("limit")) or 50, as_int(q.get("offset")) or 0))
            m = re.match(r"^/api/players/([0-9a-fA-F-]{32,36})$", path)
            if m:
                p = site.archive.player(m.group(1))
                if p is None:
                    return self.send_json(404, {"error": "unknown player"})
                p["cases"] = site.cases(uuid=m.group(1))
                p["recent"] = site.archive.flags(uuid=m.group(1), limit=50)["flags"]
                return self.send_json(200, p)
            if path == "/api/cases":
                status = q.get("status") if q.get("status") in ("open", "approved", "denied") else None
                return self.send_json(200, {"cases": site.cases(status)})
            m = re.match(r"^/api/cases/([A-Za-z0-9_.-]{1,80})/terrain$", path)
            if m:
                # built in the background from the saved world (terrain.py); already gzipped on disk
                target = site.store.root / "cases" / f"{m.group(1)}.terrain.json.gz"
                if not SAFE_ID.match(m.group(1)) or not target.is_file():
                    return self.send_json(404, {"error": "no terrain yet"})
                return self.send_bytes(200, target.read_bytes(), "application/json; charset=utf-8",
                                       "private, max-age=300", extra={"Content-Encoding": "gzip"})
            m = re.match(r"^/api/cases/([A-Za-z0-9_.-]{1,80})(/replay)?$", path)
            if m:
                if not site.store.has_case(m.group(1)):
                    return self.send_json(404, {"error": "unknown case"})
                case = site.store.load_case(m.group(1))
                if m.group(2):
                    return self.send_json(200, replay.build(m.group(1), case, site.archive))
                return self.send_json(200, case_detail(site, m.group(1), case))
            if path == "/api/users":
                if not acc.can(sess["role"], "admin"):
                    return self.send_json(403, {"error": "admin only"})
                return self.send_json(200, {"users": site.accounts.list()})
            if path == "/api/audit":
                if not acc.can(sess["role"], "admin"):
                    return self.send_json(403, {"error": "admin only"})
                return self.send_json(200, {"audit": site.accounts.audit_log(as_int(q.get("limit")) or 200)})
            self.send_json(404, {"error": "not found"})

        # -- the live map ---------------------------------------------------------------------------------------
        def map_get(self, path: str, q: dict, sess: dict):
            if site.live is None or site.tiles is None:
                return self.send_json(503, {"error": "De live kaart draait niet."})
            if not acc.can(sess["role"], "staff"):
                return self.send_json(403, {"error": "Alleen staff ziet de kaart."})
            m = re.match(r"^/api/map/(survival|minigames)/regions$", path)
            if m:
                server = m.group(1)
                progress = {}
                try:
                    progress = json.loads((site.store.root / "map-progress.json").read_text(encoding="utf-8")).get(server, {})
                except Exception:
                    pass
                return self.send_json(200, {"server": server, "regions": site.tiles.regions(server), "progress": progress,
                                            "online": site.live.online[server]})
            m = re.match(r"^/api/map/(survival|minigames)/world$", path)
            if m:
                # the 3D replay's terrain payload around a point (real blocks near, levels of detail out to 1 km)
                if site.worlds is None or not site.worlds.available(m.group(1)):
                    return self.send_json(404, {"error": "Deze wereld is niet beschikbaar voor 3D."})
                try:
                    x, z = float(q.get("x", 0)), float(q.get("z", 0))
                except ValueError:
                    return self.send_json(400, {"error": "x en z moeten getallen zijn"})
                if not (-3.0e7 < x < 3.0e7 and -3.0e7 < z < 3.0e7):
                    return self.send_json(400, {"error": "buiten de wereld"})
                dim = q.get("world") or "world"
                if dim not in livemap.DIMS:
                    return self.send_json(400, {"error": "onbekende wereld"})
                keep = re.fullmatch(r"(-?\d{1,3}),(-?\d{1,3})", q.get("keep") or "")
                hollow, hollow_key = None, ""
                if q.get("base"):  # the see-through view of a base: its natural ground taken away (claims_view)
                    import claims_view
                    det = site.claims.get(q["base"]) if site.claims is not None and acc.can(sess["role"], "staff") else None
                    if det is None or det.get("world") != dim:
                        return self.send_json(404, {"error": "Onbekende basis."})
                    hollow = claims_view.hollow(det, site.claims.placements)
                    hollow_key = f"{det['id']}:{det.get('rev', 0)}:{len(detector.det_chunks(det))}"
                data = site.worlds.payload(m.group(1), x, z, as_int(q.get("n")) or 128, dim,
                                           as_int(q.get("y0")), as_int(q.get("y1")),
                                           (int(keep.group(1)), int(keep.group(2))) if keep else None,
                                           hollow=hollow, hollow_key=hollow_key)
                if data is None:
                    return self.send_json(404, {"error": "Geen wereld hier."})
                return self.send_bytes(200, data, "application/json; charset=utf-8", "private, no-cache", {"Content-Encoding": "gzip"})
            m = re.match(r"^/api/map/(survival|minigames)/tile/(-?\d{1,4})/(-?\d{1,4})\.png$", path)
            if m:
                server, rx, rz = m.group(1), int(m.group(2)), int(m.group(3))
                zoom = as_int(q.get("z")) or 1
                zoom = zoom if zoom in (1, 2, 4, 8) else 1  # only a validated number goes into the ETag header
                got = site.tiles.tile(server, rx, rz, zoom)
                if got is None:
                    return self.send_bytes(404, b"", "image/png", "no-store")
                png, ver = got
                etag = f'"{ver}-{zoom}"'
                if self.headers.get("If-None-Match") == etag:
                    self.send_response(304)
                    self.send_header("ETag", etag)
                    self.send_header("Cache-Control", "private, no-cache")
                    self.send_header("Content-Length", "0")
                    self.end_headers()
                    return
                return self.send_bytes(200, png, "image/png", "private, no-cache", {"ETag": etag})
            self.send_json(404, {"error": "not found"})

        def live_ws(self, q: dict, sess: dict):
            """WebSocket /api/live?server=survival: the hub's messages as JSON text frames (see livemap.Hub)."""
            if site.live is None:
                return self.send_json(503, {"error": "De live kaart draait niet."})
            if not acc.can(sess["role"], "staff"):
                return self.send_json(403, {"error": "Alleen staff ziet de kaart."})
            key = self.headers.get("Sec-WebSocket-Key", "")
            if ("websocket" not in (self.headers.get("Upgrade") or "").lower() or not key
                    or self.headers.get("Sec-WebSocket-Version") != "13"):
                return self.send_json(400, {"error": "WebSocket verwacht"})
            origin = self.headers.get("Origin")
            if origin and urlparse(origin).netloc != (self.headers.get("Host") or ""):
                return self.send_json(403, {"error": "andere herkomst"})
            server = q.get("server") if q.get("server") in livemap.SERVERS else "survival"
            self.send_response(101, "Switching Protocols")
            self.send_header("Upgrade", "websocket")
            self.send_header("Connection", "Upgrade")
            self.send_header("Sec-WebSocket-Accept", websocket.accept_key(key))
            self.end_headers()
            self.close_connection = True
            self.wfile.flush()
            sid = self.sid()
            client, hello = site.live.subscribe(server)
            lock = threading.Lock()

            def out(data: bytes) -> bool:
                try:
                    with lock:
                        self.wfile.write(data)
                        self.wfile.flush()
                    return True
                except Exception:
                    return False

            def reader():
                while not client.closed:
                    try:
                        got = websocket.read_frame(self.rfile)
                    except Exception:
                        got = None
                    if got is None or got[0] == websocket.OP_CLOSE:
                        break
                    op, payload = got
                    if op == websocket.OP_PING:
                        out(websocket.frame(websocket.OP_PONG, payload))
                client.closed = True
                client.q.put_nowait("")  # wakes the writer

            threading.Thread(target=reader, name="live-in", daemon=True).start()
            try:
                if not out(websocket.text(json.dumps(hello, separators=(",", ":")))):
                    return
                last_check = time.time()
                while not client.closed:
                    try:
                        msg = client.q.get(timeout=20)
                    except Exception:
                        msg = None
                    if client.closed:
                        break
                    if msg is None:  # quiet: a ping keeps proxies from closing the connection
                        if not out(websocket.frame(websocket.OP_PING, b"")):
                            break
                    elif msg and not out(websocket.text(msg)):
                        break
                    if time.time() - last_check > 60:  # logging out (or a removed account) ends the live view
                        last_check = time.time()
                        if site.accounts.session(sid) is None:
                            out(websocket.frame(websocket.OP_CLOSE, b"\x0b\xb8"))
                            break
            finally:
                client.closed = True
                site.live.unsubscribe(client)

        def pulse_get(self, path: str, q: dict):
            import pulse_report
            import pulse_stats as ps
            store = site.pulse
            if store is None:
                return self.send_json(503, {"error": "Pulse draait niet."})
            now = int(time.time() * 1000)
            if path == "/api/pulse/overview":
                def make():
                    data = ps.overview(store, now)
                    data["at_risk"] = ps.at_risk(store, now)
                    data["gone"] = ps.churn(store, now)
                    data["reasons"] = ps.reasons(store, now)
                    data["funnel"] = ps.funnel(store, now)
                    data["frustration"] = ps.frustration(store, now)
                    data["lockouts"] = ps.lockouts(store, now)
                    last = store.db.meta("last_batch")
                    data["last_batch"] = json.loads(last) if last else None
                    return data
                return self.send_json(200, site.pulse_cached("overview", make))
            if path == "/api/pulse/players":
                key = "players:" + json.dumps([q.get("q", ""), q.get("sort", ""), q.get("status", "")])
                return self.send_json(200, site.pulse_cached(key, lambda: ps.players(
                    store, now, (q.get("q") or "")[:32], q.get("sort") or "recent", q.get("status") or "",
                    min(500, as_int(q.get("limit")) or 200))))
            m = re.match(r"^/api/pulse/players/([0-9a-fA-F-]{32,36})$", path)
            if m:
                p = ps.player(store, now, m.group(1).lower())
                if p is None:
                    return self.send_json(404, {"error": "Onbekende speler (of uitgeschreven met /pulse optout)."})
                p["names"] = {"stop_reason": ps.STOP_REASONS, "stay_reason": ps.STAY_REASONS, "status": ps.STATUSES}
                return self.send_json(200, p)
            if path == "/api/pulse/insights":
                def make():
                    return {"funnel": ps.funnel(store, now), "cohorts": ps.cohorts(store, now),
                            "features": ps.features(store, now), "predictors": ps.predictors(store, now),
                            "frustration": ps.frustration(store, now), "reasons": ps.reasons(store, now)}
                return self.send_json(200, site.pulse_cached("insights", make))
            if path == "/api/pulse/reports":
                reps = site.pulse_report.list() if site.pulse_report else []
                return self.send_json(200, {"reports": [{"week": r["week"], "t": r["t"], "posted": r["posted"],
                                                         **pulse_report.text_parts(r["data"])} for r in reps]})
            m = re.match(r"^/api/pulse/reports/(\d{4}-W\d{2})$", path)
            if m:
                rows = [r for r in (site.pulse_report.list(200) if site.pulse_report else []) if r["week"] == m.group(1)]
                if not rows:
                    return self.send_json(404, {"error": "Geen rapport voor die week."})
                r = rows[0]
                return self.send_json(200, {"week": r["week"], "t": r["t"], "posted": r["posted"],
                                            **pulse_report.text_parts(r["data"]), "data": r["data"]})
            return self.send_json(404, {"error": "not found"})

        def flags_csv(self, q: dict, sess: dict):
            buf = io.StringIO()
            w = csv.writer(buf)
            w.writerow(CSV_COLUMNS)
            n = 0
            for f in site.archive.export(limit=as_int(q.get("limit")) or 50_000, **flag_filters(q)):
                f = dict(f, time=time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(f["t"] / 1000)),
                         situation=",".join(f.get("situation") or []))
                w.writerow(["" if f.get(c) is None else f.get(c) for c in CSV_COLUMNS])
                n += 1
            site.accounts.audit(sess["user"], "flags_export", detail=f"{n} flags", ip=self.ip())
            name = "flags-" + time.strftime("%Y%m%d-%H%M") + ".csv"
            self.send_bytes(200, ("\ufeff" + buf.getvalue()).encode(), "text/csv; charset=utf-8",
                            extra={"Content-Disposition": f'attachment; filename="{name}"'})

        def static(self, rel: str):
            target = (STATIC_DIR / rel).resolve()
            if STATIC_DIR.resolve() not in target.parents or not target.is_file():
                return self.send_json(404, {"error": "not found"})
            ctype = mimetypes.guess_type(target.name)[0] or "application/octet-stream"
            if target.suffix in (".js", ".mjs"):
                ctype = "text/javascript"
            if ctype.startswith("text/") or ctype in ("image/svg+xml", "application/json"):
                ctype += "; charset=utf-8"
            cache = "public, max-age=31536000, immutable" if "v=" in (urlparse(self.path).query or "") \
                else "public, max-age=300"
            self.send_bytes(200, target.read_bytes(), ctype, cache)

        def media(self, name: str):
            m = re.match(r"^([A-Za-z0-9_.-]{1,80})\.mp4$", name)
            if not m or not site.store.has_case(m.group(1)):
                return self.send_json(404, {"error": "not found"})
            clip = site.store.load_case(m.group(1)).get("clip")
            path = site.store.root / "cases" / clip if clip else None
            if not path or not path.is_file():
                return self.send_json(404, {"error": "no video"})
            size = path.stat().st_size
            start, end = 0, size - 1
            rng = self.headers.get("Range")
            status = 200
            if rng:
                r = re.match(r"^bytes=(\d*)-(\d*)$", rng.strip())
                if not r or (r.group(1) == "" and r.group(2) == ""):
                    return self.send_bytes(416, b"", "video/mp4", extra={"Content-Range": f"bytes */{size}"})
                if r.group(1) == "":
                    start = max(0, size - int(r.group(2)))
                else:
                    start = int(r.group(1))
                    end = min(size - 1, int(r.group(2))) if r.group(2) else size - 1
                if start > end or start >= size:
                    return self.send_bytes(416, b"", "video/mp4", extra={"Content-Range": f"bytes */{size}"})
                status = 206
            self.send_response(status)
            self.send_header("Content-Type", "video/mp4")
            self.send_header("Accept-Ranges", "bytes")
            self.send_header("Content-Length", str(end - start + 1))
            if status == 206:
                self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
            self.headers_common("private, max-age=3600")
            self.end_headers()
            if self.command == "HEAD":
                return
            with open(path, "rb") as f:
                f.seek(start)
                left = end - start + 1
                while left > 0:
                    chunk = f.read(min(65536, left))
                    if not chunk:
                        break
                    self.wfile.write(chunk)
                    left -= len(chunk)

        # -- POST -----------------------------------------------------------------------------------------------
        def do_POST(self):
            self._raw = b""
            try:
                self._raw = self.read_body()
                if not self.same_origin():
                    return self.send_json(403, {"error": "cross-origin request refused"})
                self.route_post()
            except acc.AccountError as e:
                self.send_json(400, {"error": str(e)})
            except (ValueError, KeyError, TypeError, json.JSONDecodeError) as e:
                self.send_json(400, {"error": str(e)[:200]})
            except PermissionError as e:
                self.send_json(403, {"error": str(e)})
            except BrokenPipeError:
                pass
            except Exception as e:
                print(f"site: POST {self.path} failed: {e!r}", file=sys.stderr)
                self.send_json(500, {"error": "server error"})

        def route_post(self):
            path = urlparse(self.path).path
            if path == "/login":
                return self.login()
            m = re.match(r"^/setup/([A-Za-z0-9_-]{20,100})$", path)
            if m:
                return self.setup_account(m.group(1))
            sess = self.session()
            if sess is None:
                return self.send_json(401, {"error": "login"})
            data = self.form()
            token = self.headers.get("X-CSRF") or data.get("csrf") or ""
            if not token or not hmac.compare_digest(str(token), sess["csrf"]):
                return self.send_json(403, {"error": "csrf"})
            if path == "/logout":
                site.accounts.end_session(self.sid())
                site.accounts.audit(sess["user"], "logout", ip=self.ip())
                return self.redirect("/login", {"Set-Cookie": self.cookie_header("", 0)})
            m = re.match(r"^/api/cases/([A-Za-z0-9_.-]{1,80})/(approve|deny|more|unban|ban-length|release)$", path)
            if m:
                return self.case_action(sess, m.group(1), m.group(2), data)
            m = re.match(r"^/api/claims/([A-Za-z0-9_.-]{1,80})/(confirm|deny|add|edit|reopen|tp)$", path)
            if m:
                return self.claim_action(sess, m.group(1), m.group(2), data)
            if path == "/api/users":
                if not acc.can(sess["role"], "admin"):
                    return self.send_json(403, {"error": "admin only"})
                req = {k: data.get(k) for k in ("action", "user", "role")}
                req["by"] = "site:" + sess["user"]
                if req.get("action") == "remove" and str(req.get("user", "")).lower() == sess["user"].lower():
                    return self.send_json(400, {"error": "Je kunt jezelf niet verwijderen."})
                return self.send_json(200, site.accounts.command(req))
            if path == "/api/notes":
                if not acc.can(sess["role"], "staff"):
                    return self.send_json(403, {"error": "Alleen staff mag notities schrijven."})
                kind, target = str(data.get("kind", "")), str(data.get("target", ""))
                if not SAFE_ID.match(target):
                    return self.send_json(400, {"error": "bad target"})
                note = site.archive.add_note(kind, target, sess["user"], str(data.get("text", "")))
                site.accounts.audit(sess["user"], "note_add", target, ip=self.ip())
                return self.send_json(200, note)
            m = re.match(r"^/api/notes/(\d{1,12})/delete$", path)
            if m:
                ok = site.archive.delete_note(int(m.group(1)), sess["user"], acc.can(sess["role"], "admin"))
                if ok:
                    site.accounts.audit(sess["user"], "note_delete", m.group(1), ip=self.ip())
                return self.send_json(200 if ok else 404, {"ok": ok})
            m = re.match(r"^/api/players/([0-9a-fA-F-]{32,36})/level$", path)
            if m:
                return self.set_level(sess, m.group(1), str(data.get("level", "")))
            m = re.match(r"^/api/pulse/players/([0-9a-fA-F-]{32,36})/label$", path)
            if m:
                return self.pulse_label(sess, m.group(1).lower(), data)
            if path == "/api/pulse/run":
                if not acc.can(sess["role"], "admin"):
                    return self.send_json(403, {"error": "Alleen admins."})
                if site.pulse_model is None:
                    return self.send_json(503, {"error": "Pulse draait niet."})
                site.pulse_model.run_now()
                site.accounts.audit(sess["user"], "pulse_run", ip=self.ip())
                return self.send_json(200, {"ok": True, "message": "Het model bekijkt de spelers die aan de beurt zijn "
                                                                  "(laagste prioriteit; dit kan even duren)."})
            if path == "/api/pulse/reports/rebuild":
                if not acc.can(sess["role"], "admin"):
                    return self.send_json(403, {"error": "Alleen admins."})
                if site.pulse_report is None:
                    return self.send_json(503, {"error": "Pulse draait niet."})
                r = site.pulse_report.make(int(time.time() * 1000), replace=True)
                site.accounts.audit(sess["user"], "pulse_report", r["week"], ip=self.ip())
                return self.send_json(200, {"ok": True, "week": r["week"],
                                            "message": f"Rapport {r['week']} opnieuw gemaakt; de bot post het in #pulse."})
            if path == "/api/account/password":
                site.accounts.change_password(sess["user"], str(data.get("old", "")), str(data.get("new", "")),
                                              sess["id_hash"], self.ip())
                return self.send_json(200, {"ok": True, "message": "Wachtwoord gewijzigd; andere sessies zijn uitgelogd."})
            self.send_json(404, {"error": "not found"})

        def pulse_label(self, sess: dict, uuid: str, data: dict):
            """Staff say why a player stopped, or whether the model's last verdict was right."""
            if not acc.can(sess["role"], "staff"):
                return self.send_json(403, {"error": "Alleen staff mag dit aanduiden."})
            if site.pulse is None:
                return self.send_json(503, {"error": "Pulse draait niet."})
            field, value = str(data.get("field", "")), str(data.get("value", ""))
            verdict = as_int(data.get("verdict"))
            from pulse_store import PulseError
            try:
                lid = site.pulse.label(uuid, value, "staff", field, sess["user"], verdict)
            except PulseError as e:
                return self.send_json(400, {"error": str(e)})
            site.accounts.audit(sess["user"], "pulse_label", uuid, f"{field}={value}", ip=self.ip())
            return self.send_json(200, {"ok": True, "label": lid})

        def set_level(self, sess: dict, uuid: str, level: str):
            """Staff choose how closely DbsdwWatch follows a player; the plugin picks the command up within 15 s."""
            if not acc.can(sess["role"], "staff"):
                return self.send_json(403, {"error": "Alleen staff mag dit instellen."})
            if level not in LEVELS:
                return self.send_json(400, {"error": "level must be rest, normal, alert or close"})
            p = site.archive.player(uuid)
            if p is None:
                return self.send_json(404, {"error": "unknown player"})
            server = site.archive.last_server(uuid) or "survival"
            import uuid as uuidlib
            site.store.push_command(server, {"id": uuidlib.uuid4().hex, "type": "level", "uuid": p["player"]["uuid"],
                                             "player": p["player"]["name"], "level": level})
            site.accounts.audit(sess["user"], "player_level", p["player"]["name"], level, ip=self.ip())
            return self.send_json(200, {"ok": True, "message": f"{p['player']['name']} wordt nu gevolgd op niveau {level} "
                                                              "(de server neemt het binnen 15 s over)."})

        def claims_get(self, q: dict, sess: dict):
            if not acc.can(sess["role"], "staff"):
                return self.send_json(403, {"error": "Alleen staff."})
            if site.claims is None:
                return self.send_json(200, {"enabled": False, "detections": [], "owners": []})
            status = q.get("status") if q.get("status") in ("pending", "confirmed", "denied", "claimed", "declined", "expired", "failed", "merged") else None
            state = site.claims.state()
            dets = site.claims.detections(status)
            for d in dets:
                d["tpCommand"] = detector.tp_command(d)
                if d.get("status") in detector.OPEN_STATUSES:
                    d["spots"] = site.claims.marker_spots(d)
            return self.send_json(200, {
                "enabled": True, "detections": dets, "features": state.get("features") or [],
                "online": self.online_on_survival(sess["user"]),
                "owners": [{k: o.get(k) for k in ("id", "name", "status", "chunks", "claimedAt", "endsAt")}
                           for o in state.get("owners", [])],
                "stateAt": state.get("received")})

        def claims_view(self, sess: dict, det_id: str, q: dict):
            """What staff look at for one base: the floors with its important blocks, the level to start on, a
            top-down picture of that level (or of ?y=) from the saved world."""
            import claims_view
            if not acc.can(sess["role"], "staff"):
                return self.send_json(403, {"error": "Alleen staff."})
            det = site.claims.get(det_id) if site.claims is not None else None
            if det is None:
                return self.send_json(404, {"error": "Onbekende basis."})
            spots = site.claims.marker_spots(det)
            level = claims_view.proof_level(det, spots)
            if q.get("y") not in (None, ""):
                try:
                    level = max(-64, min(319, int(q["y"])))
                except ValueError:
                    return self.send_json(400, {"error": "bad y"})
            out = {"id": det_id, "level": level, "proof": claims_view.proof_level(det, spots),
                   "floors": claims_view.floors(spots)[:8], "yRange": det.get("yRange"), "slice": None}
            if site.worlds is not None and level is not None:
                colors = getattr(site.tiles, "colors", None)
                out["slice"] = site.worlds.read("survival", det["world"],
                                                lambda w: claims_view.slice_payload(w, det, level, colors))
            return self.send_json(200, out)

        def claim_action(self, sess: dict, det_id: str, action: str, data: dict):
            if not acc.can(sess["role"], "staff"):
                return self.send_json(403, {"error": "Alleen staff mag beslissen."})
            if site.claims is None:
                return self.send_json(503, {"error": "Claims staan uit."})
            lists = {}
            for name in ("unticked", "added", "removed"):
                v = data.get(name) or []
                if isinstance(v, str):
                    v = [u for u in v.split(",") if u]
                if not isinstance(v, list):
                    return self.send_json(400, {"error": "bad " + name})
                lists[name] = v
            if action == "tp":
                return self.claims_tp(sess, det_id)
            try:
                if action in ("add", "edit"):
                    det = site.claims.edit_chunks(det_id, "site:" + sess["user"], lists["added"], lists["removed"])
                elif action == "reopen":
                    det = site.claims.reopen(det_id, "site:" + sess["user"])
                else:
                    det = site.claims.decide(det_id, "site:" + sess["user"], action, lists["unticked"], lists["added"])
            except ValueError as e:
                return self.send_json(409 if "already" in str(e) else 400, {"error": str(e)})
            site.accounts.audit(sess["user"], "claim_" + action, det_id, ip=self.ip())
            return self.send_json(200, dict(det, tpCommand=detector.tp_command(det)))

        def online_on_survival(self, name: str) -> bool:
            """Whether the site user (their account is their Minecraft name) is on survival now, per the live map."""
            if site.live is None:
                return False
            with site.live.lock:
                return any(p["n"].lower() == name.lower() for p in site.live.players.get("survival", {}).values())

        def claims_tp(self, sess: dict, det_id: str):
            """The "teleport me" button: the plugin moves the logged-in staff member to the base if they are online."""
            if not self.online_on_survival(sess["user"]):
                return self.send_json(409, {"error": f"{sess['user']} is niet online op survival."})
            try:
                rid = site.claims.request_tp(det_id, sess["user"])
            except ValueError as e:
                return self.send_json(409, {"error": str(e)})
            site.accounts.audit(sess["user"], "claim_tp", det_id, ip=self.ip())
            return self.send_json(200, {"request": rid})

        def claims_tp_status(self, sess: dict, rid: str):
            if not acc.can(sess["role"], "staff") or site.claims is None:
                return self.send_json(403, {"error": "Alleen staff."})
            got = site.claims.tp_status(rid)
            return self.send_json(200 if got else 404, got or {"error": "unknown request"})

        def case_action(self, sess: dict, case_id: str, action: str, data: dict):
            if not acc.can(sess["role"], "staff"):
                return self.send_json(403, {"error": "Alleen staff mag beslissen."})
            if site.review is None or not site.store.has_case(case_id):
                return self.send_json(404, {"error": "unknown case"})
            r, user, duration = site.review, sess["user"], data.get("duration")
            detail = None
            if action == "approve":
                case = r.approve_site(case_id, user, str(duration) if duration else None)
                detail = (case.get("ban") or {}).get("duration")
            elif action == "ban-length":
                case = r.change_ban_site(case_id, user, str(duration or ""))
                detail = str(duration)
            elif action == "unban":
                case = r.unban_site(case_id, user)
            elif action == "release":
                try:
                    case = r.release_site(case_id, user)
                except ValueError as e:
                    return self.send_json(400, {"error": str(e)})
            else:
                case = {"deny": r.deny_site, "more": r.more_info_site}[action](case_id, user)
            site.accounts.audit(user, "case_" + action.replace("-", "_"), case_id, detail, ip=self.ip())
            return self.send_json(200, case_detail(site, case_id, case))

        def login(self):
            data = self.form()
            user, pw = str(data.get("user", "")).strip()[:32], str(data.get("password", ""))
            nxt = safe_next(data.get("next"))
            ip = self.ip()
            wait = site.limiter.blocked("ip:" + ip, "user:" + user.lower())
            if wait:
                site.accounts.audit(user or None, "login_blocked", ip=ip)
                return self.send_html(429, self.page("login", next=nxt, user=user, error=
                                      f"Te veel mislukte pogingen. Probeer opnieuw over {max(1, wait // 60)} min."))
            u = site.accounts.verify(user, pw)
            if u is None:
                site.limiter.fail("ip:" + ip, "user:" + user.lower())
                site.accounts.audit(user or None, "login_failed", ip=ip)
                return self.send_html(401, self.page("login", next=nxt, user=user,
                                                     error="Gebruikersnaam of wachtwoord klopt niet."))
            site.limiter.clear("user:" + user.lower())
            sid, _ = site.accounts.create_session(u["name"], ip, self.headers.get("User-Agent"))
            site.accounts.audit(u["name"], "login", ip=ip)
            self.redirect(nxt, {"Set-Cookie": self.cookie_header(sid, acc.SESSION_DAYS * 86400)})

        def setup_account(self, token: str):
            data = self.form()
            pw, again = str(data.get("password", "")), str(data.get("again", ""))
            u = site.accounts.setup_user(token)
            if u is None:
                return self.send_html(410, self.page("setup", user="", token=token, state="gone",
                                                     error="Deze setup-link is ongeldig of verlopen."))
            if pw != again:
                return self.send_html(400, self.page("setup", user=u["name"], token=token, state="ok",
                                                     error="De twee wachtwoorden zijn niet gelijk."))
            try:
                name = site.accounts.finish_setup(token, pw, self.ip())
            except acc.AccountError as e:
                return self.send_html(400, self.page("setup", user=u["name"], token=token, state="ok", error=str(e)))
            sid, _ = site.accounts.create_session(name, self.ip(), self.headers.get("User-Agent"))
            site.accounts.audit(name, "login", detail="after setup", ip=self.ip())
            self.redirect("/", {"Set-Cookie": self.cookie_header(sid, acc.SESSION_DAYS * 86400)})

    return Handler


def flag_filters(q: dict) -> dict:
    return dict(player=q.get("player") or None, uuid=q.get("uuid") if UUID_RE.match(q.get("uuid", "")) else None,
                check=q.get("check") or None, category=q.get("category") or None,
                situation=q.get("situation") or None, server=q.get("server") or None,
                since=as_int(q.get("since")), until=as_int(q.get("until")))


def safe_next(n) -> str:
    n = str(n or "/")
    return n if PAGES.match(urlparse(n).path) and n.startswith("/") and not n.startswith("//") else "/"


def as_int(v):
    try:
        return int(v) if v not in (None, "") else None
    except (TypeError, ValueError):
        return None


class Server(ThreadingHTTPServer):
    daemon_threads = True
    request_queue_size = 64


def start(site: Site, port: int) -> threading.Thread:
    server = Server(("0.0.0.0", port), make_handler(site))
    t = threading.Thread(target=server.serve_forever, name="site", daemon=True)
    t.start()
    print(f"site: listening on {port} (static {site.version})", file=sys.stderr)
    return t
