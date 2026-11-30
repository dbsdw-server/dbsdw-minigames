# Bilingual servers Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** English-primary servers where players with a Dutch signal (IP country NL/BE or client language `nl*`, or an explicit `/language nl`) see Dutch, on both minigames and survival.

**Architecture:** A new plain module and plugin `lang` (**DbsdwLang**, installed on both servers) owns detection, the saved choice, `/language`, the transfer cookie, PlaceholderAPI placeholders and the language-dependent MOTD. A `LangMessages` loader in the same module reads `messages_en.yml` and `messages_nl.yml` per plugin with the chain viewer language, English, Dutch, key. Core, the games and the bridge depend on it and look up text per viewer.

**Tech Stack:** Java 25, Paper API 26.3, Adventure MiniMessage, JUnit 6, MaxMind `mmdb` reader (`com.maxmind.db:maxmind-db`) shaded in, DB-IP Lite country database.

**Spec:** `docs/superpowers/specs/2026-11-30-bilingual-design.md`

## Global Constraints

- English primary, Dutch second, no other languages. Language codes are the strings `en` and `nl`.
- Dutch if IP country is `NL` or `BE`, or client locale language is `nl`; a saved `/language` choice overrides both; auto detection runs again on every join while no choice is saved.
- A player's IP is never stored or logged; only the resulting language is.
- A missing translation never shows a raw key to a player: chain is viewer language, then `en`, then `nl`, then the key plus one WARN log line per key.
- Each `messages_*.yml` carries its own `version:`; raise it with every text change (core, paintball, chess, bridge, valvloer, verstoppertje).
- `en` and `nl` files have identical keys and identical `<placeholder>` sets (tested).
- Survival live is not touched without the owner's go. Reset launch is 2026-12-15.
- Commits add exact paths (`git add <paths>`), never `commit -a`. Work in worktree `../dbsdw-minigames-lang`, branch `language`.
- No attribution of the model in any pushed artifact.

## Review Focus

- Player joins with client locale `nl_be` from a non-NL/BE IP: Dutch. With locale `en_us` from a BE IP: Dutch. With locale `fr_be` from a BE IP: Dutch.
- Player has an explicit `en` choice but a Dutch IP: English, on both servers after a transfer.
- Geo database missing or unreadable: players get English (or their client locale), the plugin still enables, one WARN is logged.
- Loopback, private and IPv6 addresses (Docker NAT shows `172.x`): resolve to unknown, never throw.
- A `messages_nl.yml` that lacks a key present in `messages_en.yml`: the English text shows, not the key.
- Broadcast to a mixed audience renders once per language, not once per player.

---

### Task 1: `lang` module with `Lang` and the detection rule

**Files:**
- Create: `lang/build.gradle.kts`, `lang/src/main/java/be/dbsdw/minigames/lang/Lang.java`, `.../LanguageDetector.java`
- Create: `lang/src/test/java/be/dbsdw/minigames/lang/LanguageDetectorTest.java`
- Modify: `settings.gradle.kts` (add `"lang"` to `include(...)`)

**Interfaces:**
- Produces: `enum Lang { EN, NL; String code(); static Optional<Lang> parse(String) }`
- Produces: `final class LanguageDetector { static Lang detect(Optional<Lang> saved, String clientLocale, Optional<String> country) }`; `clientLocale` like `nl_be` or `""`, `country` is an ISO 3166 alpha-2 code.

- [ ] **Step 1: Write the failing tests** in `LanguageDetectorTest`:
  `savedChoiceBeatsEverything` (saved `EN`, locale `nl_nl`, country `NL` gives `EN`), `dutchClientAnywhere` (`nl_be`, country `US` gives `NL`), `englishClientDutchIp` (`en_us`, `NL` gives `NL`), `belgianFrenchClientBelgianIp` (`fr_be`, `BE` gives `NL`), `nothingKnownIsEnglish` (`""`, empty gives `EN`), `foreignIsEnglish` (`de_de`, `DE` gives `EN`), `countryIsCaseInsensitive` (`nl` lower-case country gives `NL`), `parseAcceptsEnNlAnyCase` and `parseRejectsOther`.
