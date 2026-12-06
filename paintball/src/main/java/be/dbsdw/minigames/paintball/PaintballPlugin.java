package be.dbsdw.minigames.paintball;

import be.dbsdw.minigames.core.api.ModeSpec;
import be.dbsdw.minigames.core.reward.RewardRules;
import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.core.api.GameRegistry;
import be.dbsdw.minigames.core.api.MatchStarter;
import be.dbsdw.minigames.core.lobby.LobbyService;
import be.dbsdw.minigames.paintball.bot.BotLevel;
import be.dbsdw.minigames.paintball.match.PracticeRange;
import be.dbsdw.minigames.paintball.match.Warmup;
import be.dbsdw.minigames.core.api.EventPlay;
import org.bukkit.plugin.ServicePriority;
import be.dbsdw.minigames.paintball.tutorial.Tutorial;
import be.dbsdw.minigames.paintball.tutorial.TutorialCommand;
import be.dbsdw.minigames.paintball.rules.BombSettings;
import be.dbsdw.minigames.paintball.rules.ModeRules;
import be.dbsdw.minigames.paintball.rules.PowerupSettings;
import be.dbsdw.minigames.paintball.rules.PowerupType;
import be.dbsdw.minigames.paintball.rules.RangeBox;
import be.dbsdw.minigames.paintball.rules.Settings;
import be.dbsdw.minigames.paintball.rules.ShopCash;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

public final class PaintballPlugin extends JavaPlugin {
    private PracticeRange range;
    private Warmup warmup;

    @Override
    public void onDisable() {
        if (warmup != null) {
            warmup.shutdown();
        }
        if (range != null) {
            range.shutdown();
        }
    }

    /** The practice range from config, or null when it is off. */
    private static PracticeRange practice(FileConfiguration c, PaintballGame game) {
        if (!c.getBoolean("practice.enabled")) {
            return null;
        }
        int[] a = block(c, "practice.corner-1");
        int[] b = block(c, "practice.corner-2");
        List<?> at = c.getList("practice.spawn", List.of());
        if (at.size() != 4) {
            throw new IllegalArgumentException("spawn needs x, y, z and yaw");
        }
        PracticeRange.Spot spawn = new PracticeRange.Spot(num(at.get(0)), num(at.get(1)), num(at.get(2)),
                (float) num(at.get(3)));
        List<PracticeRange.Spot> spots = new ArrayList<>();
        for (List<?> t : c.getList("practice.targets", List.of()).stream().map(o -> (List<?>) o).toList()) {
            if (t.size() != 4) {
                throw new IllegalArgumentException("targets: every target needs x, y, z and yaw");
            }
            spots.add(new PracticeRange.Spot(num(t.get(0)), num(t.get(1)), num(t.get(2)), (float) num(t.get(3))));
        }
        return new PracticeRange(game, c.getString("practice.world", "world"),
                RangeBox.of(a[0], a[1], a[2], b[0], b[1], b[2]), spawn, spots,
                c.getInt("practice.target-hits"), seconds(c, "practice.target-down-seconds"));
    }

    private static int[] block(FileConfiguration c, String key) {
        List<Integer> v = c.getIntegerList(key);
        if (v.size() != 3) {
            throw new IllegalArgumentException(key.substring(key.indexOf('.') + 1) + " needs x, y and z");
        }
        return new int[] {v.get(0), v.get(1), v.get(2)};
    }

