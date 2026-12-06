package ict.minesunshineone.simpleTransfer.connection;

import com.velocitypowered.api.proxy.Player;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PlayerLatencyMonitorTest {
    private static final Logger LOGGER = LoggerFactory.getLogger(PlayerLatencyMonitorTest.class);

    @Mock ConfigManager config;
    @Mock PlayerIPDetector ipDetector;
    @Mock Player player;

    @Test
    void onlineSessionResumesSamplingAfterExtendedPause() {
        var clock = new java.util.concurrent.atomic.AtomicLong();
        var monitor = new PlayerLatencyMonitor(LOGGER, config, ipDetector, clock::get);
        UUID id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        monitor.initializePlayer(id);
        clock.addAndGet(java.time.Duration.ofHours(7).toMillis()); // no sampling during global pause
        monitor.recordLatency(player, 55, "dx");
        assertEquals(1, monitor.getLatencyStatistics(id).sampleCount);
        monitor.onPlayerDisconnect(id);
        assertFalse(monitor.isInitialized(id));
    }

    @Test
    void togglesPreferenceAndPreservesAcrossDisconnectAndClearsOnShutdown() {
        PlayerLatencyMonitor monitor = new PlayerLatencyMonitor(LOGGER, config, ipDetector);
        UUID id = UUID.randomUUID();

        assertTrue(monitor.isPingMonitorEnabled(id));
        assertFalse(monitor.isInitialized(id));

        monitor.initializePlayer(id);
        assertTrue(monitor.isInitialized(id));
        monitor.setPingMonitorEnabled(id, false);
        assertFalse(monitor.isPingMonitorEnabled(id));

        monitor.onPlayerDisconnect(id);
        assertFalse(monitor.isInitialized(id));
        assertFalse(monitor.isPingMonitorEnabled(id));
        assertNull(monitor.getLatencyStatistics(id));

        monitor.shutdown();
        assertTrue(monitor.isPingMonitorEnabled(id));
    }

    @Test
    void shouldMonitorPingRespectsExemptionsAndWarmupDelay() {
        PlayerLatencyMonitor monitor = new PlayerLatencyMonitor(LOGGER, config, ipDetector);
        UUID id = UUID.randomUUID();

        assertFalse(monitor.shouldMonitorPing(null, "dx"));
        assertFalse(monitor.shouldMonitorPing(id, "dx"));

        monitor.initializePlayer(id);
        // HY route short-circuits before IP check
        assertFalse(monitor.shouldMonitorPing(id, "HY"));
        assertFalse(monitor.shouldMonitorPing(id, "hy"));

        // Overseas player exempt
        when(ipDetector.isForeignPlayer(id)).thenReturn(true);
        assertFalse(monitor.shouldMonitorPing(id, "dx"));

        // Domestic player within 10s login warmup -> false
        when(ipDetector.isForeignPlayer(id)).thenReturn(false);
        assertFalse(monitor.shouldMonitorPing(id, "dx"));

        // Disabled -> false
        monitor.setPingMonitorEnabled(id, false);
        assertFalse(monitor.shouldMonitorPing(id, "dx"));
    }

    @Test
    void recordLatencyIgnoresNullAndNonPositiveValues() {
        PlayerLatencyMonitor monitor = new PlayerLatencyMonitor(LOGGER, config, ipDetector);
        UUID id = UUID.randomUUID();
        monitor.initializePlayer(id);

        monitor.recordLatency(null, 50, "dx");
        monitor.recordLatency(player, 0, "dx");
        monitor.recordLatency(player, -1, "dx");
        assertNull(monitor.getLatencyStatistics(id));
        verifyNoInteractions(player);
    }
}
