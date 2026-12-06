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
 * 延迟查看子命令
 * 玩家可查看自身实时延迟与分位统计；管理员可查看指定玩家或全服延迟概览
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
        if (args.length <= 1 && isAdmin(source) && server != null) {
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

        // 管理员查看指定玩家延迟
        if (args.length == 1) {
            if (!isAdmin(source)) {
                sendNoPermission(source);
                return;
            }
            if (server == null) {
                sendError(source, "当前环境不支持查询其他玩家延迟");
                return;
            }
            Player target = server.getPlayer(args[0]).orElse(null);
            if (target == null) {
                sendError(source, "玩家 " + args[0] + " 不在线或不存在");
                return;
            }
            renderPlayerPingCard(source, target, source == target);
            return;
        }

        // 玩家查看自身延迟
        if (source instanceof Player player) {
            renderPlayerPingCard(source, player, true);
            return;
        }

        // 控制台 / 管理员无参查看全服线路延迟概览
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

        String route = connectionManager.findConnectedRoute(target);
        Map<String, ServerInfo> servers = configManager.getTransferServers();
        ServerInfo routeInfo = (route != null && servers != null) ? servers.get(route) : null;
        String routeDisplay = routeInfo != null ? routeInfo.getDisplayName() + " (/" + route + ")" : "默认入口";
        boolean personalMonitorOn = connectionManager.isPingMonitorEnabled(target.getUniqueId());

        sendEmpty(source);
        sendHeader(source, self ? "延迟状态" : "延迟状态 · " + target.getUsername(),
                "阈值 " + threshold + "ms");

        // 实时延迟主行
        Component realtimeValue = Component.text()
                .append(Messages.signalBar(ping))
                .append(Component.text(" " + Messages.formatPing(ping) + " ", Messages.pingColor(ping)))
                .append(Messages.badge(Messages.pingTier(ping), Messages.pingColor(ping)))
                .build();
        if (isInteractive(source)) {
            realtimeValue = realtimeValue.hoverEvent(HoverEvent.showText(Messages.tooltip(
                    Component.text("延迟分级标准", Messages.TEXT_PRIMARY),
                    Component.text("  < 50ms  极佳", Messages.SUCCESS),
                    Component.text("  < 120ms 良好", Messages.WARNING),
                    Component.text("  >=120ms 偏高", Messages.DANGER),
                    Component.text("告警阈值: " + threshold + "ms · 间隔 " + configManager.getCheckInterval() + "s",
                            Messages.MUTED))));
        }
        sendKeyValue(source, "实时延迟", realtimeValue);

        // 当前入口与监控开关
        Component monitorBadge = !configManager.isPingMonitorEnabled()
                ? Messages.badge("全局暂停", Messages.MUTED)
                : Messages.statusDot(personalMonitorOn, "提醒开启", "提醒关闭");
        sendKeyValue(source, "当前入口", Component.text()
                .append(Component.text(routeDisplay, routeInfo != null ? Messages.INFO : Messages.TEXT_SECONDARY))
                .append(Component.text("  ·  ", Messages.CHROME))
                .append(monitorBadge)
                .build());

        // 高级统计
        PlayerLatencyMonitor.LatencyStatistics stats = connectionManager.getLatencyStatistics(target.getUniqueId());
        if (stats != null && stats.sampleCount >= 3) {
            renderAdvancedStats(source, stats);
        } else {
            renderBasicStatus(source, measuring, isHighPing, stats == null ? 0 : stats.sampleCount);
        }

        // 高延迟建议
        boolean abnormalStats = stats != null && stats.alertStatus != null && !"正常".equals(stats.alertStatus);
        if (self && (isHighPing || abnormalStats)) {
            source.sendMessage(Component.text()
                    .append(Component.text("  ⚡ ", Messages.WARNING))
                    .append(Component.text("当前延迟偏高或存在波动，建议切换至其他优化线路", Messages.WARNING))
                    .build());
        }

        sendDivider(source);

        List<Component> actions = new ArrayList<>();
        if (self) {
            actions.add(Messages.pill("刷新测速", "/st ping",
                    Messages.tooltip(
                            Component.text("重新读取实时延迟与统计样本", Messages.TEXT_PRIMARY),
                            Component.text("点击执行 /st ping", Messages.ACCENT)),
                    Messages.ACCENT));
            actions.add(Messages.pill("切换线路", "/st list",
                    Messages.tooltip(
                            Component.text("查看并切换其他优化线路", Messages.TEXT_PRIMARY),
                            Component.text("点击执行 /st list", Messages.ACCENT)),
                    Messages.SUCCESS));
            if (personalMonitorOn) {
                actions.add(Messages.pill("关闭提醒", "/st disable",
                        Messages.tooltip(
                                Component.text("关闭个人延迟告警提醒", Messages.TEXT_PRIMARY),
                                Component.text("点击执行 /st disable", Messages.MUTED)),
                        Messages.MUTED));
            } else {
                actions.add(Messages.pill("开启提醒", "/st enable",
                        Messages.tooltip(
                                Component.text("重新开启个人延迟告警提醒", Messages.TEXT_PRIMARY),
                                Component.text("点击执行 /st enable", Messages.SUCCESS)),
                        Messages.WARNING));
            }
        } else {
            String name = target.getUsername();
            actions.add(Messages.pill("刷新", "/st ping " + name,
                    Messages.tooltip(Component.text("刷新 " + name + " 的延迟数据", Messages.TEXT_PRIMARY)),
                    Messages.ACCENT));
            actions.add(Messages.pill("玩家状态", "/st status " + name,
                    Messages.tooltip(Component.text("查看 " + name + " 的完整连接状态", Messages.TEXT_PRIMARY)),
                    Messages.INFO));
            actions.add(Messages.pill("路由诊断", "/st check " + name,
                    Messages.tooltip(Component.text("诊断 " + name + " 的登录路由规则", Messages.TEXT_PRIMARY)),
                    Messages.WARNING));
            actions.add(Messages.suggestPill("强制切线", "/st transfer " + name + " ",
                    Messages.tooltip(Component.text("填充 /st transfer " + name + " <线路>", Messages.TEXT_PRIMARY)),
                    Messages.SUCCESS));
        }

        Messages.sendActionBar(source, actions,
                self ? "切换线路: /st list · 提醒开关: /st enable | /st disable"
                        : "诊断: /st check " + target.getUsername() + " · 切线: /st transfer " + target.getUsername() + " <线路>");
        sendEmpty(source);
    }

    private void renderAdvancedStats(CommandSource source, PlayerLatencyMonitor.LatencyStatistics stats) {
        sendSection(source, "滑动窗口分析", stats.sampleCount + "/20 样本");

        TextColor avgColor = Messages.pingColor(Math.round(stats.avgPing));
        TextColor maxColor = Messages.pingColor(stats.maxPing);
        sendKeyValue(source, "均值范围", Component.text()
                .append(Component.text(String.format("%.1fms", stats.avgPing), avgColor))
                .append(Component.text("  (", Messages.CHROME))
                .append(Component.text(stats.minPing + "ms", Messages.pingColor(stats.minPing)))
                .append(Component.text(" ~ ", Messages.MUTED))
                .append(Component.text(stats.maxPing + "ms", maxColor))
                .append(Component.text(")", Messages.CHROME))
                .build());

        TextColor cvColor;
        String cvLabel;
        if (stats.avgPing < 80) {
            cvColor = stats.coefficientOfVariation < 0.30 ? Messages.SUCCESS
                    : stats.coefficientOfVariation < 0.60 ? Messages.WARNING : Messages.DANGER;
            cvLabel = stats.coefficientOfVariation < 0.30 ? "优秀"
                    : stats.coefficientOfVariation < 0.60 ? "良好" : "波动";
        } else {
            cvColor = stats.coefficientOfVariation < 0.20 ? Messages.SUCCESS
                    : stats.coefficientOfVariation < 0.40 ? Messages.WARNING : Messages.DANGER;
            cvLabel = stats.coefficientOfVariation < 0.20 ? "稳定"
                    : stats.coefficientOfVariation < 0.40 ? "一般" : "不稳定";
        }

        sendKeyValue(source, "抖动评估", Component.text()
                .append(Component.text(String.format("±%.1fms", stats.stdDev), Messages.TEXT_PRIMARY))
                .append(Component.text(" · CV ", Messages.MUTED))
                .append(Component.text(String.format("%.1f%%", stats.coefficientOfVariation * 100), cvColor))
                .append(Component.text(" "))
                .append(Messages.badge(cvLabel, cvColor))
                .build());

        sendKeyValue(source, "分位分布", Component.text()
                .append(Component.text("P50 ", Messages.MUTED))
                .append(Component.text(stats.p50 + "ms", Messages.pingColor(stats.p50)))
                .append(Component.text(" · P95 ", Messages.MUTED))
                .append(Component.text(stats.p95 + "ms", Messages.pingColor(stats.p95)))
                .append(Component.text(" · P99 ", Messages.MUTED))
                .append(Component.text(stats.p99 + "ms", Messages.pingColor(stats.p99)))
                .build());

        String status = stats.alertStatus != null ? stats.alertStatus : "正常";
        TextColor statusColor = switch (status) {
            case "正常" -> Messages.SUCCESS;
            case "警告", "不稳定" -> Messages.WARNING;
            case "严重" -> Messages.DANGER;
            default -> Messages.TEXT_PRIMARY;
        };
        String icon = switch (status) {
            case "正常" -> "✓ ";
            case "警告" -> "⚠ ";
            case "严重" -> "✘ ";
            case "不稳定" -> "⚡ ";
            default -> "• ";
        };
        sendKeyValue(source, "连接评估", Component.text(icon + status, statusColor));
    }

    private void renderBasicStatus(CommandSource source, boolean measuring, boolean isHighPing, int sampleCount) {
        if (measuring) {
            sendKeyValue(source, "连接评估", Component.text("○ 等待首次心跳采样...", Messages.MUTED));
        } else if (isHighPing) {
            sendKeyValue(source, "连接评估", Component.text("⚠ 实时延迟高于阈值", Messages.DANGER));
        } else {
            sendKeyValue(source, "连接评估", Component.text("✓ 当前连接顺畅", Messages.SUCCESS));
        }
        source.sendMessage(Component.text()
                .append(Component.text("   ⓘ ", Messages.MUTED))
                .append(Component.text("采样积累中 (" + sampleCount + "/3)，完成后显示均值与分位统计", Messages.MUTED))
                .build());
    }

    private void renderProxyLatencyOverview(CommandSource source) {
        Collection<Player> players = server.getAllPlayers();
        int totalPlayers = players == null ? 0 : players.size();
        int threshold = configManager.getPingThreshold();

        sendEmpty(source);
        sendHeader(source, "全服延迟概览", totalPlayers + " 人在线");

        if (totalPlayers == 0) {
            sendInfo(source, "当前没有在线玩家");
            sendEmpty(source);
            return;
        }

        long sum = 0;
        long min = Long.MAX_VALUE;
        long max = Long.MIN_VALUE;
        int sampled = 0;
        int highCount = 0;
        List<Player> highPingPlayers = new ArrayList<>();

        for (Player player : players) {
            long ping = player.getPing();
            if (ping >= 0) {
                sum += ping;
                min = Math.min(min, ping);
                max = Math.max(max, ping);
                sampled++;
                if (ping >= threshold) {
                    highCount++;
                    highPingPlayers.add(player);
                }
            }
        }

        if (sampled == 0) {
            sendKeyValue(source, "整体延迟", "暂无有效心跳样本", Messages.MUTED);
        } else {
            long avg = Math.round((double) sum / sampled);
            sendKeyValue(source, "整体延迟", Component.text()
                    .append(Messages.signalBar(avg))
                    .append(Component.text(" 均值 " + avg + "ms", Messages.pingColor(avg)))
                    .append(Component.text(" (" + min + "~" + max + "ms · 告警 " + highCount + " 人)", Messages.MUTED))
                    .build());
        }

        sendSection(source, "各线路分布");
        Map<String, ServerInfo> servers = configManager.getTransferServers();
        if (servers != null) {
            for (Map.Entry<String, ServerInfo> entry : servers.entrySet()) {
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
                String pingText = routeSampled > 0 ? routeAvg + "ms" : "-";
                source.sendMessage(Component.text()
                        .append(Component.text("   ◆ ", routeCount > 0 ? Messages.ACCENT : Messages.CHROME))
                        .append(Component.text(info.getDisplayName(), Messages.TEXT_PRIMARY))
                        .append(Component.text(" (/" + route + ")  ", Messages.MUTED))
                        .append(Component.text(routeCount + "人", Messages.TEXT_SECONDARY))
                        .append(Component.text(" · 均值 ", Messages.MUTED))
                        .append(Component.text(pingText, routeSampled > 0 ? Messages.pingColor(routeAvg) : Messages.MUTED))
                        .build());
            }
        }

        if (!highPingPlayers.isEmpty()) {
            highPingPlayers.sort(Comparator.comparingLong(Player::getPing).reversed());
            sendSection(source, "高延迟关注", "超过 " + threshold + "ms");
            int limit = Math.min(3, highPingPlayers.size());
            for (int i = 0; i < limit; i++) {
                Player p = highPingPlayers.get(i);
                long pPing = p.getPing();
                String r = connectionManager.findConnectedRoute(p);
                source.sendMessage(Component.text()
                        .append(Component.text("   ⚠ ", Messages.WARNING))
                        .append(Component.text(p.getUsername(), Messages.TEXT_PRIMARY))
                        .append(Component.text(" · " + pPing + "ms", Messages.pingColor(pPing)))
                        .append(Component.text(" · 入口 " + (r == null ? "默认" : r), Messages.MUTED))
                        .build());
            }
        }

        sendDivider(source);
        Messages.sendActionBar(source, List.of(), "查看单人详情: /st ping <玩家> · 查看状态: /st status <玩家>");
        sendEmpty(source);
    }
}
