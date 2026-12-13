package be.dbsdw.minigames.watch;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.watch.api.DecisionModel;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * DbsdwWatch: batches Vulcan flags per player with context, asks the decider whether they are false alarms,
 * and lets the decider choose how closely to watch each player. It never punishes anyone itself.
 */
public final class WatchPlugin extends JavaPlugin implements Listener {
    private WatchService service;
    private Recorders recorders;
    private FlagStream flags;
    private Holds holds;
    private HoldEnforcer enforcer;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        holds = new Holds(getDataFolder().toPath().resolve("holds.json"), getLogger());
        enforcer = new HoldEnforcer(this, holds, LangMessages.load(this));
        enforcer.configure(getConfig().getConfigurationSection("hold"));
        getServer().getPluginManager().registerEvents(enforcer, this);
        recorders = new Recorders(this, getConfig().getInt("recording-seconds", 60));
        ContextTracker tracker = new ContextTracker(recorders);
        BlockCapture blocks = new BlockCapture(this);
        // The flag archive (cheats.dbsdw.com) gets every flag; the service is set right below, before any flag.
        flags = new FlagStream(getDataFolder().toPath().resolve("flags-backlog.jsonl"),
                getConfig().getInt("archive.backlog-batches", 200), () -> service.settings().decider(),
                () -> service.settings().server(), getLogger());
        boolean archive = getConfig().getBoolean("archive.enabled", true);
        WatchService.Hooks hooks = new WatchService.Hooks() {
            @Override
            public void levelChanged(UUID id, WatchLevel before, WatchLevel after) {
                recorders.level(id, after);
            }

            @Override
            public JsonArray recording(UUID id) {
                return recorders.recording(id);
            }

            @Override
            public void command(JsonObject command) {
                runCommand(command);
            }

            @Override
            public CompletableFuture<JsonObject> blocks(UUID id, JsonArray recording) {
                return blocks.capture(id, recording);
            }

            @Override
            public void flag(UUID id, String name, Flag flag) {
                if (archive) {
                    flags.add(id, name, flag);
                }
            }

            @Override
            public boolean held(UUID id) {
                return holds.held(id);
            }

            @Override
            public void hold(Hold hold) {
                boolean fresh = !holds.held(hold.id());
                enforcer.apply(holds.put(hold), fresh);
            }
        };
        service = new WatchService(settings(getConfig()), getDataFolder().toPath(),
                getConfig().getInt("queue-max", 500), getLogger(), System::currentTimeMillis, hooks);
        boolean via = getServer().getPluginManager().isPluginEnabled("ViaVersion");

        // Any DBSDW plugin can ask the shared model: Bukkit.getServicesManager().load(DecisionModel.class).
        getServer().getServicesManager().register(DecisionModel.class,
                new SharedModel(() -> service.settings().decider()), this, ServicePriority.Normal);

