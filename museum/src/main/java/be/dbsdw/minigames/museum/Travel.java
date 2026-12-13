package be.dbsdw.minigames.museum;

import be.dbsdw.minigames.lang.LangMessages;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

/**
 * Going into a museum and back out: a short warm-up standing still, no entry right after a fight with another
 * player, and the place the player came from kept on disk so the exit works even after logging out inside.
 */
final class Travel implements Listener {
    private final Plugin plugin;
    private final Rooms rooms;
    private final RoomStore store;
    private final RoomIndex index;
    private final LangMessages messages;
    private final ExhibitBook book;
    private final int warmupTicks;
    private final long combatMillis;
    private final Map<UUID, Long> lastFight = new ConcurrentHashMap<>();
    private final Map<UUID, Long> leaving = new ConcurrentHashMap<>();

    Travel(Plugin plugin, Rooms rooms, RoomStore store, RoomIndex index, ExhibitBook book, LangMessages messages,
           int warmupSeconds, int combatSeconds) {
        this.book = book;
        this.plugin = plugin;
        this.rooms = rooms;
        this.store = store;
        this.index = index;
        this.messages = messages;
        this.warmupTicks = Math.max(0, warmupSeconds * 20);
        this.combatMillis = combatSeconds * 1000L;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFight(EntityDamageByEntityEvent event) {
        Player attacker = event.getDamager() instanceof Player p ? p
                : event.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player p ? p : null;
        if (attacker != null && event.getEntity() instanceof Player victim && !attacker.equals(victim)) {
            long now = System.currentTimeMillis();
            lastFight.put(attacker.getUniqueId(), now);
            lastFight.put(victim.getUniqueId(), now);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastFight.remove(event.getPlayer().getUniqueId());
        leaving.remove(event.getPlayer().getUniqueId());
    }

    /** Takes {@code player} to the museum of {@code owner} (their own when it is them). Runs on the player's thread. */
    void visit(Player player, UUID owner) {
        visit(player, owner, true);
    }

    /** {@code warmup} false: straight in (the spawn gate, which players walk through). */
    void visit(Player player, UUID owner, boolean warmup) {
        visit(player, owner, warmup, null);
    }

    /** {@code returnTo}: where {@code /museum leave} brings the player back (null: where they stand now). */
    void visit(Player player, UUID owner, boolean warmup, Location returnTo) {
        Long fight = lastFight.get(player.getUniqueId());
        if (fight != null && System.currentTimeMillis() - fight < combatMillis) {
            player.sendMessage(messages.get(player, "travel.combat"));
            return;
        }
        boolean inside = rooms.isMuseum(player.getWorld());
        if (inside || !warmup || warmupTicks == 0) {
            go(player, owner, inside, returnTo);
            return;
        }
        Location start = player.getLocation();
        player.sendMessage(messages.get(player, "travel.warmup", Placeholder.unparsed("seconds", Integer.toString(warmupTicks / 20))));
        player.getScheduler().runDelayed(plugin, task -> {
            Location now = player.getLocation();
            if (!now.getWorld().equals(start.getWorld()) || now.distanceSquared(start) > 1.0) {
                player.sendMessage(messages.get(player, "travel.moved"));
                return;
            }
            go(player, owner, false, returnTo);
        }, null, warmupTicks);
    }

    private void go(Player player, UUID owner, boolean inside, Location returnTo) {
        if (!inside) {
            Location from = returnTo != null ? returnTo : player.getLocation();
            RoomData mine = store.get(player.getUniqueId());
            mine.back(new RoomData.Return(from.getWorld().getKey().toString(), from.getX(), from.getY(), from.getZ(),
                    from.getYaw(), from.getPitch()));
            store.saveQuietly(player.getUniqueId());
        }
        boolean own = owner.equals(player.getUniqueId());
        String ownerName = own ? player.getName() : index.name(owner);
        if (index.roomOf(owner) < 0 || store.get(owner).builtVersion() != rooms.template().version()) {
            player.sendMessage(messages.get(player, "travel.building"));
        }
        rooms.prepare(owner, ownerName).whenComplete((room, error) -> player.getScheduler().run(plugin, task -> {
            if (error != null) {
                player.sendMessage(messages.get(player, "travel.failed"));
                return;
            }
            player.teleportAsync(rooms.spawn(room)).thenAccept(ok -> {
                if (!ok) {
                    return;
                }
                RoomData data = store.get(owner);
                player.showTitle(Title.title(
                        messages.get(player, own ? "travel.title-own" : "travel.title", Placeholder.unparsed("owner", ownerName)),
                        messages.get(player, "travel.subtitle", Placeholder.unparsed("score", Integer.toString(data.score(book))),
                                Placeholder.unparsed("filled", Integer.toString(data.filled(book))),
                                Placeholder.unparsed("total", Integer.toString(book.all().size()))),
                        Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(3), Duration.ofMillis(700))));
            });
        }, null));
    }

    /** Back to where the player came from (or the main world's spawn). Runs on the player's thread. */
    void leave(Player player) {
        long now = System.currentTimeMillis();
        Long last = leaving.get(player.getUniqueId());
        if (last != null && now - last < 3000) {
            return;
        }
        leaving.put(player.getUniqueId(), now);
        RoomData data = store.get(player.getUniqueId());
        RoomData.Return back = data.back();
        Location target = null;
        if (back != null) {
            NamespacedKey key = NamespacedKey.fromString(back.world());
            World world = key == null ? null : Bukkit.getWorld(key);
            if (world != null && !rooms.isMuseum(world)) {
                target = new Location(world, back.x(), back.y(), back.z(), back.yaw(), back.pitch());
            }
        }
        if (target == null) {
            target = Bukkit.getWorlds().getFirst().getSpawnLocation();
        }
        player.teleportAsync(target).thenAccept(ok -> {
            if (ok) {
                player.sendMessage(messages.get(player, "travel.left"));
            }
        });
    }
}
