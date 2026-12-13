package be.dbsdw.minigames.claims;

import be.dbsdw.minigames.claims.ClaimBook.Result;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Chunk;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

/**
 * {@code /claim}: your status, offers, a detection request, {@code /claim escape} out of someone else's claim, the
 * chunk borders around you, and unclaiming.
 */
final class ClaimCommand implements BasicCommand, Listener {
    static final long ESCAPE_STILL_MS = 5_000;
    static final long ESCAPE_COOLDOWN_MS = 10 * 60_000L;
    static final long REQUEST_COOLDOWN_MS = 10 * 60_000L;
    static final int ESCAPE_RADIUS = 48;
    static final int ESCAPE_REACH = 2;
    private static final Set<Material> HAZARDS = Set.of(Material.LAVA, Material.FIRE, Material.SOUL_FIRE,
            Material.MAGMA_BLOCK, Material.CACTUS, Material.POWDER_SNOW, Material.SWEET_BERRY_BUSH, Material.WITHER_ROSE,
            Material.CAMPFIRE, Material.SOUL_CAMPFIRE, Material.POINTED_DRIPSTONE);

    private final Claims c;
    private final OfferService offers;
    private final CombatListener combat;
    private final Map<UUID, Long> escapeUsed = new ConcurrentHashMap<>();
    private final Map<UUID, Long> requestUsed = new ConcurrentHashMap<>();
    private final Map<UUID, ScheduledTask> escaping = new ConcurrentHashMap<>();
    private final Map<UUID, ScheduledTask> showing = new ConcurrentHashMap<>();

    /** The menu of a bare /claim, or null without DbsdwSurvival (then /claim prints the status). */
    private ClaimMenu menu;

    ClaimCommand(Claims claims, OfferService offers, CombatListener combat) {
        this.c = claims;
        this.offers = offers;
        this.combat = combat;
    }

    void setMenu(ClaimMenu menu) {
        this.menu = menu;
    }

    /** "2d 3h", "5h 10m", "4m", "30s". */
    static String duration(long ms) {
        if (ms <= 0) {
            return "0s";
        }
        long s = (ms + 999) / 1000;
        long d = s / 86400;
        long h = s % 86400 / 3600;
        long m = s % 3600 / 60;
        if (d > 0) {
            return d + "d " + h + "h";
        }
        if (h > 0) {
            return h + "h " + m + "m";
        }
        if (m > 0) {
            return m + "m";
        }
        return s + "s";
    }

