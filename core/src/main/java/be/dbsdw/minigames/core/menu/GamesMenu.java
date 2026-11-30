package be.dbsdw.minigames.core.menu;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.core.api.GameType;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/** Chest menu with one icon per registered game. */
public final class GamesMenu implements InventoryHolder {
    private static final int SIZE = 27;
    private static final int FIRST_SLOT = 10;
    /** The progress button, bottom middle. */
    private static final int PROGRESS_SLOT = 22;

    private final Inventory inventory;
    private final Map<Integer, String> gameBySlot = new HashMap<>();

    private GamesMenu(Player viewer, MenuModel model, LangMessages messages) {
        inventory = Bukkit.createInventory(this, SIZE, messages.get(viewer, "menu.games.title"));
        int slot = FIRST_SLOT;
        for (GameType game : model.games()) {
            if (slot >= SIZE) {
                break;
            }
            ItemStack icon = game.iconItem();
            ItemMeta meta = icon.getItemMeta();
            meta.itemName(game.displayName());
            icon.setItemMeta(meta);
            inventory.setItem(slot, icon);
            gameBySlot.put(slot, game.id());
            slot++;
        }
        ItemStack progress = ItemStack.of(Material.EXPERIENCE_BOTTLE);
        progress.editMeta(m -> {
            m.itemName(messages.get(viewer, "menu.games.progress"));
            m.lore(List.of(messages.get(viewer, "menu.games.progress-lore")));
        });
        inventory.setItem(PROGRESS_SLOT, progress);
    }

    public static void open(Player player, MenuModel model, LangMessages messages) {
        player.openInventory(new GamesMenu(player, model, messages).inventory);
    }

    boolean isProgress(int slot) {
        return slot == PROGRESS_SLOT;
    }

    Optional<String> gameAt(int slot) {
        return Optional.ofNullable(gameBySlot.get(slot));
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
