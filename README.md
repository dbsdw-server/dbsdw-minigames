# DBSDW Minigames

Minigame server plugins and resource pack for the DBSDW Minecraft community.
Runs on Paper 26.3 (Java 25).

| Path | What it is |
|------|------------|
| `travel/` | Plain-Java transfer tickets (HMAC-signed cookie, single use, 60 s), shared by both plugins below |
| `core/` | **MinigameCore** plugin (minigame server): refuses joins without a valid ticket, `/survival`, lobby, queue menus and game NPCs, arenas, teams, match lifecycle, private rooms, voice chat groups, stats and leaderboards, the resource pack server, the game API |
| `lang/` | **DbsdwLang** plugin (every server): which language each player speaks, `/language`, the language cookie across transfers, `%dbsdwlang_*%` placeholders, the language-aware server-list text, and the `LangMessages` text loader the other plugins use |
| `bridge/` | **DbsdwBridge** plugin (survival server, Paper and Folia): `/minigames`, the minigames NPC, ticket login on return via AuthMe |
| `tips/` | **DbsdwTips** plugin (survival server): progress-based tips that stop once done, first-time explanations with picture cards (Welcome, Quests, Collections), `/tips` and `/tutorial` |
| `testgame/` | **MgTestGame**: test-only game (first team to 3 points) for the e2e checks. **Never deploy it.** |
| `paintball/` | **Paintball** plugin: team deathmatch and capture the flag, built on MinigameCore |
| `valvloer/` | **Valvloer** plugin: the floor drops away under your feet, last team standing wins (arena Zaagtoren) |
| `verstoppertje/` | **Verstoppertje** plugin: hide and seek, hiders disguise as blocks (arena Houtkamp) |
| `event/` | **DbsdwEvent** plugin (minigame server): the paintball opening event, with its queue, clock, big and small matches, dialogs and money. Off by default (`enabled: false`) |
| `chess/` | **Chess** plugin: chess on a giant board, saved games you can continue, built on MinigameCore |
| `resourcepack/` | The required resource pack (models, textures, sounds, HUD) |
| `tools/` | Resource pack validation and build script; `tools/e2e/` throwaway test servers and bots; `tools/maps/` arena builder (see `docs/building-method.md`) |
| `build-logic/` | Shared Gradle convention plugin (`dbsdw.paper-plugin`) for every plugin module |
| `gradle/libs.versions.toml` | All dependency versions in one place |

## Build

Requires JDK 25.

```sh
./gradlew build
```

Each plugin's jar lands in its module's `build/libs/` (`core/`, `bridge/`, `paintball/`, `valvloer/`,
`verstoppertje/`, `chess/`, `event/`; `testgame/` is for the e2e checks only).

## Resource pack

Requires Python 3.10+, no extra packages.

```sh
python3 tools/build_pack.py              # validate + build dist/dbsdw-minigames-pack.zip and .sha1
python3 -m unittest discover -s tools    # tests for the build script
```

The script rejects invalid JSON, duplicate JSON keys, invalid resource paths, fake PNGs,
stray files and a `pack.mcmeta` that does not cover the server's pack format (97.1).
The zip is reproducible: the same content always gives the same SHA1.

## CI

Every push and pull request runs the Gradle build with unit tests and the resource pack
build. Jars and the pack are uploaded as workflow artifacts.

## Travel setup (survival ↔ minigames)

1. Start the minigame server once: MinigameCore writes a new `ticket-secret` to
   `plugins/MinigameCore/config.yml`. Copy that value to `plugins/DbsdwBridge/config.yml` on
   survival. Never share it.
2. Set `minigames.host`/`port` in the bridge config and `survival.host`/`port` in the core config
   to the public addresses.
3. Set `accepts-transfers=true` in `server.properties` on **both** servers.
4. Admins place the survival NPC with `/minigames npc set` (`/minigames npc remove` within 5 blocks).

