# Bilingual servers: results (2026-11-30)

Branch `language`, CI green. Spec: `docs/superpowers/specs/2026-11-30-bilingual-design.md`.

## Spike result: approach B (translation by Paper), with explicit rendering where Paper does not translate

Paper's packet encoder translates every outgoing component using the channel attribute `adventure:locale`.
DbsdwLang overwrites it with the detected language (`LocaleOverride`, reflection, logged once if it fails) and
registers each plugin's texts as an Adventure `MiniMessageTranslationStore` (`TranslationBundle`).

Checked on a real client (bot, client language en_US) on server 4 (Folia) and server 5:

| Where | Translated by Paper? |
|---|---|
| Chat, titles, action bars, boss bars, inventory titles | yes (Dutch for a Dutch choice, English client) |
| Item names and lore | **no**: the client shows the raw key; DbsdwLang renders them (menu open, slot change, item creation) |
| Dialogs (tutorial), plain strings, `PlainTextComponentSerializer` | no: use `messages.get(viewer, ...)` |
| TextDisplay, entity names, scoreboard | not tested; they use the same packet path as chat, so expected yes |

The language also survives the server hop: the explicit choice travels in the `dbsdw:lang` cookie, read in the
configuration phase, so the first items on the other server are already in the right language.

## Deployed on the test servers (not live)

- Server 4 (Folia survival test): DbsdwLang, DbsdwBridge (new texts), TAB / FancyHolograms / DbsdwLang MOTD patched by
  `tools/survival-language-config.py` (backups `*.bak-lang`, originals also in node1 `/root/lang-backup-3011/s4-config`).
- Server 5 (minigames test): DbsdwLang, MinigameCore, Paintball, Chess, Valvloer, Verstoppertje.
- Old jars and data folders: node1 `/root/lang-backup-3011/` (bridge) and `/root/lang-backup-3011/s5/` (server 5).
- Test bots `LangBot`, `LangBot2` were removed from AuthMe and the whitelist; the viaproxy container is stopped.

## Not done

- Skript: checked after the first report (which was wrong to call it Dutch-only). The Bazaar scripts already have their own
  bilingual layer: about 650 `bzT("nl", "en")` calls, a per-player choice in `{bazaar::lang::<uuid>}` ("en", else Dutch),
  chosen in `/shop` (Taal · Language) or `/shop taal`. It is not connected to DbsdwLang: an unset player is Dutch there,
  whatever DbsdwLang says (**linked afterwards, see below**). Texts that do not use `bzT` (about 190 lines, translated afterwards, see below): `bazaar_admin` (88, staff), `kingevent` (54, mixed
  Dutch/English broadcasts), `maintenance` (19), `serverstart` (14), `leaderboards` (7), `bazaar_catalog` (6), `tips` (3),
  `bazaar_recipes` (2), `opgear` (1).
- Linked on server 4 with `tools/bazaar-language-link.py` (`bazaar_core.sk`, `bazaar_gui.sk`; originals in node1
  `/root/lang-backup-3011/skript/`): a player without a Bazaar choice gets `placeholder "dbsdwlang_lang"`, so the shop
  follows DbsdwLang and `/language`; the shop's own language button still wins ("nl" is now saved explicitly).
  Skript loaded "All scripts loaded without errors" (379 structures). A bot saw "Building & Decor" after `/language en`
  and "Bouwen & Decoratie" after `/language nl`.
- The single-language Skript lines (about 190) were translated afterwards: `kingevent`, `maintenance`, `serverstart`, `leaderboards`,
  `tips`, `opgear` and `bazaar_admin` now show every text in Dutch or English per player (`bzT`, `bzBroadcastT`, a per-player loop
  for titles, action bars and kicks); the console always sees Dutch. `bazaar_catalog` and `bazaar_recipes` only had console log
  lines, left as they are. Applied with `patch -p1 < tools/skript-language-texts.patch` in the scripts folder, after
  `tools/bazaar-language-link.py`. Deployed on server 4; `sk reload all` loaded without errors and the console showed the
  Dutch output of `/forcelb`, `/maintenance`, `/borderstatus` and `/kingevent`. The English paths were not exercised with a client.
- DbsdwLink messages, the WorldGuard "Welkom" greeting, LiteBans and EssentialsC texts (server-wide languages): unchanged.
- TAB and FancyHolograms rendering per viewer was not checked with a client (the placeholders resolve; both plugins
  evaluate placeholders per player).
- The queue notification on survival names modes in English (the status feed carries one name per queue).
- Live survival (server 2 / the 15 December cutover) is untouched. For the cutover add DbsdwLang next to DbsdwBridge
  (the bridge now depends on it) and run `tools/survival-language-config.py` on the server's plugins folder.
