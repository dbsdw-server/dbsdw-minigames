package be.dbsdw.minigames.watch;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * What kind of cheat a case is about, which decides how a held survival player is limited: combat (no PvP, back
 * to spawn), movement (no elytra or ender pearls) or packets/world (no containers, no item drops or pickups, no
 * trading commands).
 */
public enum HoldKind {
    COMBAT, MOVEMENT, PACKET;

    private static final List<String> COMBAT_CHECKS = List.of("killaura", "reach", "aim", "autoclicker", "criticals",
            "velocity", "hitbox", "autoblock", "wallhit");
    private static final List<String> MOVEMENT_CHECKS = List.of("speed", "flight", "fly", "step", "strafe", "jump",
            "motion", "jesus", "elytra", "noslow", "fastclimb", "boatfly", "antilevitation", "spider", "wallclimb",
            "sprint", "fastladder", "ground", "nofall", "vclip", "phase", "entityspeed", "entityflight");

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static HoldKind byKey(String key) {
        for (HoldKind k : values()) {
            if (k.key().equalsIgnoreCase(key.trim())) {
                return k;
            }
        }
        return null;
    }

    /** The kind of one flag, from the check name first and Vulcan's category second. */
    public static HoldKind of(String check, String category) {
        String c = check.toLowerCase(Locale.ROOT).replace(" ", "");
        for (String h : COMBAT_CHECKS) {
            if (c.startsWith(h)) {
                return COMBAT;
            }
        }
        for (String h : MOVEMENT_CHECKS) {
            if (c.startsWith(h)) {
                return MOVEMENT;
            }
        }
        String cat = category == null ? "" : category.toLowerCase(Locale.ROOT);
        if (cat.contains("combat")) {
            return COMBAT;
        }
        if (cat.contains("movement")) {
            return MOVEMENT;
        }
        return PACKET;
    }

    /**
     * The kinds a case is about: every kind with at least 3 flags or 15% of them. Combat counts at any share,
     * because a few combat flags already matter in PvP. Never empty for a non-empty list.
     */
    public static Set<HoldKind> from(List<Flag> flags) {
        Map<HoldKind, Integer> counts = new EnumMap<>(HoldKind.class);
        for (Flag f : flags) {
            counts.merge(of(f.check(), f.category()), 1, Integer::sum);
        }
        Set<HoldKind> kinds = EnumSet.noneOf(HoldKind.class);
        int total = flags.size();
        counts.forEach((kind, n) -> {
            if (n >= 3 || n * 100 >= total * 15 || (kind == COMBAT && n >= 1)) {
                kinds.add(kind);
            }
        });
        if (kinds.isEmpty() && !counts.isEmpty()) {
            kinds.addAll(counts.keySet());
        }
        return kinds;
    }
}
