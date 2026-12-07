package ict.minesunshineone.simpleTransfer.command.subcommands;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import ict.minesunshineone.simpleTransfer.command.AbstractSubCommand;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerLatencyMonitor;
import ict.minesunshineone.simpleTransfer.message.Messages;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.TextColor;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 延迟查看子命令：一行一项，清晰无杂点
 */
public class PingSubCommand extends AbstractSubCommand {

    private final ProxyServer server;

    public PingSubCommand(ConfigManager configManager, PlayerConnectionManager connectionManager) {
        this(configManager, connectionManager, null);
    }

    public PingSubCommand(ConfigManager configManager, PlayerConnectionManager connectionManager, ProxyServer server) {
        super(configManager, connectionManager);
        this.server = server;
    }

    @Override
    public String getName() {
        return "ping";
    }

    @Override
    public String getDescription() {
        return "查看当前延迟状态与统计";
    }

    @Override
    public String getUsage() {
        return "/st ping [玩家]";
    }

    @Override
    public List<String> suggest(CommandSource source, String[] args) {
        if (args.length <= 1 && isAdmin(source)) {
            return suggestPlayers(server, args.length == 1 ? args[0] : "");
        }
        return List.of();
    }

    @Override
    public void execute(CommandSource source, String[] args) {
        if (args.length > 1) {
            Messages.sendUsageError(source, "参数过多", getUsage(), "/st ping ");
            return;
        }

        if (args.length == 1) {
            if (!isAdmin(source)) {
                sendNoPermission(source);
                return;
            }
            Player target = findOnlinePlayer(server, args[0]);
            if (target == null) {
                sendError(source, "玩家 " + args[0] + " 不在线或不存在");
                return;
            }
            renderPlayerPingCard(source, target, source == target);
            return;
        }

        if (source instanceof Player player) {
            renderPlayerPingCard(source, player, true);
            return;
        }

        if (server != null && isAdmin(source)) {
            renderProxyLatencyOverview(source);
            return;
        }

        sendError(source, "此命令只能由玩家执行！");
    }

