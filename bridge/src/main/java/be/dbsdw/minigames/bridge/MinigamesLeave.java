package be.dbsdw.minigames.bridge;

import be.dbsdw.minigames.lang.LangMessages;
import github.scarsz.discordsrv.DiscordSRV;
import github.scarsz.discordsrv.dependencies.jda.api.entities.Message;
import github.scarsz.discordsrv.dependencies.jda.api.entities.TextChannel;
import github.scarsz.discordsrv.objects.MessageFormat;
import github.scarsz.discordsrv.util.DiscordUtil;
import github.scarsz.discordsrv.util.WebhookUtil;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.Plugin;

/**
 * When a player leaves because they were sent to the minigames, everyone sees "X is naar de minigames"
 * instead of "X left the game", in game and on Discord.
 *
 * <p>DiscordSRV has no API event for leave messages, so the player gets a temporary
 * {@code discordsrv.silentquit} permission just before the transfer (DiscordSRV then skips its own
 * leave message) and this class sends the minigames text through DiscordSRV's leave channel and
 * leave-message format instead. Folia-safe.
 */
final class MinigamesLeave implements Listener {
    private static final String SILENT_QUIT = "discordsrv.silentquit";
    /** A transfer that has not disconnected the player by then has failed; the mark is dropped. */
    private static final long MARK_TICKS = 20L * 30;
    /** The embed colour of the Discord message (the bridge's green). */
    private static final int DISCORD_COLOR = 0x9CC05A;

    private final Plugin plugin;
    private final LangMessages messages;
    private final Map<UUID, PermissionAttachment> leaving = new ConcurrentHashMap<>();

    MinigamesLeave(Plugin plugin, LangMessages messages) {
        this.plugin = plugin;
        this.messages = messages;
    }

    /** Marks the player as leaving for the minigames; call on the player's thread right before the transfer. */
    void mark(Player player) {
        UUID id = player.getUniqueId();
        PermissionAttachment old = leaving.put(id, player.addAttachment(plugin, SILENT_QUIT, true));
        removeQuietly(old);
        player.getScheduler().runDelayed(plugin, task -> {
            PermissionAttachment attachment = leaving.remove(id);
            removeQuietly(attachment);
        }, null, MARK_TICKS);
    }

    /** Whether the player is leaving for the minigames right now (until their quit is handled). */
    boolean isLeaving(UUID id) {
        return leaving.containsKey(id);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        PermissionAttachment attachment = leaving.remove(player.getUniqueId());
        if (attachment == null) {
            return;
        }
        // A chat plugin that sends its own leave line (EssentialsC) clears the quit message; it shows
        // the minigames text through %dbsdwbridge_leave%. Otherwise replace the vanilla line here.
        if (event.quitMessage() != null) {
            event.quitMessage(messages.get("quit-to-minigames", Placeholder.unparsed("name", player.getName())));
        }
        if (Bukkit.getPluginManager().isPluginEnabled("DiscordSRV")) {
            String text = messages.raw(be.dbsdw.minigames.lang.Lang.EN, "discord-quit-to-minigames").replace("<name>", player.getName());
            try {
                DiscordHook.sendLeave(plugin, player, text);
            } catch (RuntimeException | LinkageError e) {
                plugin.getLogger().warning("[travel] Discord leave message failed: " + e);
            }
        }
        removeQuietly(attachment);
    }

    private static void removeQuietly(PermissionAttachment attachment) {
        if (attachment == null) {
            return;
        }
        try {
            attachment.remove();
        } catch (IllegalArgumentException alreadyGone) {
            // The player left and their permissions were already cleared.
        }
    }

    /** Separate class so DiscordSRV's API is only loaded when the plugin is present. */
    private static final class DiscordHook {
        static void sendLeave(Plugin plugin, Player player, String text) {
            DiscordSRV discord = DiscordSRV.getPlugin();
            // The server's own leave-message settings: disabled stays disabled, webhooks stay webhooks.
            MessageFormat format = discord.getMessageFromConfiguration("MinecraftPlayerLeaveMessage");
            if (!DiscordSRV.isReady || format == null || !format.isAnyContent()) {
                return;
            }
            TextChannel channel = discord.getOptionalTextChannel("leave");
            if (channel == null) {
                return;
            }
            if (format.getAuthorName() != null && !format.getAuthorName().isBlank()) {
                format.setAuthorName(text);
                format.setColorRaw(DISCORD_COLOR);
            } else if (format.getTitle() != null && !format.getTitle().isBlank()) {
                format.setTitle(text);
                format.setColorRaw(DISCORD_COLOR);
            } else {
                format.setContent(text);
            }
            String name = player.getName();
            String avatarUrl = DiscordSRV.getAvatarUrl(player);
            String botAvatarUrl = DiscordUtil.getJda().getSelfUser().getEffectiveAvatarUrl();
            String botName = discord.getMainGuild() != null
                    ? discord.getMainGuild().getSelfMember().getEffectiveName()
                    : DiscordUtil.getJda().getSelfUser().getName();
            BiFunction<String, Boolean, String> translator = (content, needsEscape) -> {
                if (content == null) {
                    return null;
                }
                String shown = needsEscape ? DiscordUtil.escapeMarkdown(name) : name;
                return content
                        .replace("%message%", "")
                        .replace("%username%", shown)
                        .replace("%displayname%", shown)
                        .replace("%usernamenoescapes%", name)
                        .replace("%displaynamenoescapes%", name)
                        .replace("%embedavatarurl%", avatarUrl)
                        .replace("%botavatarurl%", botAvatarUrl)
                        .replace("%botname%", botName);
            };
            Message message = DiscordSRV.translateMessage(format, translator);
            if (message == null) {
                return;
            }
            String webhookName = translator.apply(format.getWebhookName(), false);
            String webhookAvatarUrl = translator.apply(format.getWebhookAvatarUrl(), false);
            Bukkit.getAsyncScheduler().runNow(plugin, task -> {
                if (format.isUseWebhooks()) {
                    WebhookUtil.deliverMessage(channel, webhookName, webhookAvatarUrl,
                            message.getContentRaw(), message.getEmbeds().stream().findFirst().orElse(null));
                } else {
                    DiscordUtil.queueMessage(channel, message, true);
                }
            });
            plugin.getLogger().info("[travel] " + name + " left for minigames (Discord told)");
        }
    }
}
