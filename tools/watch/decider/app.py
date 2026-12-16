"""DbsdwWatch decider: answers checkpoints from the plugin with a local Jev-style model.

    POST /checkpoint   checkpoint JSON -> {"verdict": {...}, "next_check": {...}, "model": "..."}
    POST /v1/decide    any plugin: {"client", "priority": "normal"|"low", "state", "questions"} -> answers
    POST /escalate     an escalated case (checkpoint, answer, recording) -> stored for the renderer and bot
    POST /commands/result   the plugin ran a command (e.g. a ban): {"id", "case", "ok", "detail"}
    POST /flags        a batch of raw Vulcan flags for the archive behind cheats.dbsdw.com
    POST /site/users   account admin for staff.dbsdw.com (/watch site ...)
    POST /live/push        DbsdwPulse: online players and changed blocks for the live map (livemap.py)
    POST /pulse/sessions   DbsdwPulse: a batch of player sessions (see pulse_store.py)
    POST /pulse/join       DbsdwPulse: a player joined: welcome-back dialog due? opted out?
    POST /pulse/auth       DbsdwPulse: how a visit ended at the AuthMe login screen (forgotten passwords)
    POST /pulse/label      DbsdwPulse: the player's answer in the welcome-back dialog
    POST /pulse/optout     DbsdwPulse: /pulse optout (deletes the player's data) or /pulse optin
    GET  /pulse/card?player=name   DbsdwPulse: the short player card for /pulse <player> in game
    GET  /pulse/plan/player?uuid=, /pulse/plan/server, /pulse/plan/changed?since=ms   DbsdwPulse: values for Plan's
         "Pulse" tab (see pulse_plan.py)
    GET  /commands?server=survival   staff commands waiting for that server (then cleared)
    POST /claims/state | /claims/request | /claims/offer-result | /claims/tp-result | /claims/log   DbsdwClaims
    GET  /claims/placed?world=&cx=&cz=   who placed the surviving blocks of a chunk (+ 3x3 markers, base flag)
    GET  /health       no token needed

Every call but /health needs "Authorization: Bearer $WATCH_TOKEN". One decision runs at a time.
Data lives in $WATCH_DATA (default ./data): decisions.jsonl, cases/<id>.json, labels.jsonl, commands-<server>.json.
"""
from __future__ import annotations

import hmac
import json
import os
import re
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

import engine as engines
import prompt
from pulse_store import UUID_RE, PulseError
from scheduler import Busy, Scheduler

MAX_BODY = 4 * 1024 * 1024
SAFE_ID = re.compile(r"^[A-Za-z0-9_.-]{1,80}$")
# /v1/decide limits: the engine context is small (2048 tokens, about 1000 for the state), so states stay short.
MAX_STATE_CHARS = 3000
MAX_QUESTIONS = 8
MAX_OPTIONS = 32
MAX_TEXT = 400


