package be.dbsdw.minigames.pulse;

import com.destroystokyo.paper.event.player.PlayerConnectionCloseEvent;
import com.google.gson.JsonObject;
import io.papermc.paper.connection.PlayerCommonConnection;
import io.papermc.paper.connection.PlayerConfigurationConnection;
import io.papermc.paper.connection.PlayerGameConnection;
import io.papermc.paper.event.connection.configuration.AsyncPlayerConnectionConfigureEvent;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerKickEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Who cannot get past AuthMe's login screen, usually because they forgot their password (survival, server 4).
 *
 * <p>One event per visit goes to the decider ({@code POST pulse/auth}); {@code pulse_stats.lockout_of} turns a
 * row of failed visits into "cannot log in", for the site, the model, the weekly report and a #pulse alert. A visit
 * that never got past the login screen is not play time, so {@link PulsePlugin} drops its session.
 *
 * <p>How a visit ended, from what AuthMe 6 (pre-join dialog on Paper) does: a wrong password, a timeout or the
 * cancel button let the player join and then kick them with one of AuthMe's own messages, which this class reads
 * from AuthMe's message files to know the kick; closing the game during the dialog never reaches the join. The
 * "Forgot password?" button and {@code /email recover} mark the visit. Passwords are never seen: only which button
 * was pressed and how the visit ended.
 */
final class AuthWatch implements Listener {
    /** Paper dialog buttons of AuthMe's pre-join login screen (PaperDialogActionKeys in AuthMe). */
    private static final String RECOVERY_KEY = "authme:prejoin-login/recovery";
    private static final String RECOVERY_SUBMIT_KEY = "authme:prejoin-recovery/submit";

    /** One connection from the login screen to leaving. */
    static final class Visit {
        final String name;
        final long start;
        volatile boolean registered = true;
        volatile boolean joined;
        volatile long authedAt;
        volatile boolean forgot;
        volatile String kick;
        final AtomicReference<Runnable> onLogin = new AtomicReference<>();

        Visit(String name, long start) {
            this.name = name;
            this.start = start;
        }

        boolean authed() {
            return authedAt > 0;
        }
    }

    private final PulseClient client;
    private final Sessions sessions;
    private final Logger log;
    private final Map<String, String> kickTexts;
    private final Object api;
    private final Method isAuthenticated;
    private final Method isRegistered;
    private final Map<UUID, Visit> visits = new ConcurrentHashMap<>();
    private final AtomicLong sent = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();

    private AuthWatch(Plugin plugin, PulseClient client, Sessions sessions, Map<String, String> kickTexts, Object api,
                      Method isAuthenticated, Method isRegistered) {
        this.client = client;
        this.sessions = sessions;
        this.log = plugin.getLogger();
        this.kickTexts = kickTexts;
        this.api = api;
        this.isAuthenticated = isAuthenticated;
        this.isRegistered = isRegistered;
    }

    /** Starts watching when AuthMe runs on this server; null when it does not (minigames) or its API is missing. */
    static AuthWatch start(JavaPlugin plugin, PulseClient client, Sessions sessions) {
        var pm = plugin.getServer().getPluginManager();
        Plugin authme = pm.getPlugin("AuthMe");
        if (authme == null || !authme.isEnabled()) {
            return null;
        }
        ClassLoader loader = authme.getClass().getClassLoader();
        Object api;
        Method authed;
        Method registered;
        try {
            Class<?> apiClass = Class.forName("fr.xephi.authme.api.v3.AuthMeApi", true, loader);
            api = apiClass.getMethod("getInstance").invoke(null);
            authed = apiClass.getMethod("isAuthenticated", Player.class);
            registered = apiClass.getMethod("isRegistered", String.class);
        } catch (ReflectiveOperationException | RuntimeException e) {
            plugin.getLogger().warning("AuthMe found but its API is not: no login watch (" + e + ")");
            return null;
        }
        AuthWatch w = new AuthWatch(plugin, client, sessions, kickTexts(authme.getDataFolder()), api, authed, registered);
        pm.registerEvents(w, plugin);
        int hooked = 0;
        for (String name : List.of("LoginEvent", "RegisterEvent", "RestoreSessionEvent", "FailedLoginEvent")) {
            try {
                Class<? extends Event> c = Class.forName("fr.xephi.authme.events." + name, true, loader).asSubclass(Event.class);
                Method getPlayer = c.getMethod("getPlayer");
                boolean fail = name.equals("FailedLoginEvent");
                pm.registerEvent(c, w, EventPriority.MONITOR, (l, e) -> {
                    if (!c.isInstance(e)) {
                        return;
                    }
                    try {
                        Object p = getPlayer.invoke(e);
                        if (p instanceof Player player) {
                            if (fail) {
                                w.failedLogin(player);
                            } else {
                                w.loggedIn(player);
                            }
                        }
                    } catch (ReflectiveOperationException ex) {
                        // never break AuthMe's own handling
                    }
                }, plugin, true);
                hooked++;
            } catch (ReflectiveOperationException | RuntimeException e) {
                plugin.getLogger().warning("AuthMe event " + name + " not found; the login watch misses it");
            }
        }
        plugin.getLogger().info("Login watch on AuthMe " + authme.getPluginMeta().getVersion() + ": " + hooked
                + " events, " + w.kickTexts.size() + " kick messages known.");
        return w;
    }

