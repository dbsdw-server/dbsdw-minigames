package be.dbsdw.minigames.paintball;

import be.dbsdw.minigames.lang.Lang;
import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.core.api.GameType;
import be.dbsdw.minigames.core.api.MatchContext;
import be.dbsdw.minigames.core.api.MatchHandler;
import be.dbsdw.minigames.core.api.ArenaFeature;
import be.dbsdw.minigames.core.api.ModeSpec;
import be.dbsdw.minigames.core.api.PublicQueueRules;
import be.dbsdw.minigames.core.reward.RewardRules;
import be.dbsdw.minigames.core.pack.PackItems;
import be.dbsdw.minigames.paintball.bot.BotLevel;
import be.dbsdw.minigames.paintball.match.PaintballMatch;
import be.dbsdw.minigames.paintball.rules.BombSettings;
import be.dbsdw.minigames.paintball.rules.Settings;
import be.dbsdw.minigames.paintball.rules.ShopCash;
import be.dbsdw.minigames.paintball.tutorial.Tutorial;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntConsumer;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/** The paintball game: its modes, and which running match a player or paintball belongs to. */
public final class PaintballGame implements GameType {
    /** Stats paintball reports (the core adds matches, wins, losses, draws). */
    static final List<String> STATS = List.of("eliminations", "outs", "hits", "shots", "captures", "returns",
            "rounds", "plants", "defuses");

    private final Plugin plugin;
    private final Settings settings;
    private final LangMessages messages;
    private final ModeSpec tdm;
    private final ModeSpec ctf;
    private final ModeSpec bomb;
    /** The opening event's big match: plays as team deathmatch, started by the event plugin only. */
    private final ModeSpec event;
    private final ModeSpec ctfEvent;
    private final int shopLevel;
    private final BombSettings bombSettings;
    private final ShopCash shopCash;
    private final Map<UUID, PaintballMatch> players = new HashMap<>();
    private final Map<UUID, PaintballMatch> balls = new HashMap<>();
    /** Team sizes of the public team deathmatch queues (1v1 to 4v4 by default); empty: one queue. */
    private RewardRules rewardRules = RewardRules.defaults();
    private final Map<UUID, BotSetup> botSetups = new HashMap<>();
    private final Map<UUID, BotMenu.Choice> botChoices = new HashMap<>();
    /** Players whose next match is the guided match of /tutorial. */
    private final Set<UUID> guidedPending = new HashSet<>();
    /** The bomb rules of the guided match (fewer rounds, longer buy phase). */
    private BombSettings guidedSettings;
    /** The intro dialog, /tutorial and the guided match; null until the plugin has set it up. */
    private Tutorial tutorial;

    /** Bots for a player's next match: their level and how many bots join each team. */
    public record BotSetup(BotLevel level, List<Integer> perTeam) {
        public BotSetup {
            perTeam = List.copyOf(perTeam);
        }

        public int in(int team) {
            return team >= 0 && team < perTeam.size() ? perTeam.get(team) : 0;
        }
    }

    /** XP per stat: a hit 1, an elimination 3, a flag capture 15, a flag return 5, a round won 10, bomb planted or defused 5. */
    private static final Map<String, Integer> XP = Map.of("hits", 1, "eliminations", 3, "captures", 15, "returns", 5,
            "rounds", 10, "plants", 5, "defuses", 5);

    /** The room option that puts the shop in team deathmatch or capture the flag. */
    public static final String SHOP_OPTION = "shop";

    /**
     * {@code shopLevel}: the paintball level a room's host needs to switch the shop on; the bomb mode
     * unlocks at {@code bomb.unlockLevel()}.
     */
    PaintballGame(Plugin plugin, Settings settings, LangMessages messages, ModeSpec.Names tdmDisplayName, ModeSpec.Names ctfDisplayName,
                  int shopLevel, ModeSpec.Names bombDisplayName, ModeSpec.Names eventDisplayName,
                  ModeSpec.Names ctfEventDisplayName, BombSettings bomb, ShopCash shopCash) {
        this.shopLevel = shopLevel;
        this.bombSettings = bomb;
        this.shopCash = shopCash;
        this.plugin = plugin;
        this.settings = settings;
        this.messages = messages;
        this.tdm = new ModeSpec("paintball", "tdm", tdmDisplayName, 2, settings.tdm().minPerTeam(),
                settings.tdm().maxPerTeam(), Set.of());
        this.ctf = new ModeSpec("paintball", "ctf", ctfDisplayName, 2, settings.ctf().minPerTeam(),
                settings.ctf().maxPerTeam(), Set.of(ArenaFeature.FLAGS));
        // Rounds of attack and defence. The bomb sites are the defending team's flag spot, or sites A and
        // B on a bomb map (see BombSites); so the mode cannot ask for the two team flags.
        this.bomb = new ModeSpec("paintball", "bomb", bombDisplayName, 2, bomb.minPerTeam(), bomb.maxPerTeam(),
                Set.of());
        this.event = new ModeSpec("paintball", "event", eventDisplayName, 2, settings.event().minPerTeam(),
                settings.event().maxPerTeam(), Set.of());
        this.ctfEvent = new ModeSpec("paintball", "ctf-event", ctfEventDisplayName, 2, settings.eventCtf().minPerTeam(),
                settings.eventCtf().maxPerTeam(), Set.of(ArenaFeature.FLAGS));
    }

