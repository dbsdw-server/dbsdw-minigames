package be.dbsdw.minigames.event;

import be.dbsdw.minigames.event.rules.EventState;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.logging.Logger;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * {@code event.yml}: the event's state on disk. The text is made on the calling thread (so it is one consistent
 * state), written on the executor in the order it was asked, as a whole new file moved into place, so a crash never
 * leaves half a file.
 */
public final class EventStore {
    private final Path file;
    private final Executor io;
    private final Logger log;
    private final Object writing = new Object();

    /** @param io runs the writes; give it one thread so they stay in order */
    public EventStore(Path file, Executor io, Logger log) {
        this.file = file;
        this.io = io;
        this.log = log;
    }

    /**
     * The saved state. Nothing when there is no file. A file that cannot be read is renamed to
     * {@code <name>.broken}, logged as SEVERE, and the event starts fresh.
     */
    public Optional<EventState> load() {
        if (!Files.exists(file)) {
            return Optional.empty();
        }
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString(Files.readString(file, StandardCharsets.UTF_8));
            return Optional.of(EventState.load(yaml.getValues(false)));
        } catch (IOException | InvalidConfigurationException | RuntimeException e) {
            Path broken = file.resolveSibling(file.getFileName() + ".broken");
            try {
                Files.move(file, broken, StandardCopyOption.REPLACE_EXISTING);
                log.severe("[event] " + file.getFileName() + " is unreadable (" + e.getMessage()
                        + "); kept as " + broken.getFileName() + ", the event starts fresh and the queue is empty");
            } catch (IOException moveFailed) {
                log.severe("[event] " + file.getFileName() + " is unreadable (" + e.getMessage()
                        + ") and could not be renamed (" + moveFailed.getMessage() + "); the event starts fresh");
            }
            return Optional.empty();
        }
    }

    /** Saves the state as it is now; the file is written later, off the calling thread. */
    public void save(EventState state) {
        String text = render(state);
        try {
            io.execute(() -> write(text));
        } catch (RejectedExecutionException e) {
            write(text);
        }
    }

    /** Saves at once on the calling thread (on disable, after the executor has finished its writes). */
    public void saveNow(EventState state) {
        write(render(state));
    }

    private static String render(EventState state) {
        YamlConfiguration yaml = new YamlConfiguration();
        for (Map.Entry<String, Object> entry : state.save().entrySet()) {
            yaml.set(entry.getKey(), entry.getValue());
        }
        return yaml.saveToString();
    }

    private void write(String text) {
        synchronized (writing) {
            try {
                Path parent = file.toAbsolutePath().getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                Path temp = file.resolveSibling(file.getFileName() + ".tmp");
                Files.writeString(temp, text, StandardCharsets.UTF_8);
                try {
                    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException e) {
                log.severe("[event] could not save " + file.getFileName() + ": " + e.getMessage());
            }
        }
    }
}
