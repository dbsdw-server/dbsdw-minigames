# DbsdwPulse (player analysis)

Why players play, stay and stop, on survival (server 4) and minigames (server 5). The plugin records, the decider
container counts and asks the local Jev-style model, staff read it on **staff.dbsdw.com/pulse** and in **#pulse** on
Discord. Nothing acts on a player by itself. Spec: `docs/superpowers/specs/2026-12-06-player-pulse-design.md`.

## Where it runs

| Part | Where |
|---|---|
| `pulse/` (DbsdwPulse jar) | servers 4 and 5, `plugins/DbsdwPulse/config.yml` (server name, decider url + token = DbsdwWatch's) |
| `tools/watch/decider/pulse_*.py` | the `dbsdw-watch` container on node1 (same process as the decider, site and bot; 900 MB cap) |
| Data | `/opt/dbsdw-watch/data/pulse.db` (SQLite, own migrations) |
| Site | staff.dbsdw.com (cheats.dbsdw.com redirects there, path kept) |
| Report | every Monday 09:00 for the week before, posted to #pulse (`PULSE_CHANNEL_ID` in `/opt/dbsdw-watch/discord.env`) |

## What the plugin records

One session per visit: start/end, how it ended (quit, kick class, timeout, stop), client brand/protocol/locale/host,
ping, the region's measured TPS, active/AFK/alone time; commands by main name (`cmd:quests daily` for listed
subcommands), failed commands (`cmdfail:unknown:spawn`, `cmdfail:noperm:fly`); Minecraft statistics deltas
(`stat:walk_cm`, `stat:mob_kills`, ...); deaths and items lost; blocks by kind; crafts, smelts, enchants,
advancements, worlds, teleports, custom menus (and menus closed without a click), resource pack status, PvP hits;
time near other players (32 blocks) and private-message partners; snapshots at join/quit (PlaceholderAPI values from
`snapshots:` in the config, DbsdwProgress rank, MinigameCore stats as `mg:<game>:<stat>`). Moments derived in the
plugin: `rage_quit`, `lag_quit`, `lag_spike`, `confused`, `alone`, `death_loss`, `kicked`, `first_join`.

Never recorded: chat or message text, arguments of message commands, password commands, players in
`ignore-players` (the bots), players who typed `/pulse optout`.

Other plugins can add counters and moments through `be.dbsdw.minigames.pulse.api.PulseMoments` (ServicesManager).

## Analysis

- `pulse_stats.py`: all numbers (rule status new/active/cooling off/stopped/back, cohorts, funnel, feature use,
  week-1 predictors of staying, frustration, churn, player card). The site caches them for a minute.
- `pulse_model.py`: nightly between 03:00 and 07:00 (or "Nu laten kijken" on the site, admins), for players that are
  due (the model picks its own `next_check`): plain English findings -> Jev-Style 0.8B through the shared scheduler at
  priority `low` (anticheat checkpoints always first). Rule scores sit under the model's answers, as in the
  anticheat. Measured on node1 2026-12-07: about 40 s per player, container peak 624 MB.
- School holidays: `pulse-calendar.default.json` in the image (Flemish 2026-2027). Put a
  `/opt/dbsdw-watch/data/pulse-calendar.json` (same format) to add exam weeks; it replaces the default.
- Welcome-back: a player away 14+ days gets one question at their first move or command after joining; answers are
  labels for the model's accuracy (Inzichten -> "Klopt het model?").

## Privacy

Raw sessions 90 days, player records 365 days after the last visit, `/pulse optout` deletes at once and keeps only
the opt-out. Every account on the staff site can read Pulse; staff label, admins run the model and rebuild reports;
all writes are in the audit log.

## Operate

```
/pulse status                 # staff: sessions running, sent, outbox (finished sessions waiting for the decider)
/pulse <player>               # staff: short card with a link to the site
/pulse optout | optin         # every player
docker exec -w /app dbsdw-watch python -m unittest test_pulse     # tests in the image
WATCH_SITE_INSECURE=1 python dev_site.py ./devdata 8791 --fake-pulse   # site with made-up players
```

Deploy the plugin: CI jar `pulse/build/libs/DbsdwPulse-*.jar` into both servers' `plugins/`, restart only with
nobody online (or only MineBird3 on server 4). The decider image is built from branch `pulse` (it contains
anticheat-review); ping the DbsdwWatch session before `run-node1.sh`.
