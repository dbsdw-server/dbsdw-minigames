# Paintball Opening Event (15 December 2026): Queue, Gate, Big Matches and Two Maps

Date: 2026-12-02. Status: approved by the owner on 2026-12-02 (Tuesday 14:00 kept: exams end on Monday 14 December).
Branch `paintball-event`, based on `queue-rework`. All times are Europe/Brussels.

## Why

The new survival (Folia, server 4) starts on Tuesday 15 December 2026. The owner wants the start to be an event: a big
8v8 paintball match is the opening, and survival opens for everyone when the first match is over. Players who like it
keep playing as long as enough people stay in the queue.

## Goals

1. At 13:00 the doors open. Whoever joins survival and logs in is sent straight to the minigame server.
2. The event queue opens at 13:00. The match starts at 14:00 with at least 16 players.
3. Not 16 at 14:00: the queue gets until 14:30. At 16 the match starts after a 2 minute warning. From 14:15 on 12 players
   (6v6) are enough for that first match. At 14:30 with fewer than 12, everyone in the queue is spread over small
   matches of about 3v3. (The 12 from 14:15: owner, 2026-12-02, after the approval.)
4. More than 16: the teams grow and everyone plays (21 players is 11v10), up to 16 per team.
5. Survival opens when the first match ends.
6. After that, rounds continue while 16 or more players are in the queue.
7. A place in the queue survives leaving to survival, logging out, a crash and a server restart.
8. Winners get 1000 survival money and losers 400, in every event match.
9. Two new, very large maps: a mystical forest and a cave complex.

## Non-goals

- No capture the flag, best-of series or bracket; one team deathmatch per round.
- No trophies or items as prizes.
- No general event framework. The plugin has one kind of event; the times and numbers are in its config.
- No change to how the normal queues, rooms and `/solo` work outside the event.

## Anti-goals (failure even if it "works")

- Survival stays shut because a match, the minigame server or the event plugin failed.
- Players bounce between the servers in a loop, or are kicked with "Connection throttled!".
- Someone plays survival before the opening.
- Someone loses their place in the queue without having pressed *Leave queue*.
- Event money is paid twice or lost.

## Constraints found

- Both servers have `connection-throttle: 4000` (one connection per IP per 4 s) and `max-joins-per-tick: 5`. Players on
  one shared network (a school) have one IP.
- Minigames: `max-players=40`, container 3.3 GB (1.6 GB used). Node1 has about 3 GB available. Old survival
  (`b69a7f63…`) holds about 7 GB that comes free when it stops.
- Travel to minigames needs Java 1.21.9 or newer and an AuthMe login; Bedrock cannot travel (`Eligibility`).
- Server 4 has Vault (VaultUnlocked), `white-list=true`, port 27111. The bridge config already has a `payouts` block.
- `CoreTravel.sendToSurvival` is the only voluntary way back (lobby bed and `/survival`). On shutdown
  `sendAllToSurvivalForShutdown` sends everyone back without asking.
- Paintball tdm: 2 to 8 per team, ends at 30 eliminations or 10 minutes. `TeamBalance` takes at most 12 players.
- Folia on survival: entity scheduler only, no console `fill` or `function`.
- Texts in English and Dutch, with a raised version in each messages file. Dialogs and item texts are rendered for the
  player with `messages.get(viewer, …)`.
- Live survival is not touched without the owner's go.

## Approaches considered

1. **Own event plugin with small hooks (picked by the owner).** New module `event/` on the minigame server; small hooks
   in MinigameCore; the gate in DbsdwBridge. Event bugs stay away from the normal games, and it can be reused or removed.
   Costs one more jar.
2. Inside MinigameCore's `QueueBook` and `MatchManager`: no extra jar, but it changes the code `queue-rework` changes,
   and a bug can hit every game on launch day.
3. Survival owns the queue: survives a minigames restart, but every click crosses servers. A saved file in 1 solves the
   restart too.

## The design

### 1. The day

| Time | Survival (server 4) | Minigames (server 5) |
|---|---|---|
| evening of 14/12 | old survival stops, cutover, gate CLOSED | event plugin waits |
| before 13:00 | joining shows "opens at 13:00 with paintball" | not reachable (needs a ticket) |
| 13:00 | gate EVENT: login, then transfer | queue open, join dialog |
| 14:00 | | 16 or more: big match. Fewer: wait |
| 14:15 | | 12 are enough for the first big match, broadcast |
| 14:30 | | fewer than 12: small matches with whoever is there |
| first match ends | gate OPEN, broadcast | way back opens, broadcast |
| 15:00 | gate OPEN at the latest | |

### 2. The gate on survival (DbsdwBridge)

States CLOSED, EVENT, OPEN, saved in the bridge's data folder, so a restart keeps the state.

