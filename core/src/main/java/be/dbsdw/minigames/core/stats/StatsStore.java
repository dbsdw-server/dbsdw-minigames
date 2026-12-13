package be.dbsdw.minigames.core.stats;

import be.dbsdw.minigames.core.rating.Rating;
import be.dbsdw.minigames.core.reward.Payout;
import java.util.Collection;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Player stats in SQLite, keyed by player, game and stat name, so a new game adds stats without a
 * schema change. Every query runs on one background thread; results come back as futures.
 */
public final class StatsStore {
    /** The opponents key of event payouts in the ledger: they count for nothing in the reward rules. */
    public static final String EVENT_OPPONENTS = "event";

    /** One player's stats: game -> stat -> value. */
    public record Profile(UUID id, String name, Map<String, Map<String, Long>> games) {
    }

    public record Row(String name, long value) {
    }

    /**
     * A player's payouts that bear on the next one: matches against the same opponents in the repeat
     * window, and the money recorded since the start of the day.
     */
    public record History(int sameOpponents, long earnedToday) {
    }

    private final ExecutorService db = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "MinigameCore-stats");
        t.setDaemon(true);
        return t;
    });
    private final Logger log;
    private Connection connection;

    private StatsStore(Logger log) {
        this.log = log;
    }

    /** Opens (and creates) the database; null if it cannot be opened (logged). */
    public static StatsStore open(Path file, Logger log) {
        StatsStore store = new StatsStore(log);
        try {
            store.db.submit(() -> {
                store.connection = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath());
                try (Statement s = store.connection.createStatement()) {
                    s.execute("PRAGMA journal_mode=WAL");
                    s.execute("CREATE TABLE IF NOT EXISTS stats (uuid TEXT NOT NULL, game TEXT NOT NULL,"
                            + " stat TEXT NOT NULL, value INTEGER NOT NULL, PRIMARY KEY (uuid, game, stat))");
                    s.execute("CREATE TABLE IF NOT EXISTS names (uuid TEXT PRIMARY KEY, name TEXT NOT NULL)");
                    s.execute("CREATE INDEX IF NOT EXISTS stats_top ON stats (game, stat, value)");
                    s.execute("CREATE INDEX IF NOT EXISTS names_name ON names (name COLLATE NOCASE)");
                    // Hidden skill ratings: never part of stats, profiles or leaderboards.
                    s.execute("CREATE TABLE IF NOT EXISTS ratings (uuid TEXT NOT NULL, game TEXT NOT NULL,"
                            + " value REAL NOT NULL, matches INTEGER NOT NULL, PRIMARY KEY (uuid, game))");
                    // Survival money for public matches; survival's bridge confirms what it paid.
                    s.execute("CREATE TABLE IF NOT EXISTS payouts (id INTEGER PRIMARY KEY AUTOINCREMENT,"
                            + " uuid TEXT NOT NULL, name TEXT NOT NULL, game TEXT NOT NULL, amount INTEGER NOT NULL,"
                            + " opponents TEXT NOT NULL, created INTEGER NOT NULL, confirmed INTEGER NOT NULL DEFAULT 0)");
                    s.execute("CREATE INDEX IF NOT EXISTS payouts_player ON payouts (uuid, created)");
                    s.execute("CREATE INDEX IF NOT EXISTS payouts_open ON payouts (confirmed, id)");
                }
                return null;
            }).get(10, TimeUnit.SECONDS);
            return store;
        } catch (Exception e) {
            log.log(Level.SEVERE, "[stats] cannot open " + file + " - stats are off", e);
            store.db.shutdownNow();
            return null;
        }
    }

    /** Adds the deltas (stat increments) of one match for one game. */
    public void add(String game, Map<UUID, String> names, Map<UUID, Map<String, Long>> deltas) {
        Map<UUID, String> namesCopy = Map.copyOf(names);
        Map<UUID, Map<String, Long>> copy = new LinkedHashMap<>();
        deltas.forEach((id, stats) -> copy.put(id, Map.copyOf(stats)));
        db.execute(() -> {
            try {
                connection.setAutoCommit(false);
                try (PreparedStatement name = connection.prepareStatement(
                        "INSERT INTO names (uuid, name) VALUES (?, ?) ON CONFLICT(uuid) DO UPDATE SET name = excluded.name");
                     PreparedStatement stat = connection.prepareStatement(
                        "INSERT INTO stats (uuid, game, stat, value) VALUES (?, ?, ?, ?)"
                                + " ON CONFLICT(uuid, game, stat) DO UPDATE SET value = value + excluded.value")) {
                    for (Map.Entry<UUID, String> e : namesCopy.entrySet()) {
                        name.setString(1, e.getKey().toString());
                        name.setString(2, e.getValue());
                        name.addBatch();
                    }
                    name.executeBatch();
                    for (Map.Entry<UUID, Map<String, Long>> e : copy.entrySet()) {
                        for (Map.Entry<String, Long> s : e.getValue().entrySet()) {
                            stat.setString(1, e.getKey().toString());
                            stat.setString(2, game);
                            stat.setString(3, s.getKey());
                            stat.setLong(4, s.getValue());
                            stat.addBatch();
                        }
                    }
                    stat.executeBatch();
                }
                connection.commit();
            } catch (SQLException e) {
                log.log(Level.SEVERE, "[stats] saving " + game + " stats failed", e);
                try {
                    connection.rollback();
                } catch (SQLException ignored) {
                    // the original error is logged
                }
            } finally {
                try {
                    connection.setAutoCommit(true);
                } catch (SQLException ignored) {
                    // next statement reports it
                }
            }
        });
    }

    /** A player's stats by name (case-insensitive), empty if never played. */
    public CompletableFuture<Optional<Profile>> profile(String name) {
        return CompletableFuture.supplyAsync(() -> {
            try (PreparedStatement who = connection.prepareStatement(
                    "SELECT uuid, name FROM names WHERE name = ? COLLATE NOCASE LIMIT 1")) {
                who.setString(1, name);
                try (ResultSet r = who.executeQuery()) {
                    if (!r.next()) {
                        return Optional.empty();
                    }
                    UUID id = UUID.fromString(r.getString(1));
                    return Optional.of(new Profile(id, r.getString(2), games(id)));
                }
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }, db);
    }

    /** Sets (not adds) a player's total XP in these games ("account" for all games together). */
    public CompletableFuture<Void> setXp(UUID id, String name, Map<String, Long> xpByGame) {
        Map<String, Long> copy = Map.copyOf(xpByGame);
        return CompletableFuture.runAsync(() -> {
            try {
                connection.setAutoCommit(false);
                try (PreparedStatement who = connection.prepareStatement(
                        "INSERT INTO names (uuid, name) VALUES (?, ?) ON CONFLICT(uuid) DO UPDATE SET name = excluded.name");
                     PreparedStatement stat = connection.prepareStatement(
                        "INSERT INTO stats (uuid, game, stat, value) VALUES (?, ?, 'xp', ?)"
                                + " ON CONFLICT(uuid, game, stat) DO UPDATE SET value = excluded.value")) {
                    who.setString(1, id.toString());
                    who.setString(2, name);
                    who.executeUpdate();
                    for (Map.Entry<String, Long> e : copy.entrySet()) {
                        stat.setString(1, id.toString());
                        stat.setString(2, e.getKey());
                        stat.setLong(3, e.getValue());
                        stat.addBatch();
                    }
                    stat.executeBatch();
                }
                connection.commit();
            } catch (SQLException e) {
                try {
                    connection.rollback();
                } catch (SQLException ignored) {
                    // the original error is thrown
                }
                throw new IllegalStateException(e);
            } finally {
                try {
                    connection.setAutoCommit(true);
                } catch (SQLException ignored) {
                    // next statement reports it
                }
            }
        }, db);
    }

    /** One player's total XP per game (game id, or "account" for all games), empty if none yet. */
    public CompletableFuture<Map<String, Long>> xp(UUID id) {
        return CompletableFuture.supplyAsync(() -> {
            try (PreparedStatement q = connection.prepareStatement(
                    "SELECT game, value FROM stats WHERE uuid = ? AND stat = 'xp'")) {
                q.setString(1, id.toString());
                Map<String, Long> xp = new LinkedHashMap<>();
                try (ResultSet r = q.executeQuery()) {
                    while (r.next()) {
                        xp.put(r.getString(1), r.getLong(2));
                    }
                }
                return xp;
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }, db);
    }

    /** The top players of one stat. */
    public CompletableFuture<List<Row>> top(String game, String stat, int limit) {
        return CompletableFuture.supplyAsync(() -> {
            try (PreparedStatement q = connection.prepareStatement(
                    "SELECT n.name, s.value FROM stats s JOIN names n ON n.uuid = s.uuid"
                            + " WHERE s.game = ? AND s.stat = ? AND s.value > 0 ORDER BY s.value DESC, n.name LIMIT ?")) {
                q.setString(1, game);
                q.setString(2, stat);
                q.setInt(3, limit);
                List<Row> rows = new ArrayList<>();
                try (ResultSet r = q.executeQuery()) {
                    while (r.next()) {
                        rows.add(new Row(r.getString(1), r.getLong(2)));
                    }
                }
                return rows;
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }, db);
    }

    /** The hidden ratings of these players in one game; players without one are left out. */
    public CompletableFuture<Map<UUID, Rating>> ratings(String game, Collection<UUID> ids) {
        List<UUID> copy = List.copyOf(ids);
        return CompletableFuture.supplyAsync(() -> {
            Map<UUID, Rating> out = new LinkedHashMap<>();
            try (PreparedStatement q = connection.prepareStatement(
                    "SELECT value, matches FROM ratings WHERE uuid = ? AND game = ?")) {
                for (UUID id : copy) {
                    q.setString(1, id.toString());
                    q.setString(2, game);
                    try (ResultSet r = q.executeQuery()) {
                        if (r.next()) {
                            out.put(id, new Rating(r.getDouble(1), r.getInt(2)));
                        }
                    }
                }
                return out;
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }, db);
    }

    /** Stores (replaces) hidden ratings in one game. */
    public CompletableFuture<Void> saveRatings(String game, Map<UUID, Rating> ratings) {
        Map<UUID, Rating> copy = Map.copyOf(ratings);
        return CompletableFuture.runAsync(() -> {
            try (PreparedStatement q = connection.prepareStatement(
                    "INSERT INTO ratings (uuid, game, value, matches) VALUES (?, ?, ?, ?)"
                            + " ON CONFLICT(uuid, game) DO UPDATE SET value = excluded.value, matches = excluded.matches")) {
                for (Map.Entry<UUID, Rating> e : copy.entrySet()) {
                    q.setString(1, e.getKey().toString());
                    q.setString(2, game);
                    q.setDouble(3, e.getValue().value());
                    q.setInt(4, e.getValue().matches());
                    q.addBatch();
                }
                q.executeBatch();
            } catch (SQLException e) {
                log.log(Level.SEVERE, "[stats] saving " + game + " ratings failed", e);
                throw new IllegalStateException(e);
            }
        }, db);
    }

    /**
     * Records money owed to a player. An amount of 0 is recorded too (it counts for the repeat rule)
     * but is never handed to survival.
     */
    public CompletableFuture<Void> recordPayout(UUID id, String name, String game, long amount, String opponentsKey,
                                                long createdMillis) {
        return CompletableFuture.runAsync(() -> {
            try (PreparedStatement q = connection.prepareStatement(
                    "INSERT INTO payouts (uuid, name, game, amount, opponents, created) VALUES (?, ?, ?, ?, ?, ?)")) {
                q.setString(1, id.toString());
                q.setString(2, name);
                q.setString(3, game);
                q.setLong(4, amount);
                q.setString(5, opponentsKey);
                q.setLong(6, createdMillis);
                q.executeUpdate();
            } catch (SQLException e) {
                log.log(Level.SEVERE, "[stats] recording a payout of " + amount + " for " + name + " failed", e);
                throw new IllegalStateException(e);
            }
        }, db);
    }

    /**
     * Matches against exactly these opponents since {@code windowStartMillis}, and money since
     * {@code dayStartMillis}. Event payouts ({@link #EVENT_OPPONENTS}) stay out of the money sum, so they do not
     * eat the daily cap of normal matches.
     */
    public CompletableFuture<History> payoutHistory(UUID id, String opponentsKey, long windowStartMillis,
                                                    long dayStartMillis) {
        return CompletableFuture.supplyAsync(() -> {
            try (PreparedStatement same = connection.prepareStatement(
                    "SELECT COUNT(*) FROM payouts WHERE uuid = ? AND opponents = ? AND created >= ?");
                 PreparedStatement today = connection.prepareStatement(
                    "SELECT COALESCE(SUM(amount), 0) FROM payouts WHERE uuid = ? AND created >= ? AND opponents <> ?")) {
                same.setString(1, id.toString());
                same.setString(2, opponentsKey);
                same.setLong(3, windowStartMillis);
                today.setString(1, id.toString());
                today.setLong(2, dayStartMillis);
                today.setString(3, EVENT_OPPONENTS);
                try (ResultSet a = same.executeQuery(); ResultSet b = today.executeQuery()) {
                    a.next();
                    b.next();
                    return new History(a.getInt(1), b.getLong(1));
                }
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }, db);
    }

    /** Payouts survival has not confirmed yet (amount above 0), oldest first. */
    public CompletableFuture<List<Payout>> unconfirmedPayouts(int limit) {
        return CompletableFuture.supplyAsync(() -> {
            try (PreparedStatement q = connection.prepareStatement(
                    "SELECT id, uuid, name, game, amount FROM payouts WHERE confirmed = 0 AND amount > 0 ORDER BY id LIMIT ?")) {
                q.setInt(1, limit);
                List<Payout> out = new ArrayList<>();
                try (ResultSet r = q.executeQuery()) {
                    while (r.next()) {
                        out.add(new Payout(r.getLong(1), UUID.fromString(r.getString(2)), r.getString(3),
                                r.getString(4), r.getLong(5)));
                    }
                }
                return out;
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }, db);
    }

    /** Marks payouts as paid by survival; returns how many were still open. */
    public CompletableFuture<Integer> confirmPayouts(Collection<Long> ids) {
        List<Long> copy = List.copyOf(ids);
        return CompletableFuture.supplyAsync(() -> {
            int changed = 0;
            try (PreparedStatement q = connection.prepareStatement(
                    "UPDATE payouts SET confirmed = 1 WHERE id = ? AND confirmed = 0")) {
                for (long id : copy) {
                    q.setLong(1, id);
                    changed += q.executeUpdate();
                }
                return changed;
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }, db);
    }

    /** Waits for pending writes, then closes the database. */
    public void close() {
        db.execute(() -> {
            try {
                connection.close();
            } catch (SQLException e) {
                log.log(Level.WARNING, "[stats] close failed", e);
            }
        });
        db.shutdown();
        try {
            if (!db.awaitTermination(10, TimeUnit.SECONDS)) {
                log.severe("[stats] pending stats writes did not finish within 10 s");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private Map<String, Map<String, Long>> games(UUID id) throws SQLException {
        Map<String, Map<String, Long>> games = new LinkedHashMap<>();
        try (PreparedStatement q = connection.prepareStatement(
                "SELECT game, stat, value FROM stats WHERE uuid = ? ORDER BY game, stat")) {
            q.setString(1, id.toString());
            try (ResultSet r = q.executeQuery()) {
                while (r.next()) {
                    games.computeIfAbsent(r.getString(1), g -> new LinkedHashMap<>()).put(r.getString(2), r.getLong(3));
                }
            }
        }
        return games;
    }
}
