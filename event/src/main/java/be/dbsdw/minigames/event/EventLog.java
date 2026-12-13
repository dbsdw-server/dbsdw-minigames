package be.dbsdw.minigames.event;

import be.dbsdw.minigames.core.api.MatchEnd;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * A time-coded log of the event's matches, to line up with a ReplayMod recording afterwards. One file per match,
 * {@code recordings/<start time>-<n>-<mode>.jsonl}, one JSON object per line: {@code t} (epoch milliseconds, UTC),
 * {@code time} (the same as ISO text), {@code tick} (the match's own tick), {@code type} and the event's fields.
 * It only exists for matches started by the event plugin, so nothing is written outside the event.
 */
final class EventLog {
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
            .withZone(ZoneId.of("UTC"));

    private final Path dir;
    private final Executor io;
    private final Logger log;
    private int count;

    EventLog(Path dir, Executor io, Logger log) {
        this.dir = dir;
        this.io = io;
        this.log = log;
    }

    /** The end callback for a match about to start: it writes the match's file and then tells {@code inner}. */
    MatchEnd forMatch(String modeKey, MatchEnd inner) {
        return new Recording(modeKey, inner);
    }

    /** One JSON line from the fields; strings are escaped, numbers and booleans stay as they are. */
    static String line(long epochMillis, long tick, String type, Map<String, Object> fields) {
        StringBuilder out = new StringBuilder(160);
        out.append("{\"t\":").append(epochMillis)
                .append(",\"time\":\"").append(Instant.ofEpochMilli(epochMillis)).append('"')
                .append(",\"tick\":").append(tick)
                .append(",\"type\":");
        quote(out, type);
        for (Map.Entry<String, Object> field : fields.entrySet()) {
            out.append(',');
            quote(out, field.getKey());
            out.append(':');
            value(out, field.getValue());
        }
        return out.append('}').toString();
    }

    /** Numbers and booleans as they are, lists as arrays (nested), anything else as a quoted string. */
    private static void value(StringBuilder out, Object value) {
        if (value instanceof Number || value instanceof Boolean) {
            out.append(value);
        } else if (value instanceof List<?> list) {
            out.append('[');
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) {
                    out.append(',');
                }
                value(out, list.get(i));
            }
            out.append(']');
        } else {
            quote(out, String.valueOf(value));
        }
    }

    private static void quote(StringBuilder out, String text) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }

    private final class Recording implements MatchEnd {
        private final MatchEnd inner;
        private final String name;
        private BufferedWriter writer; // only touched on the io thread
        private boolean closed;

        Recording(String modeKey, MatchEnd inner) {
            this.inner = inner;
            this.name = STAMP.format(Instant.now()) + "-" + (++count) + "-" + modeKey.replaceAll("[^A-Za-z0-9_-]", "_")
                    + ".jsonl";
        }

        @Override
        public void record(long tick, String type, Map<String, Object> fields) {
            String text = line(System.currentTimeMillis(), tick, type, fields);
            submit(() -> write(text));
        }

        @Override
        public void ended(List<List<UUID>> teams, Set<UUID> present, OptionalInt winner, long seconds,
                          boolean aborted) {
            String text = line(System.currentTimeMillis(), seconds * 20, "match.end",
                    Map.of("winner", winner.orElse(-1), "seconds", seconds, "aborted", aborted));
            submit(() -> {
                write(text);
                close();
            });
            inner.ended(teams, present, winner, seconds, aborted);
        }

        private void submit(Runnable task) {
            try {
                io.execute(task);
            } catch (RejectedExecutionException e) {
                // the plugin is shutting down; the line is lost, the match goes on
            }
        }

        private void write(String text) {
            if (closed) {
                return;
            }
            try {
                if (writer == null) {
                    Files.createDirectories(dir);
                    writer = Files.newBufferedWriter(dir.resolve(name), StandardCharsets.UTF_8);
                }
                writer.write(text);
                writer.newLine();
                writer.flush();
            } catch (IOException e) {
                log.log(Level.WARNING, "[event] could not write the event log " + name, e);
                closed = true;
            }
        }

        private void close() {
            closed = true;
            if (writer != null) {
                try {
                    writer.close();
                } catch (IOException e) {
                    log.log(Level.WARNING, "[event] could not close the event log " + name, e);
                }
                writer = null;
            }
        }
    }
}
