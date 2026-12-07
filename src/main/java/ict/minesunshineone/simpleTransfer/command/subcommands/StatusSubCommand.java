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
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 状态查看子命令（管理员专用）：一行一项，清晰无杂点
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
                    Messages.pill("总览", "/st status", "查看插件运行总览", Messages.TEXT_SECONDARY),
                    Messages.suggestPill("改离线线路", "/st transfer " + targetInput + " ",
                            "为离线玩家预设下次登录线路", Messages.ACCENT)), null);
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

        String sub = totalOnline + " 人在线"
                + (transferringCount > 0 ? " / 转移中 " + transferringCount : "");
        sendHeader(source, "运行总览", sub);

        Component rulesVal = Component.text(configManager.isRulesEnabled() ? "已启用" : "已暂停",
                        configManager.isRulesEnabled() ? Messages.SUCCESS : Messages.MUTED)
                .append(Component.text(" (" + enabledRules + "/" + rules.size() + " 条)", Messages.TEXT_SECONDARY));
        if (interactive) {
            rulesVal = rulesVal.clickEvent(ClickEvent.runCommand("/st rules"))
                    .hoverEvent(HoverEvent.showText(Component.text("点击查看 /st rules", Messages.ACCENT)));
        }
        sendKeyValue(source, "路由规则", rulesVal);

        sendKeyValue(source, "延迟监控", Component.text(configManager.isPingMonitorEnabled() ? "已启用" : "已暂停",
                        configManager.isPingMonitorEnabled() ? Messages.SUCCESS : Messages.MUTED)
                .append(Component.text(" (阈值 " + configManager.getPingThreshold()
                        + "ms / 间隔 " + configManager.getCheckInterval() + "s)", Messages.TEXT_SECONDARY)));

        Component protectionVal = configManager.isTransferTimeoutProtectionEnabled()
                ? Component.text("兜底 /" + configManager.getFallbackServer(), Messages.TEXT_PRIMARY)
                        .append(Component.text(" (超时 " + configManager.getTransferTimeout() + "ms)", Messages.MUTED))
                : Component.text("已关闭", Messages.MUTED);
        sendKeyValue(source, "超时保护", protectionVal);

        sendKeyValue(source, "协议要求", Component.text(">= " + configManager.getMinProtocolVersion(), Messages.TEXT_PRIMARY)
                .append(Component.text(totalOnline > 0 ? " (兼容 " + supportedCount + "/" + totalOnline + ")" : "", Messages.MUTED))
                .append(Component.text(configManager.isDebugMode() ? " [调试]" : "", Messages.WARNING)));

        String fallback = configManager.isTransferTimeoutProtectionEnabled() ? configManager.getFallbackServer() : null;
        for (Map.Entry<String, ServerInfo> entry : routes.entrySet()) {
            String key = entry.getKey();
            ServerInfo info = entry.getValue();
            int count = routeCounts.getOrDefault(key, 0);

            Component line = Component.text(info.getDisplayName() + " (/" + key + "): ", Messages.MUTED)
                    .append(Component.text(count + " 人", count > 0 ? Messages.TEXT_PRIMARY : Messages.MUTED));
            if (!interactive) {
                line = line.append(Component.text(" (" + info.getHost() + ":" + info.getPort() + ")", Messages.MUTED));
            } else {
                line = line.hoverEvent(HoverEvent.showText(Messages.tooltip(
                        Component.text(info.getDisplayName() + " (/" + key + ")", Messages.TEXT_PRIMARY),
                        !info.getDescription().isBlank() ? Component.text(info.getDescription(), Messages.TEXT_SECONDARY) : null,
                        info.requiresPermission() ? Component.text("权限: " + info.getPermission(), Messages.MUTED) : null,
                        key.equals(fallback) ? Component.text("角色: 兜底安全线路", Messages.WARNING) : null)));
            }
            source.sendMessage(line);
        }
        if (defaultEntryCount > 0) {
            source.sendMessage(Component.text("默认入口: " + defaultEntryCount + " 人", Messages.MUTED));
        }

        Messages.sendActionBar(source, List.of(
                Messages.pill("刷新", "/st status", "刷新总览", Messages.TEXT_SECONDARY),
                Messages.pill("线路", "/st list", "查看可用线路", Messages.TEXT_SECONDARY),
                Messages.pill("规则", "/st rules", "查看路由规则", Messages.TEXT_SECONDARY),
                Messages.pill("重载", "/st reload", "热重载配置与规则", Messages.ACCENT)),
                "玩家: /st status <玩家> | 诊断: /st check <玩家> | 重载: /st reload");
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
        String protoText = proto != null ? proto.getMostRecentSupportedVersion() : "未知";

        sendHeader(source, "玩家状态", username);

        Component currentVal;
        if (connectedInfo != null) {
            currentVal = Component.text(connectedInfo.getDisplayName() + " (/" + connectedRoute + ")", Messages.TEXT_PRIMARY);
            if (isInteractive(source)) {
                currentVal = currentVal.hoverEvent(HoverEvent.showText(Messages.tooltip(
                        Component.text(connectedInfo.getDisplayName() + " (/" + connectedRoute + ")", Messages.TEXT_PRIMARY),
                        !connectedInfo.getDescription().isBlank()
                                ? Component.text(connectedInfo.getDescription(), Messages.TEXT_SECONDARY) : null,
                        virtualHost != null ? Component.text("域名: " + virtualHost, Messages.MUTED) : null)));
            }
        } else {
            currentVal = Component.text("默认入口", Messages.TEXT_SECONDARY);
        }
        sendKeyValue(source, "当前线路", currentVal);

        Component historyVal = historyRoute == null
                ? Component.text("无", Messages.MUTED)
                : historyInfo != null
                        ? Component.text(historyInfo.getDisplayName() + " (/" + historyRoute + ")", Messages.TEXT_SECONDARY)
                        : Component.text("/" + historyRoute + " (已失效)", Messages.DANGER);
        sendKeyValue(source, "历史线路", historyVal);

        Component pingVal = ping < 0
                ? Component.text("测量中...", Messages.MUTED)
                : Component.text(ping + "ms", Messages.pingColor(ping))
                        .append(Component.text(" (" + Messages.pingTier(ping)
                                + (stats != null && stats.sampleCount > 0 ? String.format(" / 均 %.0fms", stats.avgPing) : "") + ")",
                                Messages.MUTED));
        sendKeyValue(source, "实时延迟", pingVal);

        boolean hasLocation = location != null && !location.isBlank();
        sendKeyValue(source, "网络归属", hasLocation ? location : "未解析",
                hasLocation ? Messages.TEXT_SECONDARY : Messages.MUTED);

        Component clientVal = (floodgate
                ? Component.text("Bedrock", Messages.WARNING)
                : supported
                        ? Component.text("可转移", Messages.SUCCESS)
                        : Component.text("不支持", Messages.DANGER))
                .append(Component.text(" (" + protoText + " / 提醒" + (monitorEnabled ? "已开启" : "已关闭")
                        + (inProgress ? " / 转移中" : "") + ")", Messages.MUTED));
        sendKeyValue(source, "客户端态", clientVal);

        Messages.sendActionBar(source, List.of(
                Messages.pill("诊断", "/st check " + username, "模拟路由决策", Messages.TEXT_SECONDARY),
                Messages.pill("延迟", "/st ping " + username, "查看延迟详情", Messages.TEXT_SECONDARY),
                Messages.suggestPill("切线", "/st transfer " + username + " ", "为玩家切换线路", Messages.ACCENT),
                Messages.pill("刷新", "/st status " + username, "刷新玩家状态", Messages.TEXT_SECONDARY)),
                "诊断: /st check " + username + " | 延迟: /st ping " + username + " | 切线: /st transfer " + username + " <线路>");
    }
}
