package be.dbsdw.minigames.watch;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Checkpoints waiting for the decider, one JSON document per line, at most {@code max} lines (the oldest go
 * first). Used only from the async scheduler, but synchronized in case two retries overlap.
 */
public final class DiskQueue {
    private final Path file;
    private final int max;

    public DiskQueue(Path file, int max) {
        this.file = file;
        this.max = Math.max(1, max);
    }

    public synchronized void add(String json) throws IOException {
        if (json.indexOf('\n') >= 0) {
            throw new IllegalArgumentException("one line per entry");
        }
        List<String> lines = read();
        lines.add(json);
        while (lines.size() > max) {
            lines.removeFirst();
        }
        write(lines);
    }

    /** Adds several entries with one write, keeping at most {@code max} (the oldest go first). */
    public synchronized void addAll(List<String> entries) throws IOException {
        for (String json : entries) {
            if (json.indexOf('\n') >= 0) {
                throw new IllegalArgumentException("one line per entry");
            }
        }
        List<String> lines = read();
        lines.addAll(entries);
        while (lines.size() > max) {
            lines.removeFirst();
        }
        write(lines);
    }

    /** Removes and returns everything queued. */
    public synchronized List<String> drain() throws IOException {
        List<String> lines = read();
        if (!lines.isEmpty()) {
            write(List.of());
        }
        return lines;
    }

    public synchronized int size() throws IOException {
        return read().size();
    }

    private List<String> read() throws IOException {
        if (!Files.exists(file)) {
            return new ArrayList<>();
        }
        List<String> lines = new ArrayList<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (!line.isBlank()) {
                lines.add(line);
            }
        }
        return lines;
    }

    private void write(List<String> lines) throws IOException {
        Path parent = file.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path tmp = Files.createTempFile(parent, "queue", ".tmp");
        Files.write(tmp, lines, StandardCharsets.UTF_8);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
