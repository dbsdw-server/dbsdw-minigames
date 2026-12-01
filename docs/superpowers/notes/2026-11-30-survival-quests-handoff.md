# Survival quests — handoff (updated 2026-12-01)

Branch `quests` (from `language`, so it has DbsdwLang), worktree `../dbsdw-minigames-quests`, pushed, CI green.
Design: `docs/superpowers/specs/2026-11-30-survival-quests-design.md` (the "Update" section replaces earlier calls).

## Built and running on server 4 (Folia, 9c30a937), checked with the test bot on 2026-12-01

- **DbsdwSurvival** (`survivalcore/`): optional pack (HTTP host + offer on join + status), `SurvivalUi`, `Menu`,
  `Items` (menu items carry `bazaar:act` so BoscoWorth adds no worth line), `Decor`, `Bars`, `UiSound`.
- **DbsdwProgress** (`progress/`): ranks from hours + advancements, live checks (debounced on every statistic
  increment, on join, every 2 min), own counters in the player's PDC (`Counters`: brewed, smelted/*, enchanted/*,
  enchant_levels, harvested/*, villagers_cured, raids_won, tamed/*, trees_planted, loot_chests, xp_collected,
  days_played, items_repaired), live readers (XP level, worn armour, enchantments), rank-up title, `/profile`.
- **DbsdwQuests** (`quests/`): 563 quests from `tools/quests/generate_quests.py` (399 story in 16 families, 117 daily,
  47 weekly). Goal kinds: stat, counter, advancement, deliver, level, wear, enchant. Daily/weekly: 3 each, picked
  for the rank, counted from when handed out, 7-day streak bonus. Menus: book, tiers (pages, theme filter, ready
  first), daily/weekly with countdown, detail (hand in, track, claim). Tracker: celebration + [Claim], join summary,
  tier unlock, tracked quest boss bar + action bar, Expert/Master broadcast.
- Bot test passed: book, tier, detail, track, hand in (20 → 12 coal), advancement → celebration → claim → $300 paid,
  restart keeps progress, profile.

Deploy (server 4): CI artifact `plugin-jars` → `/root/quests-deploy/` on node1 → stop (0 players) → install jars
→ start. **quests.yml is only copied when missing**: after regenerating, back it up and replace
`plugins/DbsdwQuests/quests.yml` too (done on 2026-12-01, backup in `/root/quests-deploy/backup/`).

## Open

1. **Survival pack hosting**: `survivalpack/` is drawn (`tools/survivalpack/draw.py`, Pillow in docker image
   `dbsdw-pillow`) and CI builds `dbsdw-survival-pack.zip` (artifact `survival-pack`). DbsdwSurvival serves it on
   `pack.port` (default 25601) at `pack.public-url`: that needs a **port allocation for server 4 on the panel**
   (owner). Then copy the zip to `plugins/DbsdwSurvival/survival-pack.zip` and set the URL. Not yet checked in a
   real client: background alignment (ascent 13, -8/-169 like the minigames menu) and bar glyph height.
2. Perk permissions in quests (`essentials.workbench`, `.hat`, `.enderchest`, `.anvil`) and `eco give` printing
   "An admin gave you $X": check with the owner which perms EssentialsC uses and whether the money line is OK.
3. Collections plugin (next).
4. Merge `quests` into main after `language` is merged (it is based on it).