class Store:
    """Files under the data directory. Thread-safe."""

    def __init__(self, root: Path):
        self.root = root
        (root / "cases").mkdir(parents=True, exist_ok=True)
        self._lock = threading.Lock()

    def append(self, name: str, obj: dict) -> None:
        with self._lock, open(self.root / name, "a", encoding="utf-8") as f:
            f.write(json.dumps(obj, separators=(",", ":")) + "\n")

    def save_case(self, case_id: str, case: dict) -> Path:
        path = self.root / "cases" / f"{case_id}.json"
        with self._lock:
            tmp = path.with_suffix(".tmp")
            tmp.write_text(json.dumps(case), encoding="utf-8")
            tmp.replace(path)
        return path

    def has_case(self, case_id: str) -> bool:
        return bool(SAFE_ID.match(case_id)) and (self.root / "cases" / f"{case_id}.json").exists()

    def load_case(self, case_id: str) -> dict:
        if not SAFE_ID.match(case_id):
            raise ValueError("bad case id")
        with self._lock:
            return json.loads((self.root / "cases" / f"{case_id}.json").read_text(encoding="utf-8"))

    def case_ids(self, status: str | None = None) -> list:
        """Case ids, oldest first, optionally only those with this status."""
        with self._lock:
            paths = sorted((self.root / "cases").glob("*.json"), key=lambda p: p.stat().st_mtime)
        out = []
        for p in paths:
            if status is None:
                out.append(p.stem)
                continue
            try:
                if json.loads(p.read_text(encoding="utf-8")).get("status") == status:
                    out.append(p.stem)
            except (OSError, ValueError):
                continue
        return out

    def staff_history(self, uuid: str) -> dict | None:
        path = self.root / "labels.jsonl"
        if not path.exists():
            return None
        counts = {"approved": 0, "denied": 0}
        with self._lock, open(path, encoding="utf-8") as f:
            for line in f:
                try:
                    row = json.loads(line)
                except ValueError:
                    continue
                if row.get("uuid") == uuid and row.get("label") in ("approved", "denied"):
                    counts[row["label"]] += 1
        return counts if any(counts.values()) else None

    def push_command(self, server: str, command: dict) -> None:
        path = self.root / f"commands-{server}.json"
        with self._lock:
            items = json.loads(path.read_text(encoding="utf-8")) if path.exists() else []
            items.append(command)
            path.write_text(json.dumps(items), encoding="utf-8")

    def push_notice(self, text: str) -> None:
        """A message for the review channel (e.g. the busy-CPU warning)."""
        self.push_command("_notices", {"text": text, "time": int(time.time() * 1000)})

    def pop_notices(self) -> list:
        return self.pop_commands("_notices")

    def push_punishment(self, text: str) -> None:
        """A confirmed ban for the #punishments channel (same look as the other posts there)."""
        self.push_command("_punishments", {"text": text, "time": int(time.time() * 1000)})

    def pop_punishments(self) -> list:
        return self.pop_commands("_punishments")

    def pop_commands(self, server: str) -> list:
        path = self.root / f"commands-{server}.json"
        with self._lock:
            if not path.exists():
                return []
            items = json.loads(path.read_text(encoding="utf-8"))
            path.unlink()
            return items


