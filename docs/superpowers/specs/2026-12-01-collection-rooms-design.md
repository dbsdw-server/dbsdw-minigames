# Personal collection rooms (museum) — design

Date: 2026-12-01. Status: draft, waiting for the owner's approval.

## Intent

Every survival player on server 4 (Folia) gets their own museum room: a good-looking hall where they show off the
special things they found. Not every item in the game: only the substantial ones (rare finds, boss and tough-mob
drops, gear, precious blocks). Players put real items on display, other players come and look. Showing off is the
whole point; there is no money or perk for it.

Owner's words: "a personal collection room per person with some way to get there", "not every single item, maybe
only the substantial ones, like a cool room". Owner answers (question tool, 2026-12-01):

- **Fill method**: the player donates the real item (it leaves the inventory and goes on display).
- **Take back**: yes, any time, free. The exhibit goes dark again.
- **Reward**: just the display. A room score is shown on a leaderboard and in `/profile`.
- **Visitors**: anyone can visit anyone's room and look.
- **Where**: approach A, an own void dimension (below).

## Goals

- One room per player, the same layout for everyone, built automatically the first time it is needed.
- About 100 exhibits in four wings; each exhibit accepts one specific kind of item.
- Donate by right-clicking an empty exhibit with the item; take back by right-clicking your own filled exhibit.
- Donated items are kept exactly (enchantments, names, trims, durability) and shown exactly.
- Getting there: `/museum`, `/museum visit <name>`, a browser menu, buttons in `/collections` and `/profile`, and a
  doorway at Havenplein (spawn). An exit door in the room brings you back where you came from.
- Works for Java (all versions Via lets in) and Bedrock (Geyser) players.

## Non-goals (v1)

- Players building or decorating inside their room themselves.
- Money, perks or quest progress for donating.
- Exhibits for every collection entry (no decorative wing, no common resources).
- Room upgrades, themes, or extra wings that unlock.
- Visitor likes, comments, guestbook.

## Anti-goals

- **Any way to lose or duplicate an item.** Donation and retrieval must be atomic and survive crashes, restarts,
  full inventories, disconnects mid-click and two clicks at once. This is the one thing that must never go wrong.
- Visitors (or the owner) being able to grab, break or move anything in a room.
- A room that is stuck: player can't get out, or is sent somewhere unsafe.
- Lag on Folia: rooms must not share a region with each other or with the survival world.

## Constraints

- Server 4 runs Folia 26.x (world format with `world/dimensions/minecraft/...`). Folia does not allow
  `Bukkit.createWorld` at runtime, so the rooms live in a **datapack dimension** loaded at startup.
- Folia threading: room blocks and entities are touched only on the owning region thread
  (`RegionScheduler`/`EntityScheduler`); players move with `teleportAsync`.
- Geyser (Bedrock) and ViaBackwards (old Java clients) do not show item/block display entities reliably, so exhibits
  use **glow item frames** and **armor stands** (and real blocks where that fits), not display entities.
