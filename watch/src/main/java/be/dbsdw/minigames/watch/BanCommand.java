package be.dbsdw.minigames.watch;

import com.google.gson.JsonObject;
import java.util.regex.Pattern;

/**
 * A ban or unban that a staff member gave in the review bot or on the staff site, to run as a LiteBans console
 * command in that staff member's name. Everything is checked before it becomes a command line: names, duration and
 * reason. A new ban on a player who is already banned replaces the old one (LiteBans' default without {@code -N}),
 * which is how the site changes a ban's length.
 *
 * @param unban    true for {@code litebans:unban}
 * @param duration a LiteBans time such as {@code 30d}, or {@code permanent} (empty for an unban)
 */
public record BanCommand(String id, String caseId, String player, String staff, String duration, String reason,
                         boolean unban) {
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");
    private static final Pattern DURATION = Pattern.compile("permanent|\\d{1,4}[smhdwMy]");
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_.-]{1,80}");

    /** Parses and checks a {@code ban} or {@code unban} command from the decider; null when anything is off. */
    public static BanCommand parse(JsonObject c) {
        boolean unban = "unban".equals(text(c, "type"));
        String id = text(c, "id");
        String caseId = text(c, "case");
        String player = text(c, "player");
        String staff = text(c, "staff");
        String duration = text(c, "duration");
        String reason = text(c, "reason").replaceAll("[^A-Za-z0-9 ,.()_:'-]", "").replace("--", "-").trim();
        if (!ID.matcher(id).matches() || !ID.matcher(caseId).matches() || !NAME.matcher(player).matches()
                || !NAME.matcher(staff).matches() || (!unban && !DURATION.matcher(duration).matches())
                || reason.isEmpty()) {
            return null;
        }
        return new BanCommand(id, caseId, player, staff, unban ? "" : duration,
                reason.length() > 100 ? reason.substring(0, 100) : reason, unban);
    }

    /** The console command line, e.g. {@code litebans:tempban Steve 30d Cheating --sender=MineBird3}. */
    public String commandLine() {
        if (unban) {
            return "litebans:unban " + player + " " + reason + " --sender=" + staff;
        }
        return duration.equals("permanent")
                ? "litebans:ban " + player + " " + reason + " --sender=" + staff
                : "litebans:tempban " + player + " " + duration + " " + reason + " --sender=" + staff;
    }

    private static String text(JsonObject c, String key) {
        return c.has(key) && c.get(key).isJsonPrimitive() ? c.get(key).getAsString() : "";
    }
}