class Decider:
    def __init__(self, engine, store: Store):
        self.engine = engine
        self.store = store
        self.scheduler = Scheduler(engine, notify=self._cpu_notice)
        self.review = None  # set by main(): review.Review
        self.archive = None  # set by main(): archive.Archive
        self.accounts = None  # set by main(): accounts.Accounts
        self.pulse = None  # set by main(): pulse_store.PulseStore

    def _cpu_notice(self, kind: str, info: dict) -> None:
        if kind == "busy":
            text = (f"⚠️ node1's CPU is busy ({info['cpu_used']}% used by the game servers). Anticheat checks have "
                    f"the lowest priority and wait until it calms down ({info['waiting']} waiting). Cases may come late.")
        else:
            text = f"✅ CPU calmer again ({info['cpu_used']}% used); anticheat checks run again after waiting {info['waited_s']} s."
        print(f"decider: {text}", file=sys.stderr)
        self.store.push_notice(text)

    def checkpoint(self, cp: dict) -> dict:
        history = self.store.staff_history(str(cp.get("uuid", "")))
        started = time.time()
        for compact in range(4):
            state = prompt.state(cp, history, compact)
            strong, weak = state.pop("_strong"), state.pop("_weak")
            try:
                probs = self.scheduler.decide(state, {"verdict": prompt.VERDICT, "next_check": prompt.NEXT_CHECK},
                                              "checkpoint")
                break
            except ValueError as e:
                # The runtime refuses (before scoring) a state over its token budget: shrink and try again.
                if "tokens" not in str(e) or compact == 3:
                    raise
                print(f"decider: {cp.get('id')} too long ({e}); shrinking to level {compact + 1}", file=sys.stderr)
        verdict = blend_verdict(probs["verdict"], prompt.rule_score(strong, weak))
        next_check = floor_next_check(verdict, probs["next_check"], strong)
        answer = {"verdict": verdict, "next_check": next_check, "model": self.engine.name,
                  "strong": strong, "weak": weak}
        self.store.append("decisions.jsonl", {
            "id": cp.get("id"), "time": cp.get("time"), "player": cp.get("player"), "uuid": cp.get("uuid"),
            "server": cp.get("server"), "answer": answer, "ms": round((time.time() - started) * 1000),
            "state": state, "raw_verdict": probs["verdict"], "raw_next_check": probs["next_check"],
        })
        return answer

    def generic(self, body: dict) -> dict:
        """A decision for any plugin: the systemone-style request, checked against the small context."""
        client = str(body.get("client", ""))
        if not SAFE_ID.match(client):
            raise ValueError("client must be a short name like DbsdwQuests")
        priority = body.get("priority", "normal")
        if priority not in ("normal", "low"):
            raise ValueError("priority must be normal or low")
        state = body.get("state")
        if not isinstance(state, (str, dict, list)) or not state:
            raise ValueError("state must be a non-empty string, object or array")
        if len(state if isinstance(state, str) else json.dumps(state, ensure_ascii=False)) > MAX_STATE_CHARS:
            raise ValueError(f"state longer than {MAX_STATE_CHARS} characters")
        questions = body.get("questions")
        if not isinstance(questions, dict) or not 1 <= len(questions) <= MAX_QUESTIONS:
            raise ValueError(f"questions must map 1..{MAX_QUESTIONS} ids to questions")
        for qid, q in questions.items():
            check_question(qid, q)
        total = sum(len(engines.option_names(q)) for q in questions.values())
        if total > engines.MAX_TOTAL_OPTIONS:
            raise ValueError(f"{total} options in all questions together; at most {engines.MAX_TOTAL_OPTIONS}")
        started = time.time()
        probs = self.scheduler.decide(state, questions, priority)
        answers = {qid: {"choice": max(p, key=p.get), "probabilities": p} for qid, p in probs.items()}
        self.store.append("calls.jsonl", {"client": client, "priority": priority, "time": int(started * 1000),
                                          "questions": list(questions), "ms": round((time.time() - started) * 1000)})
        return {"answers": answers, "model": self.engine.name}

    def escalate(self, case: dict) -> dict:
        cp = case.get("checkpoint") or {}
        case_id = str(cp.get("id", ""))
        if not SAFE_ID.match(case_id):
            raise ValueError("bad case id")
        follows = str(case.get("follows") or "")
        if follows and SAFE_ID.match(follows) and self.store.has_case(follows):
            target = self.store.load_case(follows)
            if target.get("status") not in ("approved", "denied"):
                return self.add_evidence(follows, target, case)
        case.pop("follows", None)
        if self.store.has_case(case_id):
            # Never drop a case: an older plugin reused ids after a restart (the 2026-12-07 cheat test was lost
            # that way). A same-id case that is still open gets this as evidence, a decided one gets a new id.
            old = self.store.load_case(case_id)
            if old.get("status") not in ("approved", "denied") and not old.get("evidence_of"):
                return self.add_evidence(case_id, old, case)
            case_id = f"{case_id}-r{int(time.time() * 1000):x}"
            cp["id"] = case_id
        case["received"] = int(time.time() * 1000)
        case["status"] = "new"
        if isinstance(case.get("hold"), dict):
            case["hold"]["state"] = "active" if case["hold"].get("active", True) else "shadow"
        self.store.save_case(case_id, case)
        kind = "threshold case" if cp.get("trip") else "case"
        print(f"decider: {kind} {case_id} for {cp.get('player')} stored", file=sys.stderr)
        return {"case": case_id}

    def add_evidence(self, case_id: str, target: dict, case: dict) -> dict:
        """A later high answer (or threshold trip) for a player whose case is still open: kept on that case, so
        staff see it got worse instead of a second post."""
        cp = case.get("checkpoint") or {}
        s = cp.get("summary") or {}
        ev = {"id": cp.get("id"), "time": cp.get("time") or int(time.time() * 1000), "answer": case.get("answer"),
              "flags": s.get("flags"), "checks": {k: v.get("count") for k, v in (s.get("checks") or {}).items()},
              "trip": cp.get("trip")}
        evidence = target.setdefault("evidence", [])
        evidence.append(ev)
        del evidence[:-200]
        old_hold = target.get("hold") or {}
        if isinstance(case.get("hold"), dict) and old_hold.get("state") != "active":
            # held again after staff lifted the hold: the case shows the new hold
            if old_hold:
                target.setdefault("hold_history", []).append(old_hold)
            target["hold"] = dict(case["hold"], state="active" if case["hold"].get("active", True) else "shadow")
        target["needs_update"] = True
        self.store.save_case(case_id, target)
        print(f"decider: more evidence for case {case_id} ({cp.get('id')})", file=sys.stderr)
        return {"case": case_id, "appended": True}


