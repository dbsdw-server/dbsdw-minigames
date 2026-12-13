# Personal collection rooms (museum) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Every survival player on server 4 gets a museum room in a void dimension where they put substantial items on display; anyone can visit.

**Architecture:** A datapack adds the void dimension `dbsdw:museum` (checked on a Folia 26.3 copy on 2026-12-01: it loads).
The room is a Python canvas module (`tools/maps/museum.py`) that exports a block list plus exhibit anchors as plugin
resources; the new plugin DbsdwMuseum places the room per player on the room's region thread, keeps donated items in
per-player YAML (the source of truth) and shows copies in fixed glow item frames, armour stands and real blocks.

**Tech Stack:** Java 25, Paper/Folia API 26.3, JUnit 6, Python 3 (tools/maps), DbsdwLang, DbsdwSurvival menus.

**Spec:** `docs/superpowers/specs/2026-12-01-collection-rooms-design.md`

## Global Constraints

- Folia: block/entity work only on the owning region thread; teleports with `teleportAsync`.
- Exhibits: glow item frames, armour stands and real blocks only (Geyser and ViaBackwards); no display entities.
- English messages with Dutch twins, same keys and placeholders (`MessagesParityTest`); file has a `version`.
- Room grid: room n at x = (n mod 64) × 256 + 64, z = (n div 64) × 256 + 64, floor y = 64 (origin y 63).
- Separate plugin `museum/`, jar `DbsdwMuseum`, `depend: [DbsdwLang, DbsdwSurvival]`,
  `softdepend: [DbsdwProgress, DbsdwCollections, PlaceholderAPI]`.

## Review Focus

- Donate then server crash before the display is placed → item is in storage and comes back on the next visit.
- Take back with a full inventory → refused, item stays on display.
- Two clicks in the same tick on the same exhibit → only one donation / one retrieval.
- Visitor right-clicks / punches / shoots an exhibit → nothing moves, nothing drops.
- Player logs out inside the room → on login still in the room, the exit still brings them back.

---

### Task 1: Room build (`tools/maps/museum.py`) + export

**Files:** Create `tools/maps/museum.py`, `tools/maps/museum_export.py`; output
`museum/src/main/resources/room.txt` and `museum/src/main/resources/exhibits.yml`.

- [ ] Canvas ~49 × 49 × 18: central rotunda (Hall of Rarities) with a glass dome, four wings (Records north,
      Trophies east, Armoury west, Treasury south), entrance/exit at the south end of the treasury? no: exit portal
      door in the rotunda's south arch. Palettes, gradients, lighting, no flat walls.
- [ ] Each exhibit is declared in the module as `(id, kind, x, y, z, facing, accepts, points, wing)`;
      kinds `frame`, `stand`, `block`, `disc`.
- [ ] `museum_export.py` writes `room.txt` (`palette` lines then `x y z index`), `exhibits.yml`, previews to
      `tools/maps/out/museum/` (iso with the roof cut off, top-down).
- [ ] Check: block ids known in 26.3; every exhibit anchor is air with a solid block behind (frames) or below
      (stands/blocks); spawn point walkable.

### Task 2: Pure model + tests (`museum/`)

**Files:** `RoomGrid`, `Exhibit`, `ExhibitBook` (loads `exhibits.yml`), `Accepts`, `RoomData` (exhibit id → stored
item bytes + time, score), `RoomTemplate` (parses `room.txt`), tests for each.

- [ ] `RoomGrid.origin(int n) -> int[]{x, y, z}`; test n = 0, 63, 64.
- [ ] `Accepts.matches(String rule, Material m)`: rule `item:<MATERIAL>[,<MATERIAL>]`, `slot:helmet|chest|legs|feet|weapon|offhand`.
- [ ] `RoomData.donate(id, bytes, time) -> boolean` false when filled; `take(id) -> byte[]` null when empty;
      `score(ExhibitBook)`.
- [ ] `RoomTemplate.parse(Reader)`; test palette indices and block count.

### Task 3: Storage + rooms service

**Files:** `RoomStore` (per-player YAML, temp file + atomic move, written at once on every change),
`RoomIndex` (`index.yml`: next room number, uuid → room, name → uuid, scores).

- [ ] Round-trip test of a stored item's bytes and the return location.

### Task 4: Placement, display, protection, travel

**Files:** `RoomBuilder` (load chunks async, place template on region thread, version stamp), `Display`
(reconcile entities with RoomData; entities tagged `dbsdw:museum` PDC with exhibit id + owner), `Protection`
(cancel edits/damage/manipulation in the dimension), `Travel` (warm-up 3 s, combat tag 10 s, return location),
`Exits` (exit door pressure plates → leave).

### Task 5: Menus, commands, placeholders, buttons

**Files:** `MuseumMenus` (confirm donate, take back, visitor info, exhibit list, browse), `MuseumPlugin`
(`/museum [visit <name>|browse|leave|admin return|rebuild <player>]`), `MuseumPlaceholders` (`score`, `filled`),
profile section (soft), collections button (soft, `CollectionMenus` main menu slot), messages EN/NL.

### Task 6: Verify and deploy

- [ ] `./gradlew :museum:build` on node1 (local Gradle is OOM-killed), CI green.
- [ ] Folia copy on node1: plugin + datapack, real client screenshots of the room (tools/screenshot).
- [ ] Server 4: back up, datapack into `world/datapacks/`, jars, restart only with 0 players online, bot check.