- [ ] **Step 2: Run to verify failure** (class missing).
- [ ] **Step 3: Implement** `Lang` and `LanguageDetector.detect` exactly per the Global Constraints rule; locale language is the text before the first `_` or `-`, lower-cased.
- [ ] **Step 4: Run to verify pass.** Command: see "How to run tests" at the end.
- [ ] **Step 5: Commit** `lang/` and `settings.gradle.kts`: `git commit -m "lang: Lang and the detection rule"`.

### Task 2: Geo country lookup

**Files:**
- Create: `lang/src/main/java/be/dbsdw/minigames/lang/GeoCountry.java`, `MmdbGeo.java`
- Test: `lang/src/test/java/be/dbsdw/minigames/lang/MmdbGeoTest.java`
- Modify: `gradle/libs.versions.toml`, `lang/build.gradle.kts`

**Interfaces:**
- Produces: `interface GeoCountry { Optional<String> countryOf(java.net.InetAddress address); }`
- Produces: `final class MmdbGeo implements GeoCountry, AutoCloseable { static MmdbGeo open(java.nio.file.Path mmdb) throws IOException; static GeoCountry none(); }`. `none()` always returns empty.

- [ ] **Step 1: Tests:** `loopbackPrivateAndLinkLocalAreUnknown` (127.0.0.1, 10.1.2.3, 172.18.0.2, 192.168.0.1, `::1`, `fe80::1` give empty), `none()` gives empty, `openMissingFileThrowsIOException`. A small test `.mmdb` fixture is generated in the test with MaxMind's writer is not available; instead the lookup test for a real country runs only when system property `geo.mmdb` points to a database (`@EnabledIfSystemProperty`), asserting `8.8.8.8` gives `US` and a known NL address gives `NL`.
- [ ] **Step 2: Run to verify failure.**
- [ ] **Step 3: Implement** with `com.maxmind.db.Reader` opened in memory-mapped mode (`FileMode.MEMORY_MAPPED`), reading `country.iso_code`; special-use addresses short-circuit before the reader.
- [ ] **Step 4: Run to verify pass.**
- [ ] **Step 5: Commit.**

### Task 3: Saved choice store and transfer cookie codec

**Files:**
- Create: `lang/src/main/java/be/dbsdw/minigames/lang/ChoiceStore.java`, `CookieCodec.java`
- Test: `ChoiceStoreTest.java`, `CookieCodecTest.java`

**Interfaces:**
- Produces: `final class ChoiceStore { ChoiceStore(Path file); Optional<Lang> get(UUID); void set(UUID, Lang); void clear(UUID); }` backed by a YAML file `choices.yml` (uuid to code), written atomically, thread-safe.
- Produces: `final class CookieCodec { static byte[] encode(Lang); static Optional<Lang> decode(byte[]) }`, bytes are the UTF-8 code; anything else decodes to empty.

- [ ] **Step 1: Tests:** set/get/clear round trip across a new `ChoiceStore` instance on the same file; a corrupt file yields empty without throwing; `decode` of `null`, empty, `"fr"` and 1 MB of bytes gives empty.
- [ ] **Step 2-4: fail, implement, pass.**
- [ ] **Step 5: Commit.**

### Task 4: `LangMessages` loader with the fallback chain

**Files:**
- Create: `lang/src/main/java/be/dbsdw/minigames/lang/LangMessages.java`
- Test: `LangMessagesTest.java`

**Interfaces:**
- Produces: `static LangMessages LangMessages.load(JavaPlugin plugin)`; loads `messages_en.yml` and `messages_nl.yml` from the jar and the data folder, with the existing version-bump-and-backup behaviour per file (copy the semantics of `core/.../Messages.java`, applied per language).
- Produces: `Component get(Lang lang, String key, TagResolver... r)`, `String raw(Lang lang, String key)`, `Set<String> keys(Lang lang)`.
- Chain per key: `lang`, then `EN`, then `NL`, then the key; the key case logs one WARN per key per run.

