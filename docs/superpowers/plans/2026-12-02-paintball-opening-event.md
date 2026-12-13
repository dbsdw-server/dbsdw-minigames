# Paintball Opening Event (system) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The event queue, the survival gate and the big paintball match for 15 December 2026.

**Architecture:** A new plugin module `event/` on the minigame server holds the queue and the event's clock as pure rules with Bukkit glue. MinigameCore offers it one service, `EventHooks`. DbsdwBridge gets the gate (CLOSED, EVENT, OPEN) and talks to the event plugin over signed HTTP.

**Tech Stack:** Java 25, Paper API 26.3 (Folia-safe in `bridge`), JUnit, existing `travel`, `lang` and `core` modules.

**Spec:** `docs/superpowers/specs/2026-12-02-paintball-opening-event-design.md`. The two maps get their own plans after this one.

## Global Constraints

- Work only in `/home/debian/projects/dbsdw-minigames-event` (branch `paintball-event`). Add exact paths, never `commit -a`. No push or deploy without asking busy sessions first.
- Pure rules have no Bukkit imports and are unit-tested. Time is always passed in as `Instant`.
- Bridge code runs on Folia: entity, global and async schedulers only.
- Every text in `messages_en.yml` and `messages_nl.yml`, same keys, and the file `version` raised in both. Dialog texts use `messages.get(player, …)`.
- Times: zone `Europe/Brussels`; signup 2026-12-15 13:00, start 14:00, deadline 14:30, latest opening 15:00. All in config.
- Numbers: 16 needed, 16 per team at most, warning 2 min, break 5 min, join lock 5 min before a start, 5 s per IP, 0.5 s between any two transfers, money 1000 / 400 / 700 (win / loss / draw) after at least 60 s.
- Signed requests use `PayoutSignature` and `serveSigned`; poll every 5 s; presence older than 20 s counts as nobody.
- Tests: `tools/javac-tests.sh <module>` with `EXTRA_MODULES` for the modules it depends on. Local Gradle gets OOM-killed; the real build is CI or node1.

## Review Focus

1. The minigame server starts late (13:20 or 14:10, after a crash): the event catches up to the right phase at once instead of waiting for a moment that has passed. (Task 4)
2. Survival restarts while the gate is EVENT or after it opened: the state is the same after the restart. (Task 6)
3. Minigames is down from 14:50 on: survival still opens at 15:00. (Task 6)
4. A player quits while waiting in the transfer line, or is put in it twice: one entry at most, and it is gone after the quit. (Task 1)
5. A queued player is offline at the start and comes back later: not in that match, still in the queue at the old place. (Task 4)

## Files

| Path | Responsibility |
|---|---|
| `travel/…/travel/TransferLine.java` | who may be transferred now, per IP and overall |
| `travel/…/travel/EventStatus.java`, `EventPresence.java` | the text lines both servers exchange |
| `core/…/core/api/EventHooks.java`, `MatchEnd.java` | what MinigameCore offers the event plugin |
| `core/…/core/event/EventHooksImpl.java` | its implementation |
| `core/…/core/rating/TeamBalance.java` | balancing above 12 players |
| `paintball/…/PaintballGame.java`, `config.yml` | mode `paintball:event` |
| `event/…/event/rules/` | `EventTimes`, `EventState`, `EventMachine`, `EventAction`, `MatchPlan` |
| `event/…/event/` | `EventPlugin`, `EventStore`, `EventDialogs`, `EventCommand`, `EventBar`, `EventMoney` |
| `bridge/…/bridge/gate/` | `GateState`, `GateRules`, `GateStore`, `EventGate`, `SpawnHold`, `EventPoller`, `EventGateCommand` |

---

### Task 1: Transfer line and wire format (`travel`)

**Files:** Create `travel/src/main/java/be/dbsdw/minigames/travel/{TransferLine,EventStatus,EventPresence}.java`; Test `travel/src/test/java/be/dbsdw/minigames/travel/{TransferLineTest,EventStatusTest,EventPresenceTest}.java`

**Interfaces:**
- Produces: `TransferLine(Duration perIp, Duration any)`; `boolean add(UUID player, String ip)` (false if already in it); `void remove(UUID player)`; `int position(UUID player)` (1-based, 0 if absent); `Optional<UUID> next(Instant now)` (takes out the first player whose IP is free); `static Duration lead(Map<String, Integer> playersPerIp)`.
- Produces: `record EventStatus(String phase, Instant nextStart, boolean willStart, boolean opened, int counting, int needed, List<UUID> queue)` with `String encode()` and `static Optional<EventStatus> decode(String text)`; `nextStart` may be null.
- Produces: `record EventPresence(List<UUID> online)` with `encode()` and `static EventPresence decode(String)`; bad lines are skipped.

