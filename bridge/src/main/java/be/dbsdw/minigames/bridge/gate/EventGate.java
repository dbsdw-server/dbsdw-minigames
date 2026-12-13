package be.dbsdw.minigames.bridge.gate;

import be.dbsdw.minigames.bridge.BridgeTravel;
import be.dbsdw.minigames.bridge.gate.NoticePlanner.Notice;
import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.travel.EventStatus;
import be.dbsdw.minigames.travel.PayoutSignature;
import be.dbsdw.minigames.travel.TransferLine;
import fr.xephi.authme.api.v3.AuthMeApi;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * The gate on survival for the paintball opening event: CLOSED (staff only), EVENT (everyone who logs in goes to
 * the minigame server through a paced line, and waits at spawn until then) and OPEN (nothing is held; queued
 * players are moved to the minigames before a round). Folia-safe: every touch of a player runs on the player's own
 * scheduler, console commands on the global region scheduler, HTTP and the line on the async scheduler. State that
 * several threads read or write is volatile, synchronized or a concurrent collection.
 *
 * <p>If the event is off, or its times or the ticket secret are wrong (SEVERE), no gate is made at all: survival is
 * simply open. A mistake in this config must never close survival.
 */
public final class EventGate {
    static final String ADMIN = "minigames.admin";
    /** After the AuthMe login: time to read the welcome before the transfer. */
    private static final long LOGIN_DELAY_TICKS = 60;
    /** After the AuthMe login: the notice that a player is still in the paintball queue. */
    private static final long QUEUE_NOTICE_DELAY_TICKS = 120;
    private static final long RETRY_UNREACHABLE_TICKS = 400;
    private static final long RETRY_NOT_READY_TICKS = 100;
    /** A status older than this is as good as none: the minigame server may be down. */
    private static final Duration STATUS_MAX_AGE = Duration.ofSeconds(30);
    /** A player handed to the transfer counts as on their way for this long. */
    private static final Duration SENT_WINDOW = Duration.ofSeconds(30);

    private final Plugin plugin;
    private final BridgeTravel travel;
    private final LangMessages messages;
    private final GateConfig config;
    private final GateStore store;
    private final HoldArea area;
    private final EventClient client;
    private final Object lock = new Object();
    private volatile GateState state;
    private boolean openCommandsDone;

    private volatile TransferLine line = newLine();
    private final TransferHistory history = new TransferHistory();
    private final CombatBook combat = new CombatBook();
    private final NoticePlanner notices = new NoticePlanner();
    private final TransferPlan plan = new TransferPlan();
    private volatile Optional<EventStatus> status = Optional.empty();
    private volatile Instant statusAt = Instant.MIN;

    /** Players whose retries must not go on after this moment (queued players moved before a start). */
    private final Map<UUID, Instant> notAfter = new ConcurrentHashMap<>();
    /** Players whose transfer failed once because the minigame server was down: the next tries are quiet. */
    private final Set<UUID> retrying = ConcurrentHashMap.newKeySet();
    /** Players waiting for a retry to fire (the delayed enter); cleared when it fires, on quit and on leaving EVENT. */
    private final Set<UUID> retryPending = ConcurrentHashMap.newKeySet();
    /** When each player was handed to the transfer: they are on their way (and not entered again) for a while. */
    private final Map<UUID, Instant> sent = new ConcurrentHashMap<>();
    private final EnterSweep sweep = new EnterSweep();
    private final Map<UUID, BossBar> bars = new ConcurrentHashMap<>();
    private final Set<UUID> ownTeleports = ConcurrentHashMap.newKeySet();

    private EventGate(Plugin plugin, BridgeTravel travel, LangMessages messages, GateConfig config, GateStore store,
                      HoldArea area, EventClient client, GateStore.Saved saved) {
        this.plugin = plugin;
        this.travel = travel;
        this.messages = messages;
        this.config = config;
        this.store = store;
        this.area = area;
        this.client = client;
        this.state = saved.state();
        this.openCommandsDone = saved.openCommandsDone();
    }

    private static TransferLine newLine() {
        return new TransferLine(Duration.ofSeconds(5), Duration.ofMillis(500));
    }

