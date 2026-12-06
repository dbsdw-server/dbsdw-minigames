# Maanwoud: two different halves, a base per team (design)

Branch `maanwoud-asym` (worktree `../dbsdw-minigames-maanwoud`), on top of `map-polish` commit `f950677`.

## Why

Maanwoud is the opening event's forest map (2026-12-15). Today the east half is an exact 180° copy of the west half,
so every landmark appears twice (two witch's towers, two mushroom hollows, two druid circles) and players cannot tell
which side they are on. The owner wants each side to feel like its own place, with a unique building per side, while
the match stays fair.

## Goals

- Each half looks clearly different: own palette, own tree species and placement, own props and buildings.
- Fair play: the lanes, distances and amount of cover stay equal for both teams.
- Each team has a base at its edge (west: timber fort, east: moon observatory) and its own landmark inside its half
  (west: the existing witch's tower, east: a new ruined bell tower).
- Smart respawning: spawn in your own base, but not into an enemy who is inside it; then spawn at the nearest safe
  spot along your edge, not at the far end of the map.

## Non-goals

- No change to the map's size, position (x 4000 z 0), mode (`paintball:event`) or the centre temple.
- No event code (vote, queue screens, warm-up): that is the next agent's work.
- Kristaldiep is not touched.

## Anti-goals

- One side noticeably stronger (more cover, shorter route to the centre, safer spawn).
- Players spawned straight into an enemy, or so far away that they walk a minute back to the fight.
- Lint errors, floating blocks, dead-end paths (`lint.py`, `check_walk.py` must pass).

## Approaches

- **A. Keep the 180° turn, reskin the east half after it.** Least work and automatically fair, but the shapes stay
  identical, so it still reads as a copy.
- **B. Shared rotated layout data, two separately built halves (chosen).** Paths, brook, lanes, giant tree positions,
  spawns and the main cover anchors stay rotated data; each half is then painted by its own theme with its own
  scatter seed and buildings. Fairness is checked by metrics per half.
- **C. Two hand-drawn halves, no shared layout.** Most character, but hard to keep fair in the time left. Dropped.

The owner picked: fair layout with different looks; a base and a landmark per side; timber fort (west) and moon
observatory (east); ruined bell tower as the east landmark.

## Design

### Shared layout (rotated)

`PATHS`, `BROOK`, `TREES` (giant trees), crypt and temple stay as today; the east half uses their rotated positions.
`rotate_west_half()` is no longer used for the whole canvas. The centre temple and anything crossing the centre line
are still built symmetrically (built once, copied rotated) so the middle stays fair. Because the rotation goes away,
`c.will_rotate` and `centre_blend` are removed (polish session's note); the terrain is one `height()` over the whole
width with the same flattening rules on both sides.

### Two themes

| | West (team 0, red) | East (team 1, blue) |
|---|---|---|
| Feel | light timber woodland, Woudfront style | moonlit stone forest |
| Trees | oak, birch, spruce, some azalea | dark oak, cherry, pale oak, a few glowing (shroomlight / end rod accents) |
| Ground | grass, coarse dirt, podzol paths, ferns | moss, podzol, pale stone, blue/white flowers |
| Stone | mossy cobble, andesite | stone bricks, calcite, polished diorite, deepslate tiles |
| Base | timber palisade fort | half-ruined moon observatory with dome |
| Landmark | witch's tower (existing) | ruined bell tower (same height and cover as the witch's tower) |
| Lane features | druid circle (north), mushroom hollow (south) | standing-stone ring with moon dial (north), sunken glade with crystals (south) |

The giant hollow trees keep their positions and platforms; the east ones get a different bark and canopy palette.
The hollow log in the south lane gets an east counterpart: a fallen pale log with the same size.

### Bases

- Built against the edge, about 60 blocks wide (z), with three gates facing the north, middle and south lanes.
- Walls 1.5 high on the inside edge (shoot over standing, hide sneaking) plus full 2-high sections, a raised walkway
  on part of the wall, no roof over the spawn yard (paint arcs must not hit a ceiling at spawn).
- Base spawns inside the yard, behind cover from every gate (no sightline from a gate to a spawn point).
- Fort: log palisade, timber gatehouses, watchtower. Observatory: stone ring wall, broken dome, telescope.

### Spawns

Two groups per team:
- `base`: about 8 points inside the base yard.
- `edge`: about 10 points spread along the team's edge outside the base (like today's spawns).

The arena format (`ArenaDefinition`) has one spawn list per team and no groups. Instead of changing that list, the
arena yml gets an optional `bases` entry per team (an x/z box around the base); a spawn inside the box counts as a
base spawn. Arenas without `bases` behave exactly as today.

Respawn rule (change to `SpawnPicker`, unit-tested):
1. If no living enemy is inside or within 12 blocks of the base, pick a base spawn, using the current rule
   (furthest from enemies, small random slack).
2. Otherwise pick from the edge spawns that have no living enemy within 20 blocks, the one nearest to the base
   (so the player is close to the fight, not at the far end), random among near-equal ones.
3. If none qualify, fall back to today's rule over all spawns (furthest from the nearest enemy).
The match start puts each team in its base. The `edge` points also serve as free-for-all spawns for the warm-up.

### Fairness checks (build report, per half)

- Cover share and long sightline share of each half within 5 points of each other.
- Walking distance from base centre to the temple, and from each gate to its lane, within 5 % between halves.
- No spawn (base or edge) has a sightline to any enemy spawn.
- `lint.py maanwoud` ends with LINT OK; `check_walk.py` passes (no dead ends, lit paths).

## Rollout

Build, look at renders (iso, top and close-ups of both bases, the bell tower and both lane features), show the owner,
then (after telling the polish session) back up and deploy to server 5 with `deploy.sh maanwoud --arena`, verify the
world against the canvas, bot-check a match. The SpawnPicker change goes in the same branch with tests.

## Left to the builder

Exact building shapes, palettes and prop placement within the rules above; the exact spawn counts; the radii in the
respawn rule may be tuned after a bot match.
