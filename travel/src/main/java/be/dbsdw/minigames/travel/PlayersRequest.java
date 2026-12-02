package be.dbsdw.minigames.travel;

import java.time.Duration;
import java.time.Instant;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The signed query string of the minigame server's {@code /players}: its HTTP port is public and who is
 * online is not, so only a server with the shared ticket secret may ask.
 */
public final class PlayersRequest {
    private static final Duration WINDOW = Duration.ofSeconds(30);
    private static final Pattern QUERY = Pattern.compile("t=(\\d{1,12})&sig=([0-9a-f]{64})");

    private PlayersRequest() {}

    public static String query(TicketSigner signer, Instant now) {
        long time = now.getEpochSecond();
        return "t=" + time + "&sig=" + signer.signText(text(time));
    }

    /** Whether {@code query} (null for none) was signed with this secret less than 30 s from {@code now}. */
    public static boolean valid(TicketSigner signer, String query, Instant now) {
        Matcher m = QUERY.matcher(query == null ? "" : query);
        if (!m.matches()) {
            return false;
        }
        long time = Long.parseLong(m.group(1));
        return Math.abs(now.getEpochSecond() - time) <= WINDOW.toSeconds()
                && signer.verifyText(text(time), m.group(2));
    }

    private static String text(long time) {
        return "players:" + time;
    }
}
