package be.dbsdw.minigames.lang;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** The explicit {@code /language} choices, one {@code uuid=code} line each, written atomically. Thread-safe. */
public final class ChoiceStore {
    private final Path file;
    private final Map<UUID, Lang> choices = new HashMap<>();

    public ChoiceStore(Path file) {
        this.file = file;
        load();
    }

    public synchronized Optional<Lang> get(UUID id) {
        return Optional.ofNullable(choices.get(id));
    }

    public synchronized void set(UUID id, Lang lang) {
        if (choices.put(id, lang) != lang) {
            save();
        }
    }

    public synchronized void clear(UUID id) {
        if (choices.remove(id) != null) {
            save();
        }
    }

    private void load() {
        List<String> lines;
        try {
            if (!Files.exists(file)) {
                return;
            }
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            return; // unreadable or not text: start empty, the next save rewrites it
        }
        for (String line : lines) {
            int eq = line.indexOf('=');
            if (eq < 0) {
                continue;
            }
            try {
                UUID id = UUID.fromString(line.substring(0, eq).strip());
                Lang.parse(line.substring(eq + 1)).ifPresent(lang -> choices.put(id, lang));
            } catch (IllegalArgumentException ignored) {
                // a line that is not a uuid
            }
        }
    }

    private void save() {
        StringBuilder out = new StringBuilder();
        choices.forEach((id, lang) -> out.append(id).append('=').append(lang.code()).append('\n'));
        try {
            Path parent = file.toAbsolutePath().getParent();
            Files.createDirectories(parent);
            Path tmp = Files.createTempFile(parent, "choices", ".tmp");
            Files.writeString(tmp, out, StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot save the language choices to " + file, e);
        }
    }
}
