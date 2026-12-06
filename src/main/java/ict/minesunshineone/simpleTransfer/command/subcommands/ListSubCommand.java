package ict.minesunshineone.simpleTransfer.command.subcommands;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import ict.minesunshineone.simpleTransfer.command.AbstractSubCommand;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.message.Messages;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.TextDecoration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 列表子命令
 * 保持配置顺序显示所有有权限访问的服务器线路，支持一键点击切换与悬浮详情
 */
public class ListSubCommand extends AbstractSubCommand {

    private final ProxyServer server;

    public ListSubCommand(ConfigManager configManager, PlayerConnectionManager connectionManager) {
        this(configManager, connectionManager, null);
    }

    public ListSubCommand(ConfigManager configManager, PlayerConnectionManager connectionManager, ProxyServer server) {
        super(configManager, connectionManager);
        this.server = server;
    }

    @Override
    public String getName() {
        return "list";
    }

    @Override
    public String getDescription() {
        return "查看所有可用线路";
    }

    @Override
    public void execute(CommandSource source, String[] args) {
        boolean admin = isAdmin(source);
        boolean interactive = isInteractive(source);
        Map<String, ServerInfo> allServers = configManager.getTransferServers();
        if (allServers == null) {
            allServers = Map.of();
        }

        // 使用 LinkedHashMap 严格保留 config.conf 中的定义顺序
        Map<String, ServerInfo> visibleServers = new LinkedHashMap<>();
        for (Map.Entry<String, ServerInfo> entry : allServers.entrySet()) {
            ServerInfo info = entry.getValue();
            if (info == null) {
                continue;
            }
            if (source instanceof Player player && info.requiresPermission()
                    && !player.hasPermission(info.getPermission())) {
                continue;
            }
            visibleServers.put(entry.getKey(), info);
        }

        sendEmpty(source);
        sendHeader(source, "可用优化线路", "共 " + visibleServers.size() + " 条");

        if (allServers.isEmpty()) {
            sendError(source, "当前未配置任何可用线路");
            sendEmpty(source);
            return;
        }
        if (visibleServers.isEmpty()) {
            sendWarn(source, "您当前没有权限访问任何优化线路，请联系管理员");
            sendEmpty(source);
            return;
        }

        String currentRoute = null;
        if (source instanceof Player player) {
            currentRoute = connectionManager.getCurrentRoute(player.getUniqueId());
            if (currentRoute == null) {
                currentRoute = connectionManager.findConnectedRoute(player);
            }
            long ping = player.getPing();
            ServerInfo currentInfo = currentRoute != null ? allServers.get(currentRoute) : null;
            String currentDisplay = currentInfo != null ? currentInfo.getDisplayName() : "默认入口";

            source.sendMessage(Component.text()
                    .append(Component.text(" ▸ ", Messages.ACCENT))
                    .append(Component.text("当前入口 ", Messages.MUTED))
                    .append(Messages.badge(currentDisplay, currentInfo != null ? Messages.SUCCESS : Messages.INFO))
                    .append(Component.text("  延迟 ", Messages.MUTED))
                    .append(Messages.signalBar(ping))
                    .append(Component.text(" " + Messages.formatPing(ping), Messages.pingColor(ping)))
                    .build());
        }

        String fallbackRoute = configManager.isTransferTimeoutProtectionEnabled()
                ? configManager.getFallbackServer()
                : null;

        for (Map.Entry<String, ServerInfo> entry : visibleServers.entrySet()) {
            String route = entry.getKey();
            ServerInfo info = entry.getValue();
            boolean isCurrent = route.equals(currentRoute);
            boolean isFallback = route.equals(fallbackRoute);
            int routePlayers = countPlayersOnRoute(server, route);
            showServerEntry(source, route, info, isCurrent, isFallback, routePlayers, admin, interactive);
        }

        sendDivider(source);

        List<Component> actions = new ArrayList<>();
        actions.add(Messages.pill("刷新列表", "/st list",
                Messages.tooltip(
                        Component.text("重新拉取线路列表与当前状态", Messages.TEXT_PRIMARY),
                        Component.text("点击执行 /st list", Messages.ACCENT)),
                Messages.ACCENT));
        actions.add(Messages.pill("延迟状态", "/st ping",
                Messages.tooltip(
                        Component.text("查看实时延迟与采样统计", Messages.TEXT_PRIMARY),
                        Component.text("点击执行 /st ping", Messages.ACCENT)),
                Messages.SUCCESS));
        if (admin) {
            actions.add(Messages.pill("插件总览", "/st status",
                    Messages.tooltip(
                            Component.text("查看插件运行状态仪表盘", Messages.TEXT_PRIMARY),
                            Component.text("点击执行 /st status", Messages.ACCENT)),
                    Messages.INFO));
            actions.add(Messages.pill("路由规则", "/st rules",
                    Messages.tooltip(
                            Component.text("查看路由规则列表", Messages.TEXT_PRIMARY),
                            Component.text("点击执行 /st rules", Messages.ACCENT)),
                    Messages.WARNING));
        }

        Messages.sendActionBar(source, actions,
                admin ? "手动转移玩家: /st transfer <玩家> <线路> · 诊断: /st check <玩家>"
                        : "直接输入 /<线路名> 即可切换到对应优化线路");
        sendEmpty(source);
    }

