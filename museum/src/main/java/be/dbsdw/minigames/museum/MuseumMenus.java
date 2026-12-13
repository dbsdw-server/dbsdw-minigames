package be.dbsdw.minigames.museum;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.survivalcore.Items;
import be.dbsdw.minigames.survivalcore.Menu;
import be.dbsdw.minigames.survivalcore.SurvivalUi;
import be.dbsdw.minigames.survivalcore.UiSound;
import io.papermc.paper.datacomponent.DataComponentTypes;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

/** The museum's chest menus: put on display, take back, look at an exhibit, the stand, the exhibit list, the browser. */
final class MuseumMenus {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneId.of("Europe/Brussels"));
    private static final int PAGE = 45;
    private static final TextColor GOLD = TextColor.color(0xD9C78F);

    private final ExhibitBook book;
    private final RoomStore store;
    private final RoomIndex index;
    private final Curator curator;
    private final LangMessages messages;
    private Travel travel;

    MuseumMenus(ExhibitBook book, RoomStore store, RoomIndex index, Curator curator, LangMessages messages) {
        this.book = book;
        this.store = store;
        this.index = index;
        this.curator = curator;
        this.messages = messages;
    }

    void bind(Travel travel) {
        this.travel = travel;
    }

    private Component text(Player p, String key, TagResolver... resolvers) {
        return messages.get(p, key, resolvers);
    }

    private static TagResolver num(String key, int value) {
        return Placeholder.unparsed(key, Integer.toString(value));
    }

    private void click(Player p) {
        SurvivalUi.get().play(p, UiSound.CLICK);
    }

    private ItemStack close(Player p) {
        return Items.item(Material.OAK_DOOR, text(p, "menu.close"));
    }

    /** A display copy of a stored item with extra lore lines (the stored item itself is never touched). */
    private static ItemStack copy(RoomData.Stored stored, List<Component> extra) {
        ItemStack item = Display.item(stored);
        List<Component> lore = new ArrayList<>(item.lore() == null ? List.of() : item.lore());
        if (!lore.isEmpty()) {
            lore.add(Component.empty());
        }
        extra.forEach(c -> lore.add(c.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)));
        item.lore(lore);
        return item;
    }

    private Component date(Player p, RoomData.Stored stored) {
        return text(p, "menu.since", Placeholder.unparsed("date", DATE.format(Instant.ofEpochMilli(stored.time()))));
    }

    /** "Put this on display?" for the item in the owner's hand. */
    void confirm(Player p, int room, Exhibit e) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (hand.isEmpty()) {
            return;
        }
        Menu menu = new Menu(3, text(p, "menu.donate-title"));
        ItemStack preview = hand.asOne();
        menu.set(13, preview);
        menu.button(11, Items.item(Material.LIME_DYE, text(p, "menu.donate"),
                List.of(text(p, "menu.donate-lore", Placeholder.component("item", curator.name(p, e))),
                        text(p, "menu.points", num("points", e.points())))), ev -> {
            p.closeInventory();
            curator.donate(p, room, e);
        });
        menu.button(15, Items.item(Material.BARRIER, text(p, "menu.cancel")), ev -> p.closeInventory());
        click(p);
        menu.open(p);
    }

    /** The owner looks at one of their filled exhibits: take it back, or play/stop a record. */
    void owned(Player p, int room, Exhibit e) {
        RoomData.Stored stored = store.get(p.getUniqueId()).get(e.id());
        if (stored == null) {
            return;
        }
        Menu menu = new Menu(3, text(p, "menu.exhibit-title"));
        menu.set(13, copy(stored, List.of(date(p, stored), text(p, "menu.points", num("points", e.points())))));
        menu.button(11, Items.item(Material.CHEST, text(p, "menu.take-back"), List.of(text(p, "menu.take-back-lore"))), ev -> {
            p.closeInventory();
            curator.take(p, e);
        });
        if (Curator.isDisc(e)) {
            menu.button(22, Items.item(Material.JUKEBOX, text(p, "menu.play")), ev -> {
                p.closeInventory();
                curator.toggleMusic(room, e);
            });
        }
        menu.button(15, close(p), ev -> p.closeInventory());
        click(p);
        menu.open(p);
    }

    /** A visitor looks at a filled exhibit. */
    void info(Player p, int room, Exhibit e) {
        UUID owner = index.ownerOf(room);
        RoomData.Stored stored = owner == null ? null : store.get(owner).get(e.id());
        if (stored == null) {
            return;
        }
        Menu menu = new Menu(3, text(p, "menu.exhibit-title"));
        menu.set(13, copy(stored, List.of(text(p, "menu.shown-by", Placeholder.unparsed("owner", String.valueOf(index.name(owner)))),
                date(p, stored))));
        if (Curator.isDisc(e)) {
            menu.button(11, Items.item(Material.JUKEBOX, text(p, "menu.play")), ev -> {
                p.closeInventory();
                curator.toggleMusic(room, e);
            });
        }
        menu.button(15, close(p), ev -> p.closeInventory());
        click(p);
        menu.open(p);
    }

    /** One armour stand: its six slots. The owner takes items back from here. */
    void stand(Player p, int room, String stand) {
        UUID owner = index.ownerOf(room);
        if (owner == null) {
            return;
        }
        boolean own = owner.equals(p.getUniqueId());
        RoomData data = store.get(owner);
        Menu menu = new Menu(3, text(p, "menu.stand-title"));
        int slot = 10;
        for (Exhibit e : book.stand(stand)) {
            RoomData.Stored stored = data.get(e.id());
            if (stored != null) {
                List<Component> lore = new ArrayList<>(List.of(date(p, stored)));
                if (own) {
                    lore.add(text(p, "menu.take-back-click"));
                }
                menu.button(slot, copy(stored, lore), ev -> {
                    if (own) {
                        p.closeInventory();
                        curator.take(p, e);
                    }
                });
            } else {
                menu.set(slot, Items.item(pane(e.wing()), curator.name(p, e),
                        List.of(text(p, own ? "menu.slot-empty-own" : "menu.slot-empty"))));
            }
            slot++;
        }
        menu.button(22, close(p), ev -> p.closeInventory());
        click(p);
        menu.open(p);
    }

    /**
     * {@code /collections} (and {@code /museum list}): everything a museum can show. On display: the real item, with
     * its own tier (an iron sword, a diamond helmet). Still missing: a gray copy of the exhibit's item from the survival
     * pack ({@code dbsdw:gray/<item>}, tools/survivalpack/gray_items.py); exhibits that take any tier show a gray sword,
     * helmet, ... without one. Without the pack a missing exhibit is a pane in the wing's colour.
     */
    void list(Player p, UUID owner, int page) {
        RoomData data = store.get(owner);
        List<Exhibit> all = book.all();
        int pages = Math.max(1, (all.size() + PAGE - 1) / PAGE);
        int current = Math.max(0, Math.min(page, pages - 1));
        boolean own = owner.equals(p.getUniqueId());
        boolean pack = SurvivalUi.get().hasPack(p);
        String name = own ? p.getName() : String.valueOf(index.name(owner));
        Component title = text(p, "menu.list-title", Placeholder.unparsed("owner", name),
                num("filled", data.filled(book)), num("total", all.size()));
        // with the pack: the drawn survival menu (light slots, so the gray items stand out) and a progress plaque
        Menu menu = new Menu(6, pack ? SurvivalUi.get().title(p, SurvivalUi.Background.COLLECTIONS, title,
                all.isEmpty() ? 0 : (double) data.filled(book) / all.size(), GOLD) : title);
        for (int i = 0; i < PAGE && current * PAGE + i < all.size(); i++) {
            Exhibit e = all.get(current * PAGE + i);
            RoomData.Stored stored = data.get(e.id());
            Component wing = text(p, "wing." + e.wing());
            if (stored != null) {
                menu.set(i, copy(stored, List.of(wing, text(p, "menu.on-display"))));
            } else {
                menu.set(i, missing(p, e, pack, List.of(wing, text(p, "menu.missing"), text(p, "menu.points", num("points", e.points())))));
            }
        }
        nav(p, menu, current, pages, next -> list(p, owner, next));
        menu.button(47, Items.item(Material.LODESTONE, text(p, own ? "menu.go-own" : "menu.go-other", Placeholder.unparsed("owner", name))),
                ev -> {
                    p.closeInventory();
                    travel.visit(p, owner);
                });
        menu.button(48, Items.item(Material.COMPASS, text(p, "menu.browse")), ev -> browse(p, 0));
        menu.button(49, close(p), ev -> p.closeInventory());
        click(p);
        menu.open(p);
    }

    private ItemStack missing(Player p, Exhibit e, boolean pack, List<Component> lore) {
        Component name = curator.name(p, e).color(NamedTextColor.GRAY);
        Material icon = Material.matchMaterial(Accepts.icon(e.accepts()));
        if (!pack || icon == null) {
            return Items.item(pane(e.wing()), name, lore);
        }
        ItemStack item = Items.model(Items.item(icon, name, lore), "gray/" + icon.name().toLowerCase(Locale.ROOT));
        item.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, false);
        return item;
    }

    private static Material pane(String wing) {
        return switch (wing) {
            case "rarities" -> Material.PURPLE_STAINED_GLASS_PANE;
            case "records" -> Material.MAGENTA_STAINED_GLASS_PANE;
            case "trophies" -> Material.LIME_STAINED_GLASS_PANE;
            case "armoury" -> Material.RED_STAINED_GLASS_PANE;
            case "treasury" -> Material.YELLOW_STAINED_GLASS_PANE;
            default -> Material.GRAY_STAINED_GLASS_PANE;
        };
    }

    /** All museums, best first; click one to visit it. */
    void browse(Player p, int page) {
        List<RoomIndex.Entry> ranked = index.ranked().stream().filter(e -> e.room() >= 0).toList();
        int pages = Math.max(1, (ranked.size() + PAGE - 1) / PAGE);
        int current = Math.max(0, Math.min(page, pages - 1));
        Menu menu = new Menu(6, text(p, "menu.browse-title"));
        for (int i = 0; i < PAGE && current * PAGE + i < ranked.size(); i++) {
            RoomIndex.Entry entry = ranked.get(current * PAGE + i);
            int rank = current * PAGE + i + 1;
            ItemStack head = Items.item(Material.PLAYER_HEAD, text(p, "menu.browse-entry", Placeholder.unparsed("owner", entry.name()),
                            num("rank", rank)),
                    List.of(text(p, "menu.score", num("score", entry.score())),
                            text(p, "menu.filled", num("filled", entry.filled()), num("total", book.all().size())),
                            text(p, "menu.visit")));
            head.editMeta(SkullMeta.class, meta -> meta.setOwningPlayer(Bukkit.getOfflinePlayer(entry.owner())));
            menu.button(i, head, ev -> {
                p.closeInventory();
                travel.visit(p, entry.owner());
            });
        }
        nav(p, menu, current, pages, next -> browse(p, next));
        menu.button(49, close(p), ev -> p.closeInventory());
        click(p);
        menu.open(p);
    }

    private void nav(Player p, Menu menu, int current, int pages, Consumer<Integer> open) {
        if (current > 0) {
            menu.button(45, Items.item(Material.ARROW, text(p, "menu.previous", num("page", current), num("pages", pages))),
                    ev -> open.accept(current - 1));
        }
        if (current < pages - 1) {
            menu.button(53, Items.item(Material.ARROW, text(p, "menu.next", num("page", current + 2), num("pages", pages))),
                    ev -> open.accept(current + 1));
        }
    }
}
