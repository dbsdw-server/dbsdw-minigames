package be.dbsdw.minigames.pulse;

import be.dbsdw.minigames.pulse.api.PulseMoments;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import org.bukkit.entity.Player;

/**
 * The sessions of the players online on this server, and their way to the decider: running sessions every few
 * minutes (lost if the decider is down: the next upload carries everything again), finished sessions once (kept
 * in the outbox until the decider takes them).
 */
final class Sessions implements PulseMoments {
    private static final Pattern KEY = Pattern.compile("[a-z0-9_:. -]{1,60}");
    private final Map<UUID, Session> live = new ConcurrentHashMap<>();
    private final Set<UUID> optedOut = ConcurrentHashMap.newKeySet();
    private final String server;
    private final PulseClient client;
    private final Outbox outbox;
    private final Logger log;
    private final AtomicBoolean down = new AtomicBoolean();
    private volatile long sent;
    private final List<String> ignored;
    /** Players whose running session is not uploaded yet (not logged in at AuthMe); finished ones decide on quit. */
    private volatile java.util.function.Predicate<UUID> holdBack = id -> false;

    /** {@code ignored}: player names never recorded (bots); a trailing * matches any name that starts with it. */
    Sessions(String server, PulseClient client, Outbox outbox, Logger log, List<String> ignored) {
        this.ignored = ignored.stream().map(s -> s.toLowerCase(java.util.Locale.ROOT)).toList();
        this.server = server;
        this.client = client;
        this.outbox = outbox;
        this.log = log;
    }

    String server() {
        return server;
    }

    boolean connected() {
        return client != null;
    }

    boolean down() {
        return down.get();
    }

    long sent() {
        return sent;
    }

    int outboxSize() {
        try {
            return outbox.size();
        } catch (IOException e) {
            return -1;
        }
    }

    void holdBack(java.util.function.Predicate<UUID> test) {
        holdBack = test;
    }

    boolean ignored(String name) {
        String n = name.toLowerCase(java.util.Locale.ROOT);
        for (String p : ignored) {
            if (p.endsWith("*") ? n.startsWith(p.substring(0, p.length() - 1)) : n.equals(p)) {
                return true;
            }
        }
        return false;
    }

    Session begin(Player player, long now) {
        if (optedOut.contains(player.getUniqueId()) || ignored(player.getName())) {
            return null;
        }
        Session s = new Session(server + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20),
                player.getUniqueId(), player.getName(), now);
        live.put(player.getUniqueId(), s);
        return s;
    }

    Session get(UUID id) {
        return live.get(id);
    }

    Collection<Session> all() {
        return live.values();
    }

    Session end(UUID id) {
        return live.remove(id);
    }

    /** /pulse optout or the decider said so at join: stop recording at once and forget the current session. */
    void optOut(UUID id, boolean out) {
        if (out) {
            optedOut.add(id);
            live.remove(id);
        } else {
            optedOut.remove(id);
        }
    }

    boolean optedOut(UUID id) {
        return optedOut.contains(id);
    }

    // ------------------------------------------------------------------ PulseMoments for other plugins
    @Override
    public void count(Player player, String key, long amount) {
        Session s = live.get(player.getUniqueId());
        if (s != null && key != null && KEY.matcher(key).matches()) {
            s.count(key, amount);
        }
    }

    @Override
    public void moment(Player player, String kind, String detail) {
        Session s = live.get(player.getUniqueId());
        if (s != null && kind != null && kind.matches("[a-z0-9_]{1,40}")) {
            s.moment(System.currentTimeMillis(), kind, detail == null ? "" : detail.substring(0, Math.min(120, detail.length())));
        }
    }

    // ------------------------------------------------------------------ uploads
    /** A finished session: sent now, or kept in the outbox until the decider is back. */
    CompletableFuture<Void> sendFinal(JsonObject session) {
        if (client == null) {
            keep(session);
            return CompletableFuture.completedFuture(null);
        }
        return post(List.of(session)).handle((ok, e) -> {
            if (e != null && !(e.getCause() instanceof PulseClient.Refused)) {
                keep(session);
            } else if (e != null) {
                log.warning("Pulse refused a session: " + e.getCause().getMessage());
            }
            return null;
        });
    }

    /** Every few minutes: the running sessions as they are now (not final). */
    void flushRunning() {
        if (client == null || live.isEmpty()) {
            return;
        }
        List<JsonObject> batch = new ArrayList<>();
        for (Session s : live.values()) {
            if (!s.finished() && !holdBack.test(s.uuid)) {
                batch.add(s.toJson(false));
            }
        }
        for (int i = 0; i < batch.size(); i += 100) {
            post(batch.subList(i, Math.min(batch.size(), i + 100))).exceptionally(e -> null);
        }
    }

    /** Sends finished sessions that waited in the outbox, 50 at a time. */
    void retryOutbox() {
        if (client == null) {
            return;
        }
        List<String> lines;
        try {
            lines = outbox.take(50);
        } catch (IOException e) {
            log.warning("Pulse outbox unreadable: " + e);
            return;
        }
        if (lines.isEmpty()) {
            return;
        }
        List<JsonObject> batch = new ArrayList<>();
        for (String line : lines) {
            try {
                batch.add(JsonParser.parseString(line).getAsJsonObject());
            } catch (RuntimeException e) {
                log.warning("Pulse outbox: dropping an unreadable line");
            }
        }
        post(batch).exceptionally(e -> {
            if (!(e.getCause() instanceof PulseClient.Refused)) {
                batch.forEach(this::keep);
            }
            return null;
        });
    }

    /** Server stop: every session ends now and is sent, or kept for the next start (waits at most 5 s). */
    void stopAll(long now) {
        List<JsonObject> batch = new ArrayList<>();
        for (Session s : live.values()) {
            s.finish(now, "stop", null);
            batch.add(s.toJson(true));
        }
        live.clear();
        if (batch.isEmpty()) {
            return;
        }
        if (client == null) {
            batch.forEach(this::keep);
            return;
        }
        try {
            post(batch).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            batch.forEach(this::keep);
        }
    }

    private CompletableFuture<JsonObject> post(List<JsonObject> sessions) {
        JsonObject body = new JsonObject();
        body.addProperty("server", server);
        JsonArray arr = new JsonArray();
        sessions.forEach(arr::add);
        body.add("sessions", arr);
        return client.post("pulse/sessions", body).whenComplete((r, e) -> {
            if (e == null) {
                sent += sessions.size();
                if (down.compareAndSet(true, false)) {
                    log.info("Pulse decider reachable again at " + client.describe());
                }
                if (r.has("skipped") && r.getAsJsonArray("skipped").size() > 0) {
                    log.warning("Pulse decider skipped sessions: " + r.get("skipped"));
                }
            } else if (down.compareAndSet(false, true)) {
                log.warning("Pulse decider unreachable (" + e.getMessage() + "); finished sessions wait in the outbox");
            }
        });
    }

    private void keep(JsonObject session) {
        try {
            outbox.add(session.toString());
        } catch (IOException e) {
            log.warning("Pulse could not keep a session in the outbox: " + e);
        }
    }
}
