# Minigames players in the survival TAB list: plan

**Spec:** `docs/superpowers/specs/2026-12-02-tab-minigames-design.md`. Executed inline in one session.

- [x] 1. `travel`: `RemotePlayer` (encode/decode), `PlayersRequest` (signed query), `RemoteRoster` (what to add and
      remove), with tests first.
- [x] 2. `core`: `/players` in `MinigameCorePlugin`, `tab-list.hidden-names`; `PackHost.serveQuery` answers 403 on null.
- [x] 3. `bridge`: `MinigamesTab` (poll, packets, login/join/quit), `tab-list.*` config, packetevents softdepend and
      compileOnly dependency.
- [x] 4. README, tests of travel/core/bridge, CI build.
- [x] 5. Deploy to servers 5 and 4 with 0 players online; check with a bot client.

**Review focus:** player travels back to survival (no duplicate, no lost entry); minigames server down; garbage or
unsigned requests; names that are in the list on both servers; a viewer who joins between two polls.

## Result (2026-12-02)

- Deployed from branch `tab-minigames-event` (origin/paintball-event ed053a5 plus `tab-minigames`): MinigameCore on
  server 5 (CI run 46886567831), DbsdwBridge on server 4 (run 46888735919, `tab-list.url` set in its config).
  Old jars and configs: `/root/tab-backup/s5` and `s4` on node1.
- Checked with bots: the entry appears about 5 s after travelling, a late joiner gets it, a player who logs in on
  survival gets their own entry back, and the entry goes when they leave the minigames. Unsigned `/players`: 403.
- Not checked: the look and the order in a real client. Bot protocol dumps name bit 6 `update_hat`; it is the
  list order.
- The first check found that a player leaving within 60 s of logging in stayed hidden; fixed in `RemoteRoster.hold`.