    /**
     * Makes and starts the gate, or returns null (the gate is not there, survival is open) when the event is off, the
     * ticket secret is missing or the times are wrong (the last two are logged as SEVERE).
     *
     * @param secret      the shared ticket secret, or null when it is missing or invalid
     * @param payoutsUrl  used when {@code event.url} is empty
     */
    public static EventGate start(Plugin plugin, BridgeTravel travel, LangMessages messages, byte[] secret,
                                  ConfigurationSection event, String payoutsUrl) {
        if (!GateConfig.enabled(event)) {
            return null;
        }
        if (secret == null) {
            plugin.getLogger().severe("[gate] event.enabled is true but ticket-secret is missing or invalid: the event"
                    + " gate is NOT started and survival is open");
            return null;
        }
        GateConfig config;
        try {
            config = GateConfig.parse(event, payoutsUrl);
        } catch (IllegalArgumentException e) {
            plugin.getLogger().severe("[gate] config.yml: " + e.getMessage()
                    + " - the event gate is NOT started and survival is open");
            return null;
        }
        HoldArea.Parsed parsed = HoldArea.parse(config.spawnBox(), name -> Bukkit.getWorld(name) != null);
        if (parsed.problem() != null) {
            plugin.getLogger().severe("[gate] " + parsed.problem() + ": players are held within "
                    + HoldArea.FALLBACK_RADIUS + " blocks of the world's spawn instead");
        }
        EventClient client = null;
        if (config.url() == null) {
            plugin.getLogger().warning("[gate] no event.url and no payouts.url: there is no status from the minigame"
                    + " server, survival opens at " + config.latestOpening());
        } else {
            client = new EventClient(config.url(), new PayoutSignature(secret));
        }
        GateStore store = new GateStore(plugin.getDataFolder().toPath().resolve("event-gate.yml"), plugin.getLogger());
        GateStore.Saved saved = store.load(true);
        EventGate gate = new EventGate(plugin, travel, messages, config, store, parsed.area(), client, saved);
        gate.begin();
        return gate;
    }

