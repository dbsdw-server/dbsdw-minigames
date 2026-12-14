# Building method for arenas

How the paintball arenas are built: in code, checked offline, then placed on the server with
vanilla commands. The tools are in `tools/maps/`; the first two maps (`woudfront`, `duinbasis`)
were made this way on 2026-11-22.

## What good building looks like (research)

Sources are listed at the end. The points that matter for arenas:

**Looks**

1. **Palettes, not single blocks.** A large area of one block reads as flat and fake. Mix 3–5
   blocks of the same colour family with different textures (stone bricks + cracked + andesite,
   sand + sandstone + smooth sandstone).
2. **Gradients.** Order a palette from dark to light and run it bottom to top: darker, dirtier and
   mossier at the base, lighter at the top. Don't skip steps, or you get visible stripes.
3. **Depth.** No flat walls: frames (corner posts, pilasters) that stick out one block, windows and
   doors set back, roofs that overhang, trims of stairs and slabs, beams poking out of walls.
4. **Shape before detail.** Varied heights and silhouettes (gable, tower, chimney, crane) matter
   more than fine detail; too much detail is noise.
5. **Terrain that blends.** Noise heightmaps instead of flat ground, soft material transitions
   (path → coarse dirt → grass, sand → smooth sandstone), banded rock (strata) on cliffs.
6. **Wear and story.** Ruins, missing blocks, rubble, moss, props (crates, barrels, hay, tools)
   placed by rule near walls, never in the main walking lines.

**Play** (multiplayer level design)

1. **Symmetry for fairness.** Both teams get the same map. A 180° rotation (instead of a mirror)
   keeps it fair while each side of the map still looks different from where you stand.
2. **Three lanes** with different ranges: one long-range, one mid, one close-quarters. Several
   routes between any two points so no single chokepoint can be camped.
3. **Cover everywhere, open sightlines rarely.** Cover within a few blocks of most floor; long
   sightlines only on purpose (one lane, a tower), never from spawn to spawn.
4. **Landmarks** so players know where they are (bridge, crane, tower, well).
5. **Hard borders** that look natural (dense trees, cliffs) with barrier blocks behind them; in
   Paintball leaving the bounds is an elimination.
6. **Team colours off large surfaces**: red and blue paint splats must stay readable (plan 6 note).

Minecraft-specific numbers used: a player is 1.8 high (1.5 sneaking), eye height 1.62 (1.27
sneaking). So a 1.5-high wall (block + slab) lets a standing player shoot over it and hides a
sneaking one; 2 high is full cover. A player steps up 1 block and the power-up flood fill drops
at most 3.

## The method

1. **Block-out first.** Write the layout as data: base rectangles, gates, lanes, paths
   (polylines), the centre feature, spawns and flags. Only the west half (team 0); the east half
   is the 180° rotation (`Canvas.rotate_west_half`). Anything that crosses the centre line must be
   built in the west half at both `z` and `sz-1-z` (fords, the well).
2. **Terrain.** `height(x, z)`: value noise, flattened near buildings and lanes, rising at the
   edges into the border. Columns get stone/dirt/sand below and a palette on top.
3. **Pieces.** Reusable parts in `tools/maps/parts.py` (trees, bushes, boulders, sandbags, crates,
   tents, watchtower, containers, camo nets, palms, flag podium), each with depth built in.
4. **Paint.** `Pal` (weighted mix, optionally in patches) and `Grad` (bottom-to-top gradient with a
   noisy edge) are block materials, so any shape can be filled with them. Everything is keyed on
   the position hash, so the same code always gives the same map.
5. **Scatter by rule.** Trees and props on a jittered grid, with masks (no trees on paths, in the
   trench, near buildings, on the creek) and densities per lane.
