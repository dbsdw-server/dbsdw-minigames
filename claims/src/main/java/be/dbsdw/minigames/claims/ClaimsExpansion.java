package be.dbsdw.minigames.claims;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.entity.Player;

/** {@code %dbsdwclaims_status%} (a shield for claimed teams, for TAB and name tags) and {@code %dbsdwclaims_combat%}. */
final class ClaimsExpansion extends PlaceholderExpansion {
    private final Claims c;
    private final CombatListener combat;
    private final String symbol;

    ClaimsExpansion(Claims claims, CombatListener combat, String symbol) {
        this.c = claims;
        this.combat = combat;
        this.symbol = symbol;
    }

    @Override
    public String getIdentifier() {
        return "dbsdwclaims";
    }

    @Override
    public String getAuthor() {
        return "DBSDW";
    }

    @Override
    public String getVersion() {
        return c.plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onPlaceholderRequest(Player player, String params) {
        if (player == null) {
            return "";
        }
        return switch (params) {
            case "status" -> c.status(player).bound() ? symbol : "";
            case "claimed" -> c.status(player).bound() ? "yes" : "no";
            case "combat" -> combat.inCombat(player)
                    ? Long.toString((c.combat.combatLeft(c.ownerOf(player), System.currentTimeMillis()) + 999) / 1000) : "";
            default -> null;
        };
    }
}
