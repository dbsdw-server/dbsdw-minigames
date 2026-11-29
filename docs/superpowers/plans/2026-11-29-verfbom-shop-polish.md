# Verfbom and Shop Polish Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make the bomb mode and the shop feel finished: team-coloured texts, a painted site decal, a fair economy, a custom shop menu with prices and bought state, a working paint grenade, and redone icons and models.

**Architecture:** Rules stay in pure classes under `paintball/.../rules` (unit-tested); world and menu code in `match/` and `ShopMenu`. All art comes from the Python generators in `tools/pack_src/` and lands in `resourcepack/`; ids live in `PackAssets`.

**Tech Stack:** Java 25 / Paper (Folia-compatible API), Adventure MiniMessage, JUnit 5; Python 3 + Pillow in the `dbsdw-pack-tools` image; three.js renderer in `tools/render`.

**Spec:** `docs/superpowers/specs/2026-11-29-verfbom-shop-polish-design.md`

## Global Constraints

- Cyan only in the spawn-protection icon (``) and its "Beschermd" text; nowhere else.
- Bomb cash: start 800, round win 1500, round loss 900 + 300 per loss in a row (max 1500), elimination 200, plant/defuse 300, cap 5000.
- Prices: vest 650, boots 400, rapid 900, triple 1100, paint grenade 400, smoke grenade 300, defuse kit 400, repair 250.
- Repair is not sold in the bomb mode.
- Raise `version:` in `paintball/src/main/resources/messages.yml` above 10 (check what server 5 has first) whenever a text changes.
- Compile and test with `~/.cache/chessdeps/jc.sh /home/debian/projects/dbsdw-minigames test` (local Gradle is OOM-killed); the real build runs in CI.
- Regenerate art with `tools/pack_src/generate.sh`; check with `python3 tools/test_pack_keys.py`, `python3 tools/test_models.py`, `python3 tools/test_messages.py`.
- Before any push or deploy: ListAgents, ask any busy dbsdw-minigames session first.

## Review Focus

- A team that loses round 4 then the sides swap: the loss streak restarts at 0 for both teams, not carried over (test in Task 1).
- The menu with cash 0, with 4-digit prices (1100) and with an item bought: labels stay centred under their slot and never shift the next one (test in Task 4).
- The shop in team deathmatch (no bomb): repair shown, defuse kit hidden, the layout still has no gaps (test in Task 4).
- A grenade thrown into a wall at point-blank range or straight down: it still bursts (manual check in Task 5).
- A site on sloped ground or a slab: the decal is not hidden inside blocks (manual check in Task 3).

---

### Task 1: Economy and loss bonus

**Files:**
- Modify: `paintball/src/main/java/be/dbsdw/minigames/paintball/rules/ShopItem.java` (prices)
- Modify: `paintball/src/main/java/be/dbsdw/minigames/paintball/rules/ShopCash.java`
- Modify: `paintball/src/main/java/be/dbsdw/minigames/paintball/rules/BombRounds.java`
- Modify: `paintball/src/main/java/be/dbsdw/minigames/paintball/PaintballPlugin.java:~150` (read new keys)
- Modify: `paintball/src/main/java/be/dbsdw/minigames/paintball/match/PaintballMatch.java:1390` (`sells`), `:1812` (round pay)
- Modify: `paintball/src/main/resources/config.yml` (`shop.cash`)
- Test: `paintball/src/test/java/be/dbsdw/minigames/paintball/rules/ShopTest.java`, `BombRoundsTest.java`

**Interfaces:**
- Produces: `ShopCash(int start, int cap, int elimination, int capture, int flagReturn, int roundWin, int roundLoss, int lossStep, int lossMax, int objective)`; `int ShopCash.lossPay(int streak)`; `int BombRounds.lossStreak(int team)`.

- [ ] **Step 1: Write the failing tests**

```java
@Test void lossPayGrowsAndCaps() {
    ShopCash c = ShopCash.defaults();
    assertEquals(900, c.lossPay(1));
    assertEquals(1200, c.lossPay(2));
    assertEquals(1500, c.lossPay(3));
    assertEquals(1500, c.lossPay(6));
    assertEquals(800, c.start());
    assertEquals(1500, c.roundWin());
    assertEquals(200, c.elimination());
    assertEquals(5000, c.cap());
}
@Test void pricesForceAChoice() {
    assertEquals(650, ShopItem.VEST.price());
    assertEquals(1100, ShopItem.TRIPLE_CARTRIDGE.price());
    int all = 0;
    for (ShopItem i : ShopItem.values()) if (i != ShopItem.REPAIR) all += i.price() * i.max();
    assertTrue(all > ShopCash.defaults().roundWin() + ShopCash.defaults().start());
}
```
In `BombRoundsTest`: `lossStreakCountsAndResetsAtSwap` — team 1 loses rounds 1 and 2 → `lossStreak(1) == 2`, `lossStreak(0) == 0`; team 1 wins round 3 → `lossStreak(1) == 0`, `lossStreak(0) == 1`; after `Event.SIDES_SWAPPED` both are 0.

