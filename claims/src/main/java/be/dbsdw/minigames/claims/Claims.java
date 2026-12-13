package be.dbsdw.minigames.claims;

import be.dbsdw.minigames.lang.LangMessages;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

/**
 * Everything the listeners and commands share: the books, the team cache, the placer lookups and a few helpers.
 * One instance per plugin run.
 */
final class Claims {
    final ClaimsPlugin plugin;
    final ClaimBook book;
    final CombatBook combat;
    final Teams teams;
    final RaidRules raid;
    final PlacementTracker tracker;
    final ForeignBlocks foreign;
    final LangMessages messages;
    final Set<String> worlds;
    final Pricing pricing;
    final String kingPermission;
    /** Staff who turned on /claimadmin bypass. */
    final Set<UUID> bypass = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> lastNotice = new ConcurrentHashMap<>();

    Claims(ClaimsPlugin plugin, ClaimBook book, CombatBook combat, Teams teams, RaidRules raid, PlacementTracker tracker,
            ForeignBlocks foreign, LangMessages messages, Set<String> worlds, Pricing pricing, String kingPermission) {
        this.plugin = plugin;
        this.book = book;
        this.combat = combat;
        this.teams = teams;
        this.raid = raid;
        this.tracker = tracker;
        this.foreign = foreign;
        this.messages = messages;
        this.worlds = Set.copyOf(worlds);
        this.pricing = pricing;
        this.kingPermission = kingPermission;
    }

    boolean claimWorld(String world) {
        return worlds.contains(world);
    }

    /** The owner of the chunk a block is in, or null (wilderness or a world without claims). */
    OwnerId ownerAt(Block b) {
        String w = b.getWorld().getName();
        return claimWorld(w) ? book.ownerOf(ChunkKey.ofBlock(w, b.getX(), b.getZ())) : null;
    }

    OwnerId ownerAt(Location l) {
        if (l == null || l.getWorld() == null) {
            return null;
        }
        String w = l.getWorld().getName();
        return claimWorld(w) ? book.ownerOf(ChunkKey.ofBlock(w, l.getBlockX(), l.getBlockZ())) : null;
    }

    OwnerId ownerOf(Player p) {
        return teams.ownerOf(p.getUniqueId());
    }

    Status status(Player p) {
        return book.status(ownerOf(p));
    }

    boolean bypassing(Player p) {
        return bypass.contains(p.getUniqueId());
    }

    boolean king(Player p) {
        return !kingPermission.isEmpty() && p.hasPermission(kingPermission);
    }

    /** May {@code p} do {@code act} at {@code b}? Sends the "claimed" notice when not. */
    boolean allowedIn(Player p, Block b, ClaimRules.Act act) {
        OwnerId owner = ownerAt(b);
        if (owner == null || bypassing(p)) {
            return true;
        }
        OwnerId actor = ownerOf(p);
        boolean ok = ClaimRules.allowed(owner, actor, act, combat.inCombat(owner, actor, System.currentTimeMillis()));
        if (!ok) {
            notice(p, "claim.denied", Placeholder.unparsed("owner", ownerName(owner)));
        }
        return ok;
    }

    /** A team's name, or the player's name. */
    String ownerName(OwnerId owner) {
        String team = teams.name(owner);
        if (team != null) {
            return team;
        }
        if (!owner.isTeam()) {
            OfflinePlayer op = Bukkit.getOfflinePlayer(owner.uuid());
            if (op.getName() != null) {
                return op.getName();
            }
        }
        return "?";
    }

    /** An action-bar message, at most once per 2 seconds per player. */
    void notice(Player p, String key, TagResolver... resolvers) {
        long now = System.currentTimeMillis();
        Long last = lastNotice.get(p.getUniqueId());
        if (last != null && now - last < 2000) {
            return;
        }
        lastNotice.put(p.getUniqueId(), now);
        p.sendActionBar(messages.get(p, key, resolvers));
    }

    void forget(UUID player) {
        lastNotice.remove(player);
    }
}
