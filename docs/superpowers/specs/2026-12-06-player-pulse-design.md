# Player Pulse: why players stay, why they stop (design)

Date: 2026-12-06, updated 2026-12-07. Status: approved by the owner on 2026-12-07 and built (branch `pulse`);
operations in `docs/pulse.md`. Owner decisions are marked
**(owner)**; everything else is a call by the author that the owner can overturn.

Companion to `2026-12-06-anticheat-review-design.md`. Both share one local Jev-style decider on node1.

## Intent

The owner wants a player analysis next to the anticheat review:

- an overview of **why people play or don't play**, and **what makes them stay** **(owner)**;
- the data is **collected by our own plugin**: command use and much more. The Plan plugin is **not** the data
  source **(owner)**;
- the collected data is **analysed by the plugin and by the Jev-style model** **(owner)**.

Goal for staff: every week, know what to fix (onboarding, lag, false kicks, a boring progress wall) and what to
do more of, backed by numbers, not guesses.

## Principle: the plugin counts, the model explains

A one-pass decision model is weak at arithmetic over many records (see the anticheat spec). So:

- **DbsdwPulse** (plugin) records everything, rolls it up and computes all numbers: retention, funnels,
  feature use, frustration moments.
- **The decider** (same Jev-style model as the anticheat) gets a short per-player summary and answers typed
  questions: status, why they stopped, why they stay, risk, what to try.
- **Aggregation** of those answers into the weekly picture is plain counting again, done by the plugin side.

## Architecture

```
 Bukkit/Folia events ─┐
 Dbsdw plugin hooks ──┼─▶ DbsdwPulse (each server) ─▶ MariaDB dbsdw_pulse (node1)
 Vulcan/Jev/LiteBans ─┘        in-memory session          │
                               counters, flushed           │ nightly
                               at quit + every 5 min       ▼
                                                    Rollups + cohorts (SQL / Python job)
                                                           │ per-player summaries
                                                           ▼
                                                    Decider (shared with anticheat, low priority)
                                                           │ answers
                                                           ▼
                                        Weekly Discord report · /pulse in game · label store
```

## 1. DbsdwPulse: what it collects

A new module in this repo, built like the other Dbsdw plugins, running on **Folia survival and the minigames
server**. Per-player work runs on the player's region scheduler; database writes are async and batched.

Counters live in memory per session and are written at quit and every 5 minutes (so a crash loses at most 5
minutes). Only notable *moments* are stored with a timestamp; ordinary actions are counters.

### 1.1 Session

- join and quit time, gap since the previous session, first join ever;
- **quit cause**: normal quit, kick (with reason and source: Vulcan, staff, server), timeout, server stop;
- client brand and protocol version (ViaVersion), join hostname (which address they typed);
- ping average and maximum, server TPS/MSPT during the session, lag spikes the player sat through;
- active versus AFK minutes (own AFK detection: no movement, rotation, chat or commands for 3 min);
- which server and which world/area (spawn, wild, nether, end, minigame lobby, arena).

### 1.2 Commands **(owner)**

- every command by **label and subcommand** (e.g. `quests daily`, `tpa`, `home`), count per session;
- **failed commands**: unknown command, no permission, wrong usage. Repeated failures in a short time are a
  "confused" moment;
- first time a player uses each command (adoption of features);
- `/help`, `/tips`, `/tutorial`, `/rules` use (looking for help);
- **never** the arguments of private commands (`/msg`, `/r`, `/mail`): only that one was used and with whom
  (for the social graph), never the text.

### 1.3 Social

- who was online at join, and whether the player's usual partners were online;
- time spent near other players (within 32 blocks), per partner;
- `/msg` and `/tpa` partners, trades, shared minigame matches, team-mates;
- chat: message count per session only, no content;
- derived: friend graph, "friends left" (most-seen partners stopped playing before this player).

### 1.4 World and survival

- distance walked, sprinted, swum, flown, by boat or horse; new chunks explored; biomes and dimensions
  reached for the first time;
- blocks placed and broken by category (building, mining, farming), crafts, smelts, enchants, villager trades;
- homes set, `/back` and teleport use;
- deaths with cause and place, **value of items lost** (valued with `tools/economy/effort.py`), killed by a
  player or a mob, repeated deaths at the same place;
