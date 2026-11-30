package be.dbsdw.minigames.lang;

import java.net.InetAddress;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import org.bukkit.entity.Player;

/**
 * The language of every online player, registered with Bukkit's ServicesManager by DbsdwLang. A player's
 * language is computed when they join or change their client language, and is read without any I/O after that.
 */
public class LanguageService {
    private final ChoiceStore store;
    private final Supplier<GeoCountry> geo;
    private final Map<UUID, Lang> cache = new ConcurrentHashMap<>();
    private volatile BiConsumer<UUID, Lang> applier = (id, lang) -> { };

    /** @param geo supplied per lookup so the database can be swapped after a refresh */
    public LanguageService(ChoiceStore store, Supplier<GeoCountry> geo) {
        this.store = store;
        this.geo = geo;
    }

    /** A service that always answers {@code lang}; for plugins that run without DbsdwLang, and for tests. */
    public static LanguageService fixed(Lang lang) {
        return new LanguageService(null, null) {
            @Override
            public Lang of(UUID id) {
                return lang;
            }

            @Override
            public Lang preLogin(UUID id, InetAddress address) {
                return lang;
            }
        };
    }

    /** Called with the player and language whenever a player's language is (re)computed or changed, e.g. to apply it to the connection. */
    public void onChange(BiConsumer<UUID, Lang> applier) {
        this.applier = applier;
    }

    public Lang of(Player player) {
        return of(player.getUniqueId());
    }

    /** The cached language of an online player; for anyone else the saved choice, else English. */
    public Lang of(UUID id) {
        Lang cached = cache.get(id);
        if (cached != null) {
            return cached;
        }
        return store.get(id).orElse(Lang.EN);
    }

    public Optional<Lang> choice(UUID id) {
        return store.get(id);
    }

    /** Works out the language from the saved choice, the client language and the IP address, and caches it. */
    public Lang detect(UUID id, String clientLocale, InetAddress address) {
        Optional<String> country = Optional.empty();
        if (address != null) {
            try {
                country = geo.get().countryOf(address);
            } catch (RuntimeException e) {
                country = Optional.empty();
            }
        }
        Lang lang = LanguageDetector.detect(store.get(id), clientLocale, country);
        cache.put(id, lang);
        applier.accept(id, lang);
        return lang;
    }

    /**
     * Applies what the other server left in the transfer cookie: a language is saved as the player's choice,
     * "auto" drops the saved choice, anything else changes nothing. Cheap and I/O only on a real change.
     */
    public void applyCookie(UUID id, byte[] cookie) {
        if (CookieCodec.isAuto(cookie)) {
            store.clear(id);
            return;
        }
        CookieCodec.decode(cookie).ifPresent(lang -> {
            if (store.get(id).orElse(null) != lang) {
                store.set(id, lang);
            }
        });
    }

    /** Applies the cached language again, after something (a client settings packet) may have overwritten it. */
    public void reapply(UUID id) {
        Lang lang = cache.get(id);
        if (lang != null) {
            applier.accept(id, lang);
        }
    }

    /**
     * The language for a connection that is not a player yet (disconnect screens, the resource pack prompt):
     * the saved choice, else the country of the address. Nothing is cached.
     */
    public Lang preLogin(UUID id, InetAddress address) {
        Optional<String> country = Optional.empty();
        if (address != null) {
            try {
                country = geo.get().countryOf(address);
            } catch (RuntimeException e) {
                country = Optional.empty();
            }
        }
        return LanguageDetector.detect(store.get(id), "", country);
    }

    /** Saves an explicit choice and applies it at once. */
    public void choose(UUID id, Lang lang) {
        store.set(id, lang);
        cache.put(id, lang);
        applier.accept(id, lang);
    }

    /** Drops the saved choice and goes back to automatic detection. */
    public Lang clearChoice(UUID id, String clientLocale, InetAddress address) {
        store.clear(id);
        return detect(id, clientLocale, address);
    }

    public void forget(UUID id) {
        cache.remove(id);
    }
}
