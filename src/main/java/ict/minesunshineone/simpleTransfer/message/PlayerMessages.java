package ict.minesunshineone.simpleTransfer.message;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.HoverEvent;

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

            Component routeBadge = Messages.badge(display, Messages.SUCCESS);
            if (info != null) {
                routeBadge = routeBadge.hoverEvent(HoverEvent.showText(Messages.tooltip(
                        Component.text(info.getDisplayName() + " (" + route + ")", Messages.ACCENT),
                        Component.text(info.getDescription(), Messages.TEXT_SECONDARY),
                        Component.text("地址: " + info.getHost() + ":" + info.getPort(), Messages.MUTED))));
            }

            TextComponent.Builder overview = Component.text()
                    .append(Component.text("欢迎回来，", Messages.TEXT_SECONDARY))
                    .append(Component.text(player.getUsername(), Messages.TEXT_PRIMARY))
                    .append(Component.text(" · 当前入口 ", Messages.MUTED))
                    .append(routeBadge);
            if (location != null && !location.isBlank()) {
                overview.append(Component.text(" · " + location, Messages.MUTED));
            }
            player.sendMessage(Messages.line(overview.build()));

            Messages.send(player, config.isPingMonitorEnabled()
                    ? "延迟守护已开启 · 告警阈值 " + config.getPingThreshold() + "ms · 卡顿时可随时游戏内切线"
                    : "全局延迟采样已暂停 · 仍可随时使用 /st switch 或 /st list 切换线路",
                    Messages.MUTED);

            player.sendMessage(Messages.line(
                    Messages.pill("切换线路", "/st list", "浏览并一键切换可用优化线路", Messages.ACCENT)
                            .append(Component.text("  "))
                            .append(Messages.pill("延迟状态", "/st ping", "查看实时延迟与采样统计", Messages.SUCCESS))
                            .append(Component.text("  "))
                            .append(Messages.pill("关闭提醒", "/st disable", "关闭个人延迟提醒和欢迎提示", Messages.MUTED))));
        }).delay(450, TimeUnit.MILLISECONDS).schedule();
    }
}
