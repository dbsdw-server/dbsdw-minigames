package be.dbsdw.minigames.pulse;

import be.dbsdw.minigames.lang.LangMessages;
import com.google.gson.JsonObject;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

/**
 * The one question Pulse asks players: someone back after two weeks or more sees "Welcome back! Why were you away?"
 * with the same reasons the model chooses from, one click, skippable. The answers measure whether the model is
 * right. The dialog waits for the player's first real move or command after joining, so it never appears on top of
 * the login screen; the decider makes sure it is asked once per break.
 */
final class WelcomeBack implements Listener {
    static final List<String> REASONS = List.of("progress_wall", "friends_left", "frustration", "lag_or_technical",
            "false_alarm_kick", "losing_streak", "confused_start", "outside_game", "sanction", "other");
    private static final long SETTLE_MS = 5_000;
    private static final ClickCallback.Options CLICKS = ClickCallback.Options.builder().uses(1)
            .lifetime(Duration.ofMinutes(30)).build();

    private record Pending(int days, long since) {}

    private final Plugin plugin;
    private final LangMessages messages;
    private final PulseClient client;
    private final Logger log;
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();

    WelcomeBack(Plugin plugin, LangMessages messages, PulseClient client, Logger log) {
        this.plugin = plugin;
        this.messages = messages;
        this.client = client;
        this.log = log;
    }

    void due(UUID id, int days) {
        pending.put(id, new Pending(days, System.currentTimeMillis()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (!pending.isEmpty() && event.hasChangedBlock()) {
            maybeShow(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        String label = Categories.clean(Categories.split(event.getMessage())[0]);
        if (!pending.isEmpty() && !Categories.SECRET_COMMANDS.contains(label)) {
            maybeShow(event.getPlayer());
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        pending.remove(event.getPlayer().getUniqueId());
    }

    private void maybeShow(Player player) {
        Pending p = pending.get(player.getUniqueId());
        if (p == null || System.currentTimeMillis() - p.since() < SETTLE_MS || pending.remove(player.getUniqueId()) == null) {
            return;
        }
        // A short delay so the dialog does not cut into whatever the player just started.
        player.getScheduler().runDelayed(plugin, t -> show(player, p.days()), null, 40);
    }

    void show(Player player, int days) {
        List<ActionButton> buttons = new ArrayList<>();
        for (String reason : REASONS) {
            buttons.add(button(player, "welcome-back.reason." + reason, reason));
        }
        buttons.add(button(player, "welcome-back.skip", "skip"));
        DialogBase base = DialogBase.builder(messages.get(player, "welcome-back.title"))
                .canCloseWithEscape(true)
                .pause(false)
                .afterAction(DialogBase.DialogAfterAction.NONE)
                .body(List.of(DialogBody.plainMessage(messages.get(player, "welcome-back.text",
                        Placeholder.unparsed("days", Integer.toString(days))), 300)))
                .build();
        player.showDialog(Dialog.create(f -> f.empty().base(base)
                .type(DialogType.multiAction(buttons).columns(2).build())));
    }

    private ActionButton button(Player player, String key, String value) {
        return ActionButton.builder(messages.get(player, key)).width(150)
                .action(DialogAction.customClick((response, audience) -> {
                    if (audience instanceof Player p) {
                        p.getScheduler().run(plugin, t -> answer(p, value), null);
                    }
                }, CLICKS))
                .build();
    }

    private void answer(Player player, String value) {
        player.closeDialog();
        if (!value.equals("skip")) {
            player.sendMessage(messages.get(player, "welcome-back.thanks"));
        }
        if (client == null) {
            return;
        }
        JsonObject body = new JsonObject();
        body.addProperty("uuid", player.getUniqueId().toString());
        body.addProperty("value", value);
        client.post("pulse/label", body).exceptionally(e -> {
            log.warning("Pulse: could not store " + player.getName() + "'s welcome-back answer: " + e.getMessage());
            return null;
        });
    }
}
