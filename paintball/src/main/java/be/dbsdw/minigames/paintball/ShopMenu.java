package be.dbsdw.minigames.paintball;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.core.pack.PackItems;
import be.dbsdw.minigames.paintball.rules.Loadout;
import be.dbsdw.minigames.paintball.rules.ShopItem;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

/**
 * The shop (rooms with the shop on, the bomb mode): a chest drawn by the resource pack through the title (background,
 * group names, a price or a tick under each item, the cash top right), one button per item in the middle row. Clicking
 * an item buys it through the match and opens a fresh menu, since an open inventory's title cannot change.
 */
public final class ShopMenu implements InventoryHolder {
    /** What the menu needs from the match the player is in. */
    public interface Shop {
        int cash(Player player);

        int owned(Player player, ShopItem item);

        /** Whether the player may buy the item now, and why not. */
        Loadout.Check check(Player player, ShopItem item);

        /** Buys it (the match takes the cash and hands out the item); the same check result. */
        Loadout.Check buy(Player player, ShopItem item);

        /** Whether the item is on sale in this mode at all. */
        boolean sells(ShopItem item);

        /** Shown under the cash, e.g. how long the buy phase still lasts; null for nothing. */
        Component note(Player player);
    }

    private static final int SIZE = 27;
    private static final Key SHOP_FONT = Key.key("dbsdw:shop");
    private static final Key HEAD_FONT = Key.key("dbsdw:shop_head");
    private static final Key PRICE_FONT = Key.key("dbsdw:shop_price");
    private static final TextColor GROUP_COLOUR = TextColor.fromHexString("#D9C78F");
    private static final TextColor PRICE_OK = TextColor.fromHexString("#9CC05A");
    private static final TextColor PRICE_POOR = TextColor.fromHexString("#FF3B30");
    private static final TextColor PRICE_OTHER = TextColor.fromHexString("#A0A498");
    private static final int TITLE_X = 8;
    private static final int CASH_RIGHT = 168;
    /** Plate groups in chest row 0: the message key and the first and last column. */
    private static final String[] GROUP_KEYS = {"armour", "weapons", "grenades"};
    private static final int[][] GROUP_COLS = {{0, 2}, {4, 5}, {7, 8}};

    private final Inventory inventory;
    private final LangMessages messages;
    private final Shop shop;
    private final boolean bombMode;

    private ShopMenu(Player player, LangMessages messages, Shop shop) {
        this.messages = messages;
        this.shop = shop;
        this.bombMode = shop.sells(ShopItem.DEFUSE_KIT);
        Map<ShopItem, Loadout.Check> checks = new EnumMap<>(ShopItem.class);
        for (ShopItem item : ShopItem.values()) {
            if (slotOf(item) >= 0) {
                checks.put(item, shop.check(player, item));
            }
        }
        inventory = Bukkit.createInventory(this, SIZE, title(player, checks));
        for (Map.Entry<ShopItem, Loadout.Check> e : checks.entrySet()) {
            inventory.setItem(slotOf(e.getKey()), button(player, e.getKey(), e.getValue()));
        }
    }

    public static void open(Player player, LangMessages messages, Shop shop) {
        player.openInventory(new ShopMenu(player, messages, shop).inventory);
        player.playSound(player.getLocation(), Sound.BLOCK_CHEST_OPEN, 0.5f, 1.2f);
    }

    /** The slot of an item that is on sale here, else -1. */
    private int slotOf(ShopItem item) {
        return shop.sells(item) ? ShopLayout.slot(item, bombMode) : -1;
    }

