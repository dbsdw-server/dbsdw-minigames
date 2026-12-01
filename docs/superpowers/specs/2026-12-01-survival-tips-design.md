# Survival tips and tutorials — design (2026-12-01)

Branch `tips` (from `origin/main` e301af9), worktree `../dbsdw-minigames-tips`. Target: survival server 4
(Folia, 9c30a937), built in one go, bot-checked there, deployed.

## Why

The survival tips are a Skript (`tips.sk`) that broadcasts one of 5 tips to everyone every 8–15 minutes, and
`leaderboards.sk` broadcasts a top list every 10 minutes. Players get the same lines over and over, whether they
already know them or not. The new features (quests, collections) have no explanation at all. The owner wants
tips that come when they fit the player's progress, never repeat once done, are gentle, and first-time
explanation dialogs in the style of the Verfbom tutorial. Everything in English and Dutch.

## Goals

- Tips per player, shown when they fit (a moment) or slowly in order (a ladder), each tracked as done.
- First-time explain dialogs with picture cards: Welcome (first join), Quests (first open), Collections (first open).
- `/tips`: a menu with every tip, readable anytime; hover = extra explanation, click = a bigger dialog.
- `/tutorial`: a menu to replay a first-time dialog.
- Remove `tips.sk` and the 10-minute leaderboard broadcast.

## Non-goals / anti-goals

- Not spam: a tip feed that fires too often or repeats a done tip is a failure even if it works.
- No army style; the survival look of DbsdwSurvival.
- Quests and collections must keep working when DbsdwTips is missing or disabled.
- The live survival server is not touched (cutover on 2026-12-15 is separate).

## Approaches (picked: A)

- **A. New `tips` module, plugin DbsdwTips** (picked by the owner). Owns tips, triggers, pacing, PDC tracking,
  `/tips`, `/tutorial`, the dialogs. Quests and collections reach it through a hook in DbsdwSurvival, so they do
  not depend on it. Card art goes in `survivalpack`. Matches the "separate plugins" setup.
- B. Everything inside DbsdwSurvival: no hook needed, but the core grows into a gameplay plugin and tips cannot be
  turned off alone.
- Dropped: keeping it in Skript (no dialogs, clumsy per-player tracking; it is what spams today).

## Decided by the owner

- Triggers: both moments and a slow ladder; gentle.
- Pace: nothing in the first 3 minutes after login, at most 1 tip per 15 minutes of active play, none while AFK
  or in combat, never a done tip again.
- Done: the player did the action, or clicked "Got it". A shown-but-not-done tip may come back once later.
- `/tips` shows all tips, readable, done ones with a check.
- `tips.sk` removed; its 5 tips move in. Leaderboard broadcast removed too.
- Dialogs at launch: Welcome, Quests, Collections. Picture cards in the survival pack, text-only without the pack.
- Welcome = what the server is about, quick rules, the shop. Other commands only as tips.
- Everyone sees the Welcome once (also existing players), on their next join after login.
- Tip list (21) as below.

## The tips

| # | id | Text points to | Trigger | Done when |
|---|----|----------------|---------|-----------|
| 1 | sethome | `/sethome` | first night (world time) or first bed click | runs `/sethome` |
| 2 | home | `/home` | 500+ blocks from their home(s) | runs `/home` |
| 3 | back | `/back` | first death | runs `/back` |
| 4 | tpa | `/tpa`, `/tpaccept` | 10 min played with another player online | runs `/tpa` |
| 5 | shop | `/shop` | holds a full stack of a sellable item | runs `/shop` (or alias) |
| 6 | sell | `/sell` | inventory full | runs `/sell` (or alias) |
| 7 | worth | `/worth`, `/worthtoggle` | after the shop tip is done | runs `/worth` |
| 8 | ah | `/ah` | after the sell tip is done | runs `/ah` (or alias) |
| 9 | order | `/order` | ladder | runs `/order` (or alias) |
| 10 | bounty | `/bounty` | first PvP kill or death by a player | runs `/bounty` |
| 11 | daily | daily and weekly quests | first quest claimed | opens the daily/weekly menu |
| 12 | track | track a quest | first quest claimed | tracks a quest |
| 13 | profile | `/profile`, ranks | first rank-up | runs `/profile` |
| 14 | team | `/team` | ladder | runs `/team create` or `/team join` |
| 15 | chunkloader | `/chunkloader` | ladder, from rank 3 | runs `/chunkloader` |
| 16 | stats | `/stats` | ladder | runs `/stats` |
| 17 | voice | voice chat mod | ladder | Got it |
| 18 | king | Kill the King | first event start while online | Got it |
| 19 | museum | the museum at spawn | ladder | Got it |
| 20 | language | `/language` | first join (after the Welcome) | runs `/language` or Got it |
| 21 | name | name changes not supported | ladder | Got it |
| 22 | student | student perks: verify on dbsdw.com, `/link <code>` | ladder, and a death (no `/back`) | in LuckPerms group `dbsdw`, or Got it |

