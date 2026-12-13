package be.dbsdw.minigames.pulse;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.pulse.api.PulseMoments;
import com.google.gson.JsonObject;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.net.InetSocketAddress;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerKickEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * DbsdwPulse: records what players do on this server, one session per visit, and sends it to the decider container
 * behind staff.dbsdw.com, where the numbers and the local model explain why players stay or stop. It never changes
 * the game; the only thing a player sees is the welcome-back question after a long break, and /pulse optout.
 */
public final class PulsePlugin extends JavaPlugin implements Listener {
    private Sessions sessions;
    private Sampler sampler;
    private WelcomeBack welcome;
    private PulseClient client;
    private LangMessages messages;
    private Map<String, String> placeholders = Map.of();
    private boolean papi;
    private boolean progress;
    private boolean minigames;
    private String siteUrl;
    /** The Pulse tab in Plan, or null when Plan is missing or plan.enabled is false. */
    private PlanLink plan;
    /** Who cannot get past AuthMe's login screen (survival only), or null without AuthMe. */
    private AuthWatch auth;
    /** The live map's feed (staff.dbsdw.com/map), or null without a decider url or with live-map.enabled false. */
    private LiveFeed live;
    /** Kick reasons seen just before the quit event, so the quit knows it was a kick. */
    private final Map<UUID, String> kicks = new ConcurrentHashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        messages = LangMessages.load(this);
        var config = getConfig();
        String url = config.getString("decider.url", "").trim();
        client = url.isEmpty() ? null : new PulseClient(url, config.getString("decider.token", ""));
        siteUrl = config.getString("site-url", "https://staff.dbsdw.com").replaceAll("/+$", "");
        sessions = new Sessions(config.getString("server", "survival"), client,
                new Outbox(getDataFolder().toPath().resolve("outbox.jsonl"), config.getInt("outbox-max", 2000)), getLogger(),
                config.getStringList("ignore-players"));
        sampler = new Sampler(this, sessions, config.getLong("afk-minutes", 3) * 60_000L, config.getDouble("near-blocks", 32));
        ConfigurationSection snaps = config.getConfigurationSection("snapshots");
        if (snaps != null) {
            Map<String, String> p = new LinkedHashMap<>();
            for (String key : snaps.getKeys(false)) {
                if (key.matches("[a-z0-9_]{1,40}")) {
                    p.put(key, snaps.getString(key, ""));
                }
            }
            placeholders = p;
        }
        var pm = getServer().getPluginManager();
        papi = pm.isPluginEnabled("PlaceholderAPI") && !placeholders.isEmpty();
        progress = pm.isPluginEnabled("DbsdwProgress");
        minigames = pm.isPluginEnabled("MinigameCore");
        pm.registerEvents(this, this);
        pm.registerEvents(new ActivityListener(sessions, lower(config.getStringList("subcommands")),
                lower(config.getStringList("ignore-commands")), sampler), this);
        if (config.getBoolean("welcome-back", true)) {
            welcome = new WelcomeBack(this, messages, client, getLogger());
            pm.registerEvents(welcome, this);
        }
        if (config.getBoolean("login-watch", true)) {
            auth = AuthWatch.start(this, client, sessions);
            if (auth != null) {
                sessions.holdBack(id -> !auth.authed(id)); // no running uploads for a visit stuck at the login screen
            }
        }
        getServer().getServicesManager().register(PulseMoments.class, sessions, this, ServicePriority.Normal);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> event.registrar().register(
                "pulse", "DbsdwPulse: opt out of the player analysis, or (staff) see a player's card", List.of(),
                new PulseCommand(this, messages)));
        if (client != null && config.getBoolean("live-map.enabled", true)) {
            live = new LiveFeed(this, client, sessions, sessions.server(), config.getInt("live-map.max-blocks", 1500));
            pm.registerEvents(live, this);
            live.start(config.getLong("live-map.flush-ms", 500));
        }
        long flush = Math.max(1, config.getLong("flush-minutes", 5));
        var async = getServer().getAsyncScheduler();
        if (client != null && config.getBoolean("plan.enabled", true) && pm.isPluginEnabled("Plan")) {
            plan = PlanPulse.register(this, client);
            if (plan != null) {
                long hours = Math.max(1, config.getLong("plan.changed-hours", 3));
                async.runAtFixedRate(this, t -> plan.refreshChanged(), 5, hours * 60, TimeUnit.MINUTES);
            }
        }
        async.runAtFixedRate(this, t -> sessions.flushRunning(), flush, flush, TimeUnit.MINUTES);
        async.runAtFixedRate(this, t -> sessions.retryOutbox(), 1, 2, TimeUnit.MINUTES);
        async.runAtFixedRate(this, t -> sampler.pairUp(), 10, 10, TimeUnit.SECONDS);
        for (Player p : getServer().getOnlinePlayers()) { // a reload with players online
            p.getScheduler().run(this, t -> begin(p), null);
        }
        getLogger().info("Recording player sessions as '" + sessions.server() + "'"
                + (client == null ? " in stub mode (no decider url: finished sessions stay in outbox.jsonl)"
                : " for " + client.describe()) + "; PlaceholderAPI " + papi + ", DbsdwProgress " + progress
                + ", MinigameCore " + minigames + ", Plan tab " + (plan != null) + ", login watch " + (auth != null) + ", live map " + (live != null) + ".");
    }

    @Override
    public void onDisable() {
        getServer().getAsyncScheduler().cancelTasks(this);
        if (sampler != null) {
            sampler.stopAll();
        }
        if (sessions != null) {
            sessions.stopAll(System.currentTimeMillis());
        }
    }

    Sessions sessions() {
        return sessions;
    }

    PulseClient client() {
        return client;
    }

    AuthWatch auth() {
        return auth;
    }

    String siteUrl() {
        return siteUrl;
    }

    /** Plan shows the player's new values (or none after an opt-out); a no-op without the Plan tab. */
    void refreshPlan(UUID player, String name, long delaySeconds) {
        if (plan != null) {
            getServer().getAsyncScheduler().runDelayed(this, t -> plan.refresh(player, name),
                    Math.max(1, delaySeconds), TimeUnit.SECONDS);
        }
    }

    void optOut(Player player, boolean out) {
        sessions.optOut(player.getUniqueId(), out);
        if (out) {
            sampler.stop(player.getUniqueId());
        } else if (sessions.get(player.getUniqueId()) == null) {
            begin(player);
        }
    }

    // ---------------------------------------------------------------- join and quit
    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Session s = begin(player);
        if (s == null || client == null) {
            return;
        }
        // The welcome-back question and the opt-out check wait until AuthMe has logged the player in: a player stuck
        // at the login screen must not use up the question.
        if (auth != null) {
            auth.whenLoggedIn(player, () -> announce(player));
        } else {
            announce(player);
        }
    }

    private void announce(Player player) {
        JsonObject body = new JsonObject();
        body.addProperty("uuid", player.getUniqueId().toString());
        body.addProperty("name", player.getName());
        body.addProperty("server", sessions.server());
        client.post("pulse/join", body).thenAccept(r -> {
            if (r.has("optout") && r.get("optout").getAsBoolean()) {
                player.getScheduler().run(this, t -> {
                    sessions.optOut(player.getUniqueId(), true);
                    sampler.stop(player.getUniqueId());
                }, null);
            } else if (welcome != null && r.has("welcome_back") && r.get("welcome_back").getAsBoolean()) {
                welcome.due(player.getUniqueId(), r.has("away_days") && !r.get("away_days").isJsonNull()
                        ? r.get("away_days").getAsInt() : 14);
            }
        }).exceptionally(e -> null);
    }

    /** Starts a session (on the player's thread): client details, statistics and snapshots at the start. */
    private Session begin(Player player) {
        long now = System.currentTimeMillis();
        Session s = sessions.begin(player, now);
        if (s == null) {
            return null;
        }
        InetSocketAddress host = player.getVirtualHost();
        Locale locale = player.locale();
        s.client(player.getClientBrandName(), protocol(player), locale == null ? null : locale.toLanguageTag(),
                host == null ? null : host.getHostString().toLowerCase(Locale.ROOT));
        s.statsStart(Stats.read(player));
        s.snapshotStart(snapshot(player));
        if (minigames) {
            Hooks.Minigames.read(player).thenAccept(s::snapshotStart).exceptionally(e -> null);
        }
        if (!player.hasPlayedBefore()) {
            s.moment(now, "first_join", sessions.server());
        }
        sampler.start(player);
        return s;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onKick(PlayerKickEvent event) {
        String reason = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(event.reason());
        kicks.put(event.getPlayer().getUniqueId(), event.getCause() == PlayerKickEvent.Cause.TIMEOUT ? "timeout"
                : Categories.kickClass(reason));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        String kick = kicks.remove(player.getUniqueId());
        sampler.stop(player.getUniqueId());
        Session s = sessions.end(player.getUniqueId());
        // Never logged in (wrong password, closed the login screen...): AuthWatch reports the visit; it was not play.
        if (auth != null && !auth.finish(player)) {
            return;
        }
        if (s == null) {
            return;
        }
        long now = System.currentTimeMillis();
        String quit = kick == null ? (event.getReason() == PlayerQuitEvent.QuitReason.TIMED_OUT ? "timeout" : "quit")
                : kick.equals("timeout") ? "timeout" : "kick";
        s.statsEnd(Stats.read(player));
        s.snapshotEnd(snapshot(player));
        CompletableFuture<Map<String, String>> mg = minigames ? Hooks.Minigames.read(player)
                : CompletableFuture.completedFuture(Map.of());
        s.finish(now, quit, "kick".equals(quit) ? kick : null);
        refreshPlan(player.getUniqueId(), player.getName(), 60); // once the finished session has reached the decider
        // The minigame stats come from MinigameCore's database thread; wait for them (at most 3 s), then send.
        mg.completeOnTimeout(Map.of(), 3, TimeUnit.SECONDS).exceptionally(e -> Map.of()).thenAccept(values -> {
            s.snapshotEnd(values);
            sessions.sendFinal(s.toJson(true));
        });
    }

    private Map<String, String> snapshot(Player player) {
        Map<String, String> out = new LinkedHashMap<>();
        try {
            if (papi) {
                out.putAll(Hooks.Papi.read(player, placeholders));
            }
            if (progress) {
                out.putAll(Hooks.Progress.read(player));
            }
        } catch (RuntimeException e) { // a broken placeholder must never break a join or quit
            getLogger().warning("Pulse snapshot for " + player.getName() + " failed: " + e);
        }
        return out;
    }

    private static Integer protocol(Player player) {
        int v = player.getProtocolVersion();
        return v > 0 ? v : null;
    }

    private static Set<String> lower(List<String> list) {
        Set<String> out = new HashSet<>();
        for (String s : list) {
            out.add(Categories.clean(s));
        }
        return out;
    }
}
