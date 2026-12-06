package ict.minesunshineone.simpleTransfer;

import com.velocitypowered.api.event.EventManager;
import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.proxy.ProxyReloadEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.Scheduler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SimpleTransferLifecycleTest {
    private static final Logger LOGGER = LoggerFactory.getLogger(SimpleTransferLifecycleTest.class);

    @Mock ProxyServer server;
    @Mock EventManager eventManager;
    @Mock Scheduler scheduler;

    @Test
    void proxyReloadReturnsAsyncEventTaskAndShutdownIsIdempotent(@TempDir Path tempDir) {
        when(server.getEventManager()).thenReturn(eventManager);
        when(server.getScheduler()).thenReturn(scheduler);
        when(scheduler.tasksByPlugin(any())).thenReturn(List.of());

        SimpleTransfer plugin = new SimpleTransfer(server, LOGGER, tempDir);

        EventTask reloadTask = plugin.onProxyReload(new ProxyReloadEvent());
        assertNotNull(reloadTask);
        assertDoesNotThrow(plugin::reloadConfig);

        // Shutdown twice should only clean up once
        plugin.onProxyShutdown(new ProxyShutdownEvent());
        plugin.onProxyShutdown(new ProxyShutdownEvent());
        verify(eventManager, times(1)).unregisterListeners(plugin);
    }
}
