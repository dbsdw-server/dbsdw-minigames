package com.booksaw.betterTeams;

import com.booksaw.betterTeams.team.MemberSetComponent;
import com.booksaw.betterTeams.team.TeamManager;
import java.util.List;
import java.util.UUID;
import org.bukkit.OfflinePlayer;

/** Stub of BetterTeams 5.1.9 (javap): only what DbsdwClaims calls. Never packaged. */
public class Team {
    public static TeamManager getTeamManager() {
        throw new UnsupportedOperationException("stub");
    }

    public static Team getTeam(UUID id) {
        throw new UnsupportedOperationException("stub");
    }

    public static Team getTeam(OfflinePlayer player) {
        throw new UnsupportedOperationException("stub");
    }

    public UUID getID() {
        throw new UnsupportedOperationException("stub");
    }

    public String getName() {
        throw new UnsupportedOperationException("stub");
    }

    public MemberSetComponent getMembers() {
        throw new UnsupportedOperationException("stub");
    }

    public List<TeamPlayer> getRank(PlayerRank rank) {
        throw new UnsupportedOperationException("stub");
    }

    public boolean isDisbanded() {
        throw new UnsupportedOperationException("stub");
    }
}