End-to-end checks: `tools/e2e/README.md`.

## Paintball opening event

`event/` holds the queue and the clock on the minigame server; the gate on survival (CLOSED, EVENT, OPEN) is part of
DbsdwBridge. Both are off until `enabled: true` in `plugins/DbsdwEvent/config.yml` and `event.enabled: true` in
`plugins/DbsdwBridge/config.yml`, with the same opening and latest-opening times. Staff commands: `/event status`,
`/event start`, `/event stop`, and `/eventgate` on survival. Design: `docs/superpowers/specs/2026-12-02-paintball-opening-event-design.md`,
checks and open points: `docs/superpowers/notes/2026-12-02-paintball-opening-event-results.md`.

## Lobby and arenas (minigame server)

Admin commands need `minigames.admin` (ops have it). Positions are taken from where you stand.

- `/mg setlobby` sets the lobby spawn. Players arrive there in adventure mode with two items:
  **Spellen** (queue menu) and **Terug naar survival**. No damage or hunger anywhere on the server.
- `/mg npc set <game>` places a game NPC (a Mannequin) that opens that game's queue menu;
  `/mg npc remove` removes game NPCs within 5 blocks.
- Arenas: `/mg arena create <name>`, then `modes <game:mode,…>`, `setspawn <team>` (repeat for
  more spawns), `setflag <team>` (modes that need flags), `addpowerup`, `setbounds 1` and
  `setbounds 2` (two opposite corners), and `save`. Saving checks that every point lies inside the
  bounds and that each registered mode has a spawn (and flag, if needed) for every team; nothing
  is saved while there are errors. `/mg arena list` and `/mg arena delete <name>` also work from
  the console. The arena's world must be loaded at startup.
- Arena files live in `plugins/MinigameCore/arenas/<name>.yml`:

  ```yaml
  world: world
  modes: [paintball:tdm, paintball:ctf]
  corner1: {x: 10, y: -64, z: -10}
  corner2: {x: 40, y: -50, z: 10}
  spawns:
    "0": [{x: 15.5, y: -62.0, z: 0.5, yaw: -90.0, pitch: 0.0}]
    "1": [{x: 35.5, y: -62.0, z: 0.5, yaw: 90.0, pitch: 0.0}]
  flags:
    "0": {x: 12.5, y: -62.0, z: 0.5, yaw: 0.0, pitch: 0.0}
    "1": {x: 38.5, y: -62.0, z: 0.5, yaw: 0.0, pitch: 0.0}
  powerups: []
  ```

- Copies: `/mg arena copies <n>` (0–16) makes the arena a template. Nobody plays on the template
  itself: each match gets a fresh copy of its blocks, built in a row east of it (one copy every
  `arenas.copy-spacing` blocks, 512, far enough not to see each other) and removed when the match
  ends, putting back what was there.
  So up to `n` matches run on that map at once; `/mg arena list` shows how many copies are in use.
  Keep the space east of a template empty. Entities are not copied.
- Queue rules: one queue per player. When a mode has its start minimum queued and a fitting arena
  is free, the arena is reserved and a countdown runs (`queue.countdown-seconds`, 30; cut to
  `queue.full-countdown-seconds`, 10, once the queue is full). Players beyond the maximum stay
  queued for the next match. Results show for `match.results-seconds` (10), then everyone returns
  to the lobby. `/leave` leaves the queue or the match.
- Practice range (`/range`, alias `/oefenbaan`, Paintball): takes a player from the lobby to the
  Oefenbaan, a closed shooting range away from the lobby (`tools/maps/oefenbaan.py`), and `/range`
  again takes them back to the lobby. On the range they get a practice gun and shoot pop-up dummies;
  nothing is counted. Not during a match (a queue or room is fine; a starting match takes them).
  Spawn, zone and dummies: `practice.*` in Paintball's config.yml.
