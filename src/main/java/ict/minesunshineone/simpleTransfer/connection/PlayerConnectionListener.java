package ict.minesunshineone.simpleTransfer.connection;

import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import ict.minesunshineone.simpleTransfer.message.PlayerMessages;
import ict.minesunshineone.simpleTransfer.middleware.PlayerLoginMiddleware;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

import java.util.concurrent.CompletableFuture;

public final class PlayerConnectionListener {
    private static final short PRIORITY_EARLY = 32;
    private static final short PRIORITY_LAST = -64;

    private final PlayerConnectionManager connections;
    private final PlayerLoginMiddleware logins;
    private final PlayerMessages messages;

    public PlayerConnectionListener(ProxyServer proxy, PlayerConnectionManager connections,
                                    PlayerLoginMiddleware logins, PlayerMessages messages) {
        this.connections = connections;
        this.logins = logins;
        this.messages = messages;
    }

    @Subscribe(priority = PRIORITY_EARLY)
    public EventTask onPostLogin(PostLoginEvent event) {
        Player player = event.getPlayer();
        CompletableFuture<Void> flow = logins.processPlayerLogin(player).thenCompose(result -> {
            if (result == null || !player.isActive()) {
                return CompletableFuture.completedFuture(null);
            }
            if (result.getFinalState() == PlayerLoginMiddleware.LoginState.REJECTED) {
                player.disconnect(formatRejectReason(result.getRejectReason()));
                return CompletableFuture.completedFuture(null);
            }
            if (result.getFinalState() == PlayerLoginMiddleware.LoginState.TRANSFERRING) {
                CompletableFuture<Void> transferFuture = connections.awaitTransferCompletion(player);
                return transferFuture != null ? transferFuture : CompletableFuture.completedFuture(null);
            }
            return CompletableFuture.completedFuture(null);
        }).handle((ignored, error) -> null);
        return EventTask.resumeWhenComplete(flow);
    }

    @Subscribe(priority = PRIORITY_EARLY)
    public void onServerPreConnect(ServerPreConnectEvent event) {
        // 仅拦截游戏内转移进行中的子服切换，避免破坏转移流程或触发子服数据竞态；不拦截首次进服
        if (event.getPreviousServer() != null && connections.isTransferInProgress(event.getPlayer().getUniqueId())) {
            event.setResult(ServerPreConnectEvent.ServerResult.denied());
        }
    }

    @Subscribe
    public void onServerConnected(ServerConnectedEvent event) {
        Player player = event.getPlayer();
        String route = connections.findConnectedRoute(player);
        if (route != null) {
            connections.onServerConnected(player.getUniqueId(), route);
        }
        if (event.getPreviousServer().isEmpty() && !connections.isTransferInProgress(player.getUniqueId())) {
            messages.showWelcomeMessageIfNeeded(player);
        }
    }

    @Subscribe(priority = PRIORITY_LAST)
    public void onDisconnect(DisconnectEvent event) {
        Player player = event.getPlayer();
        logins.onPlayerDisconnect(player);
        connections.onPlayerDisconnect(player);
    }

    private static Component formatRejectReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return Component.text("连接被拒绝", NamedTextColor.RED);
        }
        return reason.indexOf('§') >= 0
                ? LegacyComponentSerializer.legacySection().deserialize(reason)
                : Component.text(reason, NamedTextColor.RED);
    }
}
