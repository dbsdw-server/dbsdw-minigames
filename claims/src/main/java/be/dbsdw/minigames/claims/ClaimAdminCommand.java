package be.dbsdw.minigames.claims;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** {@code /claimadmin}: staff tools. Every change is pushed to the decider and logged there. */
final class ClaimAdminCommand implements BasicCommand {
    private final Claims c;
    private final CombatListener combat;
    private final OfferService offers;

    ClaimAdminCommand(Claims claims, CombatListener combat, OfferService offers) {
        this.c = claims;
        this.combat = combat;
        this.offers = offers;
    }

    @Override
    public String permission() {
        return "dbsdw.claims.admin";
    }

    private OwnerId ownerOfName(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            return c.ownerOf(online);
        }
        OfflinePlayer op = Bukkit.getOfflinePlayerIfCached(name);
        return op == null ? null : c.teams.ownerOf(op.getUniqueId());
    }

    private void say(CommandSender s, String text) {
        s.sendMessage(Component.text(text));
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        CommandSender s = source.getSender();
        if (args.length == 0) {
            say(s, "/claimadmin info <player> | status <player> <claimed|unclaimed|unclaiming> | give <player> (your chunk)"
                    + " | remove [world cx cz] | combat <player> | bypass");
            return;
        }
        long now = System.currentTimeMillis();
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "info" -> {
                OwnerId o = args.length > 1 ? ownerOfName(args[1]) : s instanceof Player p ? c.ownerAt(p.getLocation()) : null;
                if (o == null) {
                    say(s, "Unknown player, or no claim here.");
                    return;
                }
                say(s, o.id() + " (" + c.ownerName(o) + "): " + c.book.status(o) + ", " + c.book.chunks(o).size() + " chunks "
                        + c.book.chunks(o) + ", raid cooldown until " + c.book.raidBlockedUntil(o) + ", offers "
                        + c.book.offers(o, now).size());
            }
            case "status" -> {
                if (args.length < 3) {
                    say(s, "/claimadmin status <player> <claimed|unclaimed|unclaiming>");
                    return;
                }
                OwnerId o = ownerOfName(args[1]);
                if (o == null) {
                    say(s, "Unknown player.");
                    return;
                }
                Status st;
                try {
                    st = Status.valueOf(args[2].toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException e) {
                    say(s, "claimed, unclaimed or unclaiming");
                    return;
                }
                c.book.adminStatus(o, st, now);
                c.plugin.changed();
                say(s, c.ownerName(o) + " is now " + st);
                log(s, "status " + o.id() + " " + st);
            }
            case "give" -> {
                if (!(s instanceof Player p) || args.length < 2) {
                    say(s, "/claimadmin give <player> (in game: gives the chunk you stand in)");
                    return;
                }
                OwnerId o = ownerOfName(args[1]);
                if (o == null) {
                    say(s, "Unknown player.");
                    return;
                }
                ChunkKey k = ChunkKey.of(p.getLocation());
                ClaimBook.Result r = c.book.forceClaim(o, List.of(k), now);
                c.plugin.changed();
                say(s, r + ": " + k.encode() + " -> " + c.ownerName(o));
                log(s, "give " + k.encode() + " " + o.id() + " " + r);
            }
            case "remove" -> {
                ChunkKey k;
                if (args.length >= 4) {
                    try {
                        k = new ChunkKey(args[1], Integer.parseInt(args[2]), Integer.parseInt(args[3]));
                    } catch (IllegalArgumentException e) {
                        say(s, "/claimadmin remove <world> <cx> <cz>");
                        return;
                    }
                } else if (s instanceof Player p) {
                    k = ChunkKey.of(p.getLocation());
                } else {
                    say(s, "/claimadmin remove <world> <cx> <cz>");
                    return;
                }
                OwnerId was = c.book.removeChunk(k);
                c.plugin.changed();
                say(s, was == null ? "Not claimed: " + k.encode() : "Removed " + k.encode() + " from " + c.ownerName(was));
                log(s, "remove " + k.encode() + " " + was);
            }
            case "combat" -> {
                Player t = args.length > 1 ? Bukkit.getPlayerExact(args[1]) : null;
                if (t == null) {
                    say(s, "Player not online.");
                    return;
                }
                combat.clear(t);
                say(s, "Combat cleared for " + t.getName());
            }
            case "bypass" -> {
                if (!(s instanceof Player p)) {
                    return;
                }
                UUID id = p.getUniqueId();
                boolean on = c.bypass.add(id) || !c.bypass.remove(id);
                say(s, "Claim bypass " + (on ? "ON: you can change claimed land." : "OFF."));
                log(s, "bypass " + on);
            }
            default -> say(s, "Unknown subcommand.");
        }
    }

    private void log(CommandSender s, String what) {
        offers.log(s.getName(), what);
    }

    @Override
    public Collection<String> suggest(CommandSourceStack source, String[] args) {
        if (args.length <= 1) {
            String a = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
            return List.of("info", "status", "give", "remove", "combat", "bypass").stream().filter(x -> x.startsWith(a)).toList();
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("status")) {
            return List.of("claimed", "unclaimed", "unclaiming");
        }
        if (args.length == 2) {
            return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        }
        return List.of();
    }
}
