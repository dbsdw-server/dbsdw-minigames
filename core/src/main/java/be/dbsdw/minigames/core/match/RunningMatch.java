package be.dbsdw.minigames.core.match;

import be.dbsdw.minigames.lang.Lang;
import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.core.api.ArenaView;
import be.dbsdw.minigames.core.api.GameType;
import be.dbsdw.minigames.core.api.MatchContext;
import be.dbsdw.minigames.core.api.MatchEnd;
import be.dbsdw.minigames.core.api.MatchHandler;
import be.dbsdw.minigames.core.api.MatchOutcome;
import be.dbsdw.minigames.core.api.ModeSpec;
import be.dbsdw.minigames.core.lobby.LobbyService;
import be.dbsdw.minigames.core.pack.PackAssets;
import be.dbsdw.minigames.core.pack.PackItems;
import be.dbsdw.minigames.core.progress.ProgressService;
import be.dbsdw.minigames.core.progress.XpRules;
import be.dbsdw.minigames.core.stats.StatsStore;
import be.dbsdw.minigames.core.voice.MatchVoice;
import be.dbsdw.minigames.core.voice.VoiceRule;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/** One match on one arena: the core side of the game's {@link MatchHandler}. */
final class RunningMatch implements MatchContext {
    /** An event match writes every player's position this many ticks (2 = ten times a second). */
    private static final int POSITION_EVERY = 2;
    private final GameType game;
    private final ModeSpec mode;
    private final ArenaView arena;
    private final MatchState state;
    private final LangMessages messages;
    private final Logger log;
    private MatchHandler handler;
    private final StatsStore stats;
    private final ProgressService progress;
    private final Map<UUID, String> names = new LinkedHashMap<>();
    private final Map<UUID, Map<String, Long>> deltas = new HashMap<>();
    private long ticks;
    private boolean failed;
    private boolean statsSaved;
    private boolean withBots;
    private final Consumer<UUID> onRejoin;
    private final MatchVoice voice;
    private final VoiceRule voiceRule;
    /** Unique per match: the prefix of its voice group keys. */
    private final String voiceKey;
    private final TimeWarning timeWarning = new TimeWarning();
    /** Public queue match of a game with public queue rules: rating and money after it; null otherwise. */
    private final PublicPlay publicPlay;
    /** The rosters at the start, leavers included. */
    private final List<List<UUID>> startTeams;
    /** Room options the host switched on; none for public queue matches. */
    private final java.util.Set<String> options;
    /** Told once when the match is closed (the event plugin's matches); null for every other match. */
    private final MatchEnd end;
    /** Set when the game decided the match (finish): who won, who was still in, whether it left no result. */
    private boolean decided;
    private boolean noResult;
    private OptionalInt decidedWinner = OptionalInt.empty();
    private Set<UUID> decidedPresent = Set.of();
    private boolean endTold;

    /**
     * {@code onRejoin} is told about a player taken back in by {@link #rejoin}. Players are put in
     * voice groups by {@code voiceRule}, under the unique {@code voiceKey}.
     */
    RunningMatch(GameType game, ModeSpec mode, ArenaView arena, List<List<UUID>> teams, int resultsTicks,
                 LangMessages messages, Logger log, StatsStore stats, ProgressService progress, Consumer<UUID> onRejoin,
                 MatchVoice voice, VoiceRule voiceRule, String voiceKey, java.util.Set<String> options,
                 PublicPlay publicPlay, MatchEnd end) {
        this.end = end;
        this.options = java.util.Set.copyOf(options);
        this.publicPlay = publicPlay;
        this.startTeams = teams.stream().map(List::copyOf).toList();
        this.onRejoin = onRejoin;
        this.voice = voice;
        this.voiceRule = voiceRule;
        this.voiceKey = voiceKey;
        this.game = game;
        this.mode = mode;
        this.arena = arena;
        this.state = new MatchState(teams, resultsTicks);
        this.messages = messages;
        this.log = log;
        this.stats = stats;
        this.progress = progress;
    }

