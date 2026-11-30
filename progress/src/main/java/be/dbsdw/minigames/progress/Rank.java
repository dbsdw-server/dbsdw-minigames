package be.dbsdw.minigames.progress;

import java.util.Locale;
import java.util.Optional;

/** The survival ladder, lowest first; quests use the same ranks as their tiers. */
public enum Rank {
    BEGINNER("#8FCB6B", "OAK_SAPLING"),
    APPRENTICE("#5FB3A1", "STONE_PICKAXE"),
    SKILLED("#6C9BD2", "IRON_PICKAXE"),
    EXPERT("#B07CD8", "DIAMOND_PICKAXE"),
    MASTER("#E8B84A", "NETHERITE_PICKAXE");

    private final String color;
    private final String icon;

    Rank(String color, String icon) {
        this.color = color;
        this.icon = icon;
    }

    /** Hex colour, e.g. {@code #8FCB6B}. */
    public String color() {
        return color;
    }

    /** The vanilla material shown without the pack. */
    public String icon() {
        return icon;
    }

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** The rank below, or null for the first. */
    public Rank previous() {
        return ordinal() == 0 ? null : values()[ordinal() - 1];
    }

    /** The rank above, or null for the last. */
    public Rank next() {
        return ordinal() == values().length - 1 ? null : values()[ordinal() + 1];
    }

    public static Optional<Rank> parse(String text) {
        for (Rank rank : values()) {
            if (rank.key().equalsIgnoreCase(text == null ? "" : text.strip())) {
                return Optional.of(rank);
            }
        }
        return Optional.empty();
    }
}
