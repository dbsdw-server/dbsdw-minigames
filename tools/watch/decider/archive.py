"""The flag archive: every Vulcan flag the plugin streams in, plus the queries behind cheats.dbsdw.com.

Input comes from POST /flags ({"server", "flags": [...]}, see FlagStream.java). Every value is checked and
clipped here, because the site shows it to staff. Queries never build SQL from user text: filters map to fixed
clauses with bound parameters.
"""
from __future__ import annotations

import json
import re
import time

from db import Database

NAME = re.compile(r"^[A-Za-z0-9_.*-]{1,32}$")  # Bedrock names via Floodgate carry a prefix like "."
UUID = re.compile(r"^[0-9a-fA-F-]{32,36}$")
SERVER = re.compile(r"^[A-Za-z0-9_-]{1,32}$")
MAX_FLAGS_PER_BATCH = 2000
MAX_TEXT = 300
HOUR = 3_600_000
DAY = 24 * HOUR

NUMERIC = ("tps", "speed", "max_speed", "dy", "reach", "cps", "yaw_snap", "x", "y", "z")
INTEGER = ("vl", "max_vl", "ping", "tping", "protocol")
COLUMNS = ("t", "server", "uuid", "player", "check_name", "category", "vl", "max_vl", "experimental", "info",
           "ping", "tping", "tps", "brand", "protocol", "gamemode", "situation", "speed", "max_speed", "dy",
           "ground", "reach", "cps", "yaw_snap", "world", "x", "y", "z", "source")


def now_ms() -> int:
    return int(time.time() * 1000)


def _text(v, limit: int = 64) -> str:
    s = "" if v is None else str(v)
    s = "".join(ch for ch in s if ch.isprintable())
    return s[:limit]


def _num(v):
    if isinstance(v, bool) or not isinstance(v, (int, float)):
        return None
    if v != v or v in (float("inf"), float("-inf")):
        return None
    return float(v)


def _int(v):
    n = _num(v)
    return None if n is None else int(n)


COMBAT = ("killaura", "reach", "aim", "autoclicker", "criticals", "hitbox", "velocity", "fastbow", "noswing")


def category_of(check: str) -> str:
    """Vulcan's category for a check name, for flags that came without one (older cases)."""
    c = check.lower().replace(" ", "")
    return "combat" if any(c.startswith(k) for k in COMBAT) else "movement"


def clean_flag(server: str, f: dict, source: str = "live") -> tuple | None:
    """One flag as a row for the flags table, or None when it is unusable."""
    if not isinstance(f, dict):
        return None
    t, uuid, player, check = f.get("t"), str(f.get("uuid", "")), str(f.get("player", "")), f.get("check")
    if not isinstance(t, int) or isinstance(t, bool) or not UUID.match(uuid) or not NAME.match(player):
        return None
    if not isinstance(check, str) or not check.strip():
        return None
    situation = f.get("situation")
    if isinstance(situation, str):
        situation = [s for s in situation.replace(" ", "").split(",") if s]
    if not isinstance(situation, list):
        situation = []
    sit = ",".join(sorted({_text(s, 24) for s in situation if isinstance(s, str) and s and s != "none"}))[:MAX_TEXT]
    row = {
        "t": t, "server": server, "uuid": uuid.lower(), "player": player, "check_name": _text(check, 48),
        "category": _text(f.get("category"), 24).lower() or category_of(str(check)), "experimental": 1 if f.get("experimental") is True else 0,
        "info": _text(f.get("info"), MAX_TEXT), "brand": _text(f.get("brand"), 32) or None,
        "gamemode": _text(f.get("gamemode"), 16) or None, "situation": sit,
        "ground": None if not isinstance(f.get("ground"), bool) else int(f["ground"]),
        "world": _text(f.get("world"), 48) or None, "source": source,
    }
    for k in NUMERIC:
        row[k] = _num(f.get(k))
    for k in INTEGER:
        row[k] = _int(f.get(k))
    return tuple(row[c] for c in COLUMNS)


