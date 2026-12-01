package be.dbsdw.minigames.collections;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.progress.Numbers;
import be.dbsdw.minigames.survivalcore.Decor;
import be.dbsdw.minigames.survivalcore.Items;
import be.dbsdw.minigames.survivalcore.Menu;
import be.dbsdw.minigames.survivalcore.SurvivalUi;
import be.dbsdw.minigames.survivalcore.UiSound;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

/** {@code /collections}: the categories, then a category's entries (28 per page); clicking an entry claims its levels. */
final class CollectionMenus {
    private static final int[] CATEGORY_SLOTS = {19, 21, 23, 25, 29, 31, 33};
    private static final int[] ENTRY_SLOTS = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25,
            28, 29, 30, 31, 32, 33, 34, 37, 38, 39, 40, 41, 42, 43};
    private static final String[] ROMAN = {"I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};
    private static final TextColor GOLD = TextColor.color(0xD9C78F);
    private static final TextColor GREEN = TextColor.color(0x8FCB6B);

    private final CollectionService service;
    private final LangMessages messages;

    CollectionMenus(CollectionService service, LangMessages messages) {
        this.service = service;
        this.messages = messages;
    }

    void openMain(Player player) {
        SurvivalUi ui = SurvivalUi.get();
        View view = service.view(player);
        CollectionBook book = service.book();
        int total = book.all().size();
        int found = view.totalDiscovered();
        Menu menu = new Menu(6, ui.title(player, SurvivalUi.Background.COLLECTIONS, messages.get(player, "menu.title"),
                total == 0 ? 0 : (double) found / total, GOLD,
                line(player, "line.main", count("found", found), count("total", total), count("count", view.totalClaimable()))));
        ItemStack head = Items.item(Material.PLAYER_HEAD, messages.get(player, "menu.head", Placeholder.unparsed("player", player.getName())),
                List.of(messages.get(player, "menu.discovered", count("done", found), count("total", total)),
                        ui.bar(player, total == 0 ? 0 : (double) found / total, 20, GOLD),
                        messages.get(player, "menu.claimable", count("count", view.totalClaimable()))));
        head.editMeta(SkullMeta.class, meta -> meta.setOwningPlayer(player));
        menu.set(4, head);
        List<CollectionBook.Category> categories = book.categories();
        for (int i = 0; i < categories.size() && i < CATEGORY_SLOTS.length; i++) {
            CollectionBook.Category category = categories.get(i);
            menu.button(CATEGORY_SLOTS[i], categoryItem(player, ui, view, category), e -> {
                if (e.isRightClick() && service.claimCategory(player, category)) {
                    ui.play(player, UiSound.CLAIM);
                    player.sendMessage(messages.get(player, "menu.category-claimed", categoryName(player, category),
                            count("amount", category.completeMoney())));
                    openMain(player);
                } else {
                    openCategory(player, category, 0);
                }
            });
        }
        menu.button(41, Items.item(Material.BOOK, messages.get(player, "menu.profile")), e -> player.performCommand("profile"));
        menu.button(49, Items.item(Material.OAK_DOOR, messages.get(player, "menu.close")), e -> player.closeInventory());
        ui.play(player, UiSound.PAGE);
        finish(player, ui, menu);
    }

    private ItemStack categoryItem(Player player, SurvivalUi ui, View view, CollectionBook.Category category) {
        int size = service.book().category(category.key()).size();
        int found = view.discovered(category.key());
        int claimable = service.book().category(category.key()).stream().mapToInt(view::claimable).sum();
        List<Component> lore = new ArrayList<>();
        lore.add(messages.get(player, "menu.discovered", count("done", found), count("total", size)));
        lore.add(ui.bar(player, size == 0 ? 0 : (double) found / size, 14, GOLD));
        if (claimable > 0) {
            lore.add(messages.get(player, "menu.claimable", count("count", claimable)));
        }
        lore.add(Component.empty());
        boolean bonusReady = view.complete(category.key()) && !service.data(player).categoryClaimed(category.key());
        if (service.data(player).categoryClaimed(category.key())) {
            lore.add(messages.get(player, "menu.bonus-done"));
        } else {
            lore.add(messages.get(player, bonusReady ? "menu.bonus-ready" : "menu.bonus", count("amount", category.completeMoney())));
        }
        lore.add(messages.get(player, "menu.open-hint"));
        Material icon = Material.matchMaterial(category.icon());
        ItemStack item = Items.item(icon == null ? Material.BOOK : icon, messages.get(player, "category." + category.key()), lore);
        return claimable > 0 || bonusReady ? Items.glow(item) : item;
    }

    private TagResolver categoryName(Player player, CollectionBook.Category category) {
        return Placeholder.component("category", messages.get(player, "category." + category.key()));
    }

    void openCategory(Player player, CollectionBook.Category category, int page) {
        SurvivalUi ui = SurvivalUi.get();
        View view = service.view(player);
        List<Entry> entries = service.book().category(category.key());
        int pages = Math.max(1, (entries.size() + ENTRY_SLOTS.length - 1) / ENTRY_SLOTS.length);
        int current = Math.max(0, Math.min(page, pages - 1));
        Menu menu = new Menu(6, ui.title(player, SurvivalUi.Background.COLLECTIONS,
                messages.get(player, "menu.category-title", categoryName(player, category)),
                entries.isEmpty() ? 0 : (double) view.discovered(category.key()) / entries.size(), GOLD,
                line(player, "line.category", count("found", view.discovered(category.key())), count("total", entries.size()),
                        count("page", current + 1), count("pages", pages))));
        int from = current * ENTRY_SLOTS.length;
        for (int i = 0; i < ENTRY_SLOTS.length && from + i < entries.size(); i++) {
            Entry entry = entries.get(from + i);
            menu.button(ENTRY_SLOTS[i], entryItem(player, ui, view, entry), e -> {
                int levels = service.claim(player, entry);
                if (levels > 0) {
                    ui.play(player, UiSound.CLAIM);
                    player.sendMessage(messages.get(player, "menu.claimed", Placeholder.component("item", Names.name(entry)),
                            Placeholder.unparsed("level", ROMAN[Math.min(view.level(entry), ROMAN.length) - 1])));
                    openCategory(player, category, current);
                } else {
                    ui.play(player, UiSound.DENY);
                }
            });
        }
        if (current > 0) {
            menu.button(45, Items.item(Material.ARROW, messages.get(player, "menu.page-previous", count("page", current), count("pages", pages))),
                    e -> openCategory(player, category, current - 1));
        }
        if (current < pages - 1) {
            menu.button(53, Items.item(Material.ARROW, messages.get(player, "menu.page-next", count("page", current + 2), count("pages", pages))),
                    e -> openCategory(player, category, current + 1));
        }
        menu.button(49, Items.item(Material.OAK_DOOR, messages.get(player, "menu.back")), e -> openMain(player));
        ui.play(player, UiSound.PAGE);
        finish(player, ui, menu);
    }

    private ItemStack entryItem(Player player, SurvivalUi ui, View view, Entry entry) {
        if (!view.discovered(entry)) {
            return Items.item(Material.LIGHT_GRAY_STAINED_GLASS_PANE, messages.get(player, "menu.unknown"),
                    List.of(messages.get(player, entry.kind() == Entry.Kind.CREATURE ? "menu.unknown-creature" : "menu.unknown-hint")));
        }
        long amount = view.amount(entry);
        int level = view.level(entry);
        int claimable = view.claimable(entry);
        List<Component> lore = new ArrayList<>();
        lore.add(messages.get(player, level == 0 ? "menu.level-none" : "menu.level",
                Placeholder.unparsed("level", level == 0 ? "-" : ROMAN[Math.min(level, ROMAN.length) - 1]),
                Placeholder.unparsed("max", ROMAN[Math.min(entry.maxLevel(), ROMAN.length) - 1])));
        if (level < entry.maxLevel()) {
            long next = entry.next(level);
            lore.add(ui.bar(player, (double) amount / next, 20, GOLD));
            lore.add(messages.get(player, entry.kind() == Entry.Kind.CREATURE ? "menu.defeated" : "menu.collected",
                    count("have", amount), count("need", next)));
            lore.add(messages.get(player, "menu.next-reward", count("amount", entry.money()[level])));
        } else {
            lore.add(ui.bar(player, 1, 20, GREEN));
            lore.add(messages.get(player, "menu.maxed", count("have", amount)));
        }
        if (claimable > 0) {
            lore.add(Component.empty());
            lore.add(messages.get(player, "menu.claim-hint", count("count", claimable)));
        }
        ItemStack item = Items.item(Names.icon(entry), Names.name(entry).color(level >= entry.maxLevel() ? GREEN : GOLD), lore);
        Items.amount(item, Math.max(1, level));
        return claimable > 0 ? Items.glow(item) : item;
    }

    private String line(Player player, String key, TagResolver... resolvers) {
        return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(messages.get(player, key, resolvers));
    }

    private static TagResolver count(String name, long value) {
        return Placeholder.unparsed(name, Numbers.format(value));
    }

    private static void finish(Player player, SurvivalUi ui, Menu menu) {
        if (!ui.hasPack(player)) {
            Decor.border(menu);
        }
        menu.open(player);
    }
}
