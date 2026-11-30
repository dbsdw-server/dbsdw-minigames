# Bilingual servers: English primary, Dutch where we can (design)

Date: 2026-11-30. Status: draft for owner approval. Owner decisions are marked **(owner)**, everything else is
a call by the author that the owner can overturn.

## Intent

The DBSDW servers (survival on Folia, panel server 4; minigames on Paper, panel server 5) speak Dutch today in
the minigames and mixed Dutch and English on survival. The owner wants both servers **English primary, with Dutch
supported as far as possible**, and wants Dutch chosen by geolocation. Reason: more non-Dutch players are expected,
and Dutch and Belgian players must keep a Dutch experience.

## Goals

- A player sees English by default and Dutch when a Dutch signal says so, on both servers.
- Minigames (core, paintball, chess, valvloer, verstoppertje) are fully bilingual.
- Survival is bilingual wherever a plugin can be made per-player, and bilingual-by-text ("EN / NL" lines) where it cannot.
- One language choice per player, shared by both servers.
- Survival is ready for the reset launch **(owner)**, which is **15 December 2026**; see "Launch risk".

## Non-goals and anti-goals

- No languages beyond English and Dutch **(owner)**. The loader may still accept a third file later, but nothing is built for it.
- Nothing outside the game **(owner)**: no Discord, website, signs, books or NPC name work. Holograms count as in-game
  and are covered where they take placeholders.
- No translation of player chat.
- Anti-goal: a player's IP is never stored or logged. Only the resulting language is kept.
- Anti-goal: a missing translation must never show a raw key in game.

## Detection rule **(owner)**

A player gets **Dutch if the IP country is NL or BE, or the Minecraft client language is `nl*`**. Otherwise English.
An explicit `/language en|nl` choice overrides both and is saved. Automatic detection runs again on every join until an
explicit choice exists, so a VPN or a trip abroad does not stick.

Before login only geo is available (the client language arrives later), so MOTD and our own kick screens use geo only.

## Constraints found in the code and on the servers

- `DbsdwBridge` runs on survival only. Server 5 runs `MinigameCore`, so the language service cannot live in the bridge.
  It becomes its own module and plugin, **DbsdwLang**, installed on both servers.
- `Messages.get(key, resolvers)` has no player argument. 430 call sites in 48 files use it. About 10 texts are hardcoded
  ("Only players can use /x"). Some `messages.raw()` strings are baked in at startup (mode names, chess bot names,
  the Discord leave text).
- Every plugin's `messages.yml` carries a `version`; texts only reach a server whose file is older when it is raised
  (see the messages-version-bump memory). Each language file needs its own version.
- Survival today: AuthMe already has `perPlayerLocale: true` with `messages_nl/en` files. EssentialsC is one language for
  the whole server (`lang/nl_NL.json` exists). TAB, FancyHolograms, LiteBans and LPC are English. Skript (24 scripts,
  202 send lines), DbsdwLink, MiniMOTD line 2 and the WorldGuard "Welkom" greeting are Dutch.
- Survival is reached directly (no proxy); minigames is reached by Minecraft transfer. Whether each server sees the
  client's real IP behind node1's Docker network must be checked before anything depends on geo.
- The survival live server is not touched without the owner's go. Work happens on the test setup first.
- Node1 has little free RAM; the geo database must be small and read from disk, not held as a big heap structure.

## Approaches considered

1. **A. Viewer-aware lookups.** `Messages.get(player, key)`; the call sites pass the viewer, broadcasts loop per viewer.
   Explicit, easy to test, touches all 430 call sites.
2. **B. Adventure translation.** `get` returns a translatable component that Paper localizes per recipient on send,
   broadcasts included. Few call-site changes. Risks: mapping the MiniMessage `TagResolver` placeholders onto
   translation arguments, and whether item names, lore and menu titles are localized.
3. **C. Resource-pack `lang` files.** The client translates. Needs every player to accept the pack and does nothing for
   server-side strings. Rejected as the main route.

Chosen: **decided by a half-day spike** (phase 0) on a handful of real messages (title, item lore, menu title,
broadcast, placeholder). If B works for all of them, take B and keep an A-style lookup only for `raw()` strings.
Otherwise take A. Both share the same service, files and tests, so the choice only affects how call sites are migrated.

## Design

