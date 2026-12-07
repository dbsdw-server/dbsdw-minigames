package be.dbsdw.minigames.watch;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/** The players held until review, kept in {@code holds.json} so a restart or a rejoin changes nothing. */
public final class Holds {
    private final Map<UUID, Hold> holds = new ConcurrentHashMap<>();
    private final Path file;
    private final Logger log;

    public Holds(Path file, Logger log) {
        this.file = file;
        this.log = log;
        load();
    }

    public Hold get(UUID id) {
        return holds.get(id);
    }

    public boolean held(UUID id) {
        return holds.containsKey(id);
    }

    public Collection<Hold> all() {
        return List.copyOf(holds.values());
    }

    /** Adds or widens a hold (a second case adds its kinds); returns the hold now in force. */
    public Hold put(Hold hold) {
        Hold merged = holds.merge(hold.id(), hold, (old, add) -> {
            java.util.Set<HoldKind> kinds = java.util.EnumSet.noneOf(HoldKind.class);
            kinds.addAll(old.kinds());
            kinds.addAll(add.kinds());
            return new Hold(old.id(), add.name(), old.caseId(), kinds, old.trip() || add.trip(), old.since());
        });
        save();
        return merged;
    }

    public Hold remove(UUID id) {
        Hold removed = holds.remove(id);
        if (removed != null) {
            save();
        }
        return removed;
    }

    private void load() {
        if (!Files.exists(file)) {
            return;
        }
        try {
            JsonElement root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
            for (JsonElement e : root.getAsJsonArray()) {
                Hold h = Hold.fromJson(e.getAsJsonObject());
                holds.put(h.id(), h);
            }
        } catch (IOException | RuntimeException e) {
            log.log(Level.WARNING, "Cannot read " + file.getFileName() + "; starting without holds", e);
        }
    }

    private synchronized void save() {
        JsonArray out = new JsonArray();
        holds.values().forEach(h -> out.add(h.toJson()));
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, out.toString(), StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            log.log(Level.WARNING, "Cannot write " + file.getFileName(), e);
        }
    }
}