    /** Whether the match has a shop: the bomb mode always, the other modes when the room's host switched it on. */
    public static boolean hasShop(MatchContext ctx) {
        return isBomb(ctx.mode()) || ctx.option(SHOP_OPTION);
    }

    public static boolean isBomb(ModeSpec mode) {
        return mode.id().equals("bomb");
    }

    /**
     * Whether the mode is one of the opening event's big matches: {@code event} (team deathmatch with its own rules)
     * or {@code ctf-event} (capture the flag with its own rules).
     */
    public static boolean isEvent(ModeSpec mode) {
        return mode.id().equals("event") || mode.id().equals("ctf-event");
    }

    /** Whether the mode is capture the flag. */
    public static boolean isCtf(ModeSpec mode) {
        return mode.id().startsWith("ctf");
    }

    @Override
    public int xpPerStat(String stat) {
        return XP.getOrDefault(stat, 0);
    }

    @Override
    public int requiredLevel(ModeSpec mode) {
        if (isBomb(mode)) {
            return bombSettings.unlockLevel();
        }
        return 0;
    }

    /** Team deathmatch and capture the flag: the room's host can switch the shop on (bomb always has it). */
    @Override
    public List<RoomOption> roomOptions(ModeSpec mode) {
        if (isBomb(mode) || isEvent(mode)) {
            return List.of();
        }
        return List.of(new RoomOption(SHOP_OPTION, messages.get("room-option.shop"),
                List.of(messages.get("room-option.shop-lore")), Gun.shopItem(messages), shopLevel));
    }

    @Override
    public String id() {
        return "paintball";
    }

    @Override
    public Component displayName() {
        return messages.get("game.name");
    }

    @Override
    public Component displayName(Lang lang) {
        return messages.get(lang, "game.name");
    }

    @Override
    public Material icon() {
        return Material.SNOWBALL;
    }

    @Override
    public ItemStack iconItem() {
        return PackItems.item(Material.PAPER, PackAssets.GUN, PackAssets.RED);
    }

    /** Team deathmatch shows the gun, capture the flag a flag. */
    @Override
    public ItemStack modeIcon(ModeSpec mode) {
        if (isBomb(mode)) {
            return PackItems.item(Material.PAPER, PackAssets.BOMB, null);
        }
        return isCtf(mode) ? PackItems.item(Material.PAPER, PackAssets.FLAG, PackAssets.BLUE) : iconItem();
    }

    /** Sets the survival money of public matches; call before registering the game. */
    void rewardRules(RewardRules rules) {
        rewardRules = rules;
    }

    /** One public queue per mode: aims for 3v3, starts with whoever is there after 2 minutes (at least 1v1). */
    @Override
    public Optional<PublicQueueRules> publicQueueRules(ModeSpec mode) {
        return isEvent(mode) ? Optional.empty() : Optional.of(PublicQueueRules.paintballDefaults());
    }

    @Override
    public Optional<RewardRules> rewardRules() {
        return Optional.of(rewardRules);
    }

    /**
     * The bomb mode (it always has the shop) is played in rooms only, not in a public queue; the event mode
     * has neither.
     */
    @Override
    public boolean publicQueue(ModeSpec mode) {
        return !isBomb(mode) && !isEvent(mode);
    }

    /** The event mode is not offered in rooms, {@code /solo} or the modes menu; the event plugin starts it. */
    @Override
    public boolean roomMode(ModeSpec mode) {
        return !isEvent(mode);
    }

    @Override
    public List<ModeSpec> modes() {
        return List.of(tdm, ctf, bomb, event, ctfEvent);
    }

    @Override
    public List<String> stats() {
        return STATS;
    }

    @Override
    public Component statName(String stat) {
        return messages.get("stat." + stat);
    }

    /** Paintball alone means against bots: listed in {@code /solo}. */
    @Override
    public boolean supportsSolo() {
        return true;
    }

