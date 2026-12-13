# Paintball Queue Rework Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** One public paintball queue per mode that aims for 3v3, starts within 2 minutes, balances teams by a hidden rating, and pays survival money that survival's bridge collects.

**Architecture:** Pure rules in core (`queue/QueueBook` timing, `rating/*`, `reward/*`, `travel/PayoutSignature`) with unit tests; Bukkit glue in `match/MatchManager`, `match/RunningMatch` and a new `match/PublicPlay`. Ratings and payouts live in new tables of the existing SQLite stats database (`StatsStore`). The minigame server serves signed `/payouts` endpoints on the existing `PackHost`; the bridge on survival polls them and pays through Vault.

**Tech Stack:** Java 25, Paper API (Folia-safe schedulers), SQLite (xerial), JUnit 5, Vault API (bridge only).

**Spec:** `docs/superpowers/specs/2026-12-01-paintball-queue-rework-design.md`

## Global Constraints

- Every new player-facing text has an `en` and an `nl` key; raise `version:` in each changed `messages_en.yml` and `messages_nl.yml`.
- The rating is never shown to players: not in `/stats`, leaderboards, Plan, placeholders or any message. Only `/mg rating <player>` (permission `minigames.admin`).
- Rooms (`/room`) and `/solo` matches: no rating read or written, no money, own team sizes as today.
- Values: target 3 per team, minimum 1 per team, notice at 60 s, max wait 120 s; rating start 1000, K 32 (64 for a player's first 10 matches); balance bonus 150 per extra player; money `25 x players` for a win, loss share 1/3 (rounded), draw share 1/2, daily cap 3000 (day = Europe/Brussels calendar day), repeat window 60 min: 1st and 2nd match against the same opponents full, 3rd half, 4th+ nothing; a match counts only when not practice, not paused, at least 60 s (`XpRules.minSeconds`), no bots.
- `/payouts` requests are refused (HTTP 403) unless signed with the shared `ticket-secret` and the timestamp is within 60 s.
- Work in worktree `../dbsdw-minigames-queue`, branch `queue-rework`. `git add` exact paths only, never `commit -a`.
- Tests without Gradle: `tools/javac-tests.sh <module>` (core needs `EXTRA_MODULES="travel lang"`). Gradle only on CI or node1 (local Gradle gets OOM-killed).

## Review Focus

1. A queued player leaves (goes to a room, to survival, disconnects) and was the longest waiter: the wait clock moves to the next longest waiter, not reset to zero and not kept on the gone player. Test in Task 2.
2. A start falls through (`requeueFront`) because someone went offline: the requeued players keep their original join times, so they do not wait another 2 minutes. Test in Task 2.
3. Survival restarts after paying but before confirming: on restart it must not pay the same ids again. Test in Task 9.
4. A travel cookie from survival still carries an old key like `paintball:tdm:2v2`: the player lands in `paintball:tdm`. Test in Task 3.
5. A player leaves a public match before the end: no money, and the rating counts it as a loss for that player (their team's side of the update). Test in Task 4 (rating) and Task 7 (`PublicPlay` input building).

---

### Task 1: Public queue rules in the game API

**Files:**
- Create: `core/src/main/java/be/dbsdw/minigames/core/api/PublicQueueRules.java`
- Modify: `core/src/main/java/be/dbsdw/minigames/core/api/GameType.java` (after `publicQueue`, line ~59)
- Test: `core/src/test/java/be/dbsdw/minigames/core/api/PublicQueueRulesTest.java`

**Interfaces:**
- Produces: `record PublicQueueRules(int minPerTeam, int targetPerTeam, int noticeSeconds, int maxWaitSeconds)` with `ModeSpec apply(ModeSpec mode)` (same gameId/id/names/teams/features, min/max per team from the rules). Compact constructor throws `IllegalArgumentException` unless `1 <= minPerTeam <= targetPerTeam` and `0 < noticeSeconds < maxWaitSeconds`. `static PublicQueueRules paintballDefaults()` = `(1, 3, 60, 120)`.
- Produces: `GameType#publicQueueRules(ModeSpec mode)` returning `Optional<PublicQueueRules>`, default `Optional.empty()`. Javadoc: present = one queue per mode with these rules, `queueSizes` ignored.

- [ ] **Step 1: Write the failing test**

```java
@Test void applyKeepsModeButSetsTeamLimits() {
    ModeSpec tdm = new ModeSpec("paintball", "tdm", "TDM", 2, 2, 8, Set.of());
    ModeSpec pub = PublicQueueRules.paintballDefaults().apply(tdm);
    assertEquals("paintball:tdm", pub.key());
    assertEquals(2, pub.startMinimum());
    assertEquals(6, pub.maximum());
}
@Test void rejectsNoticeAfterMaxWait() {
    assertThrows(IllegalArgumentException.class, () -> new PublicQueueRules(1, 3, 120, 60));
}
```

- [ ] **Step 2: Run, expect compile failure** — `EXTRA_MODULES="travel lang" tools/javac-tests.sh core` → FAIL "cannot find symbol PublicQueueRules".
- [ ] **Step 3: Implement the record and the `GameType` default.**
- [ ] **Step 4: Run, expect PASS** (same command; all core tests green).
- [ ] **Step 5: Commit** — `git add` the three files; message "Core: public queue rules in the game API".

### Task 2: QueueBook wait clock

**Files:**
- Modify: `core/src/main/java/be/dbsdw/minigames/core/queue/QueueBook.java`
- Modify: `core/src/main/java/be/dbsdw/minigames/core/queue/QueueEvent.java`
- Test: `core/src/test/java/be/dbsdw/minigames/core/queue/QueueBookTest.java` (add tests; keep existing ones passing)

**Interfaces:**
- Consumes: `PublicQueueRules` (Task 1).
- Produces: `QueueBook#addQueue(String key, ModeSpec mode, PublicQueueRules rules)` (the mode passed in is already `rules.apply(...)`); existing `addQueue(key, mode)` unchanged (no wait clock).
- Produces: `QueueEvent.WaitNotice(String mode, List<UUID> queued, int secondsLeft)` (once per clock, at `noticeSeconds`) and `QueueEvent.NeedOneMore(String mode, UUID player)` (once, when the clock passes `maxWaitSeconds` with exactly 1 queued).
- Produces: `QueueBook#waitedSeconds(String key)` → `OptionalInt` (empty for queues without rules or empty queues), for the bars.

Behaviour (queues with rules only):
- `ModeQueue` keeps `LinkedHashMap<UUID, Long> joined` (book tick count at join) instead of a bare set; the book counts ticks in a `long now`. Wait clock = `now - min(joined)`.
- No arena reserved: start the countdown (reserve arena) when `size >= mode.maximum()` (full countdown) **or** (`size >= mode.startMinimum()` and clock `>= maxWaitSeconds`) (normal countdown). Below `maximum` and before the clock runs out: no countdown.
- Countdown running and size drops below `startMinimum()`: cancel as today; clock keeps running (join times untouched).
- `requeueFront(key, players)` keeps each player's previous join time when the book still knows it (store the times of players handed out in `Start` until the next `requeueFront` or 30 s, or simply pass times along: `requeueFront` puts them back with join time `now - maxWaitSeconds*20` so they start right away; pick the latter, it is simpler and matches the intent).
- `toggle`/`remove` drop the player's join time; the clock follows automatically.

- [ ] **Step 1: Write failing tests** (book with `new QueueTimings(15, 10)`, rules `(1, 3, 60, 120)`, `tick(n)` helper looping `book.tick()`):

```java
@Test void twoPlayersWaitForTheClock()      { join(a, b); assertNoCountdown(ticks(119 * 20)); assertCountdownStarted(ticks(20), 15); }
@Test void sixPlayersStartAtOnce()         { join(a, b, c, d, e, f); assertCountdownStarted(ticks(1), 10); }
@Test void noticeOnceAtSixtySeconds()      { join(a); var ev = ticks(60 * 20); assertEquals(1, count(ev, WaitNotice.class)); assertEquals(60, only(ev, WaitNotice.class).secondsLeft()); assertEquals(0, count(ticks(60 * 20), WaitNotice.class) ); }
@Test void lonePlayerIsToldOnceAndSecondStartsIt() { join(a); assertEquals(1, count(ticks(121 * 20), NeedOneMore.class)); join(b); assertCountdownStarted(ticks(1), 15); }
@Test void clockMovesToNextLongestWaiter() { join(a); ticks(100 * 20); join(b); ticks(10 * 20); join(c); book.remove(a); assertEquals(10, book.waitedSeconds(KEY).getAsInt()); }
@Test void requeuedPlayersDoNotWaitAgain() { join(a, b); var start = startAfter(ticks(135 * 20)); book.requeueFront(KEY, start.players()); assertCountdownStarted(ticks(1), 15); }
@Test void countdownCancelledKeepsClock()  { join(a, b); ticks(121 * 20); book.remove(b); assertTrue(has(ticks(1), CountdownCancelled.class)); join(b); assertCountdownStarted(ticks(1), 15); }
```

- [ ] **Step 2: Run, expect FAIL** (missing `addQueue(…, rules)`, events).
- [ ] **Step 3: Implement** as described; queues without rules behave byte-for-byte as before (existing tests prove it).
- [ ] **Step 4: Run, expect PASS** (new and old `QueueBookTest`).
- [ ] **Step 5: Commit** — "Queue: wait clock for public queues (notice at 60 s, start at 120 s)".

### Task 3: One queue per mode in MatchManager, old keys mapped

**Files:**
- Modify: `core/src/main/java/be/dbsdw/minigames/core/match/MatchManager.java` (`addQueues` ~122, `handle` ~212, `queueBars` ~182)
- Modify: `core/src/main/java/be/dbsdw/minigames/core/queue/QueueSizes.java` (add `baseKey`)
- Modify: `core/src/main/java/be/dbsdw/minigames/core/travel/QueueArrival.java` (map the cookie key)
- Modify: `core/src/main/resources/messages_en.yml`, `messages_nl.yml`
- Test: `core/src/test/java/be/dbsdw/minigames/core/queue/QueueSizesTest.java`

**Interfaces:**
- Consumes: `GameType#publicQueueRules`, `QueueBook#addQueue(key, mode, rules)`, `WaitNotice`, `NeedOneMore`, `waitedSeconds`.
- Produces: `QueueSizes.baseKey(String key)` → the `game:mode` part of any queue key (`"paintball:tdm:2v2"` → `"paintball:tdm"`, `"paintball:tdm"` unchanged).

- [ ] **Step 1: Failing test** — `assertEquals("paintball:tdm", QueueSizes.baseKey("paintball:tdm:2v2")); assertEquals("paintball:tdm", QueueSizes.baseKey("paintball:tdm")); assertEquals("chess:std", QueueSizes.baseKey("chess:std:1v1v1"));`
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement** `baseKey`; in `QueueArrival`, when the cookie key is not a known queue (`queues.keys()`), try `baseKey(key)` before dropping it. In `addQueues`, when `game.publicQueueRules(mode)` is present, call `queues.addQueue(mode.key(), rules.apply(mode), rules)` and skip `queueSizes`. In `handle`: `WaitNotice` → `tell(queued, messages.get("queue.wait-notice", count, seconds))`; `NeedOneMore` → tell that player `queue.need-one-more`. Queue boss/action bar: when `waitedSeconds` is present and no countdown, show `queue.bar-waiting` with `<queued>/<max>` and seconds left until 120.
- [ ] **Step 4: Messages** (both files, raise `version`):
  - `queue.wait-notice`: en "<queued> player(s) in the queue. The match starts in about <seconds> seconds with whoever is here." / nl "<queued> speler(s) in de queue. Over ongeveer <seconds> seconden start de match met wie er is."
  - `queue.need-one-more`: en "Waiting for one more player; the match starts as soon as someone joins." / nl "We wachten op nog één speler; de match start zodra iemand erbij komt."
  - `queue.bar-waiting`: en "<queued>/<max> players · starts within <seconds>s" / nl "<queued>/<max> spelers · start binnen <seconds>s"
- [ ] **Step 5: Run tests, expect PASS; commit** — "Queue: one public queue per mode for games with public queue rules".

### Task 4: Hidden rating (pure)

**Files:**
- Create: `core/src/main/java/be/dbsdw/minigames/core/rating/Rating.java`
- Create: `core/src/main/java/be/dbsdw/minigames/core/rating/RatingMath.java`
- Create: `core/src/main/java/be/dbsdw/minigames/core/rating/TeamBalance.java`
- Test: `core/src/test/java/be/dbsdw/minigames/core/rating/RatingMathTest.java`, `TeamBalanceTest.java`

**Interfaces:**
- Produces: `record Rating(double value, int matches)` with `static final Rating START = new Rating(1000, 0)`.
- Produces: `RatingMath.update(List<List<Rating>> teams, OptionalInt winner)` → `List<List<Rating>>` same shape. Team strength = average value; two teams only (throw otherwise). Expected `E_a = 1 / (1 + 10^((S_b - S_a) / 400))`; score 1/0.5/0; each player `value + K * (score - E)`, K = 64 if `matches < 10` else 32; `matches + 1`.
- Produces: `TeamBalance.split(List<UUID> players, Map<UUID, Double> ratings, double extraPlayerBonus, RandomGenerator rnd)` → `List<List<UUID>>` of two teams, sizes `ceil(n/2)` (team 0) and `floor(n/2)`. Strength = average + `extraPlayerBonus * (size - otherSize)`. Try all splits, take minimal `|S0 - S1|`, random pick among ties (within 1e-9). Missing rating = 1000. `n` 2..6 (throw outside 2..12 to keep it bounded).

- [ ] **Step 1: Failing tests**

```java
@Test void equalTeamsWinnerGainsSixteen() {
    var out = RatingMath.update(List.of(List.of(r(1000, 20)), List.of(r(1000, 20))), OptionalInt.of(0));
    assertEquals(1016, out.get(0).get(0).value(), 1e-9); assertEquals(984, out.get(1).get(0).value(), 1e-9);
}
@Test void newPlayerMovesDouble() { /* matches 0 → winner +32 */ }
@Test void drawBetweenEqualsChangesNothing() { /* OptionalInt.empty() → values 1000 */ }
@Test void balanceFourPlayers() { // 1400,1200,1000,800 → {1400,800} vs {1200,1000}
    assertEquals(Set.of(set(p1400, p800), set(p1200, p1000)), asSets(TeamBalance.split(four, ratings, 150, new Random(1))));
}
@Test void threePlayersPutBestAlone() { // 1300,1000,900 → {1300} alone? sizes 2v1: team0 has 2; best player in team1 alone
    var t = TeamBalance.split(List.of(a, b, c), Map.of(a, 1300.0, b, 1000.0, c, 900.0), 150, new Random(1));
    assertEquals(List.of(a), t.get(1));
}
@Test void sixPlayersSplitThreeThree() { assertEquals(3, split6.get(0).size()); assertEquals(3, split6.get(1).size()); }
@Test void twoPlayersOneEach() { /* sizes 1,1 */ }
```

- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement** the three classes (bitmask enumeration over `n` players for the split).
- [ ] **Step 4: Run, expect PASS.**
- [ ] **Step 5: Commit** — "Rating: hidden Elo-style rating and rating-balanced team split".

### Task 5: Reward rules (pure)

**Files:**
- Create: `core/src/main/java/be/dbsdw/minigames/core/reward/RewardRules.java`
- Test: `core/src/test/java/be/dbsdw/minigames/core/reward/RewardRulesTest.java`

**Interfaces:**
- Consumes: `XpRules.Result` (WIN, DRAW, LOSS).
- Produces: `record RewardRules(int perPlayer, double lossShare, double drawShare, long dailyCap, int repeatWindowMinutes)`, `static RewardRules defaults()` = `(25, 1.0/3, 0.5, 3000, 60)`.
  - `long base(XpRules.Result result, int playersInMatch)`: win `perPlayer * players`; loss `Math.round(win * lossShare)`; draw `Math.round(win * drawShare)`.
  - `long amount(XpRules.Result result, int playersInMatch, int earlierSameOpponents, long earnedToday)`: base; `earlierSameOpponents` 0 or 1 → full, 2 → half (`Math.round`), 3+ → 0; then `min(that, max(0, dailyCap - earnedToday))`.
  - `static String opponentsKey(Collection<UUID> opponents)`: sorted UUID strings joined by `,`.

- [ ] **Step 1: Failing tests** — `base(WIN, 2) == 50`, `base(LOSS, 2) == 17`, `base(WIN, 6) == 150`, `base(LOSS, 6) == 50`, `base(DRAW, 6) == 75`, `base(WIN, 5) == 125`; `amount(WIN, 2, 1, 0) == 50`, `amount(WIN, 2, 2, 0) == 25`, `amount(WIN, 2, 3, 0) == 0`; `amount(WIN, 6, 0, 2900) == 100`; `amount(WIN, 6, 0, 3000) == 0`; `opponentsKey` is order-independent.
- [ ] **Step 2: Run, expect FAIL. Step 3: implement. Step 4: run, expect PASS.**
- [ ] **Step 5: Commit** — "Reward: survival money rules with repeat-opponent and daily limits".

### Task 6: Ratings and payout ledger in the stats database

**Files:**
- Modify: `core/src/main/java/be/dbsdw/minigames/core/stats/StatsStore.java` (tables in `open`, new methods)
- Create: `core/src/main/java/be/dbsdw/minigames/core/reward/Payout.java`
- Test: `core/src/test/java/be/dbsdw/minigames/core/stats/StatsStoreLedgerTest.java` (opens a temp-file SQLite; the xerial jar must be on the test classpath — add it to `tools/javac-tests.sh` fetch list if missing)

**Interfaces:**
- Produces tables: `ratings (uuid TEXT, game TEXT, value REAL, matches INTEGER, PRIMARY KEY (uuid, game))`; `payouts (id INTEGER PRIMARY KEY AUTOINCREMENT, uuid TEXT, name TEXT, game TEXT, amount INTEGER, opponents TEXT, created INTEGER, confirmed INTEGER NOT NULL DEFAULT 0)`, index on `(uuid, created)`.
- Produces: `record Payout(long id, UUID player, String name, String game, long amount)`.
- Produces on `StatsStore` (all async on the existing `db` executor, returning `CompletableFuture`):
  - `ratings(String game, Collection<UUID> ids)` → `Map<UUID, Rating>` (missing ids absent).
  - `saveRatings(String game, Map<UUID, Rating> ratings)` → `Void`.
  - `recordPayout(UUID id, String name, String game, long amount, String opponentsKey, long createdMillis)` → `Void`. Amount 0 is still recorded (it counts for the repeat rule) but never served.
  - `payoutHistory(UUID id, String opponentsKey, long windowStartMillis, long dayStartMillis)` → `record History(int sameOpponents, long earnedToday)`.
  - `unconfirmedPayouts(int limit)` → `List<Payout>` with `amount > 0`, oldest first.
  - `confirmPayouts(Collection<Long> ids)` → `Integer` (rows changed; confirming twice changes 0).
- Ratings are never added to `stats`/`top`/`profile`.

- [ ] **Step 1: Failing tests** — save then read ratings; record three payouts for the same opponents in the window → `sameOpponents == 3`; one outside the window → not counted; `earnedToday` sums only since `dayStart`; `unconfirmedPayouts` excludes amount 0 and confirmed; `confirmPayouts` twice → second returns 0.
- [ ] **Step 2: FAIL. Step 3: implement. Step 4: PASS.**
- [ ] **Step 5: Commit** — "Stats: hidden ratings and payout ledger tables".

### Task 7: PublicPlay: balanced start, rating update, money after a match

**Files:**
- Create: `core/src/main/java/be/dbsdw/minigames/core/match/PublicPlay.java`
- Create: `core/src/main/java/be/dbsdw/minigames/core/match/PublicResult.java` (pure input builder)
- Modify: `core/src/main/java/be/dbsdw/minigames/core/match/MatchManager.java` (`start` ~243, `open` ~266)
- Modify: `core/src/main/java/be/dbsdw/minigames/core/match/RunningMatch.java` (constructor, `finish` ~224)
- Modify: `core/src/main/java/be/dbsdw/minigames/core/api/GameType.java` (add `rewardRules`)
- Modify: `core/src/main/java/be/dbsdw/minigames/core/MinigameCorePlugin.java` (create `PublicPlay`, load ratings on join)
- Modify: `core/src/main/resources/messages_en.yml`, `messages_nl.yml`
- Test: `core/src/test/java/be/dbsdw/minigames/core/match/PublicResultTest.java`

**Interfaces:**
- Consumes: `TeamBalance`, `RatingMath`, `Rating`, `RewardRules`, `StatsStore` methods of Task 6, `PublicQueueRules`.
- Produces: `GameType#rewardRules()` → `Optional<RewardRules>`, default empty (no money).
- Produces: `PublicResult.of(List<List<UUID>> startTeams, Set<UUID> presentAtEnd, OptionalInt winner)` → `record PublicResult(List<List<UUID>> teams, Map<UUID, XpRules.Result> paid, OptionalInt winner)`: `teams` = start rosters (leavers stay in for the rating), `paid` = only players present at the end, their result.
- Produces: `PublicPlay` with
  - `void cache(UUID id)` / `void forget(UUID id)` (join/quit: load/drop the player's ratings for every game with public queue rules into a `ConcurrentHashMap`);
  - `List<List<UUID>> teams(String gameId, List<UUID> players)` → `TeamBalance.split(players, cached values, 150, rnd)`;
  - `void finished(GameType game, ModeSpec mode, PublicResult result, Map<UUID, String> names, long seconds, boolean withBots, BiConsumer<UUID, Component> tell)`: returns early if `seconds < XpRules.minSeconds` or `withBots`; updates ratings (`RatingMath.update` over start rosters, writes cache + `saveRatings`); for each paid player when `game.rewardRules()` is present: `payoutHistory` → `amount` → `recordPayout` → tell `reward.earned` (or `reward.reduced` when the repeat rule cut it, `reward.cap` when the cap did; nothing when amount 0 and no cut applied).
- `RunningMatch` gets a nullable `PublicPlay publicPlay` constructor parameter and keeps `List<List<UUID>> startTeams`; in `finish`, after `awardXp` and only when `publicPlay != null && !outcome.practice() && !outcome.paused()`, calls `publicPlay.finished(...)`. `MatchManager.open` passes `publicPlay` only from `start(...)` for queues whose game has public queue rules (never for rooms/solo); `start` uses `publicPlay.teams(...)` instead of `TeamSplit.split` for those queues.
- Day start: midnight `Europe/Brussels` of today; window start: now − 60 min.

- [ ] **Step 1: Failing test** — `PublicResult.of([[a,b],[c]], {a,c}, OptionalInt.of(0))`: `teams` keeps `b`; `paid == {a: WIN, c: LOSS}`; draw → both `DRAW`.
- [ ] **Step 2: FAIL. Step 3: implement `PublicResult`, then the glue.** Hook `PublicPlay.cache/forget` in the core's join/quit listener next to `progress.load/unload`.
- [ ] **Step 4: Messages** (both files, raise `version`):
  - `reward.earned`: en "<green>+<amount> survival money</green> <gray>(paid on survival)</gray>" / nl "<green>+<amount> survival-geld</green> <gray>(uitbetaald op survival)</gray>"
  - `reward.reduced`: en "<yellow>+<amount> survival money: same opponents again, reduced reward.</yellow>" / nl "<yellow>+<amount> survival-geld: weer dezelfde tegenstanders, minder beloning.</yellow>"
  - `reward.cap`: en "<yellow>+<amount> survival money: daily limit reached.</yellow>" / nl "<yellow>+<amount> survival-geld: daglimiet bereikt.</yellow>"
- [ ] **Step 5: Run core tests, expect PASS; compile check of the whole module (the javac script compiles main sources too); commit** — "Public matches: rating-balanced teams, rating update and survival money".

### Task 8: Signed payout endpoints

**Files:**
- Create: `travel/src/main/java/be/dbsdw/minigames/travel/PayoutSignature.java`
- Create: `travel/src/main/java/be/dbsdw/minigames/travel/PayoutLines.java`
- Modify: `core/src/main/java/be/dbsdw/minigames/core/pack/PackHost.java` (add `serveSigned`)
- Modify: `core/src/main/java/be/dbsdw/minigames/core/MinigameCorePlugin.java` (~135: register `/payouts`, `/payouts/confirm`)
- Test: `travel/src/test/java/be/dbsdw/minigames/travel/PayoutSignatureTest.java`, `PayoutLinesTest.java`

**Interfaces:**
- Produces: `PayoutSignature(byte[] secret)`: `String sign(String method, String path, long epochSeconds, String body)` = base64url(HMAC-SHA256 over `method + "\n" + path + "\n" + epochSeconds + "\n" + body`); `boolean verify(String method, String path, long epochSeconds, String body, String signature, long nowSeconds)` = constant-time compare (`MessageDigest.isEqual`) and `|now - epochSeconds| <= 60`. Headers: `X-Dbsdw-Time`, `X-Dbsdw-Signature`.
- Produces: `PayoutLines.encode(List<Line>)` / `decode(String)` with `record Line(long id, UUID player, String name, long amount)`, one `id\tuuid\tname\tamount` per line, bad lines skipped; `encodeIds(Collection<Long>)` / `decodeIds(String)` one id per line.
- Produces: `PackHost#serveSigned(String path, String method, PayoutSignature signature, Function<String, String> handler)` — reads the body (max 64 KiB), 403 on a bad/missing signature or method, else 200 with `handler.apply(body)`.
- `GET /payouts` → `PayoutLines.encode` of `unconfirmedPayouts(200)` (`.get(5, SECONDS)` on the HTTP thread). `POST /payouts/confirm` body = ids → `confirmPayouts`, response = rows changed.

- [ ] **Step 1: Failing tests** — sign/verify round trip; tampered body fails; time 61 s off fails; other secret fails; lines round trip with a name containing no tab; garbage line skipped.
- [ ] **Step 2: FAIL (`tools/javac-tests.sh travel`). Step 3: implement. Step 4: PASS (travel, then core with `EXTRA_MODULES="travel lang"`).**
- [ ] **Step 5: Commit** — "Payouts: signed /payouts endpoints on the minigame server".

### Task 9: Bridge pays through Vault

**Files:**
- Modify: `settings.gradle.kts` (exclusiveContent jitpack, `includeGroup("com.github.MilkBowl")`)
- Modify: `gradle/libs.versions.toml` (`vault = { module = "com.github.MilkBowl:VaultAPI", version = "1.7.1" }`)
- Modify: `bridge/build.gradle.kts` (`compileOnly(libs.vault) { isTransitive = false }`)
- Create: `bridge/src/main/java/be/dbsdw/minigames/bridge/PaidIds.java` (pure)
- Create: `bridge/src/main/java/be/dbsdw/minigames/bridge/PayoutPoller.java`
- Modify: `bridge/src/main/java/be/dbsdw/minigames/bridge/BridgePlugin.java`, `bridge/src/main/resources/config.yml`, `plugin.yml` (`softdepend` add `Vault`), bridge `messages_en.yml` / `messages_nl.yml`
- Test: `bridge/src/test/java/be/dbsdw/minigames/bridge/PaidIdsTest.java`

**Interfaces:**
- Consumes: `PayoutSignature`, `PayoutLines` (Task 8; the bridge bundles `:travel`).
- Produces: `PaidIds(Path file)`: `boolean contains(long id)`, `void addAll(Collection<Long> ids)` (append + `FileChannel.force(true)` before returning), `void forget(Collection<Long> ids)` (rewrite without them, after a confirm succeeded). Loads the file on construction; missing file = empty.
- `PayoutPoller.start(plugin, config, signature, messages)`: if `payouts.url` empty or Vault economy missing → log once and do nothing. Every `payouts.poll-seconds` (30) on the async scheduler: signed GET; for each line not in `PaidIds`: `economy.depositPlayer(Bukkit.getOfflinePlayer(uuid), amount)` on the global region scheduler (wait for it), on success add to a `paid` list; `PaidIds.addAll(paid ∪ already-known ids from this response)`; signed POST confirm with all those ids; on 200 `PaidIds.forget(ids)`. Online players get `bridge.reward-paid` on their own scheduler.
- Config: `payouts.url` (e.g. `"http://<minigames-host>:25600"`, empty = off), `payouts.poll-seconds: 30`.
- Message `bridge.reward-paid`: en "<green>You received <amount> from the minigames.</green>" / nl "<green>Je hebt <amount> ontvangen van de minigames.</green>" (raise versions).

- [ ] **Step 1: Failing tests** — `PaidIds`: add, reload from the same file → `contains` true (restart safety); `forget` then reload → false; missing file → empty.
- [ ] **Step 2: FAIL (`tools/javac-tests.sh bridge`, EXTRA_MODULES="travel lang"). Step 3: implement `PaidIds` and the poller. Step 4: PASS.**
- [ ] **Step 5: Commit** — "Bridge: collect minigame payouts and pay them through Vault".

### Task 10: Paintball switch-over and staff rating command

**Files:**
- Modify: `paintball/src/main/java/be/dbsdw/minigames/paintball/PaintballGame.java` (`queueSizes` ~178 → return `List.of()`; remove `tdmQueueSizes`; add `publicQueueRules` → `Optional.of(PublicQueueRules.paintballDefaults())` for every mode; add `rewardRules` from config)
- Modify: `paintball/src/main/java/be/dbsdw/minigames/paintball/PaintballPlugin.java` (~102: drop `tdm.queue-sizes`, read `reward.*`)
- Modify: `paintball/src/main/resources/config.yml` (remove `queue-sizes` and its comment; add `reward:` `per-player: 25`, `loss-share: 0.3333`, `draw-share: 0.5`, `daily-cap: 3000`, `repeat-window-minutes: 60`)
- Modify: `core/src/main/java/be/dbsdw/minigames/core/MgCommand.java` (`/mg rating <player> [game]`, perm `minigames.admin`; reads `ratings`, prints value and matches)
- Modify: `README.md` (queue section: one queue per mode, 2-minute rule, money)
- Test: existing paintball tests stay green.

- [ ] **Step 1:** Grep paintball tests for `queueSizes`/`tdmQueueSizes` and update them to the new behaviour (`queueSizes` empty, `publicQueueRules` present for tdm, ctf, bomb).
- [ ] **Step 2: Implement** the changes above.
- [ ] **Step 3: Run** `tools/javac-tests.sh paintball` (EXTRA_MODULES="travel lang core"), expect PASS; `EXTRA_MODULES="travel lang" tools/javac-tests.sh core`, expect PASS.
- [ ] **Step 4: Push the branch and let CI build** (`git push -u origin queue-rework`); expect green.
- [ ] **Step 5: Commit** — "Paintball: one public queue per mode with rewards; /mg rating".

### Task 11: Live check (no deploy without the owner's go)

- [ ] **Step 1:** On server 4, confirm Vault plus an economy provider are loaded (`plugins` via mcc console, read-only). Report the result.
- [ ] **Step 2:** Write deploy notes in `docs/superpowers/notes/2026-12-01-queue-rework-deploy.md`: config keys to set (`payouts.url` on the bridge, firewall: port 25600 already public for the pack), order (minigames first, then bridge), how to test with two bots (1v1 after 2 min, money arrives on survival within 30 s, third repeat pays half).
- [ ] **Step 3: Commit** the note. Deploying waits for the owner (and for other sessions, see the coordinate-deploys rule).