- mobs killed, damage taken and dealt.

### 1.5 Economy

- balance at join and quit; money earned and spent by source (quests, bazaar, shop, player trade);
- bazaar buys and sells; shop opened without buying.

### 1.6 Progress and onboarding (hooks into our own plugins)

- DbsdwProgress: rank changes, counters;
- DbsdwQuests: quests started, completed, abandoned, daily/weekly streaks;
- DbsdwCollections: entries discovered, levels;
- DbsdwTips: Welcome and first-time dialogs shown, finished, closed early; tips seen and "Got it";
- museum visits, advancements earned.

Each Dbsdw plugin gets a small soft-depend hook: Pulse listens to their existing Bukkit events where they have
them, otherwise the plugin calls `PulseApi.moment(player, key, value)` / `PulseApi.count(player, key)`. No
plugin depends on Pulse being installed.

### 1.7 Interface

- custom menus opened (which GUI), and whether the player clicked anything or closed it straight away;
- dialog buttons pressed; resource pack accepted or declined.

### 1.8 Minigames

- queue join and leave, wait time, leaving the queue before a match started;
- matches played per game and map, result, kills/deaths per match, leaving mid-match;
- losing and winning streaks; event attendance (paintball event).

### 1.9 Sanctions and anticheat

- Vulcan flags and kicks, with the Jev verdict from the anticheat decider (so a kick that was a false alarm
  is known);
- LiteBans warnings, mutes, kicks, bans.

### 1.10 Frustration moments (derived in the plugin)

Stored as timestamped moments, because they explain quits:

- **rage quit**: quit within 2 minutes after a death with item loss, a lost match, a kick or a failed
  purchase;
- lag quit: quit within 2 minutes after a lag spike or high ping;
- confused: 3+ failed commands or menus closed without action within 5 minutes;
- stuck: no progress counter changed during a long active session;
- alone: online for 10+ minutes with no other player on the server.

### 1.11 Last ten minutes

At every quit, the plugin keeps a short summary of the last 10 minutes (moments, counters, who was near).
This is the main input for "why did they stop".

### 1.12 Calendar (config)

School holidays and exam weeks are entered in the config, so the model can tell "stopped because of exams"
from "stopped because of the server".

## 2. Storage

Built differently from the first draft (no MariaDB): the plugin sends sessions over HTTP to the decider container
(the same container, token and network as DbsdwWatch), which keeps them in its own SQLite file
`/opt/dbsdw-watch/data/pulse.db` next to the site database. One store, no extra database credentials, and the site,
the numbers and the model all read it locally. Tables: `players`, `sessions`, `counters`, `moments`, `social`,
`snapshots`, `firsts` (first time a player did each thing), `verdicts`, `labels`, `reports`, `meta`. Each upload
carries a session's running totals, so repeats overwrite and nothing counts twice; a finished session is frozen.

Retention: raw sessions, moments and verdicts 90 days; the player record (name, first and last seen) 365 days after
the last visit; `/pulse optout` deletes everything at once.

## 3. What the plugin computes (no model)

A nightly job (SQL views plus a small Python script in the decider container):

- **retention** D1 / D7 / D30 per weekly cohort of new players;
- **onboarding funnel**: first join → Welcome finished → first quest → first collection → first minigame →
  third session → second week;
- **feature adoption**: share of active players using each feature, and how fast new players find it;
- **stickiness**: daily/weekly/monthly active players, session length distribution, peak hours;
- **what predicts staying**: for each first-week action, D30 retention of players who did it versus those
  who didn't (e.g. "players who opened Collections in week 1 stay 3× as often"). This is correlation; the
  report says so;
- **churn list**: players silent for 7+ days who used to play regularly;
- **frustration and technical**: rage, lag and confused moments per week; false-alarm kicks followed by no
  return; failed commands top list (often a missing alias or a wrong tip).

## 4. What the model answers

### How a Jev-style model works (and what that means here)

