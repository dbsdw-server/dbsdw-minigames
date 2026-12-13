package be.dbsdw.minigames.pulse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Finished sessions that could not be sent yet (the decider was down), one JSON object per line, oldest dropped
 * first above {@code max}. Running sessions are never queued: their next upload carries everything again.
 */
final class Outbox {
    private final Path file;
    private final int max;

    Outbox(Path file, int max) {
        this.file = file;
        this.max = Math.max(1, max);
    }

    synchronized void add(String json) throws IOException {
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

    /** Removes and returns up to {@code n} of the oldest entries. */
    synchronized List<String> take(int n) throws IOException {
        List<String> lines = read();
        if (lines.isEmpty()) {
            return lines;
        }
        int k = Math.min(n, lines.size());
        List<String> out = new ArrayList<>(lines.subList(0, k));
        write(new ArrayList<>(lines.subList(k, lines.size())));
        return out;
    }

    synchronized int size() throws IOException {
        return read().size();
    }

    private List<String> read() throws IOException {
        List<String> lines = new ArrayList<>();
        if (Files.exists(file)) {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (!line.isBlank()) {
                    lines.add(line);
                }
            }
        }
        return lines;
    }

    private void write(List<String> lines) throws IOException {
        Path parent = file.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path tmp = Files.createTempFile(parent, "outbox", ".tmp");
        Files.write(tmp, lines, StandardCharsets.UTF_8);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
