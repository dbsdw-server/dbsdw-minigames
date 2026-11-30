package be.dbsdw.minigames.lang;

import com.maxmind.db.MaxMindDbParameter;
import com.maxmind.db.Reader;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Path;
import java.util.Optional;

/** Country lookup in a MaxMind-format ({@code .mmdb}) database such as DB-IP Lite, memory-mapped from disk. */
public final class MmdbGeo implements GeoCountry, AutoCloseable {
    private static final GeoCountry NONE = address -> Optional.empty();

    /** The fields we read from a record; unknown fields are skipped by the reader. */
    public record Country(@MaxMindDbParameter(name = "iso_code", useDefault = true, defaultValue = "") String isoCode) {
    }

    public record Entry(@MaxMindDbParameter(name = "country") Country country) {
    }

    private final Reader reader;

    private MmdbGeo(Reader reader) {
        this.reader = reader;
    }

    public static MmdbGeo open(Path mmdb) throws IOException {
        try {
            return new MmdbGeo(new Reader(mmdb.toFile(), Reader.FileMode.MEMORY_MAPPED));
        } catch (RuntimeException e) {
            throw new IOException("cannot read the geo database " + mmdb, e);
        }
    }

    /** A resolver that knows nothing: players then fall back to their client language. */
    public static GeoCountry none() {
        return NONE;
    }

    @Override
    public Optional<String> countryOf(InetAddress address) {
        if (address == null || address.isAnyLocalAddress() || address.isLoopbackAddress()
                || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                || address.isMulticastAddress() || isUniqueLocalV6(address)) {
            return Optional.empty();
        }
        try {
            Entry entry = reader.get(address, Entry.class);
            if (entry == null || entry.country() == null || entry.country().isoCode().isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(entry.country().isoCode());
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }

    /** fc00::/7, the IPv6 private range, which {@link InetAddress#isSiteLocalAddress} does not cover. */
    private static boolean isUniqueLocalV6(InetAddress address) {
        byte[] b = address.getAddress();
        return b.length == 16 && (b[0] & 0xFE) == 0xFC;
    }

    @Override
    public void close() throws IOException {
        reader.close();
    }
}