- [ ] **Step 2: Run, expect compile failure** — `~/.cache/chessdeps/jc.sh /home/debian/projects/dbsdw-minigames test`
- [ ] **Step 3: Implement.** Prices per Global Constraints; `PAINT_GRENADE` max becomes 1. `ShopCash.defaults()` = `(800, 5000, 200, 600, 200, 1500, 900, 300, 1500, 300)`; validate `lossMax >= roundLoss`. `lossPay(streak) = min(roundLoss + lossStep * (streak - 1), lossMax)` for `streak >= 1`. `BombRounds.end()` increments the loser's streak and zeroes the winner's; the POST→BUY transition that returns `SIDES_SWAPPED` zeroes both. Config keys `shop.cash.loss-step`, `shop.cash.loss-max`; config values updated to the new defaults. Round pay uses `cash.lossPay(rounds.lossStreak(team))`. `sells()` returns false for `REPAIR` when `mode == Mode.BOMB`.
- [ ] **Step 4: Run tests, expect PASS** (same command; fix `walletStartsSpendsAndCaps`/`loadoutLimitsAndRules` only where they pinned old prices or the paint grenade max of 2).
- [ ] **Step 5: Commit** `git commit -m "Paintball shop: dearer items, smaller round pay, loss bonus, no repair in Verfbom"`

### Task 2: Colours and the cyan

**Files:**
- Modify: `paintball/src/main/resources/messages.yml` (`bomb.*`, `hud.marker-shield`, `shop.item.boots.name`, `version`)
- Modify: `paintball/src/main/java/be/dbsdw/minigames/paintball/match/PaintballMatch.java` (calls at ~1750, ~1870, ~1968; defuse and round-won lines)
- Modify: `paintball/src/main/java/be/dbsdw/minigames/paintball/match/BombView.java:105` (timer)
- Test: `tools/test_messages.py`

**Interfaces:**
- Produces: every `bomb.*` message that names a side takes a styling placeholder `tc` (`Placeholder.styling("tc", PackAssets.teamColour(team))`); new keys `bomb.timer-low` (red, last 10 s) and `bomb.on-site` (used by Task 3).

- [ ] **Step 1:** Rewrite the `bomb:` texts with this palette: `<tc>` for team words (AANVALLEN/VERDEDIGEN, "legt de bom", "ontmantelt de bom", round winner), `<white>` for names, numbers and seconds, `#FFB52E` only for the words bom/BOMPLEK, `#FF3B30` for `bomb.planted`, `bomb.bossbar.planted` and `bomb.timer-low`; `<bold>` only on titles. No colour tag inside the same colour. `bomb.on-site: "<white>Op plek <#FFB52E><bold><site>"` and `bomb.on-site-single: "<white>Op de <#FFB52E><bold>bomplek"`.
- [ ] **Step 2:** `hud.marker-shield` → `<#D9C78F><bold>SCHILD KAPOT!`; `shop.item.boots.name` → `<#9CC05A><bold>Sprintschoenen`. `hud.protected` stays as it is.
- [ ] **Step 3:** Pass `tc` at every call site that shows these keys (attackers' or defenders' team, whichever the line is about). `BombView.tickPlanted` uses `bomb.timer-low` when `seconds <= 10`.
- [ ] **Step 4:** Raise `version`. Run `python3 tools/test_messages.py` (PASS) and `rg -n "aqua|2EE6E0" paintball/src/main/resources/messages.yml`; expected: only the `hud.protected` line.
- [ ] **Step 5:** Compile with `jc.sh`; commit `"Verfbom texts in team colours; boots and shield-break lines lose the cyan"`.

### Task 3: Site decal and "Op plek A"

