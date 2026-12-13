package be.dbsdw.minigames.event;

import be.dbsdw.minigames.core.api.EventHooks;
import be.dbsdw.minigames.core.api.EventPlay;
import be.dbsdw.minigames.core.lobby.LobbyService;
import be.dbsdw.minigames.core.api.GameRegistry;
import be.dbsdw.minigames.core.api.MatchStarter;
import be.dbsdw.minigames.core.api.ModeSpec;
import be.dbsdw.minigames.event.rules.EventState;
import be.dbsdw.minigames.event.rules.EventTimes;
import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.travel.EventPresence;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * The paintball opening event on the minigame server (see the design in docs/superpowers/specs). With
 * {@code enabled: false} (the default) it only answers {@code /event status}; nothing else is switched on, no gate
 * is installed and no route is served.
 */
public final class EventPlugin extends JavaPlugin {
    private static final String EVENT_MODE = "paintball:event";
    private static final String TDM_MODE = "paintball:tdm";
    /** The event's capture the flag on Kristaldiep; without it there is no vote and every round is Maanwoud. */
    private static final String CTF_MODE = "paintball:ctf-event";
    /** Two seconds in ticks: the join dialog waits for the arrival to settle. */
    private static final long DIALOG_DELAY_TICKS = 40;

    private LangMessages messages;
    private EventController controller;
    /** Read by HTTP threads; null before the event is running and after it was disabled. */
    private volatile EventController live;
    private EventHooks hooks;
    private ExecutorService io;
    private EventStore store;
    private boolean gatesInstalled;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        // Write keys added by a newer version into an existing config.yml, so they can be edited.
        getConfig().options().copyDefaults(true);
        saveConfig();
        messages = LangMessages.load(this);
        EventSettings settings = null;
        if (EventSettings.enabled(getConfig())) {
            try {
                settings = EventSettings.parse(getConfig());
            } catch (IllegalArgumentException e) {
                getLogger().severe("[event] config.yml: " + e.getMessage() + " - the event stays off");
            }
        } else {
            getLogger().info("[event] switched off (enabled: false in config.yml)");
        }
        if (settings == null) {
            registerCommand(null);
            return;
        }
        hooks = getServer().getServicesManager().load(EventHooks.class);
        MatchStarter matches = getServer().getServicesManager().load(MatchStarter.class);
        GameRegistry registry = getServer().getServicesManager().load(GameRegistry.class);
        Optional<ModeSpec> bigMode = registry == null ? Optional.empty() : registry.mode(EVENT_MODE);
        Optional<ModeSpec> tdm = registry == null ? Optional.empty() : registry.mode(TDM_MODE);
        if (hooks == null || matches == null || registry == null || bigMode.isEmpty() || tdm.isEmpty()) {
            getLogger().severe("[event] cannot start: " + (hooks == null ? "MinigameCore's EventHooks is missing. " : "")
                    + (matches == null ? "MatchStarter is missing. " : "")
                    + (registry == null ? "the game registry is missing. " : "")
                    + (bigMode.isEmpty() ? "the mode " + EVENT_MODE + " is missing (is Paintball enabled?). " : "")
                    + (tdm.isEmpty() ? "the mode " + TDM_MODE + " is missing. " : "")
                    + "The plugin is disabled and no gate was installed.");
            hooks = null;
            getServer().getPluginManager().disablePlugin(this); // no gate was installed: onDisable leaves them alone
            return;
        }
        settings = clamp(settings, bigMode.get());
        Optional<ModeSpec> ctfMode = registry.mode(CTF_MODE);
        if (ctfMode.isEmpty()) {
            getLogger().warning("[event] the mode " + CTF_MODE + " is missing: no vote, every round is " + EVENT_MODE);
        }
        EventPlay play = getServer().getServicesManager().load(EventPlay.class);
        if (play == null) {
            getLogger().warning("[event] Paintball offers no warm-up or range (EventPlay): those buttons are off");
        }
        LobbyService lobby = getServer().getServicesManager().load(LobbyService.class);

