package be.dbsdw.minigames.pulse;

import be.dbsdw.minigames.core.stats.StatsStore;
import be.dbsdw.minigames.progress.ProgressService;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/**
 * The optional plugins Pulse reads from. Each nested class is loaded by the JVM only when its plugin runs, so a
 * missing plugin never causes a NoClassDefFoundError.
 */
final class Hooks {
    private Hooks() {}

    /** PlaceholderAPI: values like quests claimed or collections discovered, from the config's placeholder list. */
    static final class Papi {
        private Papi() {}

        static Map<String, String> read(Player player, Map<String, String> placeholders) {
            Map<String, String> out = new HashMap<>();
            for (Map.Entry<String, String> e : placeholders.entrySet()) {
                String v = PlaceholderAPI.setPlaceholders(player, e.getValue());
                if (v != null && !v.isBlank() && !v.equals(e.getValue())) {
                    out.put(e.getKey(), number(v));
                }
            }
            return out;
        }
    }

    /** DbsdwProgress on survival: the player's rank. */
    static final class Progress {
        private Progress() {}

        static Map<String, String> read(Player player) {
            ProgressService service = Bukkit.getServicesManager().load(ProgressService.class);
            if (service == null) {
                return Map.of();
            }
            return Map.of("rank", service.rank(player).name().toLowerCase(java.util.Locale.ROOT));
        }
    }

    /** MinigameCore on the minigames server: wins, losses and other stats per game ("mg:paintball:wins"). */
    static final class Minigames {
        private Minigames() {}

        static CompletableFuture<Map<String, String>> read(Player player) {
            StatsStore stats = Bukkit.getServicesManager().load(StatsStore.class);
            if (stats == null) {
                return CompletableFuture.completedFuture(Map.of());
            }
            return stats.profile(player.getName()).thenApply((Optional<StatsStore.Profile> p) -> {
                Map<String, String> out = new HashMap<>();
                p.ifPresent(profile -> profile.games().forEach((game, values) -> values.forEach((stat, v) -> {
                    if (out.size() < 40 && game.matches("[a-z0-9_-]{1,20}") && stat.matches("[a-z0-9_]{1,20}")) {
                        out.put("mg:" + game + ":" + stat, Long.toString(v));
                    }
                })));
                return out;
            });
        }
    }

    /**
     * "1,234.50", "1.234,50" or "€ 1 234" -> a plain number ("1234.50", "1234.50", "1234") when the text is one;
     * otherwise the text as it is (cut to 40 characters). The last separator followed by other than exactly three
     * digits is the decimal point.
     */
    static String number(String value) {
        String v = value.replaceAll("§.", "").trim();
        String core = v.replaceAll("[\\s€$]", "");
        if (!core.matches("-?[0-9][0-9.,]*")) {
            return v.length() > 40 ? v.substring(0, 40) : v;
        }
        int lastDot = core.lastIndexOf('.'), lastComma = core.lastIndexOf(',');
        int last = Math.max(lastDot, lastComma);
        String intPart = core, frac = "";
        if (last >= 0) {
            String after = core.substring(last + 1);
            boolean bothKinds = lastDot >= 0 && lastComma >= 0;
            if (bothKinds || after.length() != 3) {
                intPart = core.substring(0, last);
                frac = after;
            }
        }
        intPart = intPart.replaceAll("[.,]", "");
        return frac.isEmpty() ? intPart : intPart + "." + frac;
    }
}
