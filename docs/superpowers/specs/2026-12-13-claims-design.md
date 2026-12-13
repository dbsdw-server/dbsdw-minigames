# Claims: protected bases for players who give up raiding

Date: 2026-12-13. Branch `claims` (worktree `../dbsdw-minigames-claims`, from `origin/live-map`).

## Why

Survival (server 4, Folia) is a raiding server. Some players want a safe base. The owner's rule: **protection
costs your right to raid and to start fights**. A player who claims cannot raid other bases and cannot attack
other players, but can always fight back; while they are in a fight, their base is open to the people they are
fighting. Players who don't claim keep the server as it is: they raid unclaimed bases and fight freely.

Bases are found automatically (nobody has to learn a selection tool), staff confirm every detection, and only then
is the player offered the claim. The owner prefers too many small detections ("a 10x10 with a few blocks") over one
real build left unprotected.

## Goals

1. Automatic base detection from the block log, with the shared AI model as a second opinion.
2. Staff review of every detection and expansion: on staff.dbsdw.com/map (shown on the world map) and in Discord
   (buttons), Confirm / Deny.
3. After Confirm, the player gets a message with **Claim** / **No**. No (or ignoring it) = not claimed. Claim =
   the first time a tutorial dialog in the tips style explains the claim system.
4. In-game rules: claimed players can't raid or start fights, can fight back, combat opens their base to the
   enemy and the enemy's team.
5. Expansion detection: when a claimed team builds outside its claim, the same detect → staff → offer flow.
6. Price per chunk, exponential.
7. The live map's 3D view gets real Minecraft textures (owner: "REAL textures!!"), also used to check a base.

## Non-goals

- No manual selection tool (no golden shovel, no corners). `/claim request` only asks the detector to look.
- No automatic claims without staff confirmation, ever.
- No protection of unclaimed bases. Unclaimed vs unclaimed stays full raiding and PvP.
- No change to minigames (server 5).

## Anti-goals (would be a failure even if it works)

- A claimed player who can still raid or grief in any indirect way.
- A protection that can be used as a weapon: trapping someone, claiming land around someone, or opening a claimed
  base by tricking its owner.
- A raider who claims right after a raid to protect the loot, or unclaims for an evening of raiding and claims again.
- Lag on Folia: no sync database calls on region threads, no world scans on the global thread.

## Decisions by the owner (2026-12-13)

| Topic | Decision |
|---|---|
| Approach | A: new plugin DbsdwClaims for the rules; detection, review and Discord in the decider on node1 |
| Claim status | **Per team** (BetterTeams). Whole team claimed or unclaimed. |
| Combat opens the base to | **The enemy and the enemy's whole team** |
| Unclaim | Allowed with a cooldown: earliest 7 days after claiming; protection ends 24 h after the request |
| Trapping | Must be impossible, also "trap someone, then claim that spot" |
| `/claim escape` | Owner liked it: keep |
| Price | **Per chunk**, exponentially more expensive |
| Detection | Over-detect rather than miss; staff filter |

## The rules in detail

### Statuses

- **Unclaimed** (default): today's survival.
- **Claimed**: the team (or a player without a team) owns one or more claimed chunks and lives under the no-raid
  rules. A team without chunks left is still Claimed until it unclaims (status is a choice, not a side effect).
- **Unclaiming**: requested, 24 h countdown. Still Claimed for every rule, protection still on. Announced to the
  team and shown in TAB.

Who decides for a team: the BetterTeams **owner** (leader) clicks Claim / requests unclaim. Members get the offer
text too but their button says "ask <leader>". Players without a team decide for themselves.

Status is shown to everyone: a small shield before the name in TAB and above the head (placeholder
`%dbsdwclaims_status%`), so a raider knows who can't hit first and a claimed player knows who may.

### Team changes (loopholes closed)

