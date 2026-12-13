package be.dbsdw.minigames.pulse;

import com.djrapitops.plan.capability.CapabilityService;
import com.djrapitops.plan.extension.CallEvents;
import com.djrapitops.plan.extension.Caller;
import com.djrapitops.plan.extension.DataExtension;
import com.djrapitops.plan.extension.ElementOrder;
import com.djrapitops.plan.extension.ExtensionService;
import com.djrapitops.plan.extension.FormatType;
import com.djrapitops.plan.extension.NotReadyException;
import com.djrapitops.plan.extension.annotation.BooleanProvider;
import com.djrapitops.plan.extension.annotation.Conditional;
import com.djrapitops.plan.extension.annotation.NumberProvider;
import com.djrapitops.plan.extension.annotation.PercentageProvider;
import com.djrapitops.plan.extension.annotation.PluginInfo;
import com.djrapitops.plan.extension.annotation.StringProvider;
import com.djrapitops.plan.extension.annotation.Tab;
import com.djrapitops.plan.extension.annotation.TabInfo;
import com.djrapitops.plan.extension.annotation.TabOrder;
import com.djrapitops.plan.extension.annotation.TableProvider;
import com.djrapitops.plan.extension.icon.Color;
import com.djrapitops.plan.extension.icon.Family;
import com.djrapitops.plan.extension.icon.Icon;
import com.djrapitops.plan.extension.table.Table;
import com.djrapitops.plan.extension.table.TableColumnFormat;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

/**
 * The "Pulse" tab on Plan's player and server pages (plan.dbsdw.com): a Plan DataExtension whose values come from
 * the decider container ({@code GET /pulse/plan/...}, see tools/watch/decider/pulse_plan.py). The only class that
 * imports Plan.
 *
 * <p>Plan calls the providers on its own threads, never a region thread, so they fetch from the decider and wait
 * (at most {@link #TIMEOUT_S} s). One fetch per player serves all of that player's providers ({@link #CACHE_MS}).
 * When the decider is unreachable the providers throw {@link NotReadyException} and Plan keeps the last values.
 *
 * <p>Plan's invalidation works for every player at once, so a player's values are removed with hidden conditions
 * instead: {@code pulseData} is false for an unknown or opted-out player, and Plan then deletes every value and
 * table that needs it for that player alone. {@code pulseVerdict}, {@code pulseRisk} and {@code pulseRecent} do the
 * same for the model's answers, the risk and the last 30 days.
 */
@PluginInfo(name = "Pulse", iconName = "heartbeat", iconFamily = Family.SOLID, color = Color.RED)
@TabInfo(tab = PlanPulse.STATUS, iconName = "heartbeat", iconFamily = Family.SOLID,
        elementOrder = {ElementOrder.VALUES, ElementOrder.TABLE})
@TabInfo(tab = PlanPulse.PLAY, iconName = "gamepad", iconFamily = Family.SOLID,
        elementOrder = {ElementOrder.VALUES, ElementOrder.TABLE})
@TabInfo(tab = PlanPulse.SOCIAL, iconName = "user-friends", iconFamily = Family.SOLID,
        elementOrder = {ElementOrder.TABLE})
@TabOrder({PlanPulse.STATUS, PlanPulse.PLAY, PlanPulse.SOCIAL})
public final class PlanPulse implements DataExtension {
    static final String STATUS = "Status";
    static final String PLAY = "Gedrag";
    static final String SOCIAL = "Sociaal";
    static final long TIMEOUT_S = 20;
    static final long CACHE_MS = 30_000;
    private static final String NONE = "–";
    private static final String UNSURE = "Onzeker";
    private static final String[] NEEDED = {"DATA_EXTENSION_VALUES", "DATA_EXTENSION_TABLES",
            "DATA_EXTENSION_NOT_READY_EXCEPTION"};

    private final PulseClient client;
    private final Logger log;
    private final Map<UUID, Cached> players = new ConcurrentHashMap<>();
    private final AtomicReference<Cached> server = new AtomicReference<>();
    private final AtomicLong lastWarning = new AtomicLong();

    private record Cached(long at, JsonObject data) {
    }

    PlanPulse(PulseClient client, Logger log) {
        this.client = client;
        this.log = log;
    }

