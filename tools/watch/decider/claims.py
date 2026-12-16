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

import hashlib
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
MAX_ADDED = 32
REGROW_CHUNKS = 5  # a protected base that grew this many chunks since staff confirmed it waits for them again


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
        self.placements = None  # coreprotect.Placements, for marker_spots (None: no spots)
        self._tp = {}  # staff teleport request id -> {"status", "detail", "at"}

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
                 "wg": body.get("wg") or [], "pricing": body.get("pricing") or {},
                 "features": [str(f)[:32] for f in body.get("features") or [] if isinstance(f, str)][:16],
                 "received": self.now()}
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
        """Stores a new detection. When it is the same build as a waiting one (a player who built that one, in or next
        to its chunks), it is merged into that one instead, and that one is returned."""
        det = dict(det)
        det.setdefault("status", "pending")
        det.setdefault("created", self.now())
        det["price"] = self.price(det)
        with self._lock:
            self._save(det)
            merged = self._merge_waiting()
        self.log({"event": "detected", "id": det["id"], "owner": det["owner"], "chunks": len(det["chunks"])})
        into = dict(merged).get(det["id"])
        self._emit_merged(merged)
        if into is None:
            self._emit("new", det)
            return det
        return self.get(into)

    # ------------------------------------------------------------------ one base, one detection

    owners_of = staticmethod(detector.owners_of)

    @staticmethod
    def _same_build(a: dict, b: dict) -> bool:
        """Two open detections are one base when a chunk of one is in or next to the other (8-neighbours), whoever
        built them (owner 2026-12-16: bases of several teams or players with touching chunks become one)."""
        if a.get("world") != b.get("world"):
            return False
        mine = {detector.dec(k) for k in ClaimsStore._det_chunks(a)}
        return any(detector.dec(k) in mine or any(nb in mine for nb in detector.neighbours8(*detector.dec(k)))
                   for k in ClaimsStore._det_chunks(b))

    def _merge_into(self, target: dict, src: dict) -> None:
        """src (a waiting detection) into target (a waiting or protected one). Into a protected base it is an
        auto-expansion: the new chunks are protected at once, unless the base grew REGROW_CHUNKS or more since staff
        confirmed it, or src brings an owner the base did not have: then it waits for staff again (regrow), and
        the chunks protected so far stay protected meanwhile."""
        now = self.now()
        was_owners = self.owners_of(target)
        owners = list(dict.fromkeys([*was_owners, *self.owners_of(src)]))
        # a builder the base did not have yet means a new owner (owner ids change when a player joins or leaves a
        # team, the builders do not)
        new_builders = [u for u in src.get("placers") or [] if u not in (target.get("placers") or [])]
        new_owners = [o for o in owners if o not in was_owners] if new_builders else []
        if target.get("status") == "pending" and not new_builders and src["owner"] != target["owner"]:
            # the same builders under a newer owner id: that is the one the plugin knows now
            owners = [src["owner"], *(o for o in owners if o != src["owner"])]
            target.update(owner=src["owner"], ownerName=src.get("ownerName") or target.get("ownerName", ""))
        names = {**(src.get("ownerNames") or {}), **(target.get("ownerNames") or {})}
        for o, n in ((target["owner"], target.get("ownerName")), (src["owner"], src.get("ownerName"))):
            if n:
                names.setdefault(o, n)
        placers = list(dict.fromkeys([*(target.get("placers") or []), *(src.get("placers") or [])]))
        counts, chunk_markers = dict(target.get("counts") or {}), dict(target.get("chunkMarkers") or {})
        for k, n in (src.get("counts") or {}).items():
            counts[k] = max(counts.get(k, 0), n)
        for k, n in (src.get("chunkMarkers") or {}).items():
            chunk_markers[k] = max(chunk_markers.get(k, 0), n)
        target.update(owners=owners, ownerNames=names, placers=placers, counts=counts, chunkMarkers=chunk_markers,
                      claimed=bool(target.get("claimed") or src.get("claimed")), rev=target.get("rev", 0) + 1,
                      kind="expansion" if "expansion" in (target.get("kind"), src.get("kind")) else "base")
        src_chunks = self._det_chunks(src)
        entry = {"merged": src["id"], "owner": src["owner"], "time": now}
        if src.get("status") == "confirmed":
            self._merge_both_protected(target, src, now)
            entry["protected"] = True
        elif target.get("status") == "confirmed":
            have = self._det_chunks(target)
            claimed = self.claimed_chunks()
            grow = [k for k in src_chunks if k not in have and k not in claimed]
            base = int(target.get("confirmedSize") or len(have))
            target["confirmedSize"] = base
            offered = have + grow
            target["chunks"] = sorted(set(target.get("chunks") or []) | set(grow))
            entry["grew"] = grow
            if new_owners or len(offered) - base >= REGROW_CHUNKS:
                # back to staff; the plugin keeps protecting what it has (no claims.base)
                target["regrow"] = {"from": base, "protected": have, "owners": was_owners, "newOwners": new_owners,
                                    "time": now}
                for k in ("offered", "unticked"):
                    target.pop(k, None)
                target["chunks"] = sorted(set(offered) - set(target.get("added") or []))
                target["status"] = "pending"
                entry["regrow"] = True
            else:
                target["offered"] = offered
                if grow:
                    self._push_base(target, offered, now)
        else:
            target["chunks"] = sorted(set(target.get("chunks") or []) | set(src.get("chunks") or []))
            added = sorted(set(target.get("added") or []) | set(src.get("added") or []))
            if added:
                target["added"] = added
        refused = {**(src.get("refused") or {}), **(target.get("refused") or {})}
        for k in self._det_chunks(target) + list(target.get("chunks") or []):
            refused.pop(k, None)
        target["refused"] = refused
        self._summarize(target, src)
        target.setdefault("history", []).append(entry)
        target["price"] = self.price(target)
        src.update(status="merged", mergedInto=target["id"], decidedBy="auto", decidedAt=now, rev=src.get("rev", 0) + 1)

    def _summarize(self, target: dict, src: dict | None = None) -> None:
        """Blocks, markers, centre... of a merged base, counted again from the index (overlapping chunks once);
        without the index (tests) the two summaries are added up."""
        if self.placements is not None:
            target.update(detector.summarize(self.placements, self.state(), target))
            return
        if src is None:
            return
        markers = dict(target.get("markers") or {})
        for k, n in (src.get("markers") or {}).items():
            markers[k] = markers.get(k, 0) + n
        ys = [*(target.get("yRange") or []), *(src.get("yRange") or [])] or [0]
        target.update(markers=markers, blocks=target.get("blocks", 0) + src.get("blocks", 0),
                      beds=target.get("beds", 0) + src.get("beds", 0),
                      footprint=target.get("footprint", 0) + src.get("footprint", 0),
                      score=max(target.get("score", 0), src.get("score", 0)), yRange=[min(ys), max(ys)])

    @staticmethod
    def _mergeable(target: dict, src: dict, later: bool) -> bool:
        """src may go into target: a waiting one into a protected one or into an older waiting one, a protected one
        into an older protected one. A protected base waiting for staff again (regrow) is never merged away."""
        if src.get("regrow"):
            return False
        if src.get("status") == "pending":
            return target.get("status") == "confirmed" or later
        return src.get("status") == "confirmed" and target.get("status") == "confirmed" and later

    def _merge_both_protected(self, target: dict, src: dict, now: int) -> None:
        """Two protected bases that touch: one base with every chunk and owner, still protected (staff confirmed
        both); growth counts from both sizes together. The plugin drops src's bases and gets target's again."""
        have = self._det_chunks(target)
        theirs = [k for k in self._det_chunks(src) if k not in have]
        target["offered"] = have + theirs
        target["chunks"] = sorted(set(target.get("chunks") or []) | set(src.get("chunks") or []))
        added = sorted(set(target.get("added") or []) | set(src.get("added") or []))
        if added:
            target["added"] = added
        target["confirmedSize"] = int(target.get("confirmedSize") or len(have)) + \
            int(src.get("confirmedSize") or len(self._det_chunks(src)))
        denied = {**(src.get("deniedChunks") or {}), **(target.get("deniedChunks") or {})}
        if denied:
            target["deniedChunks"] = denied
        self._push_base(src, [], now)
        self._push_base(target, target["offered"], now)

    def _merge_waiting(self) -> list:
        """Merges waiting detections into an open one they touch (see _same_build): protected bases first (an
        auto-expansion), else the oldest waiting one. Returns [(merged id, into id)]."""
        out = []
        with self._lock:
            changed = True
            while changed:
                changed = False
                open_ = sorted((d for d in self.detections() if d.get("status") in detector.OPEN_STATUSES),
                               key=lambda d: (d.get("status") != "confirmed", d.get("created", 0), d["id"]))
                for i, target in enumerate(open_):
                    src = next((d for d in open_ if d is not target and self._mergeable(target, d, open_.index(d) > i)
                                and self._same_build(target, d)), None)
                    if src is None:
                        continue
                    was = target.get("status")
                    self._merge_into(target, src)
                    self._save(src)
                    self._save(target)
                    out = [(s, target["id"] if t == src["id"] else t) for s, t in out] + [(src["id"], target["id"])]
                    self.log({"event": "merged", "id": src["id"], "into": target["id"], "owner": target["owner"],
                              "owners": len(self.owners_of(target)), "chunks": len(self._det_chunks(target)),
                              **({"regrow": True} if was == "confirmed" and target.get("status") == "pending" else {})})
                    changed = True
                    break
        return out

    def merge_waiting(self) -> int:
        """On start: merges touching open detections stored before (see _merge_waiting). Returns how many."""
        merged = self._merge_waiting()
        self._emit_merged(merged)
        return len(merged)

    def _emit_merged(self, merged: list) -> None:
        for det_id in [s for s, _ in merged] + sorted({t for _, t in merged}):
            self._emit("decided", self.get(det_id))

    # ------------------------------------------------------------------ the plugin's protected bases

    @staticmethod
    def _base_id(det: dict, owner: str) -> str:
        """The plugin keeps one base per id and owner: the detection id for its first owner, the id plus a hash of
        the owner for every other one."""
        if owner == det["owner"]:
            return det["id"]
        return f"{det['id']}.{hashlib.sha1(owner.encode()).hexdigest()[:8]}"

    def _current_owners(self, det: dict) -> list:
        """The base's owners as the plugin knows them now: a player who joined a team counts as that team, a team
        that is gone no longer counts (unless that leaves nobody). Unchanged before the plugin's first state push."""
        state = self.state()
        if not state.get("received"):
            return self.owners_of(det)
        teams = state.get("teams") or {}
        team_of = {str(m).lower(): f"team:{t}" for t, ms in teams.items() for m in ms}
        out = []
        for o in self.owners_of(det):
            kind, ident = o.split(":", 1)
            now_o = team_of.get(ident, o) if kind == "player" else o if ident in teams else None
            if now_o and now_o not in out:
                out.append(now_o)
        if det["owner"] in out:
            out.remove(det["owner"])
            out.insert(0, det["owner"])
        return out or self.owners_of(det)

    def _push_base(self, det: dict, chunks, now: int) -> None:
        """Sends the base to the plugin, once per owner (claims.base replaces by id); no chunks takes it away.
        Owners sent before but no longer in the base get theirs taken away. det["pushed"] = {id: owner}."""
        want = {self._base_id(det, o): o for o in self._current_owners(det)} if chunks else {}
        old = dict(det.get("pushed") or {})
        if not old and not chunks:
            old = {det["id"]: det["owner"]}  # stored before pushed existed
        for bid, o in want.items():
            self.push_command(QUEUE, {"type": "claims.base", "id": bid, "owner": o, "chunks": list(chunks), "time": now})
        for bid, o in old.items():
            if bid not in want:
                self.push_command(QUEUE, {"type": "claims.base", "id": bid, "owner": o, "chunks": [], "time": now})
        det["pushed"] = want
        self.push_command(QUEUE, {"type": "claims.refresh", "time": now})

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

    def check_added(self, det: dict, added, keep=()) -> list:
        """Chunks staff add to a base by hand (clicked on the map): same world, each one touching the base or another
        added chunk (8-neighbours), not claimed, not in someone else's base and not next to a protected area. keep =
        the base's chunks they must touch. Returns them sorted; raises ClaimsError naming the first bad one."""
        added = sorted({str(k) for k in added or ()})
        if len(added) > MAX_ADDED:
            raise ClaimsError(f"at most {MAX_ADDED} chunks at once")
        state = self.state()
        owners = detector.Owners(state)
        claimed = self.claimed_chunks()
        others = {k for d in self.detections() if d["id"] != det["id"] and d.get("status") in detector.OPEN_STATUSES
                  for k in self._det_chunks(d)}
        for k in added:
            if not CHUNK_RE.match(k):
                raise ClaimsError(f"bad chunk {k}")
            world, cx, cz = detector.dec(k)
            if world != det["world"]:
                raise ClaimsError(f"{k} is in another world than the base")
            if k in claimed:
                raise ClaimsError(f"{k} is claimed")
            if k in others:
                raise ClaimsError(f"{k} is in the base of someone else")
            if owners.near_region(world, cx, cz):
                raise ClaimsError(f"{k} is next to a protected area")
        joined, todo = set(keep), set(added) - set(keep)
        while todo:
            step = {k for k in todo if any(detector.enc(*nb) in joined for nb in detector.neighbours8(*detector.dec(k)))}
            if not step:
                raise ClaimsError(f"{sorted(todo)[0]} does not touch the base")
            joined |= step
            todo -= step
        return [k for k in added if k not in set(keep)]

    _det_chunks = staticmethod(detector.det_chunks)

    def add_chunks(self, det_id: str, staff: str, chunks) -> dict:
        return self.edit_chunks(det_id, staff, added=chunks)

    def edit_chunks(self, det_id: str, staff: str, added=(), removed=()) -> dict:
        """Staff change a confirmed base: add chunks next to it (check_added) and take chunks off. The plugin gets the
        whole base again (claims.base replaces by id). Taking every chunk off is reopen, not an edit."""
        with self._lock:
            det = self.get(det_id)
            if det is None:
                raise ClaimsError("unknown detection")
            if det.get("status") != "confirmed":
                raise ClaimsError("only a confirmed base is edited; reopen a denied one first, and confirm a waiting one")
            have = self._det_chunks(det)
            removed = sorted({str(k) for k in removed or ()})
            if any(k not in have for k in removed):
                raise ClaimsError("only chunks of the base can be taken off")
            left = [k for k in have if k not in removed]
            if not left:
                raise ClaimsError("that takes every chunk off: reopen the base instead")
            new = self.check_added(det, added, left) if added else []
            if not new and not removed:
                raise ClaimsError("no new chunks")
            now = self.now()
            det.update(offered=left + new, added=sorted((set(det.get("added") or []) | set(new)) - set(removed)),
                       price=self.price(det, left + new), rev=det.get("rev", 0) + 1)
            det.setdefault("history", []).append({"by": staff, "added": new, "removed": removed, "time": now})
            det["confirmedSize"] = len(det["offered"])  # staff chose this size: growth counts from here
            self._push_base(det, det["offered"], now)
            self._save(det)
        self.log({"event": "edit", "id": det_id, "staff": staff, "owner": det["owner"], "added": new, "removed": removed})
        self._emit("decided", det)
        return self._merge_after(det)

    def reopen(self, det_id: str, staff: str) -> dict:
        """A denied or confirmed base goes back to waiting, so staff can change it and confirm it later. A confirmed
        one leaves the plugin's protected bases (claims.base with no chunks); while waiting it still counts as a base
        for the raid checks, like every waiting detection."""
        with self._lock:
            det = self.get(det_id)
            if det is None:
                raise ClaimsError("unknown detection")
            was = det.get("status")
            if was not in ("denied", "confirmed"):
                raise ClaimsError(f"only a denied or confirmed base can be reopened, this one is {was}")
            mine = set(self._det_chunks(dict(det, status="pending")))
            for other in self.detections():
                if other["id"] != det_id and other.get("status") in detector.OPEN_STATUSES and \
                        mine & set(self._det_chunks(other)):
                    raise ClaimsError(f"detection {other['id']} covers these chunks now: open that one")
            now = self.now()
            det.setdefault("history", []).append({"by": staff, "reopened": was, "decidedBy": det.get("decidedBy"),
                                                  "time": now})
            for k in ("decidedBy", "decidedAt", "offered", "unticked"):
                det.pop(k, None)
            det.pop("confirmedSize", None)
            det.update(status="pending", price=self.price(det), rev=det.get("rev", 0) + 1)
            if was == "confirmed":
                self._push_base(det, [], now)
            self._save(det)
        self.log({"event": "reopen", "id": det_id, "staff": staff, "owner": det["owner"], "was": was})
        self._emit("decided", det)
        return det

    def _recount(self, det: dict) -> None:
        """Counts per chunk as they stand now (without liquids), when the CoreProtect index is there."""
        if self.placements is None:
            return
        counts, markers = detector.recount(self.placements, self.state(), det)
        det.update(counts=counts, chunkMarkers=markers, countsV=detector.COUNTS_VERSION)

    def decide(self, det_id: str, staff: str, action: str, unticked=(), added=()) -> dict:
        """Staff confirm or deny a pending detection. Confirm protects its chunks (against claimed players) minus
        unticked ones and minus chunks another owner claimed in the meantime, plus chunks staff added on the map
        (check_added). Nothing is offered to the player: a confirmed base only shows in their /claim menu."""
        if action not in ("confirm", "deny"):
            raise ClaimsError("action must be confirm or deny")
        with self._lock:
            det = self.get(det_id)
            if det is None:
                raise ClaimsError("unknown detection")
            if det.get("status") != "pending":
                raise ClaimsError(f"already {det.get('status')} by {det.get('decidedBy') or 'someone'}")
            now = self.now()
            keep = self._det_chunks(det)  # what was found plus what staff added earlier (a reopened base)
            if action == "deny" and det.get("regrow"):
                # staff deny the growth of a protected base: it stays protected as it was; the chunks it grew come
                # back only after 50 more blocks or a new marker there, like a denied base
                rg = det.pop("regrow")
                grown = [k for k in keep if k not in rg["protected"]]
                self._recount(det)
                denied = det.setdefault("deniedChunks", {})
                for k in grown:
                    denied[k] = [(det.get("counts") or {}).get(k, 0), (det.get("chunkMarkers") or {}).get(k, 0)]
                det["owners"] = rg["owners"]
                det["chunks"] = [k for k in det.get("chunks") or [] if k not in grown]
                if det.get("added"):
                    det["added"] = [k for k in det["added"] if k not in grown]
                det.setdefault("history", []).append({"by": staff, "deniedGrowth": grown, "time": now})
                det.update(status="confirmed", offered=rg["protected"], confirmedSize=len(rg["protected"]),
                           rev=det.get("rev", 0) + 1)
                self._save(det)
            elif action == "deny":
                det.update(status="denied", decidedBy=staff, decidedAt=now)
                self._recount(det)  # a later detection there needs 50 blocks or a marker more than now
                if det.get("pushed"):
                    self._push_base(det, [], now)
                self._save(det)
            else:
                unticked = {str(u) for u in unticked or ()}
                claimed = self.claimed_chunks()
                extra = self.check_added(det, added, keep) if added else []
                offer = [k for k in keep if k not in unticked and k not in claimed] + extra
                gone = [k for k in keep if k not in unticked and k not in offer]
                if not offer:
                    raise ClaimsError("no chunks left to offer")
                if extra:
                    det["added"] = sorted(set(det.get("added") or []) | set(extra))
                if det.pop("regrow", None) is not None:
                    det.setdefault("history", []).append({"by": staff, "confirmedGrowth": True, "time": now})
                det.update(status="confirmed", decidedBy=staff, decidedAt=now, offered=offer, confirmedSize=len(offer),
                           unticked=sorted(unticked & set(keep)), price=self.price(det, offer))
                for k in gone:
                    det.setdefault("refused", {})[k] = "taken"
                self._push_base(det, offer, now)
                self._save(det)
        self.log({"event": action, "id": det_id, "staff": staff, "owner": det["owner"],
                  "chunks": len(det.get("offered") or det["chunks"])})
        self._emit("decided", det)
        return self._merge_after(det)

    def _merge_after(self, det: dict) -> dict:
        """After a staff decision: a base that touches another open one now merges with it. Returns det as stored
        (merged into another one, when that one is older)."""
        merged = self._merge_waiting()
        self._emit_merged(merged)
        return self.get(det["id"]) if merged else det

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

    def marker_spots(self, det: dict) -> list:
        """[[x, y, z, MARKER], ...]: the owner's beds, chests, furnaces... standing now in the base's chunks, for the
        map. Empty without the CoreProtect index."""
        if self.placements is None:
            return []
        owners = detector.Owners(self.state())
        mine = set(self.owners_of(det))
        out = []
        for k in self._det_chunks(det):
            for packed, (uuid, _ms, material) in self.placements.entries(*detector.dec(k)).items():
                if owners.owner(uuid) in mine and detector.is_marker(material):
                    out.append([*detector.unpack(packed), detector.marker_name(material)])
        return out

    # ------------------------------------------------------------------ staff teleport (site button)

    def request_tp(self, det_id: str, player: str) -> str:
        """Queue a teleport of the staff member (their Minecraft name) to a base; the plugin answers on
        /claims/tp-result. Refused while the plugin has not said it can (state.features has no "tp")."""
        det = self.get(det_id)
        if det is None:
            raise ClaimsError("unknown detection")
        if "tp" not in (self.state().get("features") or []):
            raise ClaimsError("the server does not know the teleport button yet (it comes with the next restart)")
        x, y, z = det.get("tp") or det.get("center") or [0, 64, 0]
        rid = hashlib.sha1(f"{det_id}|{player}|{self.now()}".encode()).hexdigest()[:12]
        now = self.now()
        with self._lock:
            self._tp = {k: v for k, v in self._tp.items() if now - v["at"] < 600_000}
            self._tp[rid] = {"status": "sent", "detail": "", "at": now}
        self.push_command(QUEUE, {"type": "claims.tp", "id": rid, "player": player, "world": det["world"],
                                  "x": int(x), "y": int(y), "z": int(z), "ownerName": det.get("ownerName") or "",
                                  "time": now})
        self.log({"event": "tp", "id": det_id, "staff": player, "request": rid})
        return rid

    def tp_result(self, body: dict) -> dict:
        rid = str(body.get("id", ""))
        with self._lock:
            if rid not in self._tp:
                return {"ok": False}
            self._tp[rid].update(status="done" if body.get("ok") is True else "failed", detail=str(body.get("detail", ""))[:200])
        return {"ok": True}

    def tp_status(self, rid: str) -> dict | None:
        with self._lock:
            got = self._tp.get(rid)
            return dict(got) if got else None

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
                out.update(self._det_chunks(d))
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
