---
name: build-trees
description: Use when placing trees, bushes, roots, branches or any natural wood in a DBSDW map module (tools/maps), when a map has floating trees, trunks in other trees' crowns, trees on top of trees, flat or cube-shaped crowns, branches that hang by a corner, or tree crowns pushed into buildings.
---

# Building trees for DBSDW maps

## Core rule

Never paint a tree straight onto the canvas. Draw it into a shape first, check the shape against
the canvas, and only then paint it. `tools/maps/trees.py` does this for you. Use it for every tree,
and wrap a map's own tree function in `trees.guard`.

## Quick reference

| Need | Use |
|---|---|
| One tree | `trees.plant(c, "oak", x, z)` (y found: skips leaves and plants). Returns False when refused |
| A wood | `trees.scatter(c, [("spruce", 3), ("birch", 1)], area=lambda x, z: ..., spacing=6)` |
| A map's own tree (willow, giant tree) | `trees.guard(c, willow, x, z, height=5, r=3, seed=s)` |
| Old calls | `parts.oak/spruce/birch/bush` go through trees.py already |
| A branch, brace or root line | `c.beam(...)` (face-connected), never `c.line` |
| A prop on the ground | `c.top_solid(x, z) + 1` (skips leaves), never `c.top()` |
| Look at all kinds | `python3 tools/maps/build.py treegallery --no-report`, eye renders: `eye.py treegallery <dir>` |

Kinds: oak, birch, spruce, pine, dark_oak (2x2), pale_oak (hanging moss), cherry (petals), mangrove
(prop roots), jungle, acacia, dead, bush.

## The faults these rules stop (all seen in the owner's screenshots)

| Fault | Cause | Rule |
|---|---|---|
| Tree standing on another tree's crown, 6–10 blocks up | y from `c.top(x, z)`, which finds leaves | Ground = highest block that is not leaves, a log or a plant (`trees.ground_y`) |
| Trunks through crowns, crowns merged | Painting with `c.set` over whatever is there | A tree's logs keep 2 blocks from any other tree's logs. Leaves never overwrite anything |
| Log pieces floating in a crown | Diagonal branch steps meet only at a corner. Leaves written over the tree's own branch | Every branch step is face-connected (`Shape.limb`, `c.beam`). Leaves skip the tree's own log cells |
| Flat, plate-like crown | Squashed ellipsoid | Dome: widest a third of the way up, rounded top, smaller layer under, ragged edge, a few clumps on top |
| Bare trunk end above the crown | Trunk taller than the crown at that spot | Every log end gets a leaf cap (`Shape.tidy`) |
| Floating leaf crumbs | Noisy crown edge | No leaf further than 4 (through leaves) from a log. No leaf with at most one neighbour |
| Crown inside a wall or roof | Trees placed before the buildings | Plant trees after every building, before `ground_cover`. A crown may touch a building with at most 6 trimmed leaves, otherwise it is refused |
| Half a tree on the centre line of an arena | `rotate_west_half` keeps only x < half | Set `c.will_rotate = True` at the start of `build()`. Trees then stay in the west half |
| Bush or fern floating on a slope | The neighbour's height was used | Each plant uses its own column's ground. `drop_floating` settles plants left over air |
| Fallen log lying through a trunk | No checks | `parts.fallen_log` refuses an uneven floor, a taken cell or a trunk nearby |

## Shape of a good tree

- The trunk goes up inside the crown. Never stop it under the crown, and never let it stick out of the top.
- Branches leave the trunk going up and out (1 up per 2 out), each with its own small dome at the tip.
- Broadleaf crowns are wider than tall. Conifers are cones of alternating wide and narrow rings, with a pointed tip.
- Use a few leaf kinds: about 15 % azalea in oak, and hanging moss under pale oak.
- In a wood: dense at the border, sparse inside, a mix of 2–3 kinds and sizes 0.8–1.25.

## Adding a new kind

Write `_kind(seed, size) -> Shape` in trees.py: `s.log(...)` for the trunk, `s.limb(a, b, wood)` for branches,
`s.dome(cx, base, cz, r, tall, leaf)` for crowns, then `s.tidy(4)`. Add it to `KINDS`, look at it in
treegallery with eye.py, and check that `lint._groups(set(shape.logs))` gives one group for many seeds.

## Verify

`python3 tools/maps/lint.py <map>` must show no `floating` errors. Its `trees` warnings list trees grown into each
other, or a crown against a building: look at each close-up in `out/<map>/lint/`.
