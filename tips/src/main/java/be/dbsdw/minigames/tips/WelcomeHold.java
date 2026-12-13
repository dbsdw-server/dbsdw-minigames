package be.dbsdw.minigames.tips;

import java.util.Locale;

/**
 * Whether one player's Welcome has to wait: while survival is not open ({@code %dbsdwbridge_gate%} from DbsdwBridge is
 * {@code closed} or {@code event}) players are on their way to the opening event, so the Welcome is kept, not marked
 * as seen, until it opens. Any other value (open, no bridge, no PlaceholderAPI) holds nothing. Used on the player's
 * thread only.
 */
final class WelcomeHold {
    private boolean waiting;

    static boolean closed(String gate) {
        if (gate == null) {
            return false;
        }
        String value = gate.strip().toLowerCase(Locale.ROOT);
        return value.equals("closed") || value.equals("event");
    }

    /** The player logged in: true to show the Welcome now; while survival is not open it waits. */
    boolean login(boolean seen, String gate) {
        waiting = !seen && closed(gate);
        return !seen && !waiting;
    }

    /** A later look at a waiting player: true (once) when survival is open and {@code ready} says it is a good moment. */
    boolean check(boolean seen, boolean ready, String gate) {
        if (seen) {
            waiting = false;
        }
        if (!waiting || !ready || closed(gate)) {
            return false;
        }
        waiting = false;
        return true;
    }

    boolean waiting() {
        return waiting;
    }
}