- [ ] **Step 1: Failing tests** with these assertions:
  - two players on one IP: `next(t0)` gives the first, `next(t0+4.9s)` is empty, `next(t0+5s)` gives the second;
  - two players on two IPs: the second comes at `t0+0.5s`, not at `t0+0.4s`;
  - a blocked IP does not hold up a later player on another IP;
  - `add` twice returns `false` the second time and `position` stays 1; after `remove`, `next` is empty and `position` is 0 (Review Focus 4);
  - `lead(Map.of("a", 3))` is 120 s; `lead(Map.of("a", 30, "b", 1))` is 170 s; `lead(Map.of())` is 120 s;
  - `EventStatus` round trip with 0 and 2 queued players and a null `nextStart`; `decode("rubbish")` is empty.
- [ ] **Step 2:** `tools/javac-tests.sh travel` fails to compile (classes missing).
- [ ] **Step 3:** Implement the three classes.
- [ ] **Step 4:** `tools/javac-tests.sh travel` shows 0 failed.
- [ ] **Step 5:** Commit `Travel: transfer line and event status lines`.

### Task 2: What MinigameCore offers (`core`)

**Files:** Create `core/…/core/api/{EventHooks,MatchEnd}.java`, `core/…/core/event/EventHooksImpl.java`; Modify `MatchManager.java`, `RunningMatch.java`, `CoreTravel.java`, `RoomService.java`, `MinigameCorePlugin.java`, `StatsStore.java`, `rating/TeamBalance.java`; Test `core/…/rating/TeamBalanceTest.java`, `core/…/stats/StatsStoreLedgerTest.java`

**Interfaces:**
- Produces, registered in the `ServicesManager`:

```java
public interface EventHooks {
    /** Why the player may not go to survival now, or null. One gate at a time; null removes it. */
    void travelGate(Function<Player, Component> gate);
    /** Why the player may not join a public queue or room now, or null. */
    void playGate(Function<Player, Component> gate);
    /** Like MatchStarter.start; end is called once, on the main thread, however the match ends. */
    MatchStarter.Result start(ModeSpec mode, List<List<UUID>> teams, MatchEnd end);
    /** Two teams as even as possible by hidden rating; ratings are only read. */
    List<List<UUID>> balancedTeams(String gameId, List<UUID> players);
    /** Survival money outside the daily cap and the same-opponents rule. */
    CompletableFuture<Void> pay(UUID player, String name, long amount);
    /** PackHost#serveSigned with the ticket secret; false when there is no pack host or secret. */
    boolean serveSigned(String path, String method, Function<String, String> handler);
    void sendToSurvival(Player player);
}

@FunctionalInterface
public interface MatchEnd {
    /** winner is empty on a draw or abort; present are the players still in it at the end. */
    void ended(List<List<UUID>> teams, Set<UUID> present, OptionalInt winner, long seconds, boolean aborted);
}
```

- [ ] **Step 1: Failing tests:**
  - `TeamBalance.split` with 13, 16, 21 and 30 players: sizes `ceil(n/2)` and `floor(n/2)`, every player exactly once; with 16 players rated 800, 850, … 1550 the team averages differ by at most 25; 2 to 12 players still use the exact search;
  - ledger: a payout of 1000 recorded with `opponentsKey` `"event"` is in `unconfirmedPayouts`, and `payoutHistory(…).earnedToday()` for that player is 0.
- [ ] **Step 2:** `EXTRA_MODULES="travel lang" tools/javac-tests.sh core` fails on those.
- [ ] **Step 3:** Implement. `TeamBalance`: above 12, snake draft on rating, then swap pairs while a swap makes the difference smaller. `payoutHistory`: skip rows with `opponentsKey` `"event"` in the day sum. `pay` uses `recordPayout(…, "event", now)`.
- [ ] **Step 4:** Travel gate: checked at the start of `CoreTravel.sendToSurvival(Player)` only, not in the shutdown path. Play gate: checked in `MatchManager.toggle` before joining and where `RoomService` makes or joins a room. A gate that throws is logged and counts as "may".
- [ ] **Step 5:** `MatchEnd`: `RunningMatch` calls it once at the end and on abort. `MatchManager.shutdown` does not call it, so the saved event still has its round. With a `MatchEnd` there is no `PublicPlay`, so no rating change and no normal reward.
- [ ] **Step 6:** Tests show 0 failed. Commit `Core: hooks for the event plugin, balancing above 12 players`.

