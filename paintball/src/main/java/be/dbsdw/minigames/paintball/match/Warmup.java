package be.dbsdw.minigames.paintball.match;

import be.dbsdw.minigames.core.api.ArenaView;
import be.dbsdw.minigames.core.api.EventPlay;
import be.dbsdw.minigames.core.api.MatchStarter;
import be.dbsdw.minigames.core.lobby.LobbyService;
import be.dbsdw.minigames.core.pack.PackItems;
import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.paintball.Gun;
import be.dbsdw.minigames.paintball.PackAssets;
import be.dbsdw.minigames.paintball.PaintballGame;
import be.dbsdw.minigames.paintball.rules.FireGate;
import be.dbsdw.minigames.paintball.rules.Settings;
import be.dbsdw.minigames.paintball.rules.Spread;
import be.dbsdw.minigames.paintball.rules.WarmupBoard;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

/**
 * The opening event's warm-up: one versus all on an event arena (Maanwoud), with no teams and no end. Players walk
 * in and out whenever they like ({@code /event} buttons), get a gun, and are out after the usual number of hits;
 * they come back at once at the spawn furthest from everyone else, protected for a moment. Kills are counted per
 * player and shown in a boss bar; streaks are announced to everyone in it. The arena is held from MatchStarter
 * while the warm-up is open, so no match gets it; nothing is saved.
 */
public final class Warmup implements EventPlay {
    private static final int GUN_SLOT = 0;
    private static final int SPLAT_CAP = 400;
    /** Vanilla snowball gravity per tick. */
    private static final double BALL_GRAVITY = 0.03;
    private static final Title.Times MARKER_TIMES = Title.Times.times(
            Duration.ZERO, Duration.ofMillis(700), Duration.ofMillis(250));
    private static final Title.Times OUT_TIMES = Title.Times.times(
            Duration.ZERO, Duration.ofMillis(1200), Duration.ofMillis(300));

    private final PaintballGame game;
    private final Settings settings;
    private final LangMessages messages;
    private final MatchStarter matches;
    private final LobbyService lobby;
    /** The practice range's own check, for {@link #toRange}; null when there is no range. */
    private final Predicate<Player> rangeBring;
    private final Scope scope;
    private final Splats splats;
    private final Set<UUID> inside = new LinkedHashSet<>();
    private final Map<UUID, FireGate> gates = new HashMap<>();
    private final Map<UUID, Long> protectedUntil = new HashMap<>();
    private final Map<UUID, BossBar> bars = new HashMap<>();
    /** Flying warm-up balls: ball id -> spawn tick. */
    private final Map<UUID, Long> balls = new HashMap<>();
    private ArenaView arena;
    private List<Location> spawns = List.of();
    private WarmupBoard board;
    private long now;

    public Warmup(PaintballGame game, MatchStarter matches, LobbyService lobby, Predicate<Player> rangeBring) {
        this.game = game;
        this.settings = game.settings();
        this.messages = game.messages();
        this.matches = matches;
        this.lobby = lobby;
        this.rangeBring = rangeBring;
        this.scope = new Scope(settings, messages);
        this.splats = new Splats(SPLAT_CAP, settings.splatLifetimeTicks());
    }

    // --- EventPlay ---

    @Override
    public boolean openWarmup(String arenaName) {
        if (arena != null) {
            return true;
        }
        Optional<ArenaView> held = matches.hold(arenaName);
        if (held.isEmpty()) {
            game.plugin().getLogger().warning("[warmup] arena " + arenaName + " is unknown, in use or not loaded");
            return false;
        }
        arena = held.get();
        spawns = edgeSpawns(arena);
        board = new WarmupBoard(settings.hitsToOut());
        game.plugin().getLogger().info("[warmup] open on " + arena.name() + " with " + spawns.size() + " spawns");
        return true;
    }

    /** The spawns outside the bases (all of them when the arena has no base), both teams together. */
    private static List<Location> edgeSpawns(ArenaView arena) {
        List<Location> edge = new ArrayList<>();
        List<Location> all = new ArrayList<>();
        for (int team = 0; team < 2; team++) {
            List<Location> list = arena.spawns(team);
            all.addAll(list);
            edge.addAll(list.subList(Math.min(list.size(), arena.baseSpawns(team)), list.size()));
        }
        return edge.isEmpty() ? all : edge;
    }

