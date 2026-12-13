package be.dbsdw.minigames.claims;

import be.dbsdw.minigames.claims.ClaimBook.Offer;
import be.dbsdw.minigames.claims.ClaimBook.Result;
import be.dbsdw.minigames.claims.ClaimDialogs.Button;
import be.dbsdw.minigames.claims.ClaimDialogs.Item;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;

/**
 * Offers: a base or expansion that staff confirmed arrives from the decider; the team's leader gets Claim / No; the first
 * claim of a team goes through the tutorial; then the chunks are paid (Vault) and claimed. Also keeps the decider up to
 * date with every owner's status and chunks.
 */
final class OfferService implements Listener {
    static final int TUTORIAL_PAGES = 5;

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
            case "claims.offer" -> {
                List<ChunkKey> chunks = new ArrayList<>();
                cmd.getAsJsonArray("chunks").forEach(e -> chunks.add(ChunkKey.decode(e.getAsString())));
                OwnerId owner = OwnerId.parse(cmd.get("owner").getAsString());
                boolean expansion = cmd.has("expansion") && cmd.get("expansion").getAsBoolean();
                Offer o = c.book.addOffer(cmd.get("id").getAsString(), owner, chunks, expansion, System.currentTimeMillis());
                changed.run();
                announce(o);
            }
            case "claims.refresh" -> c.foreign.invalidateAll();
            case "claims.invalidate" -> c.foreign.invalidate(cmd.get("world").getAsString(), cmd.get("cx").getAsInt(),
                    cmd.get("cz").getAsInt());
            default -> c.plugin.getLogger().warning("unknown claims command " + cmd);
        }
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

    // ------------------------------------------------------------------ telling players

    private void announce(Offer o) {
        for (UUID m : c.teams.members(o.owner())) {
            Player p = Bukkit.getPlayer(m);
            if (p != null) {
                p.getScheduler().run(c.plugin, t -> tell(p, o), null);
            }
        }
    }

    private void tell(Player p, Offer o) {
        if (c.teams.isLeader(p.getUniqueId())) {
            p.sendMessage(c.messages.get(p, o.expansion() ? "offer.new-expansion" : "offer.new-base",
                    Placeholder.unparsed("chunks", Integer.toString(o.chunks().size()))));
            open(p, o.id());
        } else {
            p.sendMessage(c.messages.get(p, "offer.ask-leader",
                    Placeholder.unparsed("leader", nameOf(c.teams.leaderOf(o.owner())))));
        }
    }

    private static String nameOf(UUID id) {
        if (id == null) {
            return "?";
        }
        String n = Bukkit.getOfflinePlayer(id).getName();
        return n == null ? "?" : n;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        p.getScheduler().runDelayed(c.plugin, t -> {
            OwnerId owner = c.ownerOf(p);
            List<Offer> offers = c.book.offers(owner, System.currentTimeMillis());
            if (!offers.isEmpty() && c.teams.isLeader(p.getUniqueId())) {
                p.sendMessage(c.messages.get(p, "offer.waiting", Placeholder.unparsed("count", Integer.toString(offers.size()))));
                open(p, offers.getFirst().id());
            }
        }, null, 100L);
    }

    // ------------------------------------------------------------------ the offer dialog

    /** The chunks of an offer that can still be claimed by this owner, and why the others can't. */
    List<ChunkKey> usable(Offer o, OwnerId owner, Map<ChunkKey, String> why) {
        List<ChunkKey> out = new ArrayList<>();
        for (ChunkKey k : o.chunks()) {
            OwnerId holder = c.book.ownerOf(k);
            if (holder != null) {
                if (!holder.equals(owner)) {
                    why.put(k, "taken");
                }
                continue;
            }
            if (regions.near(k, 1)) {
                why.put(k, "region");
                continue;
            }
            if (strangerInside(k, owner)) {
                why.put(k, "player");
                continue;
            }
            out.add(k);
        }
        return out;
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

    void open(Player p, String offerId) {
        Offer o = c.book.offer(offerId);
        if (o == null) {
            p.sendMessage(c.messages.get(p, "offer.gone"));
            return;
        }
        OwnerId owner = c.ownerOf(p);
        if (!o.owner().equals(owner)) {
            p.sendMessage(c.messages.get(p, "offer.stale"));
            return;
        }
        Map<ChunkKey, String> why = new LinkedHashMap<>();
        List<ChunkKey> chunks = usable(o, owner, why);
        int owned = c.book.chunks(owner).size();
        double price = c.pricing.priceOf(owned, chunks.size());
        Map<String, Integer> perWorld = new LinkedHashMap<>();
        chunks.forEach(k -> perWorld.merge(worldLabel(k.world()), 1, Integer::sum));
        StringBuilder where = new StringBuilder();
        perWorld.forEach((w, n) -> where.append(where.isEmpty() ? "" : ", ").append(n).append(" × ").append(w));
        TagResolver r = TagResolver.resolver(Placeholder.unparsed("chunks", Integer.toString(chunks.size())),
                Placeholder.unparsed("where", where.isEmpty() ? "-" : where.toString()),
                Placeholder.unparsed("price", price == 0 ? c.messages.raw(p, "offer.free") : fmt(price)),
                Placeholder.unparsed("skipped", Integer.toString(why.size())));
        List<Item> items = new ArrayList<>();
        items.add(new Item(new ItemStack(Material.SHIELD), c.messages.get(p, "offer.rule-protect")));
        items.add(new Item(new ItemStack(Material.IRON_SWORD), c.messages.get(p, "offer.rule-no-raid")));
        items.add(new Item(new ItemStack(Material.CLOCK), c.messages.get(p, "offer.rule-combat")));
        if (!why.isEmpty()) {
            items.add(new Item(new ItemStack(Material.BARRIER), c.messages.get(p, "offer.skipped", r)));
        }
        dialogs.show(p, c.messages.get(p, o.expansion() ? "offer.title-expansion" : "offer.title-base"),
                c.messages.get(p, "offer.text", r), items, List.of(
                        new Button("offer.claim", pl -> claimClicked(pl, offerId)),
                        new Button("offer.no", pl -> decline(pl, offerId)),
                        new Button("offer.rules", pl -> tutorial(pl, 1, null))));
    }

    static String worldLabel(String world) {
        return world.endsWith("_nether") ? "Nether" : world.endsWith("_the_end") ? "End" : "Overworld";
    }

    private void decline(Player p, String offerId) {
        p.closeDialog();
        if (!c.teams.isLeader(p.getUniqueId())) {
            return;
        }
        Offer o = c.book.offer(offerId);
        if (o != null && o.owner().equals(c.ownerOf(p))) {
            c.book.takeOffer(offerId);
            changed.run();
            report(offerId, "declined", p.getName());
            p.sendMessage(c.messages.get(p, "offer.declined"));
        }
    }

    private void claimClicked(Player p, String offerId) {
        if (!c.teams.isLeader(p.getUniqueId())) {
            p.closeDialog();
            p.sendMessage(c.messages.get(p, "offer.ask-leader", Placeholder.unparsed("leader",
                    nameOf(c.teams.leaderOf(c.ownerOf(p))))));
            return;
        }
        if (!c.book.tutorialSeen(c.ownerOf(p))) {
            tutorial(p, 1, offerId);
        } else {
            proceed(p, offerId);
        }
    }

    /** Page {@code page} of the claim tutorial. With an offer the last page claims it; without, it only explains. */
    void tutorial(Player p, int page, String offerId) {
        List<Button> buttons = new ArrayList<>();
        if (page > 1) {
            buttons.add(new Button("tutorial.back", pl -> tutorial(pl, page - 1, offerId)));
        }
        if (page < TUTORIAL_PAGES) {
            buttons.add(new Button("tutorial.next", pl -> tutorial(pl, page + 1, offerId)));
        } else if (offerId != null) {
            buttons.add(new Button("tutorial.claim", pl -> proceed(pl, offerId)));
        } else {
            buttons.add(new Button("tutorial.close", Player::closeDialog));
        }
        Material[] icons = {Material.SHIELD, Material.IRON_SWORD, Material.CLOCK, Material.ENDER_PEARL, Material.GOLD_INGOT};
        TagResolver r = TagResolver.resolver(Placeholder.unparsed("page", Integer.toString(page)),
                Placeholder.unparsed("pages", Integer.toString(TUTORIAL_PAGES)),
                Placeholder.unparsed("free", Integer.toString(c.pricing.freeChunks())),
                Placeholder.unparsed("start", fmt(c.pricing.start())),
                Placeholder.unparsed("factor", String.valueOf(c.pricing.factor())));
        dialogs.show(p, c.messages.get(p, "tutorial." + page + ".title", r), c.messages.get(p, "tutorial." + page + ".text", r),
                List.of(new Item(new ItemStack(icons[page - 1]), c.messages.get(p, "tutorial.page", r))), buttons);
    }

    private void proceed(Player p, String offerId) {
        Offer o = c.book.offer(offerId);
        OwnerId owner = c.ownerOf(p);
        if (o == null || !o.owner().equals(owner)) {
            p.closeDialog();
            p.sendMessage(c.messages.get(p, o == null ? "offer.gone" : "offer.stale"));
            return;
        }
        Map<ChunkKey, String> why = new LinkedHashMap<>();
        List<ChunkKey> chunks = usable(o, owner, why);
        if (chunks.isEmpty()) {
            p.closeDialog();
            c.book.takeOffer(offerId);
            changed.run();
            report(offerId, "failed", "nothing left: " + why.values());
            p.sendMessage(c.messages.get(p, "offer.nothing-left"));
            return;
        }
        int owned = c.book.chunks(owner).size();
        double price = c.pricing.priceOf(owned, chunks.size());
        double balance = price == 0 ? 0 : money == null ? 0 : money.balance(p);
        if (price == 0 || balance >= price) {
            pay(p, o, chunks, price);
            return;
        }
        int k = affordable(c.pricing, owned, chunks.size(), balance);
        if (k == 0) {
            p.closeDialog();
            p.sendMessage(c.messages.get(p, "offer.cant-afford", Placeholder.unparsed("price", fmt(c.pricing.priceOf(owned, 1)))));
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
                    double pr = c.pricing.priceOf(c.book.chunks(owner).size(), sel.size());
                    if (sel.isEmpty()) {
                        p.closeDialog();
                        return;
                    }
                    if (money == null || money.balance(p) < pr) {
                        p.closeDialog();
                        p.sendMessage(c.messages.get(p, "offer.cant-afford", Placeholder.unparsed("price", fmt(pr))));
                        return;
                    }
                    pay(p, o, sel, pr);
                }, p::closeDialog);
    }

    /** Claim first (it checks the cooldowns), then take the money; a failed payment undoes the claim. */
    private void pay(Player p, Offer o, List<ChunkKey> chunks, double price) {
        p.closeDialog();
        OwnerId owner = c.ownerOf(p);
        long now = System.currentTimeMillis();
        Status before = c.book.status(owner);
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
            report(o.id(), "failed", "payment");
            return;
        }
        boolean first = !c.book.tutorialSeen(owner);
        c.book.setTutorialSeen(owner);
        c.book.takeOffer(o.id());
        changed.run();
        report(o.id(), "claimed", chunks.size() + " chunks, " + fmt(price));
        TagResolver tr = TagResolver.resolver(Placeholder.unparsed("chunks", Integer.toString(chunks.size())),
                Placeholder.unparsed("price", price == 0 ? c.messages.raw(p, "offer.free") : fmt(price)),
                Placeholder.unparsed("player", p.getName()));
        for (UUID m : c.teams.members(owner)) {
            Player mp = Bukkit.getPlayer(m);
            if (mp != null) {
                mp.sendMessage(c.messages.get(mp, first ? "offer.claimed-first" : "offer.claimed", tr));
            }
        }
    }
}
