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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 线路列表子命令
 * 保留配置顺序显示所有有权限访问的线路，支持在游戏内点击任意线路一键切换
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
        Map<String, ServerInfo> allServers = getServers();

        // 使用 LinkedHashMap 严格保留 config.conf 中的顺序
        Map<String, ServerInfo> visibleServers = new LinkedHashMap<>();
        allServers.forEach((key, info) -> {
            if (canUseRoute(source, info)) {
                visibleServers.put(key, info);
            }
        });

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
            currentRoute = resolveCurrentRoute(player);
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

        Map<String, Integer> counts = new HashMap<>();
        if (server != null) {
            for (Player online : server.getAllPlayers()) {
                String route = connectionManager.findConnectedRoute(online);
                if (route != null) {
                    counts.merge(route, 1, Integer::sum);
                }
            }
        }
        for (Map.Entry<String, ServerInfo> entry : visibleServers.entrySet()) {
            String route = entry.getKey();
            ServerInfo info = entry.getValue();
            showServerEntry(source, route, info, route.equals(currentRoute),
                    route.equals(fallbackRoute), counts.getOrDefault(route, 0), admin, interactive);
        }

        sendDivider(source);

        List<Component> actions = new ArrayList<>();
        actions.add(Messages.pill("刷新列表", "/st list", "重新拉取线路列表与当前状态", Messages.ACCENT));
        actions.add(Messages.pill("延迟状态", "/st ping", "查看实时延迟与采样统计", Messages.SUCCESS));
        if (admin) {
            actions.add(Messages.pill("插件总览", "/st status", "查看插件运行状态仪表盘", Messages.INFO));
            actions.add(Messages.pill("路由规则", "/st rules", "查看路由规则列表", Messages.WARNING));
        }

        Messages.sendActionBar(source, actions,
                admin ? "手动转移玩家: /st transfer <玩家> <线路> · 诊断: /st check <玩家>"
                        : "使用 /st switch <线路> 或 /<线路> 可直接切换");
        sendEmpty(source);
    }

    private void showServerEntry(CommandSource source, String route, ServerInfo info,
                                 boolean isCurrent, boolean isFallback,
                                 int playerCount, boolean admin, boolean interactive) {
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

        if (!interactive) {
            row.append(Component.text("  (" + info.getHost() + ":" + info.getPort() + ")", Messages.MUTED));
            if (info.requiresPermission()) {
                row.append(Component.text(" [" + info.getPermission() + "]", Messages.BRAND_SECONDARY));
            }
            source.sendMessage(row.build());
            return;
        }

        List<Component> hoverLines = new ArrayList<>();
        hoverLines.add(Component.text(displayName + " [" + route.toUpperCase(Locale.ROOT) + "]",
                Messages.ACCENT, TextDecoration.BOLD));
        if (!description.isBlank()) {
            hoverLines.add(Component.text(description, Messages.TEXT_SECONDARY));
        }
        hoverLines.add(Component.text("命令: ", Messages.MUTED)
                .append(Component.text("/st switch " + route + "  (或 /" + route + ")", Messages.INFO)));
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
                : Component.text("▸ 点击立即在游戏内切换到此线路", Messages.ACCENT));

        if (!isCurrent) {
            row.append(Component.text("  ")).append(Messages.badge("切换", Messages.ACCENT));
        }

        // 通过 /st switch <route> 执行切换，即使顶级 /<route> 被其他插件占用仍可稳定切换
        Component line = row.build().hoverEvent(HoverEvent.showText(Messages.tooltip(hoverLines)));
        if (!isCurrent) {
            line = line.clickEvent(ClickEvent.runCommand("/st switch " + route));
        }
        source.sendMessage(line);
    }
}
