# Kristaldiep: new side caves (design)

**Why.** The owner walked the opening event's cave map and found the side caves very boring (2026-12-02, screenshot at
4116, -51, 422, the north outer lane). Each side cave was a flat bowl with round rock lumps; the tunnels were bare tubes;
moss met amethyst on one straight line at the middle of the outer lanes.

**Approaches.** A: dress only (quick, the caves stay flat bowls). B: same footprint and entrances, with a landmark and a
second level per cave. C: carve everything again (most variety, most risk before 15 December, and it makes a map that is
already large for 6v6 larger). The owner picked **B**.

**Goals**
- Lush cave: a root tree through the ceiling with a platform, a pond with a waterfall, glow berries, a ledge along the wall.
- Old mine: a headframe with a platform, timber decks, ore wagons on a track, ore veins, a collapsed drift.
- Amethyst cave: a cracked geode to walk through, veined walls, large slanted crystals, a ledge with a bridge to the geode.
- Tunnels: niches, rock ribs, visible lights; moss and amethyst blend over about 15 blocks in the outer lanes.

**Stays the same.** Central cavern, spawn caverns, spawn points, entrances, routes, the hidden highways, the arena corners,
the mode, and the 180 degree rotation symmetry.

**Checks.** The `build.py` report, `check_big.py` (reachable, symmetric), `cutaway.py` (sealed), and first-person renders
(`eye.py`). The owner approves the look before it goes to server 5.

**Builder's calls.** Exact positions and materials, higher ceilings in the side caves, the first-person renderer.

**Change after the owner's first walk (2026-12-02).** "Too many of these paths exist, people will get lost", and too dark.
So the hidden highways and the collapsed drift are removed (they were in "stays the same" and in the goals above), the river
is level with the banks, light is 10 or more everywhere, and tunnel ends are marked by colour.
