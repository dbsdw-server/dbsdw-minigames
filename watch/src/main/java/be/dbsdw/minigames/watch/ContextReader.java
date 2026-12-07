package be.dbsdw.minigames.watch;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import me.frep.vulcan.api.VulcanAPI;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/** Measures a {@link FlagContext} for a player. Must run on the player's region thread. */
final class ContextReader {
    private ContextReader() {
    }

    static FlagContext read(Player player, ContextTracker.Track track, VulcanAPI vulcan, boolean via) {
        long now = System.currentTimeMillis();
        Set<String> s = new HashSet<>();
        if (now - track.knockbackAt <= 1500) {
            s.add("knockback");
        }
        if (now - track.damageAt <= 1000) {
            s.add("damage");
        }
        if (now - track.teleportAt <= 3000) {
            s.add("teleport");
        }
        if (player.isRiptiding() || now - track.riptideAt <= 3000) {
            s.add("riptide");
        }
        if (player.isGliding()) {
            s.add("elytra");
        }
        if (player.isInsideVehicle()) {
            s.add("vehicle");
        }
        if (player.isFlying()) {
            s.add("flying");
        }
        if (player.isInWater()) {
            s.add("water");
        }
        if (player.isInLava()) {
            s.add("lava");
        }
        if (player.isClimbing()) {
            s.add("climbing");
        }
        Block feet = player.getLocation().getBlock();
        Block below = player.getLocation().subtract(0, 0.6, 0).getBlock();
        String ground = surface(below.getType());
        if (ground != null) {
            s.add(ground);
        }
        String atFeet = surface(feet.getType());
        if (atFeet != null) {
            s.add(atFeet);
        }
        int speed = amplifier(player, PotionEffectType.SPEED);
        if (speed >= 0) {
            s.add("speed_effect");
        }
        if (amplifier(player, PotionEffectType.JUMP_BOOST) >= 0) {
            s.add("jump_boost");
        }
        if (amplifier(player, PotionEffectType.LEVITATION) >= 0) {
            s.add("levitation");
        }
        if (amplifier(player, PotionEffectType.SLOW_FALLING) >= 0) {
            s.add("slow_falling");
        }
        if (amplifier(player, PotionEffectType.DOLPHINS_GRACE) >= 0) {
            s.add("dolphins_grace");
        }
        if (player.getUniqueId().getMostSignificantBits() == 0) {
            // Floodgate gives Bedrock players a UUID starting with zeros; Vulcan misreads their movement often.
            s.add("bedrock");
        }
        int ping = player.getPing();
        int transactionPing = -1;
        double tps = Double.NaN;
        double cps = Double.NaN;
        int joinTicks = Integer.MAX_VALUE;
        try {
            transactionPing = vulcan.getTransactionPing(player);
            tps = vulcan.getTps();
            cps = vulcan.getCps(player);
            joinTicks = vulcan.getJoinTicks(player);
        } catch (RuntimeException ignored) {
            // an older or newer Vulcan without one of these; the context just has less in it
        }
        if (ping > 300 || (transactionPing >= 0 && transactionPing - ping > 150)) {
            s.add("lag");
        }
        if (tps < 18) {
            s.add("low_tps");
        }
        if (joinTicks < 200) {
            s.add("just_joined");
        }
        int protocol = -1;
        if (via) {
            try {
                protocol = ViaProtocol.of(player.getUniqueId());
            } catch (RuntimeException | LinkageError ignored) {
                // ViaVersion not ready for this player
            }
        }
        String brand = player.getClientBrandName();
        boolean special = s.contains("elytra") || s.contains("riptide") || s.contains("vehicle")
                || s.contains("flying") || s.contains("levitation");
        double max = special ? Double.NaN : maxSpeed(speed, s.contains("ice"), s.contains("soul_sand"),
                s.contains("knockback"));
        double reach = now - track.hitAt <= 1000 ? track.hitDistance : Double.NaN;
        org.bukkit.Location at = player.getLocation();
        return new FlagContext(ping, transactionPing, tps, brand == null ? "unknown" : brand.toLowerCase(Locale.ROOT),
                protocol, player.getGameMode().name().toLowerCase(Locale.ROOT), s, track.horizontalSpeed, max,
                track.deltaY, ((Entity) player).isOnGround(), reach, cps, track.yawSnap(now),
                at.getWorld() == null ? "unknown" : at.getWorld().getName(), at.getX(), at.getY(), at.getZ());
    }

    /**
     * A generous allowed horizontal speed in blocks per tick: a sprint jump peaks near 0.62, speed adds 20 %
     * per level, ice roughly doubles it, knockback can add a lot for a moment.
     */
    static double maxSpeed(int speedAmplifier, boolean ice, boolean soulSand, boolean knockback) {
        double max = 0.65 * (1 + 0.2 * (speedAmplifier + 1));
        if (ice) {
            max *= 2.2;
        }
        if (soulSand) {
            max *= 1.6; // soul speed boots
        }
        if (knockback) {
            max += 1.0;
        }
        return max;
    }

    /** The excuse a block names, or null. */
    static String surface(Material type) {
        return surface(type.name());
    }

    static String surface(String n) {
        if (n.contains("ICE")) {
            return "ice";
        }
        return switch (n) {
            case "SLIME_BLOCK" -> "slime";
            case "HONEY_BLOCK" -> "honey";
            case "SOUL_SAND", "SOUL_SOIL" -> "soul_sand";
            case "COBWEB" -> "cobweb";
            case "POWDER_SNOW" -> "powder_snow";
            case "SCAFFOLDING" -> "scaffolding";
            case "BUBBLE_COLUMN" -> "bubble_column";
            case "SWEET_BERRY_BUSH" -> "berry_bush";
            default -> n.endsWith("_BED") ? "bed" : null;
        };
    }

    private static int amplifier(Player player, PotionEffectType type) {
        PotionEffect effect = player.getPotionEffect(type);
        return effect == null ? -1 : effect.getAmplifier();
    }
}
