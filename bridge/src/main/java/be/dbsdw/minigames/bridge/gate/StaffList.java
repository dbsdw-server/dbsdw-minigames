package be.dbsdw.minigames.bridge.gate;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Names and UUIDs from the config who get in while the gate is CLOSED. Permissions are not known yet when a
 * player is refused (the connection is still being configured), so staff are the op list plus this list.
 */
public final class StaffList {
    private final Set<UUID> ids = new HashSet<>();
    private final Set<String> names = new HashSet<>();

    /** Each entry is a UUID or a player name (case ignored); blank entries are skipped. */
    public StaffList(List<String> entries) {
        for (String entry : entries) {
            String text = entry.strip();
            if (text.isEmpty()) {
                continue;
            }
            try {
                ids.add(UUID.fromString(text));
            } catch (IllegalArgumentException e) {
                names.add(text.toLowerCase(Locale.ROOT));
            }
        }
    }

    public boolean matches(UUID id, String name) {
        return ids.contains(id) || names.contains(name.toLowerCase(Locale.ROOT));
    }
}