        boolean vulcan = getServer().getPluginManager().isPluginEnabled("Vulcan");
        if (vulcan && getConfig().getBoolean("watch-flags", true)) {
            getServer().getPluginManager().registerEvents(tracker, this);
            getServer().getPluginManager().registerEvents(new FlagListener(this, service, tracker, via), this);
            getServer().getPluginManager().registerEvents(this, this);
            // Every online player is recorded (a /reload or late enable starts the ones already here).
            getServer().getOnlinePlayers().forEach(p -> recorders.start(p.getUniqueId()));
        } else {
            getLogger().info("Not watching Vulcan flags here (" + (vulcan ? "watch-flags: false" : "no Vulcan")
                    + "); only sharing the decision model.");
        }
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                event.registrar().register("watch", "DbsdwWatch: Vulcan flag review", List.of(),
                        new WatchCommand(this)));

        getServer().getAsyncScheduler().runAtFixedRate(this, t -> service.tick(), 5, 5, TimeUnit.SECONDS);
        getServer().getAsyncScheduler().runAtFixedRate(this, t -> service.retryQueue(), 60, 60, TimeUnit.SECONDS);
        getServer().getAsyncScheduler().runAtFixedRate(this, t -> service.pollCommands(), 15, 15, TimeUnit.SECONDS);
        getServer().getAsyncScheduler().runAtFixedRate(this, t -> flags.flush(), 2, 2, TimeUnit.SECONDS);
        getLogger().info("Watching Vulcan flags; decider " + service.settings().decider().describe()
                + (service.settings().shadow() ? " (shadow mode)" : ""));
    }

    @Override
    public void onDisable() {
        getServer().getAsyncScheduler().cancelTasks(this);
        if (recorders != null) {
            recorders.stopAll();
        }
        if (flags != null && flags.waiting() > 0) {
            try {
                flags.flush().get(5, TimeUnit.SECONDS);
            } catch (Exception e) {
                getLogger().warning("Could not send the last " + flags.waiting() + " flags on shutdown: " + e);
            }
        }
    }

    /** A staff command from the review bot or the staff site that needs the server: a ban, unban or release. */
    private void runCommand(JsonObject command) {
        String type = command.has("type") ? command.get("type").getAsString() : "";
        if (type.equals("release")) {
            release(command);
            return;
        }
        if (!type.equals("ban") && !type.equals("unban")) {
            getLogger().warning("Ignoring an unknown command from the decider: " + type);
            return;
        }
        BanCommand ban = BanCommand.parse(command);
        if (ban == null) {
            getLogger().warning("Refusing a malformed " + type + " command from the decider: " + command);
            return;
        }
        if (!getServer().getPluginManager().isPluginEnabled("LiteBans")) {
            report(ban, false, "LiteBans is not running on this server");
            return;
        }
        getServer().getGlobalRegionScheduler().execute(this, () -> {
            boolean ok;
            try {
                ok = getServer().dispatchCommand(getServer().getConsoleSender(), ban.commandLine());
            } catch (RuntimeException e) {
                getLogger().warning((ban.unban() ? "Unban" : "Ban") + " command failed: " + e);
                ok = false;
            }
            getLogger().info("Staff " + (ban.unban() ? "unban" : "ban") + " (case " + ban.caseId() + ", by "
                    + ban.staff() + "): " + ban.commandLine() + (ok ? "" : " [FAILED]"));
            report(ban, ok, ok ? ban.commandLine() : "the server refused the command");
        });
    }

    private void report(BanCommand ban, boolean ok, String detail) {
        JsonObject result = new JsonObject();
        result.addProperty("id", ban.id());
        result.addProperty("case", ban.caseId());
        result.addProperty("ok", ok);
        result.addProperty("detail", detail);
        service.settings().decider().result(result).exceptionally(e -> {
            getLogger().warning("Could not report the ban result to the decider: " + e.getMessage());
            return null;
        });
    }

    /** Staff decided (Deny, Approve or the site's release button): the hold ends. */
    private void release(JsonObject command) {
        String id = command.has("id") ? command.get("id").getAsString() : "";
        String caseId = command.has("case") ? command.get("case").getAsString() : "";
        String staff = command.has("staff") ? command.get("staff").getAsString() : "staff";
        UUID uuid;
        try {
            uuid = UUID.fromString(command.get("uuid").getAsString());
        } catch (RuntimeException e) {
            getLogger().warning("Refusing a malformed release command from the decider: " + command);
            return;
        }
        Hold hold = release(uuid, staff);
        JsonObject result = new JsonObject();
        result.addProperty("id", id);
        result.addProperty("case", caseId);
        result.addProperty("type", "release");
        result.addProperty("ok", true);
        result.addProperty("detail", hold == null ? "was not held" : "released");
        service.settings().decider().result(result).exceptionally(e -> null);
    }

    /** Ends a hold; returns it, or null when the player was not held. */
    Hold release(UUID uuid, String by) {
        Hold hold = holds.remove(uuid);
        if (hold != null) {
            getLogger().info(hold.name() + " released from the review hold by " + by + " (case " + hold.caseId() + ")");
            enforcer.released(uuid);
        }
        return hold;
    }

    /** Staff hold a player by hand ({@code /watch hold}). */
    Hold holdByHand(UUID uuid, String name, java.util.Set<HoldKind> kinds, String by) {
        Hold hold = new Hold(uuid, name, "manual-" + by, kinds, false, System.currentTimeMillis());
        boolean fresh = !holds.held(uuid);
        Hold merged = holds.put(hold);
        enforcer.apply(merged, fresh);
        getLogger().info(name + " held by hand by " + by + " " + kinds);
        return merged;
    }

    Holds holds() {
        return holds;
    }

    WatchService service() {
        return service;
    }

    FlagStream flags() {
        return flags;
    }

    void reload() {
        reloadConfig();
        service.reconfigure(settings(getConfig()));
        enforcer.configure(getConfig().getConfigurationSection("hold"));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        recorders.start(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        recorders.quit(id, service.watch(id) != null);
    }

    static WatchService.Settings settings(FileConfiguration config) {
        String url = config.getString("decider.url", "").trim();
        Decider decider = url.isEmpty()
                ? new StubDecider(stubAnswer(config.getConfigurationSection("stub")))
                : new HttpDecider(url, config.getString("decider.token", ""),
                        Duration.ofSeconds(Math.max(1, config.getInt("decider.timeout-seconds", 960))));
        Map<WatchLevel, Cadence.Step> steps = new EnumMap<>(WatchLevel.class);
        Cadence defaults = Cadence.defaults();
        for (WatchLevel level : WatchLevel.values()) {
            Cadence.Step d = defaults.step(level);
            ConfigurationSection s = config.getConfigurationSection("levels." + level.key());
            steps.put(level, s == null ? d : new Cadence.Step(s.getInt("flags", d.flags()),
                    Cadence.minutes(s.getDouble("minutes", d.millis() / 60_000.0))));
        }
        Cadence cadence = new Cadence(steps, Cadence.minutes(config.getDouble("decay-minutes", 30)));
        Escalation escalation = new Escalation(config.getDouble("escalation.twice", 0.5),
                config.getDouble("escalation.once", 0.7));
        Trip trip = new Trip(config.getBoolean("trip.enabled", true), config.getInt("trip.score", 150),
                Math.round(config.getDouble("trip.window-seconds", 120) * 1000), config.getInt("trip.min-checks", 2));
        boolean minigames = "minigames".equalsIgnoreCase(config.getString("hold.mode", "survival"));
        return new WatchService.Settings(config.getString("server", "survival"), decider, cadence, escalation,
                config.getBoolean("shadow", true), trip, config.getBoolean("hold.on-model-case", !minigames));
    }

    static Answer stubAnswer(ConfigurationSection stub) {
        double fa = stub == null ? 0.6 : stub.getDouble("verdict.false_alarm", 0.6);
        double rc = stub == null ? 0.1 : stub.getDouble("verdict.real_cheat", 0.1);
        double un = stub == null ? 0.3 : stub.getDouble("verdict.unsure", 0.3);
        WatchLevel next = WatchLevel.byKey(stub == null ? "normal" : stub.getString("next_check", "normal"));
        Map<WatchLevel, Double> nc = new EnumMap<>(WatchLevel.class);
        nc.put(next == null ? WatchLevel.NORMAL : next, 1.0);
        return new Answer(fa, rc, un, nc, "stub");
    }
}
