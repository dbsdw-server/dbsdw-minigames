package be.dbsdw.minigames.travel;

import static be.dbsdw.minigames.travel.Fixtures.SECRET_A;
import static be.dbsdw.minigames.travel.Fixtures.SECRET_B;
import static be.dbsdw.minigames.travel.Fixtures.START;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PlayersRequestTest {
    private final TicketSigner signer = new TicketSigner(SECRET_A);

    @Test
    void acceptsItsOwnQueryWithinHalfAMinute() {
        String query = PlayersRequest.query(signer, START);
        assertTrue(PlayersRequest.valid(signer, query, START.plusSeconds(30)));
        assertTrue(PlayersRequest.valid(signer, query, START.minusSeconds(30)));
        assertFalse(PlayersRequest.valid(signer, query, START.plusSeconds(31)));
        assertFalse(PlayersRequest.valid(signer, query, START.minusSeconds(31)));
    }

    @Test
    void refusesOtherSecretsAndGarbage() {
        assertFalse(PlayersRequest.valid(signer, PlayersRequest.query(new TicketSigner(SECRET_B), START), START));
        String query = PlayersRequest.query(signer, START);
        assertFalse(PlayersRequest.valid(signer, query.replace("t=1", "t=2"), START));
        for (String bad : new String[] {null, "", "t=1", "t=x&sig=00", "t=99999999999999999999&sig=00",
                "t=" + START.getEpochSecond() + "&sig=zz", query + "&x=1"}) {
            assertFalse(PlayersRequest.valid(signer, bad, START), String.valueOf(bad));
        }
    }
}
