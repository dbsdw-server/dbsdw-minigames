package be.dbsdw.minigames.lang;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.logging.Logger;
import org.bukkit.entity.Player;

/**
 * Makes Paper translate everything it sends to a player in the player's DBSDW language instead of the client
 * language. Paper's packet encoder reads the Netty channel attribute {@code adventure:locale}
 * ({@code PaperAdventure.LOCALE_ATTRIBUTE}) of the connection, which it sets from the client's settings; we
 * overwrite it. It is reflection on server internals, so a failure is logged once and players then simply get
 * their client language.
 */
final class LocaleOverride {
    private final Logger log;
    private boolean failed;
    private Object attributeKey;
    private Method getHandle;
    private Field playerConnection;
    private Field connectionField;
    private Field channelField;
    private Method channelAttr;
    private Method attributeSet;

    LocaleOverride(Logger log) {
        this.log = log;
    }

    static Locale localeOf(Lang lang) {
        return lang == Lang.NL ? TranslationBundle.DUTCH : TranslationBundle.ENGLISH;
    }

    /** @return true when the connection now translates in {@code lang} */
    synchronized boolean apply(Player player, Lang lang) {
        if (failed) {
            return false;
        }
        try {
            if (getHandle == null) {
                resolve(player);
            }
            Object handle = getHandle.invoke(player);
            Object listener = playerConnection.get(handle);
            if (listener == null) {
                return false; // not in the play phase yet
            }
            Object connection = connectionField.get(listener);
            Object channel = channelField.get(connection);
            Object attribute = channelAttr.invoke(channel, attributeKey);
            if (attributeSet == null) {
                attributeSet = attribute.getClass().getMethod("set", Object.class);
                attributeSet.setAccessible(true);
            }
            attributeSet.invoke(attribute, localeOf(lang));
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            failed = true;
            log.warning("Cannot override the connection language (" + e + "); players get texts in their client language");
            return false;
        }
    }

    private void resolve(Player player) throws ReflectiveOperationException {
        getHandle = player.getClass().getMethod("getHandle");
        Class<?> serverPlayer = getHandle.getReturnType();
        playerConnection = field(serverPlayer, "connection");
        Class<?> listenerClass = playerConnection.getType();
        connectionField = field(listenerClass, "connection");
        channelField = field(connectionField.getType(), "channel");
        Class<?> adventure = Class.forName("io.papermc.paper.adventure.PaperAdventure");
        attributeKey = adventure.getField("LOCALE_ATTRIBUTE").get(null);
        channelAttr = channelField.getType().getMethod("attr", Class.forName("io.netty.util.AttributeKey"));
    }

    private static Field field(Class<?> type, String name) throws NoSuchFieldException {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
                // look in the superclass
            }
        }
        throw new NoSuchFieldException(name + " in " + type.getName());
    }
}