LEVELS = ("rest", "normal", "alert", "close")


def blend_verdict(verdict: dict, rule: float | None) -> dict:
    """Puts the rule score under the model's real-cheat probability (the 0.8B model is unsure by nature);
    the other options keep their proportions."""
    rc = verdict.get("real_cheat", 0.0)
    if rule is None or rule <= rc:
        return dict(verdict)
    rest = sum(v for k, v in verdict.items() if k != "real_cheat")
    out = {k: (v / rest * (1 - rule) if rest > 0 else (1 - rule) / 2) for k, v in verdict.items() if k != "real_cheat"}
    out["real_cheat"] = rule
    return out


def floor_next_check(verdict: dict, next_check: dict, strong: int = 0) -> dict:
    """Keeps the watch level in line with the verdict and the evidence, leaning to watching closer:
    real cheat >= 0.7 or 2+ strong signs -> close; real cheat >= 0.4, on top, unsure on top or 1 strong
    sign -> alert; rest only when the model is fairly sure it is a false alarm (>= 0.6) -> else normal."""
    top = max(verdict, key=verdict.get)
    rc = verdict.get("real_cheat", 0)
    if rc >= 0.7 or strong >= 2:
        floor = 3
    elif rc >= 0.4 or top in ("unsure", "real_cheat") or strong >= 1:
        floor = 2
    elif verdict.get("false_alarm", 0) < 0.6:
        floor = 1
    else:
        floor = 0
    kept = {k: (v if LEVELS.index(k) >= floor else 0.0) for k, v in next_check.items() if k in LEVELS}
    total = sum(kept.values())
    if total <= 0:
        return {k: (1.0 if LEVELS.index(k) == floor else 0.0) for k in LEVELS}
    return {k: v / total for k, v in kept.items()}


def check_question(qid: str, q) -> None:
    if not SAFE_ID.match(str(qid)):
        raise ValueError(f"question id {qid!r} must be a short name")
    if not isinstance(q, dict) or not isinstance(q.get("instructions"), str) or not q["instructions"].strip():
        raise ValueError(f"question {qid}: instructions (text) required")
    if len(q["instructions"]) > MAX_TEXT:
        raise ValueError(f"question {qid}: instructions too long")
    t, crit = q.get("type"), q.get("criteria")
    if t == "choice":
        if not isinstance(crit, dict) or not 2 <= len(crit) <= MAX_OPTIONS:
            raise ValueError(f"question {qid}: choice needs 2..{MAX_OPTIONS} options")
        for name, desc in crit.items():
            if not name.strip() or len(name) > 60 or (desc is not None and (not isinstance(desc, str)
                                                                             or len(desc) > MAX_TEXT)):
                raise ValueError(f"question {qid}: bad option {name!r}")
    elif t == "score":
        if not isinstance(crit, list) or not 2 <= len(crit) <= 10 or not all(
                isinstance(c, str) and c.strip() and len(c) <= MAX_TEXT for c in crit):
            raise ValueError(f"question {qid}: score needs 2..10 level descriptions")
    elif t == "noul":
        if crit is not None and (not isinstance(crit, dict) or set(crit) - {"true", "false"}):
            raise ValueError(f"question {qid}: noul criteria may only describe true and false")
    else:
        raise ValueError(f"question {qid}: type must be choice, score or noul")


