package be.dbsdw.minigames.claims;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CombatBookTest {
    static final long S = 1000;
    final OwnerId a = OwnerId.team(UUID.randomUUID());
    final OwnerId b = OwnerId.team(UUID.randomUUID());
    final OwnerId c = OwnerId.player(UUID.randomUUID());
    final CombatBook book = new CombatBook(30 * S);

    @Test
    void claimedCantHitFirst() {
        assertFalse(book.mayHit(a, Status.CLAIMED, b, 0));
        assertFalse(book.mayHit(a, Status.UNCLAIMING, b, 0));
    }

    @Test
    void unclaimedAlwaysMayHit() {
        assertTrue(book.mayHit(b, Status.UNCLAIMED, a, 0));
    }

    @Test
    void claimedMayHitBackWithin30s() {
        book.hit(b, a, 0);
        assertTrue(book.mayHit(a, Status.CLAIMED, b, 29 * S));
        assertFalse(book.mayHit(a, Status.CLAIMED, b, 31 * S));
        assertFalse(book.mayHit(a, Status.CLAIMED, c, 1 * S));
    }

    @Test
    void combatOnlyWhenBothHit() {
        book.hit(b, a, 0);
        assertFalse(book.inCombat(a, b, 1 * S));
        assertFalse(book.anyCombat(a, 1 * S));
        book.hit(a, b, 2 * S);
        assertTrue(book.inCombat(a, b, 3 * S));
        assertTrue(book.inCombat(b, a, 3 * S));
        assertEquals(Set.of(b), book.enemiesOf(a, 3 * S));
    }

    @Test
    void combatLasts30sAfterLastHit() {
        book.hit(b, a, 0);
        book.hit(a, b, 1 * S);
        book.hit(b, a, 20 * S);
        assertTrue(book.inCombat(a, b, 49 * S));
        assertTrue(book.mayHit(a, Status.CLAIMED, b, 49 * S));
        assertFalse(book.inCombat(a, b, 50 * S));
        assertEquals(30 * S, book.combatLeft(a, 20 * S));
    }

    @Test
    void claimedKeepsHittingDuringCombat() {
        book.hit(b, a, 0);
        book.hit(a, b, 1 * S);
        // b stopped hitting; a's own hits keep the fight going
        book.hit(a, b, 25 * S);
        assertTrue(book.mayHit(a, Status.CLAIMED, b, 50 * S));
    }

    @Test
    void lateHitBackStartsNoCombat() {
        book.hit(b, a, 0);
        book.hit(a, b, 31 * S); // would be cancelled by the listener; the book still must not open a fight
        assertFalse(book.inCombat(a, b, 32 * S));
    }

    @Test
    void deathEndsCombat() {
        book.hit(b, a, 0);
        book.hit(a, b, 1 * S);
        book.died(a);
        assertFalse(book.inCombat(a, b, 2 * S));
        assertFalse(book.mayHit(a, Status.CLAIMED, b, 2 * S));
    }

    @Test
    void freshBookHasNoCombat() {
        assertFalse(new CombatBook(30 * S).anyCombat(a, 0));
    }

    @Test
    void sameOwnerIgnored() {
        book.hit(a, a, 0);
        assertFalse(book.anyCombat(a, 0));
    }

    @Test
    void clearForStaff() {
        book.hit(b, a, 0);
        book.hit(a, b, 1 * S);
        book.clear(a);
        assertFalse(book.anyCombat(b, 2 * S));
    }
}
