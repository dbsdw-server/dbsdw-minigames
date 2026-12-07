package be.dbsdw.minigames.watch;

import com.google.gson.JsonObject;
import java.util.regex.Pattern;

/**
 * A ban that a staff member approved in the review bot, to run as a LiteBans console command in that staff
 * member's name. Everything is checked before it becomes a command line: names, duration and reason.
 *
 * @param duration a LiteBans time such as {@code 30d}, or {@code permanent}
 */
public record BanCommand(String id, String caseId, String player, String staff, String duration, String reason) {
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");
    private static final Pattern DURATION = Pattern.compile("permanent|\\d{1,4}[smhdwMy]");
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_.-]{1,80}");

    /** Parses and checks a {@code ban} command from the decider; null when anything is off. */
    public static BanCommand parse(JsonObject c) {
        String id = text(c, "id");
        String caseId = text(c, "case");
        String player = text(c, "player");
        String staff = text(c, "staff");
        String duration = text(c, "duration");
        String reason = text(c, "reason").replaceAll("[^A-Za-z0-9 ,.()_:'-]", "").replace("--", "-").trim();
        if (!ID.matcher(id).matches() || !ID.matcher(caseId).matches() || !NAME.matcher(player).matches()
                || !NAME.matcher(staff).matches() || !DURATION.matcher(duration).matches() || reason.isEmpty()) {
            return null;
        }
        return new BanCommand(id, caseId, player, staff, duration,
                reason.length() > 100 ? reason.substring(0, 100) : reason);
    }

    /** The console command line, e.g. {@code litebans:tempban Steve 30d Cheating --sender=MineBird3}. */
    public String commandLine() {
        return duration.equals("permanent")
                ? "litebans:ban " + player + " " + reason + " --sender=" + staff
                : "litebans:tempban " + player + " " + duration + " " + reason + " --sender=" + staff;
    }

    private static String text(JsonObject c, String key) {
        return c.has(key) && c.get(key).isJsonPrimitive() ? c.get(key).getAsString() : "";
    }
}
