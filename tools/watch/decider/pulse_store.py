"""DbsdwPulse data: what players do on survival and minigames, in its own SQLite file (pulse.db).

The DbsdwPulse plugin (one per server) sends whole sessions: every 5 minutes while a session runs (``final`` false)
and once more when the player leaves (``final`` true). Each upload holds the session's running totals, so a repeat
or a late duplicate simply overwrites the same rows; nothing is ever added twice.

Session JSON (POST /pulse/sessions, ``{"server": "survival", "sessions": [...]}``)::

    id          the plugin's session id (unique), uuid, name, server
    start, end  epoch ms (end null while running), final (bool)
    quit        quit | kick | timeout | stop | null, quit_detail (short text: kick reason class)
    brand, protocol, locale, host
    ping_avg, ping_max (ms), tps_min (lowest region TPS the player sat in)
    active_s, afk_s, alone_s
    counters    {key: int}            e.g. "cmd:quests": 3, "stat:walk_cm": 51234, "death": 1
    moments     [{t, kind, detail, last10}]   notable events; last10 = in the 10 minutes before the quit
    social      {uuid: {name, near_s, msgs}}  time spent near another player, private messages to them
    snapshots   {key: {start, end}}   values read at join and at quit (quests claimed, rank, minigame wins, ...)

Privacy: no chat or message text ever arrives here; only counts and partners. Raw sessions are deleted after
``RAW_DAYS``; the minimal player record (name, first and last seen) is deleted ``RECORD_DAYS`` after the last visit.
An opt-out deletes everything at once and keeps only the opt-out itself.
"""
from __future__ import annotations

import json
import re
import time
from datetime import datetime, timezone

from db import Database

try:
    from zoneinfo import ZoneInfo
    LOCAL = ZoneInfo("Europe/Brussels")
except Exception:  # no tz database: fall back to UTC (days shift by an hour or two, nothing breaks)
    LOCAL = timezone.utc

RAW_DAYS = 90
RECORD_DAYS = 365
WELCOME_BACK_DAYS = 14
DAY_MS = 86_400_000

SAFE_ID = re.compile(r"^[A-Za-z0-9_.-]{1,80}$")
UUID_RE = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
NAME_RE = re.compile(r"^[A-Za-z0-9_.*-]{1,32}$")  # Bedrock names via Floodgate carry a prefix like "."
KEY_RE = re.compile(r"^[a-z0-9_:./ -]{1,80}$")
KIND_RE = re.compile(r"^[a-z0-9_]{1,40}$")
SERVER_RE = re.compile(r"^[a-z0-9_-]{1,32}$")
QUITS = ("quit", "kick", "timeout", "stop")
# What happened at the AuthMe login screen (DbsdwPulse AuthWatch): one event per visit.
AUTH_KINDS = {
    "ok": "Ingelogd",
    "wrong_password": "Fout wachtwoord",
    "timeout": "Te lang op het loginscherm",
    "login_cancel": "Login geannuleerd",
    "register_cancel": "Registreren geannuleerd",
    "closed": "Spel gesloten op het loginscherm",
    "left": "Weg zonder in te loggen",
    "kicked": "Gekickt voor het inloggen",
}
AUTH_FAILS = ("wrong_password", "timeout", "login_cancel", "closed", "left")  # "kicked" (whitelist, ban) is not
MAX_COUNTERS, MAX_MOMENTS, MAX_SOCIAL, MAX_SNAPSHOTS, MAX_SESSIONS = 800, 300, 100, 60, 200

# Why a player stopped: the options of the welcome-back dialog, the model's stop_reason and staff labels.
STOP_REASONS = {
    "progress_wall": "Niets meer te doen / vast in de progressie",
    "friends_left": "Vrienden speelden niet meer",
    "frustration": "Frustratie (dood, items kwijt, griefing)",
    "lag_or_technical": "Lag of technische problemen",
    "false_alarm_kick": "Onterecht gekickt (anticheat)",
    "losing_streak": "Steeds verliezen",
    "confused_start": "Begin niet begrepen",
    "outside_game": "Buiten het spel (school, examens, vakantie)",
    "sanction": "Straf (ban, mute)",
    "forgot_password": "Wachtwoord vergeten (raakt niet binnen)",
    "other": "Iets anders",
}
STAY_REASONS = {
    "friends": "Vrienden", "quests_progress": "Quests en progressie", "collections": "Collections",
    "minigame_competition": "Minigames en competitie", "economy_trading": "Economie en handel",
    "building": "Bouwen", "exploring": "Verkennen", "other": "Iets anders",
}

