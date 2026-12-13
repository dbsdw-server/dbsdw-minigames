package be.dbsdw.minigames.claims;

import be.dbsdw.minigames.lang.LangMessages;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * DbsdwClaims: bases found by the decider's detector and confirmed by staff become protected chunks for teams that
 * give up raiding and first hits. See docs/claims.md.
 */
public final class ClaimsPlugin extends JavaPlugin implements Listener {
    private ClaimBook book;
    private Path dataFile;
    private final AtomicBoolean dirty = new AtomicBoolean();
    private OfferService offers;
    private Claims claims;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        var config = getConfig();
        LangMessages messages = LangMessages.load(this);
        dataFile = getDataFolder().toPath().resolve("claims.json");
        book = load(dataFile);

        long fresh = config.getLong("raid.fresh-minutes", 15) * 60_000L;
        long window = config.getLong("combat.seconds", 30) * 1000L;
        Pricing pricing = new Pricing(config.getInt("price.free-chunks", 2), config.getDouble("price.start", 500),
                config.getDouble("price.factor", 1.5));
        List<String> worlds = config.getStringList("worlds");
        if (worlds.isEmpty()) {
            worlds = List.of("world", "world_nether", "world_the_end");
        }

        String url = config.getString("decider.url", "").trim();
        DeciderClient client = url.isEmpty() ? null : new DeciderClient(url,
                readToken(config.getString("decider.token-file", ""), config.getString("decider.token", "")));
        var pm = getServer().getPluginManager();
        boolean betterTeams = pm.isPluginEnabled("BetterTeams");
        // the BetterTeams hook needs the shared context and the context needs the teams: a late-bound source
        Teams.Source[] source = new Teams.Source[1];
        Teams teams = new Teams(betterTeams ? new Teams.Source() {
            @Override
            public Map<UUID, Teams.Info> loadAll() {
                return source[0] == null ? Map.of() : source[0].loadAll();
            }

            @Override
            public Teams.Info teamOf(UUID player) {
                return source[0] == null ? null : source[0].teamOf(player);
            }
        } : null);
        PlacementTracker tracker = new PlacementTracker(this, fresh);
        ForeignBlocks foreign = new ForeignBlocks((w, cx, cz) -> fetch(client, w, cx, cz), teams::ownerOf);
        claims = new Claims(this, book, new CombatBook(window), teams, new RaidRules(fresh), tracker, foreign, messages,
                new HashSet<>(worlds), pricing, config.getString("king-permission", "group.king"));
        if (betterTeams) {
            BetterTeamsHook hook = new BetterTeamsHook(claims, this::changed);
            source[0] = hook;
            pm.registerEvents(hook, this);
        } else {
            getLogger().warning("BetterTeams is missing: every player claims alone.");
        }

        Economy eco = null;
        if (pm.isPluginEnabled("Vault")) {
            RegisteredServiceProvider<Economy> rsp = getServer().getServicesManager().getRegistration(Economy.class);
            eco = rsp == null ? null : rsp.getProvider();
        }
        if (eco == null) {
            getLogger().warning("No Vault economy: only free chunks can be claimed.");
        }
        ClaimDialogs dialogs = new ClaimDialogs(this, messages, pm.isPluginEnabled("floodgate"));
        offers = new OfferService(claims, client, dialogs, eco == null ? null : new OfferService.VaultMoney(eco), this::changed);
        CombatListener combat = new CombatListener(claims, new HashSet<>(config.getStringList("combat.blocked-commands")), window);
        ClaimCommand command = new ClaimCommand(claims, offers, combat);
        offers.wire(command::show, combat::inCombat);
        if (pm.isPluginEnabled("DbsdwSurvival")) {
            command.setMenu(new ClaimMenu(claims, offers, command, combat));
            dialogs.packCheck(p -> be.dbsdw.minigames.survivalcore.SurvivalUi.get().hasPack(p));
        } else {
            getLogger().warning("DbsdwSurvival is not enabled: /claim prints the status instead of opening the menu");
        }
        ClaimAdminCommand admin = new ClaimAdminCommand(claims, combat, offers);

