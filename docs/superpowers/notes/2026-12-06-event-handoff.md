# Opening event: handoff after the Maanwoud rework (2026-12-06)

For the next agent. The owner's request of 2026-12-06, in order:

1. **Maanwoud asymmetric, a unique building per side**: done on branch `maanwoud-asym` (this note's branch).
2. **Kristaldiep → capture the flag**: next agent.
3. **The event flow** (queue, tips, range, warm-up, vote, mode explanation): next agent.

## 1. Maanwoud: what is done

Spec: `docs/superpowers/specs/2026-12-06-maanwoud-asymmetric-design.md` (approved by the owner).

- Same layout for both teams (paths, brook, giant trees, spawns, temple turned 180°), but each half has its own look:
  west a timber woodland with a **timber fort** (base) and the witch's tower; east a moonlit stone forest with a
  **moon observatory** (base) and a **ruined bell tower**. North lane: druid circle / standing stones with a moon dial.
  South lane: mushroom hollow / crystal glade; hollow log / pale log.
- Each base: walled yard against the team's edge, gates to the north, middle and south lanes, baffles behind the
  gates (no gate sees a spawn), a wall walk, a hall and a corner tower.
- Spawns: per team 8 base spawns (listed first) and 10 edge spawns. The arena file has
  `base-spawns: {"0": 8, "1": 8}`.
- Smart respawn (owner: "don't spawn far away if an enemy is in your fortress, spawn in there or spread, make it
  smart"): `SpawnPicker.pick` in paintball. In the base unless a living enemy is within 12 blocks of a base spawn;
  then the edge spawn nearest to the base with no enemy within 20 blocks; else the old furthest-from-enemies rule.
  Core: `ArenaDefinition.baseSpawns`, `ArenaStore` reads/writes `base-spawns`, `ArenaView.baseSpawns(team)`.
  Arenas without the key behave as before.
- Checks: build report FAIRNESS OK (cover 70.5 % / 68.9 %, far sightlines 6.0 % / 6.9 %, base to temple 115 / 115
  steps, 0 gate-to-spawn sightlines, 0 spawn-to-enemy-spawn sightlines); `lint.py maanwoud` LINT OK;
  `check_walk.py`: only the water traps that the old map had too (brook and moon well, the checker counts no
  swimming out).
- **Not deployed yet.** Server 5 still runs the old Maanwoud. The map-polish session (branch `map-polish`) deploys
  polished maps to server 5 one by one and asked to be told before Maanwoud is deployed. The new paintball/core jars
  are needed for the smart respawn; the map works with the old jars too (then the old furthest-from-enemies rule).
- Match start: `RunningMatch` still spreads players over all 18 spawns of a team (half in the base, half on the
  edge). Starting everyone in the base would need a change there.

## 2. Kristaldiep → capture the flag

Kristaldiep is on branch `kristaldiep-caves` (latest cave work, v4 on server 5); `map-polish` builds on it. It
has `MODES = ["paintball:event"]` and no flags. CTF needs `FLAGS` per team, `paintball:ctf` (or an event CTF
mode) in `MODES`, and flags that are walkable and lit (`check_walk.py`).

## 3. The event flow the owner asked for

The owner's words, sorted:

- At the start time of the match it is decided which **mode and map** is played, by a **vote**.
- The vote is a **dialog with 2 clean preview cards**. Owner's pick (2026-12-06): always
  **Maanwoud team deathmatch vs Kristaldiep capture the flag** (each card = map + mode). Voting has a **fixed
  time**. Players who don't vote simply don't count.
- At the start a **tips screen** (look at the existing tips: DbsdwTips, `/tips`, the paintball tutorial dialogs)
  and a **welcome tip that explains the event**.
- During the queue: a **button to go to the range** (the practice range exists: `PracticeRange`).
- **15 minutes before the start** (13:45): an optional **warm-up, 1 v ALL (free for all)** on **Maanwoud**,
  with a **kill count per player**, so people get a feel for the guns. The 10 edge spawns per team (20 in all)
  work as free-for-all spawns.
- When the game starts (**30 s countdown**): show **how the picked game mode works**.
- The **queue screen** (a dialog) shows **how many players are here** with a subtle motivating text. Players can
  close it; then the **player count shows in the bossbar** (the event already has `EventBar`).

Existing system: branch `paintball-event` (spec `docs/superpowers/specs/2026-12-02-paintball-opening-event-design.md`,
`event/` module: `EventController`, `EventDialogs`, `EventBar`, `EventStore`). Phases BEFORE → SIGNUP (13:00) →
WAITING → PLAYING → BREAK (5 min) → …; today the next round simply takes the other map.

### Where players might get bored and leave the queue (analysis for the owner, 2026-12-06)

1. **13:00–13:45, the long hour**: the biggest risk. The range alone gets dull after about 5 minutes.
   Idea: a range challenge with a top 5 (best score in 30 s), a small prize or tag for the best.
2. **"Will it even start?"**: a bare player count below 16 makes people leave. Show progress towards the goal
   ("12/16, starts 14:00"), not just a number.
3. **Warm-up 1 v ALL**: players who die a lot get bored. Instant respawn, kill streaks announced in chat.
4. **Vote + 30 s explanation + tips screen** right after each other feels slow. Put the tips screen in the waiting
   time, not at the start.
5. **5-minute break between rounds**: the losing team leaves. Keep the range and the warm-up open in the break.
6. **Bedrock players** see no dialogs (Geyser): they need a chat or menu fallback.

Other extras proposed: a cosmetic badge for being at the opening, a message telling players who leave that they
keep their place.

## Open questions for the owner (not asked yet)

- Does the warm-up count kills only, or also show a top 3 at the end?
- Who may join the warm-up: everyone in the queue, or also people who are not queued?
- Vote tie: random, or the map that was not played last?
- Do the tips/welcome screens replace the current join dialog, or come after it?