    private static double num(Object o) {
        if (!(o instanceof Number n)) {
            throw new IllegalArgumentException(o + " is not a number");
        }
        return n.doubleValue();
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        // Write keys added by a newer version into an existing config.yml, so they can be edited.
        getConfig().options().copyDefaults(true);
        saveConfig();
        FileConfiguration c = getConfig();
        Settings settings;
        BombSettings bomb;
        ShopCash cash;
        try {
            settings = load(c);
            bomb = bomb(c);
            cash = cash(c);
        } catch (IllegalArgumentException e) {
            getLogger().severe("[paintball] config.yml: " + e.getMessage() + " - Paintball is disabled");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        GameRegistry registry = getServer().getServicesManager().load(GameRegistry.class);
        if (registry == null) {
            throw new IllegalStateException("MinigameCore's GameRegistry is not available");
        }
        LangMessages messages = LangMessages.load(this);
        PaintballGame game = new PaintballGame(this, settings, messages, ModeSpec.Names.of(messages, "mode.tdm"), ModeSpec.Names.of(messages, "mode.ctf"),
                Math.max(1, c.getInt("shop.unlock-level", 5)),
                ModeSpec.Names.of(messages, "mode.bomb"), ModeSpec.Names.of(messages, "mode.event"),
                ModeSpec.Names.of(messages, "mode.ctf-event"), bomb, cash);
        try {
            game.rewardRules(new RewardRules(c.getInt("reward.per-player", 25), c.getDouble("reward.loss-share", 1.0 / 3),
                    c.getDouble("reward.draw-share", 0.5), c.getLong("reward.daily-cap", 3000),
                    c.getInt("reward.repeat-window-minutes", 60)));
        } catch (IllegalArgumentException e) {
            getLogger().severe("[paintball] config.yml reward: " + e.getMessage() + " - using the default rewards");
        }
        registry.register(this, game);
        try {
            range = practice(c, game);
        } catch (IllegalArgumentException e) {
            getLogger().severe("[paintball] config.yml practice: " + e.getMessage() + " - no practice range");
        }
        if (range != null) {
            getServer().getScheduler().runTaskTimer(this, range::tick, 1, 1);
            getLogger().info("[paintball] practice range: " + c.getList("practice.targets", List.of()).size()
                    + " targets in world " + c.getString("practice.world"));
        }
        MatchStarter starter = getServer().getServicesManager().load(MatchStarter.class);
        LobbyService lobbyService = getServer().getServicesManager().load(LobbyService.class);
        PracticeRange rangeForWarmup = range;
        // The opening event's warm-up and range button (EventPlay); the event plugin uses it when it runs.
        warmup = new Warmup(game, starter, lobbyService, rangeForWarmup == null ? null : p -> {
            if (!rangeForWarmup.bring(p)) {
                return false;
            }
            p.sendMessage(messages.get(p, "practice.joined"));
            return true;
        });
        getServer().getScheduler().runTaskTimer(this, warmup::tick, 1, 1);
        getServer().getServicesManager().register(EventPlay.class, warmup, this, ServicePriority.Normal);
        getServer().getPluginManager().registerEvents(new PaintballListener(game, range, warmup), this);
        RangeCommand rangeCommand = new RangeCommand(game, range, lobbyService, starter);
        PracticeRange practiceRange = range;
        Tutorial tutorial;
        try {
            tutorial = new Tutorial(this, game, starter, p -> practiceRange != null && practiceRange.contains(p), guided(c));
            game.tutorial(tutorial, bomb.guided(c.getInt("tutorial.win-rounds"), c.getInt("tutorial.max-rounds"),
                    seconds(c, "tutorial.buy-seconds")));
        } catch (IllegalArgumentException e) {
            getLogger().severe("[paintball] config.yml tutorial: " + e.getMessage() + " - no Verfbom tutorial");
            tutorial = null;
        }
        Tutorial tutorialCommand = tutorial;
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            event.registrar().register("range", "Paintball: naar de oefenbaan en terug", List.of("oefenbaan"),
                    rangeCommand);
            if (tutorialCommand != null) {
                event.registrar().register("tutorial", "Uitleg van Verfbom en een oefenpotje tegen bots",
                        new TutorialCommand(tutorialCommand));
            }
        });
        getLogger().info("[paintball] enabled: tdm " + describe(settings.tdm()) + "; ctf " + describe(settings.ctf()) + "; event " + describe(settings.event()) + "; ctf-event " + describe(settings.eventCtf())
                + "; power-ups " + settings.powerups().enabled().size() + "; bomb " + bomb.minPerTeam() + "-"
                + bomb.maxPerTeam() + " per team, first to " + bomb.winRounds() + " of " + bomb.maxRounds()
                + " rounds, level " + bomb.unlockLevel());
    }

    private static Settings load(FileConfiguration c) {
        List<PowerupType> enabled = new ArrayList<>();
        for (String name : c.getStringList("powerups.enabled")) {
            try {
                enabled.add(PowerupType.valueOf(name.trim().toUpperCase()));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("powerups.enabled: unknown power-up " + name);
            }
        }
        return new Settings(
                mode(c, "tdm", "win-eliminations"),
                mode(c, "ctf", "win-captures"),
                event(c),
                eventCtf(c),
                c.getInt("player.hits-to-out"),
                seconds(c, "player.respawn-seconds"),
                seconds(c, "player.spawn-protection-seconds"),
                c.getInt("gun.shot-interval-ticks"),
                c.getDouble("gun.speed"),
                c.getDouble("gun.spread-degrees"),
                c.getLong("gun.ball-lifetime-ticks"),
                seconds(c, "ctf.flag-return-seconds"),
                new PowerupSettings(enabled, seconds(c, "powerups.respawn-seconds"),
                        seconds(c, "powerups.rapid-fire-seconds"), seconds(c, "powerups.triple-shot-seconds"),
                        seconds(c, "powerups.speed-seconds"), c.getDouble("powerups.triple-shot-fan-degrees"),
                        c.getInt("powerups.max-active"), c.getDouble("powerups.catch-up")),
                seconds(c, "splats.lifetime-seconds"),
                c.getInt("splats.max-per-arena"),
                c.getDouble("gun.gravity"),
                c.getDouble("gun.scope-spread-degrees"),
                seconds(c, "ctf.respawn-seconds"));
    }

    private static Tutorial.Guided guided(FileConfiguration c) {
        String level = c.getString("tutorial.bot-level", "makkelijk");
        BotLevel botLevel = BotLevel.parse(level)
                .orElseThrow(() -> new IllegalArgumentException("bot-level: unknown level " + level));
        int allies = c.getInt("tutorial.allies");
        int enemies = c.getInt("tutorial.enemies");
        if (allies < 0 || enemies < 1) {
            throw new IllegalArgumentException("allies must be >= 0 and enemies >= 1");
        }
        return new Tutorial.Guided(botLevel, allies, enemies);
    }

    private static BombSettings bomb(FileConfiguration c) {
        return new BombSettings(Math.max(1, c.getInt("bomb.unlock-level")), c.getInt("bomb.min-per-team"),
                c.getInt("bomb.max-per-team"), c.getInt("bomb.win-rounds"), c.getInt("bomb.max-rounds"),
                seconds(c, "bomb.buy-seconds"), seconds(c, "bomb.round-seconds"), seconds(c, "bomb.round-end-seconds"),
                seconds(c, "bomb.plant-seconds"), seconds(c, "bomb.fuse-seconds"), seconds(c, "bomb.defuse-seconds"),
                seconds(c, "bomb.kit-defuse-seconds"), c.getDouble("bomb.site-radius"));
    }

    private static ShopCash cash(FileConfiguration c) {
        return new ShopCash(c.getInt("shop.cash.start"), c.getInt("shop.cash.max"), c.getInt("shop.cash.elimination"),
                c.getInt("shop.cash.capture"), c.getInt("shop.cash.return"), c.getInt("shop.cash.round-win"),
                c.getInt("shop.cash.round-loss"), c.getInt("shop.cash.loss-step"), c.getInt("shop.cash.loss-max"),
                c.getInt("shop.cash.objective"));
    }

    /**
     * The event match's rules. The defaults are in the code too (config.yml also has them, which copyDefaults
     * writes into an older file): a server whose config.yml lacks the block still plays the event.
     */
    private static ModeRules event(FileConfiguration c) {
        ModeRules d = Settings.eventDefaults();
        return new ModeRules("event", c.getInt("event.min-per-team", d.minPerTeam()),
                c.getInt("event.max-per-team", d.maxPerTeam()), c.getInt("event.win-eliminations", d.winScore()),
                c.getInt("event.win-eliminations-per-player", d.winScorePerPlayer()),
                Math.round(c.getDouble("event.time-limit-minutes", d.timeLimitTicks() / 20.0 / 60) * 60 * 20));
    }

    /** The event's capture the flag; like {@link #event}, the defaults are in the code too. */
    private static ModeRules eventCtf(FileConfiguration c) {
        ModeRules d = Settings.eventCtfDefaults();
        return new ModeRules("ctf-event", c.getInt("ctf-event.min-per-team", d.minPerTeam()),
                c.getInt("ctf-event.max-per-team", d.maxPerTeam()), c.getInt("ctf-event.win-captures", d.winScore()), 0,
                Math.round(c.getDouble("ctf-event.time-limit-minutes", d.timeLimitTicks() / 20.0 / 60) * 60 * 20));
    }

    private static ModeRules mode(FileConfiguration c, String key, String winKey) {
        return new ModeRules(key, c.getInt(key + ".min-per-team"), c.getInt(key + ".max-per-team"),
                c.getInt(key + "." + winKey), c.getInt(key + "." + winKey + "-per-player", 0), Math.round(c.getDouble(key + ".time-limit-minutes") * 60 * 20));
    }

    private static long seconds(FileConfiguration c, String key) {
        return Math.round(c.getDouble(key) * 20);
    }

    private static String describe(ModeRules r) {
        return r.minPerTeam() + "-" + r.maxPerTeam() + " per team, first to " + r.winScore()
                + (r.winScorePerPlayer() > 0 ? " (" + r.winScorePerPlayer() + " per player on the bigger team)" : "") + ", "
                + r.timeLimitTicks() / 20 / 60.0 + " min";
    }
}
