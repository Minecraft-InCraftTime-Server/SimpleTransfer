package ict.minesunshineone.simpleTransfer.command.subcommands;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import ict.minesunshineone.simpleTransfer.SimpleTransfer;
import ict.minesunshineone.simpleTransfer.command.AbstractSubCommand;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.config.TransferRule;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerLatencyMonitor;
import ict.minesunshineone.simpleTransfer.message.Messages;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 状态查看子命令（管理员专用）
 * - /st status        -> 插件运行总览仪表盘
 * - /st status <玩家> -> 指定玩家的详细连接与线路状态
 */
public class StatusSubCommand extends AbstractSubCommand {

    private final ProxyServer server;
    private final SimpleTransfer plugin;

    public StatusSubCommand(ConfigManager configManager, PlayerConnectionManager connectionManager, ProxyServer server) {
        this(configManager, connectionManager, server, null);
    }

    public StatusSubCommand(ConfigManager configManager, PlayerConnectionManager connectionManager,
                            ProxyServer server, SimpleTransfer plugin) {
        super(configManager, connectionManager);
        this.server = server;
        this.plugin = plugin;
    }

    @Override
    public String getName() {
        return "status";
    }

    @Override
    public String getDescription() {
        return "查看插件运行总览或玩家状态";
    }

    @Override
    public String getUsage() {
        return "/st status [玩家]";
    }

    @Override
    public boolean isAdminOnly() {
        return true;
    }

    @Override
    public List<String> suggest(CommandSource source, String[] args) {
        return (args.length <= 1 && isAdmin(source))
                ? suggestPlayers(server, args.length == 1 ? args[0] : "")
                : List.of();
    }

    @Override
    public void execute(CommandSource source, String[] args) {
        if (!hasPermission(source)) {
            sendNoPermission(source);
            return;
        }
        if (args.length > 1) {
            Messages.sendUsageError(source, "参数过多", getUsage(), "/st status ");
            return;
        }
        if (args.length == 0) {
            renderPluginDashboard(source);
            return;
        }

        String targetInput = args[0];
        Player targetPlayer = findOnlinePlayer(server, targetInput);
        if (targetPlayer == null) {
            sendError(source, "玩家 " + targetInput + " 不在线或不存在");
            Messages.sendActionBar(source, List.of(
                    Messages.pill("插件总览", "/st status", "查看插件运行状态总览", Messages.ACCENT),
                    Messages.suggestPill("修改离线线路", "/st transfer " + targetInput + " ",
                            "为离线玩家预设下次登录线路", Messages.WARNING)), null);
            return;
        }

        runAsync(server, plugin, () -> renderPlayerStatus(source, targetPlayer));
    }

