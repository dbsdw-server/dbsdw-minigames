package be.dbsdw.minigames.event;

import be.dbsdw.minigames.core.api.EventHooks;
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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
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

    private Map<String, Object> lastSaved;
    private volatile String statusText = "";
    private volatile View view;
    private volatile boolean closed;

    EventController(Plugin plugin, LangMessages messages, EventSettings settings, EventHooks hooks,
                    MatchStarter matches, ModeSpec bigMode, ModeSpec tdm, EventState state, EventStore store,
                    Instant enabledAt) {
        this.plugin = plugin;
        this.messages = messages;
        this.settings = settings;
        this.hooks = hooks;
        this.matches = matches;
        this.bigMode = bigMode;
        this.tdm = tdm;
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
        perform(machine.tick(now, counting(now)), now);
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
                case Start s -> finish(round.begin(now, s.groups(), s.big()), now);
                case OpenSurvival o -> broadcast("broadcast.survival-open");
                case BreakStarted b -> broadcast("broadcast.break", time(b.nextStart()),
                        Placeholder.unparsed("needed", String.valueOf(settings.times().needed())));
                case Ended e -> {
                    round.cancel();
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
        return Placeholder.unparsed("time", EventFormat.clock(at, settings.zone()));
    }

    private void broadcast(String key, TagResolver... resolvers) {
        messages.broadcast(Bukkit.getOnlinePlayers(), key, resolvers);
    }

    // Matches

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
            ModeSpec mode = big ? bigMode : smallMode(here.size());
            List<List<UUID>> teams = hooks.balancedTeams(GAME, here);
            MatchStarter.Result result = hooks.start(mode, teams, this::matchEnded);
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
        bar.update(messages.get(line.key(), line.resolverArray()), progress(v, now), viewers);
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
                    dialogs.showQueue(player, queue.indexOf(player.getUniqueId()) + 1, queue.size(),
                            state.opened(), line.key(), line.resolverArray());
                } else {
                    dialogs.showJoin(player, state.opened(), line.key(), line.resolverArray());
                }
            }
        }
    }

    /** Two seconds after a join: the dialog, once per join, not while the player is in a match. */
    void joinDialog(Player player) {
        if (closed || !player.isOnline() || matches.inMatch(player.getUniqueId())
                || state.phase() == Phase.BEFORE || state.phase() == Phase.ENDED
                || !dialogShown.add(player.getUniqueId())) {
            return;
        }
        open(player);
    }

    void quit(Player player) {
        dialogShown.remove(player.getUniqueId());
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

    /** Staff start with whoever counts; false when a round is playing or fewer than 2 count. */
    boolean forceStart() {
        Instant now = Instant.now();
        List<EventAction> actions = machine.forceStart(now, counting(now));
        perform(actions, now);
        settle(now);
        return !actions.isEmpty();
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
                Placeholder.unparsed("trusted", String.valueOf(grace.over(now))));
    }

    List<String> queuedNames() {
        return state.queue().stream().map(state::name).toList();
    }
}
