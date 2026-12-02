package be.dbsdw.minigames.tips;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.progress.ProgressService;
import be.dbsdw.minigames.progress.Rank;
import be.dbsdw.minigames.survivalcore.Guide;
import be.dbsdw.minigames.survivalcore.SurvivalUi;
import be.dbsdw.minigames.survivalcore.UiSound;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/**
 * The tips and explanations at run time: one task per online player (on the player's own thread, Folia) counts active
 * play, notices the moments tips wait for and shows at most one tip when {@link Pacer} allows. State lives in the
 * player's data ({@link TipState}), so it follows the player and needs no files.
 */
final class TipService implements Guide.Handler {
    /** Seconds between two checks of a player. */
    static final int TICK_SECONDS = 20;
    /** Seconds without moving, looking, chatting or commands before a player counts as AFK. */
    static final long AFK_SECONDS = 180;
    /** Seconds after PvP damage that count as fighting. */
    static final long COMBAT_SECONDS = 30;
    /** Seconds no tip comes after a dialog was opened (the player is reading). */
    static final long DIALOG_SECONDS = 60;
    /** Blocks from the first home before the /home tip fits. */
    static final int HOME_DISTANCE = 500;
    /** Seconds after login before the Welcome opens (AuthMe and the pack prompt go first). */
    static final long WELCOME_DELAY_TICKS = 80;

    /** Items players usually gather in stacks and can sell in the shop. */
    private static final Set<Material> SELLABLE = EnumSet.of(Material.COBBLESTONE, Material.COBBLED_DEEPSLATE,
            Material.STONE, Material.DIRT, Material.ANDESITE, Material.DIORITE, Material.GRANITE, Material.TUFF,
            Material.NETHERRACK, Material.SAND, Material.GRAVEL, Material.WHEAT, Material.CARROT, Material.POTATO,
            Material.SUGAR_CANE, Material.BAMBOO, Material.KELP, Material.PUMPKIN, Material.MELON_SLICE,
            Material.ROTTEN_FLESH, Material.BONE, Material.STRING, Material.GUNPOWDER, Material.ARROW, Material.COAL,
            Material.RAW_IRON, Material.IRON_INGOT, Material.RAW_COPPER, Material.COPPER_INGOT, Material.REDSTONE,
            Material.LAPIS_LAZULI, Material.QUARTZ, Material.CACTUS, Material.SPIDER_EYE, Material.EGG);

    /** One online player's live data next to the stored state. */
    static final class Session {
        final TipState state;
        final Set<String> queue = new LinkedHashSet<>();
        long sessionActive;
        volatile long lastActivity = System.currentTimeMillis();
        volatile long combatUntil;
        long dialogUntil;
        final WelcomeHold welcome = new WelcomeHold();
        String lastSpot = "";
        ScheduledTask task;

        Session(TipState state) {
            this.state = state;
        }
    }

    private final Plugin plugin;
    private final LangMessages messages;
    private final Dialogs dialogs;
    private final NamespacedKey stateKey;
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();
    private TipsMenu menu;

    TipService(Plugin plugin, LangMessages messages) {
        this.plugin = plugin;
        this.messages = messages;
        this.dialogs = new Dialogs(plugin, messages);
        this.stateKey = new NamespacedKey(plugin, "state");
    }

    Plugin plugin() {
        return plugin;
    }

    void menu(TipsMenu menu) {
        this.menu = menu;
    }

    Dialogs dialogs() {
        return dialogs;
    }

    LangMessages messages() {
        return messages;
    }

    // ---- sessions ---------------------------------------------------------------------------------------------------

    /** Starts tracking a player who joined (on their thread). */
    void start(Player player) {
        String stored = player.getPersistentDataContainer().get(stateKey, PersistentDataType.STRING);
        Session session = new Session(TipState.decode(stored));
        Session old = sessions.put(player.getUniqueId(), session);
        if (old != null && old.task != null) {
            old.task.cancel();
        }
        session.task = player.getScheduler().runAtFixedRate(plugin, task -> tick(player),
                () -> stop(player.getUniqueId()), TICK_SECONDS * 20L, TICK_SECONDS * 20L);
    }

