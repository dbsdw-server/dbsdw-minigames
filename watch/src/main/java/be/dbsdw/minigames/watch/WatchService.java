package be.dbsdw.minigames.watch;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The flag pipeline without any Bukkit types: per-player batching, checkpoints to the decider, the answers,
 * escalation, the retry queue and staff commands. The plugin feeds it flags and calls {@link #tick} and
 * {@link #pollCommands} from the async scheduler.
 */
public final class WatchService {
    /** What the plugin does when the service needs the game. Called from any thread. */
    public interface Hooks {
        /** A player's level changed; start or stop recording. {@code after} is null when the watch was dropped. */
        void levelChanged(UUID id, WatchLevel before, WatchLevel after);

        /** The player's recent motion samples, or an empty array. */
        JsonArray recording(UUID id);

        /** A staff command this service does not handle itself (e.g. a ban), to run on the server. */
        void command(JsonObject command);

        /** The blocks around the player and this recording for the 3D replay, or null. Must never throw. */
        default CompletableFuture<JsonObject> blocks(UUID id, JsonArray recording) {
            return CompletableFuture.completedFuture(null);
        }

        /** Every flag, as it comes in, for the flag archive. */
        default void flag(UUID id, String name, Flag flag) {
        }
    }

    /** How long an escalation waits for the block snapshot before it goes without one. */
    static final long BLOCKS_WAIT_SECONDS = 10;

    /** Settings that a reload may change. */
    public record Settings(String server, Decider decider, Cadence cadence, Escalation escalation, boolean shadow) {
    }

    private final Map<UUID, PlayerWatch> watches = new ConcurrentHashMap<>();
    private final DiskQueue queue;
    private final Path decisionsLog;
    private final Path escalationsLog;
    private final Logger log;
    private final LongSupplier clock;
    private final Hooks hooks;
    private final AtomicBoolean retrying = new AtomicBoolean();
    private volatile Settings settings;
    private volatile boolean deciderDown;

    public WatchService(Settings settings, Path dataDir, int queueMax, Logger log, LongSupplier clock, Hooks hooks) {
        this.settings = settings;
        this.queue = new DiskQueue(dataDir.resolve("queue.jsonl"), queueMax);
        this.decisionsLog = dataDir.resolve("decisions.jsonl");
        this.escalationsLog = dataDir.resolve("escalations.jsonl");
        this.log = log;
        this.clock = clock;
        this.hooks = hooks;
    }

    public void reconfigure(Settings next) {
        settings = next;
    }

    public Settings settings() {
        return settings;
    }

    public boolean deciderDown() {
        return deciderDown;
    }

    public PlayerWatch watch(UUID id) {
        return watches.get(id);
    }

    public Collection<PlayerWatch> watches() {
        return List.copyOf(watches.values());
    }

    /** A Vulcan flag with its context. */
    public void onFlag(UUID id, String name, Flag flag) {
        hooks.flag(id, name, flag);
        long now = clock.getAsLong();
        PlayerWatch watch = watches.get(id);
        if (watch == null) {
            PlayerWatch created = new PlayerWatch(id, name, now);
            watch = watches.putIfAbsent(id, created);
            if (watch == null) {
                watch = created;
                hooks.levelChanged(id, null, created.level());
            }
        }
        if (watch.add(flag, now, settings.cadence())) {
            checkpoint(watch);
        }
    }

    /** Staff set a level by hand (command or review bot). */
    public void force(UUID id, String name, WatchLevel level) {
        long now = clock.getAsLong();
        PlayerWatch watch = watches.computeIfAbsent(id, k -> new PlayerWatch(k, name, now));
        WatchLevel before = watch.level();
        watch.force(level, now);
        hooks.levelChanged(id, before, level);
    }

    /** Time-based checkpoints and decay; call every few seconds. */
    public void tick() {
        long now = clock.getAsLong();
        Cadence cadence = settings.cadence();
        for (PlayerWatch watch : watches.values()) {
            if (watch.due(now, cadence)) {
                checkpoint(watch);
                continue;
            }
            WatchLevel before = watch.level();
            if (watch.decay(now, cadence)) {
                watches.remove(watch.id(), watch);
                hooks.levelChanged(watch.id(), before, null);
            } else if (watch.level() != before) {
                hooks.levelChanged(watch.id(), before, watch.level());
            }
        }
    }

    private void checkpoint(PlayerWatch watch) {
        Settings s = settings;
        long now = clock.getAsLong();
        PlayerWatch.Batch batch = watch.begin(now);
        JsonObject json = Checkpoints.build(s.server(), watch.id(), watch.name(), batch, now);
        s.decider().decide(json).whenComplete((answer, error) -> {
            if (error != null) {
                watch.failed();
                enqueue(json, error);
            } else {
                deciderDown = false;
                apply(watch, json, answer, s);
            }
        });
    }

    private void apply(PlayerWatch watch, JsonObject checkpoint, Answer answer, Settings s) {
        PlayerWatch.Outcome outcome = watch.finish(answer, s.escalation(), clock.getAsLong());
        JsonObject line = new JsonObject();
        line.addProperty("id", checkpoint.get("id").getAsString());
        line.addProperty("time", checkpoint.get("time").getAsLong());
        line.addProperty("player", watch.name());
        line.addProperty("uuid", watch.id().toString());
        line.addProperty("before", outcome.before().key());
        line.addProperty("after", outcome.after().key());
        line.add("answer", toJson(answer));
        line.addProperty("escalate", outcome.escalate());
        line.add("summary", checkpoint.get("summary"));
        append(decisionsLog, line);
        if (outcome.before() != outcome.after()) {
            hooks.levelChanged(watch.id(), outcome.before(), outcome.after());
        }
        if (outcome.escalate()) {
            escalate(watch, checkpoint, answer, s);
        }
    }

    private void escalate(PlayerWatch watch, JsonObject checkpoint, Answer answer, Settings s) {
        JsonObject report = new JsonObject();
        report.add("checkpoint", checkpoint);
        report.add("answer", toJson(answer));
        JsonArray recording = hooks.recording(watch.id());
        report.add("recording", recording);
        CompletableFuture<JsonObject> blocks;
        try {
            blocks = hooks.blocks(watch.id(), recording);
        } catch (RuntimeException e) {
            blocks = CompletableFuture.completedFuture(null);
        }
        blocks.completeOnTimeout(null, BLOCKS_WAIT_SECONDS, TimeUnit.SECONDS)
                .exceptionally(e -> null)
                .thenAccept(b -> {
                    if (b != null) {
                        report.add("blocks", b);
                    }
                    send(watch, checkpoint, answer, s, report);
                });
    }

    private void send(PlayerWatch watch, JsonObject checkpoint, Answer answer, Settings s, JsonObject report) {
        if (s.shadow()) {
            report.addProperty("shadow", true);
            append(escalationsLog, report);
            log.info("[shadow] would escalate " + watch.name() + " (real cheat "
                    + Math.round(answer.realCheat() * 100) + "%, " + checkpoint.get("id").getAsString() + ")");
            return;
        }
        s.decider().escalate(report).whenComplete((ok, error) -> {
            if (error != null) {
                report.addProperty("unsent", error.toString());
                append(escalationsLog, report);
                log.warning("Could not send the case of " + watch.name() + " on; kept in escalations.jsonl: "
                        + error.getMessage());
            } else {
                log.info("Escalated " + watch.name() + " to staff review (" + checkpoint.get("id").getAsString() + ")");
            }
        });
    }

    private void enqueue(JsonObject checkpoint, Throwable error) {
        String message = String.valueOf(error.getMessage());
        if (message.matches("(?s).*answered HTTP 4(?!08|29)\\d\\d.*")) {
            // The decider refused this checkpoint for good (bad request): retrying would loop forever.
            log.warning("Decider refused checkpoint " + checkpoint.get("id").getAsString() + ": " + message);
            return;
        }
        if (!deciderDown) {
            log.warning("Decider unreachable, queueing checkpoints on disk: " + error.getMessage());
        }
        deciderDown = true;
        try {
            queue.add(checkpoint.toString());
        } catch (IOException e) {
            log.log(Level.WARNING, "Cannot queue a checkpoint", e);
        }
    }

    /**
     * Sends queued checkpoints again, oldest first. Their answers are logged for the evaluation set but do
     * not change levels or escalate: the moment has passed.
     */
    public void retryQueue() {
        if (!retrying.compareAndSet(false, true)) {
            return;
        }
        List<String> lines;
        try {
            lines = queue.drain();
        } catch (IOException e) {
            retrying.set(false);
            log.log(Level.WARNING, "Cannot read the checkpoint queue", e);
            return;
        }
        if (lines.isEmpty()) {
            retrying.set(false);
            return;
        }
        retryNext(lines, 0);
    }

    private void retryNext(List<String> lines, int index) {
        if (index >= lines.size()) {
            deciderDown = false;
            retrying.set(false);
            return;
        }
        JsonObject checkpoint = JsonParser.parseString(lines.get(index)).getAsJsonObject();
        settings.decider().decide(checkpoint).whenComplete((answer, error) -> {
            if (error != null) {
                for (String rest : lines.subList(index, lines.size())) {
                    try {
                        queue.add(rest);
                    } catch (IOException e) {
                        log.log(Level.WARNING, "Cannot requeue a checkpoint", e);
                        break;
                    }
                }
                retrying.set(false);
                return;
            }
            JsonObject line = new JsonObject();
            line.addProperty("id", checkpoint.get("id").getAsString());
            line.addProperty("time", checkpoint.get("time").getAsLong());
            line.addProperty("player", checkpoint.get("player").getAsString());
            line.addProperty("uuid", checkpoint.get("uuid").getAsString());
            line.addProperty("late", true);
            line.add("answer", toJson(answer));
            line.add("summary", checkpoint.get("summary"));
            append(decisionsLog, line);
            retryNext(lines, index + 1);
        });
    }

    /** Fetches staff commands from the decider and runs them. */
    public void pollCommands() {
        Settings s = settings;
        s.decider().commands(s.server()).whenComplete((commands, error) -> {
            if (error != null || commands == null) {
                return;
            }
            for (JsonElement element : commands) {
                if (element.isJsonObject()) {
                    run(element.getAsJsonObject());
                }
            }
        });
    }

    private void run(JsonObject command) {
        String type = command.has("type") ? command.get("type").getAsString() : "";
        if (type.equals("level") && command.has("uuid") && command.has("level")) {
            WatchLevel level = WatchLevel.byKey(command.get("level").getAsString());
            if (level == null) {
                return;
            }
            UUID id = UUID.fromString(command.get("uuid").getAsString());
            String name = command.has("player") ? command.get("player").getAsString() : id.toString();
            force(id, name, level);
            log.info("Review bot set " + name + " to " + level.key());
        } else {
            hooks.command(command);
        }
    }

    static JsonObject toJson(Answer answer) {
        JsonObject o = new JsonObject();
        o.addProperty("false_alarm", Checkpoints.round(answer.falseAlarm()));
        o.addProperty("real_cheat", Checkpoints.round(answer.realCheat()));
        o.addProperty("unsure", Checkpoints.round(answer.unsure()));
        JsonObject next = new JsonObject();
        answer.nextCheck().forEach((level, p) -> next.addProperty(level.key(), Checkpoints.round(p)));
        o.add("next_check", next);
        o.addProperty("model", answer.model());
        return o;
    }

    private synchronized void append(Path file, JsonObject line) {
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Files.writeString(file, line + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            log.log(Level.WARNING, "Cannot write " + file.getFileName(), e);
        }
    }
}