Jev (TypeSafe AI) is a "System One" **decision model**: it never writes text. It takes a **state** (text or
JSON) and a set of named **questions**, and for each question returns a probability per allowed answer. There
are three question types:

- **Choice**: pick one of a closed set of options, each with a written criterion; returns the chosen option,
  a probability per option and a confidence.
- **Score**: place the state on an ordered scale of 2–10 levels, each level described in words; returns a
  probability-weighted position plus per-level probabilities.
- **Noul**: a yes/no statement; returns one probability of "yes".

Each question is judged on its own against the same state, so several questions over one state are cheap
(the state is read once). The answer is always one of the options we wrote, but it can still be the wrong
one. Jev itself is hosted only, so we run a local Jev-style model with the same interface.

### The local model (shared with the anticheat decider)

- **Jev-Style 0.8B Decision v3**, GGUF Q4_K_M (0.53 GB), Apache-2.0, built on Qwen3.5-0.8B. Hugging Face
  `chaoliangUNSW/Jev-Style-0.8B-Decision-v3-GGUF`, pinned revision `b8356a83beb560cf34cbe6f9a20c2076e1b532d3`.
- Runtime: the repo's own scorer (`jev_style_decision_gguf.py`, class `JevStyleDecisionGGUF`) with the
  `jev-score` binary built against llama.cpp (commit `441df11f`, AVX2 for node1). Stock llama.cpp or Ollama
  cannot return option probabilities.
- Supports Choice, Score and Noul (not Box). All questions about one state go in one batched pass
  (`decide_many`), so the state is read once.
- Context: `n_ctx` 4096 with 1024 tokens reserved for question, options and readout, which leaves **about
  1000 tokens of state**. The Pulse state is written to fit that budget; raising `n_ctx` costs RAM inside the
  900 MB cap.
- Served by the decider container (`tools/watch/decider/app.py`, port 8765, bearer token). Pulse gets its own
  endpoint, `POST /pulse`, using the same engine. The decider gets an internal **priority queue**: anticheat
  checkpoints always go first, Pulse jobs run only when no checkpoint is waiting.
- RAM and latency on node1 are not measured yet; the nightly batch size is set once they are.

Known weak spots of these models, and what Pulse does about them:

- **Counting, arithmetic and dates**: weak. The plugin does every sum, ratio, trend and date comparison and
  writes the results into the state as plain statements ("played 4 of the last 14 days, median player 7",
  "last session 9 days ago").
- **Irrelevant detail distracts**: the state holds only the fields a question needs, not the raw logs.
- **Literal reading**: options carry explicit criteria with boundary cases ("only choose this if...").
- **Compound judgements**: split into atomic questions and combined in code.
- **Option order**: the decider shuffles options per call where its scorer allows.
- **Non-English is weaker**: states and criteria are written in English.
- **Calibration is not guaranteed**: thresholds are set on our own labels (section 5), per question, by the
  cost of a wrong answer, never one global number.

### The state

For each player active in the last 30 days, the plugin writes a compact English state: profile, last
sessions, last ten minutes before the last quit, frustration moments, social summary, progress, and this
player's numbers next to the server median. No raw events, no chat.

### The questions

- `status` (Choice): `active` · `cooling_off` · `stopped` · `back_after_break`, each with a criterion based on
  the precomputed activity statements.
- `stop_reason` (Choice, asked only when status is cooling_off or stopped): `progress_wall` · `friends_left` ·
  `frustration` · `lag_or_technical` · `false_alarm_kick` · `losing_streak` · `confused_start` ·
  `outside_game` (holidays, exams) · `sanction` · `other`.
- `stay_reason` (Choice): `friends` · `quests_progress` · `collections` · `minigame_competition` ·
  `economy_trading` · `building` · `exploring` · `other`.
- `player_type` (Choice): `builder` · `explorer` · `fighter` · `socialiser` · `collector` · `competitor` ·
  `trader`.
- `risk_next_week` (Score, 5 levels from "certainly back next week" to "almost certainly gone").
- Atomic yes/no checks (Noul) that feed the report and the reasons: "the last session ended right after a
  frustration moment", "the player's usual partners stopped playing first", "the player never finished the
  Welcome", "the player was kicked by Vulcan and the anticheat model called it a false alarm".
