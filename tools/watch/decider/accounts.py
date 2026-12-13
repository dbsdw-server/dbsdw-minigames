"""Accounts of cheats.dbsdw.com: users made by admins, passwords, sessions, the audit log and a login limiter.

Nobody can sign up. An admin adds a user (in game: /watch site add <name>), which gives a one-time setup link;
the person picks a password there. Only hashes are stored: scrypt for passwords, SHA-256 for setup tokens and
session ids (both are 32 random bytes, so a fast hash is enough and a stolen database holds no usable cookie).
"""
from __future__ import annotations

import base64
import hashlib
import hmac
import re
import secrets
import threading
import time

from db import Database

USER = re.compile(r"^[A-Za-z0-9_]{3,16}$")  # a Minecraft name: staff bans run in this name
ROLES = ("viewer", "staff", "admin")
RANK = {r: i for i, r in enumerate(ROLES)}
MIN_PASSWORD = 10
MAX_PASSWORD = 200
SETUP_HOURS = 24
SESSION_DAYS = 14
SCRYPT = {"n": 2 ** 14, "r": 8, "p": 1}


def now_ms() -> int:
    return int(time.time() * 1000)


def sha256(s: str) -> str:
    return hashlib.sha256(s.encode()).hexdigest()


def hash_password(pw: str) -> str:
    salt = secrets.token_bytes(16)
    dk = hashlib.scrypt(pw.encode(), salt=salt, dklen=32, maxmem=64 * 1024 * 1024, **SCRYPT)
    b = lambda x: base64.b64encode(x).decode()
    return f"scrypt${SCRYPT['n']}${SCRYPT['r']}${SCRYPT['p']}${b(salt)}${b(dk)}"


def check_password(pw: str, stored: str | None) -> bool:
    try:
        kind, n, r, p, salt, dk = (stored or "").split("$")
        if kind != "scrypt":
            return False
        got = hashlib.scrypt(pw.encode(), salt=base64.b64decode(salt), dklen=32, n=int(n), r=int(r), p=int(p),
                             maxmem=64 * 1024 * 1024)
        return hmac.compare_digest(got, base64.b64decode(dk))
    except (ValueError, TypeError):
        return False


# A hash for unknown users, so a login for a name that does not exist takes as long as a wrong password.
_DUMMY = hash_password(secrets.token_hex(16))


class AccountError(ValueError):
    """A refusal with a message fit to show the person (Dutch, the site's language)."""


