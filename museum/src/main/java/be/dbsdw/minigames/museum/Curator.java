package be.dbsdw.minigames.museum;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.survivalcore.SurvivalUi;
import be.dbsdw.minigames.survivalcore.UiSound;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.Jukebox;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * Putting items on display and taking them back. The order is what keeps items safe: the stored copy is written
 * to disk before the display changes, a failed write undoes the change and gives the item back, and the player's
 * own data is saved right after, so a crash cannot leave the item in two places or none.
 */
final class Curator {
    private final ExhibitBook book;
    private final RoomStore store;
    private final RoomIndex index;
    private final Display display;
    private final Rooms rooms;
    private final LangMessages messages;
    private final Logger log;

    Curator(ExhibitBook book, RoomStore store, RoomIndex index, Display display, Rooms rooms, LangMessages messages, Logger log) {
        this.book = book;
        this.store = store;
        this.index = index;
        this.display = display;
        this.rooms = rooms;
        this.messages = messages;
        this.log = log;
    }

    /** The exhibit's name for this viewer: the item's own name, or the slot/rack name. */
    Component name(Player viewer, Exhibit e) {
        String material = Accepts.firstItem(e.accepts());
        if (material != null) {
            Material m = Material.matchMaterial(material);
            if (m != null) {
                return Component.translatable(m.translationKey());
            }
        }
        return messages.get(viewer, "name." + e.shortName());
    }

    static boolean fits(Exhibit e, ItemStack item) {
        return item != null && !item.isEmpty() && Accepts.matches(e.accepts(), item.getType().name());
    }

    /** The item in the player's hand goes on display at {@code e} in their own room {@code room}. Player's thread. */
    boolean donate(Player player, int room, Exhibit e) {
        UUID owner = index.ownerOf(room);
        if (!player.getUniqueId().equals(owner)) {
            player.sendMessage(messages.get(player, "exhibit.not-owner"));
            return false;
        }
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (!fits(e, hand)) {
            player.sendMessage(messages.get(player, "exhibit.wrong-item", Placeholder.component("item", name(player, e))));
            return false;
        }
        RoomData data = store.get(owner);
        ItemStack original = hand.clone();
        ItemStack one = hand.asOne();
        if (!data.donate(e.id(), one.serializeAsBytes(), System.currentTimeMillis())) {
            player.sendMessage(messages.get(player, "exhibit.already"));
            return false;
        }
        player.getInventory().setItemInMainHand(hand.getAmount() > 1 ? hand.subtract(1) : null);
        try {
            store.save(owner);
        } catch (IOException ex) {
            data.take(e.id());
            player.getInventory().setItemInMainHand(original);
            log.warning("museum: cannot save a donation of " + player.getName() + ": " + ex.getMessage());
            player.sendMessage(messages.get(player, "exhibit.save-failed"));
            return false;
        }
        player.saveData();
        display.onRoom(room, () -> display.refresh(room, e));
        score(owner);
        SurvivalUi.get().play(player, UiSound.CLAIM);
        player.sendMessage(messages.get(player, "exhibit.donated", Placeholder.component("item", name(player, e)),
                Placeholder.unparsed("points", Integer.toString(e.points()))));
        return true;
    }

    /** The item of {@code e} comes off display and back into the owner's inventory. Player's thread. */
    boolean take(Player player, Exhibit e) {
        UUID owner = player.getUniqueId();
        RoomData data = store.get(owner);
        RoomData.Stored stored = data.get(e.id());
        if (stored == null) {
            player.sendMessage(messages.get(player, "exhibit.nothing"));
            return false;
        }
        if (player.getInventory().firstEmpty() < 0) {
            player.sendMessage(messages.get(player, "exhibit.full"));
            return false;
        }
        byte[] bytes = data.take(e.id());
        if (bytes == null) {
            return false;
        }
        try {
            store.save(owner);
        } catch (IOException ex) {
            data.donate(e.id(), bytes, stored.time());
            log.warning("museum: cannot save a take-back of " + player.getName() + ": " + ex.getMessage());
            player.sendMessage(messages.get(player, "exhibit.save-failed"));
            return false;
        }
        Map<Integer, ItemStack> left = player.getInventory().addItem(ItemStack.deserializeBytes(bytes));
        if (!left.isEmpty()) {
            // cannot happen after the free-slot check; keep the item on display rather than lose it
            data.donate(e.id(), bytes, stored.time());
            store.saveQuietly(owner);
            player.sendMessage(messages.get(player, "exhibit.full"));
            return false;
        }
        player.saveData();
        int room = data.room();
        if (room >= 0) {
            display.onRoom(room, () -> display.refresh(room, e));
        }
        score(owner);
        SurvivalUi.get().play(player, UiSound.DELIVER);
        player.sendMessage(messages.get(player, "exhibit.taken", Placeholder.component("item", name(player, e))));
        return true;
    }

    /** Every stored item of {@code owner} back to {@code target} (admin); what does not fit drops at their feet. */
    int returnAll(UUID owner, Player target) {
        RoomData data = store.get(owner);
        List<ItemStack> items = new ArrayList<>();
        List<String> ids = new ArrayList<>(data.snapshot().keySet());
        for (String id : ids) {
            byte[] bytes = data.take(id);
            if (bytes != null) {
                items.add(ItemStack.deserializeBytes(bytes));
            }
        }
        try {
            store.save(owner);
        } catch (IOException ex) {
            log.warning("museum: cannot save after returning items: " + ex.getMessage());
        }
        for (ItemStack item : items) {
            target.getInventory().addItem(item).values().forEach(left -> target.getWorld().dropItemNaturally(target.getLocation(), left));
        }
        target.saveData();
        int room = data.room();
        if (room >= 0) {
            display.onRoom(room, () -> book.all().forEach(e -> display.refresh(room, e)));
        }
        score(owner);
        return items.size();
    }

    void score(UUID owner) {
        RoomData data = store.get(owner);
        index.score(owner, data.score(book), data.filled(book));
    }

    /** Starts or stops the record of a disc exhibit for everyone in the room. */
    void toggleMusic(int room, Exhibit e) {
        display.onRoom(room, () -> {
            int[] o = rooms.origin(room);
            for (int[] hit : e.hits()) {
                Block block = rooms.world().getBlockAt(o[0] + hit[0], o[1] + hit[1], o[2] + hit[2]);
                if (block.getState() instanceof Jukebox jukebox && jukebox.hasRecord()) {
                    if (jukebox.isPlaying()) {
                        jukebox.stopPlaying();
                    } else {
                        jukebox.startPlaying();
                    }
                }
            }
        });
    }

    static boolean isDisc(Exhibit e) {
        return e.id().startsWith("records.");
    }
}
