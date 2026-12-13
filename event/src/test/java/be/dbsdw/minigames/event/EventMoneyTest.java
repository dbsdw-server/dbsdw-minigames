package be.dbsdw.minigames.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EventMoneyTest {
    private static final UUID A1 = new UUID(1, 1);
    private static final UUID A2 = new UUID(1, 2);
    private static final UUID B1 = new UUID(2, 1);
    private static final UUID B2 = new UUID(2, 2);
    private static final List<List<UUID>> TEAMS = List.of(List.of(A1, A2), List.of(B1, B2));
    private static final Set<UUID> ALL = Set.of(A1, A2, B1, B2);
    private final EventMoney money = new EventMoney(1000, 400, 700);

    @Test
    void winnersGetTheWinAmountAndLosersTheLossAmount() {
        assertEquals(Map.of(A1, 1000L, A2, 1000L, B1, 400L, B2, 400L),
                money.amounts(TEAMS, ALL, OptionalInt.of(0), 300, false));
        assertEquals(Map.of(A1, 400L, A2, 400L, B1, 1000L, B2, 1000L),
                money.amounts(TEAMS, ALL, OptionalInt.of(1), 300, false));
    }

    @Test
    void aDrawPaysEveryoneTheDrawAmount() {
        assertEquals(Map.of(A1, 700L, A2, 700L, B1, 700L, B2, 700L),
                money.amounts(TEAMS, ALL, OptionalInt.empty(), 600, false));
    }

    @Test
    void nobodyIsPaidForAShortMatchOrAnAbort() {
        assertEquals(Map.of(), money.amounts(TEAMS, ALL, OptionalInt.of(0), 59, false));
        assertEquals(Map.of(A1, 1000L, A2, 1000L, B1, 400L, B2, 400L),
                money.amounts(TEAMS, ALL, OptionalInt.of(0), 60, false));
        assertEquals(Map.of(), money.amounts(TEAMS, ALL, OptionalInt.of(0), 600, true));
        assertEquals(Map.of(), money.amounts(TEAMS, ALL, OptionalInt.empty(), 600, true));
    }

    @Test
    void aPlayerWhoLeftEarlierGetsNothing() {
        assertEquals(Map.of(A1, 1000L, B1, 400L),
                money.amounts(TEAMS, Set.of(A1, B1), OptionalInt.of(0), 300, false));
        assertEquals(Map.of(), money.amounts(TEAMS, Set.of(), OptionalInt.of(0), 300, false));
    }

    @Test
    void anAmountOfZeroIsLeftOutAndABadWinnerPaysNobody() {
        assertEquals(Map.of(A1, 1000L, A2, 1000L),
                new EventMoney(1000, 0, 0).amounts(TEAMS, ALL, OptionalInt.of(0), 300, false));
        assertEquals(Map.of(), money.amounts(TEAMS, ALL, OptionalInt.of(5), 300, false));
        assertThrows(IllegalArgumentException.class, () -> new EventMoney(-1, 0, 0));
    }

    @Test
    void theTeamOrderIsKept() {
        assertEquals(List.of(A1, A2, B1, B2),
                List.copyOf(money.amounts(TEAMS, ALL, OptionalInt.of(1), 300, false).keySet()));
    }
}
