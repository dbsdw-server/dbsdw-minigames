package be.dbsdw.minigames.claims;

import be.dbsdw.minigames.claims.ClaimBook.Result;
import be.dbsdw.minigames.claims.ClaimDialogs.Button;
import be.dbsdw.minigames.claims.ClaimDialogs.Item;
import be.dbsdw.minigames.claims.RaidRules.Placed;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;

/**
 * Claiming, without staff: the team's owner (or a player without a team) picks chunks in the /claim menu and they are
 * claimed on the spot, after the checks that keep claims from being used as a weapon (nobody else stands in the chunk,
 * nobody else built there, no server area near, the raid and re-claim cooldowns) and the payment (Vault). The first
 * claim of a team asks once more, because it costs the right to raid. Also the explanation with picture cards that a
 * player's first /claim opens, the protected bases of players who did not claim (detected by the decider, confirmed
 * by staff, shown only in the owner's /claim menu) and the decider's state push.
 */
final class OfferService {
    static final int STAFF_TP_RADIUS = 16;
    static final int TUTORIAL_PAGES = 6;
    /** This many surviving blocks of someone outside the team in a chunk (or one base marker), and it can't be claimed. */
    static final int FOREIGN_BLOCKS = 3;
    /** Why a chunk can't be claimed; each has a claim.why.&lt;reason&gt; text. */
    static final List<String> REASONS = List.of("world", "own", "taken", "region", "player", "foreign", "unchecked");
    static final long CHECK_TIMEOUT_S = 15;

    /** Money as the server's economy shows it. */
    interface Money {
        double balance(Player p);

        boolean withdraw(Player p, double amount);

        String format(double amount);
    }

    static final class VaultMoney implements Money {
        private final Economy eco;

        VaultMoney(Economy eco) {
            this.eco = eco;
        }

        @Override
        public double balance(Player p) {
            return eco.getBalance(p);
        }

        @Override
        public boolean withdraw(Player p, double amount) {
            EconomyResponse r = eco.withdrawPlayer(p, amount);
            return r != null && r.transactionSuccess();
        }

        @Override
        public String format(double amount) {
            return eco.format(amount);
        }
    }

    private final Claims c;
    private final DeciderClient client;
    private final ClaimDialogs dialogs;
    private final Money money;
    private final Runnable changed;
    private volatile Regions regions = Regions.empty();
    /** Shows the claim borders around a player (ClaimCommand.show), after a claim. */
    private volatile Consumer<Player> showBorders = p -> { };
    private volatile Predicate<Player> inCombat = p -> false;

    OfferService(Claims claims, DeciderClient client, ClaimDialogs dialogs, Money money, Runnable changed) {
        this.c = claims;
        this.client = client;
        this.dialogs = dialogs;
        this.money = money;
        this.changed = changed;
    }

    void regions(Regions r) {
        this.regions = r;
    }

    Regions regions() {
        return regions;
    }

    void wire(Consumer<Player> showBorders, Predicate<Player> inCombat) {
        this.showBorders = showBorders;
        this.inCombat = inCombat;
    }

    // ------------------------------------------------------------------ pure helpers

    /** How many of {@code count} chunks an owner with {@code owned} chunks can pay with {@code balance}. */
    static int affordable(Pricing pricing, int owned, int count, double balance) {
        int k = 0;
        while (k < count && pricing.priceOf(owned, k + 1) <= balance) {
            k++;
        }
        return k;
    }

    /** Only commands meant for the claims plugin. */
    static boolean ours(JsonObject cmd) {
        return cmd.has("type") && cmd.get("type").getAsString().startsWith("claims.");
    }

    String fmt(double amount) {
        return money == null ? String.valueOf((long) amount) : money.format(amount);
    }

    /** A price for players: "free" or the money. */
    String price(Player p, double amount) {
        return amount == 0 ? c.messages.raw(p, "offer.free") : fmt(amount);
    }

    static String worldLabel(String world) {
        return world.endsWith("_nether") ? "Nether" : world.endsWith("_the_end") ? "End" : "Overworld";
    }

