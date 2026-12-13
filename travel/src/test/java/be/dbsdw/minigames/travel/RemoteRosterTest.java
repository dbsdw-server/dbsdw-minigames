package be.dbsdw.minigames.travel;

import static be.dbsdw.minigames.travel.Fixtures.START;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RemoteRosterTest {
    private static final RemotePlayer A = player("A");
    private static final RemotePlayer B = player("B");
    private final RemoteRoster roster = new RemoteRoster();

    private static RemotePlayer player(String name) {
        return new RemotePlayer(Fixtures.offlineUuid(name), name, "", "");
    }

    private RemoteRoster.Change update(List<RemotePlayer> remote, Set<UUID> local, int second) {
        return roster.update(remote, local, START.plusSeconds(second));
    }

    @Test
    void addsNewPlayersAndRemovesGoneOnes() {
        assertEquals(new RemoteRoster.Change(List.of(A, B), List.of()), update(List.of(A, B), Set.of(), 0));
        assertEquals(new RemoteRoster.Change(List.of(), List.of()), update(List.of(A, B), Set.of(), 5));
        assertEquals(new RemoteRoster.Change(List.of(), List.of(A.id())), update(List.of(B), Set.of(), 10));
        assertEquals(List.of(B), roster.shown());
    }

    @Test
    void neverShowsOrRemovesSomeoneOnlineHere() {
        assertEquals(List.of(), update(List.of(A), Set.of(A.id()), 0).added());
        assertEquals(List.of(), update(List.of(), Set.of(A.id()), 5).removed());
    }

    @Test
    void aPlayerLoggingInHereIsRemovedOnceAndStaysAwayDuringTheHold() {
        update(List.of(A), Set.of(), 0);
        assertTrue(roster.hold(A.id(), START.plusSeconds(60)));
        assertFalse(roster.hold(A.id(), START.plusSeconds(60)));
        assertEquals(new RemoteRoster.Change(List.of(), List.of()), update(List.of(A), Set.of(), 5));
        assertEquals(List.of(A), update(List.of(A), Set.of(), 60).added());
    }

    @Test
    void aChangedSkinReplacesTheEntry() {
        update(List.of(A), Set.of(), 0);
        RemotePlayer skinned = new RemotePlayer(A.id(), "A", "skin", "sig");
        assertEquals(new RemoteRoster.Change(List.of(skinned), List.of(A.id())), update(List.of(skinned), Set.of(), 5));
    }

    @Test
    void whoLeavesSoonAfterLoggingInIsShownAfterTheShortHold() {
        roster.hold(A.id(), START.plusSeconds(60));
        roster.hold(A.id(), START.plusSeconds(5));
        assertEquals(List.of(), update(List.of(A), Set.of(), 4).added());
        assertEquals(List.of(A), update(List.of(A), Set.of(), 5).added());
    }
}
