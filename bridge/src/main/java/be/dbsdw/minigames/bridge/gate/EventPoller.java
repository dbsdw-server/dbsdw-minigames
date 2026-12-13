package be.dbsdw.minigames.bridge.gate;

import be.dbsdw.minigames.travel.EventStatus;
import java.io.IOException;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

/**
 * Every 5 seconds tells the minigame server who is online and logged in here, and takes its status from the answer.
 * A failure is logged once, and once again when it works again (like the queue notifier); the gate then simply has
 * no fresh status and goes by the clock.
 */
final class EventPoller {
    private static final long EVERY_SECONDS = 5;

    private final Plugin plugin;
    private final EventGate gate;
    private final EventClient client;
    private final AtomicBoolean running = new AtomicBoolean();
    private boolean failing;

    EventPoller(Plugin plugin, EventGate gate, EventClient client) {
        this.plugin = plugin;
        this.gate = gate;
        this.client = client;
    }

    void start() {
        Bukkit.getAsyncScheduler().runAtFixedRate(plugin, task -> poll(), 1, EVERY_SECONDS, TimeUnit.SECONDS);
    }

    /** Async thread; skipped while the previous poll still runs. */
    private void poll() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        try {
            Optional<EventStatus> status;
            try {
                status = client.presence(gate.authenticated());
                if (status.isEmpty()) {
                    throw new IOException("the answer is not an event status");
                }
                if (failing) {
                    failing = false;
                    plugin.getLogger().info("[gate] minigame server readable again");
                }
            } catch (IOException e) {
                if (!failing) {
                    failing = true;
                    plugin.getLogger().info("[gate] cannot read the event status: " + e.getMessage());
                }
                status = Optional.empty();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            gate.statusRead(status, Instant.now());
        } catch (RuntimeException e) {
            plugin.getLogger().log(java.util.logging.Level.WARNING, "[gate] poll failed", e);
        } finally {
            running.set(false);
        }
    }
}
