package ict.minesunshineone.simpleTransfer.command.subcommands;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.network.HandshakeIntent;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import ict.minesunshineone.simpleTransfer.SimpleTransfer;
import ict.minesunshineone.simpleTransfer.command.AbstractSubCommand;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.config.TransferRule;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.connection.TransferService;
import ict.minesunshineone.simpleTransfer.message.Messages;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.HoverEvent;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 路由诊断子命令（管理员专用，只读不执行转移）
 * 展示玩家连接画像、GeoIP 归属、规则匹配追踪、历史/兜底判定与预检结果
 */
public final class CheckSubCommand extends AbstractSubCommand {
    private final ProxyServer proxy;
    private final SimpleTransfer plugin;

    public CheckSubCommand(ConfigManager config, PlayerConnectionManager connections, ProxyServer proxy) {
        this(config, connections, proxy, null);
    }

    public CheckSubCommand(ConfigManager config, PlayerConnectionManager connections,
                           ProxyServer proxy, SimpleTransfer plugin) {
        super(config, connections);
        this.proxy = proxy;
        this.plugin = plugin;
    }

    @Override
    public String getName() {
        return "check";
    }

    @Override
    public String getDescription() {
        return "预览玩家登录路由决策，不执行转移";
    }

    @Override
    public String getUsage() {
        return "/st check [玩家]";
    }

    @Override
    public boolean isAdminOnly() {
        return true;
    }

    @Override
    public List<String> suggest(CommandSource source, String[] args) {
        if (args.length <= 1 && isAdmin(source)) {
            return suggestPlayers(proxy, args.length == 1 ? args[0] : "");
        }
        return List.of();
    }

    @Override
    public void execute(CommandSource source, String[] args) {
        if (!hasPermission(source)) {
            sendNoPermission(source);
            return;
        }
        if (args.length > 1) {
            Messages.sendUsageError(source, "参数过多", getUsage(), "/st check ");
            return;
        }

        Player target = args.length == 0
                ? (source instanceof Player player ? player : null)
                : findOnlinePlayer(args[0]);
        if (target == null) {
            Messages.sendUsageError(source,
                    args.length == 0 ? "控制台执行需指定一位在线玩家" : "玩家 " + args[0] + " 不在线或不存在",
                    getUsage(), "/st check ");
            return;
        }

        runAsync(proxy, plugin, () -> renderDiagnosticTrace(source, target));
    }