    // ------------------------------------------------------------------ AuthMe's kick messages
    /** AuthMe's messages that end a visit at the login screen, in every language file, as plain lowercase text. */
    static Map<String, String> kickTexts(File authmeFolder) {
        Map<String, String> keys = new LinkedHashMap<>();
        keys.put("login.wrong_password", "wrong_password");
        keys.put("login.timeout_error", "timeout");
        keys.put("dialog.login.canceled", "login_cancel");
        keys.put("dialog.register.canceled", "register_cancel");
        Map<String, String> out = new LinkedHashMap<>();
        File[] files = new File(authmeFolder, "messages").listFiles((d, n) -> n.startsWith("messages_") && n.endsWith(".yml"));
        List<File> all = new ArrayList<>(files == null ? List.of() : List.of(files));
        for (File f : all) {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
            keys.forEach((key, kind) -> {
                String text = plain(y.getString(key));
                if (text.length() >= 4) {
                    out.putIfAbsent(text, kind);
                }
            });
        }
        // AuthMe's English defaults, in case a file is missing or was edited away.
        out.putIfAbsent("wrong password!", "wrong_password");
        out.putIfAbsent("you have canceled the login.", "login_cancel");
        out.putIfAbsent("you have canceled the registration.", "register_cancel");
        return out;
    }

    /** Colour codes and spacing out, lowercase: how a kick reason and a message file text are compared. */
    static String plain(String text) {
        if (text == null) {
            return "";
        }
        return text.replaceAll("(?i)[&§][0-9a-fk-orx]", "").replace("%nl%", " ").replaceAll("\\s+", " ")
                .trim().toLowerCase(Locale.ROOT);
    }

    /** The kind of a kick before login: one of AuthMe's own messages, else "kicked" (whitelist, ban, full...). */
    static String classify(Map<String, String> kickTexts, String reason) {
        String r = plain(reason);
        String exact = kickTexts.get(r);
        if (exact != null) {
            return exact;
        }
        for (Map.Entry<String, String> e : kickTexts.entrySet()) {
            if (e.getKey().length() >= 8 && r.contains(e.getKey())) {
                return e.getValue();
            }
        }
        return "kicked";
    }

    /**
     * What to send for a finished visit, or null for nothing. Pure, so the rules are testable: logged in = ok;
     * kicked by AuthMe = that kick; never joined = closed the game at the login screen; joined but left without
     * logging in = left.
     */
    static String outcome(boolean joined, boolean authed, String kick) {
        if (authed) {
            return "ok";
        }
        if (kick != null) {
            return kick;
        }
        return joined ? "left" : "closed";
    }

