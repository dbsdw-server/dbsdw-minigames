# Paintball Queue Rework: One Queue per Mode, Hidden Rating, Survival Money

Date: 2026-12-01. Status: design, waiting for the owner's approval.

## Why

Paintball's public play is split over too many queues: tdm has one per team size (1v1, 2v2, 3v3, 4v4), next to ctf and
bomb. With few players online, people sit alone in different queues and nobody plays. The owner wants:

- one public queue per mode, so everyone who wants that mode ends up in the same match;
- a short, predictable wait: nobody waits longer than 2 minutes;
- fair teams, chosen by how good players are, without showing anyone a number;
- a reason to play public matches: survival money, more for bigger matches and for the winners;
- no way to farm that money with 1v1s between friends or alt accounts.

## Goals

1. Paintball tdm, ctf and bomb each have one public queue. The team-size choice (SizesMenu, `queue-sizes`) is gone for
   paintball. The mode is still picked in the menu, because modes unlock with levels.
2. A queue aims for 3v3 (6 players). It starts on its own as soon as 6 players are in it (the existing full countdown).
3. The first player in an empty queue waits at most 2 minutes. After 1 minute everyone in the queue is told how it
   works ("the match starts in 1 minute with whoever is here"). After 2 minutes the match starts with the players
   queued, minimum 1v1.
4. A hidden skill rating per player balances the teams. Players never see it.
5. After a public match, every player who finished it earns survival money; winners earn more than losers, and bigger
   matches pay more.
6. Playing the same opponents again and again pays less, then nothing (the anti-farm rule; it applies to 1v1 too).

## Non-goals

- Private rooms (`/room`) and `/solo` keep working as they do now: own team sizes, no rating changes, no money.
- Other games (chess, valvloer, verstoppertje) keep their queues. The new queue behaviour is opt-in per game.
- No visible rank, no ranked/unranked split, no leaderboard of the rating.
- No shop on the minigame server to spend the money; it is spent on survival.

## Anti-goals (failure even if it "works")

- A player can see or work out their rating (in a message, `/stats`, a leaderboard, Plan, a placeholder).
- Money is paid twice, or lost when survival is offline or restarts.
- Two accounts can earn steady money by playing each other.
- A lone player is stuck in a queue for more than 2 minutes without being told why.

## Constraints

- Java 25, Paper API usable on Folia; pure rules in unit-tested classes, Bukkit glue around them (house style).
- Every new text has an English and a Dutch key; each language file's version is raised
  (see the bilingual design of 2026-11-30).
- The minigame server's HTTP server (`PackHost`) also serves the resource pack to clients, so it is reachable from the
  internet. Anything money-related on it must be authenticated.
- Survival (Folia server 4) runs EssentialsC for money; the bridge plugin pays through Vault. Before building, confirm
  Vault and an economy provider are loaded on server 4.

## Approaches considered

### Moving the money from minigames to survival

1. **Survival pulls payouts from minigames over HTTP (picked by the owner).** Minigames keeps a ledger of payouts, each
   with its own id. The bridge on survival asks for unpaid payouts every 30 seconds, pays them through Vault and then
   confirms them. Same pattern as the existing `/queues` and `/levels` endpoints; no new database or credentials; a
   payout waits when survival is down; ids prevent double payment.
2. Shared MariaDB on node1: both servers would need rights on a new database. Works, but adds credentials and a
   dependency on the database being up.
3. Carry the money in the travel cookie back to survival: money is lost when a player disconnects instead of travelling.
   Rejected.

### Team balancing

