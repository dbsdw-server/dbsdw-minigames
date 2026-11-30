package be.dbsdw.minigames.lang;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.zip.GZIPInputStream;

/** Keeps the geo database file current: downloads it when missing or older than {@code maxAge}, validates it, then swaps it in. */
public final class GeoUpdater {
    private final Path target;
    private final List<URI> sources;
    private final Logger log;

    public GeoUpdater(Path target, List<URI> sources, Logger log) {
        this.target = target;
        this.sources = sources;
        this.log = log;
    }

    /** The DB-IP Lite country files of this month and the previous one (the new file appears early in the month). */
    public static List<URI> dbIpSources(YearMonth now) {
        return List.of(dbIp(now), dbIp(now.minusMonths(1)));
    }

    private static URI dbIp(YearMonth month) {
        return URI.create("https://download.db-ip.com/free/dbip-country-lite-" + month + ".mmdb.gz");
    }

    /** @return true when a new database was installed */
    public boolean refreshIfStale(Duration maxAge) {
        try {
            if (Files.exists(target)
                    && Files.getLastModifiedTime(target).toInstant().isAfter(Instant.now().minus(maxAge))) {
                return false;
            }
        } catch (IOException e) {
            // unreadable timestamp: try the download
        }
        for (URI source : sources) {
            Path tmp = null;
            try {
                Files.createDirectories(target.toAbsolutePath().getParent());
                tmp = Files.createTempFile(target.toAbsolutePath().getParent(), "geo", ".tmp");
                try (InputStream raw = source.toURL().openStream();
                     InputStream in = source.getPath().endsWith(".gz") ? new GZIPInputStream(raw) : raw) {
                    Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
                }
                MmdbGeo.open(tmp).close();
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                log.info("Geo database updated from " + source);
                return true;
            } catch (IOException | RuntimeException e) {
                log.log(Level.FINE, "Geo database not available from " + source + ": " + e);
            } finally {
                if (tmp != null) {
                    try {
                        Files.deleteIfExists(tmp);
                    } catch (IOException ignored) {
                        // a leftover temp file is harmless
                    }
                }
            }
        }
        log.warning("Could not update the geo database " + target.getFileName() + "; players are detected by client language only"
                + (Files.exists(target) ? " (keeping the old file)" : ""));
        return false;
    }
}
