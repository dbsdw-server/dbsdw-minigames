# Verfbom and shop polish — design

Date: 2026-11-29. Follows `2026-11-25-paintball-bomb-and-shop-design.md`.

## Why

The owner played the bomb mode (Verfbom) and the shop and found them not good enough to keep:
the texts are one flat orange, the bomb site is a flickering dust circle, the shop economy lets
everyone buy everything from round two, the shop menu is a plain grey chest, the paint grenade does
not work, and several icons and models look amateurish ("like a baby made it"). The goal is that the
mode and the shop feel finished and fair.

## Goals

1. **Colours.** Bomb texts use the team colours for team words (attackers in their team's colour,
   defenders in theirs), white for names and numbers, amber only for the bomb itself, red for a
   planted bomb and its last 10 seconds. Less bold. No orange nested in orange.
2. **No ugly cyan.** Remove the cyan from the boots icon (band) and the boots name (`#2EE6E0`), and
   the `<aqua>` in "SCHILD KAPOT!". The "protected" spawn-protection icon and its "Beschermd" text
   are the only cyan the owner accepts: they stay.
3. **Bomb site.** The dust ring goes. Each site gets a flat painted decal on the floor (a ring with
   the site letter, or no letter for a single site), plus the floating sign as today, and the action
   bar says "Op plek A" while a player stands on a site.
4. **Economy.** Choices matter every round:
   - bomb mode cash: start 800, round win 1500, round loss 900 plus 300 per loss in a row (at most
     1500), elimination 200, plant or defuse 300, cap 5000;
   - prices: vest 650, boots 400, rapid cartridge 900, triple cartridge 1100, paint grenade 400,
     smoke grenade 300, defuse kit 400, repair 250;
   - repair is not sold in the bomb mode (no respawns, everyone starts the round unhurt);
   - a full buy costs about 4150, so even a winning team picks.
   The shop room option for team deathmatch and capture the flag keeps its own cash values from
   config; only the prices change for it.
5. **Custom shop menu.** A resource pack background (like the existing mission menu, ``),
   with three labelled rows: armour (vest, boots, defuse kit), weapons (rapid, triple), grenades
   (paint, smoke; repair here outside the bomb mode). The player's cash big in the top-right. Under
   each item its price, or "✓" when bought and maxed, drawn in the title with pixel-font glyphs at the
   right height and offset. Items keep their glint when they can be bought; too-poor items show the
   price in red.
6. **Paint grenade works.** Reproduce on the test server first, find the real cause, fix it, add a
   test where the logic allows. Throwing in the buy phase gives a message instead of nothing.
7. **Icons and models redone:**
   - HUD shield glyph (``, action bar above the hotbar): a real shield shape, clean at 9×9;
   - shield power-up icon: a real shield (today a white blob in a gold ring);
   - defuse kit: a proper kit (case with tools / wire cutters), not a flat yellow box;
   - paint grenade: a round grenade with a paint band and lever, not a crate;
   - bomb: tidy, no magenta pipe;
   - vest icon: no odd yellow arrow;
   - boots icon: no cyan band.
   Smoke grenade, cartridges and repair icon stay unless they clash with the new set.
8. **Messages version** raised in paintball `messages.yml` (and core if touched) so servers pick up
   the new texts.

## Non-goals

- No new shop items or guns.
- No change to the bomb rules (round length, plant/defuse times, site radius).
- No map rebuilds; the site decal works on every arena.

## Anti-goals

- Cyan anywhere except the protection icon.
- A menu where the price or owned state is not readable at a glance.
- An economy where a winning team can buy everything every round.

## Approaches

**Site marker.** (a) Built floor pads in each bomb map; (b) a flat decal item display laid on the
floor at match start; (c) keep the particle ring but brighter. Chosen: **(b)**, my call. It looks like
a painted pad, works on capture-the-flag arenas whose flag spot is the site, and needs no map
edits. (a) only covers the two bomb maps; (c) is what the owner dislikes.

**Menu text.** (a) Prices only in lore; (b) prices drawn in the title with custom fonts placed under
each slot. Chosen: **(b)**, because the owner asked for prices and bought state "cleanly shown". It uses
bitmap providers that reuse the vanilla `minecraft:font/ascii.png` at row-specific ascents, plus space
glyphs for horizontal offsets, so no new digit art is needed except the ✓ and ⛁ glyphs.

**Loss bonus.** Tracked per team in `BombRounds` (losses in a row, reset on a win and at the swap).

## Constraints

- Assets come from the Python generators in `tools/pack_src/` (glyphs, textures, models), run in the
  `dbsdw-pack-tools` image; `tools/test_pack_keys.py` checks the ids against `PackAssets`.
- Local Gradle gets OOM-killed: compile and test with `~/.cache/chessdeps/jc.sh`, real build in CI.
- Deploy to server 5 via CI artifacts, only after checking that no other session is deploying.

## Left to the builder

Exact pixel art and model shapes, the menu background layout in pixels, the glyph offsets, the
decal size relative to `site-radius`, and the order of the work.
