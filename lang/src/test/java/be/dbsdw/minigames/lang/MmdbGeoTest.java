package be.dbsdw.minigames.lang;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

class MmdbGeoTest {
    private static InetAddress ip(String text) throws IOException {
        return InetAddress.getByName(text);
    }

    @Test
    void loopbackPrivateAndLinkLocalAreUnknown() throws IOException {
        GeoCountry geo = MmdbGeo.none();
        for (String text : new String[] {"127.0.0.1", "10.1.2.3", "172.18.0.2", "192.168.0.1", "::1", "fe80::1"}) {
            assertEquals(Optional.empty(), geo.countryOf(ip(text)), text);
        }
    }

    @Test
    void noneKnowsNothing() throws IOException {
        assertEquals(Optional.empty(), MmdbGeo.none().countryOf(ip("8.8.8.8")));
    }

    @Test
    void openMissingFileThrowsIOException() {
        assertThrows(IOException.class, () -> MmdbGeo.open(Path.of("/nonexistent/geo.mmdb")));
    }

    @Test
    void openGarbageThrowsIOException() throws IOException {
        Path junk = Files.createTempFile("geo", ".mmdb");
        try {
            Files.writeString(junk, "not a database");
            assertThrows(IOException.class, () -> MmdbGeo.open(junk));
        } finally {
            Files.deleteIfExists(junk);
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "geo.mmdb", matches = ".+")
    void looksUpCountriesInARealDatabase() throws IOException {
        try (MmdbGeo geo = MmdbGeo.open(Path.of(System.getProperty("geo.mmdb")))) {
            assertEquals(Optional.of("GB"), geo.countryOf(ip("81.2.69.160")));
            assertEquals(Optional.of("US"), geo.countryOf(ip("216.160.83.56")));
            assertEquals(Optional.empty(), geo.countryOf(ip("10.0.0.1")));
            assertEquals(Optional.empty(), geo.countryOf(ip("8.8.8.8")));
        }
    }
}
