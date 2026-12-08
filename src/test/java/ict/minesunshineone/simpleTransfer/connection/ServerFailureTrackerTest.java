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
    void recordsChecksAndClearsFailuresCaseInsensitivelyPerPlayerAndRoute() {
        when(config.isTransferTimeoutProtectionEnabled()).thenReturn(true);
        when(config.getFailureMemoryDuration()).thenReturn(300);

        ServerFailureTracker tracker = new ServerFailureTracker(LOGGER, config);
        UUID player = UUID.randomUUID();

        assertFalse(tracker.isServerRecentlyFailed(player, "dx"));
        assertFalse(tracker.isServerRecentlyFailed(player, null));
        assertFalse(tracker.isServerRecentlyFailed(null, "dx"));

        tracker.recordServerFailure(player, "DX");
        tracker.recordServerFailure(player, "lt");
        assertTrue(tracker.isServerRecentlyFailed(player, "dx"));
        assertTrue(tracker.isServerRecentlyFailed(player, "DX"));
        assertTrue(tracker.isServerRecentlyFailed(player, "lt"));
        assertFalse(tracker.isServerRecentlyFailed(player, "bgp"));

        tracker.onServerConnected(player, "dx");
        assertFalse(tracker.isServerRecentlyFailed(player, "dx"));
        assertTrue(tracker.isServerRecentlyFailed(player, "lt"));

        tracker.shutdown();
        assertFalse(tracker.isServerRecentlyFailed(player, "lt"));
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