1. **Rating per player per game, teams chosen by trying every split (picked, builder's call).** At most 6 players means
   at most 20 splits for two teams; try them all and take the fairest.
2. Snake draft (best to team A, next two to team B, ...): simpler, but worse for small odd groups.

## The design

### 1. One public queue per mode

- `GameType` gets a way to say "my public queue for this mode aims for N per team and has a maximum wait". Paintball
  returns: target 3 per team, minimum 1 per team, maximum wait 120 s, notice at 60 s. Other games return nothing and
  behave as today.
- Paintball's `queue-sizes` setting goes away (or is ignored). `MatchManager.addQueues` then adds one queue per mode,
  under the mode's own key (`paintball:tdm`). The public queue plays a copy of the mode with min 1 and max 3 per team;
  rooms keep the mode's own limits (2 to 8, 2 to 5 for bomb).
- Old queue keys such as `paintball:tdm:2v2` can still arrive in a travel cookie from survival during the switch; they
  are mapped to the mode's queue (`paintball:tdm`), not dropped.
- The survival side (bridge `QueueNotifier`, `/minigames` menu) reads `needed` and `max` from `/queues`. `needed`
  becomes 2 (the real minimum) and `max` 6. Check that its texts still read well ("1/6, starts within 2 min").

### 2. Queue timing

All in `QueueBook` (pure, unit-tested), driven by the tick it already has:

- The queue remembers when each player joined. The **wait clock** is the join time of the player who has waited the
  longest. If that player leaves, the clock moves to the next longest waiter.
- **6 players queued** (and an arena free): the full countdown (10 s) starts, as today.
- **Wait clock at 60 s**, fewer than 6 queued: a one-time message to everyone in the queue: how many are queued and that
  the match starts in about 1 minute with whoever is there.
- **Wait clock at 120 s, at least 2 queued**: the normal countdown (15 s) starts with whoever is queued (up to 6). People
  who join during that countdown are in the match, up to 6. If players leave and the queue drops below 2, the
  countdown is cancelled; the wait clock keeps running, so the next player to join starts it again right away.
- **Wait clock at 120 s, only 1 queued**: that player is told the queue is waiting for one more player. When a second
  player joins, the countdown starts at once. (Nobody can be forced into a 1-player match.)
- So the first player starts playing at most 2 min plus the countdown after joining, if anyone else is there.
- Players left over when a match takes 6 stay queued; their wait clock is their own join time.
- No arena free: as today ("waiting for an arena"), and the countdown starts when one is free.

Uneven numbers are allowed: 3 players play 2v1, 5 play 3v2. The rating split below makes the lone or smaller side the
stronger one.

### 3. Hidden rating

- One rating per player per game (`paintball`), shared by the three modes; it starts at 1000.
- It is stored in the stats database, in its own table, and never shown: not in `/stats`, not in leaderboards, not in
  Plan, not in placeholders. Only a staff command (`/mg rating <player>`, permission `minigames.admin`) shows it, to
  check that it works.
- **Update** after each public queue match that counts (not practice, not paused, at least 60 s, the same rule as XP):
  team strength is the average rating of the team, the expected result follows the Elo formula, and each player on a
  team gets `K x (result - expected)` with K = 32 (win 1, draw 0.5, loss 0). Players who left before the end count as a
  loss for their team's side. A player's first 10 matches use K = 64 so new players find their level quickly.
- **Balancing**: for the queued players, try every way to split them into teams of sizes ceil(n/2) and floor(n/2) and
  take the split whose strengths are closest; a random choice among equal ones. Team strength for balancing is the
  average rating plus a fixed bonus (configurable, 150) for each player more than the other team, so a 2v1 puts the
  best player alone.
- Rooms and solo matches do not read or change the rating.

### 4. Money

- After a public queue match that counts (same rule as above), each player who is still in it at the end earns money:
  - winner: `25 x number of players in the match` (1v1 = 50, 2v2 = 100, 3v3 = 150, 3v2 = 125);
  - loser: a third of that, rounded (1v1 = 17, 3v3 = 50);
  - draw: half of the winner's amount.
  All three numbers are in paintball's config (`reward.per-player`, `reward.loss-share`, `reward.draw-share`). The
  owner should check them against survival's prices before launch.
- **Anti-farm (applies to every size, 1v1 included)**: for each player, count the public matches of the last 60 minutes
  that had exactly the same set of opponents. 1st and 2nd match: full money. 3rd: half. 4th and later: nothing. A
  short line tells the player why ("same opponents again: reduced reward").
- **Daily cap (builder's proposal, owner may drop it)**: at most 3000 per player per day, configurable, as a second
  line of defence against rotating three or more accounts.
- The end-of-match lines show each player their amount ("+150 money on survival").
- XP keeps working as today, unchanged.

### 5. Payout transport

- Minigames writes each payout to a `payouts` table in its stats database: id, player UUID, name, amount, reason,
  created time, confirmed flag.
- New endpoints on the existing HTTP server, both requiring a signature made with the shared travel secret
  (`TicketSecrets`) over the request, with a timestamp so an old request cannot be replayed:
  - `GET /payouts`: the unconfirmed payouts, oldest first, at most 200.
  - `POST /payouts/confirm` with the ids survival has paid.
- The bridge on survival, every 30 s: fetch, pay each through Vault (`depositPlayer` on the offline player, so players
  who are not on survival are paid too), remember the paid ids in its own data file, then confirm. Before paying it
  skips ids it already paid, so a lost confirm never pays twice. A player who is online gets a message ("You got 150
  from minigames").
- If survival or the minigame server is down, the payouts wait; nothing is lost.

### 6. Texts

New English and Dutch messages for: the 60 s notice, "waiting for one more player", the reward line, the reduced reward
line, the survival payment line (bridge), the staff rating command. Queue texts that mention a team size are reworded.

## What is left to the builder

- Exact class names and where the per-game queue settings live in `GameType`.
- The signature format of the payout endpoints (HMAC-SHA256 over method, path, timestamp and body is the expected
  shape).
- Whether the bridge's paid-id file is YAML or a small text file.
- Tests: `QueueBook` timing (60 s notice, 120 s start, leave and rejoin, 1 player), balancing (2 to 6 players, uneven
  teams), rating update, reward amounts and the anti-farm rule, the payout ledger (confirm, double confirm, replay
  refused).

## Open for the owner

- The money amounts (25 per player, a third for losers) and the daily cap of 3000: fine for survival's economy?
