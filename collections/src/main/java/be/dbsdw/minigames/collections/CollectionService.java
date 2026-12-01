package be.dbsdw.minigames.collections;

import be.dbsdw.minigames.progress.ProgressService;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/** Collection actions for one player, on that player's thread: views, discovering from the inventory, claiming. */
final class CollectionService {
    private final Plugin plugin;
    private final CollectionStore store;
    private final ProgressService progress;
    private volatile CollectionBook book;

    CollectionService(Plugin plugin, CollectionStore store, ProgressService progress, CollectionBook book) {
        this.plugin = plugin;
        this.store = store;
        this.progress = progress;
        this.book = book;
    }

    void reload(CollectionBook newBook) {
        book = newBook;
    }

    CollectionBook book() {
        return book;
    }

    CollectionProgress data(Player player) {
        return store.get(player.getUniqueId());
    }

    View view(Player player) {
        return View.of(book, data(player), progress.stats(player));
    }

    /** Marks every entry whose item the player carries as discovered; returns the new ones. */
    List<Entry> discoverInventory(Player player) {
        CollectionProgress data = data(player);
        List<Entry> found = new ArrayList<>();
        for (ItemStack item : player.getInventory().getContents()) {
            if (item == null || item.isEmpty()) {
                continue;
            }
            for (Entry entry : book.forItem(item.getType().name())) {
                if (data.discover(entry.id())) {
                    found.add(entry);
                }
            }
        }
        return found;
    }

    /** Pays every level reached but not claimed; returns how many levels were claimed. */
    int claim(Player player, Entry entry) {
        View view = view(player);
        CollectionProgress data = data(player);
        int from = data.claimed(entry.id());
        int to = view.level(entry);
        if (to <= from || !data.claim(entry.id(), from, to)) {
            return 0;
        }
        long money = 0;
        for (int level = from; level < to; level++) {
            money += entry.money()[level];
        }
        pay(player, money);
        plugin.getLogger().info(player.getName() + " claimed " + entry.id() + " levels " + (from + 1) + "-" + to + " (" + money + ")");
        return to - from;
    }

    /** The one-time bonus for discovering a whole category; false when not complete or already claimed. */
    boolean claimCategory(Player player, CollectionBook.Category category) {
        if (!view(player).complete(category.key()) || !data(player).claimCategory(category.key())) {
            return false;
        }
        pay(player, category.completeMoney());
        return true;
    }

    private void pay(Player player, long money) {
        if (money <= 0) {
            return;
        }
        String command = plugin.getConfig().getString("money-command", "eco give <player> <amount>")
                .replace("<player>", player.getName()).replace("<amount>", Long.toString(money));
        Bukkit.getGlobalRegionScheduler().execute(plugin, () -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command));
    }
}
