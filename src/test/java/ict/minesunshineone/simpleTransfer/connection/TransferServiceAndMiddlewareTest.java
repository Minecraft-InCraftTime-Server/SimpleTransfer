package ict.minesunshineone.simpleTransfer.connection;

import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.connection.PreTransferEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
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
    void transferServiceGuardsVersionsPermissionsNormalizationAndRequestSpecificCancellation() {
        UUID id = UUID.randomUUID();
        lenient().when(config.getTransferServers()).thenReturn(sampleServers());
        lenient().when(config.getMinProtocolVersion()).thenReturn(766);
        lenient().when(config.getTransferTimeout()).thenReturn(4000);
        lenient().when(player.getUniqueId()).thenReturn(id);
        lenient().when(player.getUsername()).thenReturn("Steve");
        lenient().when(player.isActive()).thenReturn(true);
        lenient().when(player.getProtocolVersion()).thenReturn(ProtocolVersion.MINECRAFT_1_20_5);
        lenient().when(player.getHandshakeIntent()).thenReturn(HandshakeIntent.LOGIN);
        // Trailing dot in virtualHost must still detect ALREADY_CONNECTED
        lenient().when(player.getVirtualHost()).thenReturn(Optional.of(InetSocketAddress.createUnresolved("BGP.EXAMPLE.TOP.", 25565)));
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

        // Null / blank / missing route -> UNAVAILABLE
        assertEquals(TransferService.Result.UNAVAILABLE, service.inspect(player, null, false));
        assertEquals(TransferService.Result.UNAVAILABLE, service.inspect(player, "   ", false));
        assertEquals(TransferService.Result.UNAVAILABLE, service.inspect(player, "missing", false));

        // Already connected (case-insensitive + trailing dot) -> ALREADY_CONNECTED
        assertEquals(TransferService.Result.ALREADY_CONNECTED, service.inspect(player, "  BGP  ", false));

        // Missing permission -> DENIED
        when(player.hasPermission("simpletransfer.group.vip")).thenReturn(false);
        assertEquals(TransferService.Result.DENIED, service.inspect(player, "vip", false));

        // Unsupported older protocol -> UNSUPPORTED
        when(player.getProtocolVersion()).thenReturn(ProtocolVersion.MINECRAFT_1_20_3);
        assertFalse(service.isSupported(player));
        assertEquals(TransferService.Result.UNSUPPORTED, service.inspect(player, "dx", false));

        // HandshakeIntent.TRANSFER blocks auto transfer (anti-bounce) but allows manual in-game switch
        when(player.getProtocolVersion()).thenReturn(ProtocolVersion.MINECRAFT_1_20_5);
        when(player.getHandshakeIntent()).thenReturn(HandshakeIntent.TRANSFER);
        assertFalse(service.canAutoTransfer(player));
        assertEquals(TransferService.Result.BUSY, service.inspect(player, "dx", true));
        assertEquals(TransferService.Result.SUBMITTED, service.inspect(player, "DX", false));

        // 1. PreTransferEvent cancelled by another plugin -> releases lock and does NOT record route
        when(player.getHandshakeIntent()).thenReturn(HandshakeIntent.LOGIN);
        assertTrue(service.canAutoTransfer(player));
        assertEquals(TransferService.Result.SUBMITTED, service.transfer(player, "  DX ", false));
        assertTrue(service.isInProgress(id));

        ArgumentCaptor<InetSocketAddress> addrCaptor = ArgumentCaptor.forClass(InetSocketAddress.class);
        verify(player).transferToHost(addrCaptor.capture());
        PreTransferEvent cancelledEvent = new PreTransferEvent(player, addrCaptor.getValue());
        cancelledEvent.setResult(PreTransferEvent.TransferResult.denied());

        service.onPreTransfer(cancelledEvent);
        assertFalse(service.isInProgress(id));
        verify(routes, never()).recordRoute(any(), any());

        // 2. Normal transfer submission & duplicate guard
        assertEquals(TransferService.Result.SUBMITTED, service.transfer(player, "dx", false));
        assertTrue(service.isInProgress(id));
        assertEquals(TransferService.Result.BUSY, service.transfer(player, "dx", false));

        verify(player, times(2)).transferToHost(addrCaptor.capture());
        InetSocketAddress submittedAddr = addrCaptor.getValue();
        assertEquals("dx.example.top", submittedAddr.getHostString());
        assertEquals(25565, submittedAddr.getPort());

        // The original address identifies the request, but an equivalent result address is valid.
        PreTransferEvent preEvent = new PreTransferEvent(player, submittedAddr);
        preEvent.setResult(PreTransferEvent.TransferResult.transferTo(
                InetSocketAddress.createUnresolved("DX.EXAMPLE.TOP.", 25565)));

        service.onPreTransfer(preEvent);
        verify(routes).recordRoute(player, "dx");
        verify(player, atLeastOnce()).sendMessage(any(Component.class));

        // Disconnect clears transfer lock & cancels timeout task
        service.onDisconnect(player);
        assertFalse(service.isInProgress(id));
        verify(scheduledTask, atLeastOnce()).cancel();
        assertFalse(service.canAutoTransfer(player)); // Cooldown active

        // 3. Manual transfer timeout records failure and notifies active player
        clearInvocations(player);
        assertEquals(TransferService.Result.SUBMITTED, service.transfer(player, "dx", false));
        assertTrue(service.isInProgress(id));
        timeoutCallback.get().run();
        assertFalse(service.isInProgress(id));
        verify(failures).recordServerFailure(id, "dx");
        verify(player).sendMessage(any(Component.class));

        // A delayed denial for the expired request must not consume a same-endpoint retry.
        verify(player).transferToHost(addrCaptor.capture());
        PreTransferEvent stale = new PreTransferEvent(player, addrCaptor.getValue());
        stale.setResult(PreTransferEvent.TransferResult.denied());
        assertEquals(TransferService.Result.SUBMITTED, service.transfer(player, "dx", false));
        service.onPreTransfer(stale);
        assertTrue(service.isInProgress(id));
        verify(player, times(2)).transferToHost(addrCaptor.capture());
        service.onPreTransfer(new PreTransferEvent(player, addrCaptor.getValue()));
        verify(routes, times(2)).recordRoute(player, "dx");

        // Shutdown prevents further transfers
        service.shutdown();
        assertEquals(TransferService.Result.UNAVAILABLE, service.inspect(player, "dx", false));
    }

    @Test
    void unavailableGeoBlocksOnlyWhenReachedByRuleOrder() throws Exception {
        UUID id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(player.isActive()).thenReturn(true);
        when(config.isRulesEnabled()).thenReturn(true);
        TransferRule geo = new TransferRule(true, "geo", Map.of("country", "中国"), Map.of("reject", "拒绝"), LOGGER, false);
        TransferRule skip = new TransferRule(true, "host", Map.of("hostname", "main.test"), Map.of("skip", true), LOGGER, false);
        when(connections.createPlayerContext(player)).thenReturn(
                new TransferRule.PlayerContext(null, null, null, false, id, "main.test", 25565, true));
        PlayerLoginMiddleware middleware = new PlayerLoginMiddleware(LOGGER, config, connections);
        try {
            when(config.getTransferRules()).thenReturn(List.of(geo, skip));
            var result = middleware.processPlayerLogin(player).get(5, TimeUnit.SECONDS);
            assertEquals(PlayerLoginMiddleware.LoginState.REJECTED, result.getFinalState());
            assertTrue(result.getRejectReason().contains("稍后重试"));
            verify(connections, never()).shouldAutoTransferToHistory(any());
            when(config.getTransferRules()).thenReturn(List.of(skip, geo));
            assertEquals(PlayerLoginMiddleware.LoginState.COMPLETED,
                    middleware.processPlayerLogin(player).get(5, TimeUnit.SECONDS).getFinalState());
        } finally {
            middleware.shutdown();
        }
    }

    @Test
    void loginMiddlewareHandlesSkipRuleRejectPriorityAntiBounceAndFallback() throws Exception {
        UUID id = UUID.randomUUID();
        lenient().when(player.getUniqueId()).thenReturn(id);
        lenient().when(player.getUsername()).thenReturn("Alice");
        lenient().when(player.isActive()).thenReturn(true);
        lenient().when(connections.isFloodgatePlayer(id)).thenReturn(false);
        lenient().when(connections.canAutoTransfer(player)).thenReturn(true);
        lenient().when(config.isRulesEnabled()).thenReturn(true);

        PlayerLoginMiddleware middleware = new PlayerLoginMiddleware(LOGGER, config, connections);
        try {
            // 1. Skip rule completes cleanly without calling transfer(player, null)
            TransferRule skipRule = new TransferRule(true, "skip-vip",
                    Map.of("has_history", true), Map.of("skip", true), LOGGER, false);
            when(config.getTransferRules()).thenReturn(List.of(skipRule));
            when(connections.createPlayerContext(player)).thenReturn(
                    new TransferRule.PlayerContext("中国", "广东", "电信", true, id, "main.example.com", 25565));

            PlayerLoginMiddleware.LoginResult skipped = middleware.processPlayerLogin(player).get(5, TimeUnit.SECONDS);
            assertEquals(PlayerLoginMiddleware.LoginState.COMPLETED, skipped.getFinalState());
            verify(connections, never()).transfer(any(), any(), anyBoolean());

            // 2. Reject rule wins over transfer rule (even when canAutoTransfer is false, e.g. HandshakeIntent.TRANSFER)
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

            // 3. Anti-bounce: when canAutoTransfer is false, matching transfer rule returns COMPLETED without bouncing
            when(connections.createPlayerContext(player)).thenReturn(
                    new TransferRule.PlayerContext("中国", "广东", "电信", false, id, "main.example.com", 25565));
            PlayerLoginMiddleware.LoginResult noBounce = middleware.processPlayerLogin(player).get(5, TimeUnit.SECONDS);
            assertEquals(PlayerLoginMiddleware.LoginState.COMPLETED, noBounce.getFinalState());
            verify(connections, never()).transfer(any(), any(), anyBoolean());

            // 4. Transfer rule matches when canAutoTransfer is true -> transfers
            when(connections.canAutoTransfer(player)).thenReturn(true);
            when(connections.transfer(player, "dx", true)).thenReturn(TransferService.Result.SUBMITTED);
            PlayerLoginMiddleware.LoginResult transferring = middleware.processPlayerLogin(player).get(5, TimeUnit.SECONDS);
            assertEquals(PlayerLoginMiddleware.LoginState.TRANSFERRING, transferring.getFinalState());
            verify(connections).transfer(player, "dx", true);

            // 5. No rule matches -> falls back from removed history route to fallback_server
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
    void connectionListenerGuardsMidGamePreConnectFormatsLegacyRejectAndSkipsWelcomeWhileTransferring() {
        UUID id = UUID.randomUUID();
        lenient().when(player.getUniqueId()).thenReturn(id);
        lenient().when(player.isActive()).thenReturn(true);

        PlayerLoginMiddleware mockMiddleware = mock(PlayerLoginMiddleware.class);
        when(mockMiddleware.processPlayerLogin(player)).thenReturn(
                CompletableFuture.completedFuture(new PlayerLoginMiddleware.LoginResult(
                        PlayerLoginMiddleware.LoginState.REJECTED, "§c请使用主域名")));

        PlayerConnectionListener listener = new PlayerConnectionListener(proxy, connections, mockMiddleware, playerMessages);

        // PostLoginEvent disconnects rejected player with formatted Component
        EventTask task = listener.onPostLogin(new PostLoginEvent(player));
        assertNotNull(task);
        verify(player).disconnect(any(Component.class));

        // ServerPreConnectEvent: denies mid-game switch while transfer is in progress
        RegisteredServer lobby = mock(RegisteredServer.class);
        RegisteredServer survival = mock(RegisteredServer.class);
        when(connections.isTransferInProgress(id)).thenReturn(true);

        ServerPreConnectEvent midGame = new ServerPreConnectEvent(player, survival, lobby);
        listener.onServerPreConnect(midGame);
        assertFalse(midGame.getResult().isAllowed());

        // Initial login (previousServer == null) is NOT denied even if transfer flag is set
        ServerPreConnectEvent initialLogin = new ServerPreConnectEvent(player, lobby, null);
        listener.onServerPreConnect(initialLogin);
        assertTrue(initialLogin.getResult().isAllowed());

        // Mid-game switch allowed when no transfer is in progress
        when(connections.isTransferInProgress(id)).thenReturn(false);
        ServerPreConnectEvent normalSwitch = new ServerPreConnectEvent(player, survival, lobby);
        listener.onServerPreConnect(normalSwitch);
        assertTrue(normalSwitch.getResult().isAllowed());

        // ServerConnectedEvent skips welcome if transfer is in progress
        when(connections.findConnectedRoute(player)).thenReturn("dx");
        when(connections.isTransferInProgress(id)).thenReturn(true);
        listener.onServerConnected(new ServerConnectedEvent(player, lobby, null));
        verify(connections).onServerConnected(id, "dx");
        verify(playerMessages, never()).showWelcomeMessageIfNeeded(player);

        // Shows welcome on initial connect when not transferring
        when(connections.isTransferInProgress(id)).thenReturn(false);
        listener.onServerConnected(new ServerConnectedEvent(player, lobby, null));
        verify(playerMessages, times(1)).showWelcomeMessageIfNeeded(player);

        // Server switch (with previousServer) does NOT show welcome again
        listener.onServerConnected(new ServerConnectedEvent(player, survival, lobby));
        verify(playerMessages, times(1)).showWelcomeMessageIfNeeded(player);

        // Disconnect notifies both middleware and connection manager
        DisconnectEvent disconnectEvent = mock(DisconnectEvent.class);
        when(disconnectEvent.getPlayer()).thenReturn(player);
        listener.onDisconnect(disconnectEvent);
        verify(mockMiddleware).onPlayerDisconnect(player);
        verify(connections).onPlayerDisconnect(player);
    }

    @Test
    void loginTransferAwaitsTerminalStateToAvoidRedundantInitialBackendConnect() {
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
        when(proxy.getScheduler()).thenReturn(scheduler);
        when(scheduler.buildTask(any(), any(Runnable.class))).thenAnswer(inv -> {
            timeoutCallback.set(inv.getArgument(1));
            return taskBuilder;
        });
        when(taskBuilder.delay(anyLong(), any(TimeUnit.class))).thenReturn(taskBuilder);
        when(taskBuilder.schedule()).thenReturn(scheduledTask);

        TransferService service = new TransferService(new Object(), proxy, LOGGER, config, routes, ipDetector, failures);

        // No active transfer -> completes immediately
        assertTrue(service.awaitTransferCompletion(player).isDone());

        // 1. Active transfer stays pending until client disconnects
        assertEquals(TransferService.Result.SUBMITTED, service.transfer(player, "dx", true));
        CompletableFuture<Void> waitDisconnect = service.awaitTransferCompletion(player);
        assertFalse(waitDisconnect.isDone());
        service.onDisconnect(player);
        assertTrue(waitDisconnect.isDone());

        // 2. Cancelled PreTransferEvent completes wait immediately so player proceeds to backend
        assertEquals(TransferService.Result.SUBMITTED, service.transfer(player, "dx", false));
        CompletableFuture<Void> waitCancel = service.awaitTransferCompletion(player);
        assertFalse(waitCancel.isDone());
        ArgumentCaptor<InetSocketAddress> addrCaptor = ArgumentCaptor.forClass(InetSocketAddress.class);
        verify(player, times(2)).transferToHost(addrCaptor.capture());
        PreTransferEvent denied = new PreTransferEvent(player, addrCaptor.getValue());
        denied.setResult(PreTransferEvent.TransferResult.denied());
        service.onPreTransfer(denied);
        assertTrue(waitCancel.isDone());

        // 3. Timeout expiration completes wait so player falls back to backend without hanging
        assertEquals(TransferService.Result.SUBMITTED, service.transfer(player, "dx", false));
        CompletableFuture<Void> waitTimeout = service.awaitTransferCompletion(player);
        assertFalse(waitTimeout.isDone());
        timeoutCallback.get().run();
        assertTrue(waitTimeout.isDone());

        // 4. PlayerConnectionListener awaits transfer completion when middleware returns TRANSFERRING
        PlayerLoginMiddleware mockMiddleware = mock(PlayerLoginMiddleware.class);
        CompletableFuture<Void> transferBarrier = new CompletableFuture<>();
        when(mockMiddleware.processPlayerLogin(player)).thenReturn(
                CompletableFuture.completedFuture(new PlayerLoginMiddleware.LoginResult(
                        PlayerLoginMiddleware.LoginState.TRANSFERRING, null)));
        when(connections.awaitTransferCompletion(player)).thenReturn(transferBarrier);

        PlayerConnectionListener listener = new PlayerConnectionListener(proxy, connections, mockMiddleware, playerMessages);
        EventTask task = listener.onPostLogin(new PostLoginEvent(player));
        assertNotNull(task);
        verify(connections).awaitTransferCompletion(player);
        transferBarrier.complete(null);
    }
}