- Team sizes: a game can split a mode's public queue into one queue per team size
  (`GameType#queueSizes`); keys then look like `game:mode:2v2` and the menu opens a sizes menu.
- Public queues with a wait clock (`GameType#publicQueueRules`, used by Paintball): one queue per
  mode (`paintball:tdm`, `paintball:ctf`) that aims for 3v3. Six players start the full countdown at
  once. After 1 minute the queue is told the match starts in about a minute with whoever is there;
  after 2 minutes (counted from the player who has waited longest) the countdown starts with at
  least 2 players (1v1). A lone player is told the match starts as soon as someone joins. Old keys
  such as `paintball:tdm:2v2` (survival cookies) land in the mode's queue.
- Hidden rating: public paintball matches split players into teams by a hidden Elo-style rating
  (table `ratings` in stats.db, start 1000), trying every split for the fairest; uneven teams put the
  stronger players on the smaller side. It is never shown to players; staff see it with
  `/mg rating <player> [game]`. Rooms and `/solo` do not use or change it.
- Survival money: after a public match that counted (60 s or longer, no bots) every player still in
  it earns money (`reward.*` in Paintball's config.yml: winner 25 x players, so 1v1 = 50 and 3v3 =
  150; losers a third, draws half; the 3rd match against the same opponents within an hour pays half,
  the 4th nothing; at most 3000 a day). MinigameCore records it in table `payouts` and serves unpaid
  ones at `<pack.public-url>/payouts` (signed with `ticket-secret`); DbsdwBridge on survival fetches
  them every 30 s (`payouts.url`), pays through Vault and confirms at `/payouts/confirm`. Paid ids
  wait in `plugins/DbsdwBridge/paid-payouts.txt` until confirmed, so nothing is paid twice.
- Queue notifications in survival: MinigameCore serves the queues with players waiting at
  `<pack.public-url>/queues` (plain text, needs the pack host). DbsdwBridge reads it
  (`queue-notify.status-url`, every `poll-seconds`) and tells logged-in Java players about the
  fullest open queue, with a clickable **[Doe mee]** that runs `/minigames queue <key>`: they travel
  to the minigame server and land straight in that queue (cookie `dbsdw:queue`). At most one
  notification per `queue-notify.minutes-between` (10), and none for the same queue with the same
  count twice in a row. A queue that takes a level is only told to players with that level: the
  bridge asks `<pack.public-url>/levels?game=<id>&ids=<uuid>,...` (one `uuid<TAB>level` line each).
  Each player hears of the fullest open queue they may join; when nobody in survival may join any,
  nothing is said and the 10 minutes do not start. Update MinigameCore and DbsdwBridge together
  (the status lines got two fields; the bridge still reads the old ones).
- Minigames players in survival's TAB list: MinigameCore serves who is online at `<pack.public-url>/players`,
  only to requests signed with the `ticket-secret` (403 otherwise), without vanished players and the bots in
  `tab-list.hidden-names`. DbsdwBridge reads it every `tab-list.poll-seconds` (5) from
  `tab-list.url` (the pack address without a path; empty = off) and shows them below the survival players with `[Minigames]`, using packetevents.
  Both servers' clocks must be within 30 s of each other. Three failed reads in a row empty the entries.
- Private rooms (`/room` or the **Speel met vrienden** lobby item, slot 6): the host invites friends
  (menu button or `/room invite <speler>`, clickable **[Meedoen]**, valid 60 s), picks the game (top row), its mode (second row), map and
  team rule (players pick / host assigns / random) and voice chat (per team / everyone together /
  nearby; default per team), and presses start from 2 players (1v1 is fine).
  A 5 s countdown follows; after the match everyone is back in the room. Room matches count for
  stats. A room holds an arena only from start to match end. Players in a room can't use the
  public queue. In games with bots (paintball) the host adds bots right in the team rows, next to
  the players: the grey pane **+ Bot toevoegen** after a team's heads adds one, clicking a bot's head
  takes it out, the zombie head (slot 47) sets their level. Start alone without bots in such a room
  starts short-handed; only `/solo` opens the bot picker. A bot takes a team slot like a player;
  players without a team fill the team smallest with its bots. `/room leave|kick|start`, `/leave` in the lobby also leaves the room. Design:
  `docs/superpowers/specs/2026-11-22-private-rooms-design.md`.

