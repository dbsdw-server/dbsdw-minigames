# Event flow: work in progress (2026-12-06)

Branch `event-flow` (worktree ../dbsdw-minigames-flow), from `paintball-event` with `maanwoud-asym` merged in.
Not pushed, not built: local Gradle gets OOM-killed, so push and let CI build when the next step compiles.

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

## Done (committed)
- Kristaldiep: `MODES = ["paintball:ctf-event"]`, flag podium per team (13.5, W+2, 89.5), lint OK, flags reachable,
  check_walk 0 traps / 0 dead ends / 0 dark.
- Paintball: mode `ctf-event` (Settings.eventCtf, config block `ctf-event`, name in messages), `isEvent` covers both
  event modes; event matches start with a 30 s frozen prelude explaining the mode (titles + chat, keys `prelude.*`),
  time limit counts after it; warm-up `match/Warmup` (free for all on a held arena, edge spawns, instant respawn,
  kills in a boss bar, streaks, keys `warmup.*`) with pure rules `rules/WarmupBoard` + test; registered as the core
  service `EventPlay` (also `toRange`). Messages version 18.
- Core: `EventPlay` API; `MatchStarter.hold/release` (MatchManager, `ArenaPool.reserve(name)` + test).

## Next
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
