package be.dbsdw.minigames.travel;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** The text of the payout endpoints: one {@code id<TAB>uuid<TAB>name<TAB>amount} per line, or one id per line. */
public final class PayoutLines {
    /** Money a player is owed for a minigame match. */
    public record Line(long id, UUID player, String name, long amount) {
    }

    private PayoutLines() {}

    public static String encode(List<Line> lines) {
        StringBuilder out = new StringBuilder();
        for (Line l : lines) {
            out.append(l.id()).append('\t').append(l.player()).append('\t')
                    .append(l.name().replace('\t', ' ').replace('\n', ' ')).append('\t').append(l.amount()).append('\n');
        }
        return out.toString();
    }

    /** The lines of {@code text}; lines that do not parse are skipped. */
    public static List<Line> decode(String text) {
        List<Line> out = new ArrayList<>();
        for (String row : text.split("\n")) {
            String[] f = row.split("\t");
            if (f.length != 4) {
                continue;
            }
            try {
                long amount = Long.parseLong(f[3].strip());
                if (amount > 0) {
                    out.add(new Line(Long.parseLong(f[0]), UUID.fromString(f[1]), f[2], amount));
                }
            } catch (IllegalArgumentException e) {
                // skip the line
            }
        }
        return out;
    }

    public static String encodeIds(Collection<Long> ids) {
        StringBuilder out = new StringBuilder();
        ids.forEach(id -> out.append(id).append('\n'));
        return out.toString();
    }

    public static List<Long> decodeIds(String text) {
        List<Long> out = new ArrayList<>();
        for (String row : text.split("\n")) {
            try {
                out.add(Long.parseLong(row.strip()));
            } catch (NumberFormatException e) {
                // skip the line
            }
        }
        return out;
    }
}