- [ ] **Step 1: Tests** (use `YamlConfiguration` from strings through a package-private constructor `LangMessages(YamlConfiguration en, YamlConfiguration nl, Logger log)`): English key missing in nl falls back to en text; key missing in both returns the key and logs once; placeholders resolve; `keys(EN)` equals the flattened yaml keys.
- [ ] **Step 2-4: fail, implement, pass.**
- [ ] **Step 5: Commit.**

### Task 5: Parity test helper

**Files:**
- Create: `lang/src/testFixtures` is avoided; the helper is a public class `be.dbsdw.minigames.lang.MessageParity` in `lang/src/main`: `static List<String> problems(YamlConfiguration en, YamlConfiguration nl)` returning human-readable lines for keys present in only one file and for keys whose `<tag>` sets differ (tags like `<queued>`, ignoring colour tags `<red>`, `</red>`, `<#RRGGBB>`, `<bold>`, `<gray>`, `<white>`, `<newline>`, `<font:...>`, `<click...>`, `<hover...>`).
- Test: `MessageParityTest.java`

- [ ] **Step 1-4:** tests for each problem kind and for equal files (empty list); implement; pass.
- [ ] **Step 5: Commit.** Each plugin module later adds one test that loads its two files from `src/main/resources` and asserts `problems(...)` is empty.

### Task 6: DbsdwLang plugin: service, join flow, `/language`, cookie

**Files:**
- Create: `lang/src/main/java/be/dbsdw/minigames/lang/LangPlugin.java`, `LanguageService.java`, `LangCommand.java`, `JoinListener.java`; `lang/src/main/resources/plugin.yml`, `config.yml`, `messages_en.yml`, `messages_nl.yml`
- Test: `LanguageServiceTest.java`

**Interfaces:**
- Produces: `public final class LanguageService { Lang of(Player); Lang of(UUID); void choose(UUID, Lang); void clearChoice(UUID); static LanguageService fake(Function<UUID, Lang>) }`, registered with `ServicesManager`. `of(UUID)` of an unknown offline player returns `EN`.
- Behaviour: on `PlayerJoinEvent`, read the cookie `dbsdw:lang` (`Player#retrieveCookie`); a valid cookie saves the choice; then compute and cache the language with `LanguageDetector.detect(store.get(id), player.locale().toString(), geo.countryOf(address))`; fire `PlayerLocaleChangeEvent` handler to recompute. When a choice is set or cleared, store the cookie (`Player#storeCookie`) so a later transfer carries it.
- `/language [en|nl|auto]` (alias `/taal`): no argument shows the current language and the options; `auto` clears the choice. Permission-free. Texts come from this plugin's own `messages_*.yml`.
- Config: `geo.database` (path, default `plugins/DbsdwLang/dbip-country-lite.mmdb`), `geo.refresh` (bool, default true).

- [ ] **Step 1: Tests** for `LanguageService` with an injected `GeoCountry` and `ChoiceStore`: join with `nl_nl` gives NL; saved EN wins; `clearChoice` returns to detection; cache invalidated on locale change.
- [ ] **Step 2-4: fail, implement, pass.**
- [ ] **Step 5: Commit.**

### Task 7: Geo database download and refresh

**Files:**
- Create: `lang/src/main/java/be/dbsdw/minigames/lang/GeoUpdater.java`
- Test: `GeoUpdaterTest.java`

**Interfaces:**
- Produces: `GeoUpdater(Path target, Supplier<URI> source, Logger log)` with `boolean refreshIfStale(Duration maxAge)`: downloads the monthly DB-IP Lite country file `https://download.db-ip.com/free/dbip-country-lite-YYYY-MM.mmdb.gz` (current month, then previous month on 404), gunzips to a temp file, validates it opens with `MmdbGeo.open`, then atomically moves it over `target`. Runs on an async task at enable and every 24 hours; the running `MmdbGeo` is swapped after a successful move.

