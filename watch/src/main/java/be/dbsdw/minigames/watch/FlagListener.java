package be.dbsdw.minigames.watch;

import java.util.UUID;
import me.frep.vulcan.api.VulcanAPI;
import me.frep.vulcan.api.check.Check;
import me.frep.vulcan.api.event.VulcanPostFlagEvent;
import me.frep.vulcan.api.event.VulcanSetbackEvent;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

/**
 * Takes Vulcan's flags. The event is fired off the main thread, so the flag's own fields are copied at once
 * and the context is measured on the player's region thread.
 */
final class FlagListener implements Listener {
    private final Plugin plugin;
    private final WatchService service;
    private final ContextTracker tracker;
    private final boolean via;

    FlagListener(Plugin plugin, WatchService service, ContextTracker tracker, boolean via) {
        this.plugin = plugin;
        this.service = service;
        this.tracker = tracker;
        this.via = via;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSetback(VulcanSetbackEvent event) {
        tracker.setback(event.getPlayer().getUniqueId(), event.getTimestamp());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFlag(VulcanPostFlagEvent event) {
        Player player = event.getPlayer();
        Check check = event.getCheck();
        UUID id = player.getUniqueId();
        String name = player.getName();
        long time = event.getTimestamp();
        String checkName = check.getName() + " " + Character.toUpperCase(check.getDisplayType());
        String category = check.getCategory();
        int vl = check.getVl();
        int maxVl = check.getMaxVl();
        boolean experimental = check.isExperimental();
        String info = event.getInfo() == null ? "" : event.getInfo();
        Runnable unknown = () -> service.onFlag(id, name,
                new Flag(time, checkName, category, vl, maxVl, experimental, info, FlagContext.unknown()));
        boolean scheduled = player.getScheduler().run(plugin, task -> {
            FlagContext context;
            try {
                VulcanAPI vulcan = VulcanAPI.Factory.getApi();
                context = ContextReader.read(player, tracker.track(id), vulcan, via);
            } catch (RuntimeException e) {
                plugin.getLogger().warning("Cannot read the context of " + name + ": " + e);
                context = FlagContext.unknown();
            }
            service.onFlag(id, name, new Flag(time, checkName, category, vl, maxVl, experimental, info, context));
        }, unknown) != null;
        if (!scheduled) {
            unknown.run();
        }
    }
}