    /**
     * Registers the extension when Plan offers what it needs, and again whenever Plan reloads. Returns the link the
     * plugin uses to ask for refreshes, or null when Plan cannot take the extension (the reason is logged).
     */
    static PlanLink register(PulsePlugin plugin, PulseClient client) {
        Logger log = plugin.getLogger();
        CapabilityService caps = CapabilityService.getInstance();
        for (String cap : NEEDED) {
            if (!caps.hasCapability(cap)) {
                log.warning("Plan has no " + cap + ": the Pulse tab in Plan is off. Update Plan to 5.9 or newer.");
                return null;
            }
        }
        PlanPulse extension = new PlanPulse(client, log);
        Link link = new Link(extension, client, log);
        link.register();
        caps.registerEnableListener(enabled -> {
            if (enabled) {
                link.register();
            }
        });
        return link;
    }

    /** Holds Plan's Caller; everything the rest of the plugin does with Plan goes through here. */
    private static final class Link implements PlanLink {
        private final PlanPulse extension;
        private final PulseClient client;
        private final Logger log;
        private volatile Caller caller;
        /** The decider's clock at the last check for changed players; starts a day back so a restart misses nothing. */
        private final AtomicLong since = new AtomicLong(System.currentTimeMillis() - 24 * 3_600_000L);

        Link(PlanPulse extension, PulseClient client, Logger log) {
            this.extension = extension;
            this.client = client;
            this.log = log;
        }

        void register() {
            try {
                Optional<Caller> c = ExtensionService.getInstance().register(extension);
                caller = c.orElse(null);
                if (caller == null) {
                    log.warning("Plan did not take the Pulse extension (disabled in Plan's config.yml?).");
                } else {
                    log.info("Pulse tab registered in Plan.");
                }
            } catch (IllegalStateException | IllegalArgumentException e) {
                caller = null;
                log.warning("Plan refused the Pulse extension: " + e);
            }
        }

        @Override
        public void refresh(UUID player, String name) {
            Caller c = caller;
            if (c != null) {
                extension.players.remove(player);
                c.updatePlayerData(player, name);
            }
        }

