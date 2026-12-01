package be.dbsdw.minigames.collections;

import java.util.Locale;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;

/** Minecraft's own (client-translated) names and icons for entries. */
final class Names {
    private Names() {}

    static Component name(Entry entry) {
        if (entry.kind() == Entry.Kind.CREATURE) {
            return Component.translatable("entity.minecraft." + entry.subject().toLowerCase(Locale.ROOT));
        }
        Material material = Material.matchMaterial(entry.subject());
        return material == null ? Component.text(entry.subject()) : Component.translatable(material);
    }

    static Material icon(Entry entry) {
        if (entry.kind() == Entry.Kind.ITEM) {
            Material material = Material.matchMaterial(entry.subject());
            return material == null ? Material.PAPER : material;
        }
        return switch (entry.subject()) {
            case "WITHER" -> Material.NETHER_STAR;
            case "ENDER_DRAGON" -> Material.DRAGON_HEAD;
            case "WARDEN" -> Material.SCULK_SHRIEKER;
            default -> {
                Material egg = Material.matchMaterial(entry.subject() + "_SPAWN_EGG");
                yield egg == null ? Material.IRON_SWORD : egg;
            }
        };
    }
}
