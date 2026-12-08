package ict.minesunshineone.simpleTransfer.connection;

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

    @Test
    void togglesPreferenceAndPreservesAcrossDisconnect() {
        PlayerLatencyMonitor monitor = new PlayerLatencyMonitor(LOGGER, config, ipDetector);
        UUID id = UUID.randomUUID();

        assertTrue(monitor.isPingMonitorEnabled(id));
        monitor.initializePlayer(id);
        monitor.setPingMonitorEnabled(id, false);
        assertFalse(monitor.isPingMonitorEnabled(id));

        monitor.onPlayerDisconnect(id);
        assertFalse(monitor.isPingMonitorEnabled(id));
        assertNull(monitor.getLatencyStatistics(id));
    }

    @Test
    void shouldMonitorPingRespectsExemptionsAndWarmupDelay() {
        PlayerLatencyMonitor monitor = new PlayerLatencyMonitor(LOGGER, config, ipDetector);
        UUID id = UUID.randomUUID();

        assertFalse(monitor.shouldMonitorPing(id, "dx"));

        monitor.initializePlayer(id);
        assertFalse(monitor.shouldMonitorPing(id, "HY"));
        assertFalse(monitor.shouldMonitorPing(id, "hy"));

        when(ipDetector.isForeignPlayer(id)).thenReturn(true);
        assertFalse(monitor.shouldMonitorPing(id, "dx"));

        when(ipDetector.isForeignPlayer(id)).thenReturn(false);
        assertFalse(monitor.shouldMonitorPing(id, "dx"));

        monitor.setPingMonitorEnabled(id, false);
        assertFalse(monitor.shouldMonitorPing(id, "dx"));
    }
}
