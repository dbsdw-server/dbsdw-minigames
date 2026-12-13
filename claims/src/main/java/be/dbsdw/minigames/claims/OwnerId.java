package be.dbsdw.minigames.claims;

import java.util.Objects;
import java.util.UUID;

/**
 * Who owns a claim and carries a claim status: a BetterTeams team ({@code team:<team uuid>}) or a player without a
 * team ({@code player:<uuid>}). Team ids are the team's UUID, never its name, so renames change nothing.
 */
public record OwnerId(String id) {
    public OwnerId {
        Objects.requireNonNull(id, "id");
        if (!id.startsWith("team:") && !id.startsWith("player:")) {
            throw new IllegalArgumentException("bad owner id: " + id);
        }
        UUID.fromString(id.substring(id.indexOf(':') + 1));
    }

    public static OwnerId team(UUID team) {
        return new OwnerId("team:" + team);
    }

    public static OwnerId player(UUID player) {
        return new OwnerId("player:" + player);
    }

    public static OwnerId parse(String id) {
        return new OwnerId(id);
    }

    public boolean isTeam() {
        return id.startsWith("team:");
    }

    public UUID uuid() {
        return UUID.fromString(id.substring(id.indexOf(':') + 1));
    }

    @Override
    public String toString() {
        return id;
    }
}
