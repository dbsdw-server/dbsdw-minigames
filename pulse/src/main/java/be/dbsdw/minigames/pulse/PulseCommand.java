package be.dbsdw.minigames.pulse;

import be.dbsdw.minigames.lang.LangMessages;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * {@code /pulse optout | optin} for every player (stop or restart the recording; optout deletes what was kept), and
 * for staff {@code /pulse <player>} (the short card, with a link to staff.dbsdw.com) and {@code /pulse status}.
 */
final class PulseCommand implements BasicCommand {
    static final String STAFF = "dbsdw.pulse.staff";
    private final PulsePlugin plugin;
    private final LangMessages messages;

    PulseCommand(PulsePlugin plugin, LangMessages messages) {
        this.plugin = plugin;
        this.messages = messages;
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        CommandSender sender = source.getSender();
        boolean staff = sender.hasPermission(STAFF);
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "optout", "optin" -> {
                if (sender instanceof Player p) {
                    optOut(p, sub.equals("optout"));
                } else {
                    sender.sendMessage("Only players can opt out.");
                }
            }
            case "status" -> {
                if (!staff) {
                    sender.sendMessage(messages.get(sender, "pulse.usage"));
                    return;
                }
                Sessions s = plugin.sessions();
                sender.sendMessage("DbsdwPulse on " + s.server() + ": " + s.all().size() + " sessions running, "
                        + s.sent() + " sent, " + s.outboxSize() + " waiting in the outbox"
                        + (!s.connected() ? " (no decider url: stub mode)" : s.down() ? " (decider unreachable)" : "") + ".");
                AuthWatch a = plugin.auth();
                sender.sendMessage(a == null ? "Login watch: off (no AuthMe here)." : "Login watch: " + a.watching()
                        + " visits at the login screen or online, " + a.sent() + " sent, " + a.failed() + " failed.");
            }
            case "" -> sender.sendMessage(messages.get(sender, staff ? "pulse.usage-staff" : "pulse.usage"));
            default -> {
                if (!staff) {
                    sender.sendMessage(messages.get(sender, "pulse.usage"));
                    return;
                }
                card(sender, args[0]);
            }
        }
    }

    @Override
    public Collection<String> suggest(CommandSourceStack source, String[] args) {
        if (args.length > 1) {
            return List.of();
        }
        String prefix = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String s : List.of("optout", "optin")) {
            if (s.startsWith(prefix)) {
                out.add(s);
            }
        }
        if (source.getSender().hasPermission(STAFF)) {
            if ("status".startsWith(prefix)) {
                out.add("status");
            }
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                    out.add(p.getName());
                }
            }
        }
        return out;
    }

    private void optOut(Player player, boolean out) {
        plugin.optOut(player, out);
        PulseClient client = plugin.client();
        if (client == null) {
            player.sendMessage(messages.get(player, out ? "pulse.optout-done" : "pulse.optin-done"));
            return;
        }
        JsonObject body = new JsonObject();
        body.addProperty("uuid", player.getUniqueId().toString());
        body.addProperty("name", player.getName());
        body.addProperty("on", out);
        client.post("pulse/optout", body).whenComplete((r, e) -> {
            if (e == null) {
                plugin.refreshPlan(player.getUniqueId(), player.getName(), 1); // removes (or brings back) the Plan tab
            }
            player.getScheduler().run(plugin, t -> player.sendMessage(messages.get(player, e != null
                    ? "pulse.optout-failed" : out ? "pulse.optout-done" : "pulse.optin-done")), null);
        });
    }

    private void card(CommandSender sender, String name) {
        PulseClient client = plugin.client();
        if (client == null) {
            sender.sendMessage("DbsdwPulse has no decider url (stub mode): no cards.");
            return;
        }
        client.card(name).whenComplete((c, e) -> {
            if (e != null) {
                sender.sendMessage(messages.get(sender, "pulse.card.failed"));
                return;
            }
            if (!c.has("uuid")) {
                sender.sendMessage(messages.get(sender, "pulse.card.unknown", Placeholder.unparsed("player", name)));
                return;
            }
            String uuid = c.get("uuid").getAsString();
            sender.sendMessage(messages.get(sender, "pulse.card.head", Placeholder.unparsed("player", str(c, "name")),
                    Placeholder.unparsed("status", str(c, "status_label")), Placeholder.unparsed("why", str(c, "why"))));
            sender.sendMessage(messages.get(sender, "pulse.card.play", Placeholder.unparsed("days", str(c, "days_14")),
                    Placeholder.unparsed("hours", str(c, "hours_30")),
                    Placeholder.unparsed("risk", c.has("risk") && !c.get("risk").isJsonNull()
                            ? Math.round(c.get("risk").getAsDouble() * 100) + "%" : "–")));
            if (has(c, "lockout")) {
                sender.sendMessage(messages.get(sender, "pulse.card.lockout", Placeholder.unparsed("player", str(c, "name")),
                        Placeholder.unparsed("attempts", str(c, "lockout_attempts"))));
            }
            if (has(c, "stop_reason")) {
                sender.sendMessage(messages.get(sender, "pulse.card.stop", Placeholder.unparsed("reason", str(c, "stop_reason"))));
            }
            if (has(c, "stay_reason")) {
                sender.sendMessage(messages.get(sender, "pulse.card.stay", Placeholder.unparsed("reason", str(c, "stay_reason"))));
            }
            if (c.has("friends") && c.getAsJsonArray("friends").size() > 0) {
                List<String> f = new ArrayList<>();
                for (JsonElement x : c.getAsJsonArray("friends")) {
                    f.add(x.getAsString());
                }
                sender.sendMessage(messages.get(sender, "pulse.card.friends", Placeholder.unparsed("friends", String.join(", ", f))));
            }
            String url = plugin.siteUrl() + "/pulse/players/" + uuid;
            sender.sendMessage(messages.get(sender, "pulse.card.link")
                    .clickEvent(ClickEvent.openUrl(url)).hoverEvent(Component.text(url)));
        });
    }

    private static boolean has(JsonObject o, String key) {
        return o.has(key) && !o.get(key).isJsonNull();
    }

    private static String str(JsonObject o, String key) {
        return has(o, key) ? o.get(key).getAsString() : "–";
    }
}
