package be.dbsdw.minigames.lang;

import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.translation.GlobalTranslator;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * Paper translates texts in packets per recipient, but not the names and lore inside items. This renders the
 * translatable parts of an item's name, display name and lore in a language, so the client gets plain text.
 */
public final class ItemLocalizer {
    private ItemLocalizer() {
    }

    public static Component render(Component component, Lang lang) {
        return GlobalTranslator.render(component, LocaleOverride.localeOf(lang));
    }

    /** Whether the item has a name or lore that rendering in {@code lang} would change. */
    public static boolean needsLocalizing(ItemStack item, Lang lang) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta.hasItemName() && !render(meta.itemName(), lang).equals(meta.itemName())) {
            return true;
        }
        if (meta.hasDisplayName() && !render(meta.displayName(), lang).equals(meta.displayName())) {
            return true;
        }
        List<Component> lore = meta.lore();
        return lore != null && lore.stream().anyMatch(line -> !render(line, lang).equals(line));
    }

    /** Renders the item's texts in place and returns it; null and air stay as they are. */
    public static ItemStack localize(ItemStack item, Lang lang) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return item;
        }
        ItemMeta meta = item.getItemMeta();
        boolean changed = false;
        if (meta.hasItemName()) {
            meta.itemName(render(meta.itemName(), lang));
            changed = true;
        }
        if (meta.hasDisplayName()) {
            meta.displayName(render(meta.displayName(), lang));
            changed = true;
        }
        List<Component> lore = meta.lore();
        if (lore != null) {
            meta.lore(lore.stream().map(line -> render(line, lang)).toList());
            changed = true;
        }
        if (changed) {
            item.setItemMeta(meta);
        }
        return item;
    }

    /** Renders every item of an inventory in place. */
    public static void localize(Inventory inventory, Lang lang) {
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack item = inventory.getItem(slot);
            if (item != null && !item.getType().isAir()) {
                localize(item, lang);
                inventory.setItem(slot, item);
            }
        }
    }
}