## Voice chat, Plan, anticheat (minigame server)

- **Voice chat** (Simple Voice Chat, optional): with the `voicechat` plugin installed, MinigameCore
  puts match players in hidden, password-protected, isolated voice groups. `voice.rule` in
  config.yml: `team` (each team its own group, default), `all` (the whole match in one group) or
  `nearby` (no groups, normal proximity chat). Public queue matches use it; rooms start with it and
  the host changes it in the room menu (note block, slot 8). Players who join a group of their own
  are kept in their match group; a found hider in Verstoppertje moves to the seekers' group; at the
  end everyone is back on proximity chat and the groups are removed. Voice chat runs on UDP of the
  server's second allocation (the pack server uses TCP of the same port).
- **Plan**: the minigame server's Plan uses the survival server's MariaDB database
  (`survival_plan`, own user `minigames` with rights on that database only), with
  `Server.ServerName: Minigames` and its own webserver off (`Webserver.Disable_Webserver: true`).
  The survival Plan webserver (plan.dbsdw.com) shows both servers. Never copy
  `plugins/Plan/ServerInfoFile.yml` between servers.
- **Anticheat**: the same Vulcan as survival, with a lenient config made from the survival one by
  `tools/server/vulcan_lenient.py`: punishments only kick (never a ban), every `max-violations` is
  doubled, `settings.server-name: Minigames`. The survival config holds a Discord webhook URL, so
  neither file goes into this repository.

Games register through `be.dbsdw.minigames.core.api.GameRegistry` (a Bukkit service);
`testgame/` is the smallest example.

## Paintball (minigame server)

Two modes, Red vs Blue: `paintball:tdm` (team deathmatch) and `paintball:ctf` (capture the flag;
the arena needs a flag position per team). Right-click with the gun (hotbar slot 0) to shoot;
holding the button fires 4 paintballs per second. Three hits and you are out: hidden and frozen
for the respawn delay, then back at a team spawn with a short spawn protection (shooting ends it).
Leaving the arena bounds also counts as out, without a point for anyone.