    /** Saves and forgets a player who left. */
    void stop(Player player) {
        Session session = sessions.get(player.getUniqueId());
        if (session != null) {
            save(player, session);
        }
        stop(player.getUniqueId());
    }

    private void stop(UUID id) {
        Session session = sessions.remove(id);
        if (session != null && session.task != null) {
            session.task.cancel();
        }
    }

    void stopAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            Session session = sessions.get(player.getUniqueId());
            if (session != null) {
                // The PDC write is safe enough here: the server is stopping or the plugin is going away.
                save(player, session);
            }
        }
        sessions.keySet().forEach(this::stop);
    }

    Session session(Player player) {
        return sessions.get(player.getUniqueId());
    }

    private void save(Player player, Session session) {
        player.getPersistentDataContainer().set(stateKey, PersistentDataType.STRING, session.state.encode());
    }

    void activity(Player player) {
        Session session = session(player);
        if (session != null) {
            session.lastActivity = System.currentTimeMillis();
        }
    }

    void combat(Player player) {
        Session session = session(player);
        if (session != null) {
            session.combatUntil = System.currentTimeMillis() + COMBAT_SECONDS * 1000;
        }
    }

    // ---- the tick -----------------------------------------------------------------------------------------------------

    private void tick(Player player) {
        Session session = session(player);
        if (session == null || !player.isOnline()) {
            return;
        }
        long now = System.currentTimeMillis();
        Location at = player.getLocation();
        String spot = at.getWorld().getName() + at.getBlockX() + "," + at.getBlockY() + "," + at.getBlockZ() + ","
                + Math.round(at.getYaw()) + "," + Math.round(at.getPitch());
        if (!spot.equals(session.lastSpot)) {
            session.lastSpot = spot;
            session.lastActivity = now;
        }
        boolean afk = now - session.lastActivity > AFK_SECONDS * 1000;
        if (!afk) {
            session.state.addActive(TICK_SECONDS);
            session.sessionActive += TICK_SECONDS;
        }
        moments(player, session, at);
        if (!session.state.done("student") && isStudent(player)) {
            session.state.markDone("student");
        }
        if (session.welcome.waiting()) {
            boolean ready = !player.isDead() && now >= session.dialogUntil && now >= session.combatUntil;
            if (session.welcome.check(welcomeSeen(session), ready, SurvivalGate.value(player))) {
                showWelcome(player);
            }
        }
        if (!afk && !player.isDead() && now >= session.dialogUntil) {
            Pacer.Now state = new Pacer.Now(session.sessionActive, false, now < session.combatUntil);
            Pacer.next(session.state, state, session.queue, tip -> canShow(player, tip)).ifPresent(tip -> {
                session.queue.remove(tip.id());
                session.state.markShown(tip.id());
                sendTip(player, tip);
            });
        }
        session.queue.removeIf(id -> session.state.done(id) || session.state.shown(id).count() >= Pacer.MAX_SHOWS);
        save(player, session);
    }

    /** The moments the tick notices by looking at the player. */
    private void moments(Player player, Session session, Location at) {
        TipState state = session.state;
        World world = at.getWorld();
        if (world.getEnvironment() == World.Environment.NORMAL) {
            long time = world.getTime();
            if (time >= 12542 && time <= 23460) {
                queue(session, "sethome");
            }
        }
        if (state.done("sethome") && state.home() != null) {
            String[] home = state.home().split(":", 3);
            if (home.length == 3 && home[2].equals(world.getName())) {
                try {
                    double dx = at.getX() - Integer.parseInt(home[0]);
                    double dz = at.getZ() - Integer.parseInt(home[1]);
                    if (dx * dx + dz * dz > (double) HOME_DISTANCE * HOME_DISTANCE) {
                        queue(session, "home");
                    }
                } catch (NumberFormatException e) {
                    state.home(null);
                }
            }
        }
        if (session.sessionActive >= 600 && Bukkit.getOnlinePlayers().size() > 1) {
            queue(session, "tpa");
        }
        PlayerInventory inventory = player.getInventory();
        if (fullStackToSell(inventory)) {
            queue(session, "shop");
        }
        if (inventory.firstEmpty() == -1) {
            queue(session, "sell");
        }
        if (state.done("shop")) {
            queue(session, "worth");
        }
        if (state.done("sell")) {
            queue(session, "ah");
        }
    }

    private static boolean fullStackToSell(PlayerInventory inventory) {
        for (ItemStack item : inventory.getStorageContents()) {
            if (item != null && item.getAmount() >= 64
                    && (SELLABLE.contains(item.getType()) || Tag.LOGS.isTagged(item.getType()))) {
                return true;
            }
        }
        return false;
    }

    private static void queue(Session session, String id) {
        if (!session.state.done(id)) {
            session.queue.add(id);
        }
    }

    /** Queues a moment tip for the player (on their thread). */
    void queue(Player player, String id) {
        Session session = session(player);
        if (session != null && Tips.get(id) != null) {
            queue(session, id);
        }
    }

    // ---- what fits whom -------------------------------------------------------------------------------------------

    static boolean isStudent(Player player) {
        return player.hasPermission("group.dbsdw");
    }

    /** Bedrock players (Geyser/Floodgate) have UUIDs starting with zeros; they get chat instead of dialogs. */
    static boolean isBedrock(Player player) {
        return player.getUniqueId().getMostSignificantBits() == 0;
    }

    /** Whether the player may run {@code label}; false when the server has no such command. */
    static boolean mayRun(Player player, String label) {
        Command command = Bukkit.getCommandMap().getCommand(label);
        return command != null && command.testPermissionSilent(player);
    }

    /** Whether the tip fits the player at all (permission, rank), regardless of pacing. */
    boolean canShow(Player player, Tip tip) {
        if (tip.needs() != null && !mayRun(player, tip.needs())) {
            return false;
        }
        return switch (tip.id()) {
            case "student" -> !isStudent(player);
            case "chunkloader" -> rank(player).ordinal() >= Rank.SKILLED.ordinal();
            default -> true;
        };
    }

    private static Rank rank(Player player) {
        try {
            return ProgressService.get().rank(player);
        } catch (RuntimeException e) {
            return Rank.BEGINNER;
        }
    }

    // ---- done -------------------------------------------------------------------------------------------------------

    /** A typed command: tips waiting for it are done; the first /sethome also remembers where the home is. */
    void command(Player player, String typed) {
        Session session = session(player);
        if (session == null) {
            return;
        }
        session.lastActivity = System.currentTimeMillis();
        boolean changed = false;
        for (Tip tip : Tips.ALL) {
            if (session.state.done(tip.id()) || (tip.needs() != null && !mayRun(player, tip.needs()))) {
                continue;
            }
            for (String pattern : tip.commands()) {
                if (CommandMatch.matches(typed, pattern)) {
                    changed |= session.state.markDone(tip.id());
                    break;
                }
            }
        }
        if (CommandMatch.label(typed).equals("sethome") && session.state.home() == null) {
            Location at = player.getLocation();
            session.state.home(at.getBlockX() + ":" + at.getBlockZ() + ":" + at.getWorld().getName());
            changed = true;
        }
        if (changed) {
            session.queue.removeIf(session.state::done);
            save(player, session);
        }
    }

    /** "Got it": the tip is done. */
    void gotIt(Player player, String id) {
        Session session = session(player);
        if (session != null && Tips.get(id) != null && session.state.markDone(id)) {
            session.queue.remove(id);
            save(player, session);
            player.sendMessage(messages.get(player, "tips.got-it", Placeholder.component("name", messages.get(player, "tip." + id + ".name"))));
        }
    }

    boolean done(Player player, String id) {
        Session session = session(player);
        return session != null && session.state.done(id);
    }

    @Override
    public void milestone(Player player, String key) {
        Session session = session(player);
        if (session == null) {
            return;
        }
        switch (key) {
            case Guide.QUEST_CLAIM -> {
                queue(session, "daily");
                queue(session, "track");
            }
            case Guide.QUEST_TRACK -> session.state.markDone("track");
            case Guide.QUEST_PERIODIC -> session.state.markDone("daily");
            case Guide.RANK_UP -> queue(session, "profile");
            default -> { }
        }
        session.queue.removeIf(session.state::done);
        save(player, session);
    }

    void reset(Player player) {
        Session session = session(player);
        if (session != null) {
            session.state.clear();
            session.queue.clear();
            session.sessionActive = 0;
            save(player, session);
        }
    }

    // ---- showing a tip ----------------------------------------------------------------------------------------------

    private void sendTip(Player player, Tip tip) {
        Component more = messages.get(player, "tips.button.more")
                .hoverEvent(HoverEvent.showText(messages.get(player, "tips.button.more-hover")))
                .clickEvent(ClickEvent.runCommand("/tips more " + tip.id()));
        Component gotIt = messages.get(player, "tips.button.got-it")
                .hoverEvent(HoverEvent.showText(messages.get(player, "tips.button.got-it-hover")))
                .clickEvent(ClickEvent.runCommand("/tips gotit " + tip.id()));
        Component line = messages.get(player, "tips.line", Placeholder.component("text",
                        messages.get(player, "tip." + tip.id() + ".short")
                                .hoverEvent(HoverEvent.showText(messages.get(player, "tip." + tip.id() + ".hover")))))
                .append(Component.space()).append(more).append(Component.space()).append(gotIt);
        player.sendMessage(Component.empty());
        player.sendMessage(line);
        player.sendMessage(Component.empty());
        SurvivalUi.get().play(player, UiSound.PAGE);
    }

    /** The tip's own dialog: its icon, the long text, Got it / All tips / Close. */
    void showTip(Player player, Tip tip) {
        Session session = session(player);
        if (session != null) {
            session.dialogUntil = System.currentTimeMillis() + DIALOG_SECONDS * 1000;
        }
        if (isBedrock(player)) {
            player.sendMessage(messages.get(player, "tips.dialog.title", Placeholder.component("name", messages.get(player, "tip." + tip.id() + ".name"))));
            player.sendMessage(messages.get(player, "tip." + tip.id() + ".text"));
            return;
        }
        Material material = Material.matchMaterial(tip.icon());
        ItemStack icon = new ItemStack(material == null ? Material.PAPER : material);
        List<Dialogs.Button> buttons = new ArrayList<>();
        if (!done(player, tip.id())) {
            buttons.add(new Dialogs.Button("tips.dialog.got-it", p -> {
                gotIt(p, tip.id());
                p.closeDialog();
            }));
        }
        buttons.add(new Dialogs.Button("tips.dialog.all", p -> {
            p.closeDialog();
            menu.open(p);
        }));
        buttons.add(new Dialogs.Button("tips.dialog.close", Player::closeDialog));
        Component note = canShow(player, tip) ? Component.empty() : messages.get(player, "tips.dialog.not-for-you");
        dialogs.show(player, messages.get(player, "tips.dialog.title", Placeholder.component("name", messages.get(player, "tip." + tip.id() + ".name"))),
                -1, messages.get(player, "tip." + tip.id() + ".text").append(note),
                List.of(new Dialogs.Item(icon, messages.get(player, "tip." + tip.id() + ".short"))), buttons);
    }

    // ---- explanations -----------------------------------------------------------------------------------------------

    @Override
    public void gate(Player player, String id, Runnable open) {
        Intros.Intro intro = Intros.get(id);
        Session session = session(player);
        if (intro == null || session == null || session.state.intro(id) >= intro.version()) {
            open.run();
            return;
        }
        player.sendMessage(messages.get(player, "intro.first-time"));
        showIntro(player, intro, 0, p -> open.run());
    }

    private static boolean welcomeSeen(Session session) {
        return session.state.intro(Intros.WELCOME.id()) >= Intros.WELCOME.version();
    }

    private void showWelcome(Player player) {
        showIntro(player, Intros.WELCOME, 0, p -> queue(p, "language"));
    }

    /**
     * The Welcome, once per version, a little after login. While survival is not open (the opening event) it waits,
     * not marked as seen; {@link #tick} shows it to who is still online when survival opens.
     */
    void welcome(Player player) {
        player.getScheduler().runDelayed(plugin, task -> {
            Session session = session(player);
            if (session != null && session.welcome.login(welcomeSeen(session), SurvivalGate.value(player))) {
                showWelcome(player);
            }
        }, null, WELCOME_DELAY_TICKS);
    }

    /**
     * Page {@code page} of an explanation. It counts as seen as soon as it opens, so Escape skips it for good; the
     * last page's button (and Skip) run {@code then}.
     */
    void showIntro(Player player, Intros.Intro intro, int page, Consumer<Player> then) {
        Session session = session(player);
        if (session != null) {
            session.state.seeIntro(intro.id(), intro.version());
            session.dialogUntil = System.currentTimeMillis() + DIALOG_SECONDS * 1000;
            save(player, session);
        }
        if (isBedrock(player)) {
            for (int i = 0; i < intro.pages(); i++) {
                String key = "intro." + intro.id() + "." + i;
                player.sendMessage(Component.empty());
                player.sendMessage(messages.get(player, key + ".title"));
                player.sendMessage(messages.get(player, key + ".text"));
            }
            then.accept(player);
            return;
        }
        int last = intro.pages() - 1;
        List<Dialogs.Button> buttons = new ArrayList<>();
        if (page == 0) {
            buttons.add(new Dialogs.Button("intro.button.skip", p -> {
                p.closeDialog();
                then.accept(p);
            }));
        } else {
            buttons.add(new Dialogs.Button("intro.button.back", p -> showIntro(p, intro, page - 1, then)));
        }
        if (page < last) {
            buttons.add(new Dialogs.Button("intro.button.next", p -> {
                SurvivalUi.get().play(p, UiSound.PAGE);
                showIntro(p, intro, page + 1, then);
            }));
        } else {
            buttons.add(new Dialogs.Button("intro.button.done", p -> {
                p.closeDialog();
                SurvivalUi.get().play(p, UiSound.CLAIM);
                then.accept(p);
            }));
        }
        String key = "intro." + intro.id() + "." + page;
        dialogs.show(player, messages.get(player, key + ".title").append(messages.get(player, "intro.page",
                        Placeholder.unparsed("page", Integer.toString(page + 1)),
                        Placeholder.unparsed("pages", Integer.toString(intro.pages())))),
                intro.firstCard() + page, messages.get(player, key + ".text"), List.of(), buttons);
    }

    /** The /tutorial menu: replay one of the explanations. */
    void tutorialMenu(Player player) {
        if (isBedrock(player)) {
            for (Intros.Intro intro : Intros.ALL) {
                showIntro(player, intro, 0, p -> { });
            }
            return;
        }
        List<Dialogs.Button> buttons = new ArrayList<>();
        buttons.add(new Dialogs.Button("tutorial.button.welcome", p -> showIntro(p, Intros.WELCOME, 0, x -> { })));
        buttons.add(new Dialogs.Button("tutorial.button.quests", p -> showIntro(p, Intros.QUESTS, 0, x -> x.performCommand("quests"))));
        buttons.add(new Dialogs.Button("tutorial.button.collections", p -> showIntro(p, Intros.COLLECTIONS, 0, x -> x.performCommand("collections"))));
        buttons.add(new Dialogs.Button("tutorial.button.tips", p -> {
            p.closeDialog();
            menu.open(p);
        }));
        dialogs.show(player, messages.get(player, "tutorial.title"), Intros.MENU_CARD, messages.get(player, "tutorial.text"),
                List.of(), buttons);
    }
}