- Console `fill`/`setblock` do not work on this Folia server; the plugin places the room itself.
- Separate plugins on the survival core (owner's rule for quests/progress/collections): new plugin
  **DbsdwMuseum** (`museum/`), `depend: [DbsdwSurvival, DbsdwLang]`, `softdepend: [DbsdwCollections, DbsdwProgress]`.
- Text in English with Dutch via DbsdwLang (`messages_en.yml`, `messages_nl.yml`); raise the messages version when
  texts are added. Menus use the survival core's `Menu`/`SurvivalUi` look.
- The owner edits Havenplein in game: the spawn doorway is placed with BlockPainter after diffing the spawn, keeping
  the owner's edits.
- Survival look, no army style.

## Approaches considered

1. **Own void dimension (chosen).** Datapack adds `dbsdw:museum` (empty generator, fixed time, no weather, no mob
   spawns). Rooms on a grid, one per Folia region. Nothing to walk or fly in from, the plugin cancels all edits in the
   dimension. Risk: Folia 26.x loading datapack dimensions is untested → spike first, fall back to 2.
2. **Far away in the overworld sky** (e.g. around x = 2,000,000, y = 250). Certain to work, no new world, but terrain
   generates underneath, players can fly/pearl to it, needs WorldGuard regions and border checks. Fallback only.
3. **One shared museum at Havenplein with per-player contents sent as fake packets.** No grid, but two players in the
   same room see different things, Bedrock support is weak, much harder to build, and it touches the owner's spawn.
   Rejected.

## Design

### The dimension and the grid

- Datapack `dbsdw-museum` in `world/datapacks/`: dimension type with fixed noon, no skylight changes, no raids, no
  bed/anchor use; dimension `dbsdw:museum` with a flat generator of zero layers (all air) and `the_void` biome.
- Room `n` (0, 1, 2, …) sits at x = (n mod 64) × 256, z = (n div 64) × 256, floor at y = 64. 256 blocks apart keeps
  each room in its own Folia region (16×16-chunk region sections). Room numbers are handed out in order on first use
  and never reused.
- The plugin cancels in this dimension: block break/place, bucket use, entity damage, hanging-break, item-frame
  rotate/take, armor-stand manipulate, item drop and pickup, ender pearls/chorus fruit, mob spawning. Fall below
  y = 0 → back to the room door.

### The room (one template for all)

About 48 × 48 blocks, a central hall with four wings. Style: survival museum — polished deepslate and stone-brick
floor, dark oak and spruce timber, copper and lantern lighting, glass display cases, a skylight with a fixed
noon sky. Built in code with the `build-in-code` workflow (Python generator → structure file), placed by the plugin
on the region thread the first time the room is used. The template has a version: when it changes, rooms are rebuilt
on next entry and the exhibits re-placed from storage.

Wings and exhibits (final list generated by `tools/museum/generate_exhibits.py` into `exhibits.yml`):

| Wing | Exhibits | How it is shown |
|---|---|---|
| **Hall of Rarities** (centre) | dragon egg, dragon head, elytra, heavy core, mace, nether star, totem, enchanted golden apple, heart of the sea, trident, sniffer egg, … (the 51 "rare" collection entries minus discs) | glass case on a pedestal, glow item frame inside; blocks like the egg and heads stand as real blocks on the pedestal |
| **Record room** | the 19 music discs | a jukebox wall; the disc sits in a frame above its jukebox |
| **Trophy hall** | one signature drop per tough and boss mob (blaze rod, ghast tear, shulker shell, breeze rod, echo shard, wither skeleton skull, …) | wall plaques: frame + name sign of the mob |
| **Armoury** | 4 armour stands (helmet, chestplate, leggings, boots, main hand, off hand each) + a weapon rack (sword, axe, bow, crossbow, trident, mace) | armour stands; rack of frames. Any item of the right slot type is accepted |
| **Treasury** | one block each: diamond, emerald, netherite, gold, iron, lapis, redstone, copper, amethyst, quartz, coal, ancient debris | real blocks in lit wall niches |

An empty exhibit shows a dim frame / empty stand and a sign "?" (Java and Bedrock both read signs).
A filled one shows the item, a hologram-free sign with the item name, and lights up (lamp under the case switched on).

### Donating and taking back

- Right-click an empty exhibit in **your own** room while holding a matching item → a small confirm menu
  ("Put on display" / "Cancel"). On confirm: one item (stack size 1) is taken from the hand, the exhibit is
  stored, then shown. Containers with contents (shulker boxes, bundles) are refused.
- Right-click your own filled exhibit → menu with the item, "Take back" / "Close". Take back is refused when the
  inventory is full ("Make room in your inventory first").
- Visitors right-clicking an exhibit see an info menu: the item with its enchantments and name, and the date it was
  donated. Nothing else.
- `/museum` without a room in front of you opens a list menu of all exhibits (filled/empty), so a player can also
  see what's missing without walking.

**Item safety (the anti-goal):**
- Storage per player: `plugins/DbsdwMuseum/rooms/<uuid>.yml` with room number, return location, and per exhibit the
  item as `ItemStack#serializeAsBytes` (base64) plus the donation time. Written to a temp file and moved in place.
- Order on donate: check → remove from hand → write storage (synchronously on that player's thread, small file) →
  place the display copy. On take back: check room in inventory → clear storage entry and write → add to inventory →
  clear display. Each player's room has one lock so two clicks can't interleave. If the write fails the item goes
  back to the player.
- The frames and stands hold **copies** and are only decoration: frames are fixed and invulnerable, stands
  invulnerable with all slots disabled. Storage is the truth; on every room entry the plugin reconciles the
  entities with storage (respawn missing, remove extras, fix wrong items).
- Admin: `/museum admin return <player>` gives every stored item back (for a reset or a broken room),
  `/museum admin rebuild <player>`.

### Getting there and back

- `/museum` — your own room (built if needed). `/museum visit <name>` — someone else's (only if they have a room),
  also while the owner is offline.
  `/museum browse` — menu of rooms sorted by score (heads, score, exhibits filled), click to visit.
- Buttons: "My museum" in `/collections` and `/profile` (soft-depend; added in those plugins behind a check).
- Havenplein: a museum doorway (arch with a sign) placed with BlockPainter; walking through it sends you to your own
  room.
- Leaving: an exit door in each room returns you to the saved return location (where you used the command / door);
  `/museum leave` does the same. The return location is stored, so it survives logging out inside the room.
- Teleporting in is refused while combat-tagged (PvPManager) and gets a 3-second still-stand warm-up, like
  Essentials homes, so the museum is not an escape from a fight.
- Arriving players get a title "<name>'s Museum" and visitors see the owner's room score.

### Room score

Score = sum of exhibit points (rarity: unique 25, rare 10, trophy/boss 10–25, armour/weapon slot 3, treasury block 5).
Shown in `/museum browse`, `/profile` (soft-depend), and a PlaceholderAPI placeholder `%dbsdwmuseum_score%` for an
ajLeaderboards board.

## Left to the builder

- Exact room layout, block palette and exhibit positions (generator script, screenshots to the owner before deploy).
- The exact trophy-drop list per mob and points per exhibit (generated list; owner can edit `exhibits.yml`).
- How the template is stored and placed (vanilla structure file via `StructureManager`, or BlockPainter-style
  block list) — whatever places reliably on a Folia region thread.
- Menu art (reuse the survival pack's backgrounds where possible).

## Calls made without the owner (check these)

- Name **Museum** / `/museum` for the plugin, command and room title.
- Exhibits accept any matching item; the player does not need the collection entry first.
- 3-second warm-up and no entry while combat-tagged.
- Visiting works while the owner is offline.
- Score points per exhibit as in the table above.
- The Havenplein doorway position: next to the existing paths, placed after diffing the owner's spawn edits; the
  owner sees a screenshot before it goes in.
- On a survival reset, `/museum admin return` gives everyone their items back before the world changes.

## Steps (rough)

1. **Spike:** datapack void dimension on a Folia 26.x copy (node1 docker): loads at startup, `teleportAsync` into it,
   chunks generate empty, entities persist. If it fails, switch to approach 2 and tell the owner.
2. Room template generator + screenshots for the owner.
3. DbsdwMuseum plugin: storage, exhibits, donate/take-back, protection, commands, browse menu, score.
4. Buttons in collections/profile, placeholder, messages EN/NL.
5. Tests (storage round-trip, donate/take-back ordering, full inventory, concurrent clicks), bot check on server 4.
6. Deploy: datapack + plugin (restart with 0 players), Havenplein doorway via BlockPainter after the spawn diff.
