package be.dbsdw.minigames.quests;

import be.dbsdw.minigames.progress.ProgressService;
import be.dbsdw.minigames.progress.StatSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/** Quest actions for one player, called on that player's thread: snapshots, handing in items, claiming rewards. */
final class QuestService {
    private final Plugin plugin;
    private final PlayerStore store;
    private final ProgressService progress;
    private volatile QuestBook book;
    private volatile String moneyCommand;
    private volatile String perkCommand;

    QuestService(Plugin plugin, PlayerStore store, ProgressService progress, QuestBook book) {
        this.plugin = plugin;
        this.store = store;
        this.progress = progress;
        this.book = book;
        reloadConfig();
    }

    void reload(QuestBook newBook) {
        this.book = newBook;
        reloadConfig();
    }

    private void reloadConfig() {
        moneyCommand = plugin.getConfig().getString("money-command", "eco give <player> <amount>");
        perkCommand = plugin.getConfig().getString("perk-command", "lp user <player> permission set <permission> true");
    }

    QuestBook book() {
        return book;
    }

    PlayerProgress progress(Player player) {
        return store.get(player.getUniqueId());
    }

    Snapshot snapshot(Player player) {
        StatSource stats = progress.stats(player);
        return Snapshot.of(book, progress(player), stats, progress.rules().rank(stats));
    }

    /** How many plain items of {@code material} the player carries (renamed or enchanted ones do not count). */
    static int plainCount(Player player, Material material) {
        int count = 0;
        for (ItemStack item : player.getInventory().getStorageContents()) {
            if (item != null && item.getType() == material && !item.hasItemMeta()) {
                count += item.getAmount();
            }
        }
        return count;
    }

    /** Hands in what is still needed of a deliver goal; returns how many were taken (0 when nothing could be). */
    int deliver(Player player, Quest quest, Goal goal) {
        Snapshot snapshot = snapshot(player);
        if (goal.kind() != Goal.Kind.DELIVER || snapshot.state(quest) != Snapshot.State.ACTIVE) {
            return 0;
        }
        PlayerProgress data = progress(player);
        long needed = goal.amount() - data.delivered(quest.id(), goal.id());
        Material material = Material.matchMaterial(goal.subject());
        if (needed <= 0 || material == null) {
            return 0;
        }
        int take = (int) Math.min(needed, plainCount(player, material));
        int left = take;
        ItemStack[] contents = player.getInventory().getStorageContents();
        for (int i = 0; i < contents.length && left > 0; i++) {
            ItemStack item = contents[i];
            if (item != null && item.getType() == material && !item.hasItemMeta()) {
                int used = Math.min(left, item.getAmount());
                item.setAmount(item.getAmount() - used);
                contents[i] = item.getAmount() <= 0 ? null : item;
                left -= used;
            }
        }
        player.getInventory().setStorageContents(contents);
        if (take > 0) {
            data.deliver(quest.id(), goal.id(), take);
        }
        return take;
    }

    /** Gives the reward of a complete quest once; false when it is not ready or already claimed. */
    boolean claim(Player player, Quest quest) {
        if (snapshot(player).state(quest) != Snapshot.State.READY || !progress(player).claim(quest.id())) {
            return false;
        }
        Reward reward = quest.reward();
        for (Reward.Item entry : reward.items()) {
            Material material = Material.matchMaterial(entry.material());
            if (material == null) {
                continue;
            }
            int left = entry.amount();
            while (left > 0) {
                int stack = Math.min(left, material.getMaxStackSize());
                left -= stack;
                player.getInventory().addItem(new ItemStack(material, stack)).values()
                        .forEach(rest -> player.getWorld().dropItemNaturally(player.getLocation(), rest));
            }
        }
        List<String> commands = new ArrayList<>();
        if (reward.money() > 0) {
            commands.add(moneyCommand.replace("<amount>", Long.toString(reward.money())));
        }
        for (Reward.Perk perk : reward.perks()) {
            commands.add(perkCommand.replace("<permission>", perk.permission()));
        }
        commands.addAll(reward.commands());
        String name = player.getName();
        Bukkit.getGlobalRegionScheduler().execute(plugin, () -> {
            for (String command : commands) {
                String line = command.replace("<player>", name).replace("<uuid>", player.getUniqueId().toString());
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), line.startsWith("/") ? line.substring(1) : line);
            }
        });
        plugin.getLogger().info(name + " claimed quest " + quest.id() + " (" + quest.tier().name().toLowerCase(Locale.ROOT) + ")");
        return true;
    }
}
