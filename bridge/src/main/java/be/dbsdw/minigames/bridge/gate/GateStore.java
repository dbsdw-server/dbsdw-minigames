package be.dbsdw.minigames.bridge.gate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.logging.Logger;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * The gate's state on disk, so a restart of survival changes nothing. Written as a whole new file moved into place;
 * the file is tiny and changes rarely, so it is written on the calling thread.
 */
public final class GateStore {
    /** The state and whether the {@code open-commands} have run. */
    public record Saved(GateState state, boolean openCommandsDone) {}

    private final Path file;
    private final Logger log;

    public GateStore(Path file, Logger log) {
        this.file = file;
        this.log = log;
    }

    /**
     * The saved state. Without a file (or with a broken one, which is renamed to {@code .broken} and logged) the
     * gate starts CLOSED when the event is on and OPEN when it is off.
     */
    public Saved load(boolean eventEnabled) {
        Saved fresh = new Saved(eventEnabled ? GateState.CLOSED : GateState.OPEN, false);
        if (!Files.exists(file)) {
            return fresh;
        }
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString(Files.readString(file, StandardCharsets.UTF_8));
            String state = yaml.getString("state");
            if (state == null) {
                throw new IllegalArgumentException("no state");
            }
            return new Saved(GateState.valueOf(state), yaml.getBoolean("open-commands-done", false));
        } catch (IOException | InvalidConfigurationException | RuntimeException e) {
            Path broken = file.resolveSibling(file.getFileName() + ".broken");
            try {
                Files.move(file, broken, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException moveFailed) {
                log.severe("[gate] " + file.getFileName() + " could not be renamed: " + moveFailed.getMessage());
            }
            log.severe("[gate] " + file.getFileName() + " is unreadable (" + e.getMessage() + "); kept as "
                    + broken.getFileName() + ", the gate starts as " + fresh.state());
            return fresh;
        }
    }

    /** Writes the state; false (and logged) when the disk refuses. */
    public boolean save(Saved saved) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("state", saved.state().name());
        yaml.set("open-commands-done", saved.openCommandsDone());
        try {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temp, yaml.saveToString(), StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException e) {
            log.severe("[gate] could not save " + file.getFileName() + ": " + e.getMessage());
            return false;
        }
    }
}