    /**
     * Whether someone outside {@code owner} built in chunk {@code k}, so it can't be claimed over them: a base marker of
     * theirs in the chunk (one chest or bed is enough: claiming over it would lock them out of their own things), any
     * block of theirs placed in the last 15 minutes (newer than CoreProtect's index, material unknown), or
     * {@link #FOREIGN_BLOCKS} of their surviving blocks.
     */
    static boolean builtByOthers(ChunkKey k, ForeignBlocks.ChunkData known, Map<Long, Placed> fresh, OwnerId owner,
            Function<UUID, OwnerId> ownerOf) {
        for (ForeignBlocks.Marker m : known.markers()) {
            int[] at = PlacementTracker.unpack(m.pos());
            if (at[0] >> 4 == k.x() && at[2] >> 4 == k.z() && !owner.equals(ownerOf.apply(m.placer()))) {
                return true;
            }
        }
        for (Placed pl : fresh.values()) {
            if (!owner.equals(ownerOf.apply(pl.placer()))) {
                return true;
            }
        }
        return foreignCount(known.blocks(), fresh, owner, ownerOf) >= FOREIGN_BLOCKS;
    }

    /**
     * How many blocks of a chunk were placed by someone outside {@code owner}: the decider's surviving placements
     * (CoreProtect) with the chunk's fresh placements (last 15 minutes, newer than CoreProtect's index) on top.
     */
    static int foreignCount(Map<Long, Placed> known, Map<Long, Placed> fresh, OwnerId owner, Function<UUID, OwnerId> ownerOf) {
        Map<Long, Placed> all = new HashMap<>(known);
        all.putAll(fresh);
        int n = 0;
        for (Placed pl : all.values()) {
            if (!owner.equals(ownerOf.apply(pl.placer()))) {
                n++;
            }
        }
        return n;
    }

    // ------------------------------------------------------------------ the decider

    void start() {
        if (client == null) {
            return;
        }
        c.plugin.getServer().getAsyncScheduler().runAtFixedRate(c.plugin, t -> poll(), 5, 5, TimeUnit.SECONDS);
    }

    private void poll() {
        client.get("commands?server=survival-claims").whenComplete((res, err) -> {
            if (err != null || res == null || !res.has("commands")) {
                return;
            }
            for (JsonElement el : res.getAsJsonArray("commands")) {
                if (el.isJsonObject() && ours(el.getAsJsonObject())) {
                    try {
                        handle(el.getAsJsonObject());
                    } catch (RuntimeException ex) {
                        c.plugin.getLogger().log(Level.WARNING, "bad claims command " + el, ex);
                    }
                }
            }
        });
    }

    private void handle(JsonObject cmd) {
        switch (cmd.get("type").getAsString()) {
            // staff confirmed the base of a player who did not claim: protected against claimed players; only the
            // owner's /claim menu shows it, nobody is told
            case "claims.base" -> {
                List<ChunkKey> chunks = new ArrayList<>();
                cmd.getAsJsonArray("chunks").forEach(e -> chunks.add(ChunkKey.decode(e.getAsString())));
                c.book.addBase(cmd.get("id").getAsString(), OwnerId.parse(cmd.get("owner").getAsString()), chunks);
                c.foreign.invalidateAll();
                changed.run();
            }
            case "claims.tp" -> staffTeleport(cmd);
            case "claims.refresh" -> c.foreign.invalidateAll();
            case "claims.invalidate" -> c.foreign.invalidate(cmd.get("world").getAsString(), cmd.get("cx").getAsInt(),
                    cmd.get("cz").getAsInt());
            default -> c.plugin.getLogger().warning("unknown claims command " + cmd);
        }
    }

