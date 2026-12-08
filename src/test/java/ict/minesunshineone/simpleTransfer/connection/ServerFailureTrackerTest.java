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
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ServerFailureTrackerTest {
    private static final Logger LOGGER = LoggerFactory.getLogger(ServerFailureTrackerTest.class);

    @Mock ConfigManager config;

    @Test
    void recordsChecksAndClearsFailuresPerPlayerAndRoute() {
        when(config.isTransferTimeoutProtectionEnabled()).thenReturn(true);
        when(config.getFailureMemoryDuration()).thenReturn(300);

        ServerFailureTracker tracker = new ServerFailureTracker(LOGGER, config);
        UUID player = UUID.randomUUID();

        assertFalse(tracker.isServerRecentlyFailed(player, "dx"));

        tracker.recordServerFailure(player, "dx");
        tracker.recordServerFailure(player, "lt");
        assertTrue(tracker.isServerRecentlyFailed(player, "dx"));
        assertTrue(tracker.isServerRecentlyFailed(player, "lt"));
        assertFalse(tracker.isServerRecentlyFailed(player, "bgp"));

        tracker.onServerConnected(player, "dx");
        assertFalse(tracker.isServerRecentlyFailed(player, "dx"));
        assertTrue(tracker.isServerRecentlyFailed(player, "lt"));
    }

    @Test
    void doesNothingWhenTimeoutProtectionIsDisabled() {
        when(config.isTransferTimeoutProtectionEnabled()).thenReturn(false);

        ServerFailureTracker tracker = new ServerFailureTracker(LOGGER, config);
        UUID player = UUID.randomUUID();
        tracker.recordServerFailure(player, "dx");
        assertFalse(tracker.isServerRecentlyFailed(player, "dx"));
    }

    @Test
    void expiresFailureAfterMemoryDuration() {
        when(config.isTransferTimeoutProtectionEnabled()).thenReturn(true);
        when(config.getFailureMemoryDuration()).thenReturn(0);

        ServerFailureTracker tracker = new ServerFailureTracker(LOGGER, config);
        UUID player = UUID.randomUUID();
        tracker.recordServerFailure(player, "dx");
        assertFalse(tracker.isServerRecentlyFailed(player, "dx"));
    }
}