6. **Fix-ups.** Fences, panes and walls get their connections from their neighbours
   (`fix_connections`), because the fills run in `strict` mode (no block updates: sand doesn't
   fall, leaves don't decay, nothing pops off).
7. **Check offline, every time** (`build.py` prints it and writes `report.txt`):
   - every block id exists in 26.3 (`blocks-26.3.txt`, from the server jar's loot tables);
   - walkable floor from the spawns (the same rules as Paintball's power-up flood fill), both
     teams' spawns on it and both flags reachable;
   - no spawn sees an enemy spawn;
   - share of floor with full cover within 3 blocks (aim 55–85 %);
   - share of far (30+ blocks) floor pairs that see each other (aim 5–25 %).
8. **Look offline.** `iso.png` (isometric, ambient-occluded) and `top.png` (map with spawns in
   team colours and flags in white), plus close-ups. Cheap, so they replace most screenshots.
9. **Place.** `fills()` merges equal blocks into boxes (max 32 768 blocks per fill) and writes
   datapack functions (≤ 12 000 commands each, under `max_command_sequence_length` 65 536).
   `deploy.sh` uploads them, reloads datapacks (and stops if the server rejects a function),
   force-loads the area, clears it and fills it, then writes the arena file.
10. **Verify on the server** with `execute unless block … run say MISSING` on a random sample of
    blocks, then a few real screenshots for the final look.

## Lessons from the owner's first look (2026-11-22)

- **No lone thin posts.** A single wall, fence or chain block with nothing to connect to reads as
  a random stick. Use them only in lines (railings, rails, poles with arms), never as a parapet
  or roof decoration; a block/slab crenellation reads better than alternating wall posts.
- **No chain sculptures.** Chains only where something hangs from them (the crane container, the
  well lantern). Tank traps are concrete teeth (block + slab), not chain crosses.
- **Shutters lie flat against the wall.** An open trapdoor's `facing` must point away from the
  wall (outward), or it sticks out like a fin.
- **Ruins are shaped, not noisy.** Collapse one corner on a diagonal (walls step down, the roof
  over that corner is gone, rubble below) instead of random holes everywhere.
- **Nothing floats.** Props placed at a fixed height float over dips in noisy terrain (the
  sandbags outside Woudfront's gates did). Place props on `top_solid(x, z) + 1` (sandbags with
  `y=None`), never join blocks only by their corners (the first tents did), and let
  `Canvas.drop_floating()` remove any small group that doesn't reach the ground through other blocks.
  Both maps call it after the rotation; anything meant to hang must touch what it hangs from.
- **Team colour where it helps orientation.** Use the `team_` prefix in a block id (for example
  `team_wall_banner`); the rotation turns it into `red_` on team 0's half and `blue_` on team
  1's. Keep it to banners and small accents, never floors.

- **Carpets need a block under them.** Duinbasis's street shades were carpets on air; a block
  update popped one shade off in-game. Every carpet now sits on a top slab, as the camo nets do.
- **Wax the copper.** Plain lightning rods oxidise to green within hours; use `waxed_lightning_rod`.
- **Edits made in-game go into the code.** Diff the world against the canvas (`anvil.read_box` on a
  copied region file), keep the intended edits in an `owner_edits(c)` step before the rotation so
  team 1 gets them too, and restore everything else by redeploying. Duinbasis has one (2026-11-22).

## Using it

```sh
python3 tools/maps/build.py woudfront          # build, check, previews in tools/maps/out/woudfront/
tools/maps/deploy.sh woudfront --arena         # test server 5 only; the arena loads at the next start
```

The lobby is built the same way: `python3 tools/maps/build.py basiskamp`, then
`tools/maps/deploy.sh basiskamp`. A module with `LOBBY = True` skips the arena file and the
gameplay report; instead `build.py` writes `entities.mcfunction` (signs as text displays, the game
NPC as a Mannequin with the `dbsdw:game_npc` tag, removal of stray animals), `lobby.txt` (the
world positions the plugins' configs need) and a lobby report (every point of interest reachable
on foot from the spawn, no floor at the edge of the build). `deploy.sh` runs the entities function
after the fills.

A new map is a module in `tools/maps/` with `WORLD`, `ORIGIN`, `CANVAS`, `SPAWNS`, `FLAGS`,
`YAW`, `POWERUPS`, optional `CLOSEUPS`, and a `build()` function. Keep maps apart in the world:
Woudfront is x 300..449, z -50..49; Duinbasis x 300..449, z 100..199; Schaakwoud x 300..347,
z 300..347; Moerasdorp x 300..449, z 400..499 (the lobby is at 0,0 and `proef` at x 99..162).

## The maps

**Woudfront** (forest, 150 × 100, ground at y -55). Log palisade forts with a walkway behind the
front wall, two gates and a watchtower; a zig-zag trench with plank revetment, duckboards and a
half-high sandbag lip; a meandering creek through the middle with a wooden bridge and two
stepping-stone fords; a burnt-out two-storey stone farmhouse and a hunters' cabin on the flanks;
open meadow (north), mixed wood (centre) and dense forest with boulders (south).

**Duinbasis** (desert, 150 × 100, ground at y -55; second pass the same day: domes, annexes,
a village lookout tower, a gate arch with team banners, street shades, a burnt-out tank, an oasis
in the wadi, dry grass and rocky patches). Hesco-walled compounds with a two-storey HQ
bunker (roof position, antenna, firing slits), a water tank, a vehicle bay under camo netting and
a timber tower; a container yard under a yellow gantry crane with a hanging container; an adobe
village street with roof terraces, protruding roof beams and awnings; a plaza with a well,
market stalls and palms; a dry wadi with a wrecked truck and a footbridge; mesa outcrops and
banded cliffs at the edges; tank traps and sandbag nests in the open ground.

Third pass (2026-11-22, evening): the owner's in-game edits were ported into `owner_edits()`
(a supply cache dug into the south cliff off the wadi footbridge: tunnel, chests, barrels, a short
rail track, a sandstone roof; sugar cane at both oases; an opened doorway in a timber screen; a
removed roof slab; one floor tile), so both teams have them. A strip torn out of the dune south of
the centre and a loose sand pile were restored, the street shades rebuilt on slabs, and the
copper waxed. After the redeploy a fresh world snapshot equals the code (0 differences) and the
map is exactly 180° symmetric. Backup of the world before: node1
`/root/server5-duinbasis-backup-20261122/`.

Fourth pass (2026-11-24): the owner called the map "cooked": the ground looked like noise, the
houses had odd holes and strange blocks, and a 1v1 to 30 dragged on. Rebuilt in code:
- **Terrain**: the high-frequency fbm is gone. `dunes()` makes long ridges (gentle windward side,
  steep lee side, nothing under ~8 blocks), lone one-block bumps and pits are smoothed out, and
  near the centre line each column is blended with its rotated partner so the halves meet without
  a step. One sand palette with rare sandstone; the random gravel/coarse-dirt blotches are gone.
  Paving only on the streets and the square, two-rut tracks from the side gates, a sandstone bluff
  south of the wadi (the owner's supply cache is dug into it). Cliff faces show banded rock.
- **Houses**: doorways only where the data lists them (two or three per house, not four),
  windows one per three blocks with sills and shutters, never next to a door. Two-storey houses
  have a ladder between floors and an outside stair that really reaches the roof (it used to stop
  short), with the vigas left off the stair side. The ruined house keeps part of its roof and
  parapet and has rubble at the collapsed corner. No annexes, no street shades on posts.
- **Middle**: a market square around a well hall on the centre line: an arcade of piers, a flat
  roof and a waxed oxidized copper dome as the landmark. Stalls, a broken garden wall, troughs and
  crates give cover across the square. The lookout tower no longer has holes punched into its
  solid shaft (blind niches instead).
- **Base**: even Hesco caps, lanterns on the gate beams instead of hanging in the air, walkway on
  log supports, HQ windows one per three blocks, water tank on log legs. Palms got a knee log where
  the trunk shifts (they joined only at an edge).
- Checks: cover 81 % (was 87 %), far sightlines 6 %, no spawn-to-spawn sight, 0 asymmetric blocks.
- The TDM goal now scales with team size (`tdm.win-eliminations-per-player`, 10 per player on the
  bigger team up to 30), so a 1v1 is first to 10.

**Moerasdorp** (marsh, 2026-11-23, 150 × 100 at x 300..449, z 400..499, water surface at y -55,
low land at y -54). Asked for as a third paintball arena next to Duinbasis, with "mooie palen".
A fishing village on stilts: each team's raised deck stands on a grid of piles over its island
(longhouse, watchtower, flag podium, a mud-brick breastwork with team banners along the front,
stairs down on three sides, a boat shed under the deck); boardwalks on piles run through the
marsh past two stilt houses (timber frame, mud daub, shutters, porch with railings) to a covered
fish hall that stands over the channel in the middle, with half walls, counters, jetties with
boats and a lantern turret on its ridge as the landmark. North lane: open reed marsh with a
fishing hut on tall stilts, peat stacks, upturned boats and a half-sunk wreck (long range).
South lane: mangrove forest with prop roots and a collapsed stilt house (close range). The
channel is crossed by the hall and by a footbridge in each outer lane; elsewhere players wade
(1 deep) or swim. Willows with hanging (pale) moss, sugar cane, lily pads and firefly bushes.

The piles follow how real stilt houses are built (diagonal and knee bracing, a girder on top of
each pile row, piles protected where they meet the water): every pile is a log running from below
the mud through the deck, dark oak where it is wet and spruce above, on a mossy stone pad on land
and with mangrove roots at its foot in the water; a girder ring under each deck with knee braces
(upside-down stairs leaning on the pile); on tall houses a wale halfway down the long sides and
two-stair diagonal braces in a chevron on the short sides. Where a pile reaches the deck edge it
comes through as a railing post; fences only run between posts, and a railing that stops at a
stair opening ends in a log post with a lantern, never in a bare fence (owner: a fence used as
a pole gets a full block on top). Report: walkable floor 10 970, no spawn sees an enemy spawn,
cover 73 %, far sightlines 6 %. Deployed to server 5 on 2026-11-23 (80 random blocks checked in
the world, all present); backup of the region before: node1 `/root/server5-moerasdorp-backup-20261123/`.

All three: 6 spawns per team behind cover, flag on a podium inside the base, TDM and CTF.

**Zaagtoren** (Valvloer, 2026-11-23, 72 × 72 at x 500..571, z -50..21, ground at y -55). An
old sawmill's drying tower in a forest clearing: four round plank floors (radius 15.5) stacked
seven blocks apart at world y -49, -42, -35 and -28, inside a ring of eight 2 × 2 dark oak columns
on stone footings, with a spruce rim beam at every floor, knee braces with hanging lanterns, a
narrow eave on top and a hoist beam across it with a chained bundle of logs as the landmark. A
mill pond lies under the tower; log piles, a saw bench and lamp posts in the yard; forest all
round. The floors are the only blocks in mangrove (bottom), jungle, oak and birch (top) planks
and stripped wood, the woods the Valvloer plugin drops and restores (`floor.blocks`); each floor
has its own pattern (rings, diagonal boards, checker, a sixteen-spoke compass) and the lower
three have five 2 × 2 holes that never line up. An invisible barrier ring above each rim keeps
players on the floors. The map's own `report()` checks that the floor woods appear nowhere else,
that the spawns (6 per team on the top floor, west and east) stand on floor, and, by flooding the
space with every floor block removed, that nobody can get past the barrier ring before dropping
below the lowest floor (which is out).

**Houtkamp** (Verstoppertje, 2026-11-23, 84 × 84 at x 500..583, z 40..123, ground at y -55). A
lumber camp full of the blocks hiders turn into: an open sawmill hall (workbenches, stonecutters
on a saw line, log racks, barrels, composters), a log yard of stacks, stumps and a timber cart,
a creek between two ponds with a footbridge and a dock, a fenced pumpkin garden, a stable corner
with a hay lean-to and paddock, two cabins and the forester's hut (where the seekers wait), a
camp fire square in the middle (where the hiders start), and forest with moss mounds and stumps,
barriers at the edge. Not rotated: hide and seek is not two equal sides. Its `report()` checks
that the seekers can walk to the hiders, that no floor reaches the edge, and that each disguise
block (barrel, hay, spruce and oak log, crafting table, composter, moss, pumpkin) stands next to
walkable floor at least 10 times.

**Bomb maps** (`paintball:bomb` only, 2026-11-25). Built like a Counter-Strike map: not rotated,
attackers' spawn at one end, defenders' spawn at the other, both bomb sites on the defenders' side.
Sites are arena flags `2` (A) and `3` (B); each site has a big yellow letter on a dark board (the
`letter()` helper in `molenwaard.py`) so players know which one they are on. Both modules' `report()`
adds the walking distance from each spawn to each site; aim for the attackers at roughly twice the
defenders' distance (about 100 against 40 to 60 blocks), so the defenders get there first.

- **Molenwaard** (124 × 92 at x 300..423, z 600..691, ground at y -55). A wooded river valley:
  attackers in a woodcutters' camp in the west, defenders at a forester's lodge in the east. A
  creek runs north to south through the middle with only three crossings: a stony ford (north,
  then the open meadow to A), a covered timber bridge (middle, to the farmhouse and paths to both
  sites) and a narrow footbridge into a long drying barn with slatted walls that comes out on B.
  Site A is the cobbled yard of a watermill (wheel in a mill race, hay wagon, leaning millstone,
  sacks); site B is a timber yard of log stacks under a log gantry crane with a hanging load, with
  a saw shed and the yard office carrying the B. Distances: attackers 102 / 109, defenders 44 / 53.
- **Kapelbos** (110 × 124 at x 300..409, z 750..873, ground at y -55). A hilly wood round a
  village: attackers in an old quarry in the south (derrick, cut blocks, tool hut), defenders in
  the parsonage yard in the north. West: a sheep pasture with dry-stone walls and a field barn,
  then up through the graveyard and its lychgate to site A, a ruined chapel on a two-block hill
  (apse, buttresses, tall open windows, a bell turret, the south-east corner fallen in on a
  diagonal with rubble). Middle: a sunken lane between hedges up to the village square (well,
  market stalls under striped awnings, two cottages) and the inn, with church path and cart
  track on to the sites. East: a dry ravine four blocks deep through dense wood, crossed by a log
  bridge, that climbs out next to site B, the charcoal burners' yard with smoking earth kilns, a
  charcoal cart and a lean-to shed with the B on its back wall. Distances: attackers 103 / 116,
  defenders 37 / 60.

`build.py` takes a map's own `MODES` and `report()` when it has them (otherwise paintball and the
paintball checks), and writes `flags: {}` for maps without flags.

## The lobby

**Basiskamp** (2026-11-22, 112 × 112, x -56..55, z -56..55, ground at y -59, spawn 0.5 -58 0.5
facing north). A woodland army camp in Woudfront's style: a parade ground with a ring emblem
around the spawn; to the north two leaderboard plinths and behind them the stormbaan (the practice
range stood there until 2026-11-29, see Oefenbaan below); leaderboards at
(-10.5, -56, -8.5) and (11.5, -56, -8.5); the paintball HQ to the west (palisade compound,
command hall, watchtower, flag podium) with the Paintball NPC at (-17.5, -58, 0.5) facing east;
the friends' camp (private rooms) to the east with a campfire circle, tents and a cabin; to the
south the games square under a timber arch ("SPELLEN"), one stand per game with its NPC on the
north side facing the plaza (Valvloer's in the lane between its floor and the chess board,
facing north-east, because north of its floor it looked straight at the HQ palisade): Valvloer
(-23.5, -58, 19.5), a patchwork floor of the game's own
plank and stripped-wood blocks with holes over a hay pit, under a timber gantry; Schaken
(-13.5, -58, 11.5), a 16 × 16 board of 2 × 2 squares with calcite and blackstone pieces mid-game
(no two on touching squares, so each reads on its own); Verstoppertje (16.5, -58, 13.5), a timber
yard with log piles, hay, crates, a shed and a few lone blocks that are "hiders". Way markers at
the curb gaps of the parade ground name Paintball (west), Vrienden (east) and Spellen (south).
Then a creek with a bridge and the closed camp gate between two watchtowers; barracks (NW), a supply depot with a water tower
(NE), a motor pool (SE) and forest on rising hills all round, with barriers at the edge.

Moving the ground from -63 to -59 moved the lobby spawn, the leaderboards and the practice
zone and dummies up by 4; the values are in `out/basiskamp/lobby.txt` and in the repo's Paintball
`config.yml`. Backup of the old lobby on node1: `/root/server5-lobby-backup-20261122/`.

2026-11-23: the sand tables (arena maquettes) made way for the games square, so the lobby no
longer reads as paintball only. The NPCs are summoned by the `entities` function (`npc_cmd`, one
gear string per game in `GEAR`); no plugin config moved. The only in-game edit found in a world
diff before deploying (walkway planks over the HQ gate taken out) is now in the code. Backup on
node1: `/root/server5-lobby-backup-20261123/` (region, entities, poi).

2026-11-29: the practice range left the lobby (the owner wanted it out, and something else in its
place). In its spot, `STORM` (x -8..8, z -42..-12): the stormbaan, an assault course to walk for fun
(start arch with a "STORMBAAN" display, two rows of log hurdles, a camo net, three log beams over
a mud pit, a three-high climbing wall with ladders on both faces, a watchtower at the end,
sandbags along the sides, benches at the start). The "OEFENBAAN · Typ /range om te oefenen"
display stands next to the Paintball NPC. A world diff before deploying showed no owner edits
(only drift from later `parts.py` changes: camo-net posts, spruce canopies). Deployed with the
Oefenbaan on server 5 the same day; backup on node1: `/root/server5-lobby-range-backup-20261129/`
(region, entities, poi, Paintball config).

## The practice range

**Oefenbaan** (2026-11-29, `oefenbaan.py`, 41 × 55 at x -532..-492, z -532..-478, ground at
y -59). The old lobby range on its own, far from the lobby and the arenas: a closed log palisade
(the lobby version was open to the parade ground; now a wall runs behind the firing shed),
lanes with five dummy posts, an earth berm and a high log wall at the far end, crates in the
shed, and forest all round so the view over the walls is trees. Barriers stand on every wall up
to the top of the build, so nobody climbs out from the berm. `/range` (Paintball) teleports to
the spawn in the shed (-511.5, -58, -491.5, facing north) and back to the lobby (`LobbyService.send`,
which also gives the lobby items back). Zone x -520..-504, y -59..-51, z -520..-490; the values
are in `out/oefenbaan/lobby.txt` and the repo's Paintball `config.yml` (`practice.spawn`,
`corner-1/2`, `targets`). The text display is tagged `dbsdw_oefenbaan`, not `dbsdw_lobby`, because
the lobby's `entities` function kills every `dbsdw_lobby` display in the world. `build.py` treats
it as a lobby (`LOBBY = True`): the report checks the lanes and berm are reachable and no floor
reaches the edge.

## Sources

- [WesterosCraft: gradients](https://westeroscraft.com/docs/building/fundamentals/gradients)
- [Minecraft.net: make your houses better](https://www.minecraft.net/en-us/article/make-your-houses-better)
- [Sportskeeda: 4 ways to add depth](https://sportskeeda.com/minecraft/4-best-ways-add-depth-minecraft-build),
  [tips to become a better builder](https://sportskeeda.com/minecraft/tips-to-help-become-better-builder-minecraft)
- [Improve your builds (teletype)](https://teletype.in/@minecraftarticles/improve-your-builds)
- [PvP arena design for small servers](https://minecraft.how/blog/post/pvp-arena-design-small-servers)
- [The Mind Studios: multiplayer level design techniques](https://themindstudios.com/blog/multiplayer-level-design-techniques)
- [Game Developer: deathmatch map design, the architecture of flow](https://www.gamedeveloper.com/design/deathmatch-map-design-the-architecture-of-flow)
- [BuiltByBit: Desert Town minigame map (reference layout)](https://builtbybit.com/resources/desert-town-minigame-map-100-x-200.88129/)
- [Wikipedia: Woodsball](https://en.wikipedia.org/wiki/Woodsball)

**Maanwoud** (Moon Forest, 2026-12-02, 240 x 180 at x 4000..4239, z 0..179, ground at y -54). The opening event's
first map, mode `paintball:event`, 18 spawn points per team spread over the whole side (no base). A moon temple on
terraces with a gallery, a moon gate in a well and a crypt tunnel under it; four hollow giant trees per half (doorways,
a ladder, a platform 12 blocks up) joined to each other, the temple gallery and the witch's tower by sky bridges; north
lane a meadow with a druid circle, south lane a hollow with giant glowing mushrooms and a hollow log; a brook with three
stone bridges. Checks: cover 70 %, 13.6 % of the pairs 30 to 70 blocks apart see each other (the standard check says
4 % because on a map this size random pairs are mostly much further apart), no spawn-to-spawn sight, fully symmetric,
every landmark reachable on foot (`CHECKS` in the module). On server 5 since 2026-12-02.

*Maanwoud rework (2026-12-06, branch `maanwoud-asym`):* the owner wanted two different halves and a unique building per
side. The layout stays shared and turned 180° (paths, brook, giant trees, spawns, temple), but nothing is copied with
`rotate_west_half()` any more: each half is built by the same code with its own `Theme` (`WEST` timber woodland,
`EAST` moonlit stone forest: blocks, tree species, scatter seed, lights) and its own buildings. The east half is drawn
through `Turned(c)`, a canvas view that maps west coordinates onto the turned east half (block states turned, `team_`
blue), so east buildings land exactly on the rotated spots. Bases: timber fort / moon observatory against the edge,
three gates with baffles, a wall walk; witch's tower / bell tower; druid circle / standing stones; mushroom hollow /
crystal glade. 8 base spawns + 10 edge spawns per team, `base-spawns` in the arena file (smart respawn, see
`SpawnPicker.pick`). `report()` in the module adds a fairness check per half (cover and far sightlines within 5
points, walk from base to temple within 5 %, no gate sees a base spawn); first result 70.5 / 68.9 % cover, 6.0 / 6.9 %
sightlines, 115 / 115 steps. `VIEWS` holds the same first-person spots on both sides for `eye.py`.

*Base towers (2026-12-14, branch `maanwoud-obs-tower`):* the owner found the observatory's dome (a small deepslate
lump with a one-block copper beam) weak and asked for a real tower. Both halls now carry a tower with its top floor
at `PERCH` (G+18), reached by an 18-rung ladder from the hall floor, so neither team gets a better lookout. East
(`observatory_tower`): a round pale-stone shaft out of the hall roof with dark deepslate pilasters, two bands and blue
lancet windows; a corbelled gallery with a 1.5-high parapet and copper lanterns; a drum with doors, a window course
and a copper rail; a ribbed, oxidised copper dome (radius 5.5) with the observing slit towards the yard and its
north-east panels fallen in (ribs left standing, panels on the hall roof); inside, a white refractor with brass rings
on a blackstone pier pointing out of the slit at 45 degrees, a copper golem statue and a lectern. Reference: 19th-century
Dutch observatories (Leiden Sterrewacht, Sonnenborgh), copper domes on stone towers. West (`lookout_tower`): a square
timber lookout through the longhouse ridge, X-braced and shuttered, a platform with a plank-and-slab breastwork, a
pyramid roof with the alarm bell, eave lanterns and the team banner. Fairness after the change: cover 70.0 / 69.0 %,
far sightlines 6.1 / 6.8 %, base to temple 115 / 115 steps.

*Getting out of the water (2026-12-14, all maps):* the owner fell into the Maanwoud brook and could not get out:
its banks stand two blocks above the water and a swimmer can only climb onto a floor at most one block up. The
brook (both halves) and the moon well were traps, as were Moerasdorp's four pools and a Duinbasis pool. Every map's
build now runs `c.water_exits()` after `drop_floating()`: for all water a player can get into (open to the sky, or a
floor next to it) it puts a step block in the water against the bank, in the bank's own block, or a ladder up a wall
that is too high, until no water cell is more than 8 swims from a way out; on rotated maps the turned partner gets
the same exit. The lint has a new error, `water`, for water nobody can climb out of. `check_walk.py` now counts a
ladder that starts in the water, models closed trapdoors as thin plates (a duckboard is not a full block), and also
runs on single-spawn maps (lobby, Oefenbaan). Result: 0 water traps on every map (36 exits in Maanwoud, 52 in
Moerasdorp, 2 in Duinbasis, 2 in Kristaldiep).

**Kristaldiep** (Crystal Deep, 2026-12-02, 240 x 180 at x 4000..4239, z 400..579). The opening event's second map, mode
`paintball:event`, 18 spawn points per team spread over one wide cavern. Carved instead of built: features (caves,
tunnels) add open cells, and only a two-block rock shell around them is placed. A central cavern (92 x 76, about 33 high)
with a river, a crystal spire, a gallery along the wall, a high bridge and two low bridges; the lush cave, the old mine
and the amethyst cave; two outer lanes; two highways at the bottom (under the mine and the river, and from flank to
flank) behind hanging roots. Invisible `light` blocks on a grid keep it lit. Checks: cover 80 %, 5.2 % of the pairs 30 to
70 blocks apart see each other, no spawn-to-spawn sight, symmetric, every area reachable on foot
(`tools/maps/check_big.py`), and sealed (`tools/maps/cutaway.py`, which also renders the cutaway previews).
On server 5 since 2026-12-02.

*Side caves redone (2026-12-02, branch `kristaldiep-caves`, on server 5 since that day, every block verified).* The owner found them very boring: flat
bowls, bare tunnels, one hard line between moss and amethyst. Same footprint and routes, but each side cave now has a
landmark and a second level: the lush cave a root tree with a platform, pond, waterfall and ledge; the mine a headframe, a
timber deck, ore in lumps and a closed drift; the amethyst cave a broken geode to walk through and a ledge. Walls have veins
or bands instead of block noise, tunnels have niches and ribs, and the outer lanes meet in a chamber where the two themes
blend. Checks: cover 83 %, 4.2 % of the pairs 30 to 70 blocks apart see each other, symmetric, sealed, every level reachable
on foot. Design: `docs/superpowers/specs/2026-12-02-kristaldiep-side-caves-design.md`.

*Second pass (2026-12-02, after the owner's walk).* Too many paths ended in something odd, and it was too dark. The three
hidden highways and the mine's closed drift are gone, niches are shallow alcoves, the river is level with its banks (it was
one block lower, so players could climb out at a few places only), every walking place has block light 10 or more (17 % was below 8),
and glow blocks at both ends of each tunnel show where it leads: green lush, pink-white amethyst, orange mine, yellow spawn,
sea lantern centre.

*Roof and spawn cavern (2026-12-02, owner's wishes).* The roof of the central cavern is a night sky: deepslate tiles, veins of
crying obsidian and amethyst, end rods as small stars and a dim glow (light level 7) so the tiles show. A fully dark roof was
tried first and rejected ("not fully dark, magical"). The spawn caverns were one flat grey floor; now floor, walls and rocks follow the
cave next door (moss, mine, amethyst), with worn trails to the three tunnels, a stream level with its banks along the outer wall
and low rises. Spawn points did not move.

**Walk the whole map in code.** `tools/maps/check_walk.py <map>` uses collision heights, jumps, falls and swimming, and lists
traps (in but not out), stuck spots, dead ends, blocked or one-way tunnels and dark places. `build.py`'s walkable floor only
tells that players can get somewhere, not that they can get back. Run it before every deploy of a closed map.

**Look from inside.** A cutaway hides what a player sees. `tools/maps/eye.py` renders first-person views with the game's
textures and block light (`VIEWS` in the module). Its first run showed the dark walls, the geode that looked like a black
lump and the bare lane middle that the cutaways did not.

## Polish pass and build lint (2026-12-06)

The owner found many small faults on every map: trees standing on other trees' crowns, trunks through crowns,
branch pieces floating, flat crowns, a straight cliff along the centre line of the rotated arenas, logs lying in
walkways, plants on stone, and lanterns, ladders or a hoist beam with nothing holding them. Renders had not shown
these, so they are now caught in code:

- `tools/maps/lint.py`, run by build.py: errors (`floating`, `support`, `seam`) stop the build, and
  warnings get magenta close-ups. Faults that are meant go in `c.allow(...)` boxes. A floating block is one that does
  not reach the lowest layer through solid blocks. Leaves and decorations hold nothing up.
- `tools/maps/trees.py`: every tree is drawn as a shape, checked (soil under it, 2 blocks from other trunks,
  no crown in a building, inside the canvas and the west half of a rotated arena), then painted. Crowns are domes.
  `trees.guard` does the same for a map's own tree functions. See the build-trees skill.
- Seams: `centre_blend` makes the terrain equal on both sides of the centre line, and `rotate_west_half` heals
  lone steps that are left. `edge_dist` and wobbled flattening distances stop terraces from running in dead-straight lines.
- `drop_floating` also settles loose plants, removes sugar cane that has no water beside its foot, crystals that touch
  nothing, and hanging moss with nothing above it.
- `tools/maps/shot.py` renders a world position from an owner's screenshot. `tools/maps/verify.py`
  checks 60 random blocks on the server after a deploy.

All 12 maps were deployed to server 5 on 2026-12-06 with lint OK, the arena checks passing and 0 missing blocks.
Backup: node1 `/root/server5-mappolish-backup-2026-12-06/`.
