package be.dbsdw.minigames.travel;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Who is online on survival, sent with every poll as the body of {@code POST /event/presence}: one UUID per line.
 * The minigame server counts queued players who are on survival, so a report older than a few seconds must be
 * treated as nobody.
 */
public record EventPresence(List<UUID> online) {
    public EventPresence {
        online = List.copyOf(online);
    }

    public String encode() {
        StringBuilder out = new StringBuilder();
        online.forEach(id -> out.append(id).append('\n'));
        return out.toString();
    }

    /** The players in {@code text}; lines that do not parse are skipped. */
    public static EventPresence decode(String text) {
        List<UUID> online = new ArrayList<>();
        for (String row : text.split("\n")) {
            try {
                online.add(UUID.fromString(row.strip()));
            } catch (IllegalArgumentException e) {
                // skip the line
            }
        }
        return new EventPresence(online);
    }
}
