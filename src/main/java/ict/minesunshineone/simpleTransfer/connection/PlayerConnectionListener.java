package ict.minesunshineone.simpleTransfer.connection;

import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import ict.minesunshineone.simpleTransfer.message.PlayerMessages;
import ict.minesunshineone.simpleTransfer.middleware.PlayerLoginMiddleware;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

public final class PlayerConnectionListener {
    private final ProxyServer proxy;
    private final PlayerConnectionManager connections;
    private final PlayerLoginMiddleware logins;
    private final PlayerMessages messages;

    public PlayerConnectionListener(ProxyServer proxy, PlayerConnectionManager connections,
                                    PlayerLoginMiddleware logins, PlayerMessages messages) {
        this.proxy = proxy;
        this.connections = connections;
        this.logins = logins;
        this.messages = messages;
    }

    @Subscribe
    public EventTask onPostLogin(PostLoginEvent event) {
        Player player = event.getPlayer();
        return EventTask.resumeWhenComplete(logins.processPlayerLogin(player).thenAccept(result -> {
            if (player.isActive() && result.getFinalState() == PlayerLoginMiddleware.LoginState.REJECTED) {
                String reason = result.getRejectReason();
                player.disconnect(Component.text(reason == null ? "连接被拒绝" : reason, NamedTextColor.RED));
            }
        }));
    }

    @Subscribe
    public void onServerConnected(ServerConnectedEvent event) {
        Player player = event.getPlayer();
        String route = connections.findConnectedRoute(player);
        if (route != null) {
            connections.onServerConnected(player.getUniqueId(), route);
        }
        if (event.getPreviousServer().isEmpty()) {
            messages.showWelcomeMessageIfNeeded(player);
        }
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        Player player = event.getPlayer();
        logins.onPlayerDisconnect(player);
        if (proxy.getPlayer(player.getUniqueId()).filter(current -> current != player).isEmpty()) {
            connections.onPlayerDisconnect(player);
        }
    }
}
