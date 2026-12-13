package be.dbsdw.minigames.museum;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;

/**
 * Which items an exhibit takes, from its {@code accepts} rule in exhibits.yml:
 * {@code item:A,B} (these materials), {@code suffix:_SWORD} (names ending so), {@code slot:head|chest|legs|feet}
 * (armour for that slot) or {@code tool} (anything an armour stand can hold as a weapon or tool).
 */
final class Accepts {
    private static final Set<String> TOOLS = Set.of("BOW", "CROSSBOW", "TRIDENT", "MACE", "FISHING_ROD");
    private static final String[] TOOL_ENDS = {"_SWORD", "_AXE", "_PICKAXE", "_SHOVEL", "_HOE", "_SPEAR"};

    private Accepts() {}

    static boolean matches(String rule, String material) {
        String m = material.toUpperCase(Locale.ROOT);
        if (rule.startsWith("item:")) {
            return Arrays.asList(rule.substring(5).split(",")).contains(m);
        }
        if (rule.startsWith("suffix:")) {
            return m.endsWith(rule.substring(7));
        }
        return switch (rule) {
            case "slot:head" -> m.endsWith("_HELMET") || m.endsWith("_HEAD") || m.endsWith("_SKULL") || m.equals("CARVED_PUMPKIN");
            case "slot:chest" -> m.endsWith("_CHESTPLATE") || m.equals("ELYTRA");
            case "slot:legs" -> m.endsWith("_LEGGINGS");
            case "slot:feet" -> m.endsWith("_BOOTS");
            case "tool" -> TOOLS.contains(m) || Arrays.stream(TOOL_ENDS).anyMatch(m::endsWith);
            default -> false;
        };
    }

    /** The one material an {@code item:} rule names first, for names and icons; null for the other rules. */
    static String firstItem(String rule) {
        return rule.startsWith("item:") ? rule.substring(5).split(",")[0] : null;
    }

    /**
     * The material the /collections menu shows for a rule: the first of an {@code item:} rule, else an iron one of the
     * kind (its gray copy has no visible tier). Keep in step with ICONS in tools/survivalpack/gray_items.py.
     */
    static String icon(String rule) {
        String first = firstItem(rule);
        if (first != null) {
            return first;
        }
        if (rule.startsWith("suffix:")) {
            return "IRON" + rule.substring(7);
        }
        return switch (rule) {
            case "slot:head" -> "IRON_HELMET";
            case "slot:chest" -> "IRON_CHESTPLATE";
            case "slot:legs" -> "IRON_LEGGINGS";
            case "slot:feet" -> "IRON_BOOTS";
            default -> "IRON_SWORD";
        };
    }
}
