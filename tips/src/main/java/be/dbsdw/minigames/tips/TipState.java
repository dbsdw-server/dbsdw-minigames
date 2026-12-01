package be.dbsdw.minigames.tips;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * What one player has had of the tips and explanations: done tips, how often and when each tip was shown, their
 * active play time, the versions of the explanations they saw and where they set their first home. Kept in the
 * player's data as one string ({@link #encode()}); times are seconds of active play, not clock time.
 */
final class TipState {
    /** How often and at which active second a tip was shown last. */
    record Shown(int count, long at) {}

    private final Set<String> done = new LinkedHashSet<>();
    private final Map<String, Shown> shown = new LinkedHashMap<>();
    private final Map<String, Integer> intros = new LinkedHashMap<>();
    private long active;
    private long lastTip = -1;
    private String home;

    boolean done(String id) {
        return done.contains(id);
    }

    /** Marks the tip done; true when it was not done yet. */
    boolean markDone(String id) {
        return done.add(id);
    }

    Set<String> doneIds() {
        return Collections.unmodifiableSet(done);
    }

    Shown shown(String id) {
        return shown.getOrDefault(id, new Shown(0, -1));
    }

    /** Records that the tip was shown now. */
    void markShown(String id) {
        shown.put(id, new Shown(shown(id).count() + 1, active));
        lastTip = active;
    }

    long active() {
        return active;
    }

    void addActive(long seconds) {
        active += seconds;
    }

    /** Active second of the last tip, -1 for none. */
    long lastTip() {
        return lastTip;
    }

    int intro(String id) {
        return intros.getOrDefault(id, 0);
    }

    void seeIntro(String id, int version) {
        intros.put(id, version);
    }

    /** The first home as "x:z:world", or null. */
    String home() {
        return home;
    }

    void home(String value) {
        this.home = value;
    }

    /** Forgets everything (admin reset). */
    void clear() {
        done.clear();
        shown.clear();
        intros.clear();
        active = 0;
        lastTip = -1;
        home = null;
    }

    String encode() {
        StringBuilder out = new StringBuilder("1");
        out.append("|done=").append(String.join(",", done));
        out.append("|shown=");
        String sep = "";
        for (Map.Entry<String, Shown> e : shown.entrySet()) {
            out.append(sep).append(e.getKey()).append(':').append(e.getValue().count()).append(':').append(e.getValue().at());
            sep = ",";
        }
        out.append("|intro=");
        sep = "";
        for (Map.Entry<String, Integer> e : intros.entrySet()) {
            out.append(sep).append(e.getKey()).append(':').append(e.getValue());
            sep = ",";
        }
        out.append("|active=").append(active).append("|last=").append(lastTip);
        if (home != null) {
            out.append("|home=").append(home.replace("|", ""));
        }
        return out.toString();
    }

    /** Reads {@link #encode()}'s form; anything it cannot read is left out (an empty state for garbage). */
    static TipState decode(String text) {
        TipState state = new TipState();
        if (text == null || !text.startsWith("1|")) {
            return state;
        }
        for (String part : text.substring(2).split("\\|")) {
            int eq = part.indexOf('=');
            if (eq < 0) {
                continue;
            }
            String key = part.substring(0, eq);
            String value = part.substring(eq + 1);
            try {
                switch (key) {
                    case "done" -> {
                        for (String id : value.split(",")) {
                            if (!id.isBlank()) {
                                state.done.add(id);
                            }
                        }
                    }
                    case "shown" -> {
                        for (String item : value.split(",")) {
                            String[] f = item.split(":");
                            if (f.length == 3) {
                                state.shown.put(f[0], new Shown(Integer.parseInt(f[1]), Long.parseLong(f[2])));
                            }
                        }
                    }
                    case "intro" -> {
                        for (String item : value.split(",")) {
                            String[] f = item.split(":");
                            if (f.length == 2) {
                                state.intros.put(f[0], Integer.parseInt(f[1]));
                            }
                        }
                    }
                    case "active" -> state.active = Long.parseLong(value);
                    case "last" -> state.lastTip = Long.parseLong(value);
                    case "home" -> state.home = value.isBlank() ? null : value;
                    default -> { }
                }
            } catch (NumberFormatException e) {
                // skip the unreadable part
            }
        }
        return state;
    }
}
