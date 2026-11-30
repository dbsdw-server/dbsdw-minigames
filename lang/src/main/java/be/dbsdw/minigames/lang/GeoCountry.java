package be.dbsdw.minigames.lang;

import java.net.InetAddress;
import java.util.Optional;

/** Maps an IP address to its ISO 3166 alpha-2 country, when that is known. Never throws. */
public interface GeoCountry {
    Optional<String> countryOf(InetAddress address);
}