    GameType game() {
        return game;
    }

    List<UUID> players() {
        return state.everyone();
    }

    boolean failed() {
        return failed;
    }

    /** Teleports everyone to their team spawns, resets them and starts the game's handler. */
    void start() {
        for (int team = 0; team < state.teamCount(); team++) {
            List<Location> spawns = arena.spawns(team);
            List<UUID> members = state.members(team);
            for (int i = 0; i < members.size(); i++) {
                Player player = Bukkit.getPlayer(members.get(i));
                if (player == null) {
                    continue;
                }
                names.put(player.getUniqueId(), player.getName());
                add(player.getUniqueId(), "matches", 1);
                LobbyService.reset(player);
                LobbyService.locatorBar(player, false);
                player.setGameMode(GameMode.ADVENTURE);
                player.teleport(spawns.get(i % spawns.size()));
                player.showTitle(Title.title(text("match.start"),
                        text("match.start-team", Placeholder.component("team", teamName(team)))));
                PackItems.play(player, PackAssets.SOUND_START, 0.9f, 1f);
                joinVoice(player);
                if (voice.connected(player.getUniqueId())) {
                    player.sendMessage(messages.get(player, "match.voice-" + voiceRule.name().toLowerCase(java.util.Locale.ROOT)));
                }
            }
        }
        log.info("[match] " + mode.key() + " on " + arena.name() + " started: " + state.everyone().size() + " players"
                + " (voice: " + voiceRule.name().toLowerCase(java.util.Locale.ROOT) + ")");
        if (end != null) {
            Map<String, Object> roster = new LinkedHashMap<>();
            roster.put("mode", mode.key());
            roster.put("arena", arena.name());
            for (int team = 0; team < state.teamCount(); team++) {
                List<Location> spawns = arena.spawns(team);
                if (!spawns.isEmpty()) {
                    Location s = spawns.get(0);
                    roster.put("world", s.getWorld().getName());
                    roster.put("spawn" + team, round(s.getX(), 10) + " " + round(s.getY(), 10) + " " + round(s.getZ(), 10));
                }
            }
            for (int team = 0; team < state.teamCount(); team++) {
                roster.put("team" + team, state.members(team).stream()
                        .map(id -> names.getOrDefault(id, id.toString())).toList().toString());
            }
            record("match.start", roster);
        }
        guarded(() -> {
            handler = game.newMatch(this);
            handler.start();
        });
    }

    /** One server tick. Returns true when the match is over and its arena can be released. */
    boolean tick() {
        switch (state.phase()) {
            case RUNNING -> {
                ticks++;
                guarded(handler::tick);
                if (end != null && ticks % POSITION_EVERY == 0) {
                    recordPositions();
                }
                if (state.phase() == MatchState.Phase.RUNNING) {
                    guarded(() -> timeWarning.update(handler.ticksLeft()).ifPresent(this::timeWarning));
                }
            }
            case ENDING -> {
                if (state.tickEnding()) {
                    return true;
                }
            }
            case DONE -> {
                return true;
            }
        }
        return state.phase() == MatchState.Phase.DONE;
    }

    /**
     * The player leaves (quit, /leave). Ends the match if only one team is left, unless the game keeps
     * it running; a match nobody is in any more is paused.
     */
    void leave(Player player) {
        OptionalInt team = state.teamOf(player.getUniqueId());
        if (team.isEmpty()) {
            return;
        }
        voice.clear(player.getUniqueId());
        record("player.leave", Map.of("player", player.getName(), "team", team.getAsInt()));
        boolean wasRunning = state.phase() == MatchState.Phase.RUNNING;
        MatchState.LeaveResult result = state.leave(player.getUniqueId());
        if (wasRunning && handler != null) {
            guarded(() -> handler.playerLeft(player, team.getAsInt()));
        }
        boolean keeps = false;
        if (handler != null && !failed) {
            try {
                keeps = handler.keepsRunningWhenAlone();
            } catch (RuntimeException e) {
                log.log(Level.WARNING, "[match] keepsRunningWhenAlone failed", e);
            }
        }
        if (keeps) {
            if (state.phase() == MatchState.Phase.RUNNING && state.everyone().isEmpty()) {
                finish(MatchOutcome.paused(List.of()));
            }
            return;
        }
        if (result instanceof MatchState.LeaveResult.LastTeamStanding(int winner)) {
            List<Component> lines = List.of();
            try {
                lines = handler != null ? handler.resultLines() : List.of();
            } catch (RuntimeException e) {
                log.log(Level.WARNING, "[match] result lines failed", e);
            }
            finish(MatchOutcome.forfeit(winner, team.getAsInt(), lines));
        }
    }