MIGRATIONS: list[str] = [
    """
    CREATE TABLE players (
        uuid TEXT PRIMARY KEY,
        name TEXT NOT NULL,
        first_seen INTEGER NOT NULL,
        last_seen INTEGER NOT NULL,
        optout INTEGER NOT NULL DEFAULT 0,
        welcome_asked INTEGER,
        next_check INTEGER
    );
    CREATE INDEX p_name ON players (name COLLATE NOCASE);
    CREATE INDEX p_last ON players (last_seen);
    CREATE INDEX p_first ON players (first_seen);

    CREATE TABLE sessions (
        id TEXT PRIMARY KEY,
        uuid TEXT NOT NULL REFERENCES players (uuid) ON DELETE CASCADE,
        server TEXT NOT NULL,
        start INTEGER NOT NULL,
        end INTEGER,
        last INTEGER NOT NULL,
        day INTEGER NOT NULL,
        final INTEGER NOT NULL DEFAULT 0,
        quit TEXT,
        quit_detail TEXT,
        brand TEXT,
        protocol INTEGER,
        locale TEXT,
        host TEXT,
        ping_avg INTEGER,
        ping_max INTEGER,
        tps_min REAL,
        active_s INTEGER NOT NULL DEFAULT 0,
        afk_s INTEGER NOT NULL DEFAULT 0,
        alone_s INTEGER NOT NULL DEFAULT 0,
        received INTEGER NOT NULL
    );
    CREATE INDEX s_uuid ON sessions (uuid, start);
    CREATE INDEX s_start ON sessions (start);
    CREATE INDEX s_day ON sessions (day, uuid);

    CREATE TABLE counters (
        session TEXT NOT NULL REFERENCES sessions (id) ON DELETE CASCADE,
        key TEXT NOT NULL,
        value INTEGER NOT NULL,
        PRIMARY KEY (session, key)
    ) WITHOUT ROWID;
    CREATE INDEX c_key ON counters (key);

    CREATE TABLE moments (
        id INTEGER PRIMARY KEY,
        session TEXT NOT NULL REFERENCES sessions (id) ON DELETE CASCADE,
        uuid TEXT NOT NULL,
        t INTEGER NOT NULL,
        kind TEXT NOT NULL,
        detail TEXT NOT NULL DEFAULT '',
        last10 INTEGER NOT NULL DEFAULT 0
    );
    CREATE UNIQUE INDEX m_dedupe ON moments (session, t, kind, detail);
    CREATE INDEX m_uuid ON moments (uuid, t);
    CREATE INDEX m_kind ON moments (kind, t);

    CREATE TABLE social (
        session TEXT NOT NULL REFERENCES sessions (id) ON DELETE CASCADE,
        partner TEXT NOT NULL,
        partner_name TEXT,
        near_s INTEGER NOT NULL DEFAULT 0,
        msgs INTEGER NOT NULL DEFAULT 0,
        PRIMARY KEY (session, partner)
    ) WITHOUT ROWID;
    CREATE INDEX so_partner ON social (partner);

    CREATE TABLE snapshots (
        session TEXT NOT NULL REFERENCES sessions (id) ON DELETE CASCADE,
        key TEXT NOT NULL,
        start_v TEXT,
        end_v TEXT,
        PRIMARY KEY (session, key)
    ) WITHOUT ROWID;

    CREATE TABLE firsts (
        uuid TEXT NOT NULL REFERENCES players (uuid) ON DELETE CASCADE,
        key TEXT NOT NULL,
        t INTEGER NOT NULL,
        PRIMARY KEY (uuid, key)
    ) WITHOUT ROWID;
    CREATE INDEX f_key ON firsts (key, t);

    CREATE TABLE verdicts (
        id INTEGER PRIMARY KEY,
        t INTEGER NOT NULL,
        uuid TEXT NOT NULL REFERENCES players (uuid) ON DELETE CASCADE,
        status TEXT NOT NULL,
        answers TEXT NOT NULL,
        findings TEXT NOT NULL,
        model TEXT,
        ms INTEGER
    );
    CREATE INDEX v_uuid ON verdicts (uuid, t);
    CREATE INDEX v_t ON verdicts (t);

    CREATE TABLE labels (
        id INTEGER PRIMARY KEY,
        t INTEGER NOT NULL,
        uuid TEXT NOT NULL REFERENCES players (uuid) ON DELETE CASCADE,
        source TEXT NOT NULL,
        field TEXT NOT NULL,
        value TEXT NOT NULL,
        by_user TEXT,
        verdict INTEGER
    );
    CREATE INDEX l_uuid ON labels (uuid, t);

    CREATE TABLE reports (
        id INTEGER PRIMARY KEY,
        t INTEGER NOT NULL,
        week TEXT NOT NULL UNIQUE,
        data TEXT NOT NULL,
        posted INTEGER
    );

    CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT);
    """,
    # AuthMe login attempts on survival (see AUTH_KINDS): who cannot get in, usually a forgotten password. Kept apart
    # from sessions: a visit that never got past the login screen is not play time. No players row needed, since a
    # newcomer who gives up at the register screen never had a session.
    """
    CREATE TABLE auth_events (
        id INTEGER PRIMARY KEY,
        uuid TEXT NOT NULL,
        name TEXT NOT NULL,
        server TEXT NOT NULL,
        t INTEGER NOT NULL,
        kind TEXT NOT NULL,
        registered INTEGER NOT NULL DEFAULT 1,
        forgot INTEGER NOT NULL DEFAULT 0,
        waited_s INTEGER
    );
    CREATE UNIQUE INDEX a_dedupe ON auth_events (uuid, t, kind);
    CREATE INDEX a_uuid ON auth_events (uuid, t);
    CREATE INDEX a_t ON auth_events (t);

    CREATE TABLE auth_alerts (
        uuid TEXT NOT NULL,
        since INTEGER NOT NULL,
        t INTEGER NOT NULL,
        posted INTEGER,
        message_id INTEGER,
        resolved INTEGER,
        PRIMARY KEY (uuid, since)
    ) WITHOUT ROWID;
    """,
]


