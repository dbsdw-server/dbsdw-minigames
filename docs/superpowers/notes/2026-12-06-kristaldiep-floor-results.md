# Kristaldiep floor cleanup: results (2026-12-06)

Branch `event-flow`, fast-forwarded into `paintball-event` at f4319fe. Deployed to server 5 on 2026-12-06 13:42
(blocks only, `tools/maps/deploy.sh kristaldiep`; the arena file did not change, so no restart). Verify: 60 random
blocks, 0 missing. Backup of the map before this work: node1 `/root/server5-kristaldiep-floors-backup-2026-12-06/`
(region, entities, poi r.7.0, r.7.1, r.8.0, r.8.1 and the arena yml; this server keeps them under
`world/dimensions/minecraft/overworld/`).

Maanwoud was not touched: the owner said it is fine.

## What the owner said, in order

1. The deployed maps: "random blocks in random places, random boulders sticking out of paths".
2. After calm floors (one main block, rare big patches): "Nu ziet de vloer er super saai uit!"
3. Screenshot at 4138,-49,424: flat amethyst and calcite veins plus stray moss blocks in a basalt floor.
   "alle zo veel random blokken bij elkaar, in de vloer, hoort niet".
4. After clumped mixed floors (still level): "MEGA saai en vlak en kaal". Asked for a web search.

The web had no ready recipe. What it does say: generated cave floors are flat, and natural ones are broken up
by relief, dripstone, puddles and moss. Single-block flat surfaces look boring
([Caves](https://minecraft.wiki/w/Caves), [Dripstone feature](https://minecraft.wiki/w/Dripstone_(feature)),
[Sportskeeda, depth](https://www.sportskeeda.com/minecraft/4-best-ways-add-depth-minecraft-build)). So the
problem was the flatness more than the colours.

## What changed (tools/maps)

- `mcbuild.Mix`: many blocks listed by tone, each in clumps a few blocks across, with only the clump edges dithered.
  All Kristaldiep floors use it. `mcbuild.Patches` (one main block with soft patches, `solid=True` for 3D) is used for rock walls.
- `kristaldiep.relief()`: the floor rolls and rises into scree along the walls, up to 1.5 blocks, in half-block
  steps (the floor block below, a matching slab on top). Neighbours differ by at most half a block, so nobody
  jumps. There are no lone bumps and no 1-wide ridges. Walkways, tunnels, spawns, the flag, the stream, crates,
  landmarks and low places stay level.
- `kristaldiep.floor_detail()`: dripstone tips, amethyst buds and glow lichen against the foot of the rock, leaf
  litter and moss carpet in the lush parts.
- Earlier in the day: level walkways (the 1-block rises are gone), timber breastworks at the spawns, pit props
  against the rock, niche props at the back of their niche, no stalagmites on trails, geode crumbs removed,
  ledge rims thick enough to join side to side, ragged roofs.
- `lint.py` path check: skips props against a wall and built pieces of 4+ blocks. Natural lumps are still reported.

## Checks at f4319fe

LINT OK with 0 warnings. Spawns walkable, flags reachable, 0 spawn-to-spawn sightlines, cover 74 %, far sightlines
2 % (aim 5-25; it was 2 % before too, which is normal for a cave). check_walk: 0 traps, 0 stuck, 0 dark, 13
tunnels walked both ways.

## Open

- The owner has not yet said whether the rolling floor is right. Next tuning knobs: `RISE`, the noise in
  `relief()` (`(fbm - 0.47) * 7`), the wall bonus (`0.9` per block), and `level_spot()` radii (spawn 6.5,
  trail 3.2) if the spawn cavern still looks too flat.
- `lumps.py` (a scratch checker for small loose groups on the floor) was not added to the repo.