    private void showServerEntry(CommandSource source, String route, ServerInfo info,
                                 boolean isCurrent, boolean isFallback,
                                 int playerCount, boolean admin, boolean interactive) {
        String code = route.toUpperCase(Locale.ROOT);
        String displayName = info.getDisplayName() != null ? info.getDisplayName() : route;
        String description = info.getDescription() != null ? info.getDescription() : "";

        TextComponent.Builder row = Component.text()
                .append(Component.text(isCurrent ? "  ● " : "  ◆ ",
                        isCurrent ? Messages.SUCCESS : Messages.ACCENT))
                .append(Component.text(displayName, Messages.TEXT_PRIMARY, TextDecoration.BOLD))
                .append(Component.text(" /" + route, isCurrent ? Messages.SUCCESS : Messages.INFO));

        if (!description.isBlank() && !description.equals(displayName)) {
            row.append(Component.text(" · " + description, Messages.TEXT_SECONDARY));
        }

        if (isCurrent) {
            row.append(Component.text(" ")).append(Messages.badge("当前", Messages.SUCCESS));
        }
        if (admin && isFallback) {
            row.append(Component.text(" ")).append(Messages.badge("兜底", Messages.WARNING));
        }
        if (admin && info.requiresPermission()) {
            row.append(Component.text(" ")).append(Messages.badge("权限", Messages.BRAND_SECONDARY));
        }
        if (server != null && (playerCount > 0 || admin)) {
            row.append(Component.text(" " + playerCount + "人", Messages.MUTED));
        }

        // 控制台无悬浮能力：直接内联显示地址和权限节点
        if (!interactive) {
            row.append(Component.text("  (" + info.getHost() + ":" + info.getPort() + ")", Messages.MUTED));
            if (info.requiresPermission()) {
                row.append(Component.text(" [" + info.getPermission() + "]", Messages.BRAND_SECONDARY));
            }
            source.sendMessage(row.build());
            return;
        }

        List<Component> hoverLines = new ArrayList<>();
        hoverLines.add(Component.text(displayName + " [" + code + "]", Messages.ACCENT, TextDecoration.BOLD));
        if (!description.isBlank()) {
            hoverLines.add(Component.text(description, Messages.TEXT_SECONDARY));
        }
        hoverLines.add(Component.text("命令: ", Messages.MUTED).append(Component.text("/" + route, Messages.INFO)));
        if (admin) {
            hoverLines.add(Component.text("地址: ", Messages.MUTED)
                    .append(Component.text(info.getHost() + ":" + info.getPort(), Messages.TEXT_PRIMARY)));
            hoverLines.add(Component.text("权限: ", Messages.MUTED)
                    .append(Component.text(info.requiresPermission() ? info.getPermission() : "所有人可用",
                            info.requiresPermission() ? Messages.BRAND_SECONDARY : Messages.SUCCESS)));
            if (isFallback) {
                hoverLines.add(Component.text("角色: 兜底安全线路", Messages.WARNING));
            }
        }
        if (server != null) {
            hoverLines.add(Component.text("当前在线: ", Messages.MUTED)
                    .append(Component.text(playerCount + " 名玩家", Messages.TEXT_PRIMARY)));
        }
        hoverLines.add(isCurrent
                ? Component.text("✓ 您当前已连接此线路", Messages.SUCCESS)
                : Component.text("▸ 点击立即切换到此线路", Messages.ACCENT));

        Component hover = Messages.tooltip(hoverLines);

        if (!isCurrent) {
            row.append(Component.text("  "))
                    .append(Messages.badge("切换", Messages.ACCENT));
        }

        Component line = row.build().hoverEvent(HoverEvent.showText(hover));
        if (!isCurrent) {
            line = line.clickEvent(ClickEvent.runCommand("/" + route));
        }
        source.sendMessage(line);
    }
}
