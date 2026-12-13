"""The site database: one SQLite file (WAL) shared by the flag archive and the accounts.

Each thread gets its own connection; writes go through one lock so the HTTP threads, the bot and the ingest
never fight over SQLite's single writer. The schema is versioned with PRAGMA user_version and migrated forward
on start, so a new image never needs a manual step.
"""
from __future__ import annotations

import sqlite3
import threading
from contextlib import contextmanager
from pathlib import Path

MIGRATIONS: list[str] = [
    # 1: flag archive, players, accounts, sessions, audit log, key/value meta
    """
    CREATE TABLE flags (
        id INTEGER PRIMARY KEY,
        t INTEGER NOT NULL,
        server TEXT NOT NULL,
        uuid TEXT NOT NULL,
        player TEXT NOT NULL,
        check_name TEXT NOT NULL,
        category TEXT NOT NULL DEFAULT '',
        vl INTEGER,
        max_vl INTEGER,
        experimental INTEGER NOT NULL DEFAULT 0,
        info TEXT NOT NULL DEFAULT '',
        ping INTEGER,
        tping INTEGER,
        tps REAL,
        brand TEXT,
        protocol INTEGER,
        gamemode TEXT,
        situation TEXT NOT NULL DEFAULT '',
        speed REAL,
        max_speed REAL,
        dy REAL,
        ground INTEGER,
        reach REAL,
        cps REAL,
        yaw_snap REAL,
        world TEXT,
        x REAL,
        y REAL,
        z REAL,
        source TEXT NOT NULL DEFAULT 'live'
    );
    CREATE INDEX flags_t ON flags (t);
    CREATE INDEX flags_uuid_t ON flags (uuid, t);
    CREATE INDEX flags_check_t ON flags (check_name, t);
    CREATE UNIQUE INDEX flags_dedupe ON flags (uuid, t, check_name, vl);

    CREATE TABLE players (
        uuid TEXT PRIMARY KEY,
        name TEXT NOT NULL,
        first_seen INTEGER NOT NULL,
        last_seen INTEGER NOT NULL,
        flags INTEGER NOT NULL DEFAULT 0
    );
    CREATE INDEX players_name ON players (name COLLATE NOCASE);
    CREATE INDEX players_last ON players (last_seen);

    CREATE TABLE users (
        name TEXT PRIMARY KEY COLLATE NOCASE,
        role TEXT NOT NULL,
        pw_hash TEXT,
        setup_hash TEXT,
        setup_expires INTEGER,
        created INTEGER NOT NULL,
        created_by TEXT NOT NULL,
        last_login INTEGER
    );
    CREATE UNIQUE INDEX users_setup ON users (setup_hash) WHERE setup_hash IS NOT NULL;

    CREATE TABLE sessions (
        id_hash TEXT PRIMARY KEY,
        user TEXT NOT NULL COLLATE NOCASE,
        csrf TEXT NOT NULL,
        created INTEGER NOT NULL,
        expires INTEGER NOT NULL,
        last_seen INTEGER NOT NULL,
        ip TEXT,
        agent TEXT
    );
    CREATE INDEX sessions_user ON sessions (user);

    CREATE TABLE audit (
        id INTEGER PRIMARY KEY,
        t INTEGER NOT NULL,
        user TEXT,
        action TEXT NOT NULL,
        target TEXT,
        detail TEXT,
        ip TEXT
    );
    CREATE INDEX audit_t ON audit (t);

    CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT);
    """,
    # 2: staff notes on players and cases
    """
    CREATE TABLE notes (
        id INTEGER PRIMARY KEY,
        t INTEGER NOT NULL,
        user TEXT NOT NULL,
        kind TEXT NOT NULL,
        target TEXT NOT NULL,
        text TEXT NOT NULL
    );
    CREATE INDEX notes_target ON notes (kind, target, t);
    """,
]


class Database:
    def __init__(self, path: Path | str, migrations: list[str] | None = None):
        """``migrations`` defaults to the site schema; another file (pulse.db) passes its own list."""
        self.path = str(path)
        self.migrations = MIGRATIONS if migrations is None else migrations
        self._local = threading.local()
        self.write_lock = threading.RLock()
        self._migrate()

    def conn(self) -> sqlite3.Connection:
        c = getattr(self._local, "conn", None)
        if c is None:
            c = sqlite3.connect(self.path, timeout=30, isolation_level=None, check_same_thread=False)
            c.row_factory = sqlite3.Row
            c.execute("PRAGMA journal_mode=WAL")
            c.execute("PRAGMA synchronous=NORMAL")
            c.execute("PRAGMA foreign_keys=ON")
            c.execute("PRAGMA busy_timeout=30000")
            # Small page cache: the container has a hard 900 MB cap shared with the model.
            c.execute("PRAGMA cache_size=-8000")
            self._local.conn = c
        return c

    def query(self, sql: str, params=()) -> list[sqlite3.Row]:
        return self.conn().execute(sql, params).fetchall()

    def one(self, sql: str, params=()):
        return self.conn().execute(sql, params).fetchone()

    @contextmanager
    def write(self):
        """A write transaction under the process-wide write lock."""
        with self.write_lock:
            c = self.conn()
            c.execute("BEGIN IMMEDIATE")
            try:
                yield c
            except BaseException:
                c.execute("ROLLBACK")
                raise
            c.execute("COMMIT")

    def _migrate(self) -> None:
        with self.write_lock:
            c = self.conn()
            version = c.execute("PRAGMA user_version").fetchone()[0]
            for i, script in enumerate(self.migrations[version:], start=version + 1):
                c.executescript("BEGIN;" + script + f";PRAGMA user_version={i};COMMIT;")

    def meta(self, key: str) -> str | None:
        row = self.one("SELECT value FROM meta WHERE key = ?", (key,))
        return row["value"] if row else None

    def set_meta(self, key: str, value: str) -> None:
        with self.write() as c:
            c.execute("INSERT INTO meta (key, value) VALUES (?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value",
                      (key, value))