    /** Builds the title: background, group names, prices and the cash placed by pixel, then the plain title at x = 8. */
    private Component title(Player player, Map<ShopItem, Loadout.Check> checks) {
        Title t = new Title();
        t.append(ShopLayout.BACKGROUND, font(SHOP_FONT, NamedTextColor.WHITE));
        t.x = TITLE_X;
        for (int g = 0; g < GROUP_KEYS.length; g++) {
            int x0 = 7 + 18 * GROUP_COLS[g][0];
            int x1 = 7 + 18 * GROUP_COLS[g][1] + 17;
            String name = PlainTextComponentSerializer.plainText()
                    .serialize(messages.get(player, "shop.group." + GROUP_KEYS[g])).toUpperCase(Locale.ROOT);
            t.placeCentred(name, font(HEAD_FONT, GROUP_COLOUR), (x0 + x1 + 1) / 2);
        }
        for (Map.Entry<ShopItem, Loadout.Check> e : checks.entrySet()) {
            ShopItem item = e.getKey();
            Loadout.Check check = e.getValue();
            boolean maxed = item.kind() != ShopItem.Kind.INSTANT && shop.owned(player, item) >= item.max();
            String text = maxed ? ShopLayout.TICK : Integer.toString(item.price());
            TextColor colour = maxed ? PRICE_OTHER
                    : check == Loadout.Check.OK ? PRICE_OK
                    : check == Loadout.Check.TOO_POOR ? PRICE_POOR : PRICE_OTHER;
            t.placeCentred(text, font(PRICE_FONT, colour), 7 + 18 * (slotOf(item) % 9) + 9);
        }
        String cash = Integer.toString(shop.cash(player));
        int start = CASH_RIGHT - 12 - ShopLayout.textWidth(cash);
        t.append(ShopLayout.shift(start - t.x), font(SHOP_FONT, null));
        t.append(ShopLayout.COIN, font(SHOP_FONT, NamedTextColor.WHITE));
        t.append(" " + cash, Style.style(NamedTextColor.WHITE));
        t.x = start + 8 + 4 + ShopLayout.textWidth(cash) + 1;
        t.append(ShopLayout.shift(TITLE_X - t.x), font(SHOP_FONT, null));
        t.builder.append(messages.get("shop.title"));
        return t.builder.build();
    }

    private static Style font(Key font, TextColor colour) {
        return Style.style().font(font).color(colour).build();
    }

    /** A title under construction with the pixel position the next glyph is drawn at. */
    private static final class Title {
        final TextComponent.Builder builder = Component.text();
        int x;

        void append(String text, Style style) {
            if (!text.isEmpty()) {
                builder.append(Component.text(text, style));
            }
        }

        /** Text in the tiny font whose visible middle sits at pixel centre; the cursor ends right after it. */
        void placeCentred(String text, Style style, int centre) {
            int w = ShopLayout.tinyWidth(text);
            int start = centre - w / 2;
            append(ShopLayout.shift(start - x), font(SHOP_FONT, null));
            append(text, style);
            x = start + w + 1;
        }
    }

    private ItemStack button(Player player, ShopItem item, Loadout.Check check) {
        ItemStack stack = PackItems.item(Material.PAPER, PackAssets.shopItem(item), null);
        int owned = shop.owned(player, item);
        String key = "shop.item." + item.key();
        stack.editMeta(m -> {
            m.itemName(messages.get(key + ".name"));
            List<Component> lore = new ArrayList<>();
            lore.add(messages.get(key + ".lore"));
            lore.add(messages.get("shop.price", Placeholder.unparsed("price", Integer.toString(item.price()))));
            if (item.kind() != ShopItem.Kind.INSTANT) {
                lore.add(messages.get("shop.owned", Placeholder.unparsed("owned", Integer.toString(owned)),
                        Placeholder.unparsed("max", Integer.toString(item.max()))));
            }
            lore.add(messages.get("shop.check." + check.name().toLowerCase()));
            m.lore(lore);
            m.setEnchantmentGlintOverride(check == Loadout.Check.OK ? Boolean.TRUE : null);
        });
        return stack;
    }

    /** A click in the menu: buy the item under the cursor, if any, then open the menu again with the new prices. */
    public void click(Player player, int rawSlot) {
        for (ShopItem item : ShopItem.values()) {
            if (rawSlot >= 0 && slotOf(item) == rawSlot) {
                Loadout.Check result = shop.buy(player, item);
                if (result == Loadout.Check.OK) {
                    player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
                } else {
                    player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.6f);
                    player.sendActionBar(messages.get(player, "shop.check." + result.name().toLowerCase()));
                }
                if (result == Loadout.Check.CLOSED) {
                    player.closeInventory();
                } else {
                    player.openInventory(new ShopMenu(player, messages, shop).inventory);
                }
                return;
            }
        }
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