- **CLOSED**: refused at login with a bilingual message with the opening time. `minigames.admin` and ops get in.
- **EVENT**: after the AuthMe login the player gets a short message and goes into the transfer line (section 4).
  Players who cannot travel (Bedrock, old client) and players still in the line wait at spawn: a boss bar with the status,
  no leaving the spawn box (moves and teleports out are cancelled), no block changes, damage or item pickup.
- **OPEN**: nothing is held. The `open-commands` list in the config runs once from the console (empty by default).
- CLOSED to EVENT happens at the configured time. EVENT to OPEN happens on the first of: the minigame server reports the
  first match over; 15:00 on survival's own clock, also when minigames is down; `/eventgate open` by staff.
- `/eventgate closed|event|open|status` for staff. The state never goes back by itself.
- Loop guard: a player who was transferred 3 times in 5 minutes waits at spawn with a *Go to paintball* button.
  When minigames is unreachable, everyone waits at spawn and the line retries every 20 s.

### 3. The event plugin (minigame server, module `event/`)

Pure, unit-tested rules (`EventClock`, `EventQueue`, `MatchPlan`) with Bukkit glue around them.

Phases: `BEFORE` → `SIGNUP` (13:00) → `WAITING` (14:00 without 16) → `PLAYING` → `BREAK` → `PLAYING` … → `ENDED`.

- **Who counts**: a queued player *counts* when online on minigames or on survival. Offline players keep their place.
- **Start at 14:00**: 16 or more count: start. Otherwise `WAITING`.
- **WAITING**: 16 count (12 from 14:15, only before the first match): 2 minute countdown, then start; below it at the
  end: back to waiting. At 14:30 with fewer than 12: small
  matches with everyone who counts. Fewer than 2 players: no match, survival opens, `ENDED`.
- **First match over** (the first to end, if several run): the event is *opened*, survival is told.
- **BREAK**: 5 minutes. Players of the last match are still queued. 16 or more count: next round on the other map.
  Fewer: `ENDED`, the queue is emptied and everyone in it is told.
- **32 or more count**: two big matches, one per map.
- **Not available at the start** (in a room or another match): skipped, place kept. From 5 minutes before a start, queued
  players cannot join another queue or room, and the normal paintball queue starts no matches, so arenas are free.
- **Small matches**: groups of 6, with the rest spread so nobody sits out: 2 to 8 players one match; 9 is 4+5; 10 is
  6+4; 11 is 6+5; 12 is 6+6; 13 is 6+7; 14 is 6+8; 15 is 6+4+5. They play on the existing tdm maps (Woudfront,
  Duinbasis, Moerasdorp), so at most 3 at once, which is enough for 15.
- **Saved** in `event.yml` on every change: phase, times, round, queue in order, opened or not. After a restart a round
  that was running is played again after a 3 minute countdown.
- Staff: `/event start|stop|status|add <player>|remove <player>`. `/event` for players opens the queue dialog.

### 4. Moving players without hitting the limits

One transfer line per server, used for the 13:00 rush and for later rounds:

- at least 5 s between two transfers from the same IP (the limit is 4 s), and 0.5 s between any two transfers;
- players see their position in the boss bar;
- before a round, queued players on survival get a notice with a *Leave queue* click, then transfer 2 minutes before the
  start. When one IP has so many of them that 5 s each does not fit, the line starts earlier: lead time is
  `max(120 s, 5 s x players on the busiest IP + 20 s)`;
- a player who is in combat, dead or not logged in is skipped and retried until the start;
- `connection-throttle` itself is not changed.

Minigames `max-players` goes from 40 to 60. Its container memory goes up after old survival has stopped (the owner
approves the amount then).

### 5. What players see

On arrival at minigames, not queued:

```
        PAINTBALL OPENING EVENT
 Start 14:00 - 11 of 16 players ready
 Survival opens after the first match.
 [ Join the queue ]   [ Look around ]
```

On arrival while queued, or with `/event`:

```
        YOU ARE IN THE QUEUE
 Next match in 12:40 - 18 players ready
 [ Leave queue ]   [ Back to survival ]
```

- *Back to survival* only appears once survival is open. Until then the lobby bed and `/survival` answer "opens after the
  first match".
