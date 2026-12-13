# Survival quests (DbsdwQuests) — design

Date: 2026-11-30. Status: owner said "start on it" after the conversation below; collections come later
as a separate project.

## Intent

Survival (Folia, panel server 4, launch after the reset on 2026-12-15) gets quests that give every player
something to work towards. Survival look and feel (warm, natural, decorated menus), not the army/woodland
style of the minigames.

## Owner decisions

- **Difficulty ladder, not "hard quests"**: beginner quests for new players, advanced for veterans,
  everything in between.
- **Progress comes from what the player has done and owns** (owner picked option 3):
  - *Done goals* read the vanilla statistics and advancements the server already keeps. They count back
    in time, so a grinder who joins quests late gets credit at once.
  - *Deliver goals* take items from the inventory with a click; partial hand-ins are kept. Lending items
    to a friend does not work because the items are taken.
- **The tracker is advanced**: it places the player at their real level from their stats, shows live
  progress, and lets them pin a quest.
- Menus are clean, with progress bars and decoration.

## Claude's calls (owner can change)

- **Five tiers**: Beginner, Apprentice, Skilled, Expert, Master. A tier opens when the player has finished
  `unlock-percent` of the quests of the tier below (rounded up; 25/35/45/55 %, later raised from a flat 3). Because done goals count back in time, a grinder's
  lower-tier quests complete on their first look, so they climb straight to their level.
- **Themes** per tier: mining, farming, combat, exploring, crafting/building, nether/end.
- **A quest** = 1–4 goals + rewards. Goal types:
  - `stat`: a vanilla statistic, optionally with a material or entity type
    (`MINE_BLOCK:DIAMOND_ORE`, `KILL_ENTITY:CREEPER`, `WALK_ONE_CM`, `PLAY_ONE_MINUTE`, ...). Several
    materials can be summed (diamond ore + deepslate diamond ore).
  - `advancement`: a vanilla advancement key (`minecraft:nether/root`).
  - `deliver`: hand in N of a material; stored per player.
- **Rewards**: money (a console command, default `eco give <player> <amount>`, so it works with whatever
  economy runs), items (given, dropped at the feet when the inventory is full), and titles from the
  Expert tier up (PlaceholderAPI `%dbsdwquests_title%` for chat/TAB). Extra console commands are possible
  per quest. Rewards are **claimed** in the menu, so nothing is lost while the inventory is full.
- **Live tracking**: stats are re-checked on join, when a menu opens, and every `check-minutes` (default 2)
  per online player on that player's own scheduler (Folia-safe, no per-block-break work). When a goal
  advances: a short action bar line for the pinned quest; when a quest becomes complete: title + sound +
  chat line with a [Claim] button.
- **Pinned quest**: one per player, shown in a boss bar with its overall progress; unpinning hides it.
- **Storage**: one YAML file per player in `plugins/DbsdwQuests/players/`, written off the main thread.
  Stats need no baseline: the reset starts the world with empty statistics.
- **Texts**: English and Dutch through DbsdwLang (`messages_en.yml`, `messages_nl.yml`); quest names and
  descriptions in `quests.yml` carry `en` and `nl`.
- **Commands**: `/quests` (alias `/q`) opens the menu; `/quests admin reload|reset <player>|complete <player> <quest>`
  for staff (`dbsdwquests.admin`).

## Menus

```
Quest book (54 slots)                      Tier: Skilled (54 slots)
┌─────────────────────────────────┐        ┌─────────────────────────────────┐
│ ▒ ▒ ▒ ▒ [Head] ▒ ▒ ▒ ▒          │        │ ▒ ▒ ▒ ▒ [Tier] ▒ ▒ ▒ ▒          │
│ ▒ [Beg][App][Ski][Exp][Mas] ▒   │        │ ▒ [Q][Q][Q][Q][Q][Q][Q] ▒       │
│   each: ■■■■■■□□□□ 6/10         │        │   lore: goals with bars, reward │
│ ▒ ▒ [Pinned quest]  ▒ ▒         │        │ ▒ [Q][Q][Q]          ▒          │
│ ▒ ▒ [Stats profile] ▒ ▒         │        │ ▒ ▒ ▒ [Back] ▒ ▒ ▒ ▒            │
└─────────────────────────────────┘        └─────────────────────────────────┘
Quest detail: one item per goal (bar + numbers), Deliver button on deliver goals,
Pin/Unpin, Claim (glows when ready), Back.
```

