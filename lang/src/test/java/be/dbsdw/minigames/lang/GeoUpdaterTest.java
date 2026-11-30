package be.dbsdw.minigames.lang;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.YearMonth;
import java.util.List;
import java.util.logging.Logger;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GeoUpdaterTest {
    @TempDir
    Path dir;

    private static final Logger LOG = Logger.getLogger("geo-test");

    /** A gzip of the real test database when one is configured, else null (the tests then skip). */
    private Path gzippedDatabase(String name) throws IOException {
        String real = System.getProperty("geo.mmdb");
        Assumptions.assumeTrue(real != null && !real.isEmpty(), "needs -Dgeo.mmdb");
        Path gz = dir.resolve(name);
        try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(gz))) {
            out.write(Files.readAllBytes(Path.of(real)));
        }
        return gz;
    }

    @Test
    void downloadsWhenMissingAndSkipsWhenFresh() throws IOException {
        Path gz = gzippedDatabase("db.mmdb.gz");
        Path target = dir.resolve("data/geo.mmdb");
        GeoUpdater updater = new GeoUpdater(target, List.of(gz.toUri()), LOG);
        assertTrue(updater.refreshIfStale(Duration.ofDays(28)));
        assertTrue(Files.size(target) > 1000);
        assertFalse(updater.refreshIfStale(Duration.ofDays(28)), "a fresh file is kept");
        assertTrue(updater.refreshIfStale(Duration.ZERO), "everything is stale at zero age");
    }

    @Test
    void firstSourceMissingFallsBackToTheSecond() throws IOException {
        Path gz = gzippedDatabase("prev.mmdb.gz");
        Path target = dir.resolve("geo.mmdb");
        GeoUpdater updater = new GeoUpdater(target, List.of(dir.resolve("nope.mmdb.gz").toUri(), gz.toUri()), LOG);
        assertTrue(updater.refreshIfStale(Duration.ofDays(28)));
        assertTrue(Files.exists(target));
    }

    @Test
    void aCorruptDownloadLeavesTheOldFileIntact() throws IOException {
        Path bad = dir.resolve("bad.mmdb.gz");
        try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(bad))) {
            out.write("this is not a database".getBytes());
        }
        Path target = dir.resolve("geo.mmdb");
        Files.writeString(target, "old");
        Files.setLastModifiedTime(target, java.nio.file.attribute.FileTime.fromMillis(0));
        GeoUpdater updater = new GeoUpdater(target, List.of(bad.toUri()), LOG);
        assertFalse(updater.refreshIfStale(Duration.ofDays(28)));
        assertArrayEquals("old".getBytes(), Files.readAllBytes(target));
        try (var left = Files.list(dir)) {
            assertEquals(0, left.filter(p -> p.getFileName().toString().endsWith(".tmp")).count(), "no temp files left behind");
        }
    }

    @Test
    void notGzipAtAllIsHandled() throws IOException {
        Path junk = dir.resolve("x.mmdb.gz");
        Files.writeString(junk, "plain text, not gzip");
        GeoUpdater updater = new GeoUpdater(dir.resolve("geo.mmdb"), List.of(junk.toUri()), LOG);
        assertFalse(updater.refreshIfStale(Duration.ofDays(28)));
    }

    @Test
    void dbIpSourcesAreThisMonthThenLast() {
        List<URI> s = GeoUpdater.dbIpSources(YearMonth.of(2026, 1));
        assertEquals("https://download.db-ip.com/free/dbip-country-lite-2026-01.mmdb.gz", s.get(0).toString());
        assertEquals("https://download.db-ip.com/free/dbip-country-lite-2025-12.mmdb.gz", s.get(1).toString());
    }
}
