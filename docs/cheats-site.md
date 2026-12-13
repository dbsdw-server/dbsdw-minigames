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

## 3D replay: textures, terrain and levels of detail (2026-12-08)

The replay shows the world with Minecraft's own block textures and the surroundings out to 1024 blocks.

- **Terrain builder**: a separate container `dbsdw-terrain` (`tools/watch/run-terrain.sh`, same image, 300 MB cap,
  1 CPU, lowest priority) so it can never take the decider's memory. It mounts the worlds of server 4 and server 5
  read-only and reads the saved region files (`anvil.py`), never the running server. For every case without one
  it writes `data/cases/<id>.terrain.json.gz` (`terrain.py`, about 300 KB):
  - `near`: every block in 128 x up to 192 x 128 around the recording, with the plugin's live snapshot laid over
    it (blocks placed after the last world save are as at the case);
  - `levels`: the surface (top block, height, water depth) in squares that get coarser with distance: 1 block per
    cell to 128, 2 to 256, 4 to 512, 8 to 1024. Columns that were never generated stay empty.
  The surface per region file is cached in `data/terrain-cache/` and rebuilt only when that region file changed
  (first case on a new area about 20 s, later ones under a second). Older cases are filled in on start.
- **Textures**: on first start the builder downloads the official client jar (`WATCH_MC_VERSION`, sha1 checked
  against Mojang's manifest) into `data/mc/` and bakes `atlas.png` + `atlas.json` (`mcassets.py`): six tiles per
  block (and per variant where rotation matters), overlays and fixed plains tints baked in, leaves filled like
  fast graphics. Mojang's assets are not ours to publish: they are not in git or the image, and the site serves
  them only to logged-in staff (`/mc/atlas.*`, private cache).
- **Viewer** (`site/static/js/world3d.js`): the first picture uses the plugin snapshot; the full world replaces it
  when terrain and atlas have loaded. The near box is meshed per 32x32 column with hidden faces removed; each
  column switches to a 2x coarser flat-coloured mesh beyond 140 blocks. The ring to 128 is textured, the coarser
  levels use each texture's average colour. The fog follows the camera distance, so zooming out shows the whole
  area. Without an atlas everything falls back to flat colours; without terrain to the plugin snapshot.
- **Real models**: blocks are built from their Minecraft models (element boxes, uv, rotations, multipart), so
  lanterns, chains, walls, stairs and fences have their real shape.
- **Lag in the recording**: the plugin samples the server's position every tick, and client packets arrive with
  clock jitter, so a player seemed to stand still for a tick and then make a double step. `clips.smooth_lag`
  smooths freezes of one or two ticks (replay and videos). Freezes of 3+ ticks followed by a catch-up jump stay
  as the server saw them and show as purple "pakket-burst" events: lag, or a cheat holding packets back
  (Blink, FakeLag). The viewer's "Lag gladstrijken" toggle smooths those too. Sample times are evened out
  over 10 ticks (the scheduler gives 42..59 ms for a 50 ms tick).

## Develop

```
cd tools/watch/decider
python -m unittest test_site test_decider test_review test_terrain   # in the image: docker run ... dbsdw-watch:0.7
WATCH_SITE_INSECURE=1 python dev_site.py ./devdata 8781 --fake-blocks   # site only, made-up landscape for old cases
```

Deploy: build a new image tag, ship it (`docker save | ssh docker load`), bump `IMAGE` in `run-node1.sh`, run it.
