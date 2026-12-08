package ict.minesunshineone.simpleTransfer.connection;

import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.connection.PreTransferEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.network.HandshakeIntent;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import com.velocitypowered.api.scheduler.Scheduler;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.config.TransferRule;
import ict.minesunshineone.simpleTransfer.message.PlayerMessages;
import ict.minesunshineone.simpleTransfer.middleware.PlayerLoginMiddleware;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TransferServiceAndMiddlewareTest {
    private static final Logger LOGGER = LoggerFactory.getLogger(TransferServiceAndMiddlewareTest.class);

    @Mock ProxyServer proxy;
    @Mock ConfigManager config;
    @Mock PlayerRouteManager routes;
    @Mock PlayerIPDetector ipDetector;
    @Mock ServerFailureTracker failures;
    @Mock Scheduler scheduler;
    @Mock Scheduler.TaskBuilder taskBuilder;
    @Mock ScheduledTask scheduledTask;
    @Mock Player player;
    @Mock PlayerConnectionManager connections;
    @Mock PlayerMessages playerMessages;

    private Map<String, ServerInfo> sampleServers() {
        return Map.of(
                "dx", new ServerInfo("dx.example.top", 25565, "电信", "电信优化线路", ""),
                "bgp", new ServerInfo("bgp.example.top", 25565, "BGP", "BGP线路", ""),
                "vip", new ServerInfo("vip.example.top", 25565, "VIP", "VIP线路", "simpletransfer.group.vip")
        );
    }

    @Test
    void transferServiceGuardsVersionsPermissionsAndPreTransferLifecycle() {
        UUID id = UUID.randomUUID();
        lenient().when(config.getTransferServers()).thenReturn(sampleServers());
        lenient().when(config.getMinProtocolVersion()).thenReturn(766);
        lenient().when(config.getTransferTimeout()).thenReturn(4000);
        lenient().when(player.getUniqueId()).thenReturn(id);
        lenient().when(player.getUsername()).thenReturn("Steve");
        lenient().when(player.isActive()).thenReturn(true);
        lenient().when(player.getProtocolVersion()).thenReturn(ProtocolVersion.MINECRAFT_1_20_5);
        lenient().when(player.getHandshakeIntent()).thenReturn(HandshakeIntent.LOGIN);
        lenient().when(player.getVirtualHost()).thenReturn(Optional.of(InetSocketAddress.createUnresolved("bgp.example.top", 25565)));
        lenient().when(ipDetector.isFloodgatePlayer(id)).thenReturn(false);
        lenient().when(failures.isServerRecentlyFailed(id, "dx")).thenReturn(false);

        AtomicReference<Runnable> timeoutCallback = new AtomicReference<>();
        lenient().when(proxy.getScheduler()).thenReturn(scheduler);
        lenient().when(scheduler.buildTask(any(), any(Runnable.class))).thenAnswer(inv -> {
            timeoutCallback.set(inv.getArgument(1));
            return taskBuilder;
        });
        lenient().when(taskBuilder.delay(anyLong(), any(TimeUnit.class))).thenReturn(taskBuilder);
        lenient().when(taskBuilder.schedule()).thenReturn(scheduledTask);

        TransferService service = new TransferService(new Object(), proxy, LOGGER, config, routes, ipDetector, failures);

        assertEquals(TransferService.Result.UNAVAILABLE, service.inspect(player, "missing", false));
        assertEquals(TransferService.Result.ALREADY_CONNECTED, service.inspect(player, "bgp", false));

        when(player.hasPermission("simpletransfer.group.vip")).thenReturn(false);
        assertEquals(TransferService.Result.DENIED, service.inspect(player, "vip", false));

        when(player.getProtocolVersion()).thenReturn(ProtocolVersion.MINECRAFT_1_20_3);
        assertFalse(service.isSupported(player));
        assertEquals(TransferService.Result.UNSUPPORTED, service.inspect(player, "dx", false));

        when(player.getProtocolVersion()).thenReturn(ProtocolVersion.MINECRAFT_1_20_5);
        when(player.getHandshakeIntent()).thenReturn(HandshakeIntent.TRANSFER);
        assertFalse(service.canAutoTransfer(player));
        assertEquals(TransferService.Result.BUSY, service.inspect(player, "dx", true));
        assertEquals(TransferService.Result.SUBMITTED, service.inspect(player, "dx", false));

        lenient().when(player.getHandshakeIntent()).thenReturn(HandshakeIntent.LOGIN);
        assertEquals(TransferService.Result.SUBMITTED, service.transfer(player, "dx", false));
        assertTrue(service.isInProgress(id));
        assertEquals(TransferService.Result.BUSY, service.transfer(player, "dx", false));

        ArgumentCaptor<InetSocketAddress> addrCaptor = ArgumentCaptor.forClass(InetSocketAddress.class);
        verify(player).transferToHost(addrCaptor.capture());
        InetSocketAddress submittedAddr = addrCaptor.getValue();

        PreTransferEvent cancelled = new PreTransferEvent(player, submittedAddr);
        cancelled.setResult(PreTransferEvent.TransferResult.denied());
        service.onPreTransfer(cancelled);
        assertFalse(service.isInProgress(id));
        verify(routes, never()).recordRoute(any(), any());

        assertEquals(TransferService.Result.SUBMITTED, service.transfer(player, "dx", false));
        verify(player, times(2)).transferToHost(addrCaptor.capture());
        service.onPreTransfer(new PreTransferEvent(player, addrCaptor.getValue()));
        verify(routes).recordRoute(player, "dx");

        service.onDisconnect(player);
        assertFalse(service.isInProgress(id));
        verify(scheduledTask, atLeastOnce()).cancel();

        assertEquals(TransferService.Result.SUBMITTED, service.transfer(player, "dx", false));
        timeoutCallback.get().run();
        assertFalse(service.isInProgress(id));
        verify(failures).recordServerFailure(id, "dx");

        service.shutdown();
        assertEquals(TransferService.Result.UNAVAILABLE, service.inspect(player, "dx", false));
    }

    @Test
    void loginMiddlewareHandlesRejectPriorityAntiBounceAndFallback() throws Exception {
        UUID id = UUID.randomUUID();
        lenient().when(player.getUniqueId()).thenReturn(id);
        lenient().when(player.getUsername()).thenReturn("Alice");
        lenient().when(player.isActive()).thenReturn(true);
        lenient().when(connections.isFloodgatePlayer(id)).thenReturn(false);
        lenient().when(config.isRulesEnabled()).thenReturn(true);

        PlayerLoginMiddleware middleware = new PlayerLoginMiddleware(LOGGER, config, connections);
        try {
            when(connections.canAutoTransfer(player)).thenReturn(false);
            TransferRule disabledRule = new TransferRule(false, "disabled",
                    Map.of("country", "中国"), Map.of("transfer", "dx"), LOGGER, false);
            TransferRule rejectRule = new TransferRule(true, "reject-host",
                    Map.of("hostname", "!main.example.com"), Map.of("reject", "请使用主域名"), LOGGER, false);
            TransferRule transferRule = new TransferRule(true, "to-dx",
                    Map.of("isp", "电信"), Map.of("transfer", "dx"), LOGGER, false);

            when(config.getTransferRules()).thenReturn(List.of(disabledRule, rejectRule, transferRule));
            when(connections.createPlayerContext(player)).thenReturn(
                    new TransferRule.PlayerContext("中国", "广东", "电信", false, id, "bad.example.com", 25565));

            PlayerLoginMiddleware.LoginResult rejected = middleware.processPlayerLogin(player).get(5, TimeUnit.SECONDS);
            assertEquals(PlayerLoginMiddleware.LoginState.REJECTED, rejected.getFinalState());
            assertEquals("请使用主域名", rejected.getRejectReason());

            when(connections.createPlayerContext(player)).thenReturn(
                    new TransferRule.PlayerContext("中国", "广东", "电信", false, id, "main.example.com", 25565));
            PlayerLoginMiddleware.LoginResult noBounce = middleware.processPlayerLogin(player).get(5, TimeUnit.SECONDS);
            assertEquals(PlayerLoginMiddleware.LoginState.COMPLETED, noBounce.getFinalState());
            verify(connections, never()).transfer(any(), any(), anyBoolean());

            when(connections.canAutoTransfer(player)).thenReturn(true);
            when(connections.transfer(player, "dx", true)).thenReturn(TransferService.Result.SUBMITTED);
            PlayerLoginMiddleware.LoginResult transferring = middleware.processPlayerLogin(player).get(5, TimeUnit.SECONDS);
            assertEquals(PlayerLoginMiddleware.LoginState.TRANSFERRING, transferring.getFinalState());
            verify(connections).transfer(player, "dx", true);

            when(config.isRulesEnabled()).thenReturn(false);
            when(connections.shouldAutoTransferToHistory(player)).thenReturn(true);
            when(connections.getHistoryRoute(id)).thenReturn("removed_route");
            when(config.getTransferServers()).thenReturn(sampleServers());
            when(config.isTransferTimeoutProtectionEnabled()).thenReturn(true);
            when(config.getFallbackServer()).thenReturn("bgp");
            when(connections.transfer(player, "bgp", true)).thenReturn(TransferService.Result.SUBMITTED);

            PlayerLoginMiddleware.LoginResult fallback = middleware.processPlayerLogin(player).get(5, TimeUnit.SECONDS);
            assertEquals(PlayerLoginMiddleware.LoginState.TRANSFERRING, fallback.getFinalState());
            verify(connections).transfer(player, "bgp", true);
        } finally {
            middleware.shutdown();
        }
    }

    @Test
    void connectionListenerHandlesPostLoginServerConnectedAndDisconnect() {
        UUID id = UUID.randomUUID();
        lenient().when(player.getUniqueId()).thenReturn(id);
        lenient().when(player.isActive()).thenReturn(true);

        PlayerLoginMiddleware mockMiddleware = mock(PlayerLoginMiddleware.class);
        when(mockMiddleware.processPlayerLogin(player)).thenReturn(
                CompletableFuture.completedFuture(new PlayerLoginMiddleware.LoginResult(
                        PlayerLoginMiddleware.LoginState.REJECTED, "请使用主域名")));

        PlayerConnectionListener listener = new PlayerConnectionListener(proxy, connections, mockMiddleware, playerMessages);

        EventTask task = listener.onPostLogin(new PostLoginEvent(player));
        assertNotNull(task);
        verify(player).disconnect(any(Component.class));

        RegisteredServer lobby = mock(RegisteredServer.class);
        RegisteredServer survival = mock(RegisteredServer.class);
        when(connections.findConnectedRoute(player)).thenReturn("dx");
        listener.onServerConnected(new ServerConnectedEvent(player, lobby, null));
        verify(connections).onServerConnected(id, "dx");
        verify(playerMessages, times(1)).showWelcomeMessageIfNeeded(player);

        listener.onServerConnected(new ServerConnectedEvent(player, survival, lobby));
        verify(playerMessages, times(1)).showWelcomeMessageIfNeeded(player);

        DisconnectEvent disconnectEvent = mock(DisconnectEvent.class);
        when(disconnectEvent.getPlayer()).thenReturn(player);
        listener.onDisconnect(disconnectEvent);
        verify(mockMiddleware).onPlayerDisconnect(player);
        verify(connections).onPlayerDisconnect(player);
    }
}
