# Minigames players in the survival TAB list: plan

**Spec:** `docs/superpowers/specs/2026-12-02-tab-minigames-design.md`. Executed inline in one session.

- [x] 1. `travel`: `RemotePlayer` (encode/decode), `PlayersRequest` (signed query), `RemoteRoster` (what to add and
      remove), with tests first.
- [x] 2. `core`: `/players` in `MinigameCorePlugin`, `tab-list.hidden-names`; `PackHost.serveQuery` answers 403 on null.
- [x] 3. `bridge`: `MinigamesTab` (poll, packets, login/join/quit), `tab-list.*` config, packetevents softdepend and
      compileOnly dependency.
- [ ] 4. README, tests of travel/core/bridge, CI build.
- [ ] 5. Deploy to servers 5 and 4 with 0 players online; check with a bot client.

**Review focus:** player travels back to survival (no duplicate, no lost entry); minigames server down; garbage or
unsigned requests; names that are in the list on both servers; a viewer who joins between two polls.
