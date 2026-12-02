package be.dbsdw.minigames.travel;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * What the minigame server tells survival about the opening event, as the body of {@code GET /event}: one
 * header line of tab-separated fields, then one queued player's UUID per line in queue order.
 *
 * @param phase     the event's phase, e.g. {@code WAITING}; a plain word without tabs or line breaks
 * @param nextStart when the next match starts, or null when none is planned
 * @param willStart whether the next round will really start (enough players count), so survival moves the queue
 * @param opened    whether survival may open (the first match is over)
 * @param counting  queued players who count now (online on either server)
 * @param needed    players a big match needs
 * @param queue     queued players, in order
 */
public record EventStatus(String phase, Instant nextStart, boolean willStart, boolean opened, int counting,
        int needed, List<UUID> queue) {
    public EventStatus {
        if (phase.isEmpty() || phase.contains("\t") || phase.contains("\n") || phase.contains("\r")) {
            throw new IllegalArgumentException("bad phase: " + phase);
        }
        queue = List.copyOf(queue);
    }

    public String encode() {
        StringBuilder out = new StringBuilder();
        out.append(phase).append('\t').append(nextStart == null ? "" : nextStart.toString()).append('\t')
                .append(willStart).append('\t').append(opened).append('\t').append(counting).append('\t')
                .append(needed).append('\n');
        queue.forEach(id -> out.append(id).append('\n'));
        return out.toString();
    }

    /** The status in {@code text}, or nothing when the header does not parse; bad queue lines are skipped. */
    public static Optional<EventStatus> decode(String text) {
        String[] lines = text.split("\n", -1); // -1: "\n" alone still has a (blank) header
        String[] f = lines[0].split("\t", -1);
        if (f.length != 6) {
            return Optional.empty();
        }
        List<UUID> queue = new ArrayList<>();
        for (int i = 1; i < lines.length; i++) {
            try {
                queue.add(UUID.fromString(lines[i].strip()));
            } catch (IllegalArgumentException e) {
                // skip the line
            }
        }
        try {
            return Optional.of(new EventStatus(f[0], f[1].isEmpty() ? null : Instant.parse(f[1]), flag(f[2]),
                    flag(f[3]), Integer.parseInt(f[4]), Integer.parseInt(f[5]), queue));
        } catch (IllegalArgumentException | DateTimeParseException e) {
            return Optional.empty();
        }
    }

    private static boolean flag(String text) {
        return switch (text) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new IllegalArgumentException("not a flag: " + text);
        };
    }
}