    /** Stops the match without a result (shutdown, game disabled). */
    void abort(String reason) {
        if (state.phase() == MatchState.Phase.DONE) {
            return;
        }
        boolean wasRunning = state.phase() == MatchState.Phase.RUNNING;
        state.abort();
        if (wasRunning && handler != null) {
            MatchHandler h = handler;
            guarded(h::end);
        }
        saveStats();
        log.info("[match] " + mode.key() + " on " + arena.name() + " ended: aborted (" + reason + ")");
    }

    @Override
    public boolean rejoin(Player player, int team) {
        if (!player.isOnline() || !state.rejoin(player.getUniqueId(), team)) {
            return false;
        }
        names.put(player.getUniqueId(), player.getName());
        record("player.rejoin", Map.of("player", player.getName(), "team", team));
        LobbyService.locatorBar(player, false);
        joinVoice(player);
        onRejoin.accept(player.getUniqueId());
        log.info("[match] " + player.getName() + " rejoined " + mode.key() + " on " + arena.name());
        return true;
    }

    /**
     * Every online player of the match: name, team, x, y, z, yaw, pitch, velocity, flags (1 sneaking, 2 sprinting,
     * 4 on the ground, 8 swimming, 16 gliding, 32 blocking, 64 dead), held slot, held item, game mode, health.
     */
    private void recordPositions() {
        List<Object> rows = new java.util.ArrayList<>();
        for (UUID id : state.everyone()) {
            Player p = Bukkit.getPlayer(id);
            if (p == null) {
                continue;
            }
            Location l = p.getLocation();
            org.bukkit.util.Vector v = p.getVelocity();
            int flags = (p.isSneaking() ? 1 : 0) | (p.isSprinting() ? 2 : 0) | (((org.bukkit.entity.Entity) p).isOnGround() ? 4 : 0)
                    | (p.isSwimming() ? 8 : 0) | (p.isGliding() ? 16 : 0) | (p.isBlocking() ? 32 : 0)
                    | (p.isDead() ? 64 : 0);
            rows.add(List.of(names.getOrDefault(id, p.getName()), state.teamOf(id).orElse(-1),
                    round(l.getX(), 100), round(l.getY(), 100), round(l.getZ(), 100),
                    round(l.getYaw(), 10), round(l.getPitch(), 10),
                    round(v.getX(), 100), round(v.getY(), 100), round(v.getZ(), 100), flags,
                    p.getInventory().getHeldItemSlot(), p.getInventory().getItemInMainHand().getType().getKey().getKey(),
                    p.getGameMode().name().toLowerCase(java.util.Locale.ROOT), round(p.getHealth(), 10)));
        }
        if (!rows.isEmpty()) {
            record("pos", Map.of("players", rows));
        }
    }

    private static double round(double value, int scale) {
        return Math.round(value * scale) / (double) scale;
    }

    @Override
    public void record(String type, Map<String, Object> fields) {
        if (end == null) {
            return;
        }
        try {
            end.record(ticks, type, fields);
        } catch (RuntimeException e) {
            log.log(Level.WARNING, "[match] the event log of " + mode.key() + " failed", e);
        }
    }

