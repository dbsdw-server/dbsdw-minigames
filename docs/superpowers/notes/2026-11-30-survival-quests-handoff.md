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

- **DbsdwCollections** (`collections/`): 350 entries from `tools/collections/generate_collections.py` (110 resources,
  142 decorative, 51 rare finds, 47 creatures); items count PICKUP + CRAFT_ITEM + smelted counter (back in time) or
  being carried, creatures count kills; levels I-V with money, category bonus (right-click when complete),
  `/collections`, `/profile` button, chat on finds and levels (one check per player per 10 s). Bot-checked on server 4.
- **Survival pack** live on server 4: allocation 25602 added through the panel (tinker, `UpdateServerBuild`),
  `plugins/DbsdwSurvival/survival-pack.zip`, URL `http://62.83.125.228:25602/<sha1>.zip` (200 from outside).
  To update: CI artifact `survival-pack` → replace the zip → restart.

## Open

1. **Survival pack in a real client**: not yet seen by a person (the bot declines packs): background alignment
   (ascent 13, -8/-169 like the minigames menu), bar glyph height, icons, sounds.
2. Perk permissions in quests (`essentials.workbench`, `.hat`, `.enderchest`, `.anvil`) and `eco give` printing
   "An admin gave you $X": check with the owner which perms EssentialsC uses and whether the money line is OK.
3. Collections: a real level-up and claim in game (unit tested; the bot cannot pick up or kill).
4. Merge `quests` into main after `language` is merged (it is based on it).