    /** Staff pressed "teleport me" on the staff site: the site account is their Minecraft name. Only an online player
     * with dbsdw.claims.admin goes, to a safe spot near the base; the result goes back to the site. */
    private void staffTeleport(JsonObject cmd) {
        String id = cmd.get("id").getAsString();
        Player p = Bukkit.getPlayerExact(cmd.get("player").getAsString());
        World w = Bukkit.getWorld(cmd.get("world").getAsString());
        if (p == null) {
            reportTeleport(id, false, "not online on this server");
            return;
        }
        if (!p.hasPermission("dbsdw.claims.admin")) {
            reportTeleport(id, false, "no dbsdw.claims.admin permission");
            return;
        }
        if (w == null) {
            reportTeleport(id, false, "unknown world " + cmd.get("world").getAsString());
            return;
        }
        int x = cmd.get("x").getAsInt();
        int y = cmd.get("y").getAsInt();
        int z = cmd.get("z").getAsInt();
        String owner = cmd.has("ownerName") ? cmd.get("ownerName").getAsString() : "?";
        SafeSpots.snapshots(c.plugin, w, x >> 4, z >> 4, 1).thenAcceptAsync(snaps -> {
            Optional<int[]> spot = EscapeSearch.find(SafeSpots.probe(snaps, (a, b) -> false), x, y, z, STAFF_TP_RADIUS,
                    w.getMinHeight(), w.getMaxHeight() - 1);
            p.getScheduler().run(c.plugin, t -> {
                if (spot.isEmpty()) {
                    p.sendMessage(c.messages.get(p, "staff-tp.no-spot"));
                    reportTeleport(id, false, "no safe spot within " + STAFF_TP_RADIUS + " blocks");
                    return;
                }
                int[] s = spot.get();
                Location to = new Location(w, s[0] + 0.5, s[1], s[2] + 0.5, p.getLocation().getYaw(), p.getLocation().getPitch());
                p.teleportAsync(to, PlayerTeleportEvent.TeleportCause.PLUGIN).thenAccept(ok -> {
                    if (ok) {
                        p.sendMessage(c.messages.get(p, "staff-tp.done", Placeholder.unparsed("owner", owner)));
                    }
                    reportTeleport(id, ok, ok ? s[0] + " " + s[1] + " " + s[2] : "the teleport was cancelled");
                });
            }, () -> reportTeleport(id, false, "left the game"));
        });
    }

    private void reportTeleport(String id, boolean ok, String detail) {
        if (client == null) {
            return;
        }
        JsonObject b = new JsonObject();
        b.addProperty("id", id);
        b.addProperty("ok", ok);
        b.addProperty("detail", detail);
        client.post("claims/tp-result", b).exceptionally(e -> null);
    }

    void report(String offerId, String result, String detail) {
        if (client == null) {
            return;
        }
        JsonObject b = new JsonObject();
        b.addProperty("id", offerId);
        b.addProperty("result", result);
        b.addProperty("detail", detail);
        client.post("claims/offer-result", b).exceptionally(e -> null);
    }

    /** Every owner's status and chunks, the teams and the WorldGuard regions, for the decider. */
    void pushState() {
        if (client == null) {
            return;
        }
        JsonObject body = new JsonObject();
        JsonArray owners = new JsonArray();
        for (Map.Entry<OwnerId, Status> e : c.book.boundOwners().entrySet()) {
            OwnerId id = e.getKey();
            JsonObject o = new JsonObject();
            o.addProperty("id", id.id());
            o.addProperty("name", c.ownerName(id));
            o.addProperty("status", e.getValue().name());
            o.addProperty("claimedAt", c.book.claimedAt(id));
            o.addProperty("endsAt", c.book.endsAt(id));
            JsonArray cs = new JsonArray();
            c.book.chunks(id).forEach(k -> cs.add(k.encode()));
            o.add("chunks", cs);
            owners.add(o);
        }
        body.add("owners", owners);
        JsonObject teams = new JsonObject();
        Map<String, List<String>> snap = c.teams.snapshot();
        snap.forEach((team, members) -> {
            JsonArray m = new JsonArray();
            members.forEach(m::add);
            teams.add(team, m);
        });
        body.add("teams", teams);
        JsonObject names = new JsonObject();
        snap.keySet().forEach(t -> {
            String n = c.teams.name(OwnerId.team(UUID.fromString(t)));
            if (n != null) {
                names.addProperty(t, n);
            }
        });
        body.add("teamNames", names);
        JsonArray wg = new JsonArray();
        for (Regions.Region r : regions.all()) {
            JsonObject j = new JsonObject();
            j.addProperty("world", r.world());
            j.addProperty("id", r.id());
            j.addProperty("minX", r.minX());
            j.addProperty("minZ", r.minZ());
            j.addProperty("maxX", r.maxX());
            j.addProperty("maxZ", r.maxZ());
            wg.add(j);
        }
        body.add("wg", wg);
        JsonObject price = new JsonObject();
        price.addProperty("free", c.pricing.freeChunks());
        price.addProperty("start", c.pricing.start());
        price.addProperty("factor", c.pricing.factor());
        body.add("pricing", price);
        JsonArray features = new JsonArray();
        features.add("tp"); // the staff site shows its teleport button only to a plugin that handles claims.tp
        body.add("features", features);
        client.post("claims/state", body).exceptionally(e -> null);
    }