**Files:**
- Modify: `tools/pack_src/props.py` (or `textures.py`): `site_decal(letter: str | None) -> Canvas` 64×64 and a flat plane model
- Modify: `paintball/src/main/java/be/dbsdw/minigames/paintball/PackAssets.java`: `BOMB_SITE = "dbsdw:bomb_site"`, `BOMB_SITE_A`, `BOMB_SITE_B`; `static String site(String label)`
- Modify: `paintball/src/main/java/be/dbsdw/minigames/paintball/match/BombView.java` (drop `ringSites` and `SITE`; decals in `showSites`)
- Modify: `paintball/src/main/java/be/dbsdw/minigames/paintball/match/PaintballMatch.java:~1698` (remove ring call; action bar)

**Interfaces:**
- Consumes: `bomb.on-site`, `bomb.on-site-single` (Task 2); `BombSites` for the "inside a site" check already used by planting.
- Produces: `BombView.showSites(List<Location> at, List<String> labels, double radius)`.

- [ ] **Step 1:** Draw the decal: a painted amber (`#FFB52E`) ring with rough paint edges and splatter, a darker inner dashed ring, and the letter (A or B) big in the middle; none for a single site. Transparent elsewhere. Model: one 16×0×16 element, `up` face only, `display.fixed` flat.
- [ ] **Step 2:** In `showSites`, spawn per site an `ItemDisplay` with the decal, pitch so it lies flat, at the site's floor y + 0.02, scale `radius * 2`, brightness 15, non-persistent. Remove it in `removeAll`.
- [ ] **Step 3:** Every 10 ticks in LIVE or PLANTED, players standing inside a site get `bomb.on-site` with `site` = its label (or `bomb.on-site-single`), unless another action bar is showing (planting/defusing bar wins).
- [ ] **Step 4:** Regenerate the pack, `python3 tools/test_pack_keys.py` PASS; render the decal with `tools/render` (`--views top`) and look at it.
- [ ] **Step 5:** Compile, commit `"Verfbom: painted site decal instead of the dust ring; action bar on the site"`.

### Task 4: Custom shop menu

**Files:**
- Modify: `tools/pack_src/glyphs.py`: `shop_background()` (176×? px, 3 chest rows), font `dbsdw:shop` with `` background, `` ✓, `` coin, and a space provider (advances −128…+128 in powers of two, ``…); font `dbsdw:shop_price` = bitmap provider on `minecraft:font/ascii.png` (vanilla char grid) with the ascent that puts text in the third row
- Create: `paintball/src/main/java/be/dbsdw/minigames/paintball/ShopLayout.java` (pure: slots and offsets)
- Modify: `paintball/src/main/java/be/dbsdw/minigames/paintball/ShopMenu.java`
- Modify: `paintball/src/main/resources/messages.yml` (`shop.title` and label keys)
- Test: `paintball/src/test/java/be/dbsdw/minigames/paintball/ShopLayoutTest.java`

**Interfaces:**
- Produces: `ShopLayout.slot(ShopItem item, boolean bombMode) -> int`, `ShopLayout.labelSlot(int slot) -> int` (slot + 9), `ShopLayout.textWidth(String s) -> int` (vanilla widths: digits 5 + 1 spacing), `ShopLayout.shift(int px) -> String` (space glyphs summing to px), `ShopLayout.shiftWidth(String s) -> int` (sum of the advances; used by tests).

Layout (27 slots, columns 0–8): row 0 drawn headers PANTSER (cols 0–2) · WAPENS (cols 4–5) · GRANATEN (cols 7–8); row 1 items: vest 9, boots 10, defuse kit (bomb) or repair (other modes) 11, rapid 13, triple 14, paint 16, smoke 17; row 2 empty slots with the price under each item: green `#9CC05A` if the player can pay, red `#FF3B30` if not, `` in grey when maxed, nothing for items not sold. Cash in the title line, top right, with the coin glyph.

- [ ] **Step 1: Failing tests**

```java
@Test void slotsHaveNoGapsInEitherMode() {
    assertEquals(11, ShopLayout.slot(ShopItem.DEFUSE_KIT, true));
    assertEquals(11, ShopLayout.slot(ShopItem.REPAIR, false));
    assertEquals(-1, ShopLayout.slot(ShopItem.REPAIR, true));
    assertEquals(-1, ShopLayout.slot(ShopItem.DEFUSE_KIT, false));
    assertEquals(16, ShopLayout.slot(ShopItem.PAINT_GRENADE, true));
}
@Test void widthsAndShifts() {
    assertEquals(23, ShopLayout.textWidth("1100"));   // 4 x 6 - 1
    assertEquals(17, ShopLayout.textWidth("650"));
    assertEquals(-37, ShopLayout.shiftWidth(ShopLayout.shift(-37)));
    assertEquals(100, ShopLayout.shiftWidth(ShopLayout.shift(100)));
}
```