    @Override
    public void finish(MatchOutcome outcome) {
        if (!state.finish()) {
            return;
        }
        record("match.decided", Map.of("winner", outcome.paused() || outcome.winner().isEmpty() ? -1
                : outcome.winner().getAsInt(), "paused", outcome.paused()));
        decided = true;
        noResult = outcome.paused();
        decidedWinner = outcome.paused() ? OptionalInt.empty() : outcome.winner();
        decidedPresent = onlineMembers();
        if (handler != null) {
            guarded(handler::end);
        }
        if (outcome.paused()) {
            paused(outcome);
            return;
        }
        for (UUID id : outcome.practice() ? List.<UUID>of() : state.everyone()) {
            OptionalInt team = state.teamOf(id);
            if (outcome.winner().isEmpty()) {
                add(id, "draws", 1);
            } else if (team.isPresent() && team.getAsInt() == outcome.winner().getAsInt()) {
                add(id, "wins", 1);
            } else {
                add(id, "losses", 1);
            }
        }
        if (outcome.practice()) {
            deltas.clear();
        }
        Map<UUID, ProgressService.Gain> gains = awardXp(outcome);
        if (publicPlay != null && !outcome.practice()) {
            try {
                publicPlay.finished(game, PublicResult.of(startTeams, decidedPresent, outcome.winner()), names, ticks / 20,
                        withBots);
            } catch (RuntimeException e) {
                log.log(java.util.logging.Level.SEVERE, "[match] rating/reward after " + mode.key() + " failed", e);
            }
        }
        saveStats();
        Component title = outcome.winner().isPresent()
                ? text("match.win", Placeholder.component("team", teamName(outcome.winner().getAsInt())))
                : text("match.draw");
        // A forfeit names the team that gave up, so a strange score (the winners behind) makes sense.
        TagResolver gaveUp = outcome.gaveUp().isPresent()
                ? Placeholder.component("team", teamName(outcome.gaveUp().getAsInt())) : null;
        for (UUID id : state.everyone()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                OptionalInt team = state.teamOf(id);
                String sub = outcome.winner().isEmpty() ? "match.draw-sub"
                        : team.isPresent() && team.getAsInt() == outcome.winner().getAsInt() ? "match.won-sub" : "match.lost-sub";
                Component subtitle = gaveUp != null ? text("match.forfeit-sub", gaveUp) : text(sub);
                player.showTitle(Title.title(title, subtitle));
                if (gaveUp != null) {
                    player.sendMessage(text("match.forfeit-line", gaveUp));
                }
                outcome.lines().forEach(player::sendMessage);
                personalLine(player);
                ProgressService.Gain gain = gains.get(id);
                if (gain != null) {
                    progress.announce(player, game, gain);
                }
                String sound = outcome.winner().isEmpty() ? PackAssets.SOUND_DRAW
                        : team.isPresent() && team.getAsInt() == outcome.winner().getAsInt()
                        ? PackAssets.SOUND_WIN : PackAssets.SOUND_LOSE;
                PackItems.play(player, sound, 1f, 1f);
            }
        }
        log.info("[match] " + mode.key() + " on " + arena.name() + " ended: "
                + (outcome.winner().isPresent() ? "winner team " + outcome.winner().getAsInt() : "draw")
                + (outcome.gaveUp().isPresent() ? " (team " + outcome.gaveUp().getAsInt() + " gave up)" : "")
                + (outcome.practice() ? ", practice: nothing counted" : ""));
    }

    /** The players in the match now who are online. */
    private Set<UUID> onlineMembers() {
        Set<UUID> online = new java.util.HashSet<>();
        for (UUID id : state.everyone()) {
            if (Bukkit.getPlayer(id) != null) {
                online.add(id);
            }
        }
        return online;
    }

    /**
     * Tells the {@link MatchEnd}, if there is one, at most once; the manager calls it when it closes the match.
     * What the game decided counts, unless the game failed or the match left no result: that is an abort.
     * Whatever the callback throws is logged, so closing the match carries on.
     */
    void tellEnd() {
        if (end == null || endTold) {
            return;
        }
        endTold = true;
        boolean aborted = failed || !decided || noResult;
        try {
            end.ended(startTeams, decided ? decidedPresent : onlineMembers(),
                    aborted ? OptionalInt.empty() : decidedWinner, ticks / 20, aborted);
        } catch (RuntimeException e) {
            log.log(Level.SEVERE, "[match] the end handler of " + mode.key() + " on " + arena.name() + " failed", e);
        }
    }

    /** XP for the players still in the match, added to their stats before these are saved. */
    private Map<UUID, ProgressService.Gain> awardXp(MatchOutcome outcome) {
        if (progress == null || outcome.practice()) {
            return Map.of();
        }
        Map<UUID, XpRules.Result> results = new LinkedHashMap<>();
        for (UUID id : state.everyone()) {
            if (!names.containsKey(id) || Bukkit.getPlayer(id) == null) {
                continue;
            }
            OptionalInt team = state.teamOf(id);
            results.put(id, outcome.winner().isEmpty() ? XpRules.Result.DRAW
                    : team.isPresent() && team.getAsInt() == outcome.winner().getAsInt()
                    ? XpRules.Result.WIN : XpRules.Result.LOSS);
        }
        return progress.award(game, results, names, deltas, ticks / 20, withBots);
    }

    /** Tells everyone the time is nearly up: a line at one minute and at ten seconds, a tick each second, big numbers at the end. */
    private void timeWarning(int seconds) {
        Component line = seconds == TimeWarning.MINUTE ? text("match.time-minute")
                : seconds == TimeWarning.COUNTDOWN ? text("match.time-ten") : null;
        Title count = seconds <= 5 ? Title.title(Component.empty(),
                text("match.time-count", Placeholder.unparsed("seconds", String.valueOf(seconds))),
                Title.Times.times(Duration.ZERO, Duration.ofMillis(1100), Duration.ofMillis(200))) : null;
        for (UUID id : state.everyone()) {
            Player player = Bukkit.getPlayer(id);
            if (player == null) {
                continue;
            }
            if (line != null) {
                player.sendMessage(line);
            }
            if (count != null) {
                player.showTitle(count);
            }
            if (seconds == TimeWarning.MINUTE) {
                PackItems.play(player, PackAssets.SOUND_TIME_WARNING, 0.9f, 1f);
            } else {
                PackItems.play(player, PackAssets.SOUND_TIME_TICK, 0.8f, 1f + (TimeWarning.COUNTDOWN - seconds) * 0.05f);
            }
        }
    }

    /** No result: only the game's own stats count, not even a played match. */
    private void paused(MatchOutcome outcome) {
        deltas.values().forEach(d -> d.remove("matches"));
        deltas.values().removeIf(Map::isEmpty);
        saveStats();
        for (UUID id : state.everyone()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                player.showTitle(Title.title(text("match.paused"), text("match.paused-sub")));
                outcome.lines().forEach(player::sendMessage);
                personalLine(player);
                PackItems.play(player, PackAssets.SOUND_DRAW, 1f, 1f);
            }
        }
        log.info("[match] " + mode.key() + " on " + arena.name() + " ended: paused, no result");
    }

    private void personalLine(Player player) {
        if (handler == null) {
            return;
        }
        try {
            Component own = handler.personalLine(player.getUniqueId());
            if (own != null) {
                player.sendMessage(own);
            }
        } catch (RuntimeException e) {
            log.log(Level.WARNING, "[match] personal line failed", e);
        }
    }

    /** A core text, in the game's own words if it has them. */
    private Component text(String key, TagResolver... resolvers) {
        try {
            Component own = game.coreText(key, resolvers);
            if (own != null) {
                return own;
            }
        } catch (RuntimeException e) {
            log.log(Level.WARNING, "[match] coreText(" + key + ") failed", e);
        }
        return messages.get(key, resolvers);
    }

    @Override
    public void addStat(Player player, String stat, long amount) {
        if (names.containsKey(player.getUniqueId()) && amount != 0) {
            add(player.getUniqueId(), stat, amount);
        }
    }

    private void add(UUID id, String stat, long amount) {
        deltas.computeIfAbsent(id, k -> new HashMap<>()).merge(stat, amount, Long::sum);
    }

    /** Hands this match's stat increments to the store, once. */
    private void saveStats() {
        if (statsSaved) {
            return;
        }
        statsSaved = true;
        if (stats != null && !deltas.isEmpty()) {
            stats.add(game.id(), names, deltas);
        }
    }

    @Override
    public boolean option(String id) {
        return options.contains(id);
    }

    @Override
    public void markBots() {
        withBots = true;
    }

    @Override
    public ModeSpec mode() {
        return mode;
    }

    @Override
    public ArenaView arena() {
        return arena;
    }

    @Override
    public int teamCount() {
        return state.teamCount();
    }

    @Override
    public List<Player> team(int team) {
        return state.members(team).stream().map(Bukkit::getPlayer).filter(Objects::nonNull).toList();
    }

    @Override
    public OptionalInt teamOf(Player player) {
        return state.teamOf(player.getUniqueId());
    }

    /** A team's name in a language (for plain-text uses such as voice group names). */
    private Component teamName(Lang lang, int team) {
        Component own = null;
        try {
            own = game.teamName(lang, mode, team);
        } catch (RuntimeException e) {
            log.log(Level.WARNING, "[match] team name of " + game.id() + " failed", e);
        }
        return own != null ? own : messages.get(lang, "team." + team);
    }

    @Override
    public Component teamName(int team) {
        Component own = null;
        try {
            own = game.teamName(mode, team);
        } catch (RuntimeException e) {
            log.log(Level.WARNING, "[match] team name of " + game.id() + " failed", e);
        }
        return own != null ? own : messages.get("team." + team);
    }

    @Override
    public boolean moveToTeam(Player player, int team) {
        boolean moved = state.move(player.getUniqueId(), team);
        if (moved) {
            joinVoice(player);
            log.info("[match] " + player.getName() + " moved to team " + team + " in " + mode.key());
        }
        return moved;
    }

    /** Puts the player in their team's (or the match's) voice group, or none under {@link VoiceRule#NEARBY}. */
    private void joinVoice(Player player) {
        OptionalInt team = state.teamOf(player.getUniqueId());
        if (team.isEmpty()) {
            return;
        }
        voiceRule.groupKey(voiceKey, team.getAsInt()).ifPresentOrElse(key -> {
            Component name = voiceRule == VoiceRule.ALL ? messages.get(Lang.EN, "match.voice-group-all") : teamName(Lang.EN, team.getAsInt());
            voice.put(player.getUniqueId(), key, PlainTextComponentSerializer.plainText().serialize(name));
        }, () -> voice.clear(player.getUniqueId()));
    }

    /** The match is closed: everyone back to proximity voice chat, its groups removed. */
    void releaseVoice() {
        state.everyone().forEach(voice::clear);
        voice.removeGroups(voiceKey);
    }

    @Override
    public long ticks() {
        return ticks;
    }

    /**
     * Runs game code. A game bug aborts this match loudly (SEVERE with the stack trace) instead of
     * breaking every other match and the lobby.
     */
    private void guarded(Runnable call) {
        if (failed) {
            return;
        }
        try {
            call.run();
        } catch (RuntimeException e) {
            failed = true;
            log.log(Level.SEVERE, "[match] " + mode.key() + " on " + arena.name() + " aborted: game error", e);
            boolean wasRunning = state.phase() == MatchState.Phase.RUNNING;
            state.abort();
            if (wasRunning && handler != null) {
                try {
                    handler.end();
                } catch (RuntimeException again) {
                    log.log(Level.SEVERE, "[match] " + mode.key() + " end() failed too", again);
                }
            }
        }
    }
}
