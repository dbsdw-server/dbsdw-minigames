# Survival Tips Implementation Plan

> **For agentic workers:** executed natively in one go (owner: "just make it all, I'll correct you"). Steps use checkbox syntax.

**Goal:** DbsdwTips: progress-based, gentle, tracked survival tips; first-time dialogs (Welcome, Quests, Collections) with
picture cards; `/tips` and `/tutorial`; the Skript tip and leaderboard broadcasts removed on server 4.

**Architecture:** new module `tips` (plugin DbsdwTips, depends on DbsdwLang, DbsdwSurvival, DbsdwProgress). Pure logic
(pacing, state codec, command matching) in plain classes with JUnit tests; Bukkit glue in a service with one
entity-scheduler task per player (Folia). Quests/collections/progress reach it only through a static hook `Guide` in
DbsdwSurvival, so they run without it.

**Tech Stack:** Paper/Folia 26.3 API (Dialog API, PDC, entity scheduler), DbsdwLang `LangMessages`, Pillow (docker
image `dbsdw-pillow`) for the cards with vanilla 26.3 item sprites.

**Spec:** `docs/superpowers/specs/2026-12-01-survival-tips-design.md`

## Global Constraints

- Every player text in `messages_en.yml` and `messages_nl.yml` (same keys, own `version`); dialogs and items use
  `messages.get(viewer, ...)` (they are not translated per connection).
- Folia: never `Bukkit.getScheduler()`; player work on `player.getScheduler()`, global on the global region scheduler.
- Pace: first tip ≥ 180 active s after login, ≥ 900 active s between tips, none while AFK (180 s still) or in combat
  (30 s after PvP damage), a shown-not-done tip again only after 7200 active s and at most 2 shows; ladder tips from
  600 active s of total play.
- Command tips only for players who may run the command (`Command#testPermissionSilent`); guests get the student tip.
- `javac -Xlint:all -Werror` must stay clean (tools/javac-tests.sh).

## Review Focus

- A player who already knows a command (runs it before ever seeing the tip) never gets that tip.
- Guests (no `group.dbsdw`) never get tips for `/tpa`, `/back`, `/sethome`, `/home`; they get the verify tip.
- Escape on an intro: the intro counts as seen, `/quests` opens the book next time (no loop).
- DbsdwTips disabled: `/quests` and `/collections` open directly (Guide falls back).
- Bedrock players (UUID most-significant bits 0): intros come as chat text, nothing breaks.

---

### Task 1: Guide hook in DbsdwSurvival + calls in quests, collections, progress

**Files:** create `survivalcore/.../Guide.java`; modify `QuestsCommand`, `QuestsPlugin` (profile click),
`QuestMenus` (claim, pin, openPeriodic), `CollectionsPlugin` (command + profile click), `ProgressTracker.checkRank`.

**Produces:** `Guide.install(Handler)`, `Guide.uninstall(Handler)`, `Guide.gate(Player, String intro, Runnable open)`,
`Guide.milestone(Player, String key)`; keys `quests.claim`, `quests.track`, `quests.periodic`, `rank.up`.

- [ ] Write Guide (static volatile handler; gate runs `open` directly when none).
- [ ] Wire the calls; compile quests/collections/progress with `tools/javac-tests.sh`.

### Task 2: Pure logic — Tip catalog, TipState codec, Pacer, CommandMatch

**Files:** `tips/.../{Tip,Tips,TipState,Pacer,CommandMatch}.java`, tests `PacerTest`, `TipStateTest`, `CommandMatchTest`,
`CatalogTest`, `MessagesParityTest`.

- [ ] Tests: pacing gaps, first-delay, AFK/combat block, moment before ladder, retry after 7200 s once, done never;
  state round-trip through its string form; `/essentials:tpa x` matches `tpa`, `team create` needs the sub-command;
  every tip has `tip.<id>.short|hover|text` in both languages.
- [ ] Implement until green.

### Task 3: Service, listeners, dialogs, intros, menus, commands, plugin

**Files:** `TipsPlugin`, `TipService`, `TipListener`, `Dialogs`, `Intros`, `TipsMenu`, `Cards`, `plugin.yml`,
`config.yml`, messages; `settings.gradle.kts`, `tips/build.gradle.kts`.

- [ ] `/tips` (menu; `more <id>`, `gotit <id>`, admin `trigger <player|*> <id>`, `reset <player>`), `/tutorial`.
- [ ] Welcome after AuthMe `LoginEvent` (reflection, no compile dependency) + 4 s, else join + 4 s.
- [ ] Compile + unit tests.

### Task 4: Cards in the survival pack

**Files:** `tools/survivalpack/cards.py` → `survivalpack/assets/dbsdw/font/guide.json`, `textures/font/guide/*.png`.
8 cards 176×72, 8 strips of 9 px, code points U+E400 + 16k; survival look (parchment, oak frame, leaves) with vanilla
item sprites; `tools/build_pack.py` validates.

### Task 5: Deploy on server 4 + Skript

- [ ] CI green, artifacts to node1, players 0, install DbsdwTips + updated quests/collections/progress/survival jars +
  pack zip; back up and delete `tips.sk`, drop `every 10 minutes:` from `leaderboards.sk`, add
  `execute console command "tips trigger * king"` to the Kill the King start; restart; bot check; README + notes.