def make_handler(decider: Decider, token: str):
    class Handler(BaseHTTPRequestHandler):
        server_version = "DbsdwWatchDecider/1"

        def log_message(self, fmt, *args):  # quiet: one line per call is enough
            sys.stderr.write("decider: %s %s\n" % (self.command, self.path.split("?")[0]))

        def _send(self, status: int, obj) -> None:
            body = json.dumps(obj).encode()
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def _authorised(self) -> bool:
            got = self.headers.get("Authorization", "")
            if token and hmac.compare_digest(got.encode(), f"Bearer {token}".encode()):
                return True
            self._send(401, {"error": "unauthorised"})
            return False

        def _body(self):
            n = int(self.headers.get("Content-Length") or 0)
            if n <= 0 or n > MAX_BODY:
                raise ValueError("body missing or too large")
            return json.loads(self.rfile.read(n))

        def do_GET(self):
            url = urlparse(self.path)
            if url.path == "/health":
                return self._send(200, {"ok": True, "model": decider.engine.name,
                                        "waiting": decider.scheduler.waiting()})
            if not self._authorised():
                return
            if url.path == "/pulse/card":
                if decider.pulse is None:
                    return self._send(503, {"error": "no pulse"})
                import pulse_stats
                card = pulse_stats.card(decider.pulse, int(time.time() * 1000),
                                        (parse_qs(url.query).get("player") or [""])[0])
                return self._send(200 if card else 404, card or {"error": "unknown player"})
            if url.path.startswith("/pulse/plan/"):
                return self._pulse_plan(url.path, parse_qs(url.query))
            if url.path == "/claims/placed":
                if getattr(decider, "claims", None) is None:
                    return self._send(503, {"error": "no claims"})
                q = parse_qs(url.query)
                world = (q.get("world") or [""])[0]
                try:
                    cx, cz = int((q.get("cx") or [""])[0]), int((q.get("cz") or [""])[0])
                except ValueError:
                    return self._send(400, {"error": "bad chunk"})
                if not SAFE_ID.match(world) or abs(cx) > 2_000_000 or abs(cz) > 2_000_000:
                    return self._send(400, {"error": "bad chunk"})
                return self._send(200, decider.claims.placed(decider.placements, world, cx, cz))
            if url.path == "/commands":
                server = (parse_qs(url.query).get("server") or [""])[0]
                if not SAFE_ID.match(server):
                    return self._send(400, {"error": "bad server"})
                return self._send(200, decider.store.pop_commands(server))
            self._send(404, {"error": "not found"})

        def do_POST(self):
            if not self._authorised():
                return
            try:
                body = self._body()
                if self.path == "/checkpoint":
                    return self._send(200, decider.checkpoint(body))
                if self.path == "/v1/decide":
                    return self._send(200, decider.generic(body))
                if self.path == "/escalate":
                    return self._send(200, decider.escalate(body))
                if self.path == "/flags":
                    if decider.archive is None:
                        return self._send(503, {"error": "no archive"})
                    return self._send(200, decider.archive.add(body))
                if self.path == "/site/users":
                    if decider.accounts is None:
                        return self._send(503, {"error": "no site"})
                    import accounts as acc
                    try:
                        return self._send(200, decider.accounts.command(body))
                    except acc.AccountError as e:
                        return self._send(400, {"error": str(e)})
                if self.path.startswith("/pulse/"):
                    return self._pulse(body)
                if self.path == "/live/push":
                    if getattr(decider, "live", None) is None:
                        return self._send(503, {"error": "no live map"})
                    return self._send(200, decider.live.push(body))
                if self.path.startswith("/claims/"):
                    return self._claims(body)
                if self.path == "/commands/result":
                    decider.store.append("command-results.jsonl", body)
                    case = decider.review.command_result(body) if decider.review else None
                    return self._send(200, {"case": case})
                self._send(404, {"error": "not found"})
            except Busy as e:
                self._send(429, {"error": str(e)})
            except PulseError as e:
                self._send(422, {"error": str(e)})
            except (ValueError, KeyError, TypeError) as e:
                self._send(400, {"error": str(e)})
            except Exception as e:  # the engine failed: the plugin queues and retries
                print(f"decider: error {e!r}", file=sys.stderr)
                self._send(503, {"error": "engine failed"})

        def _claims(self, body):
            c = getattr(decider, "claims", None)
            if c is None:
                return self._send(503, {"error": "no claims"})
            if not isinstance(body, dict):
                raise ValueError("body must be an object")
            if self.path == "/claims/state":
                return self._send(200, c.set_state(body))
            if self.path == "/claims/request":
                return self._send(200, decider.claims_loop.request(body))
            if self.path == "/claims/offer-result":
                return self._send(200, c.offer_result(body))
            if self.path == "/claims/tp-result":
                return self._send(200, c.tp_result(body))
            if self.path == "/claims/log":
                c.log({"event": "admin", "staff": str(body.get("staff", ""))[:32], "what": str(body.get("what", ""))[:300]})
                return self._send(200, {"ok": True})
            self._send(404, {"error": "not found"})

        def _pulse_plan(self, path: str, q: dict):
            if decider.pulse is None:
                return self._send(503, {"error": "no pulse"})
            import pulse_plan
            now = int(time.time() * 1000)
            if path == "/pulse/plan/player":
                uuid = (q.get("uuid") or [""])[0].lower()
                if not UUID_RE.match(uuid):
                    return self._send(400, {"error": "bad uuid"})
                return self._send(200, pulse_plan.player(decider.pulse, now, uuid))
            if path == "/pulse/plan/server":
                return self._send(200, pulse_plan.server(decider.pulse, now))
            if path == "/pulse/plan/changed":
                since = (q.get("since") or [""])[0]
                if not since.isdigit():
                    return self._send(400, {"error": "bad since"})
                return self._send(200, pulse_plan.changed(decider.pulse, now, int(since)))
            self._send(404, {"error": "not found"})

        def _pulse(self, body):
            store = decider.pulse
            if store is None:
                return self._send(503, {"error": "no pulse"})
            if self.path == "/pulse/sessions":
                return self._send(200, store.ingest(body))
            if self.path == "/pulse/join":
                return self._send(200, store.join(body))
            if self.path == "/pulse/auth":
                return self._send(200, store.auth(body))
            if self.path == "/pulse/label":
                lid = store.label(str(body.get("uuid", "")), str(body.get("value", "")), "welcome_back")
                return self._send(200, {"label": lid})
            if self.path == "/pulse/optout":
                return self._send(200, store.optout(str(body.get("uuid", "")), body.get("name"), bool(body.get("on"))))
            self._send(404, {"error": "not found"})

    return Handler