        io = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "dbsdw-event-store");
            thread.setDaemon(true);
            return thread;
        });
        store = new EventStore(getDataFolder().toPath().resolve("event.yml"), io, getLogger());
        EventState state = store.load().orElseGet(EventState::new);
        controller = new EventController(this, messages, settings, hooks, matches, bigMode.get(), tdm.get(),
                ctfMode.orElse(null), play, lobby, state, store,
                new EventLog(getDataFolder().toPath().resolve("recordings"), io, getLogger()), Instant.now());
        controller.start();

        hooks.travelGate(controller::travelGate);
        hooks.playGate(controller::playGate);
        gatesInstalled = true;
        serveRoutes();
        live = controller;

        getServer().getScheduler().runTaskTimer(this, controller::tick, 20, 20);
        getServer().getPluginManager().registerEvents(new Arrivals(controller), this);
        registerCommand(controller);
        getLogger().info("[event] enabled: queue opens " + settings.times().signup() + ", first match "
                + settings.times().start() + ", deadline " + settings.times().deadline() + ", " + settings.times().needed()
                + " players needed, up to " + settings.times().maxPerTeam() + " per team");
    }

    /** A team cannot be bigger than the mode takes: a smaller mode wins over the config. */
    private EventSettings clamp(EventSettings settings, ModeSpec mode) {
        EventTimes t = settings.times();
        if (t.maxPerTeam() <= mode.maxPerTeam()) {
            return settings;
        }
        getLogger().warning("[event] max-per-team " + t.maxPerTeam() + " is more than " + mode.key() + " takes ("
                + mode.maxPerTeam() + "); using " + mode.maxPerTeam());
        return new EventSettings(settings.zone(), new EventTimes(t.signup(), t.start(), t.deadline(), t.warning(),
                t.breakTime(), t.needed(), mode.maxPerTeam(), t.lowerAfter(), t.lowerNeeded()), settings.money(), settings.latestOpening(),
                settings.flow(), settings.warmupArena(), settings.manualDelay());
    }

    private void registerCommand(EventController forCommand) {
        EventCommand command = new EventCommand(messages, forCommand);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                event.registrar().register("event", "Paintball opening event", command));
    }

    /** The routes survival talks to; handlers run on HTTP threads and only use thread-safe state. */
    private void serveRoutes() {
        try {
            boolean served = hooks.serveSigned("/event", "GET", body -> {
                EventController c = live;
                return c == null ? "" : c.statusText();
            });
            hooks.serveSigned("/event/presence", "POST", body -> {
                EventController c = live;
                if (c == null) {
                    return "";
                }
                c.presence().report(Instant.now(), EventPresence.decode(body).online());
                return c.statusText();
            });
            hooks.serveSigned("/event/leave", "POST", body -> {
                EventController c = live;
                if (c == null) {
                    return "none";
                }
                try {
                    return c.remoteLeave(UUID.fromString(body.strip())) ? "ok" : "none";
                } catch (IllegalArgumentException e) {
                    return "bad";
                }
            });
            if (!served) {
                getLogger().severe("[event] no pack host or ticket secret: survival cannot reach the event. "
                        + "The event runs here, and survival opens at its own latest time.");
            }
        } catch (IllegalArgumentException e) {
            getLogger().severe("[event] a route is already served (" + e.getMessage() + "); is the plugin reloaded?");
        }
    }

    @Override
    public void onDisable() {
        live = null;
        if (controller == null) {
            if (messages != null) {
                messages.close();
            }
            return;
        }
        controller.shutdown();
        getServer().getScheduler().cancelTasks(this);
        if (gatesInstalled && hooks != null) {
            try {
                hooks.travelGate(null);
                hooks.playGate(null);
            } catch (RuntimeException e) {
                getLogger().warning("[event] could not remove the gates: " + e.getMessage());
            }
        }
        io.shutdown();
        try {
            if (!io.awaitTermination(5, TimeUnit.SECONDS)) {
                getLogger().warning("[event] the last saves did not finish in time");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        store.saveNow(controller.state());
        messages.close();
    }

    /** Players who arrive get the dialog; players who leave lose their bar and may get it again next time. */
    private final class Arrivals implements Listener {
        private final EventController events;

        Arrivals(EventController events) {
            this.events = events;
        }

        @EventHandler
        public void onJoin(PlayerJoinEvent e) {
            org.bukkit.entity.Player player = e.getPlayer();
            getServer().getScheduler().runTaskLater(EventPlugin.this, () -> events.joinDialog(player),
                    DIALOG_DELAY_TICKS);
        }

        @EventHandler
        public void onQuit(PlayerQuitEvent e) {
            events.quit(e.getPlayer());
        }
    }
}
