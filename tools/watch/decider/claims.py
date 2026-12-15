"""DbsdwClaims in the decider: detections, staff decisions and the plugin's state.

Detection is only for players who did NOT claim (owner 2026-12-13): their bases are found, staff confirm them, and a
confirmed base is protected against claimed players (who may not raid it). Claimed teams protect their own chunks by
claiming them in game, without staff; they are never detected.

data/claims/detections/<id>.json   one detection (detector.candidates) with its status:
    pending -> confirmed (a protected base, sent to the plugin) | denied
data/claims/state.json             the plugin's last state push (owners, teams, WorldGuard regions, prices)
data/claims/log.jsonl              staff and plugin events (confirm, deny, /claimadmin)

Confirming queues {"type": "claims.base", ...} on the "survival-claims" command queue the plugin polls; the plugin
shows the base in that player's /claim menu, nowhere else.
"""
from __future__ import annotations

import json
import re
import sys
import threading
import time
from pathlib import Path

import detector

QUEUE = "survival-claims"
SAFE_ID = re.compile(r"^[A-Za-z0-9_.-]{1,80}$")
CHUNK_RE = re.compile(r"^[A-Za-z0-9_.-]{1,64}:-?\d{1,7}:-?\d{1,7}$")
OWNER_RE = re.compile(r"^(team|player):[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
RESULTS = {"claimed", "declined", "expired", "failed"}
DETECT_EVERY_S = 600


class ClaimsError(ValueError):
    pass


def price_of(pricing: dict, owned: int, count: int) -> float:
    """The same prices as Pricing.java: free chunks, then start * factor^n per chunk."""
    free, start, factor = int(pricing.get("free", 2)), float(pricing.get("start", 500)), float(pricing.get("factor", 1.5))
    total = 0.0
    for i in range(owned, owned + count):
        if i >= free:
            raw = start * factor ** (i - free)
            if raw >= 1e15:
                return float("inf")
            total += int(raw + 0.5)
    return total


class ClaimsStore:
    def __init__(self, root: Path, push_command, now=lambda: int(time.time() * 1000)):
        self.dir = Path(root) / "claims"
        self.det_dir = self.dir / "detections"
        self.det_dir.mkdir(parents=True, exist_ok=True)
        self.push_command = push_command
        self.now = now
        self._lock = threading.RLock()
        self.listeners = []  # fn(event, detection): Discord posts, the live map
        self._bases = None

    # ------------------------------------------------------------------ files

    def _write(self, path: Path, obj) -> None:
        self._bases = None
        tmp = path.with_name(path.name + ".tmp")
        tmp.write_text(json.dumps(obj, ensure_ascii=False), encoding="utf-8")
        tmp.replace(path)

    def _emit(self, event: str, det: dict) -> None:
        for fn in list(self.listeners):
            try:
                fn(event, det)
            except Exception as e:
                print(f"claims: listener failed on {event}: {e!r}", file=sys.stderr)

    def log(self, entry: dict) -> None:
        entry = dict(entry)
        entry.setdefault("time", self.now())
        with self._lock, open(self.dir / "log.jsonl", "a", encoding="utf-8") as f:
            f.write(json.dumps(entry, ensure_ascii=False) + "\n")

    def recent_log(self, n: int = 200) -> list:
        p = self.dir / "log.jsonl"
        if not p.exists():
            return []
        with self._lock:
            lines = p.read_text(encoding="utf-8").splitlines()[-n:]
        out = []
        for line in lines:
            try:
                out.append(json.loads(line))
            except ValueError:
                continue
        return out

    # ------------------------------------------------------------------ state

    def state(self) -> dict:
        p = self.dir / "state.json"
        with self._lock:
            if not p.exists():
                return {"owners": [], "teams": {}, "teamNames": {}, "wg": [], "pricing": {}}
            return json.loads(p.read_text(encoding="utf-8"))

    def set_state(self, body: dict) -> dict:
        if not isinstance(body, dict) or not isinstance(body.get("owners"), list) or not isinstance(body.get("teams"), dict):
            raise ClaimsError("state needs owners (list) and teams (object)")
        for o in body["owners"]:
            if not OWNER_RE.match(str(o.get("id", ""))) or not all(CHUNK_RE.match(str(k)) for k in o.get("chunks") or []):
                raise ClaimsError("bad owner in state")
        clean = {"owners": body["owners"], "teams": body["teams"], "teamNames": body.get("teamNames") or {},
                 "wg": body.get("wg") or [], "pricing": body.get("pricing") or {}, "received": self.now()}
        with self._lock:
            old = {k for o in self.state().get("owners", []) for k in o.get("chunks") or []}
            self._write(self.dir / "state.json", clean)
        new = {k for o in clean["owners"] for k in o.get("chunks") or []}
        if old != new:
            self._emit("state", {})
        return {"ok": True}

    def claimed_chunks(self) -> dict:
        return {k: o["id"] for o in self.state().get("owners", []) for k in o.get("chunks") or []}

    # ------------------------------------------------------------------ detections

    def get(self, det_id: str) -> dict | None:
        if not SAFE_ID.match(det_id or ""):
            return None
        p = self.det_dir / f"{det_id}.json"
        with self._lock:
            return json.loads(p.read_text(encoding="utf-8")) if p.exists() else None

    def detections(self, status: str | None = None) -> list:
        out = []
        with self._lock:
            for p in self.det_dir.glob("*.json"):
                try:
                    d = json.loads(p.read_text(encoding="utf-8"))
                except ValueError:
                    continue
                if status is None or d.get("status") == status:
                    out.append(d)
        out.sort(key=lambda d: (d.get("status") != "pending", -d.get("created", 0)))
        return out

    def _save(self, det: dict) -> None:
        self._write(self.det_dir / f"{det['id']}.json", det)

    def add(self, det: dict) -> dict:
        det = dict(det)
        det.setdefault("status", "pending")
        det.setdefault("created", self.now())
        det["price"] = self.price(det)
        with self._lock:
            self._save(det)
        self.log({"event": "detected", "id": det["id"], "owner": det["owner"], "chunks": len(det["chunks"])})
        self._emit("new", det)
        return det

    def price(self, det: dict, chunks=None) -> float:
        owned = sum(1 for o in self.claimed_chunks().values() if o == det["owner"])
        p = price_of(self.state().get("pricing") or {}, owned, len(det["chunks"] if chunks is None else chunks))
        return p if p != float("inf") else -1

    def update(self, det_id: str, **fields) -> dict | None:
        with self._lock:
            det = self.get(det_id)
            if det is None:
                return None
            det.update(fields)
            self._save(det)
        return det

    def decide(self, det_id: str, staff: str, action: str, unticked=()) -> dict:
        """Staff confirm or deny a pending detection. Confirm offers its chunks minus unticked ones and minus chunks
        another owner claimed in the meantime."""
        if action not in ("confirm", "deny"):
            raise ClaimsError("action must be confirm or deny")
        with self._lock:
            det = self.get(det_id)
            if det is None:
                raise ClaimsError("unknown detection")
            if det.get("status") != "pending":
                raise ClaimsError(f"already {det.get('status')} by {det.get('decidedBy') or 'someone'}")
            now = self.now()
            det.update(decidedBy=staff, decidedAt=now)
            if action == "deny":
                det["status"] = "denied"
                self._save(det)
            else:
                unticked = {str(u) for u in unticked or ()}
                claimed = self.claimed_chunks()
                offer = [k for k in det["chunks"] if k not in unticked and k not in claimed]
                gone = [k for k in det["chunks"] if k not in unticked and k not in offer]
                if not offer:
                    raise ClaimsError("no chunks left to offer")
                det.update(status="confirmed", offered=offer, unticked=sorted(unticked & set(det["chunks"])),
                           price=self.price(det, offer))
                for k in gone:
                    det.setdefault("refused", {})[k] = "taken"
                self._save(det)
                self.push_command(QUEUE, {"type": "claims.base", "id": det["id"], "owner": det["owner"],
                                          "chunks": offer, "time": now})
                self.push_command(QUEUE, {"type": "claims.refresh", "time": now})
        self.log({"event": action, "id": det_id, "staff": staff, "owner": det["owner"],
                  "chunks": len(det.get("offered") or det["chunks"])})
        self._emit("decided", det)
        return det

    def recount_old(self, placements) -> int:
        """Detections stored before counts left out water (countsV < 2): count their chunks again, without liquids,
        so a denial of flowing water does not hide a real base built there later. Returns how many changed."""
        state = self.state()
        n = 0
        with self._lock:
            for det in self.detections():
                if det.get("countsV", 1) >= detector.COUNTS_VERSION:
                    continue
                counts, markers = detector.recount(placements, state, det)
                det.update(countsOld=det.get("counts") or {}, counts=counts, chunkMarkers=markers,
                           countsV=detector.COUNTS_VERSION)
                self._save(det)
                n += 1
        if n:
            self.log({"event": "recount", "detections": n})
        return n

    def offer_result(self, body: dict) -> dict:
        det_id, result = str(body.get("id", "")), str(body.get("result", ""))
        if result not in RESULTS:
            raise ClaimsError("result must be claimed, declined, expired or failed")
        det = self.update(det_id, status=result, result=str(body.get("detail", ""))[:200], resultAt=self.now())
        self.log({"event": "offer-" + result, "id": det_id, "detail": str(body.get("detail", ""))[:200]})
        if det is not None:
            self._emit("result", det)
        return {"ok": det is not None}

    def base_chunks(self) -> set:
        with self._lock:
            if self._bases is None or self.now() - self._bases[0] > 30_000:
                self._bases = (self.now(), self._base_chunks())
            return self._bases[1]

    def _base_chunks(self) -> set:
        """Chunks that are a base for the plugin's raid checks (claimed players may not break in): claimed chunks and
        detected bases of players who did not claim, confirmed by staff or still waiting for them (protected by
        default until staff deny)."""
        out = set(self.claimed_chunks())
        for d in self.detections():
            if d.get("status") in ("pending", "confirmed"):
                out.update(d.get("chunks") or [])
        return out

    def placed(self, placements, world: str, cx: int, cz: int, bases=None) -> dict:
        """GET /claims/placed for the plugin: blocks of one chunk, markers of the 3x3 around it, base flag."""
        data = placements.chunk(world, cx, cz)
        data["base"] = detector.enc(world, cx, cz) in (self.base_chunks() if bases is None else bases)
        return data


class ClaimsLoop:
    """Every 10 minutes (and right after /claim request): read CoreProtect, detect, store new detections."""

    def __init__(self, store: ClaimsStore, placements, connect, worlds, decide=None, busy=lambda: False,
                 every_s=DETECT_EVERY_S):
        self.store, self.placements, self.connect, self.worlds = store, placements, connect, worlds
        self.decide, self.busy, self.every_s = decide, busy, every_s
        self._wake = threading.Event()
        self._requests = []
        self._lock = threading.Lock()
        self._conn = None
        self.first = True
        self.last_run = None
        self.last_error = ""

    def request(self, body: dict) -> dict:
        world = str(body.get("world", ""))
        if not SAFE_ID.match(world):
            raise ClaimsError("bad world")
        x, z = int(body.get("x", 0)), int(body.get("z", 0))
        entry = {"event": "request", "player": str(body.get("name", ""))[:32], "uuid": str(body.get("player", ""))[:36],
                 "owner": str(body.get("owner", ""))[:80], "world": world, "x": x, "z": z}
        self.store.log(entry)
        with self._lock:
            self._requests.append((world, x >> 4, z >> 4))
        self._wake.set()
        return {"ok": True}

    def _sync(self) -> set:
        import coreprotect
        if self._conn is None:
            self._conn = self.connect()
        if self._conn is None:
            return set()
        try:
            return coreprotect.sync(self.placements, self._conn, self.worlds)
        except Exception:
            try:
                self._conn.close()
            except Exception:
                pass
            self._conn = None
            raise

    def run_once(self) -> list:
        changed = self._sync()
        with self._lock:
            requested, self._requests = self._requests, []
        around = set(changed)
        for w, cx, cz in requested:
            around.add((w, cx, cz))
            around.update(detector.neighbours8(w, cx, cz))
        found = detector.candidates(self.placements, self.store.state(), None if self.first else around,
                                    self.store.detections())
        self.first = False
        added = []
        for det in found:
            if self.decide is not None:
                while self.busy():
                    time.sleep(30)
                det["ai"] = detector.ai_line(self.decide, det)
            added.append(self.store.add(det))
        if added or changed:
            self.store.push_command(QUEUE, {"type": "claims.refresh", "time": self.store.now()})
        self.last_run = self.store.now()
        return added

    def loop(self) -> None:
        while True:
            try:
                while self.busy():
                    time.sleep(30)
                added = self.run_once()
                self.last_error = ""
                if added:
                    print(f"claims: {len(added)} new detection(s)", file=sys.stderr)
            except Exception as e:
                self.last_error = repr(e)[:200]
                print(f"claims: detector run failed: {e!r}", file=sys.stderr)
            self._wake.wait(self.every_s)
            self._wake.clear()

    def start(self) -> None:
        threading.Thread(target=self.loop, name="claims", daemon=True).start()