    // ------------------------------------------------------------------ the visit
    @EventHandler(priority = EventPriority.LOWEST)
    public void onConfigure(AsyncPlayerConnectionConfigureEvent event) {
        var profile = event.getConnection().getProfile();
        UUID id = profile.getId();
        String name = profile.getName();
        if (id == null || name == null || sessions.ignored(name) || sessions.optedOut(id)) {
            return;
        }
        Visit v = new Visit(name, System.currentTimeMillis());
        v.registered = registered(name);
        visits.put(id, v);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClick(PlayerCustomClickEvent event) {
        String key = event.getIdentifier().asString();
        if (!key.equals(RECOVERY_KEY) && !key.equals(RECOVERY_SUBMIT_KEY)) {
            return;
        }
        UUID id = idOf(event.getCommonConnection());
        Visit v = id == null ? null : visits.get(id);
        if (v != null) {
            v.forgot = true;
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        if (sessions.ignored(p.getName()) || sessions.optedOut(p.getUniqueId())) {
            return;
        }
        Visit v = visits.computeIfAbsent(p.getUniqueId(), k -> {
            Visit n = new Visit(p.getName(), System.currentTimeMillis());
            n.registered = registered(p.getName());
            return n;
        });
        v.joined = true;
        if (authenticated(p)) { // a session restored before this listener ran
            loggedIn(p);
        }
    }

    /** AuthMe login, register or restored session: the visit counts as play from now on. */
    void loggedIn(Player p) {
        Visit v = visits.get(p.getUniqueId());
        if (v == null || v.authed()) {
            return;
        }
        v.authedAt = System.currentTimeMillis();
        Runnable r = v.onLogin.getAndSet(null);
        if (r != null) {
            r.run();
        }
    }

    /** A wrong /login after joining (the post-join screen): remembered in case the player leaves without logging in. */
    void failedLogin(Player p) {
        Visit v = visits.get(p.getUniqueId());
        if (v != null && !v.authed()) {
            v.kick = "wrong_password";
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        String m = event.getMessage().toLowerCase(Locale.ROOT);
        if (m.startsWith("/email recover") || m.startsWith("/authme:email recover")) {
            Visit v = visits.get(event.getPlayer().getUniqueId());
            if (v != null) {
                v.forgot = true;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onKick(PlayerKickEvent event) {
        Visit v = visits.get(event.getPlayer().getUniqueId());
        if (v == null || v.authed() || authenticated(event.getPlayer())) {
            return;
        }
        v.kick = classify(kickTexts, PlainTextComponentSerializer.plainText().serialize(event.reason()));
    }

    /** Before AuthMe's own quit handler (HIGHEST) logs the player out: a last look at the login state. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuitEarly(PlayerQuitEvent event) {
        Visit v = visits.get(event.getPlayer().getUniqueId());
        if (v != null && !v.authed() && authenticated(event.getPlayer())) {
            v.authedAt = System.currentTimeMillis();
        }
    }

    /** Closing the game during the pre-join dialog: the connection ends without a join. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(PlayerConnectionCloseEvent event) {
        UUID id = event.getPlayerUniqueId();
        Visit v = visits.get(id);
        if (v != null && !v.joined) {
            visits.remove(id, v);
            send(id, v);
        }
    }

    /** True once the player is logged in (also when AuthMe is not watching this visit). */
    boolean authed(UUID id) {
        Visit v = visits.get(id);
        return v == null || v.authed();
    }

    /** Runs {@code r} once the player is logged in: now when already, else at AuthMe's login (any thread). */
    void whenLoggedIn(Player p, Runnable r) {
        Visit v = visits.get(p.getUniqueId());
        if (v == null || v.authed()) {
            r.run();
            return;
        }
        v.onLogin.set(r);
        if (v.authed()) { // logged in between the check and the set: whoever takes it first runs it
            Runnable late = v.onLogin.getAndSet(null);
            if (late != null) {
                late.run();
            }
        }
    }

    /**
     * The player left (called from PulsePlugin's quit handler): sends the visit and says whether it was play,
     * i.e. whether the player logged in. A player this class does not know counts as play.
     */
    boolean finish(Player p) {
        Visit v = visits.remove(p.getUniqueId());
        if (v == null) {
            return true;
        }
        send(p.getUniqueId(), v);
        return v.authed();
    }

    long sent() {
        return sent.get();
    }

    long failed() {
        return failed.get();
    }

    int watching() {
        return visits.size();
    }

    private void send(UUID id, Visit v) {
        if (client == null) {
            return;
        }
        String kind = outcome(v.joined, v.authed(), v.kick);
        long end = v.authed() ? v.authedAt : System.currentTimeMillis();
        JsonObject body = new JsonObject();
        body.addProperty("uuid", id.toString());
        body.addProperty("name", v.name);
        body.addProperty("server", sessions.server());
        body.addProperty("t", v.start);
        body.addProperty("kind", kind);
        body.addProperty("registered", v.registered);
        body.addProperty("forgot", v.forgot);
        body.addProperty("waited_s", Math.max(0, (end - v.start) / 1000));
        client.post("pulse/auth", body).whenComplete((r, e) -> {
            if (e == null) {
                sent.incrementAndGet();
            } else if (failed.getAndIncrement() % 50 == 0) {
                log.warning("Pulse login watch: could not send a visit (" + e.getMessage() + ")");
            }
        });
    }

    private boolean authenticated(Player p) {
        try {
            return Boolean.TRUE.equals(isAuthenticated.invoke(api, p));
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    private boolean registered(String name) {
        try {
            return !Boolean.FALSE.equals(isRegistered.invoke(api, name));
        } catch (ReflectiveOperationException | RuntimeException e) {
            return true;
        }
    }

    private static UUID idOf(PlayerCommonConnection c) {
        if (c instanceof PlayerConfigurationConnection cc) {
            return cc.getProfile().getId();
        }
        if (c instanceof PlayerGameConnection gc) {
            return gc.getPlayer().getUniqueId();
        }
        return null;
    }
}