    private void renderDiagnosticTrace(CommandSource source, Player target) {
        UUID uuid = target.getUniqueId();
        String username = target.getUsername();
        boolean interactive = isInteractive(source);
        Map<String, ServerInfo> servers = configManager.getTransferServers();
        if (servers == null) {
            servers = Map.of();
        }

        boolean floodgate = connectionManager.isFloodgatePlayer(uuid);
        boolean supported = connectionManager.isPlayerVersionSupported(target);
        String currentRoute = connectionManager.findConnectedRoute(target);
        ServerInfo currentInfo = currentRoute != null ? servers.get(currentRoute) : null;
        TransferRule.PlayerContext context = connectionManager.createPlayerContext(target);
        String formattedLocation = connectionManager.getPlayerLocation(uuid);
        HandshakeIntent intent = target.getHandshakeIntent();
        String intentName = intent != null ? intent.name() : "未知";
        ProtocolVersion proto = target.getProtocolVersion();
        String protoName = proto != null ? proto.getMostRecentSupportedVersion() : "未知";
        long ping = target.getPing();

        String vhost = context != null && context.getVirtualHost() != null && !context.getVirtualHost().isBlank()
                ? context.getVirtualHost() + ":" + context.getPort()
                : target.getVirtualHost().map(a -> a.getHostString() + ":" + a.getPort()).orElse("未知");

        String remoteIp = null;
        InetSocketAddress remoteAddr = target.getRemoteAddress();
        if (remoteAddr != null && remoteAddr.getAddress() != null) {
            remoteIp = remoteAddr.getAddress().getHostAddress();
        }

        sendEmpty(source);
        sendHeader(source, "路由诊断", username);

        // 1. 连接画像
        sendSection(source, "连接画像");

        Component entryVal = Component.text()
                .append(Component.text(vhost, Messages.TEXT_PRIMARY))
                .append(Component.text("  →  ", Messages.CHROME))
                .append(currentInfo != null
                        ? Messages.badge(currentInfo.getDisplayName() + " /" + currentRoute, Messages.SUCCESS)
                        : Messages.badge("默认入口", Messages.MUTED))
                .build();
        sendKeyValue(source, "接入入口", entryVal);

        String geoSummary = buildGeoSummary(context, formattedLocation);
        Component geoVal = Component.text(geoSummary,
                "未解析".equals(geoSummary) ? Messages.MUTED : Messages.INFO);
        if (interactive && remoteIp != null) {
            geoVal = geoVal.hoverEvent(HoverEvent.showText(Messages.tooltip(
                    Component.text("网络归属详情", Messages.TEXT_PRIMARY),
                    Component.text("客户端 IP: " + remoteIp, Messages.TEXT_SECONDARY),
                    Component.text("UUID: " + uuid, Messages.MUTED))));
        } else if (!interactive && remoteIp != null) {
            geoVal = geoVal.append(Component.text(" [" + remoteIp + "]", Messages.MUTED));
        }
        sendKeyValue(source, "归属解析", geoVal);

        TextComponent.Builder clientState = Component.text();
        if (floodgate) {
            clientState.append(Messages.badge("Bedrock 豁免", Messages.WARNING));
        } else if (supported) {
            clientState.append(Messages.statusDot(true, "支持转移", ""));
        } else {
            clientState.append(Messages.statusDot(false, "", "版本不支持"));
        }
        clientState.append(Component.text(" · " + protoName + " · " + intentName + " · ", Messages.MUTED))
                .append(Component.text(Messages.formatPing(ping), Messages.pingColor(ping)));
        sendKeyValue(source, "客户端态", clientState.build());

        // 2. 路由决策链
        sendSection(source, "路由决策链");

        String recommendedRoute = null;

        if (floodgate) {
            source.sendMessage(Component.text("   ○ Bedrock/Floodgate 玩家默认豁免自动规则与转移", Messages.WARNING));
        } else {
            boolean matchedRule = false;
            if (configManager.isRulesEnabled()) {
                List<TransferRule> rules = configManager.getTransferRules();
                if (rules == null) {
                    rules = List.of();
                }
                int enabledScanned = 0;
                for (int i = 0; i < rules.size(); i++) {
                    TransferRule rule = rules.get(i);
                    if (rule.isEnabled()) {
                        enabledScanned++;
                    }
                    if (context != null && rule.matches(context)) {
                        matchedRule = true;
                        int priority = i + 1;
                        Component ruleLabel = Component.text("#" + priority + " " + rule.getName(), Messages.WARNING);
                        if (interactive && rule.getConditions() != null && !rule.getConditions().isEmpty()) {
                            List<Component> tip = new ArrayList<>();
                            tip.add(Component.text("命中规则 #" + priority + " · " + rule.getName(), Messages.WARNING));
                            rule.getConditions().forEach((k, v) -> tip.add(
                                    Component.text("  " + k + " = " + v, Messages.TEXT_SECONDARY)));
                            ruleLabel = ruleLabel.hoverEvent(HoverEvent.showText(Messages.tooltip(tip)));
                        }
                        sendKeyValue(source, "命中规则", ruleLabel);

                        String action = rule.executeAction();
                        if ("REJECT".equals(action)) {
                            sendKeyValue(source, "决策动作", Component.text()
                                    .append(Messages.badge("拒绝连接 REJECT", Messages.DANGER))
                                    .append(Component.text(" " + String.valueOf(rule.getRejectReason()),
                                            Messages.TEXT_SECONDARY))
                                    .build());
                        } else if (action == null) {
                            sendKeyValue(source, "决策动作", Messages.badge("跳过自动转移 (SKIP)", Messages.INFO));
                        } else {
                            recommendedRoute = action;
                            sendKeyValue(source, "决策动作", formatTargetRoute(action, servers));
                            showTransferPrecheck(source, target, action);
                        }
                        break;
                    }
                }
                if (!matchedRule) {
                    sendKeyValue(source, "规则匹配",
                            "扫描 " + enabledScanned + " 条启用规则未命中，转入历史线路判定", Messages.MUTED);
                }
            } else {
                sendKeyValue(source, "规则引擎", "已全局关闭，直接转入历史线路判定", Messages.MUTED);
            }

            if (!matchedRule) {
                String historyRoute = connectionManager.getHistoryRoute(uuid);
                String finalRoute = historyRoute;
                boolean fallbackTriggered = false;
                if (finalRoute != null && !servers.containsKey(finalRoute)
                        && configManager.isTransferTimeoutProtectionEnabled()) {
                    finalRoute = configManager.getFallbackServer();
                    fallbackTriggered = true;
                }

                if (historyRoute == null) {
                    sendKeyValue(source, "历史线路", "无历史记录，保持当前入口", Messages.MUTED);
                } else if (fallbackTriggered) {
                    sendKeyValue(source, "历史回退", Component.text()
                            .append(Component.text(historyRoute + " (已失效) → 兜底 ", Messages.WARNING))
                            .append(formatTargetRoute(finalRoute, servers))
                            .build());
                } else {
                    sendKeyValue(source, "历史候选", formatTargetRoute(finalRoute, servers));
                }

                if (finalRoute != null) {
                    recommendedRoute = finalRoute;
                    showTransferPrecheck(source, target, finalRoute);
                }
            }
        }

        source.sendMessage(Component.text("   ⓘ 只读诊断：不会发送 Transfer 请求，也不会写入数据库", Messages.MUTED));
        sendDivider(source);

        // 3. 快捷操作栏
        List<Component> actions = new ArrayList<>();
        if (recommendedRoute != null && servers.containsKey(recommendedRoute)) {
            String rec = recommendedRoute;
            actions.add(Messages.pill("立即转移至 /" + rec, "/st transfer " + username + " " + rec,
                    Messages.tooltip(
                            Component.text("立刻向 " + username + " 发起切线", Messages.TEXT_PRIMARY),
                            Component.text("点击执行 /st transfer " + username + " " + rec, Messages.SUCCESS)),
                    Messages.SUCCESS));
        }
        actions.add(Messages.pill("玩家状态", "/st status " + username,
                Messages.tooltip(Component.text("查看 " + username + " 的完整连接状态", Messages.TEXT_PRIMARY)),
                Messages.INFO));
        actions.add(Messages.pill("路由规则", "/st rules",
                Messages.tooltip(Component.text("查看全部路由规则配置", Messages.TEXT_PRIMARY)),
                Messages.WARNING));
        actions.add(Messages.pill("重新诊断", "/st check " + username,
                Messages.tooltip(Component.text("重新运行路由诊断", Messages.TEXT_PRIMARY)),
                Messages.ACCENT));

        String consoleHint = (recommendedRoute != null
                ? "执行切换: /st transfer " + username + " " + recommendedRoute + " · "
                : "")
                + "玩家状态: /st status " + username + " · 规则: /st rules";
        Messages.sendActionBar(source, actions, consoleHint);
        sendEmpty(source);
    }