def start_pulse(store: Store, decider: Decider) -> None:
    """DbsdwPulse: player sessions in pulse.db, the nightly model batch and the weekly report."""
    import pulse_model
    import pulse_report
    from pulse_store import PulseStore
    decider.pulse = PulseStore(store.root / "pulse.db")
    decider.pulse_report = pulse_report.Reporter(decider.pulse)
    decider.pulse_model = pulse_model.PulseModel(decider.pulse, decider.scheduler, decider.engine.name, store.root,
                                                 decider.pulse_report)
    decider.pulse_model.start()


def start_claims(store: Store, decider: Decider) -> None:
    """DbsdwClaims: the CoreProtect index, the base detector and the claims store (detections, staff decisions)."""
    import claims
    import coreprotect
    from review import mem_available_mb
    from scheduler import cpu_idle_percent
    decider.placements = coreprotect.Placements(store.root)
    decider.claims = claims.ClaimsStore(store.root, store.push_command)
    decider.claims.placements = decider.placements  # the site's marker spots read it
    decider.claims_loop = claims.ClaimsLoop(
        decider.claims, decider.placements, coreprotect.connect, coreprotect.worlds_from_env(),
        decide=lambda state, questions, priority: decider.scheduler.decide(state, questions, priority),
        busy=lambda: mem_available_mb() < 300 or cpu_idle_percent() < 20)
    try:
        n = decider.claims.recount_old(decider.placements)
        if n:
            print(f"claims: counted {n} older detection(s) again without liquids", file=sys.stderr)
    except Exception as e:
        print(f"claims: recount failed: {e!r}", file=sys.stderr)
    try:
        n = decider.claims.merge_waiting()
        if n:
            print(f"claims: merged {n} waiting duplicate(s) of one build", file=sys.stderr)
    except Exception as e:
        print(f"claims: merge failed: {e!r}", file=sys.stderr)
    if os.environ.get("CLAIMS_DETECT", "1") == "1":
        decider.claims_loop.start()
    if not os.environ.get("CP_MYSQL_HOST"):
        print("claims: no CP_MYSQL_HOST, detection only reads the existing index", file=sys.stderr)


