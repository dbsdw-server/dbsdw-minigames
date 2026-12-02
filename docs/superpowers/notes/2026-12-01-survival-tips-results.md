# Survival tips — results (2026-12-01)

Branch `tips` (pushed, CI green), worktree `../dbsdw-minigames-tips`. Design:
`docs/superpowers/specs/2026-12-01-survival-tips-design.md`, plan: `docs/superpowers/plans/2026-12-01-survival-tips.md`.

## Deployed on server 4 (Folia, 9c30a937) at 20:40

- Jars built on node1 (`/root/tips-build`, Docker Gradle, tests run there too) from a **local** branch `tips-deploy`
  = `tips` + the unpushed `museum` branch, so the server keeps the museum's "My museum" button in DbsdwCollections.
  The `museum` branch itself was not pushed or changed. Only conflict: the module list in `settings.gradle.kts`.
- Installed: DbsdwSurvival (Guide hook), DbsdwProgress, DbsdwQuests, DbsdwCollections, DbsdwMuseum (rebuilt, no
  changes), DbsdwTips (new), survival pack zip with the guide cards (sha1 bd49919a…).
- Skript: `tips.sk` renamed to `-tips.sk` (Skript skips it); the `every 10 minutes:` leaderboard broadcast in
  `leaderboards.sk` is commented out (`/forcelb` still works). 23 scripts load without errors.
- Backups: `/root/tips-backup/` on node1 (old jars, pack, `tips.sk`, `leaderboards.sk`).

## Bot check (Swarm23 through dbsdw-bot-viaproxy, pack declined)

- Welcome dialog ~10 s after the AuthMe login; not again on the next login.
- `/tips` → "Tips · 0/22 done"; a click opens the tip dialog (Got it / All tips / Close).
- `/tutorial` → the menu dialog (Welcome, Quests, Collections, All tips).
- First `/quests` → "First time here?" + the Quests explanation; second `/quests` → the quest book.
  `/collections` the same.
- `/sethome` → the tip is done (1/22) and the home spot is stored.
- Pacing: a queued moment tip (`/tips trigger Swarm23 shop`) came at 240 active seconds (the first tick after the
  180 s login delay). Saved state: `1|done=sethome|shown=shop:1:240|intro=welcome:1,quests:1,collections:1|active=320|last=240|home=-47:11:world`.
- `hop.js` gets kicked by Vulcan after ~40 s idle; for longer checks use `swarm.js` (count 1) and turn the bot
  with `minecraft:tp Swarm23 <x y z> <yaw> 0` (absolute coordinates, never `~` from the console).
  `/opt/dbsdw-bot/bot/hop-tips.js` is a copy of hop.js that logs dialog text.

## Update 2026-12-02: the Welcome waits for the opening event

- Commit bf24cba: while `%dbsdwbridge_gate%` is `closed` or `event` the Welcome is not shown and not marked as seen;
  online players get it when the gate turns `open`. Normal tips do not look at the gate.
- Deployed on server 4 at 13:16 by the paintball event session: only the DbsdwTips jar from CI, 22 tips loaded, no new
  errors reported. Backup of the old jar and data folder: node1 `/root/tips-backup/1202/`.
- Not tested with a real gate: the bridge on server 4 has no event block, so its gate is always open.

## Update 2026-12-02: logo card and tidier cards

- First Welcome card = the school's logo, horizontal, 704 x 288 (`tools/survivalpack/logo.png`, made from the parts of
  `logo_dbsdw.svg` on donboscosdw.be). The other cards were laid out again so nothing overlaps (commits bcd6b83, acf2aa6).
- Deployed on server 4 at 13:32: DbsdwTips jar (CI of bcd6b83) and pack sha1 19aebfb9. They belong together: the old jar
  does not know the logo's glyphs. Backup: node1 `/root/tips-backup/1202-logo/`.

## Open

1. The sharp logo card (4 glyphs per strip) is not yet seen in a real client; the 8 strips of the other cards line up.
2. Merge: `tips` should go into main; the `museum` session must merge `tips` (or main) before its own deploy, or a
   museum-only build would drop the Guide hook from DbsdwCollections.
3. Live cutover (2026-12-15): same jars + pack, and the same two Skript edits on the live server.
4. Test the Welcome with `/eventgate event`, then `/eventgate open`, once the bridge there has an event block.
