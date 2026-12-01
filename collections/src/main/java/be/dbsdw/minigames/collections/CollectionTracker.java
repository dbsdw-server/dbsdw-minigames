package be.dbsdw.minigames.collections;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.survivalcore.SurvivalUi;
import be.dbsdw.minigames.survivalcore.UiSound;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Runs on DbsdwProgress's checks, at most once per {@link #INTERVAL_MS} per player (there are hundreds of entries):
 * discovers what the player carries or has collected, and tells about new finds and new levels.
 */
final class CollectionTracker implements Listener {
    static final long INTERVAL_MS = 10_000;
    private static final int NAMED = 3;

    private final CollectionService service;
    private final LangMessages messages;
    private final Map<UUID, Long> last = new ConcurrentHashMap<>();

    CollectionTracker(CollectionService service, LangMessages messages) {
        this.service = service;
        this.messages = messages;
    }

    void check(Player player) {
        long now = System.currentTimeMillis();
        Long before = last.get(player.getUniqueId());
        if (before != null && now - before < INTERVAL_MS) {
            return;
        }
        boolean first = before == null;
        last.put(player.getUniqueId(), now);
        CollectionProgress data = service.data(player);
        List<Entry> found = new ArrayList<>(service.discoverInventory(player));
        View view = service.view(player);
        int levelUps = 0;
        for (Entry entry : service.book().all()) {
            if (view.discovered(entry) && data.discover(entry.id())) {
                found.add(entry);
            }
            int level = view.level(entry);
            if (level > data.announced(entry.id())) {
                data.announce(entry.id(), level);
                levelUps++;
            }
        }
        if (first) {
            int claimable = view.totalClaimable();
            if (claimable > 0) {
                player.sendMessage(messages.get(player, "tracker.summary", Placeholder.unparsed("count", Integer.toString(claimable)))
                        .clickEvent(ClickEvent.runCommand("/collections"))
                        .hoverEvent(HoverEvent.showText(messages.get(player, "tracker.open-hover"))));
            }
            return;
        }
        for (int i = 0; i < found.size() && i < NAMED; i++) {
            player.sendMessage(messages.get(player, "tracker.discovered", Placeholder.component("item", Names.name(found.get(i)))));
        }
        if (found.size() > NAMED) {
            player.sendMessage(messages.get(player, "tracker.discovered-more", Placeholder.unparsed("count", Integer.toString(found.size() - NAMED))));
        }
        if (levelUps > 0) {
            player.sendMessage(messages.get(player, "tracker.levels", Placeholder.unparsed("count", Integer.toString(levelUps)))
                    .append(Component.space())
                    .append(messages.get(player, "tracker.claim-button").clickEvent(ClickEvent.runCommand("/collections"))));
        }
        if (!found.isEmpty() || levelUps > 0) {
            SurvivalUi.get().play(player, UiSound.PROGRESS);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        last.remove(event.getPlayer().getUniqueId());
    }
}