- [ ] **Step 2:** Run, expect compile failure.
- [ ] **Step 3:** Implement `ShopLayout`; then `ShopMenu` builds its title as `background + for each sold item: shift to slot centre − width/2, price text in font dbsdw:shop_price, shift back` + cash at the right. After a purchase, reopen a fresh `ShopMenu` (the title cannot change on an open inventory). Buttons keep their glint when `Check.OK`; lore keeps the description and the reason when not OK. Filler panes go (the background shows through).
- [ ] **Step 4:** Tests PASS; regenerate the pack; `test_pack_keys.py` PASS.
- [ ] **Step 5:** Commit `"Paintball: custom shop menu with prices and bought state under each item"`.

### Task 5: Paint grenade

**Files:** found while debugging; likely `PaintballMatch.java:1497-1530`, `PaintballListener.java:38-95`, `Gun.java` (`isKept`, `isBall`).

- [ ] **Step 1:** Use superpowers:systematic-debugging. On server 5 (room with the shop, vs bots), buy a paint grenade, throw it outside the buy phase at a bot 3 blocks away, at a wall, and straight down. Note what happens and the log (`tools/console/mcc --log 200`).
- [ ] **Step 2:** Find the cause in the code path right-click → `useGear` → `throwGrenade` → `onHit` → `onBallHit` → `burst`, add a unit test for any pure logic involved, fix it.
- [ ] **Step 3:** Right-click with a grenade in the buy phase sends `shop.grenade-wait` ("<gray>Gooien kan pas na de koopfase") on the action bar instead of doing nothing.
- [ ] **Step 4:** Repeat Step 1: the burst paints and hits every enemy within 3.5 blocks in all three throws.
- [ ] **Step 5:** Commit `"Paintball: paint grenade bursts again; tell players they cannot throw in the buy phase"`.

### Task 6: Icons and models

**Files:**
- `tools/pack_src/glyphs.py` (`ICONS["shield"]`, HUD 9×9)
- `tools/pack_src/textures.py` (`icon_shield`, shield power-up)
- `tools/pack_src/props.py` (`defuse_kit_boxes`, `paint_grenade_boxes`, `bomb_boxes`, `vest`, `boots`)

- [ ] **Step 1: HUD shield** — a heater shield (flat top, pointed bottom), outline, silver rim, olive field with a lighter left half; symmetric; readable at 9×9.
- [ ] **Step 2: Shield power-up** — same heater shield shape filling the gold badge, not a round blob.
- [ ] **Step 3: Defuse kit** — an olive hard case with rounded corners, latches and a handle, lid open a little showing wire cutters and a screwdriver; about 10×4×7 px in model units, detailed faces.
- [ ] **Step 4: Paint grenade** — round body (stacked rods for a sphere-like shape) in olive with a paint-red band, a spoon lever and a pin ring on top.
- [ ] **Step 5: Bomb** — olive block of paint canisters strapped together, a small black timer with a red screen; no magenta pipe.
- [ ] **Step 6: Vest** without the yellow arrow (olive vest, pouches, straps); **boots** without the cyan band (brown leather, olive laces, speed lines kept).
- [ ] **Step 7:** Regenerate; render every changed model (`node tools/render/render.js --model dbsdw:item/<id> --views gui,fp`) and the icons scaled up into one sheet; look at it and fix what is off; `test_models.py`, `test_pack_keys.py` PASS.
- [ ] **Step 8:** Commit `"Pack: new shields, defuse kit, paint grenade, bomb, vest and boots"`.

### Task 7: Ship to server 5 and check in game

- [ ] **Step 1:** `jc.sh` full test run PASS; `git diff HEAD~7 -- '*/messages.yml'` shows the raised version.
- [ ] **Step 2:** ListAgents; ask busy dbsdw-minigames sessions; then push to main and watch CI (`gh run watch`).
- [ ] **Step 3:** Deploy core-unchanged: Paintball jar + `pack.zip` per the server 5 routine (backup, `mcc "list"` = 0 players, stop, install, start, read the log for "messages.yml v10 replaced by v11").
- [ ] **Step 4:** In game (screenshot client, `tools/screenshot`): shop menu in Verfbom and in a TDM room with shop, site decal on Molenwaard and on a CTF arena, the texts of a full round, the HUD shield, the grenade burst. Screenshots to `docs/superpowers/notes/verfbom-polish/`.
- [ ] **Step 5:** Commit the notes.
