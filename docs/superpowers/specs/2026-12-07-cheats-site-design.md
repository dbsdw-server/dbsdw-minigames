# cheats.dbsdw.com: flag archive and 3D case replay (design)

Date: 2026-12-07. Status: approved by the owner on 2026-12-07 ("jij bouwt helemaal"), login changed to username/password. Owner decisions are marked **(owner)**; everything else is
a call by the author that the owner can overturn. Builds on
`2026-12-06-anticheat-review-design.md` (DbsdwWatch + decider + review bot), which is live on Folia survival.

## Intent

Staff now see a case only as a Discord post with a 2D video. The owner wants a staff website at
**cheats.dbsdw.com** **(owner)** that:

- **stores every Vulcan flag** and lets staff browse and search them **(owner)**;
- for every case that reaches Discord, **keeps the video** and adds a **link to the same moment in 3D**
  **(owner)**: the player moving through the real blocks around them, with **play/pause, a timeline, menus,
  zoom, rotate and touch support** **(owner)**, "everything perfect";
- is behind a **login** **(owner)**: it shows player names, accusations and ban buttons.

Success: when a case lands in Discord, staff tap the link on phone or PC, log in once, and can judge the cheat
from any angle; and for any player they can look back at every flag Vulcan ever raised.

## Goals

1. Flag archive: every Vulcan flag on Folia survival, a few seconds after it happens, with its context.
2. Browse: filter by player, check, category, time; per-player page with flag history, cases and decisions.
3. Case page: verdict, flags, video, decision state, and the 3D replay.
4. 3D replay: real blocks, recorded path, setbacks, hits, flags, play/pause, scrub, speed, camera modes,
   zoom/rotate/pan with mouse and touch.
5. Discord post gets a "3D replay" link button to the case page.
6. Discord login; only staff in `staff.json` get in.

## Non-goals

- Flags from the minigames server or the old Paper survival: DbsdwWatch runs on Folia survival only.
- Real Minecraft textures or player skins (Mojang assets); blocks get flat colours instead.
- Public pages, player self-service, appeals.
- Changing how the model decides, the cadence, or the ban path.

## Anti-goals

- Any extra risk to the game servers: no new RAM-hungry process on node1, no blocking work on a region thread.
- Leaking player data: no page, JSON or video reachable without a staff login.
- A second ban path that bypasses the existing confirm-and-log flow.

## Constraints

- node1: ~3 GB available, tight; the decider container is capped at 900 MB, `nice 19`, 2 CPUs. The site must
  fit in that same cap.
- Folia: blocks may only be read on the owning region thread; escalation already happens per player.
- The existing path for a public subdomain on node1: Cloudflare (proxied, Full Strict) → nginx on node1 with a
  Let's Encrypt cert (HTTP-01 webroot via `acme.conf`) → service. Same as plan.dbsdw.com.
- DNS for dbsdw.com is on Cloudflare; the owner will give Cloudflare access later **(owner)**. Until then the
  site can be built and tested on node1 without the public name.
- Discord OAuth needs the bot application's client secret and a registered redirect URI; only the owner can
  get those from the Discord Developer Portal.

## Approaches

