package be.dbsdw.minigames.watch;

import java.util.Locale;

/** How closely a player is watched. The decider picks the level after each checkpoint. */
public enum WatchLevel {
    REST, NORMAL, ALERT, CLOSE;

    /** True when the player's motion is recorded at this level. */
    public boolean records() {
        return this == ALERT || this == CLOSE;
    }

    public WatchLevel up() {
        return this == CLOSE ? CLOSE : values()[ordinal() + 1];
    }

    public WatchLevel down() {
        return this == REST ? REST : values()[ordinal() - 1];
    }

    /** The key used in the config, the decider protocol and commands: {@code rest}, {@code normal}, ... */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Parses a key; returns {@code null} for anything else. */
    public static WatchLevel byKey(String key) {
        for (WatchLevel level : values()) {
            if (level.key().equalsIgnoreCase(key.trim())) {
                return level;
            }
        }
        return null;
    }
}
