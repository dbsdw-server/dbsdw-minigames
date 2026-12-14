package be.dbsdw.minigames.event;

import be.dbsdw.minigames.core.api.EventHooks;
import be.dbsdw.minigames.core.api.EventPlay;
import be.dbsdw.minigames.core.lobby.LobbyService;
import be.dbsdw.minigames.core.api.MatchStarter;
import be.dbsdw.minigames.core.api.ModeSpec;
import be.dbsdw.minigames.event.rules.CountGrace;
import be.dbsdw.minigames.event.rules.Counting;
import be.dbsdw.minigames.event.rules.EventAction;
import be.dbsdw.minigames.event.rules.EventAction.BreakStarted;
import be.dbsdw.minigames.event.rules.EventAction.Ended;
import be.dbsdw.minigames.event.rules.EventAction.Extended;
import be.dbsdw.minigames.event.rules.EventAction.Lowered;
import be.dbsdw.minigames.event.rules.EventAction.OpenSurvival;
import be.dbsdw.minigames.event.rules.EventAction.QueueOpened;
import be.dbsdw.minigames.event.rules.EventAction.Reminder;
import be.dbsdw.minigames.event.rules.EventAction.Start;
import be.dbsdw.minigames.event.rules.EventFormat;
import be.dbsdw.minigames.event.rules.EventMachine;
import be.dbsdw.minigames.event.rules.EventState;
import be.dbsdw.minigames.event.rules.FlowPlan;
import be.dbsdw.minigames.event.rules.FlowPlan.VoteStage;
import be.dbsdw.minigames.event.rules.VoteBox;
import be.dbsdw.minigames.event.rules.Phase;
import be.dbsdw.minigames.event.rules.PlayLock;
import be.dbsdw.minigames.event.rules.PresenceBook;
import be.dbsdw.minigames.event.rules.RoundStarter;
import be.dbsdw.minigames.event.rules.StatusPlan;
import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.travel.EventStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * The event on the minigame server: carries out what {@link EventMachine} decides, and tells it what happened.
 * Everything here runs on the main thread, except {@link #statusText()}, {@link #presence()} and
 * {@link #remoteLeave(UUID)}, which are for HTTP threads and only touch thread-safe state.
 */
final class EventController implements EventDialogs.Actions {
    /** The game the event plays. */
    static final String GAME = "paintball";
    private static final String ADMIN = "minigames.admin";

    /** One line of text about where the event stands: the message key and the placeholders it needs. */
    private record Line(String key, List<TagResolver> resolvers) {
        TagResolver[] resolverArray() {
            return resolvers.toArray(new TagResolver[0]);
        }
    }

    /** What the gates, the dialogs and the bar read; replaced once a second. */
    private record View(Phase phase, StatusPlan plan, int counting, boolean window, Instant at) {}

    private final Plugin plugin;
    private final LangMessages messages;
    private final EventSettings settings;
    private final EventHooks hooks;
    private final MatchStarter matches;
    private final ModeSpec bigMode;
    private final ModeSpec tdm;
    /** The event's capture the flag (Kristaldiep); null when Paintball lacks it: then there is no vote. */
    private final ModeSpec ctfMode;
    /** Paintball's range and warm-up; null when Paintball does not offer them. */
    private final EventPlay play;
    /** Sends spectators back to the lobby; null when MinigameCore lacks it. */
    private final LobbyService lobby;
    private final EventState state;
    private final EventMachine machine;
    private final EventStore store;
    private final CountGrace grace;
    private final PresenceBook presence = new PresenceBook();
    private final RoundStarter round = new RoundStarter(this::launch);
    private final EventBar bar = new EventBar();
    private final EventDialogs dialogs;
    private final Logger log;
    /** Players who have seen the join dialog since they joined (removed on quit). */
    private final Set<UUID> dialogShown = new HashSet<>();
    /** Players who saw the welcome screen (once per server start). */
    private final Set<UUID> welcomed = new HashSet<>();
    /** Players watching the running round as spectators (they joined while it was played). */
    private final Set<UUID> watching = new HashSet<>();
    /** The vote between Maanwoud team deathmatch (option 0) and Kristaldiep capture the flag (option 1). */
    private final VoteBox vote = new VoteBox(2);
    /** Players shown the vote dialog who have not voted yet: it is closed for them when the vote closes. */
    private final Set<UUID> voteDialogOpen = new HashSet<>();
    /** The vote was opened by staff (it is not tied to a planned start). */
    private boolean staffVote;
    /** Staff fixed the next round's option; null: the vote decides. */
    private Integer picked;
    /** The last vote's winner, used by a start without a vote (a replay, an instant staff start). */
    private int chosen;
    /** When a staff start ({@code /event start}) happens; null when none is counting down. */
    private Instant manualAt;
    /** Staff override of the warm-up: null automatic, true open (when possible), false closed. */
    private Boolean warmupOverride;
    /** The mode of each group of the round being started (by identity: the launcher gets the same lists). */
    private final Map<List<UUID>, ModeSpec> groupModes = new IdentityHashMap<>();
    /** The groups of the round now playing, to find a match to watch. */
    private List<List<UUID>> playingGroups = List.of();

    private Map<String, Object> lastSaved;
    private volatile String statusText = "";
    private volatile View view;
    private volatile boolean closed;
    /** Writes each match's time-coded log; null when it is off. */
    private final EventLog recorder;

    EventController(Plugin plugin, LangMessages messages, EventSettings settings, EventHooks hooks,
                    MatchStarter matches, ModeSpec bigMode, ModeSpec tdm, ModeSpec ctfMode, EventPlay play,
                    LobbyService lobby, EventState state, EventStore store, EventLog recorder, Instant enabledAt) {
        this.recorder = recorder;
        this.plugin = plugin;
        this.messages = messages;
        this.settings = settings;
        this.hooks = hooks;
        this.matches = matches;
        this.bigMode = bigMode;
        this.tdm = tdm;
        this.ctfMode = ctfMode;
        this.play = play;
        this.lobby = lobby;
        this.state = state;
        this.store = store;
        this.machine = new EventMachine(settings.times(), state);
        this.grace = new CountGrace(enabledAt, CountGrace.DEFAULT);
        this.dialogs = new EventDialogs(plugin, messages, this);
        this.log = plugin.getLogger();
    }

    // Start and stop

    /** After the state is loaded: a round that died with the server is replanned, then the first look. */
    void start() {
        Instant now = Instant.now();
        perform(machine.restored(now), now);
        log.info("[event] state: phase " + state.phase() + ", round " + state.round() + ", " + state.queue().size()
                + " queued, survival " + (state.opened() ? "open" : "closed") + ", next start " + state.nextStart());
        settle(now);
    }

    /** The gate that holds players back from survival until it opens (staff may always go). */
    Component travelGate(Player player) {
        return state.opened() || player.hasPermission(ADMIN) ? null : messages.get(player, "gate.survival-closed");
    }

    /** The gate that keeps players out of other queues and rooms while a start is near. */
    Component playGate(Player player) {
        View v = view;
        return PlayLock.locked(v.window(), v.plan().willStart(), state.queued(player.getUniqueId()))
                ? messages.get(player, "gate.play-locked") : null;
    }

    void shutdown() {
        closed = true;
        bar.hideAll(Bukkit.getOnlinePlayers());
        endWatching();
    }

    EventState state() {
        return state;
    }

    // HTTP threads

    /** The status survival polls; replaced once a second and after changes. */
    String statusText() {
        return statusText;
    }

    PresenceBook presence() {
        return presence;
    }

    /**
     * Takes a player out of the queue because they pressed the button on survival. Safe from any thread: the
     * state is synchronized; the notice and the save are done on the main thread.
     */
    boolean remoteLeave(UUID id) {
        boolean was = state.leave(id);
        if (was) {
            try {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    Player player = Bukkit.getPlayer(id);
                    if (player != null) {
                        player.sendMessage(messages.get(player, "leave.left"));
                    }
                    tick();
                });
            } catch (RuntimeException e) {
                log.warning("[event] could not hand a leave over to the main thread: " + e.getMessage());
            }
        }
        return was;
    }

    // The clock

    /** Once a second. */
    void tick() {
        if (closed) {
            return;
        }
        Instant now = Instant.now();
        try {
            step(now);
        } catch (RuntimeException e) {
            log.log(Level.SEVERE, "[event] the clock failed", e);
        }
        settle(now);
    }

    private void step(Instant now) {
        if (!state.opened() && !now.isBefore(settings.latestOpening())) {
            log.warning("[event] the latest opening time has come and no match is over: survival opens");
            perform(machine.openSurvival(), now);
        }
        if (round.active()) {
            finish(round.tick(now), now);
            return;
        }
        if (!grace.mayTick(state.phase(), now, settings.times())) {
            return;
        }
        flow(now);
        perform(machine.tick(now, counting(now)), now);
    }

    // The extras around a start: vote, warm-up, staff start

    private void flow(Instant now) {
        Phase phase = state.phase();
        if (manualAt != null && (phase == Phase.PLAYING || phase == Phase.ENDED || phase == Phase.BEFORE)) {
            manualAt = null;
        }
        FlowPlan plan = settings.flow();
        Instant upcoming = upcoming();
        VoteStage stage = plan.vote(phase, upcoming, now);
        // The warm-up first: it closes when the vote opens, and sending its players to the lobby closes their open
        // screen (LobbyService.reset closes the inventory, which closes a dialog too). The vote dialog comes after.
        boolean auto = plan.warmup(phase, settings.times().start(), upcoming, round.active(), now);
        boolean safe = (phase == Phase.SIGNUP || phase == Phase.WAITING || phase == Phase.BREAK) && !round.active()
                && stage == VoteStage.NONE && !vote.isOpen();
        boolean want = warmupOverride == null ? auto : warmupOverride && safe;
        if (want) {
            openWarmup();
        } else {
            closeWarmup();
        }
        if (vote.isOpen()) {
            if (!now.isBefore(vote.closesAt())) {
                closeVote();
            } else if (stage == VoteStage.NONE && !staffVote) {
                vote.reset(); // the start it was for fell through; a later start gets a fresh vote
                log.info("[event] vote dropped: the start fell through");
            }
        } else if (stage == VoteStage.OPEN && picked == null && ctfMode != null && !vote.heldFor(upcoming)) {
            openVote(upcoming, plan.voteCloses(upcoming), false);
        }
        if (manualAt != null && !now.isBefore(manualAt)) {
            manualAt = null;
            List<EventAction> actions = machine.forceStart(now, counting(now));
            if (actions.isEmpty()) {
                log.info("[event] staff start fell through: fewer than 2 count");
                broadcastQueued("manual.failed");
            }
            perform(actions, now);
        }
    }

    /** The start that is coming for sure (a staff countdown, or a planned start with enough players), or null. */
    private Instant upcoming() {
        Instant planned = state.nextStart();
        View v = view;
        boolean will = planned != null && v != null && v.plan().willStart();
        return FlowPlan.upcoming(manualAt, planned, will);
    }

    private void openVote(Instant forStart, Instant closes, boolean byStaff) {
        vote.open(forStart, closes);
        staffVote = byStaff;
        long seconds = Math.max(1, Duration.between(Instant.now(), closes).toSeconds());
        log.info("[event] vote open for " + seconds + " s");
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            // Warm-up players count as in a match for the core (their arena is held). flow() closes the warm-up before
            // the vote opens; should a warm-up still run (staff vote), its players vote too.
            boolean warmingUp = play != null && play.inWarmup(id);
            if (!state.queued(id) || (matches.inMatch(id) && !warmingUp)) {
                continue;
            }
            dialogs.showVote(p, seconds);
            voteDialogOpen.add(id);
            p.sendMessage(messages.get(p, "vote.chat", Placeholder.unparsed("seconds", String.valueOf(seconds)))
                    .append(Component.space())
                    .append(clickable(p, "vote.chat-button-1", c -> vote(c, 0)))
                    .append(Component.space())
                    .append(clickable(p, "vote.chat-button-2", c -> vote(c, 1))));
        }
    }

    private void closeVote() {
        int[] counts = vote.counts();
        int winner = vote.close();
        staffVote = false;
        chosen = winner;
        log.info("[event] vote closed: " + counts[0] + " - " + counts[1] + ", option " + winner);
        // The dialog shows a fixed countdown and stays until it is closed: take it away from who did not vote, so it
        // does not hang over the match start (or the lobby when no match starts).
        for (UUID id : voteDialogOpen) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                p.closeDialog();
            }
        }
        voteDialogOpen.clear();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (state.queued(p.getUniqueId())) {
                p.sendMessage(messages.get(p, "vote.result",
                        Placeholder.component("option", messages.get(p, "vote.option-" + (winner + 1))),
                        Placeholder.unparsed("votes-1", String.valueOf(counts[0])),
                        Placeholder.unparsed("votes-2", String.valueOf(counts[1]))));
            }
        }
    }

    private void openWarmup() {
        if (play == null || play.warmupOpen()) {
            return;
        }
        if (play.openWarmup(settings.warmupArena())) {
            log.info("[event] warm-up open on " + settings.warmupArena());
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (!matches.inMatch(p.getUniqueId())) {
                    p.sendMessage(messages.get(p, "broadcast.warmup-open")
                            .append(Component.space())
                            .append(clickable(p, "broadcast.warmup-button", this::warmup)));
                }
            }
        }
    }

    private void closeWarmup() {
        if (play == null || !play.warmupOpen()) {
            return;
        }
        List<EventPlay.Score> scores = play.closeWarmup();
        log.info("[event] warm-up closed, " + scores.size() + " player(s) with kills");
        if (scores.isEmpty()) {
            return;
        }
        List<TagResolver> top = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            EventPlay.Score s = i < scores.size() ? scores.get(i) : null;
            top.add(Placeholder.unparsed("name-" + (i + 1), s == null ? "-" : s.name()));
            top.add(Placeholder.unparsed("kills-" + (i + 1), s == null ? "0" : String.valueOf(s.kills())));
        }
        broadcast("broadcast.warmup-top", top.toArray(new TagResolver[0]));
    }

    /** A text with a click that runs {@code action} for the clicking player on the main thread. */
    private Component clickable(Player viewer, String key, java.util.function.Consumer<Player> action) {
        return messages.get(viewer, key).clickEvent(ClickEvent.callback(audience -> {
            if (audience instanceof Player p) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (p.isOnline()) {
                        action.accept(p);
                    }
                });
            }
        }, options -> options.uses(ClickCallback.UNLIMITED_USES).lifetime(Duration.ofMinutes(10))));
    }

    private void broadcastQueued(String key, TagResolver... resolvers) {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (state.queued(p.getUniqueId())) {
                p.sendMessage(messages.get(p, key, resolvers));
            }
        }
    }

    // Spectators

    /** A player who arrives or joins while a round is played watches it as a spectator; false when no match runs. */
    private boolean spectate(Player player) {
        UUID id = player.getUniqueId();
        if (state.phase() != Phase.PLAYING || matches.inMatch(id) || (play != null && play.inWarmup(id))) {
            return false;
        }
        Player target = null;
        for (List<UUID> group : playingGroups) {
            for (UUID other : group) {
                Player p = Bukkit.getPlayer(other);
                if (p != null && matches.inMatch(other)) {
                    target = p;
                    break;
                }
            }
            if (target != null) {
                break;
            }
        }
        if (target == null) {
            return false;
        }
        player.setGameMode(GameMode.SPECTATOR);
        player.teleport(target.getLocation().add(0, 6, 0));
        watching.add(id);
        player.sendMessage(messages.get(player, "watch.start"));
        log.info("[event] " + player.getName() + " watches the round");
        return true;
    }

    /** Stops watching: back to the lobby. False when the player was not watching. */
    private boolean stopWatching(Player player) {
        if (!watching.remove(player.getUniqueId())) {
            return false;
        }
        if (player.getGameMode() == GameMode.SPECTATOR && !matches.inMatch(player.getUniqueId()) && lobby != null) {
            lobby.send(player);
        }
        return true;
    }

    /** The round is over: every spectator goes back to the lobby. */
    private void endWatching() {
        for (UUID id : List.copyOf(watching)) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                stopWatching(p);
                p.sendMessage(messages.get(p, "watch.over"));
            } else {
                watching.remove(id);
            }
        }
    }

    private List<UUID> counting(Instant now) {
        return Counting.list(state.queue(), id -> Bukkit.getPlayer(id) != null && matches.available(id),
                presence.online(now));
    }

    /** The round's groups have all been tried: tell the machine how many matches really started. */
    private void finish(OptionalInt started, Instant now) {
        if (started.isPresent()) {
            log.info("[event] round " + state.round() + ": " + started.getAsInt() + " match(es) started");
            perform(machine.started(now, started.getAsInt()), now);
        }
    }

    // What the machine asks for

    private void perform(List<EventAction> actions, Instant now) {
        for (EventAction action : actions) {
            log.info("[event] " + (action instanceof Start s ? "Start " + s.groups().stream().map(List::size).toList()
                    + (s.big() ? " big" : " small") : action.toString()));
            switch (action) {
                case QueueOpened q -> broadcast("broadcast.queue-opened", time(settings.times().start()));
                case Reminder r -> {
                    // The break's own broadcast already said when the next round is.
                    if (state.phase() != Phase.BREAK
                            || Duration.ofMinutes(r.minutes()).compareTo(settings.times().breakTime()) < 0) {
                        broadcast("broadcast.reminder", Placeholder.unparsed("minutes", String.valueOf(r.minutes())),
                                Placeholder.unparsed("ready", String.valueOf(counting(now).size())),
                                Placeholder.unparsed("needed", String.valueOf(machine.needed(now))));
                    }
                }
                case Extended e -> broadcast("broadcast.extended", time(e.deadline()));
                case Lowered l -> broadcast("broadcast.lowered", time(l.deadline()),
                        Placeholder.unparsed("needed", String.valueOf(l.needed())));
                case Start s -> {
                    closeWarmup();
                    if (vote.isOpen()) {
                        closeVote();
                    }
                    planModes(s);
                    finish(round.begin(now, s.groups(), s.big()), now);
                }
                case OpenSurvival o -> broadcast("broadcast.survival-open");
                case BreakStarted b -> {
                    endWatching();
                    broadcast("broadcast.break", time(b.nextStart()),
                            Placeholder.unparsed("needed", String.valueOf(settings.times().needed())));
                }
                case Ended e -> {
                    round.cancel();
                    endWatching();
                    closeWarmup();
                    manualAt = null;
                    for (UUID id : machine.endedQueue()) {
                        Player player = Bukkit.getPlayer(id);
                        if (player != null) {
                            player.sendMessage(messages.get(player, "broadcast.ended"));
                        }
                    }
                }
            }
        }
    }

    private TagResolver time(Instant at) {
        return time("time", at);
    }

    private TagResolver time(String name, Instant at) {
        return Placeholder.unparsed(name, EventFormat.clock(at, settings.zone()));
    }

    private void broadcast(String key, TagResolver... resolvers) {
        messages.broadcast(Bukkit.getOnlinePlayers(), key, resolvers);
    }

    // Matches

    /**
     * The mode of each group: for a big round the staff pick, else the vote's winner, for the first group, and the
     * other option for a second (32 or more players: one match per map). Small rounds play team deathmatch.
     */
    private void planModes(Start s) {
        groupModes.clear();
        playingGroups = s.groups();
        int first = picked != null ? picked : chosen;
        picked = null;
        vote.reset();
        for (int i = 0; i < s.groups().size(); i++) {
            int option = (first + i) % 2;
            ModeSpec mode = option == 1 && ctfMode != null ? ctfMode : bigMode;
            groupModes.put(s.groups().get(i), mode);
        }
        if (s.big()) {
            log.info("[event] round modes: " + s.groups().stream().map(g -> groupModes.get(g).key()).toList());
        }
    }

    /** Places one group in a match. Only players who are queued, online here and free are placed. */
    private RoundStarter.Result launch(List<UUID> group, boolean big) {
        try {
            List<UUID> here = group.stream()
                    .filter(state::queued)
                    .filter(id -> Bukkit.getPlayer(id) != null && matches.available(id))
                    .toList();
            if (here.size() < 2) {
                return RoundStarter.Result.RETRY;
            }
            ModeSpec mode = big ? groupModes.getOrDefault(group, bigMode) : smallMode(here.size());
            List<List<UUID>> teams = hooks.balancedTeams(GAME, here);
            MatchStarter.Result result = hooks.start(mode, teams,
                    recorder == null ? this::matchEnded : recorder.forMatch(mode.key(), this::matchEnded));
            log.info("[event] " + mode.key() + " with " + here.size() + " of " + group.size() + " players: " + result);
            return switch (result) {
                case STARTED -> RoundStarter.Result.STARTED;
                case PLAYER_BUSY, NO_ARENA -> RoundStarter.Result.RETRY;
                case UNKNOWN_MODE -> {
                    log.severe("[event] the game does not know the mode " + mode.key());
                    yield RoundStarter.Result.FAILED;
                }
            };
        } catch (RuntimeException e) {
            log.log(Level.SEVERE, "[event] could not start a match", e);
            return RoundStarter.Result.FAILED;
        }
    }

    /** Team deathmatch with room for both sides: at least 1 per team and the bigger side at most. */
    private ModeSpec smallMode(int players) {
        return new ModeSpec(tdm.gameId(), tdm.id(), tdm.names(), tdm.teams(), 1, Math.ceilDiv(players, 2),
                tdm.features());
    }

    /** A match is over, on the main thread; possibly while it is still being started. */
    private void matchEnded(List<List<UUID>> teams, Set<UUID> present, OptionalInt winner, long seconds,
                            boolean aborted) {
        Instant now = Instant.now();
        try {
            Map<UUID, Long> amounts = settings.money().amounts(teams, present, winner, seconds, aborted);
            log.info("[event] match over after " + seconds + " s, winner " + winner + ", aborted " + aborted
                    + ", paying " + amounts.size() + " player(s)");
            for (int i = 0; i < teams.size(); i++) {
                String result = winner.isEmpty() ? "result.draw" : winner.getAsInt() == i ? "result.win"
                        : "result.loss";
                for (UUID id : teams.get(i)) {
                    Long amount = amounts.get(id);
                    if (amount != null) {
                        pay(id, amount, result);
                    }
                }
            }
            perform(machine.matchOver(now), now);
        } catch (RuntimeException e) {
            log.log(Level.SEVERE, "[event] could not handle the end of a match", e);
        }
        settle(now);
    }

    private void pay(UUID id, long amount, String resultKey) {
        Player online = Bukkit.getPlayer(id);
        String name = online != null ? online.getName() : knownName(id);
        hooks.pay(id, name, amount).whenComplete((done, error) -> {
            if (error != null) {
                log.severe("[event] COULD NOT PAY " + name + " (" + id + ") " + amount + ": " + error);
            } else {
                log.info("[event] paid " + name + " " + amount);
            }
        });
        if (online != null) {
            online.sendMessage(messages.get(online, resultKey, Placeholder.unparsed("money", String.valueOf(amount))));
        }
    }

    private String knownName(UUID id) {
        String name = Bukkit.getOfflinePlayer(id).getName();
        return name != null ? name : state.name(id);
    }

    // After every change: the view, the status, the bar, the file

    private void settle(Instant now) {
        try {
            refresh(now);
        } catch (RuntimeException e) {
            log.log(Level.SEVERE, "[event] could not refresh the status", e);
        }
        saveIfChanged();
    }

    private void refresh(Instant now) {
        List<UUID> counting = counting(now);
        Phase phase = state.phase();
        // A planned start is judged by the number that holds at that moment.
        Instant next = state.nextStart();
        StatusPlan plan = StatusPlan.of(phase, next, settings.times().deadline(),
                machine.needed(next == null ? now : next), counting.size(), now);
        boolean window = PlayLock.window(phase, plan.nextStart(), round.active(), now);
        statusText = new EventStatus(phase.name(), plan.nextStart(), plan.willStart(), state.opened(),
                counting.size(), machine.needed(now), state.queue()).encode();
        view = new View(phase, plan, counting.size(), window, now);
        updateBar(now);
    }

    private void saveIfChanged() {
        Map<String, Object> current = state.save();
        if (!current.equals(lastSaved)) {
            lastSaved = current;
            store.save(state);
        }
    }

    private void updateBar(Instant now) {
        View v = view;
        if (v.phase() == Phase.BEFORE || v.phase() == Phase.ENDED) {
            bar.hideAll(Bukkit.getOnlinePlayers());
            return;
        }
        List<Player> viewers = new ArrayList<>(Bukkit.getOnlinePlayers());
        viewers.removeIf(p -> !matches.available(p.getUniqueId()));
        Line line = line("bar", v, now);
        double progress = progress(v, now);
        if (vote.isOpen()) {
            int[] counts = vote.counts();
            line = new Line("bar.vote", List.of(
                    Placeholder.unparsed("votes-1", String.valueOf(counts[0])),
                    Placeholder.unparsed("votes-2", String.valueOf(counts[1])),
                    Placeholder.unparsed("countdown", EventFormat.countdown(Duration.between(now, vote.closesAt())))));
            progress = 1 - ratio(Duration.between(now, vote.closesAt()).toMillis(),
                    settings.flow().voteLength().toMillis());
        } else if (manualAt != null) {
            line = new Line("bar.manual", List.of(
                    Placeholder.unparsed("countdown", EventFormat.countdown(Duration.between(now, manualAt))),
                    Placeholder.unparsed("ready", String.valueOf(v.counting()))));
            progress = 1 - ratio(Duration.between(now, manualAt).toMillis(), settings.manualDelay().toMillis());
        }
        bar.update(messages.get(line.key(), line.resolverArray()), progress, viewers);
    }

    private double progress(View v, Instant now) {
        Instant next = state.nextStart();
        int needed = machine.needed(now);
        return switch (v.phase()) {
            case WAITING -> next == null ? ratio(v.counting(), needed)
                    : 1 - ratio(Duration.between(now, next).toMillis(), settings.times().warning().toMillis());
            case BREAK -> next == null ? 1
                    : 1 - ratio(Duration.between(now, next).toMillis(), settings.times().breakTime().toMillis());
            case SIGNUP -> ratio(v.counting(), needed);
            default -> 1;
        };
    }

    private static double ratio(long part, long whole) {
        return whole <= 0 ? 1 : Math.max(0, Math.min(1, (double) part / whole));
    }

    /** One line about where the event stands, from the message keys {@code <prefix>.signup|waiting|...}. */
    private Line line(String prefix, View v, Instant now) {
        List<TagResolver> r = new ArrayList<>();
        r.add(Placeholder.unparsed("ready", String.valueOf(v.counting())));
        r.add(Placeholder.unparsed("needed", String.valueOf(machine.needed(now))));
        Instant next = state.nextStart();
        switch (v.phase()) {
            case WAITING -> {
                if (next != null) {
                    r.add(Placeholder.unparsed("countdown", EventFormat.countdown(Duration.between(now, next))));
                    return new Line(prefix + ".countdown", r);
                }
                r.add(time(settings.times().deadline()));
                return new Line(prefix + ".waiting", r);
            }
            case BREAK -> {
                r.add(time(next != null ? next : now));
                return new Line(prefix + ".break", r);
            }
            case PLAYING -> {
                return new Line(prefix + ".playing", r);
            }
            default -> {
                r.add(time(next != null ? next : settings.times().start()));
                return new Line(prefix + ".signup", r);
            }
        }
    }

    // Players

    /** The dialog for {@code /event}: join or queue, or a line in chat when the event is not open. */
    void open(Player player) {
        switch (state.phase()) {
            case BEFORE -> player.sendMessage(messages.get(player, "join.not-open", time(settings.times().signup())));
            case ENDED -> player.sendMessage(messages.get(player, "join.ended"));
            default -> {
                View v = view;
                Line line = line("status", v, Instant.now());
                if (state.queued(player.getUniqueId())) {
                    List<UUID> queue = state.queue();
                    UUID id = player.getUniqueId();
                    int needed = machine.needed(Instant.now());
                    dialogs.showQueue(player, new EventDialogs.QueueScreen(line.key(), line.resolverArray(),
                            queue.indexOf(id) + 1, queue.size(), motivation(v.phase(), v.counting(), needed),
                            v.counting(), needed, state.opened(), play != null,
                            play != null && play.warmupOpen(), play != null && play.inWarmup(id),
                            watching.contains(id)));
                } else {
                    dialogs.showJoin(player, state.opened(), line.key(), line.resolverArray());
                }
            }
        }
    }

    /** The motivating line of the queue screen: what the count means for the start. */
    private static String motivation(Phase phase, int ready, int needed) {
        if (phase == Phase.PLAYING) {
            return "motivation.playing";
        }
        if (ready >= needed) {
            return "motivation.enough";
        }
        return needed - ready <= 4 ? "motivation.almost" : "motivation.more";
    }

    /** Two seconds after a join: the dialog, once per join, not while the player is in a match. */
    void joinDialog(Player player) {
        if (closed || !player.isOnline() || matches.inMatch(player.getUniqueId())
                || state.phase() == Phase.BEFORE || state.phase() == Phase.ENDED
                || !dialogShown.add(player.getUniqueId())) {
            return;
        }
        spectate(player);
        open(player);
    }

    void quit(Player player) {
        dialogShown.remove(player.getUniqueId());
        watching.remove(player.getUniqueId());
        bar.remove(player);
    }

    @Override
    public void join(Player player) {
        switch (state.phase()) {
            case BEFORE -> player.sendMessage(messages.get(player, "join.not-open", time(settings.times().signup())));
            case ENDED -> player.sendMessage(messages.get(player, "join.ended"));
            default -> {
                if (state.join(player.getUniqueId(), player.getName())) {
                    player.sendMessage(messages.get(player, "join.joined", Placeholder.unparsed("place",
                            String.valueOf(state.queue().indexOf(player.getUniqueId()) + 1))));
                    tick();
                    if (!spectate(player) && welcomed.add(player.getUniqueId())) {
                        dialogs.showWelcome(player, time(settings.times().start()),
                                Placeholder.unparsed("needed", String.valueOf(settings.times().needed())),
                                time("warmup", settings.times().start().minus(settings.flow().warmupLead())));
                    }
                } else {
                    player.sendMessage(messages.get(player, "join.already"));
                }
            }
        }
    }

    @Override
    public void leave(Player player) {
        if (state.leave(player.getUniqueId())) {
            player.sendMessage(messages.get(player, "leave.left"));
            tick();
        } else {
            player.sendMessage(messages.get(player, "leave.not-queued"));
        }
    }

    @Override
    public void survival(Player player) {
        if (!state.opened()) {
            player.sendMessage(messages.get(player, "gate.survival-closed"));
            return;
        }
        hooks.sendToSurvival(player);
    }

    @Override
    public void range(Player player) {
        stopWatching(player);
        if (play == null || !play.toRange(player)) {
            player.sendMessage(messages.get(player, "range.unavailable"));
        }
    }

    @Override
    public void warmup(Player player) {
        if (play == null) {
            player.sendMessage(messages.get(player, "warmup.unavailable"));
        } else if (play.inWarmup(player.getUniqueId())) {
            play.leaveWarmup(player);
        } else if (!play.warmupOpen()) {
            player.sendMessage(messages.get(player, "warmup.not-open"));
        } else {
            stopWatching(player);
            if (!play.joinWarmup(player)) {
                player.sendMessage(messages.get(player, "warmup.unavailable"));
            }
        }
    }

    @Override
    public void tips(Player player) {
        dialogs.showTips(player, play != null);
    }

    @Override
    public void queueScreen(Player player) {
        open(player);
    }

    @Override
    public void vote(Player player, int option) {
        if (!state.queued(player.getUniqueId())) {
            player.sendMessage(messages.get(player, "vote.not-queued"));
        } else if (vote.cast(player.getUniqueId(), option)) {
            // a click on the dialog closes it already; leave a dialog opened since then alone
            voteDialogOpen.remove(player.getUniqueId());
            player.sendMessage(messages.get(player, "vote.cast",
                    Placeholder.component("option", messages.get(player, "vote.option-" + (option + 1)))));
        } else {
            player.sendMessage(messages.get(player, "vote.closed"));
        }
    }

    @Override
    public void watch(Player player) {
        if (!stopWatching(player) && !spectate(player)) {
            player.sendMessage(messages.get(player, "watch.nothing"));
        }
    }

    // Staff

    /** Puts a player in the queue for staff; the place, or empty when the queue is closed or they are in it. */
    OptionalInt add(Player target) {
        if (state.phase() == Phase.BEFORE || state.phase() == Phase.ENDED
                || !state.join(target.getUniqueId(), target.getName())) {
            return OptionalInt.empty();
        }
        int place = state.queue().indexOf(target.getUniqueId()) + 1;
        tick();
        return OptionalInt.of(place);
    }

    /** Takes a queued player out by name (case ignored); false when nobody queued has that name. */
    boolean remove(String name) {
        Optional<UUID> id = state.queue().stream().filter(q -> state.name(q).equalsIgnoreCase(name)).findFirst();
        if (id.isEmpty() || !state.leave(id.get())) {
            return false;
        }
        Player player = Bukkit.getPlayer(id.get());
        if (player != null) {
            player.sendMessage(messages.get(player, "leave.left"));
        }
        tick();
        return true;
    }

    /** What a staff start did. */
    enum StartResult { COUNTDOWN, STARTED, RUNNING, IMPOSSIBLE }

    /**
     * Staff start. {@code now}: at once; else a countdown of {@code manual-start-seconds} in which everyone in the
     * queue sees the time, who is queued and a leave button (friends still coming). The vote runs in the countdown.
     */
    StartResult manualStart(boolean atOnce) {
        Instant now = Instant.now();
        List<UUID> counting = counting(now);
        Phase phase = state.phase();
        if (phase == Phase.PLAYING || phase == Phase.BEFORE || phase == Phase.ENDED || round.active()
                || counting.size() < 2) {
            return StartResult.IMPOSSIBLE;
        }
        if (manualAt != null && !atOnce) {
            return StartResult.RUNNING;
        }
        if (atOnce || settings.manualDelay().isZero()) {
            manualAt = null;
            closeWarmup();
            List<EventAction> actions = machine.forceStart(now, counting);
            perform(actions, now);
            settle(now);
            return actions.isEmpty() ? StartResult.IMPOSSIBLE : StartResult.STARTED;
        }
        manualAt = now.plus(settings.manualDelay());
        String names = String.join(", ", counting.stream().map(state::name).toList());
        log.info("[event] staff start at " + manualAt + " with " + counting.size() + " counting");
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (state.queued(p.getUniqueId())) {
                p.sendMessage(messages.get(p, "manual.notice", time(manualAt),
                        Placeholder.unparsed("seconds", String.valueOf(settings.manualDelay().toSeconds())),
                        Placeholder.unparsed("count", String.valueOf(counting.size())),
                        Placeholder.unparsed("names", names))
                        .append(Component.space())
                        .append(clickable(p, "manual.leave-button", this::leave)));
            }
        }
        settle(now);
        return StartResult.COUNTDOWN;
    }

    /** Stops a staff countdown; false when none runs. */
    boolean cancelManualStart() {
        if (manualAt == null) {
            return false;
        }
        manualAt = null;
        if (vote.isOpen() && !staffVote) {
            vote.reset();
        }
        broadcastQueued("manual.cancelled");
        settle(Instant.now());
        return true;
    }

    /** Staff fix the next round's map and mode (0 Maanwoud TDM, 1 Kristaldiep CTF), or null to let the vote decide. */
    boolean pick(Integer option) {
        if (option != null && option == 1 && ctfMode == null) {
            return false;
        }
        picked = option;
        if (option != null && vote.isOpen()) {
            vote.reset();
        }
        log.info("[event] staff pick: " + (option == null ? "vote" : "option " + option));
        return true;
    }

    /** Staff open a vote now; false when one is open or there is no second option. */
    boolean staffVoteStart() {
        if (vote.isOpen() || ctfMode == null) {
            return false;
        }
        Instant now = Instant.now();
        openVote(now.plus(settings.flow().voteLead()), now.plus(settings.flow().voteLength()), true);
        return true;
    }

    /** Staff close the open vote now; false when none is open. */
    boolean staffVoteEnd() {
        if (!vote.isOpen()) {
            return false;
        }
        closeVote();
        return true;
    }

    /** Staff warm-up: true open, false closed, null automatic again. The next tick applies it. */
    void warmupOverride(Boolean open) {
        warmupOverride = open;
        log.info("[event] staff warm-up: " + (open == null ? "auto" : open ? "open" : "closed"));
        tick();
    }

    boolean warmupOpenNow() {
        return play != null && play.warmupOpen();
    }

    /** Staff move the planned start by some minutes; false when none is planned. */
    boolean delay(Duration by) {
        Instant now = Instant.now();
        boolean done = machine.delay(now, by);
        if (done) {
            broadcast("broadcast.delayed", time(state.nextStart()));
            settle(now);
        }
        return done;
    }

    /** The queue for staff: names in order, those who count now marked. */
    Component queueList(CommandSender sender) {
        Set<UUID> counting = new HashSet<>(counting(Instant.now()));
        List<String> names = new ArrayList<>();
        for (UUID id : state.queue()) {
            names.add((counting.contains(id) ? "<#9CC05A>" : "<gray>") + state.name(id) + "</gray>");
        }
        return messages.get(sender, "command.list", Placeholder.unparsed("count", String.valueOf(names.size())),
                Placeholder.parsed("names", names.isEmpty() ? "-" : String.join("<gray>, ", names)));
    }

    /** Staff stop; false when the event was over already. */
    boolean stop() {
        Instant now = Instant.now();
        List<EventAction> actions = machine.stop();
        round.cancel();
        perform(actions, now);
        settle(now);
        return !actions.isEmpty();
    }

    Component statusFor(CommandSender sender) {
        Instant now = Instant.now();
        Instant next = state.nextStart();
        return messages.get(sender, "command.status",
                Placeholder.unparsed("phase", state.phase().name()),
                Placeholder.unparsed("round", String.valueOf(state.round())),
                Placeholder.unparsed("opened", String.valueOf(state.opened())),
                Placeholder.unparsed("next", next == null ? "-" : EventFormat.clock(next, settings.zone())),
                Placeholder.unparsed("will", String.valueOf(view.plan().willStart())),
                Placeholder.unparsed("queued", String.valueOf(state.queue().size())),
                Placeholder.unparsed("counting", String.valueOf(counting(now).size())),
                Placeholder.unparsed("needed", String.valueOf(machine.needed(now))),
                Placeholder.unparsed("starting", String.valueOf(round.active())),
                Placeholder.unparsed("trusted", String.valueOf(grace.over(now))))
                .appendNewline()
                .append(messages.get(sender, "command.status-flow",
                        Placeholder.unparsed("vote", vote.isOpen() ? "open" : "closed"),
                        Placeholder.unparsed("pick", picked == null ? "vote" : String.valueOf(picked + 1)),
                        Placeholder.unparsed("chosen", String.valueOf(chosen + 1)),
                        Placeholder.unparsed("warmup", warmupOpenNow() ? "open" : "closed"),
                        Placeholder.unparsed("override", warmupOverride == null ? "auto"
                                : warmupOverride ? "open" : "closed"),
                        Placeholder.unparsed("manual", manualAt == null ? "-"
                                : EventFormat.clock(manualAt, settings.zone())),
                        Placeholder.unparsed("watching", String.valueOf(watching.size()))));
    }

    List<String> queuedNames() {
        return state.queue().stream().map(state::name).toList();
    }
}
