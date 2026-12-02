# Paintball opening event: results of the first bot checks (2026-12-02)

Branch `paintball-event`. Checked on test servers 4 (Folia survival) and 5 (minigames) with bots, with shifted times.
The bots were `Swarm01` to `Swarm30` through `dbsdw-bot-viaproxy`, all from one IP. They never shot anyone, so
the checks say nothing about how a match plays. Real clients have not been used yet.

## What is on the servers now

- Server 5: MinigameCore, Paintball and the new DbsdwEvent, `enabled: false`. Arena modes as before.
- Server 4: DbsdwBridge with the gate, without an `event:` block in its config (so off). `connection-throttle` is 4000 again.
- The jars are CI run 46849324987 (commit `1fe08e4`). Commit `edb66ad` (a replayed small round calls players back) is
  newer and not deployed yet.
- Backups: node1 `/root/event-backup-0212/` (jars, configs, arenas, stats.db), rehearsal state in `rehearsal/`.
- `queue-rework` was already on both servers since 1 December.

## What was checked

| Check | Result |
|---|---|
| Gate CLOSED, a bot connects | refused with the opening time |
| 30 bots join survival from one IP at the opening | sent one by one, about 5 s apart; 20 reached the queue in the first run (see below) |
| 19 counting at the start | one match 10v9 on Moerasdorp, 15 minutes |
| First match over | survival OPEN in the same second, broadcast, 19 x 700 (draw) paid once on survival |
| Queued bots rejoin survival | place kept, notice "still in the queue", all 20 counted |
| Round 2, queued bots on survival | 20 moved from 2 minutes before the start, 5 s apart, 0 throttled, all 20 in the match |
| Minigames restart during round 2 | 20 in the queue after it, everyone back on survival by ticket login, round 2 played again after 3 minutes |
| 8 counting at the deadline | queue extended, then one small match 4v4 |
| Minigames stopped during the first match | players held on survival with quiet retries, no bouncing, no loop |
| Minigames down until `latest-opening` | survival OPEN by its own clock; the event plugin opened too when it came back |

Not checked: money for a win and a loss, the *Leave queue* click on survival, two or three small matches at once, a
minigames restart while the queue fills, Bedrock and old clients at spawn, the dialogs and boss bars in a real client.

## Found and fixed

- `plugin.yml` had an unquoted colon in the description, so Paper did not load DbsdwEvent (now tested).
- Boss bars would have stayed on screen after the opening.
- A player between the line and the transfer was seen as "not in the line".
- Survival could be open by the clock while minigames still held players: the event plugin has `times.latest-opening` now.

## Open

1. **"Connection throttled" for some players.** Transfers leave 5 s apart per IP. When one client reconnects slowly
   (7 to 14 s in the test) and the next one quickly, they reach minigames within the 4 s throttle and the second is
   kicked. It happened to 2 of 28 transfers in the first run and 1 of 9 bots in the last one; with steady clients it did
   not happen. The kicked player can join survival again and gets back in the line. Proposal: `connection-throttle: 1000`
   on minigames on the day (owner's decision).
2. **Welcome dialog.** DbsdwTips opens it on login, about a second before the transfer, and marks it as seen. The owner
   wants it after the paintball event. The bridge has `%dbsdwbridge_gate%` (`closed`, `event`, `open`) for that; the
   change in DbsdwTips is commit `bf24cba` on branch `tips` (CI green), on server 4 since 2026-12-02 13:16, not tested with
   the gate closed.
3. A few bots were kicked for flying while held at spawn. They do not simulate gravity; check with a real client.
4. 19 swarm bots got 700 survival money each on server 4. Reset their balances before the launch.
5. The big match ran on Moerasdorp with `paintball:event` added to its modes; that was removed again. The event needs the
   two new maps, or a map with that mode, before 15 December.
6. The rehearsal with the owner and real clients, then the cutover (see the spec's checklist).

## Bot tool

`tools/e2e/bot/event-swarm.js` (see `tools/e2e/README.md`). With one ViaProxy for both servers, leave out `--minigames`:
the proxy rewrites the transfer target, and the tool then counts the sides by toggling.

## Maps on server 5 (2026-12-02, 11:41 to 11:57 CET)

- Maanwoud (x 4000..4239, z 0..179) and Kristaldiep (x 4000..4239, z 400..579) are placed with `deploy.sh <map> --arena`.
  150 random blocks of each were checked on the server: none wrong. The area had never been generated before.
- DbsdwEvent is now CI run 46862925442 (commit `0c9e473`, with `edb66ad`). `connection-throttle` on server 5 is 1000
  from now on (owner's decision). Survival (server 4) still has 4000.
- Bot check: a 3v3 on Kristaldiep, then a second round with 10 players and `needed: 4`: two big matches at once, one on
  each map. The positions were read once in each round: every bot stood on a spawn point. TPS 19.
- Three of ten bots got "Connection throttled" from **survival** (4000 ms), where players also join from one IP.
- The event is off again and its test state removed. Backup: node1 `/root/event-maps-backup-0212/`.
- Open item 5 above is done.