    private void showTransferPrecheck(CommandSource source, Player player, String route) {
        TransferService.Result result = connectionManager.inspectTransfer(player, route, true);
        sendKeyValue(source, "自动预检", Component.text()
                .append(Messages.transferResultBadge(result))
                .append(Component.text("  " + (result != null ? result.name() : "UNKNOWN"), Messages.MUTED))
                .build());
    }

    private Component formatTargetRoute(String route, Map<String, ServerInfo> servers) {
        ServerInfo info = route != null ? servers.get(route) : null;
        if (info == null) {
            return Component.text("/" + route + " ", Messages.DANGER)
                    .append(Messages.badge("未配置", Messages.DANGER));
        }
        return Component.text()
                .append(Messages.badge(info.getDisplayName(), Messages.SUCCESS))
                .append(Component.text(" /" + route + " (" + info.getHost() + ":" + info.getPort() + ")", Messages.INFO))
                .build();
    }

    private static String buildGeoSummary(TransferRule.PlayerContext context, String formattedLocation) {
        if (formattedLocation != null && !formattedLocation.isBlank()) {
            return formattedLocation;
        }
        if (context == null) {
            return "未解析";
        }
        List<String> parts = new ArrayList<>();
        if (context.getCountry() != null && !context.getCountry().isBlank()) {
            parts.add(context.getCountry());
        }
        if (context.getProvince() != null && !context.getProvince().isBlank()) {
            parts.add(context.getProvince());
        }
        if (context.getIsp() != null && !context.getIsp().isBlank()) {
            parts.add(context.getIsp());
        }
        return parts.isEmpty() ? "未解析" : String.join(" · ", parts);
    }

    private Player findOnlinePlayer(String input) {
        if (proxy == null || input == null || input.isBlank()) {
            return null;
        }
        try {
            UUID uuid = UUID.fromString(input);
            return proxy.getPlayer(uuid).orElse(null);
        } catch (IllegalArgumentException ignored) {
            return proxy.getPlayer(input).orElse(null);
        }
    }
}
