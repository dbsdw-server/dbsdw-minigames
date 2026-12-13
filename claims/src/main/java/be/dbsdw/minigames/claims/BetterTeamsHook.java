package be.dbsdw.minigames.claims;

import be.dbsdw.minigames.claims.ClaimBook.Result;
import com.booksaw.betterTeams.PlayerRank;
import com.booksaw.betterTeams.Team;
import com.booksaw.betterTeams.TeamPlayer;
import com.booksaw.betterTeams.customEvents.DisbandTeamEvent;
import com.booksaw.betterTeams.customEvents.PlayerJoinTeamEvent;
import com.booksaw.betterTeams.customEvents.PlayerLeaveTeamEvent;
import com.booksaw.betterTeams.customEvents.post.PostCreateTeamEvent;
import com.booksaw.betterTeams.customEvents.post.PostPlayerJoinTeamEvent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/**
 * The BetterTeams side: team data for {@link Teams}, and the team rules of a claim. A claimed player can't join an
 * unclaimed team; an unclaimed player joining a claimed team first accepts becoming Claimed (and must not have raided in
 * the last 24 hours); leaving keeps you Claimed; a disbanded team's chunks go to its leader. Only loaded when
 * BetterTeams runs.
 */
final class BetterTeamsHook implements Listener, Teams.Source {
    private static final long ACCEPT_MS = 2 * 60_000L;

    private final Claims c;
    private final Runnable changed;
    /** Players who clicked "become Claimed" for a team, until when. */
    private final Map<UUID, Map.Entry<UUID, Long>> accepted = new ConcurrentHashMap<>();

    BetterTeamsHook(Claims claims, Runnable changed) {
        this.c = claims;
        this.changed = changed;
    }

    static Teams.Info info(Team t) {
        List<UUID> members = new ArrayList<>();
        List<UUID> leaders = new ArrayList<>();
        for (TeamPlayer tp : t.getMembers().get()) {
            members.add(tp.getPlayerUUID());
            if (tp.getRank() == PlayerRank.OWNER) {
                leaders.add(tp.getPlayerUUID());
            }
        }
        return new Teams.Info(t.getID(), t.getName(), members, leaders);
    }

    @Override
    public Map<UUID, Teams.Info> loadAll() {
        Map<UUID, Teams.Info> out = new LinkedHashMap<>();
        for (Team t : Team.getTeamManager().getLoadedTeamListClone().values()) {
            if (!t.isDisbanded()) {
                out.put(t.getID(), info(t));
            }
        }
        return out;
    }

    @Override
    public Teams.Info teamOf(UUID player) {
        Team t = Team.getTeam(Bukkit.getOfflinePlayer(player));
        return t == null ? null : info(t);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onJoin(PlayerJoinTeamEvent e) {
        UUID player = e.getPlayer().getUniqueId();
        OwnerId team = OwnerId.team(e.getTeam().getID());
        long now = System.currentTimeMillis();
        Map.Entry<UUID, Long> acc = accepted.get(player);
        boolean ok = acc != null && acc.getKey().equals(e.getTeam().getID()) && now < acc.getValue();
        Result r = c.book.checkJoin(player, team, ok, now);
        if (r == Result.OK) {
            return;
        }
        e.setCancelled(true);
        Player p = e.getPlayer().getPlayer();
        if (p == null) {
            return;
        }
        String name = e.getTeam().getName();
        switch (r) {
            case STATUS_MISMATCH -> p.sendMessage(c.messages.get(p, "team.claimed-cant-join-unclaimed"));
            case RAID_COOLDOWN -> p.sendMessage(c.messages.get(p, "team.raid-cooldown",
                    Placeholder.unparsed("time", ClaimCommand.duration(Math.max(c.book.playerRaidBlockedUntil(player),
                            c.book.raidBlockedUntil(OwnerId.player(player))) - now))));
            case RECLAIM_COOLDOWN -> p.sendMessage(c.messages.get(p, "team.reclaim-cooldown",
                    Placeholder.unparsed("time", ClaimCommand.duration(c.book.reclaimBlockedUntil(OwnerId.player(player)) - now))));
            default -> {
                UUID teamId = e.getTeam().getID();
                p.sendMessage(c.messages.get(p, "team.needs-accept", Placeholder.unparsed("team", name)));
                p.sendMessage(c.messages.get(p, "team.accept-button").clickEvent(ClickEvent.callback(audience -> {
                    accepted.put(player, Map.entry(teamId, System.currentTimeMillis() + ACCEPT_MS));
                    if (audience instanceof Player ap) {
                        ap.sendMessage(c.messages.get(ap, "team.accepted", Placeholder.unparsed("team", name)));
                    }
                }, ClickCallback.Options.builder().uses(1).lifetime(java.time.Duration.ofMinutes(5)).build())));
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoined(PostPlayerJoinTeamEvent e) {
        UUID player = e.getPlayer().getUniqueId();
        accepted.remove(player);
        c.book.applyJoin(player, OwnerId.team(e.getTeam().getID()));
        c.teams.update(info(e.getTeam()));
        changed.run();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLeave(PlayerLeaveTeamEvent e) {
        UUID player = e.getPlayer().getUniqueId();
        c.book.leaveTeam(player, OwnerId.team(e.getTeam().getID()));
        c.teams.left(player);
        changed.run();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDisband(DisbandTeamEvent e) {
        Teams.Info info = info(e.getTeam());
        UUID leader = info.leaders().isEmpty() ? (info.members().isEmpty() ? null : info.members().getFirst()) : info.leaders().getFirst();
        if (leader != null) {
            c.book.disband(OwnerId.team(info.id()), leader, info.members());
        }
        c.teams.disbanded(info.id());
        changed.run();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onCreate(PostCreateTeamEvent e) {
        Teams.Info info = info(e.getTeam());
        c.teams.update(info);
        if (e.getPlayer() != null) {
            c.book.createTeam(e.getPlayer().getUniqueId(), OwnerId.team(info.id()));
        }
        changed.run();
    }
}