- Going to survival keeps the place. On survival a queued player gets a chat notice on join ("you are still in the
  paintball queue") with a *Leave queue* click.
- Boss bar in the lobby: time to start and players ready. Broadcasts on both servers: queue open, 10, 5 and 2 minutes
  before the start, the extension to 14:30, result, survival open.
- Dialogs use the Paper dialog API as in `TutorialDialogs`, without pictures.

### 6. The big match (Paintball)

- New mode `paintball:event` (team deathmatch, 1 to 16 per team), not in the public queue and not in rooms.
- Goal: 8 eliminations per player on the bigger team (8v8 is 64, 15v15 is 120). Time limit 15 minutes.
- Power-ups: the number on the field scales with the number of players.
- Teams: ratings are read from `queue-rework` but not changed. Up to 12 players use `TeamBalance`; more use a snake draft
  on rating followed by swaps that bring the averages closer.

### 7. Money

- A player who is in the match at the end, after at least 60 s, gets 1000 (winner) or 400 (loser); a draw pays 700.
  Small event matches pay the same. The amounts are in the event config.
- Paid through the `queue-rework` payout ledger and `/payouts`. The normal public reward, the daily cap and the
  same-opponents rule do not apply to event matches. XP works as usual.

### 8. Between the servers

Signed requests (the `PayoutSignature` scheme and `serveSigned`) on the existing HTTP port:

- `GET /event`: phase, next start, opened or not, who is queued. Survival polls every 5 s.
- `POST /event/presence`: who is online on survival, with every poll. Older than 20 s counts as nobody.
- `POST /event/leave`: a player pressed *Leave queue* on survival.

Hooks in MinigameCore: a check in `CoreTravel.sendToSurvival` that can refuse with a message, adding a payout with a fixed
amount, a listener for "match over with these results", and blocking queues and rooms for a player. `MatchStarter`
starts the matches.

### 9. The maps

Built after the system, in code, with the `build-in-code` method and all its checks. Forest first, then caves. Both are
about 240 x 180 blocks, symmetric by 180° rotation, with at least 16 spawn points per team. The spawn is a wide open
zone across the team's side, not a closed base or separate rooms: players start spread out between the trees or
in a broad cavern mouth.

- **Mystical forest**: giant trees with walkways, a ruined moon temple as the centre, a druid circle, a glowing
  mushroom hollow, a crooked witch's tower, stone arches, mist-coloured light. Woudfront's quality as the base line.
- **Cave complex**: one large central cavern, a small waterway through it, stone and timber bridges, underpasses and
  overpasses, side caves, and a few hidden fast tunnels ("secret highways") that link the flanks. Lit well enough to see
  opponents.

They lie far from the other arenas (from x 4000). Previews go to the owner before they are placed.

## Testing

- Unit tests: phases and times (13:59, 14:00, 14:30), counting, group sizes for 2 to 15, 16, 21, 32, the transfer line
  with shared IPs, save and restore, payouts.
- With bots on servers 4 and 5 (0 players first): the 13:00 rush with 30 bots from one IP, 16 or more, fewer than 16,
  a minigames restart during the queue and during the first match, minigames down at 15:00, leaving on both servers.
- A rehearsal with the owner and staff on 12 or 13 December with shifted times.

## Order of work

1. `queue-rework` merged and deployed on both servers (agreed with that session).
2. System: event plugin, hooks, gate, texts, tests, bot checks.
3. Forest map, then cave map.
4. Rehearsal, then the cutover in the evening of 14 December with the owner.

## Before the day (checklist)

- Server 4's whitelist off once the gate is CLOSED; AuthMe's registrations and logins per IP high enough for a shared
  network (an earlier test found 10 registrations per IP); AdvancedAntiVPN does not block that network.
- `survival.host` and `port` in MinigameCore's config match survival's address after the swap: the new survival takes
  port 27110 (owner, 2026-12-02). Check with `/survival` from minigames.
- The announcement says: Java 1.21.9 or newer, Bedrock waits at spawn, survival opens after the first match.
- Delete rehearsal data before 15 December, on both servers: the event plugin's `event.yml` on minigames and
  `plugins/DbsdwBridge/event-gate.yml` on survival. Otherwise an old "opened" opens survival at 13:00.
- `event.enabled: true` on both servers only for the event; `event.enabled: false` in every other deploy.
- A short test with a fresh AuthMe registration and with a returning ticket login: both must end up in the line.
- AuthMe on survival, launch week only (owner, 2026-12-02): `maxRegPerIp` from 10 to 50, back to 10 after the week.
  `maxLoginPerIp` and `maxJoinPerIp` stay 20 (owner, 2026-12-02): with more than 20 players on one IP the next one is
  refused.
- Done on 2026-12-02: `connection-throttle` is 1000 on both servers (was 4000), `max-players` on minigames is 60 (was 40).
- No separate rehearsal date: the owner tests it with bots. Still not seen by a real client before that: dialogs, boss bars,
  Bedrock at spawn, cave brightness.

## Decided by the owner

The times, 16 players minimum, the extension and the small matches, instant transfer and no way back before the opening,
survival opening after the first match, continuing while enough players are queued, bigger teams, 1000 and 400, waiting
at spawn for Bedrock, closed with a message before 13:00, up to 30 players expected, approach 1, the two map themes.

## Builder's calls (the owner may change them)

The read of "transferred back to survival" as "to minigames"; 15:00 as the latest opening; 5 minute break; 16 as "enough
people" for a next round; the draw amount; the event money outside the daily cap; small matches pay the same; 8
eliminations per player and 15 minutes; alternating maps; ratings not changed; `max-players` 60; map size; that
`/serverstart` (the growing border) is not run at the opening, because the border is static.

## Left to the builder

Class names, the request formats, how paintball exposes the event mode without listing it in rooms, the spawn box
numbers on server 4, message wording, block palettes and the exact layout of the maps.