class PulseError(ValueError):
    """A request the plugin should not retry as it is (bad data)."""


def now_ms() -> int:
    return int(time.time() * 1000)


def day_of(ms: int) -> int:
    """The local calendar day (Europe/Brussels) of an epoch-ms time, as yyyymmdd."""
    d = datetime.fromtimestamp(ms / 1000, LOCAL)
    return d.year * 10000 + d.month * 100 + d.day


def _int(v, lo=0, hi=2**53) -> int | None:
    if v is None or isinstance(v, bool):
        return None
    try:
        n = int(v)
    except (TypeError, ValueError):
        return None
    return max(lo, min(hi, n))


def _text(v, n=120) -> str | None:
    if v is None:
        return None
    s = str(v).replace("\n", " ").replace("\r", " ").strip()
    return s[:n] or None


class PulseStore:
    def __init__(self, path, clock=now_ms):
        self.db = Database(path, MIGRATIONS)
        self.clock = clock

    # ------------------------------------------------------------------ ingest
    def ingest(self, body: dict) -> dict:
        """Stores a batch of sessions from one server. Returns counts; bad sessions are skipped and named."""
        if not isinstance(body, dict):
            raise PulseError("body must be an object")
        server = str(body.get("server", ""))
        if not SERVER_RE.match(server):
            raise PulseError("server must be a short lowercase name")
        sessions = body.get("sessions")
        if not isinstance(sessions, list) or len(sessions) > MAX_SESSIONS:
            raise PulseError(f"sessions must be a list of at most {MAX_SESSIONS}")
        stored, skipped, refused = 0, [], 0
        for s in sessions:
            try:
                clean = self._clean(s, server)
            except PulseError as e:
                skipped.append({"id": str(s.get("id", "?"))[:80] if isinstance(s, dict) else "?", "error": str(e)})
                continue
            if self._store(clean):
                stored += 1
            else:
                refused += 1  # opted out: the plugin forgets the session
        return {"stored": stored, "optout": refused, "skipped": skipped}

    def _clean(self, s, server: str) -> dict:
        if not isinstance(s, dict):
            raise PulseError("session must be an object")
        sid = str(s.get("id", ""))
        uuid = str(s.get("uuid", "")).lower()
        name = str(s.get("name", ""))
        if not SAFE_ID.match(sid):
            raise PulseError("bad session id")
        if not UUID_RE.match(uuid):
            raise PulseError("bad uuid")
        if not NAME_RE.match(name):
            raise PulseError("bad name")
        now = self.clock()
        start = _int(s.get("start"))
        end = _int(s.get("end"))
        if start is None or start < now - 400 * DAY_MS or start > now + 5 * 60_000:
            raise PulseError("start out of range")
        if end is not None and (end < start or end > now + 5 * 60_000):
            raise PulseError("end out of range")
        quit_ = s.get("quit")
        if quit_ is not None and quit_ not in QUITS:
            raise PulseError("bad quit")
        counters = s.get("counters") or {}
        if not isinstance(counters, dict) or len(counters) > MAX_COUNTERS:
            raise PulseError("counters must be an object with at most %d keys" % MAX_COUNTERS)
        clean_counters = {}
        for k, v in counters.items():
            n = _int(v, 0)
            if KEY_RE.match(str(k)) and n is not None and n > 0:
                clean_counters[str(k)] = n
        moments = s.get("moments") or []
        if not isinstance(moments, list):
            raise PulseError("moments must be a list")
        clean_moments = []
        for m in moments[-MAX_MOMENTS:]:
            if not isinstance(m, dict) or not KIND_RE.match(str(m.get("kind", ""))):
                continue
            t = _int(m.get("t"))
            if t is None or t < start - 60_000 or t > now + 5 * 60_000:
                continue
            clean_moments.append((t, str(m["kind"]), _text(m.get("detail"), 160) or "", 1 if m.get("last10") else 0))
        social = s.get("social") or {}
        if not isinstance(social, dict):
            raise PulseError("social must be an object")
        clean_social = []
        for partner, v in list(social.items())[:MAX_SOCIAL]:
            partner = str(partner).lower()
            if not UUID_RE.match(partner) or partner == uuid or not isinstance(v, dict):
                continue
            pname = str(v.get("name") or "")
            clean_social.append((partner, pname if NAME_RE.match(pname) else None,
                                 _int(v.get("near_s"), 0, 86400) or 0, _int(v.get("msgs"), 0, 100000) or 0))
        snaps = s.get("snapshots") or {}
        if not isinstance(snaps, dict):
            raise PulseError("snapshots must be an object")
        clean_snaps = []
        for k, v in list(snaps.items())[:MAX_SNAPSHOTS]:
            if KEY_RE.match(str(k)) and isinstance(v, dict):
                clean_snaps.append((str(k), _text(v.get("start"), 60), _text(v.get("end"), 60)))
        return {
            "id": sid, "uuid": uuid, "name": name, "server": server, "start": start, "end": end,
            "final": bool(s.get("final")), "quit": quit_, "quit_detail": _text(s.get("quit_detail")),
            "brand": _text(s.get("brand"), 60), "protocol": _int(s.get("protocol"), 0, 100000),
            "locale": _text(s.get("locale"), 16), "host": _text(s.get("host"), 80),
            "ping_avg": _int(s.get("ping_avg"), 0, 100000), "ping_max": _int(s.get("ping_max"), 0, 100000),
            "tps_min": _float(s.get("tps_min")),
            "active_s": _int(s.get("active_s"), 0, 7 * 86400) or 0, "afk_s": _int(s.get("afk_s"), 0, 7 * 86400) or 0,
            "alone_s": _int(s.get("alone_s"), 0, 7 * 86400) or 0,
            "counters": clean_counters, "moments": clean_moments, "social": clean_social, "snapshots": clean_snaps,
        }

    def _store(self, s: dict) -> bool:
        now = self.clock()
        last = s["end"] or max(s["start"], min(now, s["start"] + (s["active_s"] + s["afk_s"]) * 1000))
        with self.db.write() as c:
            p = c.execute("SELECT optout FROM players WHERE uuid = ?", (s["uuid"],)).fetchone()
            if p is not None and p["optout"]:
                return False
            c.execute("""INSERT INTO players (uuid, name, first_seen, last_seen) VALUES (?, ?, ?, ?)
                         ON CONFLICT(uuid) DO UPDATE SET name = excluded.name,
                           first_seen = MIN(players.first_seen, excluded.first_seen),
                           last_seen = MAX(players.last_seen, excluded.last_seen)""",
                      (s["uuid"], s["name"], s["start"], last))
            cur = c.execute("""INSERT INTO sessions (id, uuid, server, start, end, last, day, final, quit, quit_detail, brand,
                           protocol, locale, host, ping_avg, ping_max, tps_min, active_s, afk_s, alone_s, received)
                         VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                         ON CONFLICT(id) DO UPDATE SET end = excluded.end, last = MAX(sessions.last, excluded.last),
                           final = MAX(sessions.final, excluded.final), quit = COALESCE(excluded.quit, sessions.quit),
                           quit_detail = COALESCE(excluded.quit_detail, sessions.quit_detail),
                           brand = COALESCE(excluded.brand, sessions.brand),
                           protocol = COALESCE(excluded.protocol, sessions.protocol),
                           locale = COALESCE(excluded.locale, sessions.locale), host = COALESCE(excluded.host, sessions.host),
                           ping_avg = excluded.ping_avg, ping_max = excluded.ping_max, tps_min = excluded.tps_min,
                           active_s = MAX(sessions.active_s, excluded.active_s),
                           afk_s = MAX(sessions.afk_s, excluded.afk_s), alone_s = MAX(sessions.alone_s, excluded.alone_s),
                           received = excluded.received
                         WHERE sessions.uuid = excluded.uuid AND sessions.final = 0""",
                      (s["id"], s["uuid"], s["server"], s["start"], s["end"], last, day_of(s["start"]),
                       1 if s["final"] else 0, s["quit"], s["quit_detail"], s["brand"], s["protocol"], s["locale"],
                       s["host"], s["ping_avg"], s["ping_max"], s["tps_min"], s["active_s"], s["afk_s"], s["alone_s"],
                       now))
            if cur.rowcount == 0:
                return True  # a finished session (or another player's id): later uploads change nothing
            c.executemany("""INSERT INTO counters (session, key, value) VALUES (?, ?, ?)
                             ON CONFLICT(session, key) DO UPDATE SET value = MAX(counters.value, excluded.value)""",
                          [(s["id"], k, v) for k, v in s["counters"].items()])
            c.executemany("INSERT OR IGNORE INTO moments (session, uuid, t, kind, detail, last10) VALUES (?,?,?,?,?,?)",
                          [(s["id"], s["uuid"], t, k, d, l10) for t, k, d, l10 in s["moments"]])
            c.executemany("""INSERT INTO social (session, partner, partner_name, near_s, msgs) VALUES (?,?,?,?,?)
                             ON CONFLICT(session, partner) DO UPDATE SET
                               partner_name = COALESCE(excluded.partner_name, social.partner_name),
                               near_s = MAX(social.near_s, excluded.near_s), msgs = MAX(social.msgs, excluded.msgs)""",
                          [(s["id"],) + row for row in s["social"]])
            c.executemany("""INSERT INTO snapshots (session, key, start_v, end_v) VALUES (?,?,?,?)
                             ON CONFLICT(session, key) DO UPDATE SET start_v = COALESCE(snapshots.start_v, excluded.start_v),
                               end_v = COALESCE(excluded.end_v, snapshots.end_v)""",
                          [(s["id"],) + row for row in s["snapshots"]])
            # Firsts: the first time this player did each thing (feature adoption, the start funnel).
            firsts = [(s["uuid"], k, s["start"]) for k in s["counters"] if not k.startswith("stat:")]
            firsts.append((s["uuid"], "server:" + s["server"], s["start"]))
            for key, a, b in s["snapshots"]:
                if _num(b) is not None and (_num(b) or 0) > 0:
                    firsts.append((s["uuid"], "has:" + key, s["start"] if (_num(a) or 0) > 0 else last))
            c.executemany("""INSERT INTO firsts (uuid, key, t) VALUES (?, ?, ?)
                             ON CONFLICT(uuid, key) DO UPDATE SET t = MIN(firsts.t, excluded.t)""", firsts)
        return True

    # ------------------------------------------------------------------ login attempts (AuthMe)
    def auth(self, body: dict) -> dict:
        """One visit's outcome at the AuthMe login screen (POST /pulse/auth). Opted-out players are not kept."""
        if not isinstance(body, dict):
            raise PulseError("body must be an object")
        uuid = str(body.get("uuid", "")).lower()
        name = str(body.get("name", ""))
        server = str(body.get("server", ""))
        kind = str(body.get("kind", ""))
        if not UUID_RE.match(uuid):
            raise PulseError("bad uuid")
        if not NAME_RE.match(name):
            raise PulseError("bad name")
        if not SERVER_RE.match(server):
            raise PulseError("server must be a short lowercase name")
        if kind not in AUTH_KINDS:
            raise PulseError("bad kind")
        now = self.clock()
        t = _int(body.get("t"))
        if t is None or t < now - 30 * DAY_MS or t > now + 5 * 60_000:
            raise PulseError("t out of range")
        with self.db.write() as c:
            p = c.execute("SELECT optout FROM players WHERE uuid = ?", (uuid,)).fetchone()
            if p is not None and p["optout"]:
                return {"stored": 0, "optout": True}
            c.execute("""INSERT OR IGNORE INTO auth_events (uuid, name, server, t, kind, registered, forgot, waited_s)
                         VALUES (?,?,?,?,?,?,?,?)""",
                      (uuid, name, server, t, kind, 0 if body.get("registered") is False else 1,
                       1 if body.get("forgot") else 0, _int(body.get("waited_s"), 0, 86400)))
        return {"stored": 1, "optout": False}

    # ------------------------------------------------------------------ join, labels, opt-out
    def join(self, body: dict) -> dict:
        """A player joined a server: should the welcome-back dialog show, and is the player opted out?"""
        uuid = str(body.get("uuid", "")).lower()
        if not UUID_RE.match(uuid):
            raise PulseError("bad uuid")
        now = self.clock()
        row = self.db.one("SELECT optout, welcome_asked FROM players WHERE uuid = ?", (uuid,))
        if row is None:
            return {"optout": False, "welcome_back": False, "away_days": None, "known": False}
        if row["optout"]:
            return {"optout": True, "welcome_back": False, "away_days": None, "known": True}
        last = self.db.one("SELECT MAX(last) AS last, COUNT(*) AS n FROM sessions WHERE uuid = ? AND start < ?",
                           (uuid, now - 60_000))
        if not last or last["last"] is None:
            return {"optout": False, "welcome_back": False, "away_days": None, "known": True}
        away = (now - last["last"]) / DAY_MS
        asked = row["welcome_asked"] or 0
        welcome = away >= WELCOME_BACK_DAYS and asked < last["last"]
        if welcome:
            with self.db.write() as c:
                c.execute("UPDATE players SET welcome_asked = ? WHERE uuid = ?", (now, uuid))
        return {"optout": False, "welcome_back": welcome, "away_days": int(away), "known": True}

    def label(self, uuid: str, value: str, source: str, field: str = "stop_reason", by_user: str | None = None,
              verdict: int | None = None) -> int:
        uuid = uuid.lower()
        if not UUID_RE.match(uuid):
            raise PulseError("bad uuid")
        options = STOP_REASONS if field == "stop_reason" else STAY_REASONS if field == "stay_reason" else None
        if field == "verdict":
            options = {"right": 1, "wrong": 1}
        if options is None or (value not in options and value != "skip"):
            raise PulseError("unknown label value")
        if source not in ("welcome_back", "staff"):
            raise PulseError("bad source")
        with self.db.write() as c:
            if c.execute("SELECT 1 FROM players WHERE uuid = ?", (uuid,)).fetchone() is None:
                raise PulseError("unknown player")
            cur = c.execute("INSERT INTO labels (t, uuid, source, field, value, by_user, verdict) VALUES (?,?,?,?,?,?,?)",
                            (self.clock(), uuid, source, field, value, by_user, verdict))
            return cur.lastrowid

    def optout(self, uuid: str, name: str | None, on: bool) -> dict:
        """On: delete everything about the player and remember the choice. Off: collect again from now."""
        uuid = uuid.lower()
        if not UUID_RE.match(uuid):
            raise PulseError("bad uuid")
        now = self.clock()
        with self.db.write() as c:
            if on:
                c.execute("DELETE FROM players WHERE uuid = ?", (uuid,))  # cascades to sessions and everything else
                c.execute("DELETE FROM moments WHERE uuid = ?", (uuid,))
                c.execute("DELETE FROM social WHERE partner = ?", (uuid,))
                c.execute("DELETE FROM auth_events WHERE uuid = ?", (uuid,))
                c.execute("DELETE FROM auth_alerts WHERE uuid = ?", (uuid,))
                c.execute("INSERT INTO players (uuid, name, first_seen, last_seen, optout) VALUES (?, ?, ?, ?, 1)",
                          (uuid, name if name and NAME_RE.match(name) else "?", now, now))
            else:
                c.execute("DELETE FROM players WHERE uuid = ? AND optout = 1", (uuid,))
        return {"optout": on}

    def purge(self) -> dict:
        """Deletes raw sessions older than RAW_DAYS and player records unseen for RECORD_DAYS."""
        now = self.clock()
        with self.db.write() as c:
            s = c.execute("DELETE FROM sessions WHERE start < ?", (now - RAW_DAYS * DAY_MS,)).rowcount
            c.execute("DELETE FROM moments WHERE t < ?", (now - RAW_DAYS * DAY_MS,))
            c.execute("DELETE FROM verdicts WHERE t < ?", (now - RAW_DAYS * DAY_MS,))
            c.execute("DELETE FROM auth_events WHERE t < ?", (now - RAW_DAYS * DAY_MS,))
            c.execute("DELETE FROM auth_alerts WHERE t < ?", (now - RAW_DAYS * DAY_MS,))
            p = c.execute("DELETE FROM players WHERE optout = 0 AND last_seen < ?",
                          (now - RECORD_DAYS * DAY_MS,)).rowcount
        return {"sessions": s, "players": p}

    def find_player(self, name_or_uuid: str):
        q = str(name_or_uuid).strip()
        if UUID_RE.match(q.lower()):
            return self.db.one("SELECT * FROM players WHERE uuid = ?", (q.lower(),))
        if not NAME_RE.match(q):
            return None
        return self.db.one("SELECT * FROM players WHERE name = ? COLLATE NOCASE ORDER BY last_seen DESC LIMIT 1", (q,))


def _float(v) -> float | None:
    if v is None or isinstance(v, bool):
        return None
    try:
        f = float(v)
    except (TypeError, ValueError):
        return None
    return round(max(0.0, min(1000.0, f)), 2)


def _num(v) -> float | None:
    if v is None:
        return None
    try:
        return float(str(v).replace(",", ""))
    except ValueError:
        return None


def dumps(obj) -> str:
    return json.dumps(obj, separators=(",", ":"), ensure_ascii=False)