class Archive:
    def __init__(self, db: Database):
        self.db = db

    # -- ingest ------------------------------------------------------------------------------------------------
    def add(self, batch: dict, source: str = "live") -> dict:
        """Stores a batch from the plugin. Returns {"stored", "skipped"}; raises ValueError for a bad batch."""
        if not isinstance(batch, dict):
            raise ValueError("batch must be an object")
        server = str(batch.get("server", ""))
        if not SERVER.match(server):
            raise ValueError("bad server")
        flags = batch.get("flags")
        if not isinstance(flags, list) or len(flags) > MAX_FLAGS_PER_BATCH:
            raise ValueError(f"flags must be a list of at most {MAX_FLAGS_PER_BATCH}")
        rows = [r for r in (clean_flag(server, f, source) for f in flags) if r is not None]
        stored = self._insert(rows)
        return {"stored": stored, "skipped": len(flags) - len(rows) + (len(rows) - stored)}

    def _insert(self, rows: list[tuple]) -> int:
        if not rows:
            return 0
        placeholders = ",".join("?" * len(COLUMNS))
        stored = 0
        with self.db.write() as c:
            for row in rows:
                cur = c.execute(f"INSERT OR IGNORE INTO flags ({','.join(COLUMNS)}) VALUES ({placeholders})", row)
                if cur.rowcount != 1:
                    continue
                stored += 1
                t, uuid, player = row[0], row[2], row[3]
                c.execute("""INSERT INTO players (uuid, name, first_seen, last_seen, flags) VALUES (?, ?, ?, ?, 1)
                             ON CONFLICT(uuid) DO UPDATE SET
                               name = CASE WHEN excluded.last_seen >= players.last_seen THEN excluded.name ELSE players.name END,
                               first_seen = MIN(players.first_seen, excluded.first_seen),
                               last_seen = MAX(players.last_seen, excluded.last_seen),
                               flags = players.flags + 1""", (uuid, player, t, t))
        return stored

    def import_cases(self, store) -> int:
        """One-off: the flags inside cases stored before the archive existed, so it does not start empty."""
        if self.db.meta("imported_cases"):
            return 0
        total = 0
        for case_id in store.case_ids():
            try:
                case = store.load_case(case_id)
            except (OSError, ValueError):
                continue
            cp = case.get("checkpoint") or {}
            flags = []
            for f in cp.get("flags") or []:
                if isinstance(f, dict):
                    flags.append(dict(f, uuid=cp.get("uuid"), player=cp.get("player")))
            server = str(cp.get("server") or "survival")
            if SERVER.match(server):
                total += self._insert([r for r in (clean_flag(server, f, "case") for f in flags) if r])
        self.db.set_meta("imported_cases", str(now_ms()))
        return total

    # -- queries -----------------------------------------------------------------------------------------------
    def flags(self, player: str | None = None, uuid: str | None = None, check: str | None = None,
              category: str | None = None, situation: str | None = None, server: str | None = None,
              since: int | None = None, until: int | None = None, before_id: int | None = None,
              after_id: int | None = None, limit: int = 100) -> dict:
        """Flags newest first, with a cursor for the next page (before_id) or only newer ones (after_id, live)."""
        where, params = [], []
        if uuid:
            where.append("uuid = ?")
            params.append(uuid.lower())
        elif player:
            where.append("uuid IN (SELECT uuid FROM players WHERE name = ? COLLATE NOCASE)")
            params.append(player)
        if check:
            where.append("check_name = ?")
            params.append(check)
        if category:
            where.append("category = ?")
            params.append(category.lower())
        if situation:
            where.append("(',' || situation || ',') LIKE ?")
            params.append(f"%,{situation.replace('%', '').replace('_', '')},%")
        if server:
            where.append("server = ?")
            params.append(server)
        if since is not None:
            where.append("t >= ?")
            params.append(int(since))
        if until is not None:
            where.append("t < ?")
            params.append(int(until))
        if before_id is not None:
            where.append("id < ?")
            params.append(int(before_id))
        if after_id is not None:
            where.append("id > ?")
            params.append(int(after_id))
        limit = max(1, min(500, int(limit)))
        sql = "SELECT * FROM flags" + (" WHERE " + " AND ".join(where) if where else "") + " ORDER BY id DESC LIMIT ?"
        rows = [row_dict(r) for r in self.db.query(sql, (*params, limit + 1))]
        more = len(rows) > limit
        rows = rows[:limit]
        return {"flags": rows, "next": rows[-1]["id"] if more and rows else None}

    def facets(self, days: int = 30) -> dict:
        """The checks, categories, situations and servers seen lately, with counts, for the filter menus."""
        since = now_ms() - days * DAY
        checks = [dict(name=r[0], category=r[1], count=r[2]) for r in self.db.query(
            "SELECT check_name, category, COUNT(*) FROM flags WHERE t >= ? GROUP BY check_name ORDER BY 3 DESC",
            (since,))]
        categories = [dict(name=r[0], count=r[1]) for r in self.db.query(
            "SELECT category, COUNT(*) FROM flags WHERE t >= ? GROUP BY category ORDER BY 2 DESC", (since,))]
        servers = [r[0] for r in self.db.query("SELECT DISTINCT server FROM flags")]
        counts: dict[str, int] = {}
        for r in self.db.query("SELECT situation FROM flags WHERE t >= ? AND situation != ''", (since,)):
            for s in r[0].split(","):
                counts[s] = counts.get(s, 0) + 1
        situations = [dict(name=k, count=v) for k, v in sorted(counts.items(), key=lambda kv: -kv[1])]
        return {"checks": checks, "categories": categories, "situations": situations, "servers": servers}

    def overview(self, now: int | None = None) -> dict:
        now = now or now_ms()
        day, week = now - DAY, now - 7 * DAY
        first_hour = (week // HOUR) * HOUR
        hourly = {r[0]: {"total": r[1], "movement": r[2], "combat": r[3]} for r in self.db.query(
            """SELECT (t / ?) * ?, COUNT(*), SUM(category = 'movement'), SUM(category = 'combat')
               FROM flags WHERE t >= ? GROUP BY 1""", (HOUR, HOUR, first_hour))}
        hours = []
        for h in range(first_hour, now + 1, HOUR):
            v = hourly.get(h, {"total": 0, "movement": 0, "combat": 0})
            hours.append([h, v["total"], v["movement"] or 0, v["combat"] or 0])
        top_players = [dict(uuid=r[0], name=r[1], count=r[2], checks=r[3]) for r in self.db.query(
            """SELECT f.uuid, p.name, COUNT(*), COUNT(DISTINCT f.check_name) FROM flags f
               JOIN players p ON p.uuid = f.uuid WHERE f.t >= ? GROUP BY f.uuid ORDER BY 3 DESC LIMIT 10""", (day,))]
        top_checks = [dict(name=r[0], category=r[1], count=r[2], players=r[3]) for r in self.db.query(
            """SELECT check_name, category, COUNT(*), COUNT(DISTINCT uuid) FROM flags WHERE t >= ?
               GROUP BY check_name ORDER BY 3 DESC LIMIT 10""", (day,))]
        totals = self.db.one("""SELECT COUNT(*) AS all_time,
                                       SUM(t >= ?) AS day, SUM(t >= ?) AS week,
                                       COUNT(DISTINCT CASE WHEN t >= ? THEN uuid END) AS players_day
                                FROM flags""", (day, week, day))
        return {"now": now, "hours": hours, "top_players": top_players, "top_checks": top_checks,
                "totals": {k: totals[k] or 0 for k in ("all_time", "day", "week", "players_day")}}

    def players(self, q: str | None = None, sort: str = "recent", limit: int = 50, offset: int = 0) -> dict:
        order = {"recent": "last_seen DESC", "flags": "flags DESC", "name": "name COLLATE NOCASE ASC",
                 "week": "week DESC, last_seen DESC"}.get(sort, "last_seen DESC")
        where, params = "", []
        if q:
            where = "WHERE name LIKE ? ESCAPE '\\' COLLATE NOCASE"
            params.append("%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%")
        week = now_ms() - 7 * DAY
        limit, offset = max(1, min(200, int(limit))), max(0, int(offset))
        rows = self.db.query(
            f"""SELECT uuid, name, first_seen, last_seen, flags,
                       (SELECT COUNT(*) FROM flags f WHERE f.uuid = players.uuid AND f.t >= ?) AS week
                FROM players {where} ORDER BY {order} LIMIT ? OFFSET ?""", (week, *params, limit + 1, offset))
        items = [dict(r) for r in rows[:limit]]
        total = self.db.one(f"SELECT COUNT(*) FROM players {where}", params)[0]
        return {"players": items, "total": total, "more": len(rows) > limit}

    def player(self, uuid: str) -> dict | None:
        p = self.db.one("SELECT * FROM players WHERE uuid = ?", (uuid.lower(),))
        if p is None:
            return None
        checks = [dict(name=r[0], category=r[1], count=r[2], max_vl=r[3], last=r[4]) for r in self.db.query(
            """SELECT check_name, category, COUNT(*), MAX(vl), MAX(t) FROM flags WHERE uuid = ?
               GROUP BY check_name ORDER BY 3 DESC""", (p["uuid"],))]
        start = ((now_ms() - 30 * DAY) // DAY) * DAY
        daily = {r[0]: [r[1], r[2] or 0, r[3] or 0] for r in self.db.query(
            """SELECT (t / ?) * ?, COUNT(*), SUM(category = 'movement'), SUM(category = 'combat') FROM flags
               WHERE uuid = ? AND t >= ? GROUP BY 1""", (DAY, DAY, p["uuid"], start))}
        days = [[d, *daily.get(d, [0, 0, 0])] for d in range(start, now_ms() + 1, DAY)]
        last = self.db.one("""SELECT brand, protocol FROM flags WHERE uuid = ? AND brand IS NOT NULL
                              ORDER BY id DESC LIMIT 1""", (p["uuid"],))
        ping = self.db.one("SELECT AVG(ping) FROM (SELECT ping FROM flags WHERE uuid = ? AND ping IS NOT NULL "
                           "ORDER BY id DESC LIMIT 200)", (p["uuid"],))[0]
        info = {"brand": last["brand"] if last else None, "protocol": last["protocol"] if last else None,
                "ping": ping} if (last or ping is not None) else None
        situations: dict[str, int] = {}
        for r in self.db.query("SELECT situation FROM flags WHERE uuid = ? AND situation != ''", (p["uuid"],)):
            for s in r[0].split(","):
                situations[s] = situations.get(s, 0) + 1
        return {"player": dict(p), "checks": checks, "days": days,
                "client": {"brand": info["brand"], "protocol": info["protocol"],
                           "ping": round(info["ping"]) if info["ping"] is not None else None} if info else None,
                "situations": sorted(situations.items(), key=lambda kv: -kv[1])[:12]}

    def export(self, limit: int = 50_000, **filters):
        """Rows for a CSV download, newest first, with the same filters as flags()."""
        before = None
        left = max(1, min(200_000, int(limit)))
        while left > 0:
            page = self.flags(before_id=before, limit=min(500, left), **filters)
            yield from page["flags"]
            left -= len(page["flags"])
            if not page["next"]:
                return
            before = page["next"]

    def last_server(self, uuid: str) -> str | None:
        row = self.db.one("SELECT server FROM flags WHERE uuid = ? ORDER BY id DESC LIMIT 1", (uuid.lower(),))
        return row["server"] if row else None

    # -- staff notes ------------------------------------------------------------------------------------------
    def notes(self, kind: str, target: str) -> list[dict]:
        return [dict(r) for r in self.db.query("SELECT * FROM notes WHERE kind = ? AND target = ? ORDER BY t DESC",
                                               (kind, target.lower() if kind == "player" else target))]

    def add_note(self, kind: str, target: str, user: str, text: str) -> dict:
        if kind not in ("player", "case"):
            raise ValueError("kind must be player or case")
        text = "".join(ch for ch in str(text) if ch.isprintable() or ch == "\n").strip()
        if not text:
            raise ValueError("Een lege notitie bewaar ik niet.")
        if len(text) > 2000:
            raise ValueError("Notitie te lang (max 2000 tekens).")
        target = target.lower() if kind == "player" else target
        with self.db.write() as c:
            cur = c.execute("INSERT INTO notes (t, user, kind, target, text) VALUES (?, ?, ?, ?, ?)",
                            (now_ms(), user, kind, target, text))
        return dict(self.db.one("SELECT * FROM notes WHERE id = ?", (cur.lastrowid,)))

    def delete_note(self, note_id: int, user: str, admin: bool) -> bool:
        row = self.db.one("SELECT user FROM notes WHERE id = ?", (int(note_id),))
        if row is None:
            return False
        if row["user"].lower() != user.lower() and not admin:
            raise PermissionError("Alleen de schrijver of een admin mag deze notitie wissen.")
        with self.db.write() as c:
            c.execute("DELETE FROM notes WHERE id = ?", (int(note_id),))
        return True

    def flags_between(self, uuid: str, start: int, end: int) -> list[dict]:
        """Flags of one player in a time window (for the 3D replay)."""
        return [row_dict(r) for r in self.db.query(
            "SELECT * FROM flags WHERE uuid = ? AND t >= ? AND t <= ? ORDER BY t", (uuid.lower(), start, end))]


def row_dict(r) -> dict:
    d = dict(r)
    d["check"] = d.pop("check_name")
    d["situation"] = [s for s in (d.get("situation") or "").split(",") if s]
    d["experimental"] = bool(d.get("experimental"))
    if d.get("ground") is not None:
        d["ground"] = bool(d["ground"])
    return {k: v for k, v in d.items() if v is not None}


def dumps(obj) -> str:
    return json.dumps(obj, separators=(",", ":"))
