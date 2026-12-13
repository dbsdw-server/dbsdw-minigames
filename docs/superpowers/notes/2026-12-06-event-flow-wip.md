# Event flow: work in progress (2026-12-06)

Branch `event-flow` (worktree ../dbsdw-minigames-flow), from `paintball-event` with `maanwoud-asym` merged in.
Pushed; CI green on 1751e48 (run 47642322543, after a rerun for a Maven Central 429). Merged into paintball-event (fast-forward) and deployed to server 5 on 2026-12-06 12:37 (owner's order).

## Owner's decisions (2026-12-06)
- Kristaldiep flag at the back of each spawn cavern. Vote tie or no votes: Maanwoud.
- Owner said "build it!" without answering the rest, so the builder's proposals hold: warm-up open to everyone on
  minigames with a top 3 at the end; a vote every round; event CTF 3 captures or 15 min; Maanwoud match start stays
  spread (base + edge); asymmetric Maanwoud deployed together with the event build.
- Owner asked for admin commands to manage the event (see "Next").
- Manual start (owner, 2026-12-06): `/event start` does not start at once. It starts a 1 minute countdown (only for a
  manual start): everyone in the queue gets a message with the fixed start time, the list of who is queued and a
  *Leave queue* button, so players waiting for friends can step out. After the minute the round starts with whoever
  is still queued. Staff can cancel the countdown (`/event start cancel`).
- Late joiners (owner, 2026-12-06): who arrives or joins the queue while a round is played watches it as a spectator
  (teleported above a player of the running match, spectator mode). When the round ends (break or end) they go back
  to the lobby. `/event watch` or the queue screen's button stops watching.

## Done (committed)
- Kristaldiep: `MODES = ["paintball:ctf-event"]`, flag podium per team (13.5, W+2, 89.5), lint OK, flags reachable,
  check_walk 0 traps / 0 dead ends / 0 dark.
- Paintball: mode `ctf-event` (Settings.eventCtf, config block `ctf-event`, name in messages), `isEvent` covers both
  event modes; event matches start with a 30 s frozen prelude explaining the mode (titles + chat, keys `prelude.*`),
  time limit counts after it; warm-up `match/Warmup` (free for all on a held arena, edge spawns, instant respawn,
  kills in a boss bar, streaks, keys `warmup.*`) with pure rules `rules/WarmupBoard` + test; registered as the core
  service `EventPlay` (also `toRange`). Messages version 18.
- Core: `EventPlay` API; `MatchStarter.hold/release` (MatchManager, `ArenaPool.reserve(name)` + test).

## Done (second session, same day)
- Event plugin: `VoteBox` (tie or no votes: Maanwoud) and `FlowPlan` (warm-up from 15 min before the first match in
  SIGNUP/WAITING/BREAK; vote 40 s before a start that will happen, 30 s long; warm-up closes at the vote and at any
  start), tests in `VoteAndFlowTest`; `EventMachine.delay` (SIGNUP now uses the planned start, so staff can move the
  first match) with tests.
- EventController: vote dialog + chat buttons, per-group mode (staff pick, else the vote's winner; the other option
  for a second big group), warm-up open/close with broadcasts and a top 3, staff start with a 1 minute countdown
  (queue told: time, names, leave button; the vote runs in the countdown), spectators, welcome screen once after
  joining, queue screen with progress bar + motivating line + warm-up/range/tips/watch/close buttons, bar lines for
  the vote and the staff countdown, more in `/event status`.
- `/event` for players: `vote 1|2`, `tips`, `warmup`, `range`, `watch`. Staff: `start [now|cancel]`, `list`,
  `vote start|end`, `pick tdm|ctf|vote`, `warmup open|close|auto`, `delay MINUTES` (plus the old ones).
- Config: `warmup.arena`, `warmup.minutes-before`, `vote.seconds-before`, `vote.seconds`, `manual-start-seconds`.
  Event messages version 3 (en + nl).

## Known limits
- A staff start's queued players on survival are not moved early (the transfer line follows the planned start, with
  2 minutes lead); they can come with `/event` buttons on survival or join the next round.
- Spectators can fly anywhere (vanilla spectator mode).

## Next (was the plan; 1 to 4 are done)
1. Event plugin: pure `VoteBox` (2 options, tie -> option 0) and a flow plan (warm-up open from start - 15 min in
   SIGNUP/WAITING/BREAK; vote opens 40 s before a start that will happen, closes 10 s before; warm-up closes at the
   vote and on any Start), with tests.
2. EventController: load `EventPlay` (optional) and `paintball:ctf-event`; per-group mode for a Start (winner first,
   the other option for a second big group); broadcast warm-up open and the top 3 at close.
3. EventDialogs: vote dialog with 2 item cards (Maanwoud TDM / Kristaldiep CTF), welcome (once after joining), tips,
   queue dialog with progress + motivating line and buttons Range / Warm-up / Tips / Leave / Survival / Close; chat
   fallback for the vote (`/event vote 1|2`).
4. Admin commands: `/event vote start|end`, `/event pick tdm|ctf|vote`, `/event warmup open|close`,
   `/event delay <minutes>`, `/event list`. Messages version 3 in en + nl, config keys (vote seconds, warm-up arena
   and minutes).
5. Push, CI green, results note, then ask the owner before any deploy (server 5: map deploys for maanwoud + kristaldiep
   with --arena, new core/paintball/event jars; coordinate with the map-polish session; 0 players first).

## Deploy (2026-12-06 12:33-12:38)
- Owner: "deploy alles, merge alles, geen review nodig". blowiek3008 was online; owner chose a 1 minute chat warning.
- Backup: node1 /root/server5-eventflow-backup-2026-12-06/ (old core, paintball, event jars, arenas, paintball config,
  DbsdwEvent folder). New jars from CI run 47642322543 (core, paintball, event only).
- Maps: `deploy.sh maanwoud --arena` (asymmetric) and `deploy.sh kristaldiep --arena` (flags, ctf-event).
- After start: 10 arenas, kristaldiep paintball:ctf-event, maanwoud paintball:event, Paintball logs
  "ctf-event 1-16 per team, first to 3, 15.0 min", no errors. The event plugin is `enabled: false` on server 5 (as
  before), so the vote, warm-up and screens only run once it is switched on (with test times for a rehearsal).

## Owner rejected the deployed maps (2026-12-06, after the deploy)
The owner saw the deployed Kristaldiep (and says the maps in general) and called them "super messy: random blocks in
random places, random boulders sticking out of paths". Screenshots at world 4014,-47,511 / 4028,-48,501 /
4025,-46,476 / 4134,-48,468: stepped patchwork heaps (stalagmite feet from a per-voxel palette), barrels half sunk
into rises, a patchwork crystal blob. Commit 6ef5293 (branch event-flow only, not deployed) starts the Kristaldiep
cleanup: formations one material, slim feet, level ground only, away from crates and leaves; stalactites only from
rock; gentler floors; clean crystals. Checks after it: LINT OK (path 98, step 16 warnings left), cover 71 %, flags
reachable, check_walk 0 traps / 0 stuck / 0 dark. The owner asked for a new session to clean the maps properly
(Kristaldiep and Maanwoud), treating every lint path/step warning as a fault.
