#!/usr/bin/env python3
"""One-time setup of the DbsdwWatch review channel, with the review bot's own token (stdlib only).

    python3 discord_setup.py /home/debian/dbsdw-watch-secrets/discord.env blowiek3008 wdp

- finds the DBSDW guild the bot is in (or DISCORD_GUILD_ID from the env file);
- creates (or reuses) the text channel #anticheat-review, hidden from @everyone and visible only to the bot
  and the named staff members;
- writes discord.env (channel id, ping line) and staff.json ({discord id: minecraft name}) next to the
  token file, ready to copy to node1;
- sends one hello message that pings the staff.
Minecraft names default to the Discord usernames; edit staff.json if they differ.
Needs the bot permissions Manage Channels + Manage Roles, and "Server Members Intent" on in the developer
portal (to find members by name).
"""
from __future__ import annotations

import json
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

API = "https://discord.com/api/v10"
VIEW, SEND, EMBED, ATTACH, HISTORY = 1 << 10, 1 << 11, 1 << 14, 1 << 15, 1 << 16
CHANNEL = "anticheat-review"


def read_env(path: Path) -> dict:
    out = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        if "=" in line and not line.lstrip().startswith("#"):
            k, v = line.split("=", 1)
            out[k.strip()] = v.strip()
    return out


class Api:
    def __init__(self, token: str):
        self.headers = {"Authorization": f"Bot {token}", "Content-Type": "application/json",
                        "User-Agent": "DiscordBot (dbsdw-watch, 1.0)"}

    def call(self, method: str, path: str, body=None):
        data = json.dumps(body).encode() if body is not None else None
        req = urllib.request.Request(API + path, data=data, method=method, headers=self.headers)
        try:
            with urllib.request.urlopen(req, timeout=20) as r:
                raw = r.read()
                return json.loads(raw) if raw else None
        except urllib.error.HTTPError as e:
            sys.exit(f"Discord said {e.code} for {method} {path}: {e.read().decode()[:300]}")


def main():
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    env_path = Path(sys.argv[1])
    names = sys.argv[2:]
    env = read_env(env_path)
    token = env.get("DISCORD_TOKEN", "")
    if not token:
        sys.exit(f"Fill in DISCORD_TOKEN in {env_path} first.")
    api = Api(token)
    me = api.call("GET", "/users/@me")
    guilds = api.call("GET", "/users/@me/guilds")
    gid = env.get("DISCORD_GUILD_ID") or (guilds[0]["id"] if len(guilds) == 1 else "")
    if not gid:
        sys.exit("The bot is in several servers: set DISCORD_GUILD_ID. Servers: "
                 + ", ".join(f"{g['name']} ({g['id']})" for g in guilds))
    guild = next((g for g in guilds if g["id"] == gid), None)
    print(f"bot {me['username']} in server {guild['name'] if guild else gid}")

    staff = {}
    for name in names:
        found = api.call("GET", f"/guilds/{gid}/members/search?" + urllib.parse.urlencode({"query": name, "limit": 10}))
        exact = [m for m in found if m["user"]["username"].lower() == name.lower()
                 or (m.get("nick") or "").lower() == name.lower()
                 or (m["user"].get("global_name") or "").lower() == name.lower()]
        pick = exact or found
        if len(pick) != 1:
            sys.exit(f"Could not find exactly one member called {name!r}: "
                     + ", ".join(m["user"]["username"] for m in found) or "none")
        user = pick[0]["user"]
        staff[user["id"]] = name
        print(f"staff {name}: discord user {user['username']} ({user['id']})")

    allow = VIEW | SEND | EMBED | ATTACH | HISTORY
    overwrites = [{"id": gid, "type": 0, "deny": str(VIEW), "allow": "0"},  # @everyone role id == guild id
                  {"id": me["id"], "type": 1, "allow": str(allow), "deny": "0"}]
    overwrites += [{"id": uid, "type": 1, "allow": str(VIEW | SEND | HISTORY), "deny": "0"} for uid in staff]
    channels = api.call("GET", f"/guilds/{gid}/channels")
    existing = next((c for c in channels if c["type"] == 0 and c["name"] == CHANNEL), None)
    if existing:
        channel = api.call("PATCH", f"/channels/{existing['id']}", {"permission_overwrites": overwrites})
        print(f"reused #{CHANNEL} ({channel['id']}) and set it staff-only")
    else:
        channel = api.call("POST", f"/guilds/{gid}/channels", {
            "name": CHANNEL, "type": 0, "permission_overwrites": overwrites,
            "topic": "DbsdwWatch: possible cheaters for staff review. Approve bans, Deny = false alarm."})
        print(f"created #{CHANNEL} ({channel['id']}), staff-only")

    ping = " ".join(f"<@{uid}>" for uid in staff)
    out = env_path.parent
    (out / "node1-discord.env").write_text(
        f"DISCORD_CHANNEL_ID={channel['id']}\nDISCORD_PING={ping}\n", encoding="utf-8")
    (out / "staff.json").write_text(json.dumps(staff, indent=2) + "\n", encoding="utf-8")
    api.call("POST", f"/channels/{channel['id']}/messages", {
        "content": f"{ping} This channel is for DbsdwWatch reviews. When the anticheat model is fairly sure a "
                   "Vulcan flag is a real cheat, a case with a short reconstruction video appears here. "
                   "**Approve** (after a second click) runs a LiteBans ban in your name; **Deny** marks it a "
                   "false alarm; **More info** watches the player closely. Nothing is ever banned without one "
                   "of you pressing Approve.",
        "allowed_mentions": {"users": list(staff)}})
    print(f"wrote {out / 'node1-discord.env'} and {out / 'staff.json'}; hello message sent")


if __name__ == "__main__":
    main()
