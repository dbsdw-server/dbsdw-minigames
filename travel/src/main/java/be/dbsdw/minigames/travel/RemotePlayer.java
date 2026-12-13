package be.dbsdw.minigames.travel;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A player on the minigame server, as the survival server shows them in its TAB list. Sent as text, one
 * player per line, fields separated by tabs.
 *
 * @param skin          value of the profile's {@code textures} property, empty for none
 * @param skinSignature its signature, empty for none
 */
public record RemotePlayer(UUID id, String name, String skin, String skinSignature) {
    /** The client refuses longer names. */
    private static final int MAX_NAME = 16;

    public RemotePlayer {
        if (name.isEmpty() || name.length() > MAX_NAME) {
            throw new IllegalArgumentException("bad player name: " + name);
        }
        for (String field : List.of(name, skin, skinSignature)) {
            if (field.indexOf('\t') >= 0 || field.indexOf('\n') >= 0) {
                throw new IllegalArgumentException("tab or newline in player " + id);
            }
        }
    }

    /** One line per player: uuid, name, skin, skin signature. */
    public static String encode(List<RemotePlayer> players) {
        StringBuilder out = new StringBuilder();
        for (RemotePlayer p : players) {
            out.append(p.id).append('\t').append(p.name).append('\t').append(p.skin).append('\t')
                    .append(p.skinSignature).append('\n');
        }
        return out.toString();
    }

    /** The players in {@code text}; lines that do not parse are skipped. */
    public static List<RemotePlayer> decode(String text) {
        List<RemotePlayer> players = new ArrayList<>();
        for (String line : text.split("\n")) {
            String[] f = line.split("\t", -1);
            if (f.length != 4) {
                continue;
            }
            try {
                players.add(new RemotePlayer(UUID.fromString(f[0]), f[1], f[2], f[3]));
            } catch (IllegalArgumentException e) {
                // skip the line
            }
        }
        return players;
    }
}