**DbsdwLang (new module, installed on both servers)**
- `LanguageService`: `Lang of(Player)`, `Lang of(UUID)`, `setChoice`, `Lang detect(...)`. Exposed through the Bukkit
  `ServicesManager`; core and the games depend on it softly with an English fallback.
- Detection: saved choice, else client locale `nl*`, else geo NL/BE, else English.
- Geo: the free **DB-IP Lite country** database, read with the MaxMind `mmdb` reader shaded into the plugin. No network
  call per join and no IP stored. A monthly refresh task keeps the file current. DB-IP Lite is CC-BY 4.0, so the
  attribution line goes in the repository's credits.
- Persistence: a small local file per server for the explicit choice. The explicit choice crosses the transfer in a
  Minecraft transfer cookie (`dbsdw:lang`); both servers re-run auto detection themselves, so only the explicit
  choice needs to travel. A shared database table is the fallback if cookies prove unreliable.
- `/language` (alias `/taal`): shows and sets the choice, tab-completes `en` and `nl`.
- PlaceholderAPI expansion: `%dbsdwlang_lang%` and `%dbsdwlang_msg_<key>%`, rendered for the viewer, for TAB,
  FancyHolograms, EssentialsC and chat formats.
- Pre-login: a `PaperServerListPingEvent` listener picks an English or Dutch MOTD by the pinger's IP; our own
  kick screens pick by geo. Third-party kicks (LiteBans, AntiVPN, whitelist) use bilingual "EN / NL" text.

**Message files**
- `messages.yml` is renamed to `messages_nl.yml` as it stands. A new `messages_en.yml` is written by the author in the
  woodland tone and proofread by the owner. Each carries its own `version`.
- Lookup chain: viewer language, then English, then Dutch, then a loud log line and the key. The bundled defaults act
  as the final fallback, so no raw key reaches a player.
- A unit test per plugin asserts that `en` and `nl` have the same keys and the same placeholder sets, and that every
  `messages.get` key used in code exists.

**Minigames**
- Migrate core, paintball, chess, valvloer, verstoppertje by the chosen approach. The ~10 hardcoded texts become keys.
  `raw()` strings baked in at startup become keys resolved per viewer.
- Queue notifications and similar broadcasts render once per language, not once per player.

**Survival**
- AuthMe: keep `perPlayerLocale`, set the fallback `messagesLanguage` to `en`.
- TAB, FancyHolograms, the Essentials leave line: switch to the `%dbsdwlang_msg_<key>%` placeholders, after the spike
  confirms each plugin resolves placeholders per viewer.
- DbsdwLink: move its messages onto the service.
- Skript: a `tr(player, key)` function over language files for the 202 lines; or skip it if the Java Bazaar rewrite
  lands first.
- EssentialsC and LiteBans: server-wide only, so they stay English and their key messages get bilingual lines.
- MiniMOTD is replaced by our ping listener for the language-dependent line.
- WorldGuard greeting: bilingual line.

## Phases

0. **Spike (about half a day).** Real client IPs on both servers; approach A or B; per-viewer placeholders in TAB and
   FancyHolograms; transfer cookie round trip; mmdb memory use on node1.
1. **DbsdwLang.** Detection, `/language`, cookie, placeholders, ping listener, tests with an injected fake geo resolver.
2. **Minigames migration** and English texts.
3. **Survival** on the test setup, then live on the owner's go.
4. Deploy: raise each file's version; follow the server-5 deploy steps; survival by the cutover runbook.

## Testing

- Unit: detection rule table (saved choice, client locale, geo, conflicts), key and placeholder parity, fallback chain.
- Integration: the e2e bot with a set client locale; geo is covered by injecting a resolver, since a bot has no real
  country.
- Manual: owner checks the English tone and a Dutch player's path on each server.

## Launch risk

The owner wants survival ready for the reset launch on 15 December 2026 (15 days after this design). The Folia runbook
changes many things on launch day. Mitigation: phases 0, 1 and the survival items that need no per-player logic
(AuthMe fallback, MOTD, bilingual lines) come first; Skript and the Bazaar come last and may slip past launch without
blocking it. The owner decides whether those slip.

## Left to the builder

File layout of the new module, the exact cookie key, the geo refresh schedule, the wording of the English texts,
the order of games within phase 2, and which Skript scripts to convert first (by player visibility).