### Task 3: The event mode (`paintball`)

**Files:** Modify `PaintballGame.java`, `PaintballPlugin.java`, `match/PaintballMatch.java`, `rules/PowerupSettings.java`, `config.yml`, both messages files, `core/…/api/GameType.java`, `core/…/room/RoomService.java`; Test `paintball/…/rules/{ModeRulesTest,PowerupSettingsTest}.java`

**Interfaces:**
- Consumes: `ModeRules`, `GameType.publicQueue(ModeSpec)`.
- Produces: mode key `paintball:event`; `GameType.roomMode(ModeSpec)` (default `true`); `PowerupSettings.activeFor(int players)`.

- [ ] **Step 1: Failing tests:** event rules (1 to 16 per team, 8 per player, cap 128, 15 min): `winScoreFor(8)` is 64, `winScoreFor(15)` is 120, `winScoreFor(16)` is 128. `activeFor(6)` is 3, `activeFor(16)` is 6, `activeFor(30)` is 10 (`max-active` per 8 players, rounded down, never below `max-active`, at most 10).
- [ ] **Step 2:** `EXTRA_MODULES="travel lang core" tools/javac-tests.sh paintball` fails on those.
- [ ] **Step 3:** Add the `event:` block to `config.yml` (`min-per-team: 1`, `max-per-team: 16`, `win-eliminations-per-player: 8`, `win-eliminations: 128`, `time-limit-minutes: 15`) with the same defaults in code when the server's config lacks it. The mode plays as TDM, `publicQueue` is `false`, `roomMode` is `false`; rooms, `/solo` and the modes menu leave out modes with `roomMode` false.
- [ ] **Step 4:** Use `activeFor` for the event mode only. Tests show 0 failed.
- [ ] **Step 5:** Commit `Paintball: event mode for up to 16 per team`.

### Task 4: The event's rules (`event`, pure)

