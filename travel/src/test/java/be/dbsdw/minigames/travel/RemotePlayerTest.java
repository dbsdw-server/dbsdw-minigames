package be.dbsdw.minigames.travel;

import static be.dbsdw.minigames.travel.Fixtures.STEVE;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class RemotePlayerTest {
    @Test
    void roundTripWithAndWithoutSkin() {
        List<RemotePlayer> players = List.of(new RemotePlayer(STEVE, "Steve", "c2tpbg==", "c2ln"),
                new RemotePlayer(Fixtures.offlineUuid(".Bedrock"), ".Bedrock", "", ""));
        assertEquals(players, RemotePlayer.decode(RemotePlayer.encode(players)));
    }

    @Test
    void skipsLinesThatDoNotParse() {
        String text = "nonsense\nnot-a-uuid\tSteve\t\t\n" + STEVE + "\t\t\t\n" + STEVE + "\tNameThatIsFarTooLong\t\t\n"
                + STEVE + "\tSteve\t\t\n";
        assertEquals(List.of(new RemotePlayer(STEVE, "Steve", "", "")), RemotePlayer.decode(text));
        assertEquals(List.of(), RemotePlayer.decode(""));
    }
}
