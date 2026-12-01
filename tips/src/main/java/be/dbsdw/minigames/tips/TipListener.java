package be.dbsdw.minigames.tips;

import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerBedEnterEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/** The events tips react to: join/quit, commands, deaths, beds, PvP and chat (activity). */
final class TipListener implements Listener {
    private final TipService service;
    private final boolean welcomeOnJoin;

    /** {@code welcomeOnJoin}: open the Welcome on join (no AuthMe); with AuthMe it opens on its login event. */
    TipListener(TipService service, boolean welcomeOnJoin) {
        this.service = service;
        this.welcomeOnJoin = welcomeOnJoin;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        service.start(event.getPlayer());
        if (welcomeOnJoin) {
            service.welcome(event.getPlayer());
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        service.stop(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        service.command(event.getPlayer(), event.getMessage());
    }

    @EventHandler
    public void onChat(AsyncChatEvent event) {
        service.activity(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        Player dead = event.getPlayer();
        service.queue(dead, "back");
        service.queue(dead, "student");
        Player killer = dead.getKiller();
        if (killer != null && !killer.equals(dead)) {
            service.queue(dead, "bounty");
            // The killer may be on another region's thread (Folia).
            killer.getScheduler().run(service.plugin(), task -> service.queue(killer, "bounty"), null);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBed(PlayerBedEnterEvent event) {
        service.queue(event.getPlayer(), "sethome");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPvp(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) {
            return;
        }
        Player attacker = event.getDamager() instanceof Player p ? p
                : event.getDamager() instanceof Projectile proj && proj.getShooter() instanceof Player shooter ? shooter : null;
        if (attacker == null || attacker.equals(victim)) {
            return;
        }
        service.combat(victim);
        service.combat(attacker);
    }
}
