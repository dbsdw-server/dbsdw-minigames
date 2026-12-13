# DBSDW reorganisation plan (2026-12-13)

Status (2026-12-13): steps 2, 3 and 5 done locally (folders moved, everything merged into local `main`, build + tests green). Open: push `main`, remove merged worktrees/branches, step 1 + 4 (live inventory, deploy from `main`).

## Current state

- `~/projects` holds **37 `dbsdw-minigames-*` worktrees** next to each other, plus 4 other DBSDW folders
  (`DBSDW-Folia-Transfer`, `DBSDW-PlayLimit`, `FoliaViz`, `dbsdw-website-s2`).
- **31 branches are not merged into `main`**, stacked into ~7 chains. Live is deployed from branches
  (the live survival zip mixes branches), so `main` does not describe what is running.
- 9 worktrees/branches are already fully merged (dead weight).
- Uncommitted: `main` (`docs/assets/`, `docs/paintball-instagram-post.md`, `tmp/`),
  `museum-board` (3 modified lang/tool files on a merged branch).

### Branch chains (tip covers everything below it)

| Chain tip | Contains |
|-----------|----------|
| `event-recorder` | event-flow, paintball-event |
| `scoreboard-s5` | watch-holds-core-s5, event-flow |
| `claims` | punishments-feed, pulse-auth, replay-far, watch-holds, case-video, anticheat-review |
| `live-map` | punishments-feed … (same base as `claims`) |
| `pulse` | case-video, anticheat-review |
| `maanwoud-asym` | map-polish, kristaldiep-caves, tab-minigames-event, queue-rework |
| `launch-video` | kristaldiep-caves, tab-minigames-event, queue-rework |
| `claims-tip-v4` | tips-accuracy, collections-menu, tips-deploy |
| singles on main | level-road, museum, quests, shop-menu, tab-minigames, tips |

## Target layout

```
~/projects/dbsdw/
  minigames/            main checkout (only branch: main)
  minigames-wt/<name>/  short-lived worktrees, max ~5 at a time
  folia-transfer/
  playlimit/
  foliaviz/
  website/
```

## Steps

1. **Inventory live** (read-only): which jar/zip build runs on live, minigames and survival, and from
   which branch/commit. Nothing gets deleted that is the only source of a live build.
2. **Clean merged**: remove worktrees + branches `chess`, `hud-sidebar-fix`, `language`,
   `level-road-lang`, `paintball-solo-fix`, `lang-tutorial-placeholders`, `verfbom-tutorial`,
   `verfbom-polish`, `plan-6-resource-pack`. `museum-board`: first save its 3 dirty files.
3. **Merge chains into `main`**, one chain at a time in the order above, build + tests after each.
   Conflicts between chains (e.g. `claims` vs `live-map`, `scoreboard-s5` vs `event-recorder`) are
   resolved there. Afterwards remove the merged worktrees and branches.
4. **Deploy only from `main`** from then on: rebuild the live survival zip from `main` and compare with
   what runs (step 1) before replacing anything. Ask before touching a live server.
5. **Move folders** into `~/projects/dbsdw/` (`git worktree move`, `git worktree repair`), then update:
   Claude RC service instance, tokensave index, memory files / Folia doc paths, CI/runner paths.
6. **Rule going forward**: one feature = one branch off `main`, merge before deploy, delete the
   worktree after merge.

## Open question for the owner

Are there branches that are deliberately parked (not to be merged)? Default: everything gets merged.
