"""DbsdwClaims detections from inside the container, for staff without the site or Discord:

    docker exec dbsdw-watch python claimsadmin.py list [pending|confirmed|denied|...]
    docker exec dbsdw-watch python claimsadmin.py show <id>
    docker exec dbsdw-watch python claimsadmin.py deny <id> <staff name>
    docker exec dbsdw-watch python claimsadmin.py confirm <id> <staff name> [chunk to untick ...]

Decisions go through the same ClaimsStore.decide as the site; the Discord post follows within a minute (the bot
edits every post whose status changed). The staff name lands in the post and the log as "console:<name>".
"""
from __future__ import annotations

import json
import os
import sys
from pathlib import Path

import claims


def push_command(server: str, cmd: dict) -> None:
    """Same file as Store.push_command in app.py (commands-<server>.json): a JSON list the plugin polls and empties."""
    path = Path(os.environ.get("WATCH_DATA", "data")) / f"commands-{server}.json"
    try:
        items = json.loads(path.read_text(encoding="utf-8")) if path.exists() else []
    except ValueError:
        items = []
    items.append(cmd)
    tmp = path.with_name(path.name + ".tmp")
    tmp.write_text(json.dumps(items), encoding="utf-8")
    tmp.replace(path)


def line(d: dict) -> str:
    who = d.get("ownerName") or d["owner"]
    return (f"{d['id']}  {d.get('status', ''):9}  {who:24}  {len(d.get('chunks') or [])} chunk(s)  "
            f"{d.get('blocks', 0)} blocks  markers {d.get('markers') or {}}  at {d.get('center')}")


def main(argv: list[str]) -> int:
    if not argv or argv[0] not in ("list", "show", "deny", "confirm"):
        print(__doc__)
        return 2
    store = claims.ClaimsStore(Path(os.environ.get("WATCH_DATA", "data")), push_command)
    if argv[0] == "list":
        for d in store.detections(argv[1] if len(argv) > 1 else None):
            print(line(d))
        return 0
    if len(argv) < 2:
        print(__doc__)
        return 2
    if argv[0] == "show":
        d = store.get(argv[1])
        print(json.dumps(d, indent=1) if d else "unknown detection")
        return 0 if d else 1
    if len(argv) < 3:
        print(__doc__)
        return 2
    try:
        d = store.decide(argv[1], "console:" + argv[2], argv[0], argv[3:])
    except claims.ClaimsError as e:
        print(f"error: {e}", file=sys.stderr)
        return 1
    print(line(d))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