    private void renderPluginDashboard(CommandSource source) {
        boolean interactive = isInteractive(source);
        Map<String, ServerInfo> routes = getServers();
        List<TransferRule> rules = getRules();
        long enabledRules = rules.stream().filter(TransferRule::isEnabled).count();

        Collection<Player> onlinePlayers = server != null && server.getAllPlayers() != null
                ? server.getAllPlayers() : List.of();
        int totalOnline = onlinePlayers.size();

        Map<String, Integer> routeCounts = new LinkedHashMap<>();
        routes.keySet().forEach(k -> routeCounts.put(k, 0));
        int defaultEntryCount = 0;
        int transferringCount = 0;
        int supportedCount = 0;

        for (Player player : onlinePlayers) {
            String connected = connectionManager.findConnectedRoute(player);
            if (connected != null && routeCounts.containsKey(connected)) {
                routeCounts.merge(connected, 1, Integer::sum);
            } else {
                defaultEntryCount++;
            }
            if (connectionManager.isTransferInProgress(player.getUniqueId())) {
                transferringCount++;
            }
            if (connectionManager.isPlayerVersionSupported(player)) {
                supportedCount++;
            }
        }

        sendEmpty(source);
        sendHeader(source, "运行总览", totalOnline + " 人在线");

        sendSection(source, "核心引擎");

        Component rulesVal = Component.text()
                .append(Messages.statusDot(configManager.isRulesEnabled(), "已启用", "已暂停"))
                .append(Component.text("  " + enabledRules + "/" + rules.size() + " 条规则生效", Messages.TEXT_SECONDARY))
                .build();
        if (interactive) {
            rulesVal = rulesVal.clickEvent(ClickEvent.runCommand("/st rules"))
                    .hoverEvent(HoverEvent.showText(Messages.tooltip(
                            Component.text("点击查看路由规则列表", Messages.TEXT_PRIMARY),
                            Component.text("/st rules", Messages.ACCENT))));
        }
        sendKeyValue(source, "路由规则", rulesVal);

        sendKeyValue(source, "延迟监控", Component.text()
                .append(Messages.statusDot(configManager.isPingMonitorEnabled(), "已启用", "已暂停"))
                .append(Component.text("  阈值 " + configManager.getPingThreshold()
                        + "ms · 间隔 " + configManager.getCheckInterval() + "s", Messages.TEXT_SECONDARY))
                .build());

        Component protectionVal = configManager.isTransferTimeoutProtectionEnabled()
                ? Component.text()
                        .append(Messages.statusDot(true, "已启用", ""))
                        .append(Component.text("  兜底 ", Messages.MUTED))
                        .append(Component.text(String.valueOf(configManager.getFallbackServer()), Messages.INFO))
                        .append(Component.text(" · " + configManager.getTransferTimeout()
                                + "ms / " + configManager.getFailureMemoryDuration() + "s", Messages.MUTED))
                        .build()
                : Messages.statusDot(false, "", "已关闭");
        sendKeyValue(source, "超时保护", protectionVal);

        sendKeyValue(source, "运行参数", Component.text()
                .append(Component.text("协议 ≥ " + configManager.getMinProtocolVersion(), Messages.TEXT_SECONDARY))
                .append(Component.text(" · 欢迎 ", Messages.MUTED))
                .append(Component.text(configManager.isWelcomeMessageEnabled() ? "开" : "关",
                        configManager.isWelcomeMessageEnabled() ? Messages.SUCCESS : Messages.MUTED))
                .append(Component.text(" · 调试 ", Messages.MUTED))
                .append(Component.text(configManager.isDebugMode() ? "开" : "关",
                        configManager.isDebugMode() ? Messages.WARNING : Messages.MUTED))
                .build());

        String routeMeta = routes.size() + " 条线路"
                + (totalOnline > 0 ? " · 兼容 " + supportedCount + "/" + totalOnline : "")
                + (transferringCount > 0 ? " · 转移中 " + transferringCount : "");
        sendSection(source, "线路分布", routeMeta);

        String fallback = configManager.isTransferTimeoutProtectionEnabled() ? configManager.getFallbackServer() : null;
        for (Map.Entry<String, ServerInfo> entry : routes.entrySet()) {
            String key = entry.getKey();
            ServerInfo info = entry.getValue();
            int count = routeCounts.getOrDefault(key, 0);

            TextComponent.Builder line = Component.text()
                    .append(Component.text("   ◆ ", count > 0 ? Messages.SUCCESS : Messages.ACCENT))
                    .append(Component.text(info.getDisplayName(), Messages.TEXT_PRIMARY))
                    .append(Component.text(" /" + key, Messages.INFO))
                    .append(Component.text("  " + count + "人", count > 0 ? Messages.SUCCESS : Messages.MUTED));
            if (key.equals(fallback)) {
                line.append(Component.text(" ")).append(Messages.badge("兜底", Messages.WARNING));
            }
            if (info.requiresPermission()) {
                line.append(Component.text(" ")).append(Messages.badge("权限", Messages.BRAND_SECONDARY));
            }
            if (!interactive) {
                line.append(Component.text("  (" + info.getHost() + ":" + info.getPort() + ")", Messages.MUTED));
            }

            Component row = line.build();
            if (interactive) {
                row = row.hoverEvent(HoverEvent.showText(Messages.tooltip(
                        Component.text(info.getDisplayName() + " [" + key.toUpperCase(Locale.ROOT) + "]", Messages.ACCENT),
                        Component.text(info.getDescription(), Messages.TEXT_SECONDARY),
                        Component.text("地址: " + info.getHost() + ":" + info.getPort(), Messages.MUTED),
                        Component.text("权限: " + (info.requiresPermission() ? info.getPermission() : "所有人可用"),
                                Messages.INFO),
                        Component.text("在线人数: " + count, Messages.SUCCESS))));
            }
            source.sendMessage(row);
        }

        if (defaultEntryCount > 0) {
            source.sendMessage(Component.text("   ○ 默认入口  " + defaultEntryCount + "人", Messages.MUTED));
        }

        sendDivider(source);
        Messages.sendActionBar(source, List.of(
                Messages.pill("刷新", "/st status", "刷新插件运行总览", Messages.ACCENT),
                Messages.pill("线路列表", "/st list", "查看全部优化线路", Messages.SUCCESS),
                Messages.pill("路由规则", "/st rules", "查看与核对路由规则", Messages.WARNING),
                Messages.pill("热重载", "/st reload", "热重载配置、规则与命令", Messages.INFO),
                Messages.suggestPill("查玩家", "/st status ", "查看指定在线玩家状态", Messages.MUTED)),
                "查看单人状态: /st status <玩家> · 路由诊断: /st check <玩家> · 热重载: /st reload");
        sendEmpty(source);
    }