- **Join**: a player can only join a team with the same status. A Claimed player joining an unclaimed team is
  refused; an Unclaimed player joining a claimed team must accept ("you become Claimed: no raiding, no first
  hits") and the raid cooldown below applies.
- **Leave / kicked**: a player leaving a claimed team stays **Claimed personally** (with the team's claim date) so
  leaving is never a shortcut to raiding. Their own unclaim follows the normal 7 d / 24 h rule.
- **Disband**: the leader's chunks stay with the leader as a solo claim; other members stay Claimed personally.
- **Raid cooldown before claiming**: whoever raided in the last 24 h (broke another player's base block or opened
  another player's container, see "base block" below) can't become Claimed yet; the offer says when. Stops
  "raid, then claim to keep the loot".
- **Re-claim after unclaiming**: a team can claim again no earlier than 7 days after its protection ended. Stops
  "unclaim for a raid night, claim the next morning".

### What a claimed player cannot do (no raiding)

Outside their own claim, against other players' things:

- Never open, break, or take from another player's container (chest, barrel, shulker, hopper, furnace, dispenser,
  dropper, brewing stand, crafter, decorated pot, chiseled bookshelf, item frame, armor stand, lectern, jukebox),
  never ride/kill another player's named or tamed animals, never break another player's bed/door/sign.
- Never break a **base block** of another player: a block placed by another player that is within 8 blocks of a
  marker (container, bed, furnace, crafting table, door, enchanting table, anvil, respawn anchor) that player or
  their team placed, or lies inside a detected (pending/confirmed) base.
- **Anti-trap**: they **may** break another player's block that is either placed less than 15 minutes ago, or not a
  base block (e.g. a dirt pillar or a wall in the open). A trap wall is always one of those two.
- No TNT, end crystals, respawn anchors or beds in the Nether/End used as explosives outside their own claim; no
  lava/fire/buckets, wither spawning, or flint and steel within 8 blocks of another player's base block or of a
  player who isn't fighting them.

### Fighting

- **Claimed players can't hit first.** All damage a claimed player causes to another player is cancelled unless
  that player is their **enemy**: melee, bows/crossbows, tridents, splash/lingering potions with harmful effects,
  their tamed wolves, fishing-rod pulls, lava/fire they placed, TNT they lit, knock-back from a cancelled hit.
- Someone becomes the claimed player's enemy by hitting them first. An unclaimed player may hit anyone.
- **Combat** starts only when the claimed player **hits back** (both sides have hit). Owner's words: "if someone hits
  you and you hit back you are in combat". So an AFK claimed player who is attacked never opens their base: they
  can be killed, but not raided.
- Combat is between the two **teams**: when A (claimed) and B have both hit, A's whole team may hit B's whole team
  and the other way round (fighter + team, owner's choice).
- Combat lasts **30 s after the last hit** between the two teams. It ends at once when the claimed side's fighter
  dies (killing the owner does not keep the base open for looting).
- **During combat**, the enemy team may break and place blocks and open containers in the claimed team's chunks.
  Explosions, fire and liquids stay blocked in claims even then (they can't be traced to one fighter reliably and
  would outlive the fight).
- **Combat logging**: quitting during combat kills the player (items drop where they stood).
- **No escape commands during combat**: `/claim escape`, `/home`, `/spawn`, `/tpa`, `/back`, `/warp`, `/rtp` are
  blocked for both sides while in combat (command pre-process; list in config).
- Two claimed teams can never start a fight with each other.
- **Kill the King** (`kingevent.sk`, LuckPerms group `king`): the current King is fair game. Anyone may hit the
  King and the King may hit anyone back, claimed or not. That alone never opens a base: a base only opens through
  the normal combat rule (both sides hit). Owner's choice, 2026-12-13.

### What a claim protects (chunks of a claimed team)

Against everyone outside the team, unless they are an enemy in combat (see above):

- Block break and place, buckets in and out, flint and steel, bone meal on others' blocks, crop trampling.
- Interaction: containers, doors, trapdoors, gates, buttons, levers, pressure plates, beds, anvils, item frames,
  armor stands, lecterns, note blocks, repeaters/comparators.
- Entities: animals, villagers, item frames, armor stands, paintings, minecarts/boats in the claim can't be hurt or
  taken by outsiders.
- Explosions (TNT, creepers, crystals, beds, anchors, withers, ghast fireballs) don't break blocks in claims.
- Borders: pistons can't push or pull across a claim edge, liquids don't flow into a claim from outside, fire
  doesn't spread in, hoppers/hopper minecarts outside can't pull from containers inside, dispensers outside can't
  place or pour into a claim, end portal/ender pearl landings are allowed (movement is never blocked).
- Endermen and other mobs can't pick up or change blocks in claims (except crop growth).

Walking through a claim is always allowed. Claims protect blocks, not space.

### Trapping, every way we found

| Trick | Fix |
|---|---|
| Wall someone in outside any claim (trapper unclaimed, victim claimed) | Victim may break fresh (< 15 min) or non-base blocks |
| Trap inside a claim | Outsiders can't place blocks in a claim; team members can break anything in their own claim |
| Trap someone, then claim that spot | No instant claims: every claim and expansion needs staff Confirm; a claim or expansion is refused while another player stands in the chunk, or when the chunk holds blocks placed by a non-member (staff see the reason) |
| Ring of claimed chunks around a base | Staff review; detection only proposes chunks with the team's own blocks; new claim chunks must touch the team's existing claim or a detected base |
| Enemy places blocks in a claim during combat | After combat the team can break them (own claim) |
| Anything we didn't think of | `/claim escape` (below) |

### `/claim escape`

For a player standing inside (or within 2 blocks of) a claim that isn't theirs, not in combat: stand still 5 s,
then teleport to the nearest safe spot outside every claim that isn't theirs (solid floor, two air blocks, no
lava/fire, not inside a WorldGuard region with entry deny), search up to 48 blocks around. Cooldown 10 min.
Cancelled by moving or taking damage. Never usable as a general teleport: no target can be chosen.

### Price

Per chunk (16x16, full height, any of the three worlds). The first **2 chunks are free** (a small base often sits on a chunk
border), every chunk after that costs 1.5x the previous: 500, 750, 1125, 1688, ... (`price.start`, `price.factor`,
`price.free-chunks` in config). Paid by the leader via Vault (EssentialsC economy) when they click Claim. If the
leader can't pay for every offered chunk, they pick which chunks in the claim dialog (cheapest first is the
default); the rest stay unprotected and are offered again by the next expansion detection. Unclaiming refunds
nothing.

### Where claims are not possible

Inside or within one chunk of a WorldGuard region (spawn, museum, shop, event areas). Claims work in the survival
**overworld, Nether and End** (owner 2026-12-13: "and end"; the End is closed on server 4 today via `allow-end:
false`, claims there simply wait until it opens). Chunk price and free chunks count over all three worlds together.

## Detection, review, offer

### Detector (decider, node1)

- Works in all three worlds (overworld, Nether, End).
- Reads CoreProtect's MySQL `survival_coreprotect` (`co_block`, `co_user`, `co_world`, `co_material_map`) with a
  read-only user, incrementally (last `rowid` seen), every 10 minutes.
- Keeps, per overworld chunk, the **surviving player-placed blocks** (placed and not broken since) with placer
  and time, and the markers among them.
- A **candidate base** = a cluster of chunks (8-neighbours) where one player or team has at least 12 surviving
  placed blocks in a 16x16 area, or 1 marker plus 6 blocks. Deliberately low: "rather a 10x10 than a whole build
  unprotected". Owner = the team (BetterTeams, read from its SQL tables) of the player who placed most of them.
- A **rule score** (blocks, markers, beds, enclosure, time spent nearby from Pulse sessions) decides the order in
  the queue; the shared model (`/v1/decide`, low priority) adds a one-line opinion ("looks like a base: bed,
  chests, walls" / "probably a bridge/pillar") shown to staff. The model never decides alone.
- **Expansion**: a claimed team's surviving blocks in unclaimed chunks touching its claim (or touching a confirmed
  base of the team) become an expansion candidate.
- Chunks are refused (and staff see why) when: they hold blocks of a non-member (≥ 3 surviving, placed by
  another team), they're near a WorldGuard region, or they're claimed by another team.
- `/claim request` (in game) asks the detector to look at the player's chunk now.

### Staff review

- **Map** (staff.dbsdw.com/map): the 2D map only draws the overworld (a top-down view of the Nether shows the
  bedrock roof), so Nether and End bases are in the side list with the world name and open straight in the 3D view
  (near box from that dimension's region files, cut off above the base). Overworld detections drawn as chunk outlines: pending yellow, confirmed blue, claimed green,
  denied grey, refused chunks hatched red. A side list "Bases" with Confirm / Deny, owner, blocks, markers, the
  model's line, and a button to open the 3D view at that base.
- **Discord**: new private channel `#base-claims` (the bot can create it; the owner moves it into the staff
  category, as with #anticheat-review). One post per detection with a top-down picture (overworld: map tile crop
  with the chunk outlines; Nether/End: top-down of the near box cut off just above the base), owner, chunk count and price, the model's line, buttons **Confirm**, **Deny**, **Open map**.
  The post is edited when the case is handled on the site (and the other way round), like the cheat cases.
- Staff can also untick single chunks before confirming (site only).

### Offer (plugin)

- Confirmed detection → command `claims.offer` through the existing `/commands?server=survival` queue → plugin
  stores it, and the leader (or solo player) gets, when online (or at next join):
  a chat message with **[Claim]** **[No]** and a dialog (tips look) listing the chunks, the price and the rules
  in three lines. Other team members get an info line.
- No / closing / ignoring for 7 days → offer expires, chunks not claimed. `/claim offers` shows open offers.
- **Claim**, first time for this team: the tutorial dialog (tips style, picture cards, EN/NL via DbsdwLang):
  1. What a claim protects. 2. The deal: no raiding, no first hits. 3. Fighting back and combat. 4. `/claim escape`.
  5. Unclaiming and costs. Last button: "I understand, claim" (only then is the status set and money taken).
- Bedrock players (Geyser): same flow with the chat buttons and a Floodgate form fallback, as DbsdwTips does.

### Commands

Players: `/claim` (status, chunks, cooldowns), `/claim offers`, `/claim request`, `/claim escape`,
`/claim unclaim` (leader), `/claim map` (link-free: shows the chunk borders around you with particles for 30 s).
Staff: `/claimadmin info|status <team|player> <claimed|unclaimed>|remove <chunk>|give <team> <chunk>|combat <p>`.
All staff actions also logged to the decider.

## Live map 3D with real textures

- The live map's 3D view (`map3d.js`, stepped height field with flat colours) switches to the textured renderer
  the replay already has (`world3d.js`: Minecraft atlas from the client jar, real block models, LOD).
- Far: the surface cache tiles meshed with the atlas textures (textured up to ~256 blocks from the camera, flat
  atlas colours beyond).
- Near: when staff open a base (or zoom in on a spot), the decider builds the full-block box around it from the
  saved world (the replay's near box, 128 x 192 x 128) plus the live block changes on top, so the base is seen as it
  really is.
- Memory: built in `dbsdw-terrain` (separate container), never in `dbsdw-watch` (already near its cap).

## Data

- Plugin (server 4): `plugins/DbsdwClaims/claims.db` (SQLite, async writer): teams/players status, claim dates,
  chunks, offers, combat log, raid marks. Placement times for the 15-minute rule: chunk PersistentDataContainer
  (packed position → placer + time, pruned after 15 min). "Placed by another player" for older blocks: async
  CoreProtect lookup per chunk, cached while the chunk is loaded near a claimed player; until the answer is there,
  a claimed player's break of a possibly-foreign block is refused with "checking, try again".
- Decider: `data/claims/` (detections, decisions, offers sent), same atomic-write style as cases.
- Plugin ↔ decider: plugin pushes claim changes (`POST /claims/state`), decider pushes offers via `/commands`.

## Constraints

- Folia: every block/entity check on the owning region thread, from event data only; DB and HTTP async.
- Memory on node1: detector runs in `dbsdw-watch` (pure Python, chunk index on disk), 3D builds in `dbsdw-terrain`.
- English primary, Dutch via geo (DbsdwLang); new texts raise the messages version.
- CoreProtect stays the source of truth for who placed what; it is already on MySQL.

## Decided after the first write-up

- Kill the King: the King is fair game (above).
- Claims in overworld, Nether and End.
- Treated as calls by the builder (owner can still change them): raid cooldown 24 h before claiming, re-claim
  7 days after protection ended, kill on combat-log, escape commands blocked in combat, shield in TAB, offers expire
  after 7 days, first 2 chunks free then 500 x 1.5^n.

## Approaches considered

- **A (chosen)**: DbsdwClaims plugin for the rules, detection + review + Discord in the decider. Reuses the block
  log history, the staff site, the bot, the model and the command queue.
- B: detection in the plugin from live events. Faster, but no history of bases built before, memory on Folia, and
  the site would still need a link to it.
- C: GriefPrevention/Lands plus our rules. Weak Folia support; their trust and PvP models don't fit per-team
  status and combat-opened bases.

## Left to the builder

Exact SQL and indexes on CoreProtect, cluster thresholds after a dry run on the live data (staff should see a few
dozen detections at the start, not thousands: the first run only proposes bases touched in the last 30 days),
dialog art, particle style, config names, test strategy.
