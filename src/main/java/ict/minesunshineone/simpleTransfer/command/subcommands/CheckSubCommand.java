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
import net.kyori.adventure.text.event.HoverEvent;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 路由诊断子命令（管理员专用，只读不执行转移）：一行一项，清晰无杂点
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
        return (args.length <= 1 && isAdmin(source))
                ? suggestPlayers(proxy, args.length == 1 ? args[0] : "")
                : List.of();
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
                : findOnlinePlayer(proxy, args[0]);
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
        Map<String, ServerInfo> servers = getServers();

        boolean floodgate = connectionManager.isFloodgatePlayer(uuid);
        boolean supported = connectionManager.isPlayerVersionSupported(target);
        String currentRoute = connectionManager.findConnectedRoute(target);
        ServerInfo currentInfo = currentRoute != null ? servers.get(currentRoute) : null;
        TransferRule.PlayerContext context = connectionManager.createPlayerContext(target);
        String formattedLocation = connectionManager.getPlayerLocation(uuid);
        HandshakeIntent intent = target.getHandshakeIntent();
        ProtocolVersion proto = target.getProtocolVersion();
        long ping = target.getPing();

        String vhost = context != null && context.getVirtualHost() != null && !context.getVirtualHost().isBlank()
                ? context.getVirtualHost() + ":" + context.getPort()
                : target.getVirtualHost().map(a -> a.getHostString() + ":" + a.getPort()).orElse("未知");

        InetSocketAddress remoteAddr = target.getRemoteAddress();
        String remoteIp = (remoteAddr != null && remoteAddr.getAddress() != null)
                ? remoteAddr.getAddress().getHostAddress() : null;

        sendHeader(source, "路由诊断", username + " / 只读");

        Component currentVal = currentInfo != null
                ? Component.text(currentInfo.getDisplayName() + " (/" + currentRoute + ")", Messages.TEXT_PRIMARY)
                : Component.text("默认入口", Messages.MUTED);
        sendKeyValue(source, "接入入口", Component.text(vhost, Messages.TEXT_SECONDARY)
                .append(Component.text(" -> ", Messages.CHROME))
                .append(currentVal));

        String geoSummary = buildGeoSummary(context, formattedLocation);
        Component geoVal = Component.text(geoSummary, "未解析".equals(geoSummary) ? Messages.MUTED : Messages.TEXT_PRIMARY);
        if (remoteIp != null) {
            geoVal = interactive
                    ? geoVal.hoverEvent(HoverEvent.showText(Messages.tooltip(
                            Component.text("IP: " + remoteIp, Messages.TEXT_PRIMARY),
                            Component.text("UUID: " + uuid, Messages.MUTED))))
                    : geoVal.append(Component.text(" [" + remoteIp + "]", Messages.MUTED));
        }
        sendKeyValue(source, "网络归属", geoVal);

        Component clientVal = (floodgate
                ? Component.text("Bedrock", Messages.WARNING)
                : supported
                        ? Component.text("可转移", Messages.SUCCESS)
                        : Component.text("不支持", Messages.DANGER))
                .append(Component.text(" ("
                        + (proto != null ? proto.getMostRecentSupportedVersion() : "未知")
                        + " / " + (intent != null ? intent.name() : "未知") + " / ", Messages.MUTED))
                .append(Component.text(Messages.formatPing(ping), Messages.pingColor(ping)))
                .append(Component.text(")", Messages.MUTED));
        sendKeyValue(source, "客户端态", clientVal);

        String recommendedRoute = null;

        if (floodgate) {
            sendKeyValue(source, "路由决策", "Bedrock/Floodgate 豁免自动转移", Messages.WARNING);
        } else {
            boolean matchedRule = false;
            if (configManager.isRulesEnabled()) {
                List<TransferRule> rules = getRules();
                int enabledScanned = 0;
                for (int i = 0; i < rules.size(); i++) {
                    TransferRule rule = rules.get(i);
                    if (rule.isEnabled()) {
                        enabledScanned++;
                    }
                    TransferRule.Match match = rule.evaluate(context);
                    if (match == TransferRule.Match.GEO_UNAVAILABLE) {
                        matchedRule = true;
                        sendKeyValue(source, "路由决策", "地区路由数据不可用，需稍后重试", Messages.WARNING);
                        break;
                    }
                    if (match == TransferRule.Match.YES) {
                        matchedRule = true;
                        int priority = i + 1;
                        Component ruleLabel = Component.text("#" + priority + " " + rule.getName(), Messages.TEXT_PRIMARY);
                        if (interactive && rule.getConditions() != null && !rule.getConditions().isEmpty()) {
                            List<Component> tip = new ArrayList<>();
                            tip.add(Component.text("命中规则 #" + priority + " " + rule.getName(), Messages.TEXT_PRIMARY));
                            rule.getConditions().forEach((k, v) ->
                                    tip.add(Component.text(k + " = " + v, Messages.TEXT_SECONDARY)));
                            ruleLabel = ruleLabel.hoverEvent(HoverEvent.showText(Messages.tooltip(tip)));
                        }
                        sendKeyValue(source, "命中规则", ruleLabel);

                        String action = rule.executeAction();
                        if ("REJECT".equals(action)) {
                            sendKeyValue(source, "决策动作", Component.text("拒绝连接", Messages.DANGER)
                                    .append(Component.text(" (" + rule.getRejectReason() + ")", Messages.MUTED)));
                        } else if (action == null) {
                            sendKeyValue(source, "决策动作", "跳过自动转移", Messages.WARNING);
                        } else {
                            recommendedRoute = action;
                            sendKeyValue(source, "决策动作", formatTargetWithPrecheck(target, action, servers));
                        }
                        break;
                    }
                }
                if (!matchedRule) {
                    recommendedRoute = renderHistoryFallback(source, target, uuid, servers,
                            "未命中 (" + enabledScanned + " 条启用规则)");
                }
            } else {
                recommendedRoute = renderHistoryFallback(source, target, uuid, servers, "规则引擎已关闭");
            }
        }

        List<Component> actions = new ArrayList<>();
        if (recommendedRoute != null && servers.containsKey(recommendedRoute)) {
            actions.add(Messages.pill("转至 /" + recommendedRoute,
                    "/st transfer " + username + " " + recommendedRoute,
                    "立即向 " + username + " 发起切线", Messages.ACCENT));
        }
        actions.add(Messages.pill("状态", "/st status " + username, "查看玩家状态", Messages.TEXT_SECONDARY));
        actions.add(Messages.pill("规则", "/st rules", "查看路由规则", Messages.TEXT_SECONDARY));
        actions.add(Messages.pill("重测", "/st check " + username, "重新诊断", Messages.TEXT_SECONDARY));

        String consoleHint = (recommendedRoute != null
                ? "切线: /st transfer " + username + " " + recommendedRoute + " | " : "")
                + "状态: /st status " + username + " | 规则: /st rules";
        Messages.sendActionBar(source, actions, consoleHint);
    }

    private String renderHistoryFallback(CommandSource source, Player target, UUID uuid,
                                         Map<String, ServerInfo> servers, String ruleSummary) {
        sendKeyValue(source, "规则匹配", ruleSummary, Messages.MUTED);

        String historyRoute = connectionManager.getHistoryRoute(uuid);
        String finalRoute = historyRoute;
        boolean fallbackTriggered = false;
        if (finalRoute != null && !servers.containsKey(finalRoute)
                && configManager.isTransferTimeoutProtectionEnabled()) {
            finalRoute = configManager.getFallbackServer();
            fallbackTriggered = true;
        }

        if (historyRoute == null) {
            sendKeyValue(source, "历史线路", "无记录，保持当前", Messages.MUTED);
            return null;
        }
        Component targetVal = fallbackTriggered
                ? Component.text(historyRoute + " (失效) -> ", Messages.WARNING)
                        .append(formatTargetWithPrecheck(target, finalRoute, servers))
                : formatTargetWithPrecheck(target, finalRoute, servers);
        sendKeyValue(source, "历史线路", targetVal);
        return finalRoute;
    }

    private Component formatTargetWithPrecheck(Player player, String route, Map<String, ServerInfo> servers) {
        ServerInfo info = route != null ? servers.get(route) : null;
        Component routeComp = info == null
                ? Component.text("/" + route + " (未配置)", Messages.DANGER)
                : Component.text(info.getDisplayName() + " (/" + route + ")", Messages.ACCENT);
        TransferService.Result result = connectionManager.inspectTransfer(player, route, true);
        return routeComp.append(Component.text(" "))
                .append(Messages.transferResultBadge(result));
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
        return parts.isEmpty() ? "未解析" : String.join(" ", parts);
    }
}
