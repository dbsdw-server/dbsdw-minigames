package be.dbsdw.minigames.pulse;

import java.util.Locale;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.Tag;

/** Plain rules that turn raw events into counter keys. No server state, so they are easy to test. */
final class Categories {
    private Categories() {}

    /** Commands whose arguments are private text or names: only "msg" is counted, never what follows. */
    static final Set<String> MESSAGE_COMMANDS = Set.of("msg", "tell", "w", "whisper", "m", "r", "reply", "mail",
            "emsg", "etell", "ewhisper", "er", "ereply");
    /** Commands that carry a password: never recorded at all. */
    static final Set<String> SECRET_COMMANDS = Set.of("login", "l", "log", "register", "reg", "changepassword",
            "changepass", "cp", "unregister", "email", "2fa", "totp", "authme", "premium", "cracked");
    private static final int MAX_KEY = 80;

    /**
     * The counter key for a command that exists and is allowed: {@code cmd:<name>} or {@code cmd:<name> <sub>} when
     * {@code sub} is a plain word listed in {@code withSub}. {@code name} must be the command's main name.
     */
    static String commandKey(String name, String[] args, Set<String> withSub) {
        String n = clean(name);
        if (withSub.contains(n) && args.length > 0) {
            String sub = clean(args[0]);
            if (!sub.isEmpty() && sub.matches("[a-z]{1,20}")) {
                return trim("cmd:" + n + " " + sub);
            }
        }
        return trim("cmd:" + n);
    }

    /** A typed command label as a key part: lower case, namespace dropped ("minecraft:tp" -> "tp"). */
    static String clean(String label) {
        String s = label.toLowerCase(Locale.ROOT);
        int colon = s.indexOf(':');
        if (colon >= 0) {
            s = s.substring(colon + 1);
        }
        return s.replaceAll("[^a-z0-9_./-]", "");
    }

    /** Splits "/home base 2" into label "home" and args ["base", "2"]. */
    static String[] split(String message) {
        String m = message.startsWith("/") ? message.substring(1) : message;
        return m.trim().split("\\s+");
    }

    static String breakKey(Material m) {
        if (isOre(m)) {
            return "break:ore";
        }
        if (Tag.LOGS.isTagged(m)) {
            return "break:wood";
        }
        if (Tag.CROPS.isTagged(m)) {
            return "break:crop";
        }
        if (isTerrain(m)) {
            return "break:terrain";
        }
        return "break:other";
    }

    static String placeKey(Material m) {
        if (Tag.CROPS.isTagged(m) || m == Material.FARMLAND) {
            return "place:farm";
        }
        if (isTerrain(m)) {
            return "place:other";
        }
        return "place:building";
    }

    static boolean isOre(Material m) {
        return m.name().endsWith("_ORE") || m == Material.ANCIENT_DEBRIS;
    }

    static boolean isTerrain(Material m) {
        return Tag.BASE_STONE_OVERWORLD.isTagged(m) || Tag.BASE_STONE_NETHER.isTagged(m) || Tag.DIRT.isTagged(m)
                || Tag.SAND.isTagged(m) || m == Material.GRAVEL || m == Material.GRASS_BLOCK
                || m == Material.COBBLESTONE || m == Material.COBBLED_DEEPSLATE || m == Material.SNOW_BLOCK
                || m == Material.SNOW || m == Material.CLAY || m == Material.END_STONE;
    }

    /**
     * The kind of kick from its reason text, so the analysis can tell an anticheat kick from a staff ban without
     * storing the full text: anticheat, ban, staff, afk, restart, client (the server refused the client's packets) or
     * other.
     */
    static String kickClass(String reason) {
        String r = reason == null ? "" : reason.toLowerCase(Locale.ROOT);
        if (r.contains("vulcan") || r.contains("cheat") || r.contains("unfair advantage") || r.contains("flying is not")) {
            return "anticheat";
        }
        if (r.contains("banned") || r.contains("verbannen") || r.contains("ban ")) {
            return "ban";
        }
        if (r.contains("invalid") && (r.contains("packet") || r.contains("move")) || r.contains("illegal characters")
                || r.contains("too many packets")) {
            return "client";
        }
        if (r.contains("afk") || r.contains("idle")) {
            return "afk";
        }
        if (r.contains("restart") || r.contains("shutting down") || r.contains("server closed") || r.contains("herstart")) {
            return "restart";
        }
        if (r.contains("kicked") || r.contains("staff") || r.contains("gekickt")) {
            return "staff";
        }
        return "other";
    }

    private static String trim(String key) {
        return key.length() <= MAX_KEY ? key : key.substring(0, MAX_KEY);
    }
}