    void log(String staff, String what) {
        if (client == null) {
            return;
        }
        JsonObject b = new JsonObject();
        b.addProperty("staff", staff);
        b.addProperty("what", what);
        client.post("claims/log", b).exceptionally(e -> null);
    }

    void request(Player p) {
        if (client == null) {
            p.sendMessage(c.messages.get(p, "request.offline"));
            return;
        }
        JsonObject b = new JsonObject();
        b.addProperty("player", p.getUniqueId().toString());
        b.addProperty("name", p.getName());
        b.addProperty("owner", c.ownerOf(p).id());
        b.addProperty("world", p.getWorld().getName());
        b.addProperty("x", p.getLocation().getBlockX());
        b.addProperty("y", p.getLocation().getBlockY());
        b.addProperty("z", p.getLocation().getBlockZ());
        client.post("claims/request", b).whenComplete((r, e) -> p.getScheduler().run(c.plugin, t ->
                p.sendMessage(c.messages.get(p, e == null ? "request.sent" : "request.offline")), null));
    }

    // ------------------------------------------------------------------ the explanation

    /**
     * Page {@code page} (1-6) of the explanation, each with its picture card. The last page's button (and Skip on the
     * first) run {@code then}: the menu on a first /claim, nothing from the rules button.
     */
    void intro(Player p, int page, Consumer<Player> then) {
        List<Button> buttons = new ArrayList<>();
        if (page == 1) {
            buttons.add(new Button("tutorial.skip", pl -> {
                pl.closeDialog();
                then.accept(pl);
            }));
        } else {
            buttons.add(new Button("tutorial.back", pl -> intro(pl, page - 1, then)));
        }
        if (page < TUTORIAL_PAGES) {
            buttons.add(new Button("tutorial.next", pl -> {
                pl.playSound(pl.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 0.8f, 1.0f);
                intro(pl, page + 1, then);
            }));
        } else {
            buttons.add(new Button("tutorial.done", pl -> {
                pl.closeDialog();
                then.accept(pl);
            }));
        }
        TagResolver r = TagResolver.resolver(Placeholder.unparsed("page", Integer.toString(page)),
                Placeholder.unparsed("pages", Integer.toString(TUTORIAL_PAGES)),
                Placeholder.unparsed("free", Integer.toString(c.pricing.freeChunks())),
                Placeholder.unparsed("start", fmt(c.pricing.start())),
                Placeholder.unparsed("factor", String.valueOf(c.pricing.factor())));
        dialogs.show(p, c.messages.get(p, "tutorial." + page + ".title", r).append(c.messages.get(p, "tutorial.page", r)),
                page - 1, c.messages.get(p, "tutorial." + page + ".text", r), List.of(), buttons);
    }

    // ------------------------------------------------------------------ claiming

    /** Why {@code owner} can't claim {@code k} right now (checks that need no world or decider data), or null. */
    String refusal(OwnerId owner, ChunkKey k) {
        if (!c.claimWorld(k.world())) {
            return "world";
        }
        OwnerId holder = c.book.ownerOf(k);
        if (holder != null) {
            return holder.equals(owner) ? "own" : "taken";
        }
        if (regions.near(k, 1)) {
            return "region";
        }
        if (strangerInside(k, owner)) {
            return "player";
        }
        return null;
    }

