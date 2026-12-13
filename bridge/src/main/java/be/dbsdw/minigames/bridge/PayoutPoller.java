package be.dbsdw.minigames.bridge;

import be.dbsdw.minigames.lang.LangMessages;
import be.dbsdw.minigames.travel.PayoutLines;
import be.dbsdw.minigames.travel.PayoutSignature;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;

/**
 * Collects the survival money players earned in minigames: reads the minigame server's signed
 * {@code /payouts}, pays each through Vault, remembers the paid ids on disk, then confirms them at
 * {@code /payouts/confirm}. A payout that fails is tried again on the next poll; one that was paid but
 * not confirmed is confirmed without being paid again.
 */
final class PayoutPoller {
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final Plugin plugin;
    private final LangMessages messages;
    private final PayoutSignature signature;
    private final URI base;
    private final PaidIds paid;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    /** One poll at a time: an overlapping poll could pay a payout the running one is still paying. */
    private final java.util.concurrent.atomic.AtomicBoolean running = new java.util.concurrent.atomic.AtomicBoolean();
    private boolean failing;
    private boolean noEconomyLogged;

    private PayoutPoller(Plugin plugin, LangMessages messages, PayoutSignature signature, URI base, PaidIds paid) {
        this.plugin = plugin;
        this.messages = messages;
        this.signature = signature;
        this.base = base;
        this.paid = paid;
    }

    /** Starts polling, unless {@code url} is empty or invalid or the secret is missing (then logs why). */
    static void start(Plugin plugin, LangMessages messages, byte[] secret, String url, int pollSeconds) {
        if (url == null || url.isBlank()) {
            plugin.getLogger().info("[payouts] payouts.url is empty - minigame money is not collected");
            return;
        }
        if (secret == null) {
            plugin.getLogger().warning("[payouts] no valid ticket-secret - minigame money is not collected");
            return;
        }
        URI uri;
        PaidIds paid;
        try {
            uri = URI.create(url.strip().replaceAll("/+$", ""));
            if (!"http".equals(uri.getScheme()) && !"https".equals(uri.getScheme())) {
                throw new IllegalArgumentException("not http(s)");
            }
            paid = new PaidIds(plugin.getDataFolder().toPath().resolve("paid-payouts.txt"));
        } catch (IllegalArgumentException | IOException e) {
            plugin.getLogger().warning("[payouts] cannot start: " + e.getMessage());
            return;
        }
        PayoutPoller poller = new PayoutPoller(plugin, messages, new PayoutSignature(secret), uri, paid);
        long every = Math.max(10, pollSeconds);
        Bukkit.getAsyncScheduler().runAtFixedRate(plugin, task -> poller.poll(), every, every, TimeUnit.SECONDS);
        plugin.getLogger().info("[payouts] collecting minigame money from " + uri + " every " + every + "s");
    }

    /** Async thread; skipped while the previous poll still runs. */
    private void poll() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        try {
            pollOnce();
        } finally {
            running.set(false);
        }
    }

    private void pollOnce() {
        Economy economy = economy();
        if (economy == null) {
            return;
        }
        List<PayoutLines.Line> lines;
        try {
            lines = PayoutLines.decode(send("GET", "/payouts", ""));
            if (failing) {
                failing = false;
                plugin.getLogger().info("[payouts] minigame server readable again");
            }
        } catch (IOException e) {
            if (!failing) {
                failing = true;
                plugin.getLogger().info("[payouts] cannot read payouts: " + e.getMessage());
            }
            return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        List<Long> done = new ArrayList<>();
        for (PayoutLines.Line line : lines) {
            if (paid.contains(line.id())) {
                done.add(line.id());
                continue;
            }
            if (!deposit(economy, line)) {
                continue;
            }
            try {
                paid.addAll(List.of(line.id()));
            } catch (IOException e) {
                plugin.getLogger().log(Level.SEVERE, "[payouts] paid payout " + line.id()
                        + " but could not write " + "paid-payouts.txt; stopping this round", e);
                return;
            }
            done.add(line.id());
            tell(line);
        }
        if (done.isEmpty()) {
            return;
        }
        try {
            send("POST", "/payouts/confirm", PayoutLines.encodeIds(done));
            paid.forget(done);
        } catch (IOException e) {
            plugin.getLogger().info("[payouts] confirm failed, tried again next round: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private Economy economy() {
        RegisteredServiceProvider<Economy> rsp = Bukkit.getServicesManager().getRegistration(Economy.class);
        if (rsp == null) {
            if (!noEconomyLogged) {
                noEconomyLogged = true;
                plugin.getLogger().warning("[payouts] no Vault economy - minigame money waits until there is one");
            }
            return null;
        }
        noEconomyLogged = false;
        return rsp.getProvider();
    }

    /** Pays on the global region thread and waits for it. */
    private boolean deposit(Economy economy, PayoutLines.Line line) {
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        Bukkit.getGlobalRegionScheduler().execute(plugin, () -> {
            try {
                EconomyResponse r = economy.depositPlayer(Bukkit.getOfflinePlayer(line.player()), line.amount());
                result.complete(r.transactionSuccess());
            } catch (RuntimeException e) {
                result.completeExceptionally(e);
            }
        });
        try {
            boolean ok = result.get(10, TimeUnit.SECONDS);
            if (ok) {
                plugin.getLogger().info("[payouts] paid " + line.amount() + " to " + line.name() + " (#" + line.id() + ")");
            } else {
                plugin.getLogger().warning("[payouts] economy refused " + line.amount() + " for " + line.name());
            }
            return ok;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "[payouts] paying " + line.name() + " failed", e);
            return false;
        }
    }

    private void tell(PayoutLines.Line line) {
        Player player = Bukkit.getPlayer(line.player());
        if (player != null) {
            player.getScheduler().run(plugin, task -> player.sendMessage(messages.get(player, "reward-paid",
                    Placeholder.unparsed("amount", String.valueOf(line.amount())))), null);
        }
    }

    private String send(String method, String path, String body) throws IOException, InterruptedException {
        long now = System.currentTimeMillis() / 1000;
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base + path)).timeout(TIMEOUT)
                .header(PayoutSignature.TIME_HEADER, String.valueOf(now))
                .header(PayoutSignature.SIGNATURE_HEADER, signature.sign(method, path, now, body));
        request = method.equals("POST")
                ? request.POST(HttpRequest.BodyPublishers.ofString(body))
                : request.GET();
        HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException(path + " answered " + response.statusCode());
        }
        return response.body();
    }
}