    private void renderPlayerStatus(CommandSource source, Player target) {
        UUID uuid = target.getUniqueId();
        String username = target.getUsername();
        long ping = target.getPing();
        Map<String, ServerInfo> allServers = getServers();

        String connectedRoute = connectionManager.findConnectedRoute(target);
        String historyRoute = connectionManager.getHistoryRoute(uuid);
        ServerInfo connectedInfo = connectedRoute != null ? allServers.get(connectedRoute) : null;
        ServerInfo historyInfo = historyRoute != null ? allServers.get(historyRoute) : null;
        String location = connectionManager.getPlayerLocation(uuid);
        boolean monitorEnabled = connectionManager.isPingMonitorEnabled(uuid);
        boolean floodgate = connectionManager.isFloodgatePlayer(uuid);
        boolean supported = connectionManager.isPlayerVersionSupported(target);
        boolean inProgress = connectionManager.isTransferInProgress(uuid);
        PlayerLatencyMonitor.LatencyStatistics stats = connectionManager.getLatencyStatistics(uuid);

        String virtualHost = target.getVirtualHost()
                .map(addr -> addr.getHostString() + ":" + addr.getPort())
                .orElse(null);
        ProtocolVersion proto = target.getProtocolVersion();
        String protoText = proto != null ? proto.getMostRecentSupportedVersion() + " (#" + proto.getProtocol() + ")" : "未知";

        sendEmpty(source);
        sendHeader(source, "玩家状态", username);

        sendKeyValue(source, "实时延迟", Component.text()
                .append(Messages.signalBar(ping))
                .append(Component.text(" " + Messages.formatPing(ping) + " ", Messages.pingColor(ping)))
                .append(Messages.badge(Messages.pingTier(ping), Messages.pingColor(ping)))
                .build());

        Component currentVal;
        if (connectedInfo != null) {
            currentVal = Component.text()
                    .append(Messages.badge(connectedInfo.getDisplayName(), Messages.SUCCESS))
                    .append(Component.text(" /" + connectedRoute, Messages.INFO))
                    .build();
            if (isInteractive(source)) {
                currentVal = currentVal.hoverEvent(HoverEvent.showText(Messages.tooltip(
                        Component.text(connectedInfo.getDisplayName() + " (" + connectedRoute + ")", Messages.ACCENT),
                        Component.text("地址: " + connectedInfo.getHost() + ":" + connectedInfo.getPort(), Messages.MUTED),
                        virtualHost != null ? Component.text("握手域名: " + virtualHost, Messages.TEXT_SECONDARY) : null)));
            }
        } else {
            currentVal = Component.text("默认入口" + (virtualHost != null ? " (" + virtualHost + ")" : ""),
                    Messages.TEXT_SECONDARY);
        }
        sendKeyValue(source, "当前线路", currentVal);

        Component historyVal = historyRoute == null
                ? Component.text("无记录", Messages.MUTED)
                : historyInfo != null
                        ? Component.text(historyInfo.getDisplayName(), Messages.TEXT_PRIMARY)
                                .append(Component.text(" (/" + historyRoute + ")", Messages.INFO))
                        : Component.text(historyRoute + " ", Messages.WARNING)
                                .append(Messages.badge("线路已失效", Messages.DANGER));
        sendKeyValue(source, "历史线路", historyVal);

        boolean hasLocation = location != null && !location.isBlank();
        sendKeyValue(source, "归属位置", hasLocation ? location : "未解析 / 本地地址",
                hasLocation ? Messages.TEXT_PRIMARY : Messages.MUTED);

        TextComponent.Builder clientBuilder = Component.text();
        if (floodgate) {
            clientBuilder.append(Messages.badge("Bedrock / Floodgate", Messages.WARNING));
        } else if (supported) {
            clientBuilder.append(Messages.statusDot(true, "支持转移", ""));
        } else {
            clientBuilder.append(Messages.statusDot(false, "", "版本不支持"));
        }
        clientBuilder.append(Component.text("  " + protoText, Messages.MUTED));
        if (inProgress) {
            clientBuilder.append(Component.text(" ")).append(Messages.badge("转移中", Messages.WARNING));
        }
        sendKeyValue(source, "客户端态", clientBuilder.build());

        TextComponent.Builder monitorBuilder = Component.text()
                .append(Messages.statusDot(monitorEnabled, "监控开启", "监控关闭"));
        if (stats != null && stats.sampleCount > 0) {
            monitorBuilder.append(Component.text(" · 均值 ", Messages.MUTED))
                    .append(Component.text(String.format("%.1fms", stats.avgPing),
                            Messages.pingColor(Math.round(stats.avgPing))))
                    .append(Component.text(" (P95 " + stats.p95 + "ms · " + stats.sampleCount + "样本)", Messages.MUTED));
        }
        sendKeyValue(source, "延迟采样", monitorBuilder.build());

        sendDivider(source);
        Messages.sendActionBar(source, List.of(
                Messages.pill("路由诊断", "/st check " + username, "模拟 " + username + " 的登录路由决策", Messages.WARNING),
                Messages.pill("延迟详情", "/st ping " + username, "查看 " + username + " 的完整延迟统计", Messages.INFO),
                Messages.suggestPill("强制切线", "/st transfer " + username + " ", "为 " + username + " 切换线路", Messages.SUCCESS),
                Messages.pill("刷新", "/st status " + username, "刷新 " + username + " 的状态", Messages.ACCENT)),
                "诊断: /st check " + username + " · 延迟: /st ping " + username + " · 切线: /st transfer " + username + " <线路>");
        sendEmpty(source);
    }
}