- [ ] **Step 1: Tests** with a local `file:` URI source: fresh file is not re-downloaded; a corrupt download leaves the old file intact and returns false; 404 on the first URI falls back to the second.
- [ ] **Step 2-4: fail, implement, pass.**
- [ ] **Step 5: Commit.** Add the DB-IP CC-BY 4.0 attribution to `README.md` credits section.

### Task 8: PlaceholderAPI expansion and the MOTD listener

**Files:**
- Create: `lang/.../PapiExpansion.java`, `MotdListener.java`; `lang/src/main/resources/messages_*.yml` MOTD keys
- Test: `MotdChoiceTest.java`

**Interfaces:**
- Produces: `%dbsdwlang_lang%` (`en`/`nl`), `%dbsdwlang_msg_<key>%` (MiniMessage-free legacy text of a key from the plugin's own `messages_*.yml` or from `config.yml` section `placeholder-texts`, in the viewer's language; the expansion is registered only when PlaceholderAPI is present).
- Produces: `MotdListener` on `PaperServerListPingEvent`: language by `LanguageDetector.detect(Optional.empty(), "", geo.countryOf(event.getAddress()))`; the two MOTD lines come from config `motd.en` and `motd.nl`; pure function `static Component motd(Lang, FileConfiguration)` is what the test covers.

- [ ] **Step 1-5:** test, fail, implement, pass, commit.

### Task 9: Spike gate (run before Task 10)

- [ ] **Step 1:** On server 5 (and a Folia test run) log `player.getAddress()` for a real join. Expected: the real client IP, not `172.x`. If not, record in the spec and switch geo to the `X-Real-IP`/PROXY-aware source or drop geo on that server.
- [ ] **Step 2:** Check that TAB and FancyHolograms render `%dbsdwlang_msg_<key>%` per viewer, with two clients set to different languages.
- [ ] **Step 3:** Check the transfer cookie round trip survival to minigames to survival.
- [ ] **Step 4:** Spike approach B on core: one title, one lore, one menu title, one broadcast with a placeholder, using `GlobalTranslator`. Record the result in the spec under "Spike results" and choose A or B. **Default if not done: A.**

### Task 10: Core migration

**Files:**
- Modify: `core/build.gradle.kts` (`compileOnly(project(":lang"))`), `core/src/main/resources/plugin.yml` (`depend: [DbsdwLang]`), `core/.../Messages.java`, every caller of `Messages.get/raw` (48 files, 430 sites); rename `core/src/main/resources/messages.yml` to `messages_nl.yml`; create `messages_en.yml`.
- Test: `core/src/test/.../MessagesParityTest.java`

**Interfaces:**
- Consumes: `LangMessages`, `LanguageService`.
- Produces: `Messages.get(Player viewer, String key, TagResolver... r)`, `Messages.get(Lang lang, String key, ...)`, `Messages.forEach(Collection<? extends Player> audience, String key, BiConsumer<Player,Component> ...)` style helper `Messages.broadcast(Audience players, String key, TagResolver... r)` that renders once per language. `raw(Lang, key)` replaces `raw(key)`; startup-baked strings (`ModeSpec` names, chess bot names) become keys resolved when shown.