- **Shop** (room option): in a private room the host can switch **Winkel** on for TDM or CTF
  (button in the room menu's bottom row; the host needs paintball level `shop.unlock-level`). Public
  queues always play without it. With the shop on, TDM and CTF give cash per match (eliminations, captures, returns) and a shop behind the emerald
  in slot 8: vest, repair kit, sprint boots, rapid/triple cartridges, paint and smoke grenades.
  Bought items are lost when you go out.
- **Bomb** (`paintball:bomb`, "Verfbom", unlocked at `bomb.unlock-level`): rooms and `/solo` only, no
  public queue (`GameType#publicQueue`; the modes menu says "Alleen in een room"). Rounds without respawn.
  The attackers carry the paint bomb to the defenders' flag spot (the bomb site) and sneak there
  with it in hand to plant it; defenders sneak next to it to defuse (faster with a defuse kit). A
  10 s buy phase starts each round; round wins and losses pay cash. Sides swap at half time; first
  to `bomb.win-rounds` wins. Any arena with flags works once it lists the mode.
  Bomb maps (Molenwaard, Kapelbos) list only `paintball:bomb` and have two sites, A and B, on the
  defenders' side: arena flags `2` and `3`. There spawn `0` is always the attackers' spawn and
  spawn `1` the defenders', so the teams swap spawns at half time; plant on either site. Bots pick
  one site to attack per round and the defending bots split over both.
- **Verfbom tutorial:** players new to the bomb mode get a 5-page intro dialog (what it is,
  attacking, defending, rounds, shop) with pictures from the pack (`tools/pack_src/tutorial.py`)
  and the bomb, kit and grenade models. It shows once per player (player data key
  `paintball:verfbom_intro`): when a room they are in switches to Verfbom or they join one
  (`GameType#roomModeChosen`), and before the bot picker of `/solo`. `/tutorial` opens a menu to see
  the intro again or play the **guided match**: the player with bot teammates against bots
  (`tutorial.*` in config.yml: 3 of 4 rounds, 20 s buy phase, easy bots), attacking first. A yellow
  boss bar gives the task of the moment with an arrow and distance to the site or bomb, and each task
  is explained once in chat. Afterwards, back in the lobby, a dialog offers to play again. The guided
  match needs no level and starts through `MatchStarter` on any free bomb arena.
- **TDM:** first team to the elimination target wins; at the time limit the leader wins, equal
  scores are a draw.
- **CTF:** walk into the enemy flag to take it (you glow and wear it), bring it to your own flag
  while your flag is home to capture. A carrier who is out drops the flag; a teammate of that flag
  touching it returns it, otherwise it goes home by itself after `ctf.flag-return-seconds`. A
  carrier who leaves the bounds sends the flag straight home. Boss bar shows both flags.
- **Power-ups** spawn at the arena's power-up points (`/mg arena addpowerup`) and refill 30 s after
  a pickup: rapid fire, triple shot, speed, shield (next hit absorbed), repair (one hit removed).
- **Paint splats** appear on blocks that are hit, vanish after 20 s, at most 300 per match, all
  removed at the end. Paint on a wall sometimes (1 splat in 4) runs down it (at most 8 blocks) to
  the floor, where it forms a puddle that soaks away after about 8 s. The world itself is never
  changed.

All values are in `plugins/Paintball/config.yml`; keys added by a newer version are written into
an existing file on start. Invalid values disable the plugin with one log line naming the key.
Texts are in `plugins/Paintball/messages_en.yml` and `messages_nl.yml` (MiniMessage; see Languages).

The gun, paintballs, flags, power-ups, splats, sounds and HUD icons come from the resource pack
(`resourcepack/`, generated by `tools/pack_src/`).

## Valvloer (minigame server)

One mode, `valvloer:teams`, Red vs Blue, 1-8 per team. Everyone starts on the top of four stacked
floors. After a few seconds' grace, every floor block someone stands on drops away 8 ticks later;
whoever falls below the lowest floor is out and watches as a spectator. A stepped-on block cracks
visibly (and creaks) until it drops, then sinks away as a shrinking ghost; the world itself only
turns it to air. The last team with someone
on the floor wins; at the time limit (5 min) the team with more players left wins. Standing on
anything that is not floor for 3 s counts as falling.

The floor is every block of `floor.blocks` (config.yml) inside the arena bounds, so an arena may
use those blocks only for its floors. They are saved to `plugins/Valvloer/restore/<arena>.txt` when
a match starts and put back when it ends; after a crash the next start restores them. The arena
is built in code: `tools/maps/zaagtoren.py`.

## Verstoppertje (minigame server)

One mode, `verstoppertje:klassiek`, 2-24 players. One player in five seeks (at least one; in a
room, players who picked the second team seek first). Hiders start at the team 0 spawns as a
block (hotbar: right-click a block to become it); they are invisible, only their block shows.
Standing still for 3 s makes it a solid block lined up with the grid. Seekers wait blind at the
team 1 spawns for 30 s, then hit suspicious blocks with their stick: a hit hider is found and
seeks along. Every 30 s every hider squeaks. A boss bar shows the hiding countdown, then the hiders left and the
time (red in the last 30 s); the action bar keeps telling each hider whether they are a solid block. Seekers win when everyone is found, hiders when one
of them is still hidden after 4 minutes. Settings and the disguise blocks: `plugins/Verstoppertje/config.yml`.
The arena is built in code: `tools/maps/houtkamp.py`.

Core API additions for these games: `GameType.teamName(mode, team)` (a game's own team names) and
`MatchContext.moveToTeam(player, team)` (a found hider joins the seekers).

Time warnings (MinigameCore, every game with a time limit): a line and a call at one minute left, a
line at ten seconds, a rising tick each of the last ten seconds and the last five as a big number. A
game opts in with `MatchHandler.ticksLeft()` (-1 for no clock right now); Paintball, Valvloer and
Verstoppertje (while seeking) do.

## Stats, leaderboards, resource pack (MinigameCore)

- Stats live in `plugins/MinigameCore/stats.db` (SQLite, written off the main thread when a match
  ends). The core counts matches, wins, losses and draws; paintball adds eliminations, outs, hits,
  shots, captures and returns. Players: `/stats [player]`, `/top <stat> [game]`, or the book in the
  lobby hotbar.
- Lobby leaderboards (top 10, refreshed every minute): stand where it should float and run
  `/mg leaderboard add <game> <stat>` (it appears 2 blocks above you); `/mg leaderboard remove`
  removes the ones within 5 blocks. Stored under `leaderboards:` in config.yml.
- Resource pack: put the zip at `plugins/MinigameCore/pack.zip`, set `pack.port` to a second
  allocation of the server and `pack.public-url` to `http://<public ip>:<port>`. MinigameCore
  serves it at `/<sha1>.zip` and sends it as required during login; declining or a failed download
  disconnects with a message. Without the file or URL, players join without a pack.

## Chess (minigame server)

Modes are time controls (`plugins/Chess/config.yml`): `chess:snel` (5+3), `chess:normaal` (15+10) and
`chess:vrij` (no clock), 1 against 1. Each player stands on a raised stand behind their side; look at
a piece and click (left or right). The piece lifts, the squares it can go to light up (green: move,
red: capture) for that player only; click one to move. Hotbar: draw offer, pause (both must agree),
resign (two clicks). Mate, stalemate, threefold repetition, 50 moves and too little material end the
game by themselves.

- **Saved games:** every move is saved to `plugins/Chess/games/<id>.yml`. A game that stops without a
  result (paused together, a player gone, server restart) can be continued: `/schaak` (or the button in
  the chess modes menu) lists your unfinished games; click one to invite your opponent
  (**[Doorgaan]**). Shift-click twice deletes one, without a result.
- **Against the bot:** `/schaakbot` opens a menu: difficulty (makkelijk, normaal, moeilijk, meester),
  your colour (white, black, random) and the time control; or start at once with
  `/schaakbot <niveau> [wit|zwart|willekeurig] [modus]`. Pressing start alone in a chess room opens the
  same menu (with the room's mode) and then starts the room's countdown. The bot is a small built-in
  engine (`chess/.../bot/Engine.java`, alpha-beta on its own threads, never the server's); easy levels
  search shallow and add noise or random moves, meester thinks up to 3 s a move (less on a short clock).
  Bot games are practice: the result is shown but nothing is saved or counted. It takes a draw offer
  only when it stands clearly worse.
- **Leaving mid-game:** the board waits `away-grace-seconds` (120) with the clocks stopped; rejoining in
  that time puts you straight back. After it, the player who stayed claims the win or keeps the game.
- **Limits:** at most `unfinished.max-per-player` (5) unfinished games each; unplayed games are
  deleted after `unfinished.expire-days` (14).
- **Arena:** build `tools/maps/schaakwoud.py` (`python3 tools/maps/build.py schaakwoud`, then
  `tools/maps/deploy.sh schaakwoud --arena`). It sits at x 3000, z 3000, far from the other maps; its
  arena file is a template with `copies: 5` (copies up to x 5608). For your own
  chess arena: `setflag 0` on the centre of a1 and `setflag 1` on the centre of h8 (standing on the
  board), `setspawn 0` on white's stand (rank-1 side), `setspawn 1` on black's. The front of each stand
  (floor over the board edge and the railing) is barrier blocks, so nothing is in the way when looking
  down at the near ranks.
- Pieces are pack models (`tools/pack_src/chess.py`, Staunton shapes in boxwood and walnut).


## Languages

English is the primary language, Dutch the second. **DbsdwLang** picks a player's language: a saved `/language en|nl|auto`
choice wins; otherwise Dutch when the Minecraft client language is Dutch or the IP country is the Netherlands or
Belgium; otherwise English. IP addresses are never stored. Country lookup uses the DB-IP Lite country database
(https://db-ip.com, CC BY 4.0), downloaded and refreshed by the plugin.

- Every plugin has `messages_en.yml` and `messages_nl.yml` with the same keys and placeholders (a unit test checks it).
  Raise `version` in a file whenever its texts change, or servers keep their old copy. A missing key falls back to
  English, then Dutch.
- `LangMessages.get(key, ...)` returns a translatable component: Paper renders it per recipient, and DbsdwLang sets
  each connection's language to the detected one. Paper does not translate texts inside items; use
  `get(viewer, key, ...)` or `LangMessages.localize(...)` there (DbsdwLang also renders items as they enter an
  inventory or a menu opens). Dialogs, plain strings and shared displays need `get(viewer, ...)` or an explicit language.
- Survival: `tools/survival-language-config.py` points the TAB sidebar, leaderboard holograms and MOTD at
  `%dbsdwlang_msg_<key>%` texts. Add more under `texts:` in DbsdwLang's message files.
- Tests without Gradle: `tools/javac-tests.sh <module>` (Docker JDK); CI runs the real build.

## Survival tips (survival server)

**DbsdwTips** (`tips/`, depends on DbsdwLang, DbsdwSurvival and DbsdwProgress) replaces the Skript tip broadcast.

- 22 tips (`Tips.java`). Moment tips wait for their moment (first night or bed → `/sethome`, a death → `/back`,
  a full stack → `/shop`, a full inventory → `/sell`, the first quest claim → daily quests and tracking, a rank-up →
  `/profile`, ...); ladder tips come by themselves in catalog order after 10 minutes of play.
- Gentle (`Pacer.java`): nothing in the first 3 active minutes after login, at most one tip per 15 active minutes,
  none while AFK (3 minutes still) or within 30 s of PvP. A tip is done when the player runs its command (also before
  ever seeing it) or clicks **[Got it]**; a shown, not done tip comes back once, after 2 hours of play.
- Command tips only reach players who may run the command (`/tpa`, `/back`, homes are student perks); guests get the
  "Student perks" tip (verify on dbsdw.com, then `/link <code>`), done once they are in LuckPerms group `dbsdw`.
- Explanations in dialogs, styled like the Verfbom tutorial: Welcome (after the AuthMe login), Quests (first
  `/quests`) and Collections (first `/collections`). Picture cards come from the survival pack (font `dbsdw:guide`,
  drawn by `tools/survivalpack/cards.py` with vanilla sprites); without the pack the text only, Bedrock players get
  chat. Raise a version in `Intros.java` to show one to everyone again.
- The Welcome waits while DbsdwBridge's `%dbsdwbridge_gate%` is `closed` or `event` (opening event): not shown, not
  marked as seen. Who is online when it turns `open` gets it within 20 s. Without the bridge or PlaceholderAPI it
  never waits.
- `/tips`: every tip, hover for the explanation, click for the dialog. `/tutorial` (`/uitleg`): replay an explanation.
  Admin: `/tips trigger <player|*> <tip>`, `/tips reset <player>` (`dbsdwtips.admin`).
- State is one string in the player's PDC (`dbsdwtips:state`). Quests, collections and progress reach the plugin only
  through `survivalcore/Guide.java`; without DbsdwTips their menus open directly.
