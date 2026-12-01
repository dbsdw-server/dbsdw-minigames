package be.dbsdw.minigames.survivalcore;

import io.papermc.paper.datacomponent.DataComponentTypes;
import java.util.List;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

/** Menu items: a name and lore without the default italics, and the extras menus use (glow, hidden tooltips). */
public final class Items {
    /**
     * The bazaar's "menu button" tag. BoscoWorth adds a worth line to the lore of every item a player sees, except
     * items with this tag; menu items carry it so their lore stays ours.
     */
    static final NamespacedKey MENU_TAG = NamespacedKey.fromString("bazaar:act");

    private Items() {}

    public static ItemStack item(Material material, Component name, List<Component> lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(plain(name));
        meta.lore(lore.stream().map(Items::plain).toList());
        meta.addItemFlags(ItemFlag.values());
        meta.getPersistentDataContainer().set(MENU_TAG, PersistentDataType.STRING, "dbsdw-menu");
        item.setItemMeta(meta);
        return item;
    }

    public static ItemStack item(Material material, Component name) {
        return item(material, name, List.of());
    }

    /** A filler item with no tooltip at all. */
    public static ItemStack filler(Material material) {
        ItemStack item = new ItemStack(material);
        item.editPersistentDataContainer(pdc -> pdc.set(MENU_TAG, PersistentDataType.STRING, "dbsdw-menu"));
        item.setData(DataComponentTypes.TOOLTIP_DISPLAY,
                io.papermc.paper.datacomponent.item.TooltipDisplay.tooltipDisplay().hideTooltip(true).build());
        return item;
    }

    /**
     * A bar under the item's icon that fills with {@code fraction}: the vanilla durability bar (red when nearly empty,
     * green when nearly full), so it works without the pack too. Nothing started (0) or full: no bar. Makes the item
     * unstackable when it gets a bar.
     */
    public static ItemStack progress(ItemStack item, double fraction) {
        double clamped = Double.isNaN(fraction) ? 0 : Math.max(0, Math.min(1, fraction));
        if (clamped <= 0 || clamped >= 1) {
            return item;
        }
        item.setAmount(1);
        item.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
        item.setData(DataComponentTypes.MAX_DAMAGE, 1000);
        item.setData(DataComponentTypes.DAMAGE, (int) Math.round((1 - clamped) * 1000));
        return item;
    }

    public static ItemStack glow(ItemStack item) {
        item.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true);
        return item;
    }

    /** Shows the item with a model from the survival pack ({@code dbsdw:<model>}). */
    public static ItemStack model(ItemStack item, String model) {
        item.setData(DataComponentTypes.ITEM_MODEL, Key.key("dbsdw", model));
        return item;
    }

    public static int amount(ItemStack item, int amount) {
        int clamped = Math.max(1, Math.min(item.getMaxStackSize(), amount));
        item.setAmount(clamped);
        return clamped;
    }

    private static Component plain(Component component) {
        return component.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }
}
