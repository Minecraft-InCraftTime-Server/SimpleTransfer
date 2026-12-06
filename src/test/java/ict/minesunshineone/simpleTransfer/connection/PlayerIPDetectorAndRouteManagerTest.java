package ict.minesunshineone.simpleTransfer.connection;

import com.velocitypowered.api.proxy.Player;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.config.TransferRule;
import ict.minesunshineone.simpleTransfer.database.DatabaseManager;
import ict.minesunshineone.simpleTransfer.geoip.GeoIPManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PlayerIPDetectorAndRouteManagerTest {
    private static final Logger LOGGER = LoggerFactory.getLogger(PlayerIPDetectorAndRouteManagerTest.class);

    @Mock ConfigManager config;
    @Mock GeoIPManager geoIP;
    @Mock Player player;

    @Test
    void distinguishesMissingDatabaseFromReadyDatabaseWithoutAMatch() throws Exception {
        PlayerIPDetector detector = new PlayerIPDetector(LOGGER, config, geoIP);
        when(player.isActive()).thenReturn(true);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getRemoteAddress()).thenReturn(new InetSocketAddress(InetAddress.getByName("8.8.8.8"), 12345));
        when(geoIP.isAvailable()).thenReturn(false, true);
        TransferRule rule = new TransferRule(true, "country", Map.of("country", "中国"), Map.of("skip", true), LOGGER, false);
        detector.detectIPInfo(player);
        assertEquals(TransferRule.Match.GEO_UNAVAILABLE, rule.evaluate(detector.createPlayerContext(player)));
        detector.detectIPInfo(player);
        assertEquals(TransferRule.Match.NO, rule.evaluate(detector.createPlayerContext(player)));
    }

    @Test
    void detectsDomesticOverseasLanAndLinkLocalIpInfoAndCleansUpOnDisconnect() throws Exception {
        PlayerIPDetector detector = new PlayerIPDetector(LOGGER, config, geoIP);
        UUID cnId = UUID.randomUUID();
        UUID usId = UUID.randomUUID();
        UUID lanId = UUID.randomUUID();
        UUID linkLocalId = UUID.randomUUID();

        // China Telecom IP
        InetAddress cnAddr = InetAddress.getByName("114.114.114.114");
        when(player.getUniqueId()).thenReturn(cnId);
        when(player.getRemoteAddress()).thenReturn(new InetSocketAddress(cnAddr, 12345));
        when(player.isActive()).thenReturn(true);
        when(player.getVirtualHost()).thenReturn(Optional.of(InetSocketAddress.createUnresolved("dx.example.top", 25565)));
        when(geoIP.lookup(cnAddr)).thenReturn(new GeoIPManager.Location("中国", "江苏", "南京", "电信"));

        detector.detectIPInfo(player);
        assertEquals("电信", detector.getPlayerISP(cnId));
        assertFalse(detector.isForeignPlayer(cnId));
        assertEquals("中国 江苏 南京 电信", detector.getPlayerLocation(cnId));

        TransferRule.PlayerContext ctx = detector.createPlayerContext(player);
        assertNotNull(ctx);
        assertEquals("中国", ctx.getCountry());
        assertEquals("江苏", ctx.getProvince());
        assertEquals("电信", ctx.getIsp());
        assertEquals("dx.example.top", ctx.getVirtualHost());
        assertEquals(25565, ctx.getPort());

        detector.onPlayerDisconnect(cnId);
        assertNull(detector.getPlayerLocation(cnId));
        assertNull(detector.getPlayerISP(cnId));
        assertNull(detector.createPlayerContext(player));

        // Overseas IP
        InetAddress usAddr = InetAddress.getByName("8.8.8.8");
        when(player.getUniqueId()).thenReturn(usId);
        when(player.getRemoteAddress()).thenReturn(new InetSocketAddress(usAddr, 12345));
        when(geoIP.lookup(usAddr)).thenReturn(new GeoIPManager.Location("美国", "加州", "山景城", "Google"));
        detector.detectIPInfo(player);
        assertTrue(detector.isForeignPlayer(usId));
        assertEquals("海外", detector.getPlayerISP(usId));

        // Loopback / LAN IP
        InetAddress lanAddr = InetAddress.getByName("127.0.0.1");
        when(player.getUniqueId()).thenReturn(lanId);
        when(player.getRemoteAddress()).thenReturn(new InetSocketAddress(lanAddr, 12345));
        when(geoIP.lookup(lanAddr)).thenReturn(null);
        detector.detectIPInfo(player);
        assertEquals("局域网", detector.getPlayerISP(lanId));
        assertFalse(detector.isForeignPlayer(lanId));

        // Link-local IP
        InetAddress linkLocalAddr = InetAddress.getByName("169.254.1.10");
        when(player.getUniqueId()).thenReturn(linkLocalId);
        when(player.getRemoteAddress()).thenReturn(new InetSocketAddress(linkLocalAddr, 12345));
        when(geoIP.lookup(linkLocalAddr)).thenReturn(null);
        detector.detectIPInfo(player);
        assertEquals("局域网", detector.getPlayerISP(linkLocalId));

        // Floodgate not on classpath -> false
        assertFalse(detector.isFloodgatePlayer(cnId));
        assertFalse(detector.isFloodgatePlayer(null));

        detector.shutdown();
        assertNull(detector.getPlayerISP(usId));
    }

    @Test
    void routeManagerCachesPersistsAndSupportsAsyncLookups(@TempDir Path tempDir) throws Exception {
        ConfigManager realConfig = new ConfigManager(LOGGER, tempDir);
        DatabaseManager db = new DatabaseManager(LOGGER, tempDir, realConfig);
        PlayerRouteManager routeManager = new PlayerRouteManager(LOGGER, realConfig, db);
        try {
            UUID alice = UUID.randomUUID();
            when(player.getUniqueId()).thenReturn(alice);
            when(player.getUsername()).thenReturn("Alice");

            assertFalse(routeManager.hasHistoryRoute(alice));
            assertNull(routeManager.getCurrentRoute(alice));
            assertNull(routeManager.getHistoryRouteAsync(alice).get(5, TimeUnit.SECONDS));

            routeManager.recordRoute(player, "dx");
            assertEquals("dx", routeManager.getCurrentRoute(alice));
            assertEquals("dx", routeManager.getHistoryRoute(alice));
            assertEquals("dx", routeManager.getHistoryRouteAsync(alice).get(5, TimeUnit.SECONDS));
            assertTrue(routeManager.hasHistoryRoute(alice));

            // Offline update persists to DB and updates cache
            UUID bob = UUID.randomUUID();
            Boolean updated = routeManager.updateOfflineRoute(bob, "bgp", "Bob", "Console").get(5, TimeUnit.SECONDS);
            assertTrue(updated);
            assertEquals("bgp", routeManager.getHistoryRoute(bob));
            assertEquals(Optional.of(bob), routeManager.findPlayerUuidByName("bob"));
            assertEquals(Optional.of(bob), routeManager.findPlayerUuidByNameAsync("BOB").get(5, TimeUnit.SECONDS));
            assertEquals(Optional.of("Bob"), routeManager.getLastKnownUsername(bob));
            assertEquals(Optional.of("Bob"), routeManager.getLastKnownUsernameAsync(bob).get(5, TimeUnit.SECONDS));
        } finally {
            routeManager.shutdown();
            db.close();
        }
    }
}
