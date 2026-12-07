# cheats.dbsdw.com (staff site)

The staff website of the anticheat review: every Vulcan flag on Folia survival, player pages, cases with the
video and a 3D replay, and Approve / Deny / More info. Design: `docs/superpowers/specs/2026-12-07-cheats-site-design.md`.

## Where it runs

- Code: `tools/watch/decider/` (`web.py`, `archive.py`, `accounts.py`, `replay.py`, `avatars.py`, `site/`), in the
  `dbsdw-watch` container on node1 next to the decider and the Discord bot (one process, 900 MB cap).
- The site listens on 8780, published on `127.0.0.1` only. nginx (`tools/watch/nginx/cheats.conf`, installed as
  `/etc/nginx/sites-enabled/cheats.conf`) terminates TLS with a Let's Encrypt certificate (webroot renewals, like
  plan.dbsdw.com).
- Cloudflare (zone dbsdw.com): proxied A record `cheats` -> node1; configuration rule "Full (Strict)" for the host;
  rate limit of 5 POSTs per 10 s per IP on `/login` and `/setup/*`; cache rules: `/static/*` cached (versioned
  files), everything else never.
- Data: `/opt/dbsdw-watch/data/site.db` (SQLite: flags, players, users, sessions, notes, audit), cases in
  `data/cases/`, avatars in `data/avatars/`.

## Accounts

Nobody can sign up. Roles: `viewer` (read), `staff` (decide, notes, watch levels), `admin` (also accounts, log).

```
/watch site add <name> [viewer|staff|admin]   # in game or console: prints a one-time setup link (24 h)
/watch site reset <name>                      # new setup link, logs every session out
/watch site role <name> <role>
/watch site remove <name>
/watch site list
docker exec dbsdw-watch python siteadmin.py add <name> admin   # the same, from node1
```

The site name is the ban's `--sender`, so staff accounts use their Minecraft name. Admins can also manage accounts
on the Accounts page; the Log page shows logins, decisions, notes, exports and account changes.

## Data flow

- DbsdwWatch sends every flag (with context and position) to `POST /flags` every 2 s; batches wait in
  `plugins/DbsdwWatch/flags-backlog.jsonl` while the decider is down. `/watch status` shows the counters.
- An escalated case carries a block snapshot (palette + run lengths) of the area around the recording, taken from
  chunk snapshots on the player's region thread. Cases from before 2026-12-07 replay on a grid without blocks.
- Discord posts have a "3D replay" link button to `/cases/<id>/3d`; `?t=<seconds>` opens a replay at that moment.

## Develop

```
cd tools/watch/decider
python -m unittest test_site test_decider test_review          # in the image: docker run ... dbsdw-watch:0.7
WATCH_SITE_INSECURE=1 python dev_site.py ./devdata 8781 --fake-blocks   # site only, made-up landscape for old cases
```

Deploy: build a new image tag, ship it (`docker save | ssh docker load`), bump `IMAGE` in `run-node1.sh`, run it.