    /**
     * {@code /solo}: pick the bots, then the room starts with the host on a random team. (In a room the
     * host adds bots with the room menu's bot buttons instead; see RoomService#start.)
     */
    @Override
    public boolean startAlone(Player host, ModeSpec mode, IntConsumer startOnTeam) {
        Runnable pickBots = () -> BotMenu.open(host, this, mode, choice -> {
            int team = ThreadLocalRandom.current().nextInt(2);
            List<Integer> perTeam = team == 0 ? List.of(choice.perTeam() - 1, choice.perTeam())
                    : List.of(choice.perTeam(), choice.perTeam() - 1);
            botSetups.put(host.getUniqueId(), new BotSetup(choice.level(), perTeam));
            startOnTeam.accept(team);
        });
        // New to the bomb mode: the intro first, then the bot picker.
        if (isBomb(mode) && tutorial != null && !tutorial.seenIntro(host)) {
            tutorial.introIfNew(host, () -> {
                if (host.isOnline() && !players.containsKey(host.getUniqueId())) {
                    pickBots.run();
                }
            });
        } else {
            pickBots.run();
        }
        return true;
    }

    /** A room switched to the bomb mode (or the player joined one): the intro, the first time. */
    @Override
    public void roomModeChosen(Player player, ModeSpec mode) {
        if (isBomb(mode) && tutorial != null && !tutorial.seenIntro(player)) {
            // Back to the room menu the dialog covered.
            tutorial.introIfNew(player, () -> player.performCommand("room"));
        }
    }

    public void tutorial(Tutorial tutorial, BombSettings guidedSettings) {
        this.tutorial = tutorial;
        this.guidedSettings = guidedSettings;
    }

    /**
     * Makes the player's next match the guided match, with these bots per team (team 0 is the
     * player's); a null level forgets it again.
     */
    public void prepareGuided(UUID player, BotLevel level, List<Integer> perTeam) {
        if (level == null) {
            guidedPending.remove(player);
            botSetups.remove(player);
            return;
        }
        guidedPending.add(player);
        botSetups.put(player, new BotSetup(level, perTeam));
    }

    /** The player of a starting bomb match who asked for the guided match (once), or null. */
    public UUID takeGuided(MatchContext ctx) {
        for (int team = 0; team < ctx.teamCount(); team++) {
            for (Player p : ctx.team(team)) {
                if (guidedPending.remove(p.getUniqueId())) {
                    return p.getUniqueId();
                }
            }
        }
        return null;
    }

    public BombSettings guidedSettings() {
        return guidedSettings != null ? guidedSettings : bombSettings;
    }

    /** The guided match is over: the tutorial offers what's next once the player is back in the lobby. */
    public void guidedOver(UUID player) {
        if (tutorial != null) {
            tutorial.guidedOver(player);
        }
    }

    /** A room's host can add bots to the teams, at any level. */
    @Override
    public List<Component> roomBotLevels(ModeSpec mode) {
        return java.util.Arrays.stream(BotLevel.values()).map(l -> messages.get("bot.level." + l.id())).toList();
    }

    /** The bots a room's host added, for the match that starts now; all zeros forgets them. */
    @Override
    public void roomBots(List<UUID> players, ModeSpec mode, List<Integer> perTeam, int level) {
        players.forEach(botSetups::remove);
        if (players.isEmpty() || perTeam.stream().allMatch(n -> n <= 0)) {
            return;
        }
        BotLevel[] levels = BotLevel.values();
        botSetups.put(players.getFirst(), new BotSetup(levels[Math.floorMod(level, levels.length)], perTeam));
    }

    /** The bots a player chose for their next match, once; null when they did not. */
    public BotSetup takeBots(UUID player) {
        return botSetups.remove(player);
    }

    public BotMenu.Choice botChoice(UUID player) {
        return botChoices.getOrDefault(player, new BotMenu.Choice(BotLevel.NORMAAL, 1));
    }

    public void rememberBotChoice(UUID player, BotMenu.Choice choice) {
        botChoices.put(player, choice);
    }

    @Override
    public MatchHandler newMatch(MatchContext context) {
        PaintballMatch.Mode mode = isBomb(context.mode()) ? PaintballMatch.Mode.BOMB
                : isCtf(context.mode()) ? PaintballMatch.Mode.CTF : PaintballMatch.Mode.TDM;
        return new PaintballMatch(context, this, mode);
    }

    public Plugin plugin() {
        return plugin;
    }

    public Settings settings() {
        return settings;
    }

    public BombSettings bombSettings() {
        return bombSettings;
    }

    public ShopCash shopCash() {
        return shopCash;
    }

    public LangMessages messages() {
        return messages;
    }

    /** player id or paintball entity id -> match; maintained by the matches. */
    public Map<UUID, PaintballMatch> players() {
        return players;
    }

    public Map<UUID, PaintballMatch> balls() {
        return balls;
    }
}
