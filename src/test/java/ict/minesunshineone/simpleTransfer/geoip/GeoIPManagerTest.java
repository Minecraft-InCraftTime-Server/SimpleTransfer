package ict.minesunshineone.simpleTransfer.geoip;

import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class GeoIPManagerTest {
    private static final Logger LOGGER = LoggerFactory.getLogger(GeoIPManagerTest.class);

    @Test
    void fallsBackGracefullyWhenDatabaseFileIsInvalid(@TempDir Path tempDir) throws Exception {
        ConfigManager config = new ConfigManager(LOGGER, tempDir);
        // Pre-create an invalid xdb file so constructor loads locally without network download
        Files.write(tempDir.resolve("ip2region_v4.xdb"), new byte[] {1, 2, 3, 4});

        GeoIPManager geoIP = new GeoIPManager(LOGGER, tempDir, config);
        assertFalse(geoIP.isAvailable());
        assertNull(geoIP.lookup(InetAddress.getByName("8.8.8.8")));
        assertNull(geoIP.lookup(InetAddress.getByName("10.0.0.1")));
        assertNull(geoIP.lookup(InetAddress.getByName("192.168.1.1")));
        assertNull(geoIP.lookup(InetAddress.getByName("100.64.0.1")));
        assertNull(geoIP.lookup(InetAddress.getByName("2001:4860:4860::8888")));
        assertNull(geoIP.lookup(null));

        assertDoesNotThrow(geoIP::close);
        assertDoesNotThrow(geoIP::close);
        assertFalse(geoIP.isAvailable());
    }
}
