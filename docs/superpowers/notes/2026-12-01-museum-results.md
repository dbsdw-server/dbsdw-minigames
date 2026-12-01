# Museum (personal collection rooms) — results, 2026-12-01

Design: `docs/superpowers/specs/2026-12-01-collection-rooms-design.md`. Plan: `docs/superpowers/plans/2026-12-01-collection-rooms.md`.
Branch `museum` (worktree `../dbsdw-minigames-museum`).

## What runs on server 4 (Folia 26.3, 9c30a937) since 2026-12-01 17:20

- Datapack `world/datapacks/dbsdw-museum`: dimension `dbsdw:museum` (overworld type, flat generator with no layers =
  void). Folia loads it at startup (checked first on a copy on node1); WorldGuard sees it as `world_dbsdw_museum`.
  Time and weather follow the overworld (the dimension shares its level data), so the plugin does not touch them.
- `DbsdwMuseum-0.1.0-SNAPSHOT.jar` and a rebuilt `DbsdwCollections` (My museum button at slot 39, messages v5).
- Room n at x = (n mod 64) × 256 + 96, z = (n div 64) × 256 + 96, floor block y 63. Room 0 belongs to the test bot Swarm23.

## The room

`tools/maps/museum.py` (exported by `museum_export.py` into `museum/src/main/resources/room.txt` + `exhibits.yml`):
a floating island with a garden, a domed hall with a beacon (Hall of Rarities: 8 pedestals + 24 glass wall cases) and
four wings: Records (21 jukeboxes with the disc framed above), Trophies (16 mob drops on plaques and pedestals),
Armoury (4 armour stands × 6 slots + a 7-piece weapon rack), Treasury (12 precious blocks in lit niches, the
arrival point, the guide lectern and the exit portal under the owner's head). 112 exhibits, 36,733 blocks.
Previews: `maps-previews/museum-*.png`. Changing the build changes the checksum, so every room is rebuilt at its
next visit (items stay: they are in the player files).

## Bot check on server 4 (Swarm23 through dbsdw-bot-viaproxy)

`/museum` → warm-up → "Building the museum" → room built in 336 ms → title "Your Museum, 0/112 on display".
Right-click on the totem pedestal with a totem → "Put on display?" → confirm → "+15 score", totem gone from the hand.
Right-click again → "Exhibit" menu → Take back → totem back in slot 0. `/museum list` opened, `/museum leave` went
back to where the bot came from. No errors in the server log.

## Not done / open

1. **Havenplein doorway**: not placed. The design promised the owner a look first, and the spawn has owner edits
   (diff + port before any change). Until then: `/museum`, the /profile and /collections buttons.
2. **Real client screenshots**: skipped, the screenshot client needs 2.5 GB and node1 had 2.8 GB free next to the
   live server. The owner can look in game.
3. A full inventory, a stand slot and a jukebox record are unit-tested or code-read only, not bot-checked (the bot
   cannot click blocks).