    /** The status line of /claim for an owner. */
    static String statusKey(Status status) {
        return "status." + status.name().toLowerCase(Locale.ROOT);
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        if (!(source.getSender() instanceof Player p)) {
            source.getSender().sendMessage(c.messages.get(source.getSender(), "command.players-only"));
            return;
        }
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "" -> {
                // the first /claim explains claims (with pictures) before the menu opens
                if (c.book.markIntro(p.getUniqueId())) {
                    c.plugin.changed();
                    offers.intro(p, 1, this::openMenu);
                } else {
                    openMenu(p);
                }
            }
            case "status", "info" -> status(p);
            case "chunks" -> {
                if (menu != null) {
                    menu.openChunks(p, 0);
                } else {
                    status(p);
                }
            }
            case "here" -> claimHere(p);
            case "base", "offers" -> claimBase(p);
            case "request" -> request(p);
            case "escape" -> escape(p);
            case "map", "border", "borders" -> show(p);
            case "rules", "tutorial", "help" -> offers.intro(p, 1, pl -> { });
            case "unclaim" -> unclaim(p, args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "");
            default -> p.sendMessage(c.messages.get(p, "command.usage"));
        }
    }

    private void openMenu(Player p) {
        if (menu != null) {
            menu.open(p);
        } else {
            status(p);
        }
    }

    /** Claim the chunk the player stands in. */
    void claimHere(Player p) {
        Location l = p.getLocation();
        offers.claim(p, List.of(ChunkKey.ofBlock(l.getWorld().getName(), l.getBlockX(), l.getBlockZ())));
    }

    /** Claim every chunk of the base the server found for a claimed team. */
    void claimBase(Player p) {
        List<ChunkKey> found = c.book.suggested(c.ownerOf(p), System.currentTimeMillis());
        if (found.isEmpty()) {
            p.sendMessage(c.messages.get(p, "claim.no-base"));
            return;
        }
        offers.claim(p, found);
    }

    @Override
    public Collection<String> suggest(CommandSourceStack source, String[] args) {
        if (args.length <= 1) {
            String a = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
            return List.of("here", "base", "status", "chunks", "request", "escape", "map", "rules", "unclaim").stream().filter(s -> s.startsWith(a)).toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("unclaim")) {
            return List.of("confirm", "cancel");
        }
        return List.of();
    }

    // ------------------------------------------------------------------ status

    void status(Player p) {
        OwnerId owner = c.ownerOf(p);
        long now = System.currentTimeMillis();
        Status st = c.book.status(owner);
        Set<ChunkKey> chunks = c.book.chunks(owner);
        Map<String, Integer> per = new HashMap<>();
        chunks.forEach(k -> per.merge(OfferService.worldLabel(k.world()), 1, Integer::sum));
        StringBuilder where = new StringBuilder();
        per.forEach((w, n) -> where.append(where.isEmpty() ? "" : ", ").append(n).append(" × ").append(w));
        TagResolver r = TagResolver.resolver(
                Placeholder.unparsed("owner", c.ownerName(owner)),
                Placeholder.unparsed("chunks", Integer.toString(chunks.size())),
                Placeholder.unparsed("where", where.isEmpty() ? "-" : where.toString()),
                Placeholder.unparsed("next", offers.fmt(c.pricing.priceOfChunk(chunks.size()))),
                Placeholder.unparsed("unclaim", duration(c.book.claimedAt(owner) + ClaimBook.UNCLAIM_AFTER - now)),
                Placeholder.unparsed("ends", duration(c.book.endsAt(owner) - now)));
        p.sendMessage(c.messages.get(p, "status.head", r));
        p.sendMessage(c.messages.get(p, statusKey(st), r));
        if (st.bound()) {
            p.sendMessage(c.messages.get(p, "status.chunks", r));
            if (st == Status.CLAIMED) {
                p.sendMessage(c.messages.get(p, c.book.claimedAt(owner) + ClaimBook.UNCLAIM_AFTER > now
                        ? "status.unclaim-wait" : "status.unclaim-free", r));
            }
        } else {
            long raid = Math.max(c.book.raidBlockedUntil(owner), c.book.playerRaidBlockedUntil(p.getUniqueId()));
            if (raid > now) {
                p.sendMessage(c.messages.get(p, "status.raid-cooldown", Placeholder.unparsed("time", duration(raid - now))));
            }
            long re = c.book.reclaimBlockedUntil(owner);
            if (re > now) {
                p.sendMessage(c.messages.get(p, "status.reclaim-cooldown", Placeholder.unparsed("time", duration(re - now))));
            }
        }
        if (combat.inCombat(p)) {
            p.sendMessage(c.messages.get(p, "status.in-combat"));
        }
        p.sendMessage(c.messages.get(p, "status.help"));
    }

    void request(Player p) {
        long now = System.currentTimeMillis();
        Long last = requestUsed.get(p.getUniqueId());
        if (last != null && now - last < REQUEST_COOLDOWN_MS) {
            p.sendMessage(c.messages.get(p, "request.cooldown", Placeholder.unparsed("time", duration(last + REQUEST_COOLDOWN_MS - now))));
            return;
        }
        if (!c.claimWorld(p.getWorld().getName())) {
            p.sendMessage(c.messages.get(p, "request.world"));
            return;
        }
        if (!c.book.status(c.ownerOf(p)).bound()) {
            // the server only looks for the bases of claimed teams
            p.sendMessage(c.messages.get(p, "request.unclaimed"));
            return;
        }
        requestUsed.put(p.getUniqueId(), now);
        offers.request(p);
    }

    // ------------------------------------------------------------------ unclaim

    void unclaim(Player p, String arg) {
        OwnerId owner = c.ownerOf(p);
        if (!c.teams.isLeader(p.getUniqueId())) {
            p.sendMessage(c.messages.get(p, "unclaim.leader-only"));
            return;
        }
        long now = System.currentTimeMillis();
        if (arg.equals("cancel")) {
            p.sendMessage(c.messages.get(p, c.book.cancelUnclaim(owner) == Result.OK ? "unclaim.cancelled" : "unclaim.nothing"));
            c.plugin.changed();
            return;
        }
        Status st = c.book.status(owner);
        if (st == Status.UNCLAIMING) {
            p.sendMessage(c.messages.get(p, "unclaim.running", Placeholder.unparsed("time", duration(c.book.endsAt(owner) - now))));
            return;
        }
        if (st != Status.CLAIMED) {
            p.sendMessage(c.messages.get(p, "unclaim.nothing"));
            return;
        }
        if (!arg.equals("confirm")) {
            p.sendMessage(c.messages.get(p, "unclaim.confirm").clickEvent(ClickEvent.runCommand("/claim unclaim confirm")));
            return;
        }
        Result r = c.book.requestUnclaim(owner, now);
        if (r == Result.TOO_EARLY) {
            p.sendMessage(c.messages.get(p, "unclaim.too-early",
                    Placeholder.unparsed("time", duration(c.book.claimedAt(owner) + ClaimBook.UNCLAIM_AFTER - now))));
            return;
        }
        c.plugin.changed();
        for (UUID m : c.teams.members(owner)) {
            Player mp = p.getServer().getPlayer(m);
            if (mp != null) {
                mp.sendMessage(c.messages.get(mp, "unclaim.started", Placeholder.unparsed("player", p.getName())));
            }
        }
    }

    // ------------------------------------------------------------------ escape

    /** Is the player standing in, or within reach of, a claim that isn't theirs? */
    boolean nearForeignClaim(Player p) {
        OwnerId me = c.ownerOf(p);
        Location l = p.getLocation();
        for (int dx = -ESCAPE_REACH; dx <= ESCAPE_REACH; dx++) {
            for (int dz = -ESCAPE_REACH; dz <= ESCAPE_REACH; dz++) {
                OwnerId o = c.book.ownerOf(ChunkKey.ofBlock(l.getWorld().getName(), l.getBlockX() + dx, l.getBlockZ() + dz));
                if (o != null && !o.equals(me)) {
                    return true;
                }
            }
        }
        return false;
    }

    void escape(Player p) {
        long now = System.currentTimeMillis();
        if (!c.claimWorld(p.getWorld().getName()) || !nearForeignClaim(p)) {
            p.sendMessage(c.messages.get(p, "escape.not-needed"));
            return;
        }
        if (combat.inCombat(p)) {
            p.sendMessage(c.messages.get(p, "combat.no-escape"));
            return;
        }
        Long used = escapeUsed.get(p.getUniqueId());
        if (used != null && now - used < ESCAPE_COOLDOWN_MS) {
            p.sendMessage(c.messages.get(p, "escape.cooldown", Placeholder.unparsed("time", duration(used + ESCAPE_COOLDOWN_MS - now))));
            return;
        }
        if (escaping.containsKey(p.getUniqueId())) {
            return;
        }
        Location start = p.getLocation().clone();
        double health = p.getHealth();
        long begin = now;
        p.sendMessage(c.messages.get(p, "escape.hold-still"));
        ScheduledTask task = p.getScheduler().runAtFixedRate(c.plugin, t -> {
            long n = System.currentTimeMillis();
            Location l = p.getLocation();
            if (!p.isOnline() || l.getWorld() != start.getWorld() || l.distanceSquared(start) > 0.25 || p.getHealth() < health
                    || combat.inCombat(p)) {
                p.sendActionBar(c.messages.get(p, "escape.cancelled"));
                escaping.remove(p.getUniqueId());
                t.cancel();
                return;
            }
            long left = ESCAPE_STILL_MS - (n - begin);
            if (left > 0) {
                p.sendActionBar(c.messages.get(p, "escape.counting", Placeholder.unparsed("seconds", Long.toString((left + 999) / 1000))));
                return;
            }
            escaping.remove(p.getUniqueId());
            t.cancel();
            search(p);
        }, () -> escaping.remove(p.getUniqueId()), 1L, 10L);
        if (task != null) {
            escaping.put(p.getUniqueId(), task);
        }
    }

    /** Load the chunks around (each on its own region), snapshot them, search off-thread, teleport on the player's. */
    private void search(Player p) {
        Location at = p.getLocation();
        World w = at.getWorld();
        OwnerId me = c.ownerOf(p);
        int cx0 = at.getBlockX() >> 4;
        int cz0 = at.getBlockZ() >> 4;
        int r = (ESCAPE_RADIUS >> 4) + 1;
        Map<Long, ChunkSnapshot> snaps = new ConcurrentHashMap<>();
        List<CompletableFuture<Void>> all = new ArrayList<>();
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                int cx = cx0 + dx;
                int cz = cz0 + dz;
                CompletableFuture<Void> f = new CompletableFuture<>();
                all.add(f);
                c.plugin.getServer().getRegionScheduler().run(c.plugin, w, cx, cz, t -> {
                    // never generate new land for an escape: a missing chunk just counts as blocked
                    w.getChunkAtAsync(cx, cz, false).thenAccept((Chunk ch) -> {
                        if (ch != null) {
                            snaps.put(key(cx, cz), ch.getChunkSnapshot(true, false, false));
                        }
                        f.complete(null);
                    }).exceptionally(ex -> {
                        f.complete(null);
                        return null;
                    });
                });
            }
        }
        String world = w.getName();
        int minY = w.getMinHeight();
        int maxY = w.getMaxHeight() - 1;
        Regions regions = offers.regions();
        CompletableFuture.allOf(all.toArray(CompletableFuture[]::new)).thenRunAsync(() -> {
            EscapeSearch.Probe probe = new EscapeSearch.Probe() {
                private Material type(int x, int y, int z) {
                    ChunkSnapshot s = snaps.get(key(x >> 4, z >> 4));
                    return s == null ? Material.BEDROCK : s.getBlockType(x & 15, y, z & 15);
                }

                @Override
                public boolean solid(int x, int y, int z) {
                    return type(x, y, z).isSolid();
                }

                @Override
                public boolean air(int x, int y, int z) {
                    Material m = type(x, y, z);
                    return !m.isSolid() && m != Material.WATER && m != Material.LAVA && !HAZARDS.contains(m);
                }

                @Override
                public boolean hazard(int x, int y, int z) {
                    return HAZARDS.contains(type(x, y, z));
                }

                @Override
                public boolean blocked(int x, int z) {
                    if (!snaps.containsKey(key(x >> 4, z >> 4))) {
                        return true;
                    }
                    OwnerId o = c.book.ownerOf(new ChunkKey(world, x >> 4, z >> 4));
                    return o != null && !o.equals(me) || regions.entryDenied(world, x, z);
                }
            };
            Optional<int[]> spot = EscapeSearch.find(probe, at.getBlockX(), at.getBlockY(), at.getBlockZ(), ESCAPE_RADIUS, minY, maxY);
            p.getScheduler().run(c.plugin, t -> {
                if (spot.isEmpty()) {
                    p.sendMessage(c.messages.get(p, "escape.no-spot"));
                    return;
                }
                int[] s = spot.get();
                Location to = new Location(w, s[0] + 0.5, s[1], s[2] + 0.5, at.getYaw(), at.getPitch());
                escapeUsed.put(p.getUniqueId(), System.currentTimeMillis());
                p.teleportAsync(to, PlayerTeleportEvent.TeleportCause.PLUGIN).thenAccept(ok -> {
                    if (ok) {
                        p.sendMessage(c.messages.get(p, "escape.done"));
                    }
                });
            }, null);
        });
    }

    private static long key(int cx, int cz) {
        return ((long) cx << 32) ^ (cz & 0xffffffffL);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p) {
            ScheduledTask t = escaping.remove(p.getUniqueId());
            if (t != null) {
                t.cancel();
                p.sendActionBar(c.messages.get(p, "escape.cancelled"));
            }
        }
    }

    // ------------------------------------------------------------------ borders

    /** 30 seconds of particles on the chunk edges around the player: own claim green, other claims red. */
    void show(Player p) {
        ScheduledTask old = showing.remove(p.getUniqueId());
        if (old != null) {
            old.cancel();
        }
        long until = System.currentTimeMillis() + 30_000;
        OwnerId me = c.ownerOf(p);
        Particle.DustOptions own = new Particle.DustOptions(Color.fromRGB(0x7E, 0xE0, 0xA0), 1.4f);
        Particle.DustOptions other = new Particle.DustOptions(Color.fromRGB(0xFF, 0x6B, 0x5A), 1.4f);
        p.sendMessage(c.messages.get(p, "map.showing"));
        ScheduledTask task = p.getScheduler().runAtFixedRate(c.plugin, t -> {
            if (System.currentTimeMillis() > until || !p.isOnline()) {
                showing.remove(p.getUniqueId());
                t.cancel();
                return;
            }
            Location l = p.getLocation();
            String world = l.getWorld().getName();
            int cx0 = l.getBlockX() >> 4;
            int cz0 = l.getBlockZ() >> 4;
            double y = l.getY() + 1.0;
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    ChunkKey k = new ChunkKey(world, cx0 + dx, cz0 + dz);
                    OwnerId o = c.book.ownerOf(k);
                    if (o == null) {
                        continue;
                    }
                    Particle.DustOptions dust = o.equals(me) ? own : other;
                    int bx = k.x() * 16;
                    int bz = k.z() * 16;
                    for (int i = 0; i <= 16; i += 2) {
                        if (!o.equals(c.book.ownerOf(new ChunkKey(world, k.x(), k.z() - 1)))) {
                            p.spawnParticle(Particle.DUST, bx + i, y, bz, 1, dust);
                        }
                        if (!o.equals(c.book.ownerOf(new ChunkKey(world, k.x(), k.z() + 1)))) {
                            p.spawnParticle(Particle.DUST, bx + i, y, bz + 16, 1, dust);
                        }
                        if (!o.equals(c.book.ownerOf(new ChunkKey(world, k.x() - 1, k.z())))) {
                            p.spawnParticle(Particle.DUST, bx, y, bz + i, 1, dust);
                        }
                        if (!o.equals(c.book.ownerOf(new ChunkKey(world, k.x() + 1, k.z())))) {
                            p.spawnParticle(Particle.DUST, bx + 16, y, bz + i, 1, dust);
                        }
                    }
                }
            }
        }, () -> showing.remove(p.getUniqueId()), 1L, 10L);
        if (task != null) {
            showing.put(p.getUniqueId(), task);
        }
    }
}
