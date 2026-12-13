package be.dbsdw.minigames.core.match;

import be.dbsdw.minigames.core.api.GameRegistry;
import be.dbsdw.minigames.core.api.GameType;
import be.dbsdw.minigames.core.rating.Rating;
import be.dbsdw.minigames.core.rating.RatingMath;
import be.dbsdw.minigames.core.rating.TeamBalance;
import be.dbsdw.minigames.core.reward.RewardRules;
import be.dbsdw.minigames.core.stats.StatsStore;
import be.dbsdw.minigames.lang.LangMessages;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.random.RandomGenerator;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

/**
 * Public queue matches of games with public queue rules: teams balanced by the hidden rating, the
 * rating updated after the match, and survival money recorded for survival's bridge to pay. Rooms and
 * solo matches never come here.
 */
public final class PublicPlay implements Listener {
    /** Strength bonus per extra player when teams are uneven (a 2v1 puts the best player alone). */
    static final double EXTRA_PLAYER_BONUS = 150;
    private static final ZoneId DAY_ZONE = ZoneId.of("Europe/Brussels");

    private final Plugin plugin;
    private final StatsStore stats;
    private final GameRegistry registry;
    private final LangMessages messages;
    private final int minSeconds;
    private final RandomGenerator rnd;
    /** game id -> player -> rating, for the players online (balancing only; updates read the database). */
    private final Map<String, Map<UUID, Rating>> cache = new ConcurrentHashMap<>();

    public PublicPlay(Plugin plugin, StatsStore stats, GameRegistry registry, LangMessages messages, int minSeconds,
                      RandomGenerator rnd) {
        this.plugin = plugin;
        this.stats = stats;
        this.registry = registry;
        this.messages = messages;
        this.minSeconds = minSeconds;
        this.rnd = rnd;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        cache(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        forget(event.getPlayer().getUniqueId());
    }

    /** Loads the player's ratings of every game with a public queue with rules. */
    public void cache(UUID id) {
        if (stats == null) {
            return;
        }
        for (GameType game : registry.games()) {
            if (game.modes().stream().noneMatch(m -> game.publicQueueRules(m).isPresent())) {
                continue;
            }
            stats.ratings(game.id(), List.of(id)).thenAccept(found -> {
                Rating r = found.get(id);
                if (r != null && Bukkit.getPlayer(id) != null) {
                    cache.computeIfAbsent(game.id(), g -> new ConcurrentHashMap<>()).put(id, r);
                }
            }).exceptionally(e -> {
                plugin.getLogger().log(Level.WARNING, "[rating] loading " + id + " failed", e);
                return null;
            });
        }
    }

    public void forget(UUID id) {
        cache.values().forEach(m -> m.remove(id));
    }

    /** Two teams with ratings as even as possible. */
    public List<List<UUID>> teams(String gameId, List<UUID> players) {
        Map<UUID, Rating> known = cache.getOrDefault(gameId, Map.of());
        Map<UUID, Double> values = new java.util.HashMap<>();
        for (UUID id : players) {
            values.put(id, known.getOrDefault(id, Rating.START).value());
        }
        return TeamBalance.split(players, values, EXTRA_PLAYER_BONUS, rnd);
    }

    /** After a public match that counted: rating update and money. */
    public void finished(GameType game, PublicResult result, Map<UUID, String> names, long seconds, boolean withBots) {
        if (stats == null || seconds < minSeconds || withBots || result.teams().size() != 2
                || result.teams().stream().anyMatch(List::isEmpty)) {
            return;
        }
        String gameId = game.id();
        List<UUID> everyone = result.teams().stream().flatMap(List::stream).toList();
        stats.ratings(gameId, everyone).thenCompose(found -> {
            List<List<Rating>> before = new ArrayList<>();
            for (List<UUID> team : result.teams()) {
                before.add(team.stream().map(id -> found.getOrDefault(id, Rating.START)).toList());
            }
            List<List<Rating>> after = RatingMath.update(before, result.winner());
            Map<UUID, Rating> updated = new java.util.HashMap<>();
            for (int t = 0; t < 2; t++) {
                for (int i = 0; i < result.teams().get(t).size(); i++) {
                    updated.put(result.teams().get(t).get(i), after.get(t).get(i));
                }
            }
            Map<UUID, Rating> online = cache.computeIfAbsent(gameId, g -> new ConcurrentHashMap<>());
            updated.forEach((id, r) -> {
                if (Bukkit.getPlayer(id) != null) {
                    online.put(id, r);
                }
            });
            return stats.saveRatings(gameId, updated);
        }).exceptionally(e -> {
            plugin.getLogger().log(Level.SEVERE, "[rating] update after a " + gameId + " match failed", e);
            return null;
        });
        game.rewardRules().ifPresent(rules -> pay(gameId, rules, result, names));
    }

    private void pay(String gameId, RewardRules rules, PublicResult result, Map<UUID, String> names) {
        long now = System.currentTimeMillis();
        long windowStart = now - Duration.ofMinutes(rules.repeatWindowMinutes()).toMillis();
        long dayStart = ZonedDateTime.now(DAY_ZONE).toLocalDate().atStartOfDay(DAY_ZONE).toInstant().toEpochMilli();
        int players = result.players();
        result.paid().forEach((id, outcome) -> {
            String name = names.getOrDefault(id, id.toString());
            String opponents = RewardRules.opponentsKey(result.opponents(id));
            stats.payoutHistory(id, opponents, windowStart, dayStart).thenCompose(history -> {
                long base = rules.base(outcome, players);
                long afterRepeat = rules.amount(outcome, players, history.sameOpponents(), 0);
                long amount = rules.amount(outcome, players, history.sameOpponents(), history.earnedToday());
                String key = afterRepeat < base ? "reward.reduced" : amount < base ? "reward.cap" : "reward.earned";
                return stats.recordPayout(id, name, gameId, amount, opponents, now)
                        .thenRun(() -> tell(id, key, amount));
            }).exceptionally(e -> {
                plugin.getLogger().log(Level.SEVERE, "[reward] payout for " + name + " failed", e);
                return null;
            });
        });
    }

    private void tell(UUID id, String key, long amount) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                player.sendMessage(messages.get(player, key, Placeholder.unparsed("amount", String.valueOf(amount))));
            }
        });
    }

    /** The hidden rating of a player in a game, for staff ({@code /mg rating}). */
    public java.util.concurrent.CompletableFuture<Map<UUID, Rating>> rating(String gameId, UUID id) {
        return stats == null ? java.util.concurrent.CompletableFuture.completedFuture(Map.of())
                : stats.ratings(gameId, List.of(id));
    }
}