- `suggestion` (Choice): `nothing` · `tip` · `quest_nudge` · `event_invite` · `staff_talk` ·
  `fix_technical`.
- `next_check` (Choice): `in_a_week` · `tomorrow` · `after_next_session`: as in the anticheat, the model sets
  how often it looks at a player.

The model only suggests. Nothing is done to a player automatically; staff decide.

Load: a nightly batch through `POST /pulse`, behind anticheat checkpoints in the decider's priority queue,
inside the same container memory cap.

## 5. Labels: is the model right?

- **Welcome-back dialog**: a player who returns after 14+ days gets one Tips-style dialog, "Welcome back! Why
  were you away?", with the same options as `stop_reason`, one click, skippable, shown once per break.
- Staff can mark a verdict right or wrong from the player card.
- These labels measure accuracy per reason, the same way the anticheat uses Approve/Deny. Model choice for
  the anticheat and Pulse is made on both test sets together.

## 6. Output

- **Weekly Discord report** in a staff channel: cohort retention, funnel with the biggest drop, top stop and
  stay reasons with counts, frustration and technical top list, what-predicts-staying, players at risk. Every
  claim carries the numbers it rests on.
- **`/pulse <player>`** in game for staff: a player card with status, reasons, type, risk and the last
  sessions.
- **`/pulse optout`** for players: stops collection and deletes their raw data.
- Later and optional: a small web page on node1 with the same charts.

## 7. Privacy

Many players are students and likely minors.

- Everything stays on node1; no data goes to a hosted API.
- No chat or private-message content is stored, only counts and partners.
- Staff see per-player cards only through a permission; the report shows totals and named at-risk players.
- Raw data is deleted after 90 days; opt-out deletes it at once.
- The privacy text on dbsdw.com/rules gets a short paragraph on what is collected and why.

## Phases

1. DbsdwPulse collection: session, commands, social, survival, economy, minigames, frustration moments, last
   ten minutes; database and rollups. Test with a bot on node1.
2. Hooks in DbsdwProgress, Quests, Collections, Tips and the minigames; computed numbers and the first weekly
   report **without** the model.
3. Pulse questions on the shared decider, shadow mode (logged, not shown) for two weeks.
4. Welcome-back dialog and staff labels; accuracy check.
5. Model answers in the report and `/pulse`; optional web page.

Phase 1–2 do not need the decider and can start before the anticheat decider exists.

## Owner decisions (2026-12-07)

- Data is collected by our own plugin (commands and much more); the Plan plugin is not a source.
- Servers: survival 4 and minigames 5.
- Weekly report in a new staff channel #pulse; staff see per-player cards.
- The welcome-back question is included.
- The pages live on one staff site, **staff.dbsdw.com** (Cheats + Pulse); cheats.dbsdw.com redirects; every site
  account may read Pulse.

## Addendum 2026-12-07: Pulse in Plan

Owner: "Plan neemt data van Pulse door aan Plan over de API, geen webpagina-nesting." Pulse stays the data source
(Plan is never read); Plan only displays Pulse's values, through Plan's DataExtension API, as its own "Pulse" tab on
the player and server pages. Approaches weighed: (1) DataExtension tab — chosen; (2) PageExtension, a page of ours
served inside Plan's web server — rejected by the owner (no nesting), and Plan's React menu cannot list it anyway;
(3) reading Plan's history into Pulse — not asked for, Plan is not the source. Calls made in the build: values only
from server 4 (shared Plan database), per-player removal through hidden conditions, short labels only (50-character
cells), Plan's `player` web group loses `page.player.plugins` so players never see their own risk. Operations in
`docs/pulse.md`.

## Still open

- Exam weeks for the calendar (the Flemish school holidays 2026-2027 are in the image).
- Tips: a `PulseMoments` call when the Welcome or tutorial is finished (the Tips plugin has no hook yet), for the
  "Welcome finished" funnel step.
- Minigame stats per session need the MinigameCore build that registers `StatsStore` as a service (on branch pulse,
  not yet on server 5).
- Whether chat counts should be kept at all (only the number of messages is recorded today).
