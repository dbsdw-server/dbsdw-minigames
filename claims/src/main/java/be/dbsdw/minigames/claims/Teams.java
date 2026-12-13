package be.dbsdw.minigames.claims;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Which owner a player belongs to: their BetterTeams team, or themselves. Kept in memory (every protection check asks),
 * filled from BetterTeams at start and on every team event, so no region thread ever waits on BetterTeams' database.
 * Without BetterTeams every player is their own owner.
 */
public final class Teams {
    /** A team: its id, display name, members and leaders (BetterTeams owner rank). */
    public record Info(UUID id, String name, List<UUID> members, List<UUID> leaders) {
        public Info {
            members = List.copyOf(members);
            leaders = List.copyOf(leaders);
        }
    }

    /** Where team data comes from (BetterTeams on the server, a fake in tests). */
    public interface Source {
        Map<UUID, Info> loadAll();

        /** The team of a player BetterTeams may not have loaded, or null. May block: call async. */
        Info teamOf(UUID player);
    }

    private final Source source;
    private final Map<UUID, Info> teams = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> playerTeam = new ConcurrentHashMap<>();

    public Teams(Source source) {
        this.source = source;
    }

    public boolean enabled() {
        return source != null;
    }

    /** Reload everything from the source (async). */
    public void reload() {
        if (source == null) {
            return;
        }
        Map<UUID, Info> all = source.loadAll();
        teams.clear();
        playerTeam.clear();
        all.values().forEach(this::put);
    }

    /** Look up one player's team (async; the join of an unknown player). */
    public void refresh(UUID player) {
        if (source == null) {
            return;
        }
        Info info = source.teamOf(player);
        if (info == null) {
            playerTeam.remove(player);
        } else {
            put(info);
        }
    }

    private void put(Info info) {
        Info old = teams.put(info.id(), info);
        if (old != null) {
            old.members().forEach(m -> playerTeam.remove(m, info.id()));
        }
        info.members().forEach(m -> playerTeam.put(m, info.id()));
    }

    public void joined(UUID player, Info team) {
        Info old = teams.get(team.id());
        List<UUID> members = new ArrayList<>(old == null ? team.members() : old.members());
        if (!members.contains(player)) {
            members.add(player);
        }
        put(new Info(team.id(), team.name(), members, old == null ? team.leaders() : old.leaders()));
    }

    public void left(UUID player) {
        UUID t = playerTeam.remove(player);
        Info old = t == null ? null : teams.get(t);
        if (old != null) {
            List<UUID> members = new ArrayList<>(old.members());
            members.remove(player);
            List<UUID> leaders = new ArrayList<>(old.leaders());
            leaders.remove(player);
            teams.put(t, new Info(t, old.name(), members, leaders));
        }
    }

    public void disbanded(UUID team) {
        Info old = teams.remove(team);
        if (old != null) {
            old.members().forEach(m -> playerTeam.remove(m, team));
        }
    }

    public void update(Info info) {
        put(info);
    }

    public OwnerId ownerOf(UUID player) {
        UUID t = playerTeam.get(player);
        return t == null ? OwnerId.player(player) : OwnerId.team(t);
    }

    public UUID leaderOf(OwnerId owner) {
        if (!owner.isTeam()) {
            return owner.uuid();
        }
        Info info = teams.get(owner.uuid());
        if (info == null) {
            return null;
        }
        if (!info.leaders().isEmpty()) {
            return info.leaders().getFirst();
        }
        return info.members().isEmpty() ? null : info.members().getFirst();
    }

    public boolean isLeader(UUID player) {
        OwnerId o = ownerOf(player);
        if (!o.isTeam()) {
            return true;
        }
        Info info = teams.get(o.uuid());
        return info != null && (info.leaders().contains(player) || info.leaders().isEmpty() && player.equals(leaderOf(o)));
    }

    public Set<UUID> members(OwnerId owner) {
        if (!owner.isTeam()) {
            return Set.of(owner.uuid());
        }
        Info info = teams.get(owner.uuid());
        return info == null ? Set.of() : Set.copyOf(info.members());
    }

    /** The team's name, or null for players and unknown teams. */
    public String name(OwnerId owner) {
        Info info = owner.isTeam() ? teams.get(owner.uuid()) : null;
        return info == null ? null : info.name();
    }

    public Info info(UUID team) {
        return teams.get(team);
    }

    /** Team id → member ids, for the decider. */
    public Map<String, List<String>> snapshot() {
        Map<String, List<String>> out = new LinkedHashMap<>();
        teams.values().forEach(i -> out.put(i.id().toString(), i.members().stream().map(UUID::toString).toList()));
        return out;
    }
}
