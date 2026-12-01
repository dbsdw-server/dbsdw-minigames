package be.dbsdw.minigames.survivalcore;

import be.dbsdw.minigames.lang.LangMessages;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.logging.Logger;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;

/**
 * Serves the optional survival pack over HTTP (JDK built-in server) at a URL that contains its SHA-1, offers it to
 * every joining player and tells {@link SurvivalUi} who has it loaded. Declining is fine: menus fall back to vanilla.
 */
final class SurvivalPack implements Listener {
    private static final UUID PACK_ID = UUID.fromString("7c1e4a52-3b9d-4e1a-8f26-2d5c9b4e7a31");

    private final URI uri;
    private final String sha1;
    private final LangMessages messages;
    private final SurvivalUi ui;
    private final HttpServer server;

    private SurvivalPack(URI uri, String sha1, LangMessages messages, SurvivalUi ui, HttpServer server) {
        this.uri = uri;
        this.sha1 = sha1;
        this.messages = messages;
        this.ui = ui;
        this.server = server;
    }

    /** Starts hosting {@code file}; null (logged) when there is no pack or the port cannot be opened. */
    static SurvivalPack start(Path file, String bind, int port, String publicUrl, LangMessages messages,
                              SurvivalUi ui, Logger log) {
        if (!Files.isRegularFile(file)) {
            log.warning("[pack] no survival pack at " + file + " - menus use the vanilla look");
            return null;
        }
        try {
            byte[] zip = Files.readAllBytes(file);
            String sha1 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(zip));
            String path = "/" + sha1 + ".zip";
            HttpServer server = HttpServer.create(new InetSocketAddress(bind, port), 16);
            server.createContext("/", exchange -> {
                try (exchange) {
                    if (!exchange.getRequestMethod().equals("GET") || !exchange.getRequestURI().getPath().equals(path)) {
                        exchange.sendResponseHeaders(404, -1);
                        return;
                    }
                    exchange.getResponseHeaders().set("Content-Type", "application/zip");
                    exchange.sendResponseHeaders(200, zip.length);
                    try (OutputStream out = exchange.getResponseBody()) {
                        out.write(zip);
                    }
                }
            });
            server.setExecutor(Executors.newFixedThreadPool(2, r -> {
                Thread t = new Thread(r, "DbsdwSurvival-pack-http");
                t.setDaemon(true);
                return t;
            }));
            server.start();
            URI uri = URI.create(publicUrl.replaceAll("/+$", "") + path);
            log.info("[pack] serving " + file.getFileName() + " (" + zip.length / 1024 + " KiB, sha1 " + sha1
                    + ") on port " + port + " as " + uri);
            return new SurvivalPack(uri, sha1, messages, ui, server);
        } catch (IOException | NoSuchAlgorithmException | IllegalArgumentException e) {
            log.severe("[pack] cannot host the survival pack: " + e.getMessage() + " - menus use the vanilla look");
            return null;
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        player.sendResourcePacks(ResourcePackRequest.resourcePackRequest()
                .packs(ResourcePackInfo.resourcePackInfo(PACK_ID, uri, sha1))
                .required(false)
                .replace(false)
                .prompt(messages.get(player, "pack.prompt")));
    }

    @EventHandler
    public void onStatus(PlayerResourcePackStatusEvent event) {
        if (!PACK_ID.equals(event.getID())) {
            return;
        }
        switch (event.getStatus()) {
            case SUCCESSFULLY_LOADED -> ui.packLoaded(event.getPlayer().getUniqueId(), true);
            case DECLINED, FAILED_DOWNLOAD, FAILED_RELOAD, INVALID_URL, DISCARDED ->
                    ui.packLoaded(event.getPlayer().getUniqueId(), false);
            default -> { }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        ui.packLoaded(event.getPlayer().getUniqueId(), false);
    }

    void stop() {
        server.stop(0);
    }
}
