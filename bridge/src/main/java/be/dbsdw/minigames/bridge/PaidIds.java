package be.dbsdw.minigames.bridge;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Payout ids survival has paid but the minigame server has not confirmed yet, kept on disk so a
 * restart between paying and confirming never pays twice. One id per line.
 */
final class PaidIds {
    private final Path file;
    private final Set<Long> ids = new HashSet<>();

    PaidIds(Path file) throws IOException {
        this.file = file;
        if (Files.exists(file)) {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                try {
                    ids.add(Long.parseLong(line.strip()));
                } catch (NumberFormatException e) {
                    // skip the line
                }
            }
        }
    }

    synchronized boolean contains(long id) {
        return ids.contains(id);
    }

    /** Remembers ids, on disk before returning. */
    synchronized void addAll(Collection<Long> paid) throws IOException {
        if (paid.isEmpty()) {
            return;
        }
        Files.createDirectories(file.toAbsolutePath().getParent());
        String text = paid.stream().map(String::valueOf).collect(Collectors.joining("\n", "", "\n"));
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.APPEND)) {
            channel.write(ByteBuffer.wrap(text.getBytes(StandardCharsets.UTF_8)));
            channel.force(true);
        }
        ids.addAll(paid);
    }

    /** Drops ids the minigame server confirmed. */
    synchronized void forget(Collection<Long> confirmed) throws IOException {
        if (!ids.removeAll(confirmed)) {
            return;
        }
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        String text = ids.stream().map(String::valueOf).collect(Collectors.joining("\n", "", ids.isEmpty() ? "" : "\n"));
        Files.writeString(tmp, text, StandardCharsets.UTF_8);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
