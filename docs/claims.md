# DbsdwClaims — operations

Design: `docs/superpowers/specs/2026-12-13-claims-design.md`. This page is about running it.

## Live (server 4, since 2026-12-13)

- Plugin `plugins/DbsdwClaims.jar`. Its config is `plugins/DbsdwClaims/config.yml` (mode 600), which holds
  `decider.url: "http://dbsdw-watch:8765/"` and the same token as DbsdwWatch. The book is `plugins/DbsdwClaims/claims.json`.
  A broken book is copied aside, and the plugin then refuses to start rather than run with an empty book.
- TAB `groups.yml` `_DEFAULT_` tab/tag prefix: `%dbsdwclaims_status%%luckperms-prefix%` (backup `groups.yml.bak-claims`).
- LuckPerms group `king` (empty) exists. `kingevent.sk` adds the King to it, and the plugin checks `group.king`.

## How it works (owner, 2026-12-13)

- **Claiming needs no staff.** The first `/claim` of a player opens a six-page explanation with picture cards (font
  `dbsdw:claims`, `tools/survivalpack/claim_cards.py`); `/claim rules` shows it again. In the menu map: click a free
  chunk twice, or "Claim this chunk". The first claim of a team asks once more. Refused when someone outside the team
  stands in the chunk or built there (one chest, bed, door or other base block, any block of the last 15 minutes, or 3+ other blocks), near a
  WorldGuard region, or during the raid/re-claim cooldowns; when the decider can't answer, refused too.
- **Detection is only for players who did not claim.** Their bases are detected and go to staff (Discord
  #base-claims and the site, Confirm/Deny). A detected base counts as a base for the no-raid rule while it waits and
  once confirmed (claimed players can't raid it); a denied one does not. Other players who did not claim can still
  raid it. Claimed teams are never detected: their claimed chunks are untouchable anyway.
- A confirmed base goes to the plugin (`claims.base`) and shows only in its owner's `/claim` menu (green on the
  map, "Your base is protected"). No chat message.

## Survival pack

The live `plugins/DbsdwSurvival/survival-pack.zip` is a merge of several branches (tips cards, gray items, ...). Never
replace it with one branch's CI zip: add the new files to the live zip (2026-12-13: live zip + 118 claim files).

## Decider (node1, `dbsdw-watch` image 0.39 (base merging, auto-expansion, level views, real see-through))

- CoreProtect is read with the MySQL user `claims_ro` (SELECT on `survival_coreprotect` only). The password is in
  `/opt/dbsdw-watch/cp-mysql-password` (mode 400, uid 10001). `run-node1.sh` mounts it only when that file exists.
- State is in `/opt/dbsdw-watch/data/claims/`:
  - `state.json`: pushed by the plugin.
  - `placed/`: the placement index per chunk.
  - `cursor.json`: the last CoreProtect rowid read.
  - `detections/`
  - `log.jsonl`
- What counts (2026-12-15, after the first launch batch was all false): water, lava, portals and fire are never
  "placed blocks". CoreProtect on server 4 logs flowing water (`water-flow`, `liquid-tracking`) as placed by the
  player who poured it, so one bucket in a cave gave hundreds of blocks. A cluster without a marker needs blocks over
  9+ columns, 3+ wide both ways: pillars, bridges, paths are not bases. A denied chunk comes back after 50 more
  blocks or any new marker. Detections from before 0.31 were counted again without liquids at the first start
  (`countsOld` keeps the old numbers).
- Detection runs every 10 min, or sooner after `/claim` requests. `CLAIMS_DETECT=0` turns it off.
- Commands to the plugin go through the queue `commands-survival-claims.json`. The plugin polls it every ~5 s.

## Merging and growth (2026-12-16)

- One base, whoever built it: touching or overlapping chunks (8-neighbours) of different teams or players are one
  base with every owner (`owners`). The detector groups touching clusters; the store merges open detections that
  touch: a waiting one into a protected one or into an older waiting one, a protected one into an older protected
  one (both were confirmed, so it stays protected). Counts are taken again from the index, not added up. A merged
  detection gets status `merged` and `mergedInto`. A staff decision or edit merges right away.
- The plugin keeps one base per id and owner: `claims.base` goes out once per owner, with the detection id for the
  first owner and `<id>.<sha1(owner)[:8]>` for the others (`pushed` remembers them, so an owner that leaves gets
  theirs taken away). Owner ids are mapped to what the plugin knows now (a player who joined a team counts as it).
- Auto-expansion: a waiting detection that touches a protected base is merged into it and protected at once.
  `confirmedSize` is the size staff confirmed (or saved). When the base is 5+ chunks bigger (`REGROW_CHUNKS`), or a
  builder it did not have joins, it goes back to waiting with `regrow` = {from, protected, owners, newOwners}: the
  old protection stays with the plugin meanwhile. Confirm protects all of it; Deny keeps only `regrow.protected` and
  puts the grown chunks in `deniedChunks` (they come back after 50 more blocks or a new marker, like a denied base).

## What staff see

- A base's level (`claims_view.py`): two blocks above the floor with most of its important blocks (no important
  blocks: just above its top block). `/api/claims/<id>/view[?y=][&placed=1]` gives the floors, that level and a
  top-down picture of it from the saved world: per column the highest block at or under the level, so a cave base or
  a base under a roof shows its rooms. With `placed=1` also the blocks its owners placed.