    private void begin() {
        plugin.getServer().getPluginManager().registerEvents(new GateListener(this, messages), plugin);
        plugin.getServer().getPluginManager().registerEvents(new SpawnHold(this), plugin);
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                event.registrar().register("eventgate", "The survival gate of the opening event",
                        new EventGateCommand(this, messages)));
        evaluate(Instant.now());
        Bukkit.getAsyncScheduler().runAtFixedRate(plugin, task -> evaluate(Instant.now()), 1, 1, TimeUnit.SECONDS);
        Bukkit.getAsyncScheduler().runAtFixedRate(plugin, task -> work(), 1, 250, TimeUnit.MILLISECONDS);
        Bukkit.getAsyncScheduler().runAtFixedRate(plugin, task -> refreshBars(), 1, 1, TimeUnit.SECONDS);
        Bukkit.getAsyncScheduler().runAtFixedRate(plugin, task -> sweepOnce(), 10, 10, TimeUnit.SECONDS);
        if (client != null) {
            new EventPoller(plugin, this, client).start();
        }
        plugin.getLogger().info("[gate] event gate " + state + "; opens at " + config.opensAt() + ", at the latest "
                + config.latestOpening() + ", " + (area.isBox() ? "hold box in " + area.world() : "hold radius"));
    }

    /**
     * Nothing to do on disable: player schedulers no longer run then, and touching a player from this thread is not
     * safe on Folia. The plugin only stops when the server does, and then the clients are disconnected with their bars.
     */
    public void shutdown() {
        bars.clear();
    }

    // State

    public GateState state() {
        return state;
    }

    /** Whether the player is held at spawn right now (EVENT, and the player is not staff). */
    boolean holds(Player player) {
        return state == GateState.EVENT && !exempt(player);
    }

    /** Staff: ops, minigames.admin, or on the config list. Not held, not sent, may enter while CLOSED. */
    boolean exempt(Player player) {
        return player.isOp() || player.hasPermission(ADMIN) || config.staff().matches(player.getUniqueId(), player.getName());
    }

    /** Whether a connecting player may get in while CLOSED: ops and the config list (permissions are unknown yet). */
    boolean staffAtConnect(UUID id, String name) {
        return Bukkit.getOfflinePlayer(id).isOp() || config.staff().matches(id, name);
    }

    String openingTime() {
        return GateFormat.clock(config.opensAt(), config.zone());
    }

    boolean inside(Location location) {
        World world = location.getWorld();
        Location spawn = world.getSpawnLocation();
        return area.contains(world.getName(), location.getX(), location.getY(), location.getZ(), spawn.getX(), spawn.getZ());
    }

    boolean ownTeleport(Player player) {
        return ownTeleports.contains(player.getUniqueId());
    }

    /** Staff: sets the state by hand (any direction). Returns false when it is the state already. */
    public boolean force(GateState to) {
        synchronized (lock) {
            if (to == state) {
                if (to == GateState.OPEN && !openCommandsDone) {
                    runOpenCommands();
                    return true;
                }
                return false;
            }
            transition(to, "staff");
            return true;
        }
    }

    /** What /eventgate status shows. */
    String describe() {
        Optional<EventStatus> s = freshStatus(Instant.now());
        return "gate " + state + ", open commands " + (openCommandsDone ? "done" : "not run") + ", opens "
                + config.opensAt() + ", latest " + config.latestOpening() + ", line " + line.size() + ", status "
                + s.map(x -> x.phase() + (x.opened() ? " opened" : "") + ", " + x.counting() + "/" + x.needed()
                        + " counting, " + x.queue().size() + " queued, next " + x.nextStart()).orElse("none");
    }

    private Optional<EventStatus> freshStatus(Instant now) {
        return Duration.between(statusAt, now).compareTo(STATUS_MAX_AGE) > 0 ? Optional.empty() : status;
    }

    /** The clock and the status decide; once a second and right after a status. */
    void evaluate(Instant now) {
        synchronized (lock) {
            GateState next = GateRules.next(state, now, config.opensAt(), config.latestOpening(), freshStatus(now));
            if (next != state) {
                transition(next, next == GateState.OPEN && freshStatus(now).map(EventStatus::opened).orElse(false)
                        ? "the first match is over" : "the clock");
            }
        }
    }

    /** Called with the lock held. The state is saved before anything is done about it. */
    private void transition(GateState to, String why) {
        GateState was = state;
        state = to;
        boolean runCommands = to == GateState.OPEN && !openCommandsDone;
        if (runCommands) {
            // Once: marked before they run, so a crash in between never runs them twice.
            openCommandsDone = true;
        }
        store.save(new GateStore.Saved(to, openCommandsDone));
        plugin.getLogger().info("[gate] " + was + " -> " + to + " (" + why + ")");
        switch (to) {
            case EVENT -> forEachPlayer(this::scheduleEnter);
            case OPEN -> {
                line = newLine();
                leftEvent();
                hideAllBars();
                forEachPlayer(p -> p.sendMessage(messages.get(p, "gate-open")));
                if (runCommands) {
                    runOpenCommands();
                }
            }
            case CLOSED -> {
                line = newLine();
                leftEvent();
                hideAllBars();
            }
        }
    }

    /** The gate is no longer EVENT: nothing is pending any more. */
    private void leftEvent() {
        notAfter.clear();
        retrying.clear();
        retryPending.clear();
        sent.clear();
        sweep.forgetAll();
    }

    /** Called with the lock held (when the commands were not marked yet, they are now). */
    private void runOpenCommands() {
        openCommandsDone = true;
        store.save(new GateStore.Saved(state, true));
        List<String> commands = config.openCommands();
        if (commands.isEmpty()) {
            return;
        }
        Bukkit.getGlobalRegionScheduler().run(plugin, task -> {
            for (String command : commands) {
                plugin.getLogger().info("[gate] open command: " + command);
                try {
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command);
                } catch (RuntimeException e) {
                    plugin.getLogger().warning("[gate] open command failed: " + command + ": " + e);
                }
            }
        });
    }

    private void forEachPlayer(Consumer<Player> action) {
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.getScheduler().run(plugin, task -> action.accept(player), null);
        }
    }

    // Status

    /** The poller read a status (or none: the minigame server did not answer or gave nonsense). */
    void statusRead(Optional<EventStatus> read, Instant now) {
        if (read.isPresent()) {
            status = read;
            statusAt = now;
        }
        evaluate(now);
        announce(notices.update(freshStatus(now), now));
        if (state == GateState.OPEN) {
            planTransfers(now);
        }
    }

    private void announce(List<Notice> list) {
        for (Notice notice : list) {
            switch (notice) {
                case Notice.QueueOpened q -> forEachPlayer(p -> p.sendMessage(messages.get(p, "gate-queue-open")));
                case Notice.Reminder r -> status.ifPresent(s -> forQueued(s.queue(), p -> p.sendMessage(
                        messages.get(p, "queue-reminder",
                                Placeholder.unparsed("time", GateFormat.clock(r.start(),
                                        config.zone())),
                                Placeholder.unparsed("minutes", String.valueOf(r.minutes())),
                                Placeholder.component("click", leaveClick(p))))));
                case Notice.EventOver o -> forQueued(o.wasQueued(),
                        p -> p.sendMessage(messages.get(p, "queue-over")));
            }
        }
    }

    private void forQueued(List<UUID> queue, Consumer<Player> action) {
        for (UUID id : queue) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                player.getScheduler().run(plugin, task -> action.accept(player), null);
            }
        }
    }

    /** Who is online and logged in here, for the presence report. */
    List<UUID> authenticated() {
        List<UUID> ids = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (AuthMeApi.getInstance().isAuthenticated(player)) {
                ids.add(player.getUniqueId());
            }
        }
        return ids;
    }

    // The queue notices on survival

    private Component leaveClick(Player owner) {
        UUID id = owner.getUniqueId();
        ClickCallback<Audience> callback = audience -> {
            // Only the player themselves: the callback checks who clicked, whoever else sees the line.
            if (audience instanceof Player clicker && clicker.getUniqueId().equals(id)) {
                leaveQueue(clicker);
            }
        };
        return messages.get(owner, "queue-leave-click")
                .clickEvent(ClickEvent.callback(callback, options -> options.uses(ClickCallback.UNLIMITED_USES)
                        .lifetime(Duration.ofMinutes(30))))
                .hoverEvent(HoverEvent.showText(messages.get(owner, "queue-leave-hover")));
    }

    private void leaveQueue(Player player) {
        if (client == null) {
            return;
        }
        UUID id = player.getUniqueId();
        Bukkit.getAsyncScheduler().runNow(plugin, task -> {
            String key;
            try {
                key = switch (client.leave(id)) {
                    case "ok" -> "queue-left";
                    case "none" -> "queue-leave-none";
                    default -> "queue-leave-failed";
                };
            } catch (IOException e) {
                plugin.getLogger().info("[gate] leave queue for " + player.getName() + " failed: " + e.getMessage());
                key = "queue-leave-failed";
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            String shown = key;
            player.getScheduler().run(plugin, t -> player.sendMessage(messages.get(player, shown)), null);
        });
    }

    /** After the AuthMe login: tells a queued player they still are. */
    private void queueNotice(Player player) {
        Optional<EventStatus> s = freshStatus(Instant.now());
        if (s.isEmpty() || !s.get().queue().contains(player.getUniqueId()) || !player.isOnline()) {
            return;
        }
        Instant next = s.get().nextStart();
        TagResolver click = Placeholder.component("click", leaveClick(player));
        if (next != null && s.get().willStart()) {
            player.sendMessage(messages.get(player, "queue-still", click, Placeholder.unparsed("time",
                    GateFormat.clock(next, config.zone()))));
        } else {
            player.sendMessage(messages.get(player, "queue-still-notime", click));
        }
    }

    // Players arriving and leaving

    /** AuthMe says the player is logged in. */
    void loggedIn(Player player) {
        scheduleEnter(player);
        player.getScheduler().runDelayed(plugin, task -> queueNotice(player), null, QUEUE_NOTICE_DELAY_TICKS);
    }

    void left(Player player) {
        UUID id = player.getUniqueId();
        line.remove(id);
        plan.again(id);
        notAfter.remove(id);
        retrying.remove(id);
        retryPending.remove(id);
        sent.remove(id);
        sweep.forget(id);
        combat.forget(id);
        ownTeleports.remove(id);
        BossBar bar = bars.remove(id);
        if (bar != null) {
            player.hideBossBar(bar);
        }
    }

    void damaged(UUID player, Instant now) {
        combat.hit(player, now);
    }

    /** EVENT: three seconds after the login the player is brought to spawn and put in the line. */
    private void scheduleEnter(Player player) {
        player.getScheduler().runDelayed(plugin, task -> {
            if (state == GateState.EVENT && !exempt(player) && AuthMeApi.getInstance().isAuthenticated(player)) {
                bringToSpawn(player);
                enter(player);
            }
        }, null, LOGIN_DELAY_TICKS);
    }

    private void bringToSpawn(Player player) {
        if (inside(player.getLocation())) {
            return;
        }
        World world = area.isBox() ? Bukkit.getWorld(area.world()) : player.getWorld();
        if (world == null) {
            return;
        }
        UUID id = player.getUniqueId();
        ownTeleports.add(id);
        player.teleportAsync(world.getSpawnLocation()).whenComplete((done, error) -> ownTeleports.remove(id));
    }

    /**
     * Puts a player in the line, unless they cannot travel (held at spawn, with the reason) or were sent to the
     * minigames three times in five minutes (a button instead). On the player's thread.
     */
    private void enter(Player player) {
        UUID id = player.getUniqueId();
        if (state == GateState.CLOSED || !player.isOnline()) {
            return;
        }
        if (!travel.eligible(player)) {
            if (state == GateState.EVENT) {
                player.sendMessage(messages.get(player, "gate-held"));
            }
            return;
        }
        if (!history.allowed(id, Instant.now())) {
            player.sendMessage(messages.get(player, "gate-loop", Placeholder.component("click",
                    messages.get(player, "gate-loop-click").clickEvent(ClickEvent.runCommand("/minigames")))));
            return;
        }
        InetSocketAddress address = player.getAddress();
        String ip = address == null ? "unknown" : address.getAddress().getHostAddress();
        if (line.add(id, ip) && state == GateState.EVENT) {
            player.sendMessage(messages.get(player, "gate-line"));
        }
    }

    // The line

    /** Async, every 250 ms: the next player the line lets through is sent on their own thread. */
    private void work() {
        if (state == GateState.CLOSED) {
            return;
        }
        Optional<UUID> next = line.next(Instant.now());
        next.ifPresent(id -> {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                // On the way from here, so the sweep does not see a player between the line and the transfer.
                sent.put(id, Instant.now());
                player.getScheduler().run(plugin, task -> transfer(player), null);
            }
        });
    }

    private boolean ready(Player player, Instant now) {
        return player.isOnline() && !player.isDead() && !combat.inCombat(player.getUniqueId(), now);
    }

    private void transfer(Player player) {
        UUID id = player.getUniqueId();
        Instant now = Instant.now();
        if (state == GateState.CLOSED) {
            sent.remove(id);
            return;
        }
        if (!ready(player, now)) {
            sent.remove(id);
            retry(player, RETRY_NOT_READY_TICKS);
            return;
        }
        sent.put(id, now);
        travel.sendToMinigames(player, null, outcome -> {
            if (outcome != BridgeTravel.Outcome.STARTED) {
                sent.remove(id);
            }
            switch (outcome) {
                case STARTED -> {
                    history.record(id, Instant.now());
                    retrying.remove(id);
                    notAfter.remove(id);
                }
                case UNREACHABLE -> {
                    retrying.add(id);
                    retry(player, RETRY_UNREACHABLE_TICKS);
                }
                case NOT_ELIGIBLE -> retrying.remove(id);
            }
        }, retrying.contains(id));
    }

    /** Puts the player in the line again after a while, unless the moment for their start has passed. */
    private void retry(Player player, long ticks) {
        Instant limit = notAfter.get(player.getUniqueId());
        if (limit != null && !Instant.now().plus(Duration.ofMillis(ticks * 50)).isBefore(limit)) {
            return;
        }
        UUID id = player.getUniqueId();
        retryPending.add(id);
        player.getScheduler().runDelayed(plugin, task -> {
            retryPending.remove(id);
            enter(player);
        }, null, ticks);
    }

    // The safety net for a login event that did not fire

    /** Async, every 10 s while EVENT: every player is looked at on their own thread. */
    private void sweepOnce() {
        if (state != GateState.EVENT) {
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.getScheduler().run(plugin, task -> sweepPlayer(player), null);
        }
    }

    private void sweepPlayer(Player player) {
        UUID id = player.getUniqueId();
        Instant now = Instant.now();
        if (state != GateState.EVENT || !player.isOnline()) {
            return;
        }
        boolean authenticated = AuthMeApi.getInstance().isAuthenticated(player);
        Instant handed = sent.get(id);
        boolean beingSent = handed != null && Duration.between(handed, now).compareTo(SENT_WINDOW) < 0;
        EnterSweep.Candidate candidate = new EnterSweep.Candidate(authenticated, exempt(player),
                authenticated && travel.eligible(player), line.position(id) > 0 || beingSent,
                retryPending.contains(id), !history.allowed(id, now));
        if (sweep.due(id, candidate, now)) {
            plugin.getLogger().info("[gate] " + player.getName() + " was not in the line (no login event?): entering");
            bringToSpawn(player);
            enter(player);
        }
    }

    /** OPEN: queued players here are put in the line before the next round. */
    private void planTransfers(Instant now) {
        Optional<EventStatus> current = freshStatus(now);
        if (current.isEmpty()) {
            return;
        }
        EventStatus s = current.get();
        Map<UUID, String> here = new LinkedHashMap<>();
        for (UUID id : s.queue()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && AuthMeApi.getInstance().isAuthenticated(player)) {
                InetSocketAddress address = player.getAddress();
                here.put(id, address == null ? "unknown" : address.getAddress().getHostAddress());
            }
        }
        for (UUID id : plan.due(s, now, here)) {
            Player player = Bukkit.getPlayer(id);
            if (player == null) {
                continue;
            }
            player.getScheduler().run(plugin, task -> {
                // In combat, dead: not now; the next pass (5 s) offers the player again until the start.
                if (state != GateState.OPEN || !ready(player, Instant.now())) {
                    return;
                }
                plan.handed(id);
                notAfter.put(id, s.nextStart());
                enter(player);
            }, null);
        }
    }

    // The bars

    private void refreshBars() {
        if (state != GateState.EVENT) {
            if (!bars.isEmpty()) {
                hideAllBars();
            }
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.getScheduler().run(plugin, task -> updateBar(player), null);
        }
    }

    private void updateBar(Player player) {
        UUID id = player.getUniqueId();
        if (!holds(player) || !player.isOnline()) {
            removeBar(player);
            return;
        }
        int place = line.position(id);
        Optional<EventStatus> s = freshStatus(Instant.now());
        Component title;
        float progress = 1f;
        if (place > 0) {
            title = messages.get(player, "gate-bar-line", Placeholder.unparsed("place", String.valueOf(place)),
                    Placeholder.unparsed("total", String.valueOf(line.size())));
            progress = line.size() == 0 ? 1f : Math.max(0f, Math.min(1f, 1f - (place - 1f) / line.size()));
        } else if (!travel.eligible(player)) {
            title = messages.get(player, "gate-bar-held");
        } else if (s.isPresent()) {
            title = messages.get(player, "gate-bar-status", Placeholder.unparsed("ready",
                    String.valueOf(s.get().counting())), Placeholder.unparsed("needed", String.valueOf(s.get().needed())));
            progress = s.get().needed() <= 0 ? 1f : Math.min(1f, (float) s.get().counting() / s.get().needed());
        } else {
            title = messages.get(player, "gate-bar-nostatus", Placeholder.unparsed("time",
                    GateFormat.clock(config.latestOpening(), config.zone())));
        }
        BossBar bar = bars.computeIfAbsent(id, k -> BossBar.bossBar(Component.empty(), 1f, BossBar.Color.YELLOW,
                BossBar.Overlay.PROGRESS));
        bar.name(title);
        bar.progress(progress);
        player.showBossBar(bar);
    }

    private void removeBar(Player player) {
        BossBar bar = bars.remove(player.getUniqueId());
        if (bar != null) {
            player.hideBossBar(bar);
        }
    }

    private void hideAllBars() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.getScheduler().run(plugin, task -> removeBar(player), null);
        }
        // Entries go only in removeBar (on the player's thread); a quitting player is dealt with in left().
    }
}
