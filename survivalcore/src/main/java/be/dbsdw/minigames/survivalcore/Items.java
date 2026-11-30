package be.dbsdw.minigames.survivalcore;

import io.papermc.paper.datacomponent.DataComponentTypes;
import java.util.List;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/** Menu items: a name and lore without the default italics, and the extras menus use (glow, hidden tooltips). */
public final class Items {
    private Items() {}

    public static ItemStack item(Material material, Component name, List<Component> lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(plain(name));
        meta.lore(lore.stream().map(Items::plain).toList());
        meta.addItemFlags(ItemFlag.values());
        item.setItemMeta(meta);
        return item;
    }

    public static ItemStack item(Material material, Component name) {
        return item(material, name, List.of());
    }

    /** A filler item with no tooltip at all. */
    public static ItemStack filler(Material material) {
        ItemStack item = new ItemStack(material);
        item.setData(DataComponentTypes.TOOLTIP_DISPLAY,
                io.papermc.paper.datacomponent.item.TooltipDisplay.tooltipDisplay().hideTooltip(true).build());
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