    private void renderPlayerPingCard(CommandSource source, Player target, boolean self) {
        long ping = target.getPing();
        int threshold = configManager.getPingThreshold();
        boolean measuring = ping < 0;
        boolean isHighPing = !measuring && ping >= threshold;

        Map<String, ServerInfo> servers = getServers();
        String route = resolveCurrentRoute(target);
        ServerInfo routeInfo = route != null ? servers.get(route) : null;
        String routeDisplay = routeInfo != null ? routeInfo.getDisplayName() + " /" + route : "默认入口";
        boolean personalMonitorOn = connectionManager.isPingMonitorEnabled(target.getUniqueId());

        sendHeader(source, self ? "延迟状态" : "延迟状态 - " + target.getUsername(), routeDisplay);

        Component realtimeVal = measuring
                ? Component.text("测量中...", Messages.MUTED)
                : Component.text(ping + "ms", Messages.pingColor(ping))
                        .append(Component.text(" (" + Messages.pingTier(ping) + ")", Messages.MUTED));
        if (isInteractive(source)) {
            realtimeVal = realtimeVal.hoverEvent(HoverEvent.showText(Messages.tooltip(
                    Component.text("<50ms 极佳 / <120ms 良好 / >=120ms 偏高", Messages.TEXT_SECONDARY),
                    Component.text("告警阈值: " + threshold + "ms (间隔 " + configManager.getCheckInterval() + "s)",
                            Messages.MUTED))));
        }
        sendKeyValue(source, "实时延迟", realtimeVal);

        PlayerLatencyMonitor.LatencyStatistics stats = connectionManager.getLatencyStatistics(target.getUniqueId());
        if (stats != null && stats.sampleCount >= 3) {
            renderAdvancedStats(source, stats, personalMonitorOn);
        } else {
            String evalText = measuring ? "等待心跳" : isHighPing ? "高于阈值" : "顺畅";
            TextColor evalColor = measuring ? Messages.MUTED : isHighPing ? Messages.DANGER : Messages.SUCCESS;
            int count = stats == null ? 0 : stats.sampleCount;
            sendKeyValue(source, "连接状态", Component.text(evalText, evalColor)
                    .append(Component.text(" (样本 " + count + "/3 / " + monitorLabel(personalMonitorOn) + ")", Messages.MUTED)));
        }

        boolean abnormalStats = stats != null && stats.alertStatus != null && !"正常".equals(stats.alertStatus);
        if (self && (isHighPing || abnormalStats)) {
            sendQuickSwitchRow(target, route, servers);
        }

        List<Component> actions = new ArrayList<>();
        if (self) {
            actions.add(Messages.pill("刷新", "/st ping", "重新读取实时延迟", Messages.TEXT_SECONDARY));
            actions.add(Messages.pill("切换线路", "/st list", "查看并切换可用线路", Messages.ACCENT));
            actions.add(personalMonitorOn
                    ? Messages.pill("关闭提醒", "/st disable", "关闭个人延迟提醒", Messages.TEXT_SECONDARY)
                    : Messages.pill("开启提醒", "/st enable", "开启个人延迟提醒", Messages.TEXT_SECONDARY));
        } else {
            String name = target.getUsername();
            actions.add(Messages.pill("刷新", "/st ping " + name, "刷新延迟数据", Messages.TEXT_SECONDARY));
            actions.add(Messages.pill("状态", "/st status " + name, "查看玩家完整状态", Messages.TEXT_SECONDARY));
            actions.add(Messages.pill("诊断", "/st check " + name, "诊断玩家路由规则", Messages.TEXT_SECONDARY));
            actions.add(Messages.suggestPill("切线", "/st transfer " + name + " ", "为玩家切换线路", Messages.ACCENT));
        }

        Messages.sendActionBar(source, actions,
                self ? "切线: /st switch <线路> | 提醒: /st enable / /st disable"
                        : "诊断: /st check " + target.getUsername() + " | 切线: /st transfer " + target.getUsername() + " <线路>");
    }

    private String monitorLabel(boolean personalMonitorOn) {
        if (!configManager.isPingMonitorEnabled()) {
            return "全局已暂停";
        }
        return personalMonitorOn ? "提醒已开启" : "提醒已关闭";
    }

    private void sendQuickSwitchRow(Player player, String currentRoute, Map<String, ServerInfo> servers) {
        List<Component> quickRoutes = new ArrayList<>();
        for (Map.Entry<String, ServerInfo> entry : servers.entrySet()) {
            String key = entry.getKey();
            ServerInfo info = entry.getValue();
            if (!canUseRoute(player, info) || key.equals(currentRoute)) {
                continue;
            }
            if (quickRoutes.size() >= 3) {
                break;
            }
            quickRoutes.add(Messages.pill(info.getDisplayName() + " /" + key, "/st switch " + key,
                    "点击切换到 " + info.getDisplayName(), Messages.ACCENT));
        }
        if (!quickRoutes.isEmpty()) {
            Component line = Component.text("建议切线: ", Messages.WARNING);
            for (int i = 0; i < quickRoutes.size(); i++) {
                if (i > 0) {
                    line = line.append(Component.text(" "));
                }
                line = line.append(quickRoutes.get(i));
            }
            player.sendMessage(line);
        }
    }