1. **Inside the existing decider container (chosen, author's call; the owner left the how to the author).**
   The container's Python HTTP server gets a second, public listener for the site. Flags go into SQLite on the
   data volume. The 3D viewer is a static page with three.js (vendored into the image) that fetches the case
   as JSON. nginx on node1 proxies cheats.dbsdw.com to it.
   No extra process or RAM; bot and site share cases, staff.json and the review logic.
2. **A separate web container (e.g. Node).** Cleaner split, but 100-200 MB more RAM on a node that is already
   tight, and cases/labels must be shared across containers.
3. **Cloudflare Pages + Access, data pushed to Cloudflare.** Player data and recordings leave node1, every case
   must be uploaded, more moving parts for no gain.

## Design

### 1. Plugin (DbsdwWatch) changes

**a. Flag stream.** Every flag that `WatchService.onFlag` receives (with its measured `FlagContext`) is also
put on a small in-memory queue. An async task flushes the queue every 5 s (or at 200 flags) with
`POST /flags` to the decider: `{"server": "survival", "flags": [{t, uuid, player, check, category, vl, max_vl,
experimental, info, ping, situation, speed, max_speed, dy, ground, brand, protocol, world, x, y, z}]}`. On
failure the batch is appended to the existing disk queue pattern (`DiskQueue`) and retried; the queue is
capped (e.g. 50 000 flags) so a long outage cannot fill the disk. Position (world, x, y, z) is added to the
flag context.

**b. Block snapshot on escalation.** When a case escalates, the plugin takes a snapshot of the blocks around
the recording, on the player's region thread, before the report is sent:

- Box: the bounding box of the recorded path plus 8 blocks margin, at least 33×33×33 around the player,
  capped at 64×48×64; if the path is longer than the cap, the box centres on the flag-dense part.
- Only blocks in loaded chunks owned by the current region are read; others are marked unknown.
- Encoding: a palette of block type names (`minecraft:stone`, ...) plus run-length encoded indices in x→z→y
  order; air is index 0. Blocks fully enclosed by opaque blocks on all six sides are stored as a special
  "hidden" index to shrink the scene. Expected size: tens of KB.
- Added to the report as `blocks: {origin: [x,y,z], size: [sx,sy,sz], palette: [...], rle: [...]}`.
- Also the nearby entities at the flag moments are out of scope (attack target offsets are already recorded).

Server 4 needs a new plugin jar; cases from before the update replay without blocks (path on a grid).

### 2. Decider: storage

- `flags.db` (SQLite, WAL) in `/data`: table `flags` with the fields above plus an index on (uuid, t),
  (check, t) and (t). Retention: kept indefinitely (author's call: ~200 bytes/flag; a million flags is
  ~200 MB on a 146 GB-free disk; a `WATCH_FLAG_DAYS` setting can prune later).
- Cases keep their current JSON files in `cases/`; the block snapshot is stored inside the case JSON.
- Checkpoint flags already in `decisions.jsonl` are not migrated; the archive starts at deploy, plus a one-off
  import of the flags inside existing checkpoints/cases so the archive is not empty on day one.

### 3. Decider: the website

A second `ThreadingHTTPServer` on port 8780 in the same process, separate from the token API on 8765, which
stays internal. `run-node1.sh` publishes it as `127.0.0.1:8780` only; nginx proxies to it.

**Login: username and password; accounts are made with admin commands (owner).** No Discord OAuth and no
self-registration. An admin runs `/watch site add <name> [viewer|staff|admin]` in game or on the console (or
`python siteadmin.py add <name>` inside the container, or the Users page as a site admin). The decider creates
the account and answers with a one-time setup link (valid 24 h) where the person picks their own password, so no
password ever appears in a server log or chat. `site reset <name>` makes a new setup link, `site role` changes the
role, `site remove` deletes the account and its sessions, `site list` lists them.

- Roles: `viewer` (read only), `staff` (also Approve/Deny/More info; the site user name is used as the ban's
  `--sender`, so it must be a Minecraft name), `admin` (also manages accounts on the Users page).
- Passwords: scrypt (n=2^14, r=8, p=1) with a random salt; at least 10 characters.
- Sessions: a random 32-byte id in an `HttpOnly; Secure; SameSite=Strict` cookie, stored hashed (SHA-256) in
  SQLite, 14 days sliding; logout and account removal delete them. POST actions carry a per-session CSRF token.
- Brute force: at most 8 failed logins per IP and per account in 15 minutes, then a lock with a clear message.
- Everything except `/login`, `/setup/<token>` and static assets needs a session; JSON and mp4 too.

**Pages** (server-rendered HTML shell + small vanilla JS; Dutch UI, author's call since staff are Dutch):

- **Overview** (`/`): flags per hour for the last 7 days, top flagged players today, latest cases with status.
- **Flags** (`/flags`): table, newest first, filters (player, check, category, time range, situation),
  paging; click a player → player page.
- **Player** (`/player/<uuid>`): name, totals per check, flag timeline chart, cases, staff decisions, bans.
- **Cases** (`/cases`): list with verdict, confidence, status (open/approved/denied), who decided.
- **Case** (`/case/<id>`): verdict and model findings, flag list, the mp4 video, the 3D replay, and
  Approve/Deny buttons that go through the same review code as the Discord buttons (same confirm step, same
  `--sender`, same review log), and update the Discord post.

### 4. The 3D replay

A full-width viewer on the case page, also reachable full-screen (`/case/<id>/3d`), built with three.js
(vendored, pinned version) and its OrbitControls (mouse + touch: one finger rotate, two fingers pinch-zoom
and pan).

- **World:** blocks from the snapshot as instanced cubes, one flat colour per block type (a colour table
  for common blocks, a hash colour for the rest), simple directional light + ambient so faces read; water and
  glass semi-transparent; leaves/grass slightly varied. Unknown regions not drawn. Old cases: grid floor.
- **Player:** a simple figure (body + head) that faces yaw and pitch, interpolated between ticks; ground state
  shown by a shadow disc; a fading trail coloured by speed (green = normal, red = above the allowed maximum).
- **Events on the scene:** setbacks as an arrow from the pulled-from position to the pulled-to position;
  hits as a line to the target offset with a marker; flags as a pulse on the player with a label.
- **Timeline:** a bar under the viewer with play/pause, scrub, frame step back/forward, speed (0.25×, 0.5×,
  1×, 2×), current time, and markers for flags (by category colour), setbacks and hits; clicking a marker or a
  flag in the flag list jumps there; the viewer starts at the clip window the bot picked.
- **Camera menu:** follow (orbit around the player as it moves), free (orbit stays put), first person (the
  player's own view), top-down; reset view.
- **Overlay panel:** live values at the current tick: speed vs max, vy, ground, last flag, ping.
- **Keyboard:** space play/pause, ←/→ frame step, 1-4 camera modes, F full screen.
- Works on phone (touch, full-screen button, controls sized for fingers) and desktop.

### 5. Discord post

The case embed gets a link button "3D replay" → `https://cheats.dbsdw.com/case/<id>` next to Approve/Deny.
The video stays in the post. Existing open posts are updated with the button.

### 6. Hosting

- nginx on node1: `cheats.dbsdw.com` server block like `plan.conf` (443 + HTTP→HTTPS on 80, Cloudflare real-IP
  snippet) → `http://127.0.0.1:8780`.
- Cloudflare: proxied A record `cheats` → node1, once the owner gives Cloudflare access; then certbot
  webroot cert for cheats.dbsdw.com.
- New image tag `dbsdw-watch:0.6`, shipped as before; `run-node1.sh` adds `-p 127.0.0.1:8780:8780` and the
  OAuth secret mount.

### 7. Testing

- Plugin: unit tests for the flag queue/flush and the block snapshot encoder (palette, RLE, hidden blocks,
  cap); compiled with the javac script; CI builds the jar.
- Decider: unittest for `/flags` ingest, queries, sessions, OAuth callback (mocked Discord), auth on every
  route, CSRF, case JSON.
- Viewer: Playwright on desktop and a phone profile against a real case: loads, plays, scrubs, camera modes,
  pinch; screenshot check.
- Live: an owner cheat test on server 4 (deopped) end to end: flags appear on the site within seconds, the case
  posts to Discord with the 3D link, the replay shows the blocks.

## Left to the builder

Exact colour table, chart library choice (or plain canvas), page styling, SQLite schema details, flush
interval tuning, the RLE format details, and how the overview charts are drawn.

## Needed from the owner

- Nothing blocking. Cloudflare access for the DNS record is available through the Cloudflare connector.
