# Paintball queue rework: deploy notes (2026-12-01)

Branch `queue-rework`. Not deployed yet; waits for the owner's go and for the other sessions that share
the servers (coordinate before stopping a server).

## Before deploying

- Survival (Folia server 4) must have Vault plus an economy provider (EssentialsC registers one through
  Vault). Not checked yet: the session could not read server 4's plugins folder. Check with the console
  `plugins` command or the panel. Without Vault the bridge logs "no Vault economy" and payouts wait
  in the minigame server's `payouts` table (nothing is lost).
- The minigame server's pack HTTP port (25600) is already reachable from survival: `/queues` uses it.

## Order

1. Minigame server 5: MinigameCore + Paintball jars (from the CI artifacts of this branch, or main after a
   merge). On start, `stats.db` gets the `ratings` and `payouts` tables. Paintball's `config.yml` on the
   server keeps its old `tdm.queue-sizes` line; it is ignored now. Add the `reward:` block from the new
   default config if the amounts should be changed (without it the defaults apply: 25 per player, a third
   for losers, half on a draw, 3000 a day, 60 minute repeat window).
   The core `messages_*.yml` version went to 15; old files are backed up and replaced automatically.
2. Survival server 4: DbsdwBridge jar, then in `plugins/DbsdwBridge/config.yml` set
   `payouts.url: "http://62.83.125.228:25600"` (MinigameCore's `pack.public-url` without a path) and keep
   `ticket-secret` equal to MinigameCore's. Bridge messages version went to 7.

## Test with two accounts (or bots)

- Both join `paintball:tdm`: no countdown for 2 minutes; the notice comes after 1 minute; after 2 minutes the
  15 s countdown starts, 1v1.
- Six in the queue: the 10 s countdown starts at once, 3v3.
- Finish a match of at least 60 s: the winner sees "+50 survival money", the loser "+17". Within 30 s survival
  logs `[payouts] paid 50 to <name>` and the player gets the bridge message.
- The same two players a 3rd time within an hour: "+25 ... reduced reward"; a 4th time "+0".
- `/mg rating <name>` on server 5 shows the hidden rating (staff only).
- Stop survival between a payout and its confirm, start it again: the payout is confirmed, not paid twice
  (`plugins/DbsdwBridge/paid-payouts.txt`).
