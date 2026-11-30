# Survival quests — handoff (2026-11-30)

Branch `quests` (from `language`, so it has DbsdwLang), worktree `../dbsdw-minigames-quests`.
Design: `docs/superpowers/specs/2026-11-30-survival-quests-design.md`. Read the "Update" section at the end: it
replaces the earlier calls where they differ.

## Done (compiles, tests pass)

- `survivalcore/` DbsdwSurvival: optional pack host, join offer, pack status tracking, `SurvivalUi`, `Menu`
  (+ listener), `Items`, `Decor`, `Bars`, `UiSound`, en/nl messages. Test: `BarsTest`.
- `progress/` DbsdwProgress: `Rank`, `RankRules`, `StatSource`, `BukkitStats`, `ProgressService`,
  `ProgressTracker` (rank-up title once, stored in the player's PDC), `/profile` (`ProfileMenu`), config, en/nl.
  Test: `RankRulesTest`.
- `quests/` model only: `Quest`, `Goal`, `Reward` (money/items/perks/commands), `Text`, `PlayerProgress`,
  `QuestBook`, `Snapshot` (states; the rank opens tiers), `QuestLoader`, `quests.yml` (10 quests, 2 per tier).
  Test: `QuestsTest`.

Tests without Gradle:
`EXTRA_MODULES="lang" tools/javac-tests.sh survivalcore`,
`EXTRA_MODULES="lang survivalcore" tools/javac-tests.sh progress`,
`EXTRA_MODULES="lang survivalcore progress" tools/javac-tests.sh quests`.

## Next, in order

1. **Quests plugin layer** (`quests/`):
   - `QuestsPlugin`: load quests.yml; expand `#tag` entries with `Bukkit.getTag` (blocks, then items); validate with
     `ProgressService.statProblem` and `Material.matchMaterial`; log `QuestLoader.problems()`.
   - `PlayerStore`: YAML per player in `players/`; load on async pre-login; flush dirty data every 60 s and on quit
     (async scheduler).
   - `QuestTracker` on `ProgressService.onCheck`: build a `Snapshot` with `service.rank(player)`. A newly READY quest
     gets a title, `UiSound.COMPLETE` and a chat line with [Claim]. On join, one summary line "N quests ready". The
     pinned quest goes to `service.track(...)` (boss bar) with an action bar line when it changes. The `announced` set
     makes a quest celebrate only once.
   - `QuestMenus`: book → tier → detail (see the sketch in the spec). The deliver button takes plain items only.
     Claim: items via `addItem`, leftovers dropped; money via `money-command`, perks via `perk-command`
     (`lp user <player> permission set <perm> true`), both on `Bukkit.getGlobalRegionScheduler()`.
   - `/quests` (alias `/q`) plus `admin reload|reset <player>`; a profile button through
     `ProgressService.addProfileSection`; PAPI `%dbsdwquests_done%` and `%dbsdwquests_level%`.
   - plugin.yml: `depend: [DbsdwLang, DbsdwSurvival, DbsdwProgress]`, `softdepend: [PlaceholderAPI]`.
   - en/nl messages plus a parity test (pattern: `bridge/.../MessagesParityTest`).
2. **More quests**: 6+ per tier across mining, farming, combat, exploring, building, nether and end. Perks per tier:
   first check which permissions exist on server 4 (EssentialsC + LuckPerms).
3. **Survival pack** `survivalpack/` (namespace `dbsdw`):
   - Font `dbsdw:survival`: backgrounds ``-``, 176 px wide for a 6-row chest. Use the same ascent trick
     as the minigames `menu.json`: `` = -8, `` = -169.
   - Bar glyphs: `` is white (the text colour tints it), `` is the empty piece.
   - Item models `dbsdw:<model>`, used by `SurvivalUi.icon`.
   - `sounds.json` events `survival.ui.click` through `survival.tier.unlock` (`UiSound.packEvent()`). They may layer
     vanilla sound files.
   - Generate the PNGs with a Pillow script in docker (image `dbsdw-pillow`).
   - Give `tools/build_pack.py` a `--name` option so CI also builds `dbsdw-survival-pack.zip`.
4. CI: the new modules build with the rest (`settings.gradle.kts` already includes them); add the pack job.
5. Deploy to **server 4**: needs the owner's go and a panel port allocation for the pack. Collections (its own
   plugin) comes after quests.