- [ ] **Step 1:** Write `MessagesParityTest` (en vs nl files, empty problems) and a test that every key used by a literal `messages.get("...")` in core sources exists in `messages_en.yml` (scan sources with `Files.walk`).
- [ ] **Step 2:** Run: fails (no en file).
- [ ] **Step 3:** Rename the Dutch file; write `messages_en.yml` (all texts, woodland tone, same MiniMessage tags and placeholders, `version:` set to the nl file's version plus one in both files).
- [ ] **Step 4:** Migrate call sites package by package (`queue`, `room`, `menu`, `lobby`, `progress`, `stats`, `solo`, `match`, `travel`, `voice`, `admin`, `npc`). Hardcoded "Only players can use /x" become keys.
- [ ] **Step 5:** Run parity tests, pass. Commit per package.

### Task 11: Games migration

Same pattern as Task 10 for `paintball` (260 lines), `chess` (160), `verstoppertje` (79), `valvloer` (42), with one commit each; each module gets its own parity test and `depend: [DbsdwLang]` in `plugin.yml`.

### Task 12: Survival: bridge, AuthMe, TAB, FancyHolograms, DbsdwLink, MOTD

**Files:**
- Modify: `bridge` (messages into `messages_en.yml`/`messages_nl.yml`, `depend: [DbsdwLang]`, language-aware `BridgePlaceholders`, `MinigamesLeave` renders per recipient)
- Config changes on the survival test setup, kept in `docs/superpowers/notes/2026-12-survival-language-config.md` as exact before/after snippets: AuthMe `messagesLanguage: en`; TAB texts to `%dbsdwlang_msg_<key>%`; FancyHolograms texts likewise; MiniMOTD line replaced by `MotdListener`; WorldGuard greeting bilingual; EssentialsC and LiteBans stay English with bilingual lines for their key messages.
- DbsdwLink: source in `DBSDW-Folia-Transfer/v1/plugins/dbsdwlink-folia`, messages moved to a per-language file read through `LanguageService`.

- [ ] **Step 1:** Bridge parity test; step 2-4 migrate; step 5 commit.
- [ ] **Step 6:** Apply the config changes on a copy of server 4 first (test setup), confirm with two clients; live only on the owner's go.

### Task 13: Skript

- [ ] **Step 1:** Add `lang.sk` with `function tr(p: player, key: text) :: text` reading `plugins/DbsdwLang/skript_en.yml` and `skript_nl.yml` through the placeholder `%dbsdwlang_lang%` (SkriptPapiFolia) and a cached YAML lookup.
- [ ] **Step 2:** Convert the scripts in visibility order: `bazaar_core`, `bazaar_sell`, `bazaar_gui`, `bazaar_input`, `bazaar_ah`, `bazaar_orders`, `bazaar_bounty`, `maintenance`, `serverstart`, `tips`, `leaderboards`, then the rest. Run the existing bot tests after each file (`DBSDW-Folia-Transfer/v1/tools/testbot`). Skipped scripts keep Dutch; this task may slip past launch without blocking it.

### Task 14: Deploy

- [ ] **Step 1:** Push `language`, wait for CI green (`gh run watch`), download `plugin-jars`.
- [ ] **Step 2:** Server 5 per `deploy-server5-via-ci`: back up, stop, install `DbsdwLang` plus core and games, start, read the log for `messages_en.yml v... replaced`/loaded lines and the geo download.
- [ ] **Step 3:** Survival test setup, then live only after the owner's go and the 15 December launch runbook.

## How to run tests

Gradle is killed by earlyoom on this host. Either push the branch and read CI (`gh run watch`), or compile and run the pure-Java tests in `eclipse-temurin:25-jdk` with the JUnit console launcher and the jars from Maven Central (script kept at `tools/javac-tests.sh` once written in Task 1).

## Self-review

- Spec coverage: detection rule (T1), geo (T2, T7), saved choice and cookie (T3, T6), fallback chain and no raw keys (T4), parity test (T5), `/language` (T6), placeholders and MOTD (T8), spike (T9), minigames (T10, T11), survival (T12, T13), deploy (T14). Pre-login kicks: our own kick text uses `LanguageDetector` with geo only, added in T12 to the bridge's refusal messages; third-party kicks get bilingual lines in the config note.
- Types: `Lang`, `GeoCountry`, `ChoiceStore`, `LangMessages`, `LanguageService`, `LanguageDetector.detect(Optional<Lang>, String, Optional<String>)` are used with the same names throughout.