    private void renderAdvancedStats(CommandSource source, PlayerLatencyMonitor.LatencyStatistics stats, boolean personalMonitorOn) {
        sendKeyValue(source, "平均延迟", Component.text(String.format("%.1fms", stats.avgPing), Messages.TEXT_PRIMARY)
                .append(Component.text(" (最低 " + stats.minPing + "ms / 最高 " + stats.maxPing + "ms)", Messages.MUTED)));

        sendKeyValue(source, "网络抖动", Component.text(String.format("±%.1fms", stats.stdDev), Messages.TEXT_PRIMARY)
                .append(Component.text(String.format(" (波动率 %.1f%%)", stats.coefficientOfVariation * 100), Messages.MUTED)));

        sendKeyValue(source, "延迟分布", Component.text(
                "P50 " + stats.p50 + "ms / P95 " + stats.p95 + "ms / P99 " + stats.p99 + "ms", Messages.TEXT_SECONDARY));

        String status = stats.alertStatus != null ? stats.alertStatus : "正常";
        TextColor statusColor = switch (status) {
            case "正常" -> Messages.SUCCESS;
            case "警告", "不稳定" -> Messages.WARNING;
            case "严重" -> Messages.DANGER;
            default -> Messages.TEXT_PRIMARY;
        };
        sendKeyValue(source, "连接状态", Component.text(status, statusColor)
                .append(Component.text(" (" + monitorLabel(personalMonitorOn) + ")", Messages.MUTED)));
    }

    private void renderProxyLatencyOverview(CommandSource source) {
        Collection<Player> players = server.getAllPlayers();
        int totalPlayers = players == null ? 0 : players.size();
        int threshold = configManager.getPingThreshold();

        sendHeader(source, "全服延迟概览", totalPlayers + " 人在线");

        if (totalPlayers == 0) {
            sendInfo(source, "当前没有在线玩家");
            return;
        }

        long sum = 0;
        long min = Long.MAX_VALUE;
        long max = Long.MIN_VALUE;
        int sampled = 0;
        List<Player> highPingPlayers = new ArrayList<>();

        for (Player player : players) {
            long ping = player.getPing();
            if (ping >= 0) {
                sum += ping;
                min = Math.min(min, ping);
                max = Math.max(max, ping);
                sampled++;
                if (ping >= threshold) {
                    highPingPlayers.add(player);
                }
            }
        }

        if (sampled == 0) {
            sendKeyValue(source, "整体延迟", "暂无有效心跳样本", Messages.MUTED);
        } else {
            long avg = Math.round((double) sum / sampled);
            sendKeyValue(source, "整体延迟", Component.text(avg + "ms", Messages.pingColor(avg))
                    .append(Component.text(" (范围 " + min + "~" + max + "ms / 告警 " + highPingPlayers.size() + " 人)",
                            Messages.MUTED)));
        }

        for (Map.Entry<String, ServerInfo> entry : getServers().entrySet()) {
            String route = entry.getKey();
            ServerInfo info = entry.getValue();
            int routeCount = 0;
            long routePingSum = 0;
            int routeSampled = 0;
            for (Player player : players) {
                if (route.equals(connectionManager.findConnectedRoute(player))) {
                    routeCount++;
                    long ping = player.getPing();
                    if (ping >= 0) {
                        routePingSum += ping;
                        routeSampled++;
                    }
                }
            }
            long routeAvg = routeSampled > 0 ? Math.round((double) routePingSum / routeSampled) : -1;
            source.sendMessage(Component.text(info.getDisplayName() + " (/" + route + "): ", Messages.MUTED)
                    .append(Component.text(routeCount + " 人 / ", Messages.TEXT_SECONDARY))
                    .append(Component.text(routeSampled > 0 ? routeAvg + "ms" : "-",
                            routeSampled > 0 ? Messages.pingColor(routeAvg) : Messages.MUTED)));
        }

        if (!highPingPlayers.isEmpty()) {
            highPingPlayers.sort(Comparator.comparingLong(Player::getPing).reversed());
            for (int i = 0; i < Math.min(3, highPingPlayers.size()); i++) {
                Player p = highPingPlayers.get(i);
                long pPing = p.getPing();
                String r = connectionManager.findConnectedRoute(p);
                source.sendMessage(Component.text("高延迟: " + p.getUsername() + " ", Messages.WARNING)
                        .append(Component.text(pPing + "ms", Messages.pingColor(pPing)))
                        .append(Component.text(" (" + (r == null ? "默认" : "/" + r) + ")", Messages.MUTED)));
            }
        }

        Messages.sendActionBar(source, List.of(), "单人: /st ping <玩家> | 状态: /st status <玩家>");
    }
}
