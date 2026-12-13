#!/usr/bin/env python3
"""One-time setup of the #base-claims staff channel for DbsdwClaims base detections, run on node1 (stdlib only):

    python3 claims_channel_setup.py /opt/dbsdw-watch/discord-token /opt/dbsdw-watch/discord.env

Creates (or reuses) a text channel "🛡️・base-claims" with the same permission overwrites as the review channel
(DISCORD_CHANNEL_ID in discord.env): hidden from everyone, visible to the bot and the same staff. It tries the review
channel's category first; the bot may not create channels there, and then the channel lands at the top level for
the owner to drag into the staff category. Writes CLAIMS_CHANNEL_ID into discord.env. Prints only the channel id,
never the token.
"""
from __future__ import annotations

import json
import sys
import urllib.error
import urllib.request
from pathlib import Path

API = "https://discord.com/api/v10"
NAME = "🛡️・base-claims"


def call(token: str, method: str, path: str, body=None):
    req = urllib.request.Request(API + path, method=method, data=None if body is None else json.dumps(body).encode(),
                                 headers={"Authorization": f"Bot {token}", "Content-Type": "application/json",
                                          "User-Agent": "DbsdwClaims setup (stdlib)"})
    with urllib.request.urlopen(req, timeout=20) as r:
        return json.loads(r.read() or b"null")


def main():
    token = Path(sys.argv[1]).read_text(encoding="utf-8").strip()
    env_path = Path(sys.argv[2])
    env = {}
    for line in env_path.read_text(encoding="utf-8").splitlines():
        if "=" in line and not line.lstrip().startswith("#"):
            k, v = line.split("=", 1)
            env[k.strip()] = v.strip()
    review = call(token, "GET", f"/channels/{env['DISCORD_CHANNEL_ID']}")
    guild = review["guild_id"]
    overwrites = [{k: o[k] for k in ("id", "type", "allow", "deny")} for o in review.get("permission_overwrites", [])]
    existing = next((c for c in call(token, "GET", f"/guilds/{guild}/channels") if c.get("name") == NAME), None)
    if existing:
        channel = existing
    else:
        body = {"name": NAME, "type": 0, "permission_overwrites": overwrites,
                "topic": "Bases found by DbsdwClaims: Confirm offers the claim in game, Deny does not. staff.dbsdw.com/map"}
        try:
            channel = call(token, "POST", f"/guilds/{guild}/channels", dict(body, parent_id=review.get("parent_id")))
        except urllib.error.HTTPError as e:
            if e.code != 403:
                raise
            channel = call(token, "POST", f"/guilds/{guild}/channels", body)
            print("note: created outside the staff category (no permission there); move it by hand", file=sys.stderr)
    lines = [l for l in env_path.read_text(encoding="utf-8").splitlines() if not l.startswith("CLAIMS_CHANNEL_ID=")]
    lines.append(f"CLAIMS_CHANNEL_ID={channel['id']}")
    env_path.write_text("\n".join(lines) + "\n", encoding="utf-8")
    call(token, "POST", f"/channels/{channel['id']}/messages", {
        "content": "🛡️ Here come the bases the detector finds (also on https://staff.dbsdw.com/map, tab Bases). "
                   "**Confirm** offers the claim to the team in game; **Deny** does not. The model line is only advice.",
        "allowed_mentions": {"parse": []}})
    print(channel["id"])


if __name__ == "__main__":
    main()
