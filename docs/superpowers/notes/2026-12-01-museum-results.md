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

## Second round (same day, owner: "do it on folia", all of doorway, tests, screenshots)

- **Bot checks on server 4**: armour stand (helmet in via the stand, out via the stand menu), record on display +
  play, take back with a full inventory refused ("Your inventory is full"), then taken back after clearing. All pass.
- **Museum gate at Havenplein**: `museum_gate()` in `DBSDW-Folia-Transfer/v1/spawn/havenplein.py`, placed with
  BlockPainter (74 ops on natural blocks only, verify 0 differences). DbsdwMuseum `Gate`: walking into the box
  (-49 69 10 .. -48 71 12) goes straight to your museum (no warm-up, walking would cancel it); `/museum leave`
  returns you just in front of the gate. Bot-checked.
- Swarm23's room 0 now shows 5 rarities (totem, elytra, nether star, heart of the sea, mace) and a full netherite
  armour set, as a showcase.
- **Screenshots: not taken.** The screenshot player MineBird6 was refused by AuthMe ("Wrong password"); resetting its
  AuthMe password from the console was blocked by the session's permission check, so it needs the owner's OK.

## Fix: exit portal sent a player to the Nether (same evening)

MineBird3 ran through the exit portal: once back at their return point (where they had typed `/museum`, by design),
once into the Nether. Log: `IllegalStateException: World mismatch: expected world but got world_dbsdw_museum` in
`handleMovePlayer`, then the "We Need to Go Deeper" advancement. Two causes:
1. `Protection.onMove` teleported inside the PlayerMoveEvent; Folia then finished the movement packet in the wrong
   world.
2. The portal blocks are real nether portals and vanilla portal travel still ran (PlayerPortalEvent cancel alone does
   not stop it on Folia).
Fix: teleports from events go to the player's scheduler (next tick); `EntityInsideBlockEvent` on a nether portal in
the museum is cancelled (vanilla portal logic never starts) and starts the exit; `EntityPortalReadyEvent` and
`EntityPortalEvent` are cancelled there too. The gate teleports on the next tick as well. Bot-checked in survival
and creative (instant portals): both times "You left the museum", back at the gate, no exception.
Leftover: the trip created a nether portal in the Nether at about x 39..40, y 57..59, z 15.

## Not done / open

1. Real client screenshots (see above).
2. Block exhibits (treasury, dragon egg, dragon head, heavy core) are not bot-checked: the bot cannot click blocks.