        pm.registerEvents(this, this);
        pm.registerEvents(tracker, this);
        pm.registerEvents(new ProtectionListener(claims), this);
        pm.registerEvents(new RaidListener(claims), this);
        pm.registerEvents(combat, this);
        pm.registerEvents(command, this);
        if (pm.isPluginEnabled("PlaceholderAPI")) {
            new ClaimsExpansion(claims, combat, config.getString("status-symbol", "⛨")).register();
        }
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            event.registrar().register("claim", "Your claim: status, offers, escape, unclaim", List.of("claims"), command);
            event.registrar().register("claimadmin", "DbsdwClaims staff tools", List.of(), admin);
        });

        Path worldGuard = getDataFolder().toPath().getParent().resolve("WorldGuard");
        var async = getServer().getAsyncScheduler();
        async.runNow(this, t -> {
            teams.reload();
            offers.regions(Regions.load(worldGuard, claims.worlds));
            offers.pushState();
        });
        async.runAtFixedRate(this, t -> tick(), 30, 30, TimeUnit.SECONDS);
        async.runAtFixedRate(this, t -> save(false), 10, 10, TimeUnit.SECONDS);
        async.runAtFixedRate(this, t -> {
            teams.reload();
            offers.regions(Regions.load(worldGuard, claims.worlds));
            foreign.trim(System.currentTimeMillis());
            combat.trim();
            offers.pushState();
        }, 5, 5, TimeUnit.MINUTES);
        offers.start();
        getLogger().info("DbsdwClaims on: " + book.boundOwners().size() + " claimed owners, decider "
                + (client == null ? "off" : client.describe()));
    }

    @Override
    public void onDisable() {
        save(true);
    }

    /** Something changed: save soon and tell the decider. */
    void changed() {
        dirty.set(true);
        if (offers != null && isEnabled()) {
            getServer().getAsyncScheduler().runNow(this, t -> offers.pushState());
        }
    }

    private void tick() {
        List<OwnerId> ended = book.tick(System.currentTimeMillis());
        if (ended.isEmpty()) {
            return;
        }
        changed();
        for (OwnerId o : ended) {
            for (UUID m : claims.teams.members(o)) {
                Player p = getServer().getPlayer(m);
                if (p != null) {
                    p.sendMessage(claims.messages.get(p, "unclaim.ended"));
                }
            }
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        getServer().getAsyncScheduler().runNow(this, t -> claims.teams.refresh(p.getUniqueId()));
        OwnerId owner = claims.ownerOf(p);
        long ends = owner == null ? 0 : book.endsAt(owner);
        if (ends > 0) {
            p.sendMessage(claims.messages.get(p, "unclaim.reminder",
                    Placeholder.unparsed("time", ClaimCommand.duration(ends - System.currentTimeMillis()))));
        }
    }

    // ------------------------------------------------------------------ data

    private static String readToken(String file, String fallback) {
        if (file != null && !file.isBlank()) {
            try {
                return Files.readString(Path.of(file), StandardCharsets.UTF_8).trim();
            } catch (IOException e) {
                return fallback;
            }
        }
        return fallback;
    }

    private static CompletableFuture<ForeignBlocks.ChunkData> fetch(DeciderClient client, String world, int cx, int cz) {
        if (client == null) {
            return CompletableFuture.failedFuture(new IOException("no decider"));
        }
        return client.get("claims/placed?world=" + URLEncoder.encode(world, StandardCharsets.UTF_8) + "&cx=" + cx + "&cz=" + cz)
                .thenApply(ClaimsPlugin::parseChunk);
    }

    /** The decider's answer for one chunk: {"blocks":[[pos,uuid,time]...],"base":bool,"markers":[[pos,uuid]...]}. */
    static ForeignBlocks.ChunkData parseChunk(JsonObject j) {
        Map<Long, RaidRules.Placed> blocks = new HashMap<>();
        if (j.has("blocks")) {
            for (JsonElement e : j.getAsJsonArray("blocks")) {
                JsonArray a = e.getAsJsonArray();
                blocks.put(a.get(0).getAsLong(), new RaidRules.Placed(UUID.fromString(a.get(1).getAsString()), a.get(2).getAsLong()));
            }
        }
        List<ForeignBlocks.Marker> markers = new ArrayList<>();
        if (j.has("markers")) {
            for (JsonElement e : j.getAsJsonArray("markers")) {
                JsonArray a = e.getAsJsonArray();
                markers.add(new ForeignBlocks.Marker(a.get(0).getAsLong(), UUID.fromString(a.get(1).getAsString())));
            }
        }
        return new ForeignBlocks.ChunkData(blocks, j.has("base") && j.get("base").getAsBoolean(), markers);
    }

    private static ClaimBook load(Path file) {
        if (!Files.isRegularFile(file)) {
            return new ClaimBook();
        }
        try {
            return ClaimBook.fromJson(JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject());
        } catch (IOException | RuntimeException e) {
            // never start with an empty book over a broken file: that would unprotect every base
            Path aside = file.resolveSibling("claims.json.broken-" + System.currentTimeMillis());
            try {
                Files.copy(file, aside);
            } catch (IOException ignored) {
                // the original stays where it is
            }
            throw new IllegalStateException("claims.json is unreadable (copied to " + aside + "): " + e.getMessage(), e);
        }
    }

    private synchronized void save(boolean force) {
        if ((!force && !dirty.getAndSet(false)) || book == null) {
            return;
        }
        try {
            Files.createDirectories(dataFile.getParent());
            Path tmp = dataFile.resolveSibling("claims.json.tmp");
            Files.writeString(tmp, book.toJson().toString(), StandardCharsets.UTF_8);
            Files.move(tmp, dataFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            dirty.set(true);
            getLogger().log(Level.WARNING, "could not save claims.json", e);
        }
    }
}
