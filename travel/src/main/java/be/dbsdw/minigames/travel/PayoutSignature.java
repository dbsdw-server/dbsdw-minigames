package be.dbsdw.minigames.travel;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signs and checks the payout requests between survival's bridge and the minigame server, with the
 * shared ticket secret: HMAC-SHA256 over method, path, time and body. A request more than 60 s old or
 * early is refused, so a captured one cannot be replayed later.
 */
public final class PayoutSignature {
    public static final String TIME_HEADER = "X-Dbsdw-Time";
    public static final String SIGNATURE_HEADER = "X-Dbsdw-Signature";
    static final long MAX_SKEW_SECONDS = 60;

    private final SecretKeySpec key;

    public PayoutSignature(byte[] secret) {
        this.key = new SecretKeySpec(secret.clone(), "HmacSHA256");
    }

    public String sign(String method, String path, long epochSeconds, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            byte[] raw = mac.doFinal((method + "\n" + path + "\n" + epochSeconds + "\n" + body)
                    .getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    public boolean verify(String method, String path, long epochSeconds, String body, String signature,
                          long nowSeconds) {
        if (signature == null || Math.abs(nowSeconds - epochSeconds) > MAX_SKEW_SECONDS) {
            return false;
        }
        byte[] expected = sign(method, path, epochSeconds, body).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, signature.getBytes(StandardCharsets.UTF_8));
    }
}
