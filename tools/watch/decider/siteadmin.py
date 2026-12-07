"""Account admin for cheats.dbsdw.com from inside the container, e.g. when the game server is down:

    docker exec dbsdw-watch python siteadmin.py add MineBird3 admin
    docker exec dbsdw-watch python siteadmin.py reset MineBird3
    docker exec dbsdw-watch python siteadmin.py role blowiek3008 staff
    docker exec dbsdw-watch python siteadmin.py remove SomeName
    docker exec dbsdw-watch python siteadmin.py list
"""
from __future__ import annotations

import os
import sys
from pathlib import Path

import accounts as acc
from db import Database


def main(argv: list[str]) -> int:
    if not argv or argv[0] not in ("add", "reset", "role", "remove", "list"):
        print(__doc__)
        return 2
    action, rest = argv[0], argv[1:]
    request = {"action": action, "by": "console:siteadmin", "user": rest[0] if rest else "",
               "role": rest[1] if len(rest) > 1 else None}
    db = Database(Path(os.environ.get("WATCH_DATA", "data")) / "site.db")
    accounts = acc.Accounts(db, os.environ.get("WATCH_SITE_URL", "https://cheats.dbsdw.com"))
    try:
        answer = accounts.command(request)
    except acc.AccountError as e:
        print(f"error: {e}", file=sys.stderr)
        return 1
    print(answer.get("message", ""))
    for u in answer.get("users", []):
        print(" -", u)
    if answer.get("link"):
        print("setup link:", answer["link"])
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