def start_site(store: Store, decider: Decider) -> None:
    """The flag archive, the accounts and the cheats.dbsdw.com website (port WATCH_SITE_PORT, 0 = off)."""
    import accounts as acc
    import archive as arch
    from db import Database
    db = Database(store.root / "site.db")
    decider.archive = arch.Archive(db)
    decider.accounts = acc.Accounts(db, os.environ.get("WATCH_SITE_URL", "https://staff.dbsdw.com"))
    try:
        n = decider.archive.import_cases(store)
        if n:
            print(f"site: imported {n} flags from older cases", file=sys.stderr)
    except Exception as e:
        print(f"site: case import failed: {e!r}", file=sys.stderr)
    port = int(os.environ.get("WATCH_SITE_PORT", "8780"))
    import livemap
    colors = livemap.Colors(store.root / "mc" / "atlas.json")
    decider.live = livemap.Hub(store.root, colors)
    decider.live.start()
    decider.tiles = livemap.Tiles(store.root, decider.live, colors)
    import terrain
    decider.worlds = livemap.WorldBuilder(store.root, decider.live, terrain.parse_worlds(os.environ.get("WATCH_WORLDS", "")))
    if port:
        import web
        web.start(web.Site(store, decider.archive, decider.accounts, decider.review,
                           insecure=os.environ.get("WATCH_SITE_INSECURE") == "1",
                           pulse=getattr(decider, "pulse", None), pulse_model=getattr(decider, "pulse_model", None),
                           pulse_report=getattr(decider, "pulse_report", None),
                           live=decider.live, tiles=decider.tiles, worlds=decider.worlds,
                           claims=getattr(decider, "claims", None)), port)


def level_picture(decider, det: dict) -> bytes | None:
    """Discord's picture of a base: its level read from the saved world (claims_view), None without the world."""
    import claims_view
    worlds = getattr(decider, "worlds", None)
    if worlds is None:
        return None
    spots = decider.claims.marker_spots(det)
    colors = getattr(decider.tiles, "colors", None)
    return worlds.read("survival", det["world"], lambda w: claims_view.picture(w, det, spots, colors))


def main():
    token = os.environ.get("WATCH_TOKEN", "")
    if len(token) < 16:
        sys.exit("WATCH_TOKEN must be set (16+ characters)")
    store = Store(Path(os.environ.get("WATCH_DATA", "data")))
    decider = Decider(engines.load(os.environ.get("WATCH_MODEL_DIR")), store)
    import review as reviews
    from render import render, render_timeline
    decider.review = reviews.Review(store, decider.scheduler, render, timeline_fn=render_timeline)

    def render_loop():
        try:
            n = decider.review.backfill()  # every case has a video, also the ones from before
            if n:
                print(f"review: made videos for {n} older cases", file=sys.stderr)
        except Exception as e:
            print(f"review: backfill error {e!r}", file=sys.stderr)
        while True:
            try:
                decider.review.process_new()
            except Exception as e:
                print(f"review: render loop error {e!r}", file=sys.stderr)
            time.sleep(10)

    threading.Thread(target=render_loop, name="render", daemon=True).start()
    start_pulse(store, decider)
    start_claims(store, decider)
    start_site(store, decider)
    if os.environ.get("DISCORD_TOKEN_FILE") and Path(os.environ["DISCORD_TOKEN_FILE"]).is_file():
        import discord_bot
        claims_bot = None
        if getattr(decider, "claims", None) is not None:
            import claims_discord
            claims_bot = (decider.claims, lambda det: claims_discord.picture(
                det, decider.placements, getattr(decider.tiles, "colors", None), getattr(decider, "tiles", None),
                level_picture=lambda d: level_picture(decider, d)))
        discord_bot.start(decider.review, store, decider.pulse_report, claims_bot)
    else:
        print("decider: no Discord token, the review bot is off (clips stay in data/cases)", file=sys.stderr)
    port = int(os.environ.get("WATCH_PORT", "8765"))
    server = ThreadingHTTPServer(("0.0.0.0", port), make_handler(decider, token))
    print(f"decider: listening on {port} with {decider.engine.name}", file=sys.stderr)
    server.serve_forever()


if __name__ == "__main__":
    main()