Decoration: brown/green/lime stained glass borders, tier colours from soft green (Beginner) to gold
(Master), a 20-segment text bar `▮▮▮▮▮▮▮▯▯▯ 70%` in lore. Locked tiers show a barrier with "Finish 3
Apprentice quests".

## Approaches considered

1. **Own Folia plugin in this repo (chosen)**: fits the reset, uses DbsdwLang and our CI, full control over
   the tracker and menus.
2. An existing quest plugin (BetonQuest, Quests, ...): few are Folia-safe, none reads vanilla statistics back
   in time the way the owner wants, and the menus would not match.
3. Skript: no Folia Skript on 26.3 (see the Folia transfer notes).

## Non-goals (v1)

Daily/weekly rotation, team quests, collections, NPC quest givers. The quest model leaves room for them.

## Builder notes

- Pure logic (tiers, goal progress, unlock rule, bars) lives in classes without Bukkit so it is unit tested
  with `tools/javac-tests.sh quests` (EXTRA_MODULES="lang").
- Folia: reading `Player#getStatistic` and inventories on the player's entity scheduler; console commands on
  the global region scheduler; file writes on the async scheduler.

## Update 2026-11-30 (owner, mid-build): separate plugins + survival pack

Owner: "make a resource pack, add a core plugin that handles the resource pack; quests, progress and collections
will all be different plugins". Answers (question tool):

- **DbsdwSurvival** (`survivalcore/`): serves the survival pack over HTTP (port in config, default 25601, needs a
  panel allocation), **optional** (declining is fine), plus the shared look: `Menu`, `Items`, `Decor`, `Bars`,
  `SurvivalUi` (drawn backgrounds/bar glyphs/models/sounds with the pack, vanilla fallback without), `UiSound`.
- **DbsdwProgress** (`progress/`): tracker + profile. `Rank` (Beginner..Master) from play hours + advancements
  (config); `ProgressService` API: `stats(player)`, `rank`, `onCheck` (debounced on any statistic increment, on
  join, every `check-minutes`), one tracked boss bar per player, profile sections. `/profile` menu.
- **DbsdwQuests** (`quests/`): tiers are the Progress ranks; a tier opens at the player's rank **or** after
  `unlock-percent` of the quests of the tier below. **Rewards: money, items, perks** (permissions). No titles: this replaces
  the titles call above.
- **Collections**: later, as its own plugin on the same core.
- **Pack content**: drawn menu backgrounds, progress bar glyphs, quest/tier icons, own sounds. Textures are
  generated with Pillow (docker image `dbsdw-pillow`; the host has no pip).

## Collections (owner answers 2026-12-01)

- **What counts**: discover + levels. An item counts once a player picked it up, crafted it or smelted it (vanilla
  `PICKUP` + `CRAFT_ITEM` statistics + the Progress `smelted/<item>` counter, so it counts back in time), or had it
  in their inventory at a check (for chest loot that is never picked up from the ground). Creatures count kills
  (`KILL_ENTITY`). The first time is a *discovery*; then levels I–V per entry with money per level, claimed by
  clicking the entry.
- **Categories**: resources, decorative, rare finds, creatures (all four). Each has a one-time bonus for discovering
  every entry. Entries come from `tools/collections/generate_collections.py` with rarity classes that set the level
  thresholds and money.
- Own plugin **DbsdwCollections** (`collections/`) on DbsdwSurvival + DbsdwProgress: menus with the COLLECTIONS
  background, `/collections`, a `/profile` button, chat on discovery and level-up (at most one collections check per
  player every 10 s, since there are ~400 entries).
