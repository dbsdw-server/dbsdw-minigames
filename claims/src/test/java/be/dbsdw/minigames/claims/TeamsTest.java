package be.dbsdw.minigames.claims;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TeamsTest {
    final UUID alice = UUID.randomUUID();
    final UUID bob = UUID.randomUUID();
    final UUID carol = UUID.randomUUID();
    final UUID teamId = UUID.randomUUID();

    @Test
    void withoutBetterTeamsEveryPlayerIsOwnOwner() {
        Teams teams = new Teams(null);
        assertEquals(OwnerId.player(alice), teams.ownerOf(alice));
        assertEquals(alice, teams.leaderOf(OwnerId.player(alice)));
        assertEquals(Set.of(alice), teams.members(OwnerId.player(alice)));
        assertTrue(teams.isLeader(alice));
    }

    @Test
    void teamMembersShareOwner() {
        Teams teams = new Teams(new Teams.Source() {
            @Override
            public Map<UUID, Teams.Info> loadAll() {
                return Map.of(teamId, new Teams.Info(teamId, "Woud", List.of(alice, bob), List.of(bob)));
            }

            @Override
            public Teams.Info teamOf(UUID player) {
                return null;
            }
        });
        teams.reload();
        assertEquals(OwnerId.team(teamId), teams.ownerOf(alice));
        assertEquals(OwnerId.team(teamId), teams.ownerOf(bob));
        assertEquals(OwnerId.player(carol), teams.ownerOf(carol));
        assertEquals(bob, teams.leaderOf(OwnerId.team(teamId)));
        assertTrue(teams.isLeader(bob));
        assertEquals(false, teams.isLeader(alice));
        assertEquals("Woud", teams.name(OwnerId.team(teamId)));
        assertEquals(Map.of(teamId.toString(), List.of(alice.toString(), bob.toString())), teams.snapshot());
    }

    @Test
    void joinAndLeaveUpdateCache() {
        Teams teams = new Teams(null);
        teams.joined(carol, new Teams.Info(teamId, "Woud", List.of(carol), List.of(carol)));
        assertEquals(OwnerId.team(teamId), teams.ownerOf(carol));
        teams.left(carol);
        assertEquals(OwnerId.player(carol), teams.ownerOf(carol));
    }
}
