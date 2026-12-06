package ict.minesunshineone.simpleTransfer.monitor;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import com.velocitypowered.api.scheduler.Scheduler;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PingMonitorTest {
    private static final Logger LOGGER = LoggerFactory.getLogger(PingMonitorTest.class);

    @Mock ProxyServer server;
    @Mock ConfigManager config;
    @Mock PlayerConnectionManager connections;
    @Mock Scheduler scheduler;
    @Mock Scheduler.TaskBuilder taskBuilder;
    @Mock ScheduledTask scheduledTask;
    @Mock Player player;

    @Test
    void checkPlayerPingRecordsLatencyOnlyWhenEnabled() {
        PingMonitor monitor = new PingMonitor(server, config, LOGGER);
        when(config.isPingMonitorEnabled()).thenReturn(true);

        monitor.checkPlayerPing(player);
        monitor.checkPlayerPing(null);
        verifyNoInteractions(connections);

        monitor.setConnectionManager(connections);
        when(player.getPing()).thenReturn(42L);
        monitor.checkPlayerPing(player);
        verify(connections).recordLatency(player, 42L);

        when(config.isPingMonitorEnabled()).thenReturn(false);
        monitor.checkPlayerPing(player);
        verifyNoMoreInteractions(connections);
    }

    @Test
    void startSkipsTimerWhenDisabled() {
        when(config.isPingMonitorEnabled()).thenReturn(false);
        PingMonitor monitor = new PingMonitor(server, config, LOGGER);
        monitor.start(new Object());
        verifyNoInteractions(server);
    }

    @Test
    void smallPlayerCountRunsBatchZeroInlineAndCancelsOnStop() {
        when(config.getCheckInterval()).thenReturn(30);
        when(config.isPingMonitorEnabled()).thenReturn(true);
        when(server.getScheduler()).thenReturn(scheduler);

        AtomicReference<Runnable> repeatRunnable = new AtomicReference<>();
        when(scheduler.buildTask(any(), any(Runnable.class))).thenAnswer(inv -> {
            repeatRunnable.set(inv.getArgument(1));
            return taskBuilder;
        });
        when(taskBuilder.repeat(anyLong(), any(TimeUnit.class))).thenReturn(taskBuilder);
        when(taskBuilder.schedule()).thenReturn(scheduledTask);

        when(server.getAllPlayers()).thenReturn(List.of(player));
        when(player.isActive()).thenReturn(true);
        when(player.getPing()).thenReturn(55L);

        PingMonitor monitor = new PingMonitor(server, config, LOGGER);
        monitor.setConnectionManager(connections);
        monitor.start(new Object());

        // Single batch executes inline with zero extra scheduler tasks
        repeatRunnable.get().run();
        verify(connections).recordLatency(player, 55L);
        verify(scheduler, times(1)).buildTask(any(), any(Runnable.class));

        monitor.stop();
        verify(scheduledTask, times(1)).cancel();
    }

    @Test
    void largePlayerCountSchedulesStaggeredBatches() {
        when(config.getCheckInterval()).thenReturn(30);
        when(config.isPingMonitorEnabled()).thenReturn(true);
        when(server.getScheduler()).thenReturn(scheduler);

        List<Runnable> scheduledRunnables = new ArrayList<>();
        when(scheduler.buildTask(any(), any(Runnable.class))).thenAnswer(inv -> {
            scheduledRunnables.add(inv.getArgument(1));
            return taskBuilder;
        });
        when(taskBuilder.repeat(anyLong(), any(TimeUnit.class))).thenReturn(taskBuilder);
        when(taskBuilder.delay(anyLong(), any(TimeUnit.class))).thenReturn(taskBuilder);
        when(taskBuilder.schedule()).thenReturn(scheduledTask);

        List<Player> manyPlayers = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            Player p = mock(Player.class);
            when(p.isActive()).thenReturn(true);
            when(p.getPing()).thenReturn(30L);
            manyPlayers.add(p);
        }
        when(server.getAllPlayers()).thenReturn(manyPlayers);

        PingMonitor monitor = new PingMonitor(server, config, LOGGER);
        monitor.setConnectionManager(connections);
        monitor.start(new Object());

        // Periodic tick runs batch 0 inline (50 players) and schedules batch 1 (10 players)
        scheduledRunnables.get(0).run();
        verify(connections, times(50)).recordLatency(any(Player.class), eq(30L));

        scheduledRunnables.get(1).run();
        verify(connections, times(60)).recordLatency(any(Player.class), eq(30L));

        monitor.stop();
    }
}
