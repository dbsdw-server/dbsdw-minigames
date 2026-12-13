package be.dbsdw.minigames.travel;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

class PayoutSignatureTest {
    private final byte[] secret = new byte[32];
    private final PayoutSignature sig = new PayoutSignature(secret);

    @Test
    void roundTrip() {
        String s = sig.sign("POST", "/payouts/confirm", 1000, "1\n2");
        assertTrue(sig.verify("POST", "/payouts/confirm", 1000, "1\n2", s, 1030));
    }

    @Test
    void tamperedBodyFails() {
        String s = sig.sign("POST", "/payouts/confirm", 1000, "1\n2");
        assertFalse(sig.verify("POST", "/payouts/confirm", 1000, "1\n3", s, 1000));
    }

    @Test
    void oldTimeFails() {
        String s = sig.sign("GET", "/payouts", 1000, "");
        assertFalse(sig.verify("GET", "/payouts", 1000, "", s, 1061));
        assertTrue(sig.verify("GET", "/payouts", 1000, "", s, 1060));
    }

    @Test
    void otherSecretFails() {
        byte[] other = Arrays.copyOf(secret, 32);
        other[0] = 1;
        String s = new PayoutSignature(other).sign("GET", "/payouts", 1000, "");
        assertFalse(sig.verify("GET", "/payouts", 1000, "", s, 1000));
        assertFalse(sig.verify("GET", "/payouts", 1000, "", null, 1000));
    }
}
