package be.dbsdw.minigames.bridge;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.travel.Destination;
import be.dbsdw.minigames.travel.NonceCache;
import be.dbsdw.minigames.travel.TicketIssuer;
import be.dbsdw.minigames.travel.TicketSecrets;
import be.dbsdw.minigames.travel.TicketSigner;
import be.dbsdw.minigames.travel.TicketVerifier;
import be.dbsdw.minigames.bridge.gate.EventGate;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.security.SecureRandom;
import java.time.Clock;
import org.bukkit.plugin.java.JavaPlugin;

public final class BridgePlugin extends JavaPlugin {
    private volatile EventGate gate;

    @Override
    public void onDisable() {
        if (gate != null) {
            gate.shutdown();
        }
    }

    /** For {@code %dbsdwbridge_gate%}; without an event gate survival is simply open. */
    private String gateState() {
        return gate == null ? "open" : gate.state().name().toLowerCase(java.util.Locale.ROOT);
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        LangMessages messages = LangMessages.load(this);
        TicketSigner signer = loadSigner();
        Clock clock = Clock.systemUTC();
        TicketIssuer issuer = signer == null ? null : new TicketIssuer(signer, clock, new SecureRandom());
        if (signer != null) {
            TicketVerifier verifier = new TicketVerifier(signer, Destination.SURVIVAL, clock, new NonceCache(clock));
            getServer().getPluginManager().registerEvents(new TicketLoginListener(verifier, getLogger()), this);
        }
        MinigamesLeave leave = new MinigamesLeave(this, messages);
        getServer().getPluginManager().registerEvents(leave, this);
        if (getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            new BridgePlaceholders(this, leave, messages, this::gateState).register();
        }
        BridgeTravel travel = new BridgeTravel(this, issuer,
                getConfig().getString("minigames.host"), getConfig().getInt("minigames.port"), messages, leave);

        QueueNotifier.start(this, travel, messages, getConfig().getString("queue-notify.status-url", ""),
                getConfig().getInt("queue-notify.minutes-between", 10), getConfig().getInt("queue-notify.poll-seconds", 15));

        PayoutPoller.start(this, messages, secret(), getConfig().getString("payouts.url", ""),
                getConfig().getInt("payouts.poll-seconds", 30));

        // The opening event's gate. Null (and nothing registered or scheduled) when event.enabled is false, or when
        // its times or the secret are wrong: then survival is simply open. Config keys have defaults in code, so an
        // older config.yml without the event block works as before.
        gate = EventGate.start(this, travel, messages, secret(), getConfig().getConfigurationSection("event"),
                getConfig().getString("payouts.url", ""));

        if (getConfig().getBoolean("tab-list.enabled", true)) {
            if (signer == null || !getServer().getPluginManager().isPluginEnabled("packetevents")) {
                getLogger().info("[tab-list] needs the ticket-secret and packetevents - minigame players are not shown");
            } else {
                MinigamesTab.start(this, signer, clock, getConfig().getString("tab-list.url", ""),
                        getConfig().getInt("tab-list.poll-seconds", 5));
            }
        }

        MinigamesNpc npc = new MinigamesNpc(travel);
        getServer().getPluginManager().registerEvents(npc, this);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                event.registrar().register("minigames", "Ga naar de minigames",
                        new MinigamesCommand(travel, npc, messages)));
        getLogger().info("DbsdwBridge " + getPluginMeta().getVersion() + " enabled");
    }

    /** The shared secret, or null when it is missing or invalid (logged by {@link #loadSigner}). */
    private byte[] secret() {
        try {
            return TicketSecrets.fromBase64(getConfig().getString("ticket-secret"));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** The shared ticket signer, or null (travel disabled) when the secret is missing or invalid. */
    private TicketSigner loadSigner() {
        try {
            return new TicketSigner(TicketSecrets.fromBase64(getConfig().getString("ticket-secret")));
        } catch (IllegalArgumentException e) {
            getLogger().severe("ticket-secret is missing or invalid in plugins/DbsdwBridge/config.yml"
                    + " — travel to minigames is disabled until it is set");
            return null;
        }
    }
}