class Accounts:
    def __init__(self, db: Database, site_url: str = "https://cheats.dbsdw.com"):
        self.db = db
        self.site_url = site_url.rstrip("/")

    # -- admin ------------------------------------------------------------------------------------------------
    def add(self, name: str, role: str, by: str) -> dict:
        if not USER.match(name or ""):
            raise AccountError("Gebruikersnaam: 3-16 tekens, letters, cijfers of _ (zoals een Minecraft-naam).")
        if role not in ROLES:
            raise AccountError("Rol moet viewer, staff of admin zijn.")
        if self.user(name):
            raise AccountError(f"{name} bestaat al. Gebruik reset voor een nieuwe setup-link.")
        token = secrets.token_urlsafe(32)
        with self.db.write() as c:
            c.execute("""INSERT INTO users (name, role, setup_hash, setup_expires, created, created_by)
                         VALUES (?, ?, ?, ?, ?, ?)""",
                      (name, role, sha256(token), now_ms() + SETUP_HOURS * 3_600_000, now_ms(), by))
        self.audit(by, "user_add", name, role)
        return {"user": name, "role": role, "link": f"{self.site_url}/setup/{token}",
                "message": f"Account {name} ({role}) gemaakt. Stuur de setup-link; die werkt één keer, 24 uur."}

    def reset(self, name: str, by: str) -> dict:
        u = self._require(name)
        token = secrets.token_urlsafe(32)
        with self.db.write() as c:
            c.execute("UPDATE users SET setup_hash = ?, setup_expires = ? WHERE name = ?",
                      (sha256(token), now_ms() + SETUP_HOURS * 3_600_000, u["name"]))
            c.execute("DELETE FROM sessions WHERE user = ?", (u["name"],))
        self.audit(by, "user_reset", u["name"])
        return {"user": u["name"], "link": f"{self.site_url}/setup/{token}",
                "message": f"Nieuwe setup-link voor {u['name']}; alle sessies zijn uitgelogd."}

    def set_role(self, name: str, role: str, by: str) -> dict:
        u = self._require(name)
        if role not in ROLES:
            raise AccountError("Rol moet viewer, staff of admin zijn.")
        if u["role"] == "admin" and role != "admin" and self._admins() <= 1:
            raise AccountError("Dit is de laatste admin; maak eerst iemand anders admin.")
        with self.db.write() as c:
            c.execute("UPDATE users SET role = ? WHERE name = ?", (role, u["name"]))
        self.audit(by, "user_role", u["name"], role)
        return {"user": u["name"], "role": role, "message": f"{u['name']} is nu {role}."}

    def remove(self, name: str, by: str) -> dict:
        u = self._require(name)
        if u["role"] == "admin" and self._admins() <= 1 and not by.startswith("console:"):
            raise AccountError("Dit is de laatste admin; verwijderen kan alleen vanaf de console.")
        with self.db.write() as c:
            c.execute("DELETE FROM sessions WHERE user = ?", (u["name"],))
            c.execute("DELETE FROM users WHERE name = ?", (u["name"],))
        self.audit(by, "user_remove", u["name"])
        return {"user": u["name"], "message": f"Account {u['name']} verwijderd en uitgelogd."}

    def list(self) -> list[dict]:
        rows = self.db.query("""SELECT u.name, u.role, u.created, u.created_by, u.last_login,
                                       u.pw_hash IS NOT NULL AS active,
                                       (SELECT COUNT(*) FROM sessions s WHERE s.user = u.name AND s.expires > ?) AS sessions
                                FROM users u ORDER BY u.name COLLATE NOCASE""", (now_ms(),))
        return [dict(r) | {"active": bool(r["active"])} for r in rows]

    def user(self, name: str):
        return self.db.one("SELECT * FROM users WHERE name = ?", (name,)) if name else None

    def _require(self, name: str):
        u = self.user(name)
        if u is None:
            raise AccountError(f"Geen account {name}.")
        return u

    def _admins(self) -> int:
        return self.db.one("SELECT COUNT(*) FROM users WHERE role = 'admin'")[0]

    def command(self, request: dict) -> dict:
        """The /watch site command and siteadmin.py: {"action", "user", "role", "by"}."""
        action = str(request.get("action", ""))
        by = str(request.get("by") or "console")[:40]
        by = by if ":" in by else ("console:" + by if by.upper() == "CONSOLE" or by == "console" else "mc:" + by)
        name, role = str(request.get("user", "")), str(request.get("role") or "")
        if action == "add":
            return self.add(name, role or "staff", by)
        if action == "reset":
            return self.reset(name, by)
        if action == "role":
            return self.set_role(name, role, by)
        if action == "remove":
            return self.remove(name, by)
        if action == "list":
            users = self.list()
            return {"message": f"{len(users)} account(s)",
                    "users": [f"{u['name']} ({u['role']}{'' if u['active'] else ', setup open'})" for u in users]}
        raise AccountError("action must be add, reset, role, remove or list")

    # -- setup and passwords ------------------------------------------------------------------------------------
    def setup_user(self, token: str):
        """The account a setup link belongs to, or None when it is unknown or expired."""
        if not token or len(token) > 100:
            return None
        u = self.db.one("SELECT * FROM users WHERE setup_hash = ?", (sha256(token),))
        if u is None or (u["setup_expires"] or 0) < now_ms():
            return None
        return u

    def finish_setup(self, token: str, password: str, ip: str | None = None) -> str:
        u = self.setup_user(token)
        if u is None:
            raise AccountError("Deze setup-link is ongeldig of verlopen. Vraag een admin om een nieuwe.")
        check_new_password(password, u["name"])
        with self.db.write() as c:
            cur = c.execute("""UPDATE users SET pw_hash = ?, setup_hash = NULL, setup_expires = NULL
                               WHERE name = ? AND setup_hash = ?""", (hash_password(password), u["name"], sha256(token)))
            if cur.rowcount != 1:
                raise AccountError("Deze setup-link is net gebruikt.")
        self.audit(u["name"], "setup_done", u["name"], ip=ip)
        return u["name"]

    def change_password(self, name: str, old: str, new: str, keep_session: str | None, ip: str | None = None) -> None:
        u = self._require(name)
        if not check_password(old, u["pw_hash"]):
            raise AccountError("Huidig wachtwoord klopt niet.")
        check_new_password(new, u["name"])
        with self.db.write() as c:
            c.execute("UPDATE users SET pw_hash = ? WHERE name = ?", (hash_password(new), u["name"]))
            c.execute("DELETE FROM sessions WHERE user = ? AND id_hash != ?", (u["name"], keep_session or ""))
        self.audit(u["name"], "password_change", u["name"], ip=ip)

    def verify(self, name: str, password: str):
        """The user row when name and password match, else None. Takes the same time either way."""
        u = self.user(name) if USER.match(name or "") else None
        ok = check_password(password or "", u["pw_hash"] if u and u["pw_hash"] else _DUMMY)
        return u if (ok and u is not None and u["pw_hash"]) else None

    # -- sessions -----------------------------------------------------------------------------------------------
    def create_session(self, name: str, ip: str | None, agent: str | None) -> tuple[str, str]:
        """Returns (cookie value, csrf token)."""
        sid, csrf = secrets.token_urlsafe(32), secrets.token_urlsafe(24)
        t = now_ms()
        with self.db.write() as c:
            c.execute("""INSERT INTO sessions (id_hash, user, csrf, created, expires, last_seen, ip, agent)
                         VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
                      (sha256(sid), name, csrf, t, t + SESSION_DAYS * 86_400_000, t, ip, (agent or "")[:200]))
            c.execute("UPDATE users SET last_login = ? WHERE name = ?", (t, name))
            c.execute("DELETE FROM sessions WHERE expires < ?", (t,))
        return sid, csrf

    def session(self, sid: str | None):
        """{"user", "role", "csrf", "id_hash"} for a live session; slides its expiry at most once an hour."""
        if not sid or len(sid) > 100:
            return None
        row = self.db.one("""SELECT s.id_hash, s.csrf, s.expires, s.last_seen, u.name, u.role
                             FROM sessions s JOIN users u ON u.name = s.user
                             WHERE s.id_hash = ? AND s.expires > ? AND u.pw_hash IS NOT NULL""",
                          (sha256(sid), now_ms()))
        if row is None:
            return None
        t = now_ms()
        if t - row["last_seen"] > 3_600_000:
            with self.db.write() as c:
                c.execute("UPDATE sessions SET last_seen = ?, expires = ? WHERE id_hash = ?",
                          (t, t + SESSION_DAYS * 86_400_000, row["id_hash"]))
        return {"user": row["name"], "role": row["role"], "csrf": row["csrf"], "id_hash": row["id_hash"]}

    def end_session(self, sid: str | None) -> None:
        if sid:
            with self.db.write() as c:
                c.execute("DELETE FROM sessions WHERE id_hash = ?", (sha256(sid),))

    # -- audit --------------------------------------------------------------------------------------------------
    def audit(self, user: str | None, action: str, target: str | None = None, detail: str | None = None,
              ip: str | None = None) -> None:
        with self.db.write() as c:
            c.execute("INSERT INTO audit (t, user, action, target, detail, ip) VALUES (?, ?, ?, ?, ?, ?)",
                      (now_ms(), user, action, target, (detail or "")[:300] or None, ip))

    def audit_log(self, limit: int = 200) -> list[dict]:
        return [dict(r) for r in self.db.query("SELECT * FROM audit ORDER BY id DESC LIMIT ?",
                                               (max(1, min(1000, limit)),))]


def check_new_password(pw: str, name: str) -> None:
    if not isinstance(pw, str) or len(pw) < MIN_PASSWORD:
        raise AccountError(f"Wachtwoord: minstens {MIN_PASSWORD} tekens.")
    if len(pw) > MAX_PASSWORD:
        raise AccountError("Wachtwoord is te lang.")
    if pw.lower() == name.lower() or len(set(pw)) < 4:
        raise AccountError("Kies een sterker wachtwoord.")


def can(role: str | None, needed: str) -> bool:
    return role in RANK and RANK[role] >= RANK[needed]


class Limiter:
    """At most `limit` failures per key in `window` seconds (in memory: a restart forgives)."""

    def __init__(self, limit: int = 8, window: int = 900):
        self.limit, self.window = limit, window
        self._fails: dict[str, list[float]] = {}
        self._lock = threading.Lock()

    def blocked(self, *keys: str) -> int:
        """Seconds until the first of these keys may try again, 0 when none is blocked."""
        t = time.time()
        wait = 0
        with self._lock:
            for k in keys:
                fails = [x for x in self._fails.get(k, []) if t - x < self.window]
                self._fails[k] = fails
                if len(fails) >= self.limit:
                    wait = max(wait, int(self.window - (t - fails[0])) + 1)
        return wait

    def fail(self, *keys: str) -> None:
        t = time.time()
        with self._lock:
            for k in keys:
                self._fails.setdefault(k, []).append(t)
            if len(self._fails) > 10_000:  # forget stale keys
                self._fails = {k: v for k, v in self._fails.items() if v and t - v[-1] < self.window}

    def clear(self, *keys: str) -> None:
        with self._lock:
            for k in keys:
                self._fails.pop(k, None)
