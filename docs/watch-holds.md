# DbsdwWatch: threshold cases and review holds

Added 2026-12-07 after a cheat test that the model scored 92 % never reached staff.

## What went wrong before

- Case ids were `survival-<uuid8>-<sequence>`. The sequence restarts at 1 for every new watch of a player (after
  30 quiet minutes or a restart). The decider treated an existing `cases/<id>.json` as a duplicate and dropped the
  new case without a word, while the plugin logged "Escalated". Ids now carry the watch's start time
  (`survival-86ba85d6-mbx3k2a1-1`), and the decider never drops a case: a same-id case that is still open gets the
  new one as evidence, a decided one gets a new id (`<id>-r<hex time>`).
- After a case, the same player could not make another one for 30 minutes, so hundreds of later flags went
  nowhere. Now every high answer goes on; within 30 minutes of the last case it is sent with `follows` and the
  decider adds it to that case's `evidence` (the Discord post and the site show "More evidence").

## The hard threshold (trip)

`trip:` in the config. When a player's weighted flags (combat checks count 4) within `window-seconds` reach
`score`, over at least `min-checks` different checks, the plugin makes a case at once: the model is skipped (the
answer is `real_cheat 1.0`, model `threshold`), the checkpoint carries `trip: {score, threshold, window_seconds}`
and the player is held. Vulcan's own max-VL is not used: Vulcan is tuned very sensitive on these servers and
reaches it constantly. Defaults: 150 in 120 s over 2 checks. The highest fair peak in the logs was 78; the cheat
test reached 699. While a player is held their flags only go to the archive.

## Holds

`hold.mode: survival | minigames`, stored in `plugins/DbsdwWatch/holds.json` (survives restarts and rejoins).

- **survival**: every case (threshold or model, `hold.on-model-case`) limits the player by the kinds of checks in
  it (`HoldKind`): combat = no damage to players and a teleport to spawn; movement = no elytra, ender pearls or
  riptide (threshold cases also go to spawn); packet = no chests/barrels/shulkers/ender chest/storage entities, no
  dropping or picking up items, no `/pay`, `/sell`, `/ah`, `/ec` and the like. Every hold blocks teleport requests.
- **minigames**: a threshold case takes the player out of the match, queue and room through MinigameCore's
  `ReviewHolds` service (counted as "in a match" everywhere, so no menu, queue, room, range or tutorial) and into
  the review box at `hold.box`, a tinted-glass room the plugin builds itself. Only chat commands work there. A
  model case does not hold on minigames unless `hold.on-model-case: true`.

Deny and Approve in Discord or on the site send a `release` command to the hold's server; the site also has
"Beperkingen opheffen" to lift a hold without deciding. The plugin reports the result and the case shows
`hold.state`: active, release_sent, released or release_failed. A hold older than 24 h without a decision gets one
reminder in the review channel.

Staff commands: `/watch holds`, `/watch hold <player> [combat,movement,packet|all]`, `/watch release <player>`.