Every tip has: a short chat line, a longer hover text, a dialog text (2–4 short paragraphs), an icon item.
Commands are matched on the typed command and its aliases (lower case, first word), so the bazaar Skript commands
need no change.

## Pacing rules (the "gentle" part)

- Active play = online and not AFK (no movement/look/chat for 3 minutes).
- A player has a tip clock: the next tip may come at earliest 15 active minutes after the last one, and never in
  the first 3 minutes after login or while combat-tagged (hit by or hit a player in the last 30 s).
- A moment tip that fires while the clock is not ready is queued (one per tip, kept while online) and shown when
  the clock allows, if it is still not done. Ladder tips only fill a free slot when no moment tip is queued.
- Shown and not done: may come back once, at the earliest 2 hours of play later. After that only in `/tips`.
- No tip while a dialog is open or in the first-time dialog flow.

## Chat line

```
 ✦ Tip  Use /sethome to save this spot as your home.   [More] [Got it]
```

Hover on the line = the longer text. `[More]` opens the tip dialog, `[Got it]` marks it done.

## Dialogs (copied from the Verfbom `TutorialDialogs`)

- Paper `Dialog` with `multiAction`: picture card (font `dbsdw:tips`, 8 strips of 9 px, drawn by a Pillow script
  in `tools/pack_src/` or the survival pack tool, survival look), text under it, buttons (two per row).
- Without the survival pack loaded (DbsdwSurvival knows the pack status) the card is left out: text only.
- Bedrock players (Floodgate/Geyser UUIDs): the dialog text in chat instead.
- Pages: Welcome 3 (the server, rules, shop), Quests 3 (book and tiers, daily/weekly, hand in/track/claim),
  Collections 2 (discover, levels and the category bonus). Buttons: Back / Next, last page "Let's go".
- Seen = an int version per dialog in the player's PDC (`dbsdwtips:intro_<id>`); raise the version in config
  to show it to everyone again.
- Welcome opens after the AuthMe login (and after the pack prompt has been answered or timed out).
- Tip dialog: the tip's icon, its dialog text, buttons "Got it" and "Close".

## The hook in DbsdwSurvival

- `Intros` service in DbsdwSurvival: `gate(player, id, Runnable open)`. Default runs `open` at once; DbsdwTips
  registers itself and shows the intro first when it was not seen, then runs `open` on "Let's go" / Escape.
  Quests and collections call it where they open their main book (command and `/profile` button).
- `Milestones.fire(player, key)` in DbsdwSurvival fires a Bukkit event; quests fire `quests.claim`,
  `quests.track`, `quests.daily_open`; progress fires `rank.up`. DbsdwTips listens.

## Menus

- `/tips`: DbsdwSurvival `Menu` look, one item per tip (its icon), name = short text, lore = longer text +
  "done ✔" or "not done yet", click = tip dialog. Pages if needed.
- `/tutorial`: a small menu (or dialog) with Welcome, Quests, Collections; click replays it.

## Storage

PDC per player (Folia-safe, travels with the player data): done set, shown-count per tip, last tip time (active
minutes), intro versions. Active minutes kept as a counter in PDC.

## Texts

`messages_en.yml` and `messages_nl.yml` in the module, each with its own version. Welcome "about": DBSDW survival
— survive and build, trade at the bazaar, climb from Beginner to Master with quests
and collections, Kill the King events. Rules from `EssentialsC/rules.txt` (respect, no griefing/stealing, no
cheats, no spam/ads, have fun) plus the name-change note.

## Update during the build (2026-12-01)

- The owner pointed at dbsdw.com/rules and the rest of the site. `/tpa`, `/back` and homes are **student perks**
  (verify on dbsdw.com, then `/link <code>`, LuckPerms group `dbsdw`). Command tips therefore only reach players who
  may run the command, and a 22nd tip, "Student perks", tells guests how to verify.
- The Welcome rules page summarises the site's rules and links to dbsdw.com/rules. The world border does not grow.
- Kill the King explains itself when it starts, so its tip is a ladder tip and `kingevent.sk` stays untouched.

## Removing the old broadcasts (server 4)

Back up `tips.sk` and `leaderboards.sk`, delete `tips.sk`, remove the `every 10 minutes:` block from
`leaderboards.sk` (keep `/forcelb`), `sk reload`.

## Left to the builder

Exact wording, icons, card drawings, the AFK and combat detection details, the shop "sellable" check (a fixed list
of common farmables is fine), menu layout.
