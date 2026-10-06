package ict.minesunshineone.simpleTransfer.message;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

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
        if (connections.isFloodgatePlayer(player.getUniqueId()) || !config.isWelcomeMessageEnabled()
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
            Component overview = Component.text("欢迎回来，" + player.getUsername() + " · 当前入口 ", NamedTextColor.WHITE)
                    .append(Component.text(display, Messages.SUCCESS));
            if (location != null) {
                overview = overview.append(Component.text(" · " + location, Messages.MUTED));
            }
            player.sendMessage(Messages.line(overview));
            Messages.send(player, config.isPingMonitorEnabled()
                    ? "延迟提醒：开启 · 阈值 " + config.getPingThreshold() + "ms · 国内普通入口采样"
                    : "全局延迟采样已暂停", Messages.MUTED);
            player.sendMessage(Messages.line(Messages.action("选择线路", "/st list", "查看你有权限使用的线路")
                    .append(Component.text("  "))
                    .append(Messages.action("延迟状态", "/st ping", "查看当前延迟和采样统计"))
                    .append(Component.text("  "))
                    .append(Messages.action("关闭提醒", "/st disable", "关闭个人延迟提醒和欢迎提示"))));
        }).delay(450, TimeUnit.MILLISECONDS).schedule();
    }
}
