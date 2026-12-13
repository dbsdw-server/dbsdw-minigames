package be.dbsdw.minigames.watch;

import com.viaversion.viaversion.api.Via;
import java.util.UUID;

/** Reads a player's client protocol from ViaVersion. Only loaded when ViaVersion is enabled. */
final class ViaProtocol {
    private ViaProtocol() {
    }

    static int of(UUID player) {
        return Via.getAPI().getPlayerProtocolVersion(player).getVersion();
    }
}