        @Override
        public void refreshChanged() {
            if (caller == null) {
                return;
            }
            JsonObject r;
            try {
                r = client.get("pulse/plan/changed?since=" + since.get()).get(TIMEOUT_S, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (ExecutionException | TimeoutException e) {
                extension.warn("pulse/plan/changed", e);
                return;
            }
            int n = 0;
            for (JsonElement x : array(r, "players")) {
                JsonObject p = x.getAsJsonObject();
                refresh(UUID.fromString(p.get("uuid").getAsString()), p.get("name").getAsString());
                n++;
            }
            since.set(r.get("now").getAsLong());
            if (n > 0) {
                log.info("Plan: refreshed the Pulse values of " + n + " player(s) that changed without joining.");
            }
        }
    }

    @Override
    public CallEvents[] callExtensionMethodsOn() {
        // Quits refresh a minute later (PulsePlugin), once the finished session has reached the decider.
        return new CallEvents[]{CallEvents.PLAYER_JOIN, CallEvents.SERVER_PERIODICAL, CallEvents.SERVER_EXTENSION_REGISTER};
    }

    // ---------------------------------------------------------------- fetching
    private JsonObject player(UUID uuid) {
        Cached c = players.get(uuid);
        long now = System.currentTimeMillis();
        if (c != null && now - c.at() < CACHE_MS) {
            return c.data();
        }
        JsonObject data = fetch("pulse/plan/player?uuid=" + uuid);
        players.put(uuid, new Cached(now, data));
        if (players.size() > 500) {
            players.values().removeIf(x -> now - x.at() >= CACHE_MS);
        }
        return data;
    }

    private JsonObject server() {
        Cached c = server.get();
        long now = System.currentTimeMillis();
        if (c != null && now - c.at() < CACHE_MS) {
            return c.data();
        }
        JsonObject data = fetch("pulse/plan/server");
        server.set(new Cached(now, data));
        return data;
    }

    private JsonObject fetch(String path) {
        try {
            return client.get(path).get(TIMEOUT_S, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new NotReadyException();
        } catch (ExecutionException | TimeoutException e) {
            warn(path, e);
            throw new NotReadyException(); // Plan keeps the last values
        }
    }

    /** One warning per 10 minutes: Plan asks often, and a down decider is already visible in /pulse status. */
    void warn(String path, Exception e) {
        long now = System.currentTimeMillis();
        long last = lastWarning.get();
        if (now - last > 600_000 && lastWarning.compareAndSet(last, now)) {
            Throwable cause = e instanceof ExecutionException && e.getCause() != null ? e.getCause() : e;
            log.warning("Plan asked for Pulse values but " + path + " failed: " + cause + " (Plan keeps the old values).");
        }
    }

    private static boolean has(JsonObject o, String key) {
        return o.has(key) && !o.get(key).isJsonNull();
    }

    private static String str(JsonObject o, String key, String fallback) {
        return has(o, key) ? o.get(key).getAsString() : fallback;
    }

    private static long num(JsonObject o, String key) {
        return has(o, key) ? o.get(key).getAsLong() : 0;
    }

    private static double dbl(JsonObject o, String key) {
        return has(o, key) ? o.get(key).getAsDouble() : 0;
    }

    private static JsonArray array(JsonObject o, String key) {
        return has(o, key) && o.get(key).isJsonArray() ? o.getAsJsonArray(key) : new JsonArray();
    }

    private static String percent(JsonObject o, String key) {
        return has(o, key) ? Math.round(o.get(key).getAsDouble() * 100) + "%" : NONE;
    }

    private static Icon icon(String name, Color color) {
        return new Icon(Family.SOLID, name, color);
    }

    /** Pairs of [label, count] as a two-column table. */
    private static Table pairs(JsonArray rows, String first, String firstIcon, String second, Color color) {
        Table.Factory t = Table.builder().columnOne(first, icon(firstIcon, color)).columnTwo(second, icon("hashtag", color));
        for (JsonElement x : rows) {
            JsonArray r = x.getAsJsonArray();
            t.addRow(r.get(0).getAsString(), r.get(1).getAsLong());
        }
        return t.build();
    }

    // ---------------------------------------------------------------- player: conditions
    @BooleanProvider(text = "Pulse-data", conditionName = "pulseData", hidden = true)
    public boolean pulseData(UUID uuid) {
        return player(uuid).get("found").getAsBoolean();
    }

    @BooleanProvider(text = "Pulse-modelcheck", conditionName = "pulseVerdict", hidden = true)
    public boolean pulseVerdict(UUID uuid) {
        return has(player(uuid), "checked");
    }

    @BooleanProvider(text = "Pulse-risico", conditionName = "pulseRisk", hidden = true)
    public boolean pulseRisk(UUID uuid) {
        return has(player(uuid), "risk");
    }

    @BooleanProvider(text = "Pulse-recent", conditionName = "pulseRecent", hidden = true)
    public boolean pulseRecent(UUID uuid) {
        return num(player(uuid), "sessions_30") > 0;
    }

    // ---------------------------------------------------------------- player: Status
    @Conditional("pulseData")
    @Tab(STATUS)
    @StringProvider(text = "Status", description = "Volgens de regels: nieuw, actief, koelt af, gestopt of terug na pauze",
            priority = 100, iconName = "heartbeat", iconColor = Color.RED, showInPlayerTable = true)
    public String status(UUID uuid) {
        return str(player(uuid), "status", NONE);
    }

    @Conditional("pulseData")
    @Tab(STATUS)
    @StringProvider(text = "Waarom", description = "De reden voor de status", priority = 99, iconName = "info-circle",
            iconColor = Color.GREY)
    public String why(UUID uuid) {
        return str(player(uuid), "why", NONE);
    }

    @Conditional("pulseRisk")
    @Tab(STATUS)
    @PercentageProvider(text = "Risico volgende week", description = "Kans (model) dat de speler volgende week niet speelt",
            priority = 98, iconName = "exclamation-triangle", iconColor = Color.ORANGE, showInPlayerTable = true)
    public double risk(UUID uuid) {
        return dbl(player(uuid), "risk");
    }

    @Conditional("pulseVerdict")
    @Tab(STATUS)
    @StringProvider(text = "Reden om te stoppen", description = "Het antwoord van het model (Onzeker = geen duidelijke reden)",
            priority = 97, iconName = "door-open", iconColor = Color.DEEP_ORANGE)
    public String stopReason(UUID uuid) {
        return str(player(uuid), "stop_reason", UNSURE);
    }

    @Conditional("pulseVerdict")
    @Tab(STATUS)
    @StringProvider(text = "Reden om te blijven", description = "Het antwoord van het model (Onzeker = geen duidelijke reden)",
            priority = 96, iconName = "heart", iconColor = Color.GREEN)
    public String stayReason(UUID uuid) {
        return str(player(uuid), "stay_reason", UNSURE);
    }

    @Conditional("pulseVerdict")
    @Tab(STATUS)
    @StringProvider(text = "Type speler", description = "Waar de speler zijn tijd aan besteedt (model)", priority = 95,
            iconName = "user-tag", iconColor = Color.BLUE)
    public String playerType(UUID uuid) {
        return str(player(uuid), "player_type", UNSURE);
    }

    @Conditional("pulseVerdict")
    @Tab(STATUS)
    @StringProvider(text = "Suggestie voor staff", description = "Wat staff kan proberen (model)", priority = 94,
            iconName = "lightbulb", iconColor = Color.AMBER)
    public String suggestion(UUID uuid) {
        return str(player(uuid), "suggestion", UNSURE);
    }

    @Conditional("pulseVerdict")
    @Tab(STATUS)
    @NumberProvider(text = "Laatste modelcheck", format = FormatType.DATE_YEAR, priority = 93, iconName = "robot",
            iconColor = Color.GREY)
    public long checked(UUID uuid) {
        return num(player(uuid), "checked");
    }

    @Conditional("pulseData")
    @Tab(STATUS)
    @NumberProvider(text = "Speeldagen (14 d)", priority = 92, iconName = "calendar-check", iconColor = Color.TEAL)
    public long days14(UUID uuid) {
        return num(player(uuid), "days_14");
    }

    @Conditional("pulseData")
    @Tab(STATUS)
    @NumberProvider(text = "Eerste keer gezien (Pulse)", format = FormatType.DATE_YEAR, priority = 91,
            iconName = "calendar-plus", iconColor = Color.GREY)
    public long firstSeen(UUID uuid) {
        return num(player(uuid), "first_seen");
    }

    // ---------------------------------------------------------------- player: Gedrag
    @Conditional("pulseData")
    @Tab(PLAY)
    @NumberProvider(text = "Sessies (30 d)", priority = 90, iconName = "sign-in-alt", iconColor = Color.BLUE)
    public long sessions30(UUID uuid) {
        return num(player(uuid), "sessions_30");
    }

    @Conditional("pulseData")
    @Tab(PLAY)
    @NumberProvider(text = "Actief gespeeld (30 d)", description = "Zonder AFK", format = FormatType.TIME_MILLISECONDS,
            priority = 89, iconName = "clock", iconColor = Color.GREEN)
    public long active30(UUID uuid) {
        return num(player(uuid), "active_ms_30");
    }

    @Conditional("pulseData")
    @Tab(PLAY)
    @NumberProvider(text = "Frustratiemomenten (30 d)", description = "Rage-quit, lag-quit, verward, vast, alleen, itemverlies, kick",
            priority = 88, iconName = "angry", iconColor = Color.RED)
    public long frustration30(UUID uuid) {
        return num(player(uuid), "frustration_30");
    }

    @Conditional("pulseData")
    @Tab(PLAY)
    @NumberProvider(text = "Kicks (30 d)", priority = 87, iconName = "user-slash", iconColor = Color.DEEP_ORANGE)
    public long kicks30(UUID uuid) {
        return num(player(uuid), "kicks_30");
    }

    @Conditional("pulseRecent")
    @Tab(PLAY)
    @PercentageProvider(text = "AFK (30 d)", description = "Deel van de speeltijd AFK", priority = 86, iconName = "bed",
            iconColor = Color.GREY)
    public double afk(UUID uuid) {
        return dbl(player(uuid), "afk_share");
    }

    @Conditional("pulseRecent")
    @Tab(PLAY)
    @PercentageProvider(text = "Alleen online (30 d)", description = "Deel van de speeltijd zonder andere spelers in de buurt",
            priority = 85, iconName = "user", iconColor = Color.GREY)
    public double alone(UUID uuid) {
        return dbl(player(uuid), "alone_share");
    }

    @Conditional("pulseRecent")
    @Tab(PLAY)
    @StringProvider(text = "Gemiddelde ping (30 d)", priority = 84, iconName = "signal", iconColor = Color.LIGHT_BLUE)
    public String ping(UUID uuid) {
        JsonObject p = player(uuid);
        return has(p, "ping_avg") ? p.get("ping_avg").getAsLong() + " ms" : NONE;
    }

    @Conditional("pulseRecent")
    @Tab(PLAY)
    @StringProvider(text = "Laagste TPS bij de speler (30 d)", priority = 83, iconName = "tachometer-alt",
            iconColor = Color.LIGHT_BLUE)
    public String tps(UUID uuid) {
        return str(player(uuid), "tps_min", NONE);
    }

    @Conditional("pulseData")
    @Tab(PLAY)
    @StringProvider(text = "Client", priority = 82, iconName = "laptop", iconColor = Color.GREY)
    public String brand(UUID uuid) {
        return str(player(uuid), "brand", NONE);
    }

    @Conditional("pulseData")
    @Tab(PLAY)
    @TableProvider(tableColor = Color.RED)
    public Table frustrationMoments(UUID uuid) {
        return pairs(array(player(uuid), "frustration"), "Frustratiemoment (30 d)", "angry", "Aantal", Color.RED);
    }

    @Conditional("pulseData")
    @Tab(PLAY)
    @TableProvider(tableColor = Color.BLUE)
    public Table commands(UUID uuid) {
        return pairs(array(player(uuid), "commands"), "Command (30 d)", "terminal", "Keer", Color.BLUE);
    }

    @Conditional("pulseData")
    @Tab(PLAY)
    @TableProvider(tableColor = Color.ORANGE)
    public Table failedCommands(UUID uuid) {
        return pairs(array(player(uuid), "failed"), "Mislukt command (30 d)", "times-circle", "Keer", Color.ORANGE);
    }

    // ---------------------------------------------------------------- player: Sociaal
    @Conditional("pulseData")
    @Tab(SOCIAL)
    @TableProvider(tableColor = Color.GREEN)
    public Table friends(UUID uuid) {
        Table.Factory t = Table.builder()
                .columnOne("Speelt met (30 d)", icon("user-friends", Color.GREEN))
                .columnOneFormat(TableColumnFormat.PLAYER_NAME)
                // No TIME_MILLISECONDS format: its name is longer than Plan's format_2 column (MariaDB
                // "Data too long"), so the whole table failed to save. Plain text instead.
                .columnTwo("Samen in de buurt", icon("clock", Color.GREEN))
                .columnThree("Berichten", icon("envelope", Color.GREEN));
        for (JsonElement x : array(player(uuid), "friends")) {
            JsonObject f = x.getAsJsonObject();
            t.addRow(f.get("name").getAsString(), duration(num(f, "near_min")), num(f, "msgs"));
        }
        return t.build();
    }

    static String duration(long minutes) {
        return minutes < 60 ? minutes + " min" : minutes / 60 + " u " + minutes % 60 + " min";
    }

    // ---------------------------------------------------------------- server: Status
    @Tab(STATUS)
    @NumberProvider(text = "Spelers vandaag", priority = 100, iconName = "users", iconColor = Color.GREEN)
    public long today() {
        return num(server(), "today");
    }

    @Tab(STATUS)
    @NumberProvider(text = "Spelers (7 d)", priority = 99, iconName = "users", iconColor = Color.GREEN)
    public long week() {
        return num(server(), "week");
    }

    @Tab(STATUS)
    @NumberProvider(text = "Spelers (30 d)", priority = 98, iconName = "users", iconColor = Color.GREEN)
    public long month() {
        return num(server(), "month");
    }

    @Tab(STATUS)
    @NumberProvider(text = "Nieuwe spelers (7 d)", priority = 97, iconName = "user-plus", iconColor = Color.LIGHT_GREEN)
    public long newWeek() {
        return num(server(), "new_week");
    }

    @Tab(STATUS)
    @NumberProvider(text = "Nieuwe spelers (30 d)", priority = 96, iconName = "user-plus", iconColor = Color.LIGHT_GREEN)
    public long newMonth() {
        return num(server(), "new_month");
    }

    @Tab(STATUS)
    @StringProvider(text = "Stickiness", description = "Gemiddeld per dag van de spelers van de maand (DAU/MAU, 7 d)",
            priority = 95, iconName = "magnet", iconColor = Color.PURPLE)
    public String stickiness() {
        return percent(server(), "stickiness");
    }

    @Tab(STATUS)
    @NumberProvider(text = "Actief gespeeld (30 d)", description = "Alle spelers samen, zonder AFK",
            format = FormatType.TIME_MILLISECONDS, priority = 94, iconName = "clock", iconColor = Color.TEAL)
    public long hoursMonth() {
        return Math.round(dbl(server(), "hours_month") * 3_600_000L);
    }

    @Tab(STATUS)
    @StringProvider(text = "Mediane sessie (30 d)", priority = 93, iconName = "stopwatch", iconColor = Color.TEAL)
    public String sessionMedian() {
        JsonObject s = server();
        return has(s, "session_median_min") ? Math.round(s.get("session_median_min").getAsDouble()) + " min" : NONE;
    }

    @Tab(STATUS)
    @StringProvider(text = "Laatste weekrapport", description = "Volledig rapport in #pulse en op staff.dbsdw.com",
            priority = 92, iconName = "file-alt", iconColor = Color.GREY)
    public String report() {
        return str(server(), "report_week", NONE);
    }

    @Tab(STATUS)
    @TableProvider(tableColor = Color.RED)
    public Table statuses() {
        return pairs(array(server(), "statuses"), "Status (spelers van 30 d)", "heartbeat", "Spelers", Color.RED);
    }

    @Tab(STATUS)
    @TableProvider(tableColor = Color.ORANGE)
    public Table atRisk() {
        Table.Factory t = Table.builder()
                .columnOne("Risico om te stoppen", icon("exclamation-triangle", Color.ORANGE))
                .columnOneFormat(TableColumnFormat.PLAYER_NAME)
                .columnTwo("Risico", icon("percent", Color.ORANGE))
                .columnThree("Status", icon("heartbeat", Color.ORANGE))
                .columnFour("Reden", icon("door-open", Color.ORANGE));
        for (JsonElement x : array(server(), "at_risk")) {
            JsonObject r = x.getAsJsonObject();
            t.addRow(r.get("name").getAsString(), percent(r, "risk"), str(r, "status", NONE), str(r, "reason", UNSURE));
        }
        return t.build();
    }

    @Tab(STATUS)
    @TableProvider(tableColor = Color.DEEP_ORANGE)
    public Table churn() {
        Table.Factory t = Table.builder()
                .columnOne("Vaste speler, nu weg", icon("door-open", Color.DEEP_ORANGE))
                .columnOneFormat(TableColumnFormat.PLAYER_NAME)
                .columnTwo("Dagen weg", icon("calendar-times", Color.DEEP_ORANGE))
                .columnThree("Speeldagen ervoor", icon("calendar-check", Color.DEEP_ORANGE))
                .columnFour("Reden", icon("comment", Color.DEEP_ORANGE));
        for (JsonElement x : array(server(), "churn")) {
            JsonObject r = x.getAsJsonObject();
            t.addRow(r.get("name").getAsString(), num(r, "away_days"), num(r, "days_before"), str(r, "reason", UNSURE));
        }
        return t.build();
    }

    // ---------------------------------------------------------------- server: Gedrag
    @Tab(PLAY)
    @StringProvider(text = "Grootste afhaker (nieuwe spelers)", description = "De funnelstap waar de meeste nieuwe spelers afhaken",
            priority = 90, iconName = "filter", iconColor = Color.PURPLE)
    public String biggestDrop() {
        return str(server(), "biggest_drop", NONE);
    }

    @Tab(PLAY)
    @TableProvider(tableColor = Color.RED)
    public Table frustration() {
        Table.Factory t = Table.builder()
                .columnOne("Frustratiemoment", icon("angry", Color.RED))
                .columnTwo("Deze week", icon("hashtag", Color.RED))
                .columnThree("Vorige week", icon("history", Color.RED));
        for (JsonElement x : array(server(), "frustration")) {
            JsonArray r = x.getAsJsonArray();
            t.addRow(r.get(0).getAsString(), r.get(1).getAsLong(), r.get(2).getAsLong());
        }
        return t.build();
    }

    @Tab(PLAY)
    @TableProvider(tableColor = Color.PURPLE)
    public Table funnel() {
        Table.Factory t = Table.builder()
                .columnOne("Nieuwe spelers (60 d): stap", icon("filter", Color.PURPLE))
                .columnTwo("Gehaald", icon("check", Color.PURPLE))
                .columnThree("Van", icon("users", Color.PURPLE))
                .columnFour("Deel", icon("percent", Color.PURPLE));
        for (JsonElement x : array(server(), "funnel")) {
            JsonArray r = x.getAsJsonArray();
            long passed = r.get(1).getAsLong();
            long pool = r.get(2).getAsLong();
            t.addRow(r.get(0).getAsString(), passed, pool, pool > 0 ? Math.round(100.0 * passed / pool) + "%" : NONE);
        }
        return t.build();
    }
}
