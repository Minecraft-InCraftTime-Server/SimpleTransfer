package ict.minesunshineone.simpleTransfer.message;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.HoverEvent;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class PlayerMessages {
    private final Object plugin;
    private final ProxyServer proxy;
    private final ConfigManager config;
    private final PlayerConnectionManager connections;

    public PlayerMessages(Object plugin, ProxyServer proxy, ConfigManager config, PlayerConnectionManager connections) {
        this.plugin = plugin;
        this.proxy = proxy;
        this.config = config;
        this.connections = connections;
    }

    public void showWelcomeMessageIfNeeded(Player player) {
        if (connections.isFloodgatePlayer(player.getUniqueId())
                || !config.isWelcomeMessageEnabled()
                || !connections.isPingMonitorEnabled(player.getUniqueId())) {
            return;
        }
        proxy.getScheduler().buildTask(plugin, () -> {
            if (!player.isActive() || !config.isWelcomeMessageEnabled()
                    || !connections.isPingMonitorEnabled(player.getUniqueId())) {
                return;
            }
            String route = connections.findConnectedRoute(player);
            ServerInfo info = route == null ? null : config.getTransferServers().get(route);
            String display = info == null ? "默认入口" : info.getDisplayName();
            String location = connections.getPlayerLocation(player.getUniqueId());
            long ping = player.getPing();

            InetSocketAddress remoteAddress = player.getRemoteAddress();
            String ip = (remoteAddress != null && remoteAddress.getAddress() != null)
                    ? remoteAddress.getAddress().getHostAddress() : null;

            player.sendMessage(Messages.header("欢迎 " + player.getUsername()));

            Component routeVal = info != null
                    ? Component.text(display + " (/" + route + ")", Messages.TEXT_PRIMARY)
                            .hoverEvent(HoverEvent.showText(Messages.tooltip(
                                    Component.text(info.getDisplayName() + " (/" + route + ")", Messages.TEXT_PRIMARY),
                                    Component.text(info.getDescription(), Messages.TEXT_SECONDARY),
                                    Component.text("地址: " + info.getHost() + ":" + info.getPort(), Messages.MUTED))))
                    : Component.text(display, Messages.TEXT_SECONDARY);
            player.sendMessage(Messages.kv("当前线路", routeVal));

            Component pingVal = ping < 0
                    ? Component.text("测量中...", Messages.MUTED)
                    : Component.text(ping + "ms", Messages.pingColor(ping))
                            .append(Component.text(" (" + Messages.pingTier(ping) + ")", Messages.MUTED));
            player.sendMessage(Messages.kv("当前延迟", pingVal));

            if (ip != null || (location != null && !location.isBlank())) {
                StringBuilder ipText = new StringBuilder();
                if (ip != null) {
                    ipText.append(ip);
                }
                if (location != null && !location.isBlank()) {
                    if (!ipText.isEmpty()) {
                        ipText.append(" (").append(location).append(")");
                    } else {
                        ipText.append(location);
                    }
                }
                player.sendMessage(Messages.kv("当前 IP", ipText.toString(), Messages.TEXT_SECONDARY));
            }

            Messages.sendActionBar(player, List.of(
                    Messages.pill("切换线路", "/st list", "查看并切换可用线路", Messages.ACCENT),
                    Messages.pill("查看延迟", "/st ping", "查看实时延迟与统计", Messages.TEXT_SECONDARY),
                    Messages.pill("关闭提醒", "/st disable", "关闭延迟与欢迎提醒", Messages.MUTED)), null);
        }).delay(450, TimeUnit.MILLISECONDS).schedule();
    }
}
