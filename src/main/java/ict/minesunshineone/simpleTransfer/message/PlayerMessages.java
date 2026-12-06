package ict.minesunshineone.simpleTransfer.message;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.HoverEvent;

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
        if (player == null || connections.isFloodgatePlayer(player.getUniqueId())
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

            if (config.isPingMonitorEnabled()) {
                Messages.send(player,
                        "延迟守护已开启 · 告警阈值 " + config.getPingThreshold() + "ms · 卡顿时可一键切换线路",
                        Messages.MUTED);
            } else {
                Messages.send(player, "全局延迟采样已暂停 · 仍可随时手动切换线路", Messages.MUTED);
            }

            List<Component> actions = List.of(
                    Messages.pill("切换线路", "/st list",
                            Messages.tooltip(
                                    Component.text("浏览可用优化线路", Messages.TEXT_PRIMARY),
                                    Component.text("点击执行 /st list", Messages.ACCENT)),
                            Messages.ACCENT),
                    Messages.pill("延迟状态", "/st ping",
                            Messages.tooltip(
                                    Component.text("查看实时延迟与采样统计", Messages.TEXT_PRIMARY),
                                    Component.text("点击执行 /st ping", Messages.ACCENT)),
                            Messages.SUCCESS),
                    Messages.pill("关闭提醒", "/st disable",
                            Messages.tooltip(
                                    Component.text("关闭个人延迟警告与登录欢迎提示", Messages.TEXT_PRIMARY),
                                    Component.text("随时可通过 /st enable 重新开启", Messages.MUTED)),
                            Messages.MUTED));
            player.sendMessage(Messages.line(
                    actions.get(0)
                            .append(Component.text("  "))
                            .append(actions.get(1))
                            .append(Component.text("  "))
                            .append(actions.get(2))));
        }).delay(450, TimeUnit.MILLISECONDS).schedule();
    }
}