- 2D map: opening a base lays that picture over its chunks; "Laag" ▲▼ and the floor buttons change it,
  "Oppervlak" shows the normal map. Important blocks on another floor are hollow.
- 3D: opening a base (or pressing 3D while one is open) turns on "Doorkijk": the world is fetched again
  (`/api/map/survival/world?...&base=<id>`) with the natural ground in the base's chunks taken away from its lowest
  block up (stone, dirt, water, leaves, ores...; `claims_view.NATURAL`), unless a player placed that block. What was
  built stays in its real blocks, the ground around and under it as usual, and the cut sits 3 blocks above its
  highest important block. Doorkijk off: the cut goes to the level of its busiest floor. (0.38 drew the world as
  glass with only the owners' logged blocks as plain cubes: unreadable.) A level change drops the old world at once (the
  old surface with its water no longer comes back over the cut for seconds), and going back to 3D keeps the world's
  origin (the blocks were drawn out of place).
- Discord: the picture is that level with the base outlined and its important blocks marked; the surface map only
  without the saved world.

## Staff

- Discord: #🛡️・base-claims (`CLAIMS_CHANNEL_ID`). Confirm asks "Sure?" first; it protects the base against claimed players.
- Site: staff.dbsdw.com/map → panel "Basissen" (confirmed = "Beschermd"). Click a chunk of a waiting base to untick
  it; click a chunk next to the open base (waiting or protected) to add it (dashed with a plus), then Bevestigen or
  Toevoegen. The decider checks every added chunk: it must touch the base, and it may not be claimed, in someone
  else's base or next to a protected area. Adding to a protected base sends the whole base again (`claims.base`
  replaces by id). The open base shows its important blocks (bed, chests, furnaces...) on the map and in a list.
- Change a decision later (site "Heropenen", console `claimsadmin.py reopen <id> <name>`): a denied or confirmed base
  goes back to waiting with every chunk it had (found and added by staff); a confirmed one leaves the plugin's
  protected bases (`claims.base` with no chunks) but, like every waiting detection, still counts as a base for the
  raid checks. Then untick, add and confirm (or deny) again. A protected base can also be changed in place: click
  its chunks to take them off, chunks next to it to add, then "Opslaan" (`/api/claims/<id>/edit`, console
  `claimsadmin.py edit <id> <name> +chunk -chunk`). A denial records the counts of that moment (without liquids).
- 3D on a base shows the proof: its important blocks (beds, chests, furnaces...) glow through the ground with a tag per
  kind, and in the overworld the level is cut two blocks above the floor that holds most of them (so the rooms are
  open), with the camera looking down at it. Without important blocks the cut is just above the base's top block.
- Staff confirm protects the base against claimed players; nothing is offered to the player and it costs nothing (the
  site and Discord no longer show a price).
- "Teleporteer mij" (site): the site account is the staff member's Minecraft name. Only when they are online on
  survival (live map) and the plugin announced `features: ["tp"]` in its state push (DbsdwClaims with `claims.tp`).
  The plugin checks `dbsdw.claims.admin`, finds a safe spot within 16 blocks (same search as `/claim escape`) and
  reports back on `/claims/tp-result`. Without the feature the site shows the `/execute in ... run tp` command.
- In game: `/claimadmin info|status|give|remove|combat|bypass`.
- Console (node1): `docker exec dbsdw-watch python claimsadmin.py list pending | show <id> | deny <id> <name> |
  confirm <id> <name> [chunks to untick]`. Same decision as the site; the Discord post follows.

## Checks after a deploy

1. `latest.log` shows `DbsdwClaims on: N claimed owners, decider http://dbsdw-watch:8765/`.
2. `/opt/dbsdw-watch/data/claims/state.json` has a fresh `received`.
3. Put `[{"type":"claims.refresh","time":1}]` in `data/commands-survival-claims.json` (owner 10001). It must disappear within ~10 s.