    /** Someone who isn't in the team stands in the chunk: no claim around them (trap, then claim). */
    private boolean strangerInside(ChunkKey k, OwnerId owner) {
        for (Player p : Bukkit.getOnlinePlayers()) {
            var l = p.getLocation();
            if (l.getWorld().getName().equals(k.world()) && l.getBlockX() >> 4 == k.x() && l.getBlockZ() >> 4 == k.z()
                    && !owner.equals(c.ownerOf(p))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Chunks where someone outside the team built ("foreign"), or that could not be checked ("unchecked": the decider
     * is down or slow; refused rather than guessed).
     */
    CompletableFuture<Map<ChunkKey, String>> checkBuilders(OwnerId owner, List<ChunkKey> chunks) {
        long now = System.currentTimeMillis();
        Map<ChunkKey, String> out = new ConcurrentHashMap<>();
        List<CompletableFuture<Void>> all = new ArrayList<>();
        for (ChunkKey k : chunks) {
            CompletableFuture<ForeignBlocks.ChunkData> known = c.foreign.load(k.world(), k.x(), k.z(), now);
            all.add(known.thenCombine(fresh(k, now), (d, f) -> builtByOthers(k, d, f, owner, c.teams::ownerOf))
                    .orTimeout(CHECK_TIMEOUT_S, TimeUnit.SECONDS)
                    .handle((foreign, err) -> {
                        if (err != null) {
                            out.put(k, "unchecked");
                        } else if (foreign) {
                            out.put(k, "foreign");
                        }
                        return null;
                    }));
        }
        return CompletableFuture.allOf(all.toArray(CompletableFuture[]::new)).thenApply(v -> out);
    }

    /** The fresh placements of a chunk, read on its region thread (loaded from disk if needed, never generated). */
    private CompletableFuture<Map<Long, Placed>> fresh(ChunkKey k, long now) {
        World w = Bukkit.getWorld(k.world());
        if (w == null) {
            return CompletableFuture.completedFuture(Map.of());
        }
        CompletableFuture<Map<Long, Placed>> f = new CompletableFuture<>();
        c.plugin.getServer().getRegionScheduler().run(c.plugin, w, k.x(), k.z(), t ->
                w.getChunkAtAsync(k.x(), k.z(), false).thenAccept((Chunk ch) ->
                        f.complete(ch == null ? Map.of() : c.tracker.freshIn(ch, System.currentTimeMillis())))
                        .exceptionally(ex -> {
                            f.completeExceptionally(ex);
                            return null;
                        }));
        return f;
    }

    /**
     * Claim {@code wanted} for the player's team: checks, then (first claim of the team only) one confirmation, then
     * payment. Chunks that fail a check are left out and the player hears why.
     */
    void claim(Player p, List<ChunkKey> wanted) {
        OwnerId owner = c.ownerOf(p);
        if (!c.teams.isLeader(p.getUniqueId())) {
            p.sendMessage(c.messages.get(p, "claim.leader-only", Placeholder.unparsed("leader", nameOf(c.teams.leaderOf(owner)))));
            return;
        }
        if (inCombat.test(p)) {
            p.sendMessage(c.messages.get(p, "claim.combat"));
            return;
        }
        long now = System.currentTimeMillis();
        Status st = c.book.status(owner);
        if (st == Status.UNCLAIMING) {
            p.sendMessage(c.messages.get(p, "claim.refused.unclaiming"));
            return;
        }
        if (st == Status.UNCLAIMED) {
            long raid = Math.max(c.book.raidBlockedUntil(owner), c.book.playerRaidBlockedUntil(p.getUniqueId()));
            if (raid > now) {
                p.sendMessage(c.messages.get(p, "claim.refused.raid-cooldown", Placeholder.unparsed("time", ClaimCommand.duration(raid - now))));
                return;
            }
            long re = c.book.reclaimBlockedUntil(owner);
            if (re > now) {
                p.sendMessage(c.messages.get(p, "claim.refused.reclaim-cooldown", Placeholder.unparsed("time", ClaimCommand.duration(re - now))));
                return;
            }
        }
        Map<ChunkKey, String> why = new LinkedHashMap<>();
        List<ChunkKey> ok = new ArrayList<>();
        for (ChunkKey k : new LinkedHashSet<>(wanted)) {
            String r = refusal(owner, k);
            if (r == null) {
                ok.add(k);
            } else {
                why.put(k, r);
            }
        }
        if (ok.isEmpty()) {
            tellRefused(p, why);
            return;
        }
        p.sendActionBar(c.messages.get(p, "claim.checking"));
        checkBuilders(owner, ok).whenComplete((bad, err) -> p.getScheduler().run(c.plugin, t -> {
            List<ChunkKey> left = new ArrayList<>();
            for (ChunkKey k : ok) {
                String r = err != null ? "unchecked" : bad.get(k);
                if (r == null) {
                    left.add(k);
                } else {
                    why.put(k, r);
                }
            }
            if (left.isEmpty()) {
                tellRefused(p, why);
                return;
            }
            if (c.book.status(owner) == Status.UNCLAIMED) {
                confirmFirst(p, left, why);
            } else {
                payFor(p, left, why);
            }
        }, null));
    }

    private void tellRefused(Player p, Map<ChunkKey, String> why) {
        String reason = why.isEmpty() ? "taken" : why.values().iterator().next();
        p.sendMessage(c.messages.get(p, "claim.why." + reason));
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.7f, 0.6f);
    }

    /** The first claim of a team gives up raiding: say so once more, with the price, before anything happens. */
    private void confirmFirst(Player p, List<ChunkKey> chunks, Map<ChunkKey, String> why) {
        OwnerId owner = c.ownerOf(p);
        double price = c.pricing.priceOf(c.book.chunks(owner).size(), chunks.size());
        TagResolver r = TagResolver.resolver(Placeholder.unparsed("chunks", Integer.toString(chunks.size())),
                Placeholder.unparsed("price", price(p, price)));
        List<Item> items = List.of(
                new Item(new ItemStack(Material.SHIELD), c.messages.get(p, "offer.rule-protect")),
                new Item(new ItemStack(Material.IRON_SWORD), c.messages.get(p, "offer.rule-no-raid")),
                new Item(new ItemStack(Material.CLOCK), c.messages.get(p, "offer.rule-combat")));
        dialogs.show(p, c.messages.get(p, "claim.first.title"), 2, c.messages.get(p, "claim.first.text", r), items, List.of(
                new Button("claim.first.accept", pl -> payFor(pl, chunks, why)),
                new Button("dialog.cancel", Player::closeDialog),
                new Button("offer.rules", pl -> intro(pl, 1, x -> confirmFirst(x, chunks, why)))));
    }

    /** Pay for every chunk, or let the player pick the ones they can afford. */
    private void payFor(Player p, List<ChunkKey> chunks, Map<ChunkKey, String> why) {
        OwnerId owner = c.ownerOf(p);
        int owned = c.book.chunks(owner).size();
        double price = c.pricing.priceOf(owned, chunks.size());
        double balance = price == 0 ? 0 : money == null ? 0 : money.balance(p);
        if (price == 0 || balance >= price) {
            pay(p, chunks, why);
            return;
        }
        int k = affordable(c.pricing, owned, chunks.size(), balance);
        if (k == 0) {
            p.closeDialog();
            p.sendMessage(c.messages.get(p, "offer.cant-afford", Placeholder.unparsed("price", fmt(c.pricing.priceOf(owned, 1)))));
            return;
        }
        if (chunks.size() == 1) {
            pay(p, chunks, why);
            return;
        }
        List<Component> options = new ArrayList<>();
        for (ChunkKey ch : chunks) {
            options.add(c.messages.get(p, "offer.chunk-option", Placeholder.unparsed("world", worldLabel(ch.world())),
                    Placeholder.unparsed("x", Integer.toString(ch.x() * 16 + 8)), Placeholder.unparsed("z", Integer.toString(ch.z() * 16 + 8))));
        }
        dialogs.choose(p, c.messages.get(p, "offer.pick-title"), c.messages.get(p, "offer.pick-text",
                Placeholder.unparsed("count", Integer.toString(k)), Placeholder.unparsed("balance", fmt(balance))), options, k,
                picked -> {
                    List<ChunkKey> sel = new ArrayList<>();
                    picked.forEach(i -> sel.add(chunks.get(i)));
                    if (sel.isEmpty()) {
                        p.closeDialog();
                        return;
                    }
                    pay(p, sel, why);
                }, p::closeDialog);
    }

    /**
     * Claim first (the book checks the cooldowns and who holds the chunks), then take the money; a failed payment
     * undoes the claim. The quick checks run again: time passed since the player clicked.
     */
    private void pay(Player p, List<ChunkKey> wanted, Map<ChunkKey, String> why) {
        p.closeDialog();
        OwnerId owner = c.ownerOf(p);
        if (!c.teams.isLeader(p.getUniqueId())) {
            return;
        }
        List<ChunkKey> chunks = new ArrayList<>();
        for (ChunkKey k : wanted) {
            String r = refusal(owner, k);
            if (r == null) {
                chunks.add(k);
            } else {
                why.put(k, r);
            }
        }
        if (chunks.isEmpty()) {
            tellRefused(p, why);
            return;
        }
        long now = System.currentTimeMillis();
        Status before = c.book.status(owner);
        double price = c.pricing.priceOf(c.book.chunks(owner).size(), chunks.size());
        if (price > 0 && (money == null || money.balance(p) < price)) {
            p.sendMessage(c.messages.get(p, "offer.cant-afford", Placeholder.unparsed("price", fmt(price))));
            return;
        }
        Result r = c.book.claim(owner, chunks, now);
        if (r != Result.OK) {
            p.sendMessage(c.messages.get(p, "claim.refused." + r.name().toLowerCase(java.util.Locale.ROOT).replace('_', '-'),
                    Placeholder.unparsed("time", ClaimCommand.duration(Math.max(Math.max(c.book.raidBlockedUntil(owner),
                            c.book.reclaimBlockedUntil(owner)), c.book.playerRaidBlockedUntil(p.getUniqueId())) - now))));
            return;
        }
        if (price > 0 && (money == null || !money.withdraw(p, price))) {
            chunks.forEach(c.book::removeChunk);
            if (before == Status.UNCLAIMED) {
                c.book.adminStatus(owner, Status.UNCLAIMED, now);
            }
            p.sendMessage(c.messages.get(p, "offer.payment-failed"));
            return;
        }
        boolean first = before == Status.UNCLAIMED;
        c.book.setTutorialSeen(owner);
        changed.run();
        log(p.getName(), "claimed " + chunks.size() + " chunk(s) for " + fmt(price) + ": "
                + String.join(" ", chunks.stream().map(ChunkKey::encode).toList()));
        TagResolver tr = TagResolver.resolver(Placeholder.unparsed("chunks", Integer.toString(chunks.size())),
                Placeholder.unparsed("price", price(p, price)),
                Placeholder.unparsed("player", p.getName()));
        // members() of a solo player is that player, so this also tells a player without a team, once.
        for (UUID m : c.teams.members(owner)) {
            Player mp = Bukkit.getPlayer(m);
            if (mp != null) {
                mp.sendMessage(c.messages.get(mp, first ? "claim.done-first" : "claim.done", tr));
            }
        }
        Map<ChunkKey, String> skipped = new LinkedHashMap<>(why);
        skipped.values().removeIf("own"::equals);
        if (!skipped.isEmpty()) {
            p.sendMessage(c.messages.get(p, "claim.skipped", Placeholder.unparsed("count", Integer.toString(skipped.size())),
                    Placeholder.component("why", c.messages.get(p, "claim.why." + skipped.values().iterator().next()))));
        }
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.2f);
        showBorders.accept(p);
    }

    static String nameOf(UUID id) {
        if (id == null) {
            return "?";
        }
        String n = Bukkit.getOfflinePlayer(id).getName();
        return n == null ? "?" : n;
    }
}