    @Override
    public List<Score> closeWarmup() {
        if (arena == null) {
            return List.of();
        }
        for (UUID id : List.copyOf(inside)) {
            Player p = Bukkit.getPlayer(id);
            drop(id, p);
            if (p != null && !game.players().containsKey(id) && !matches.inMatch(id)) {
                lobby.send(p);
                p.sendMessage(messages.get(p, "warmup.closed"));
            }
        }
        List<Score> scores = board.ranking().stream().map(l -> new Score(l.player(), l.name(), l.kills())).toList();
        splats.removeAll();
        for (UUID id : balls.keySet()) {
            Entity e = Bukkit.getEntity(id);
            if (e != null) {
                e.remove();
            }
        }
        balls.clear();
        matches.release(arena.name());
        game.plugin().getLogger().info("[warmup] closed; " + scores.size() + " player(s) with kills");
        arena = null;
        board = null;
        spawns = List.of();
        return scores;
    }

    @Override
    public boolean warmupOpen() {
        return arena != null;
    }

    @Override
    public boolean joinWarmup(Player p) {
        UUID id = p.getUniqueId();
        if (arena == null || spawns.isEmpty() || game.players().containsKey(id) || matches.inMatch(id)) {
            return false;
        }
        if (inside.add(id)) {
            LobbyService.reset(p);
            gates.put(id, new FireGate());
            board.enter(id, p.getName());
            p.getInventory().setItem(GUN_SLOT, Gun.practiceGun(messages, colour(p)));
            p.getInventory().setHeldItemSlot(GUN_SLOT);
            BossBar bar = BossBar.bossBar(Component.empty(), 1f, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
            bars.put(id, bar);
            p.showBossBar(bar);
            game.plugin().getLogger().info("[warmup] " + p.getName() + " joined");
        }
        respawn(p);
        p.showTitle(Title.title(messages.get(p, "warmup.title"), messages.get(p, "warmup.hint"), OUT_TIMES));
        refreshBar(p);
        return true;
    }

    @Override
    public boolean leaveWarmup(Player p) {
        if (!inside.contains(p.getUniqueId())) {
            return false;
        }
        drop(p.getUniqueId(), p);
        lobby.send(p);
        p.sendMessage(messages.get(p, "warmup.left"));
        return true;
    }

    @Override
    public boolean inWarmup(UUID player) {
        return inside.contains(player);
    }

    @Override
    public boolean toRange(Player p) {
        if (rangeBring == null || game.players().containsKey(p.getUniqueId()) || matches.inMatch(p.getUniqueId())) {
            return false;
        }
        if (inside.contains(p.getUniqueId())) {
            drop(p.getUniqueId(), p);
            lobby.send(p);
        }
        return rangeBring.test(p);
    }

    // --- every tick ---

    public void tick() {
        now++;
        if (arena == null) {
            return;
        }
        for (UUID id : List.copyOf(inside)) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || game.players().containsKey(id) || matches.inMatch(id)) {
                drop(id, p); // went offline or into a match: the match handles the rest
                continue;
            }
            if (!p.getWorld().equals(arena.world())) {
                drop(id, p); // teleported away (lobby, /range, ...)
                continue;
            }
            Location loc = p.getLocation();
            if (!arena.bounds().contains(loc.getX(), loc.getY(), loc.getZ())) {
                respawn(p);
                continue;
            }
            scope.update(p, true);
            FireGate gate = gates.get(id);
            if (gate != null && gate.pollQueued(now, settings.shotIntervalTicks())) {
                fire(p);
            }
        }
        tickBalls();
        splats.tick(now);
        if (now % 20 == 0) {
            for (UUID id : inside) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) {
                    refreshBar(p);
                }
            }
        }
    }

    /** A right-click with the gun; false when the player is not in the warm-up. */
    public boolean trigger(Player p) {
        FireGate gate = gates.get(p.getUniqueId());
        if (gate == null) {
            return false;
        }
        if (gate.request(now, settings.shotIntervalTicks()) == FireGate.Decision.FIRE) {
            fire(p);
        }
        return true;
    }

    /** A hotbar change in the warm-up; true when the scope used it as a zoom step. */
    public boolean scroll(Player p, int from, int to) {
        if (!inside.contains(p.getUniqueId())) {
            return false;
        }
        Component marker = scope.scroll(p, from, to);
        if (marker == null) {
            return false;
        }
        p.showTitle(Title.title(Component.empty(), marker, MARKER_TIMES));
        return true;
    }

    /** A warm-up paintball hit something; false when it is not one of ours. */
    public boolean onBallHit(ProjectileHitEvent event) {
        UUID ballId = event.getEntity().getUniqueId();
        if (!balls.containsKey(ballId)) {
            return false;
        }
        Entity hit = event.getHitEntity();
        Player shooter = event.getEntity().getShooter() instanceof Player s ? s : null;
        if (hit instanceof Player victim) {
            if (!inside.contains(victim.getUniqueId()) || shooter == null || shooter.equals(victim)) {
                event.setCancelled(true); // flies on through people outside the warm-up and the shooter
                return true;
            }
            balls.remove(ballId);
            hitPlayer(shooter, victim);
            return true;
        }
        balls.remove(ballId);
        if (event.getHitBlock() != null) {
            int team = shooter != null ? colour(shooter) : 0;
            splats.add(event.getHitBlock(), event.getHitBlockFace(), event.getEntity(), team, now);
        }
        return true;
    }

    public void quit(Player p) {
        drop(p.getUniqueId(), p);
    }

    public void shutdown() {
        closeWarmup();
    }

    // --- players ---

    private void hitPlayer(Player shooter, Player victim) {
        UUID vid = victim.getUniqueId();
        if (now < protectedUntil.getOrDefault(vid, Long.MIN_VALUE)) {
            return;
        }
        Location chest = victim.getLocation().add(0, 1.3, 0);
        victim.getWorld().spawnParticle(Particle.DUST, chest, 24, 0.2, 0.3, 0.2, 0,
                new Particle.DustOptions(Color.fromRGB(PackAssets.teamRgb(colour(shooter))), 1.6f));
        PackItems.play(chest, PackAssets.SOUND_HIT, 0.8f, 1f);
        WarmupBoard.Hit result = board.hit(shooter.getUniqueId(), vid);
        if (!result.out()) {
            PackItems.play(shooter, PackAssets.SOUND_HITMARKER, 0.9f, 1f);
            shooter.showTitle(Title.title(Component.empty(), messages.get(shooter, "hud.marker"), MARKER_TIMES));
            victim.sendActionBar(messages.get(victim, "warmup.hit",
                    Placeholder.unparsed("hits", Integer.toString(board.hitsTaken(vid))),
                    Placeholder.unparsed("max", Integer.toString(settings.hitsToOut()))));
            return;
        }
        PackItems.play(shooter, PackAssets.SOUND_ELIMINATE, 0.9f, 1f);
        shooter.showTitle(Title.title(Component.empty(), messages.get(shooter, "warmup.kill",
                Placeholder.unparsed("player", victim.getName()),
                Placeholder.unparsed("kills", Integer.toString(board.kills(shooter.getUniqueId())))), MARKER_TIMES));
        victim.showTitle(Title.title(messages.get(victim, "warmup.out"),
                messages.get(victim, "warmup.out-by", Placeholder.unparsed("player", shooter.getName())), OUT_TIMES));
        if (result.announce()) {
            for (UUID id : inside) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) {
                    p.sendMessage(messages.get(p, "warmup.streak", Placeholder.unparsed("player", shooter.getName()),
                            Placeholder.unparsed("streak", Integer.toString(result.streak()))));
                }
            }
        }
        respawn(victim);
        refreshBar(shooter);
    }

    /** Back in at the spawn furthest from everyone else, protected for a moment. */
    private void respawn(Player p) {
        List<double[]> points = spawns.stream().map(l -> new double[] {l.getX(), l.getY(), l.getZ()}).toList();
        List<double[]> others = new ArrayList<>();
        for (UUID id : inside) {
            Player o = Bukkit.getPlayer(id);
            if (o != null && !o.equals(p) && o.getWorld().equals(arena.world())) {
                Location l = o.getLocation();
                others.add(new double[] {l.getX(), l.getY(), l.getZ()});
            }
        }
        Location at = spawns.get(WarmupBoard.pickSpawn(points, others, ThreadLocalRandom.current()));
        p.teleport(at);
        p.setFallDistance(0);
        protectedUntil.put(p.getUniqueId(), now + settings.protectionTicks());
        PackItems.play(p, PackAssets.SOUND_RESPAWN, 0.9f, 1f);
    }

    /** Out of the warm-up without moving the player: gun, bar and scope go. */
    private void drop(UUID id, Player p) {
        if (!inside.remove(id)) {
            return;
        }
        gates.remove(id);
        protectedUntil.remove(id);
        if (board != null) {
            board.leave(id);
        }
        BossBar bar = bars.remove(id);
        if (p != null) {
            if (bar != null) {
                p.hideBossBar(bar);
            }
            scope.forget(p);
            for (int slot = 0; slot < p.getInventory().getSize(); slot++) {
                if (Gun.isPracticeGun(p.getInventory().getItem(slot))) {
                    p.getInventory().setItem(slot, null);
                }
            }
        }
        game.plugin().getLogger().info("[warmup] " + (p != null ? p.getName() : id) + " left");
    }

    private void refreshBar(Player p) {
        BossBar bar = bars.get(p.getUniqueId());
        if (bar == null || board == null) {
            return;
        }
        List<WarmupBoard.Line> ranking = board.ranking();
        Component best = ranking.isEmpty() ? messages.get(p, "warmup.bar-nobody")
                : messages.get(p, "warmup.bar-best", Placeholder.unparsed("player", ranking.get(0).name()),
                        Placeholder.unparsed("kills", Integer.toString(ranking.get(0).kills())));
        bar.name(messages.get(p, "warmup.bar", Placeholder.unparsed("kills",
                Integer.toString(board.kills(p.getUniqueId()))), Placeholder.component("best", best)));
    }

    /** The colour of a player's paint: fixed per player, red or blue (there are no teams). */
    private static int colour(Player p) {
        return p.getUniqueId().hashCode() & 1;
    }

    // --- shooting ---

    private void fire(Player p) {
        protectedUntil.remove(p.getUniqueId()); // shooting ends the spawn protection
        int team = colour(p);
        Vector aim = p.getLocation().getDirection();
        double[] d = Spread.apply(aim.getX(), aim.getY(), aim.getZ(), scope.spread(p.getUniqueId()),
                ThreadLocalRandom.current());
        Snowball ball = p.launchProjectile(Snowball.class, new Vector(d[0], d[1], d[2]).multiply(settings.speed()));
        ball.setItem(Gun.ball(team));
        Gun.tagBall(ball);
        balls.put(ball.getUniqueId(), now);
        ItemStack held = p.getInventory().getItemInMainHand();
        if (Gun.isGun(held)) {
            p.setCooldown(held, settings.shotIntervalTicks());
        }
        PackItems.play(p.getLocation(), PackAssets.SOUND_SHOT, 0.8f, 0.95f + ThreadLocalRandom.current().nextFloat() * 0.1f);
    }

    private void tickBalls() {
        Iterator<Map.Entry<UUID, Long>> it = balls.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Long> e = it.next();
            Entity ball = Bukkit.getEntity(e.getKey());
            if (ball == null || !ball.isValid() || now - e.getValue() >= settings.ballLifetimeTicks()) {
                if (ball != null) {
                    ball.remove();
                }
                it.remove();
            } else if (settings.ballGravity() < 1) {
                ball.setVelocity(ball.getVelocity().add(new Vector(0, BALL_GRAVITY * (1 - settings.ballGravity()), 0)));
            }
        }
    }
}
