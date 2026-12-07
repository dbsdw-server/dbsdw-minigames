"""Minecraft head avatars for the staff site, fetched once from mc-heads.net and kept on disk.

The browser never talks to a third party (the site's CSP allows only itself): it asks /avatar/<uuid>.png and the
container answers from its cache. Heads are refreshed after a day; a failed fetch is remembered for six hours so a
Bedrock player or an outage does not cause a request on every page view. Any failure means "no avatar" and the
page shows the first letter instead.
"""
from __future__ import annotations

import re
import threading
import time
import urllib.request
from pathlib import Path

UUID = re.compile(r"^[0-9a-f]{32}$")
# By name: survival runs in offline mode, so most UUIDs are not Mojang's (a premium name still has a real skin).
SOURCE = "https://mc-heads.net/avatar/{name}/64.png"
NAME = re.compile(r"^[A-Za-z0-9_]{3,16}$")
FRESH = 24 * 3600
MISS = 6 * 3600
MAX_BYTES = 64 * 1024
PNG = b"\x89PNG\r\n\x1a\n"


class Avatars:
    def __init__(self, root: Path, fetch=None):
        self.root = root
        root.mkdir(parents=True, exist_ok=True)
        self._fetch = fetch or self._download
        self._slots = threading.Semaphore(3)
        self._locks: dict[str, threading.Lock] = {}
        self._guard = threading.Lock()

    def get(self, uuid: str, name: str | None) -> bytes | None:
        u = uuid.replace("-", "").lower()
        if not UUID.match(u) or u.startswith("00000000") or not name or not NAME.match(name):
            return None  # Floodgate (Bedrock) players and odd names have no Java skin to show
        png, miss = self.root / f"{u}.png", self.root / f"{u}.miss"
        now = time.time()
        if png.exists() and now - png.stat().st_mtime < FRESH:
            return png.read_bytes()
        if miss.exists() and now - miss.stat().st_mtime < MISS:
            return png.read_bytes() if png.exists() else None
        with self._guard:
            lock = self._locks.setdefault(u, threading.Lock())
        with lock:
            if png.exists() and time.time() - png.stat().st_mtime < FRESH:
                return png.read_bytes()
            data = None
            if self._slots.acquire(timeout=5):
                try:
                    data = self._fetch(name)
                except Exception:
                    data = None
                finally:
                    self._slots.release()
            if data and data.startswith(PNG) and len(data) <= MAX_BYTES:
                tmp = png.with_suffix(".tmp")
                tmp.write_bytes(data)
                tmp.replace(png)
                miss.unlink(missing_ok=True)
                return data
            miss.touch()
            return png.read_bytes() if png.exists() else None  # a stale head beats none

    @staticmethod
    def _download(name: str) -> bytes:
        req = urllib.request.Request(SOURCE.format(name=name), headers={"User-Agent": "dbsdw-cheats-site/1"})
        with urllib.request.urlopen(req, timeout=4) as r:
            return r.read(MAX_BYTES + 1)
