# DbsdwClaims — operations

Design: `docs/superpowers/specs/2026-12-13-claims-design.md`. This page is about running it.

## Live (server 4, since 2026-12-13)

- Plugin `plugins/DbsdwClaims.jar`. Its config is `plugins/DbsdwClaims/config.yml` (mode 600), which holds
  `decider.url: "http://dbsdw-watch:8765/"` and the same token as DbsdwWatch. The book is `plugins/DbsdwClaims/claims.json`.
  A broken book is copied aside, and the plugin then refuses to start rather than run with an empty book.
- TAB `groups.yml` `_DEFAULT_` tab/tag prefix: `%dbsdwclaims_status%%luckperms-prefix%` (backup `groups.yml.bak-claims`).
- LuckPerms group `king` (empty) exists. `kingevent.sk` adds the King to it, and the plugin checks `group.king`.

## How players claim (since 2026-12-13, no staff check)

- The first `/claim` of a player opens a six-page explanation with picture cards (font `dbsdw:claims`,
  `tools/survivalpack/claim_cards.py`); `/claim rules` shows it again.
- In the menu map: click a free chunk twice, or "Claim this chunk". The first claim of a team asks once more.
- Refused when someone outside the team stands in the chunk or built there (3+ blocks, CoreProtect via the decider
  plus the last 15 minutes), near a WorldGuard region, or during the raid/re-claim cooldowns. When the decider can't
  answer, the claim is refused ("check not available").
- Detection only looks at claimed teams and is silent: found chunks show green in their `/claim` map.

## Survival pack

The live `plugins/DbsdwSurvival/survival-pack.zip` is a merge of several branches (tips cards, gray items, ...). Never
replace it with one branch's CI zip: add the new files to the live zip (2026-12-13: live zip + 118 claim files).

## Decider (node1, `dbsdw-watch` image 0.29 (0.28 + claimed-only silent detection))

- CoreProtect is read with the MySQL user `claims_ro` (SELECT on `survival_coreprotect` only). The password is in
  `/opt/dbsdw-watch/cp-mysql-password` (mode 400, uid 10001). `run-node1.sh` mounts it only when that file exists.
- State is in `/opt/dbsdw-watch/data/claims/`:
  - `state.json`: pushed by the plugin.
  - `placed/`: the placement index per chunk.
  - `cursor.json`: the last CoreProtect rowid read.
  - `detections/`
  - `log.jsonl`
- Detection runs every 10 min, or sooner after `/claim` requests. `CLAIMS_DETECT=0` turns it off.
- Commands to the plugin go through the queue `commands-survival-claims.json`. The plugin polls it every ~5 s.

## Staff

- No approval step any more. #base-claims gets no new posts; detections that still waited were closed as `retired`.
- Site: staff.dbsdw.com/map → panel "Basissen" shows detections (now `suggested`) and claims.
- In game: `/claimadmin info|status|give|remove|combat|bypass`.

## Checks after a deploy

1. `latest.log` shows `DbsdwClaims on: N claimed owners, decider http://dbsdw-watch:8765/`.
2. `/opt/dbsdw-watch/data/claims/state.json` has a fresh `received`.
3. Put `[{"type":"claims.refresh","time":1}]` in `data/commands-survival-claims.json` (owner 10001). It must disappear within ~10 s.