**Files:** Create `event/build.gradle.kts` (as `valvloer`'s, plus `:travel`, jar name `DbsdwEvent`), `event/src/main/java/be/dbsdw/minigames/event/rules/*.java`; Modify `settings.gradle.kts`, `tools/javac-tests.sh` only if the module list needs it; Test `event/src/test/java/be/dbsdw/minigames/event/rules/{MatchPlanTest,EventMachineTest}.java`

**Interfaces:**
- Produces:
  - `record EventTimes(Instant signup, Instant start, Instant deadline, Duration warning, Duration breakTime, int needed, int maxPerTeam)`;
  - `enum Phase { BEFORE, SIGNUP, WAITING, PLAYING, BREAK, ENDED }`;
  - `final class EventState`: `phase`, `nextStart` (nullable), `round`, `opened`, queue in order (`boolean join(UUID, String name)`, `boolean leave(UUID)`, `List<UUID> queue()`), `Map<String, Object> save()`, `static EventState load(Map<String, Object>)`;
  - `final class EventMachine(EventTimes, EventState)`: `List<EventAction> tick(Instant now, List<UUID> counting)`, `List<EventAction> matchOver(Instant now)` (per match), `List<EventAction> started(Instant now, int matches)` (after the starts; a failed start does not count), `List<EventAction> restored(Instant now)`, `List<EventAction> forceStart(Instant now, List<UUID> counting)`, `List<EventAction> stop()`;
  - `sealed interface EventAction` with `QueueOpened()`, `Reminder(int minutes)`, `Extended(Instant deadline)`, `Start(List<List<UUID>> groups, boolean big)`, `OpenSurvival()`, `BreakStarted(Instant nextStart)`, `Ended()`;
  - `MatchPlan.sizes(int players, int needed, int maxPerTeam)` returns `List<Integer>`.

- [ ] **Step 1: Failing `MatchPlanTest`:** sizes for 2..8 are one group of n; 9 `[5, 4]`, 10 `[6, 4]`, 11 `[6, 5]`, 12 `[6, 6]`, 13 `[7, 6]`, 14 `[8, 6]`, 15 `[6, 5, 4]`; 16 `[16]`, 21 `[21]`, 31 `[31]`, 32 `[16, 16]`, 45 `[23, 22]`; 0 and 1 give `[]`; above 64 only 64 are placed.
- [ ] **Step 2: Failing `EventMachineTest`:**
  - 12:59:59 stays BEFORE; 13:00 gives `QueueOpened` and SIGNUP;
  - 16 counting at 14:00 gives `Start(big)`; 15 counting gives `Extended(14:30)` and WAITING;
  - WAITING, 16 counting at 14:10:00 sets `nextStart` 14:12:00; 15 counting at 14:12 goes back to waiting; 16 gives `Start`;
  - WAITING at 14:29 with 16 counting still starts at 14:31 (a running warning may pass the deadline); at 14:30 with 9 counting and no warning running gives `Start(groups 5 and 4, small)`; with 1 counting gives `OpenSurvival` and `Ended`;
  - first `matchOver` gives `OpenSurvival` once; with three matches running, `BreakStarted(now + 5 min)` comes after the last one; a later round never gives `OpenSurvival` again;
  - BREAK over: 16 counting gives `Start`, 15 gives `Ended` with an empty queue;
  - a queued player who is not counting is in no group and is still in `queue()` at the same index (Review Focus 5);
  - first tick at 14:10 with 3 counting lands in WAITING; first tick at 14:40 with 10 counting gives `Start(small)` (Review Focus 1);
  - `restored` from PLAYING gives a `nextStart` 3 minutes later in the same round;
  - `save` then `load` gives the same queue order, names, phase, round and `opened`.
- [ ] **Step 3:** `EXTRA_MODULES="travel lang core" tools/javac-tests.sh event` fails to compile.
- [ ] **Step 4:** Implement. Reminders at 10, 5 and 2 minutes before `nextStart`, each once. Small groups are cut from the counting players in random order.
- [ ] **Step 5:** 0 failed. Commit `Event: queue, clock and match plan`.

### Task 5: The event plugin (`event`, glue)

**Files:** Create `event/…/event/{EventPlugin,EventStore,EventDialogs,EventCommand,EventBar,EventMoney}.java`, `event/src/main/resources/{plugin.yml,config.yml,messages_en.yml,messages_nl.yml}`; Test `event/…/event/{EventMoneyTest,EventStoreTest,MessagesParityTest}.java`

**Interfaces:**
- Consumes: `EventHooks`, `MatchEnd`, `EventMachine`, `EventStatus`, `EventPresence`, `LobbyService`, `MatchStarter.available`.
- Produces: HTTP `GET /event` (`EventStatus`), `POST /event/presence` (`EventPresence`, answers with the status), `POST /event/leave` (a UUID); commands `/event`, `/event start|stop|status|add|remove` (`minigames.admin`).

- [ ] **Step 1: Failing tests:** `EventMoney.amounts(teams, present, winner, seconds, aborted)` gives winner 1000, loser 400, draw 700 each; nobody for 59 s or an abort; a player not in `present` gets nothing. `EventStore` writes through a temp file and a move; a broken `event.yml` is renamed to `.broken` and the event starts fresh with a SEVERE log. Parity test as in `core`.
- [ ] **Step 2:** Implement `EventMoney` and `EventStore`; tests show 0 failed.
- [ ] **Step 3:** `EventPlugin`: ticks the machine once a second on the main thread, saves after every change. Counting: queued and (online here and `available`, or in a presence report of the last 20 s). At the start only players online here are placed; the rest keep their place. A group whose start is not `STARTED` is tried again every 10 s for 1 minute, then counts as over, so survival still opens. Big matches use `paintball:event`, small ones `paintball:tdm` sized to the group.
- [ ] **Step 4:** Gates: travel gate until `opened`; play gate for queued players from 5 minutes before `nextStart`, and for everyone on `paintball:tdm` in that time.
- [ ] **Step 5:** `EventDialogs` with the two dialogs of spec section 5 (same API use as `TutorialDialogs`, no picture), shown 2 s after a join and by `/event`. *Back to survival* only when `opened`. Boss bar for lobby players only, per viewer language.
- [ ] **Step 6:** Broadcasts for every `EventAction`. `Ended` tells the queue and empties it.
- [ ] **Step 7:** 0 failed. Commit `Event: plugin with dialogs, commands, money and status`.

### Task 6: The gate on survival (`bridge`)

**Files:** Create `bridge/…/bridge/gate/*.java` as in the Files table; Modify `BridgePlugin.java`, `BridgeTravel.java`, `config.yml`, both messages files; Test `bridge/…/bridge/gate/{GateRulesTest,GateStoreTest}.java`

**Interfaces:**
- Consumes: `TransferLine`, `EventStatus`, `EventPresence`, `PayoutSignature`, `BridgeTravel.sendToMinigames(Player)`, `BridgeTravel.eligible(Player)`.
- Produces: `enum GateState { CLOSED, EVENT, OPEN }`; `GateRules.next(GateState now, Instant time, Instant opensAt, Instant latest, Optional<EventStatus> status)`; `GateRules.mayTransfer(List<Instant> earlier, Instant now)`; `/eventgate closed|event|open|status` (`minigames.admin`).

- [ ] **Step 1: Failing tests:**
  - CLOSED at 12:59:59 stays, at 13:00 is EVENT;
  - EVENT with `opened` true is OPEN; EVENT at 14:59:59 with no status stays, at 15:00 with no status is OPEN (Review Focus 3);
  - CLOSED at 15:00 is OPEN; OPEN never changes, whatever the status;
  - 3 transfers in the last 5 minutes: `mayTransfer` is false; 2: true; 3 with the oldest 5 min 1 s ago: true;
  - `GateStore` round trip of state and "open commands done" (Review Focus 2); a missing file gives CLOSED when `event.enabled` is true and OPEN when false.
- [ ] **Step 2:** Implement the pure classes; `EXTRA_MODULES="travel lang" tools/javac-tests.sh bridge` shows 0 failed.
- [ ] **Step 3:** Config block `event:` with `enabled: false`, `url`, `opens-at`, `latest-opening`, `open-commands: []`, `spawn-box`. With `enabled: false` nothing of this task is active.
- [ ] **Step 4:** `EventGate`. CLOSED: refuse in the configuration phase with the text in the player's language, except ops and `minigames.admin` (checked on join when permissions are not known earlier). EVENT: 3 s after the AuthMe login, into the line; the line is worked off every 0.5 s on the async scheduler, each transfer on the player's own scheduler; minigames unreachable: retry every 20 s; `mayTransfer` false: a chat button *Go to paintball*. Players leave the line on quit.
- [ ] **Step 5:** `SpawnHold` in EVENT, for everyone not exempt: moves and teleports out of `spawn-box` cancelled, no block changes, damage, item pickup or portals; boss bar with the status, or the position in the line. Released for everyone on OPEN.
- [ ] **Step 6:** `EventPoller`: every 5 s `POST /event/presence`. In OPEN, when `willStart` is true, queued players on survival enter the line at `nextStart` minus `TransferLine.lead`; players in combat or dead are retried every 5 s until the start. On join, a queued player gets the notice with a *Leave queue* click (`POST /event/leave`).
- [ ] **Step 7:** On OPEN: broadcast, `open-commands` once. Commit `Bridge: event gate, spawn hold and queue notices`.

### Task 7: Checks on the servers

**Files:** Create `tools/e2e/event-check.md` (what was run, results), `docs/superpowers/notes/2026-12-XX-paintball-opening-event-results.md`; Modify `README.md` (module table, event section), `.github/workflows` only if jars are listed by name.

- [ ] **Step 1:** CI green on the branch (push after asking busy sessions). Jars from the artifacts.
- [ ] **Step 2:** `queue-rework` merged and deployed first (owner's go, its own deploy notes). Back up jars and configs on node1. Stop a server only when `list` shows 0 players.
- [ ] **Step 3:** With shifted times in both configs and bots, on servers 4 and 5:
  - 30 bots join survival from one IP: no "Connection throttled!" in either log, all on minigames;
  - 16 counting: the big match starts, ends, survival opens, each bot's money is paid once;
  - 9 counting at the deadline: two small matches;
  - minigames stopped during the queue, and during the first match: queue order the same after the restart, no bouncing;
  - minigames stopped until `latest-opening`: survival opens;
  - a queued bot on survival is moved before round 2; another leaves the queue from survival and is not moved.
- [ ] **Step 4:** Without the maps the big match needs an arena: for this check only, add `paintball:event` to `moerasdorp.yml`, and remove it after.
- [ ] **Step 5:** Put the real times back with `event.enabled: false` on survival until the cutover. Write the results note, update the README, commit.

## Spec coverage

Gate: 6. Queue, phases, groups: 4, 5. Moving players: 1, 6. Dialogs and notices: 5, 6. Big match: 2, 3. Money: 2, 5. Between the servers: 1, 2, 5, 6. Testing: every task and 7. Maps, rehearsal and cutover: outside this plan.
