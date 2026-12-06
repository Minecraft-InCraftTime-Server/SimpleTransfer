package ict.minesunshineone.simpleTransfer.command.subcommands;

import com.velocitypowered.api.command.CommandSource;
import ict.minesunshineone.simpleTransfer.command.AbstractSubCommand;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.config.TransferRule;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.message.Messages;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 路由规则列表子命令（管理员专用）
 * 按优先级顺序展示规则状态、匹配条件、目标线路/拦截/跳过动作，支持过滤与分页
 */
public class RulesSubCommand extends AbstractSubCommand {

    private static final int PAGE_SIZE = 8;
    private static final int AUTO_SHOW_ALL_LIMIT = 10;

    public RulesSubCommand(ConfigManager configManager, PlayerConnectionManager connectionManager) {
        super(configManager, connectionManager);
    }

    @Override
    public String getName() {
        return "rules";
    }

    @Override
    public String getDescription() {
        return "查看路由规则优先级与动作";
    }

    @Override
    public String getUsage() {
        return "/st rules [all|enabled|disabled] [页码]";
    }

    @Override
    public boolean isAdminOnly() {
        return true;
    }

    @Override
    public List<String> suggest(CommandSource source, String[] args) {
        if (!isAdmin(source)) {
            return List.of();
        }
        if (args.length <= 1) {
            return suggestOptions(List.of("all", "enabled", "disabled"), args.length == 1 ? args[0] : "");
        }
        return List.of();
    }

    @Override
    public void execute(CommandSource source, String[] args) {
        if (!hasPermission(source)) {
            sendNoPermission(source);
            return;
        }
        if (args.length > 2) {
            Messages.sendUsageError(source, "参数过多", getUsage(), "/st rules ");
            return;
        }

        String filter = "all";
        int requestedPage = -1;

        for (String arg : args) {
            String lower = arg.toLowerCase(Locale.ROOT);
            if ("all".equals(lower) || "enabled".equals(lower) || "disabled".equals(lower)) {
                filter = lower;
            } else {
                Integer parsed = tryParsePositiveInt(lower);
                if (parsed == null) {
                    Messages.sendUsageError(source, "无效的参数: " + arg, getUsage(), "/st rules ");
                    return;
                }
                requestedPage = parsed;
            }
        }

        List<TransferRule> allRules = configManager.getTransferRules();
        if (allRules == null) {
            allRules = List.of();
        }
        long enabledTotal = allRules.stream().filter(TransferRule::isEnabled).count();

        // 保留原始优先级序号（1-based）
        List<IndexedRule> matched = new ArrayList<>();
        for (int i = 0; i < allRules.size(); i++) {
            TransferRule rule = allRules.get(i);
            if ("enabled".equals(filter) && !rule.isEnabled()) {
                continue;
            }
            if ("disabled".equals(filter) && rule.isEnabled()) {
                continue;
            }
            matched.add(new IndexedRule(i + 1, rule));
        }

        String subtitle = "启用 " + enabledTotal + "/" + allRules.size() + " 条";
        sendEmpty(source);
        sendHeader(source, "路由规则", subtitle);

        // 全局规则引擎开关状态
        TextComponent.Builder engineBar = Component.text()
                .append(Component.text(" ▸ ", Messages.ACCENT))
                .append(Component.text("规则引擎 ", Messages.MUTED))
                .append(Messages.statusDot(configManager.isRulesEnabled(), "已启用", "已暂停"))
                .append(Component.text(" · 按序号自上而下首条命中", Messages.MUTED));
        if (!"all".equals(filter)) {
            engineBar.append(Component.text(" "))
                    .append(Messages.badge("enabled".equals(filter) ? "仅启用" : "仅禁用", Messages.INFO));
        }
        source.sendMessage(engineBar.build());

        if (allRules.isEmpty()) {
            sendInfo(source, "未配置任何路由规则，可在 rules.conf 中添加后热重载");
            sendEmpty(source);
            return;
        }

        if (matched.isEmpty()) {
            sendInfo(source, "当前筛选条件下没有匹配的规则");
            sendFooter(source, filter, 1, 1);
            sendEmpty(source);
            return;
        }

        boolean paginate = requestedPage > 0 || matched.size() > AUTO_SHOW_ALL_LIMIT;
        int totalPages = paginate ? Math.max(1, (matched.size() + PAGE_SIZE - 1) / PAGE_SIZE) : 1;
        int page = paginate ? Math.min(Math.max(1, requestedPage > 0 ? requestedPage : 1), totalPages) : 1;
        int start = paginate ? (page - 1) * PAGE_SIZE : 0;
        int end = paginate ? Math.min(start + PAGE_SIZE, matched.size()) : matched.size();

        Map<String, ServerInfo> servers = configManager.getTransferServers();
        if (servers == null) {
            servers = Map.of();
        }
        boolean interactive = isInteractive(source);

        for (int i = start; i < end; i++) {
            IndexedRule item = matched.get(i);
            renderRuleRow(source, item.priority(), item.rule(), servers, interactive);
        }

        sendFooter(source, filter, page, totalPages);
        sendEmpty(source);
    }

    private void renderRuleRow(CommandSource source, int priority, TransferRule rule,
                               Map<String, ServerInfo> servers, boolean interactive) {
        boolean enabled = rule.isEnabled();
        String name = rule.getName() != null ? rule.getName() : ("规则 #" + priority);
        Map<String, Object> actionMap = rule.getAction();
        Map<String, Object> conditions = rule.getConditions();

        Component actionBadge = buildActionBadge(rule, actionMap, servers);

        TextComponent.Builder headerRow = Component.text()
                .append(Component.text(String.format("  #%02d ", priority), Messages.MUTED))
                .append(Component.text(enabled ? "● " : "○ ", enabled ? Messages.SUCCESS : Messages.CHROME))
                .append(Component.text(name, enabled ? Messages.TEXT_PRIMARY : Messages.MUTED,
                        enabled ? TextDecoration.BOLD : TextDecoration.STRIKETHROUGH))
                .append(Component.text("  → ", Messages.CHROME))
                .append(actionBadge);

        Component rowComponent = headerRow.build();
        if (interactive) {
            Component hover = buildRuleTooltip(priority, rule, servers);
            rowComponent = rowComponent
                    .hoverEvent(HoverEvent.showText(hover))
                    .clickEvent(ClickEvent.suggestCommand("/st check "));
        }
        source.sendMessage(rowComponent);

        // 紧凑条件摘要行
        if (conditions != null && !conditions.isEmpty()) {
            TextComponent.Builder condRow = Component.text()
                    .append(Component.text("      条件: ", Messages.MUTED));
            boolean first = true;
            for (Map.Entry<String, Object> entry : conditions.entrySet()) {
                if (!first) {
                    condRow.append(Component.text(" · ", Messages.CHROME));
                }
                condRow.append(Component.text(entry.getKey(), Messages.INFO))
                        .append(Component.text("=", Messages.CHROME))
                        .append(formatConditionValue(entry.getKey(), entry.getValue(), false));
                first = false;
            }
            source.sendMessage(condRow.build());
        }

        // 控制台非交互模式下，如果是 reject 规则把完整原因展示出来
        if (!interactive && actionMap != null && actionMap.containsKey("reject")) {
            source.sendMessage(Component.text("      拒绝理由: ", Messages.MUTED)
                    .append(Component.text(String.valueOf(rule.getRejectReason()), Messages.DANGER)));
        }
    }

    private Component buildActionBadge(TransferRule rule, Map<String, Object> actionMap, Map<String, ServerInfo> servers) {
        if (actionMap == null || actionMap.isEmpty()) {
            return Messages.badge("无动作", Messages.MUTED);
        }
        if (actionMap.containsKey("transfer")) {
            Object rawTarget = actionMap.get("transfer");
            String targetRoute = rawTarget != null ? String.valueOf(rawTarget) : null;
            ServerInfo info = targetRoute != null ? servers.get(targetRoute) : null;
            if (info != null) {
                return Component.text()
                        .append(Messages.badge("转移 " + info.getDisplayName() + " /" + targetRoute, Messages.SUCCESS))
                        .build();
            }
            return Messages.badge("转移 /" + (targetRoute != null ? targetRoute : "?") + " (缺失)", Messages.DANGER);
        }
        if (actionMap.containsKey("reject")) {
            String reason = rule.getRejectReason();
            String preview = reason == null ? "拒绝连接" : truncate(stripLegacyColors(reason), 18);
            return Component.text()
                    .append(Messages.badge("拦截", Messages.DANGER))
                    .append(Component.text(" " + preview, Messages.TEXT_SECONDARY))
                    .build();
        }
        if (actionMap.containsKey("skip")) {
            return Messages.badge("跳过自动转移", Messages.WARNING);
        }
        return Messages.badge(actionMap.toString(), Messages.MUTED);
    }

    private Component buildRuleTooltip(int priority, TransferRule rule, Map<String, ServerInfo> servers) {
        List<Component> lines = new ArrayList<>();
        lines.add(Component.text("#" + priority + " " + rule.getName(), Messages.ACCENT, TextDecoration.BOLD)
                .append(Component.text("  "))
                .append(Messages.statusDot(rule.isEnabled(), "已启用", "已禁用")));

        Map<String, Object> conditions = rule.getConditions();
        if (conditions != null && !conditions.isEmpty()) {
            lines.add(Component.text("匹配条件 (全部满足 AND):", Messages.MUTED));
            for (Map.Entry<String, Object> entry : conditions.entrySet()) {
                lines.add(Component.text("  • " + translateConditionKey(entry.getKey()) + ": ", Messages.TEXT_SECONDARY)
                        .append(formatConditionValue(entry.getKey(), entry.getValue(), true)));
            }
        } else {
            lines.add(Component.text("匹配条件: 无限制（匹配所有玩家）", Messages.MUTED));
        }

        Map<String, Object> actionMap = rule.getAction();
        if (actionMap != null && actionMap.containsKey("transfer")) {
            String target = String.valueOf(actionMap.get("transfer"));
            ServerInfo info = target != null ? servers.get(target) : null;
            if (info != null) {
                lines.add(Component.text("执行动作: ", Messages.MUTED)
                        .append(Component.text("转移至 " + info.getDisplayName() + " (/" + target + ")", Messages.SUCCESS)));
                lines.add(Component.text("目标地址: ", Messages.MUTED)
                        .append(Component.text(info.getHost() + ":" + info.getPort(), Messages.TEXT_PRIMARY)));
            } else {
                lines.add(Component.text("执行动作: 转移至不存在的线路 /" + target, Messages.DANGER));
            }
        } else if (actionMap != null && actionMap.containsKey("reject")) {
            lines.add(Component.text("执行动作: 拒绝连接 (REJECT)", Messages.DANGER));
            lines.add(Component.text("拒绝理由: ", Messages.MUTED)
                    .append(Component.text(String.valueOf(rule.getRejectReason()), Messages.TEXT_PRIMARY)));
        } else if (actionMap != null && actionMap.containsKey("skip")) {
            lines.add(Component.text("执行动作: 跳过后续规则与历史转移", Messages.WARNING));
        }

        lines.add(Component.text("▸ 点击填充 /st check 测试玩家匹配", Messages.ACCENT));
        return Messages.tooltip(lines);
    }

    private Component formatConditionValue(String key, Object value, boolean detailed) {
        if (value == null) {
            return Component.text("null", Messages.MUTED);
        }
        if (value instanceof List<?> list) {
            if (!detailed || list.size() > 3) {
                return Component.text(list.size() + " 项", Messages.WARNING);
            }
            return Component.text(String.join(", ", list.stream().map(String::valueOf).toList()), Messages.WARNING);
        }
        String text = String.valueOf(value);
        if ("uuid".equals(key) && !detailed && text.length() > 12) {
            int count = text.split("\\|").length;
            return Component.text(count > 1 ? count + " 个 UUID" : text.substring(0, 8) + "...", Messages.WARNING);
        }
        TextColor color = text.startsWith("!") ? Messages.DANGER : Messages.WARNING;
        return Component.text(detailed ? text : truncate(text, 28), color);
    }

    private void sendFooter(CommandSource source, String filter, int page, int totalPages) {
        sendDivider(source);

        List<Component> actions = new ArrayList<>();
        if (totalPages > 1) {
            if (page > 1) {
                actions.add(Messages.pill("« 上一页", "/st rules " + filter + " " + (page - 1),
                        Messages.tooltip(Component.text("切换到第 " + (page - 1) + " 页", Messages.TEXT_PRIMARY)),
                        Messages.ACCENT));
            }
            actions.add(Component.text("第 " + page + "/" + totalPages + " 页", Messages.MUTED));
            if (page < totalPages) {
                actions.add(Messages.pill("下一页 »", "/st rules " + filter + " " + (page + 1),
                        Messages.tooltip(Component.text("切换到第 " + (page + 1) + " 页", Messages.TEXT_PRIMARY)),
                        Messages.ACCENT));
            }
        }

        if ("enabled".equals(filter)) {
            actions.add(Messages.pill("显示全部", "/st rules all",
                    Messages.tooltip(Component.text("显示全部启用与禁用的规则", Messages.TEXT_PRIMARY)),
                    Messages.INFO));
        } else {
            actions.add(Messages.pill("仅看启用", "/st rules enabled",
                    Messages.tooltip(Component.text("仅筛选已启用的路由规则", Messages.TEXT_PRIMARY)),
                    Messages.SUCCESS));
        }
        actions.add(Messages.pill("重载规则", "/st reload rules",
                Messages.tooltip(Component.text("热重载 rules.conf 规则文件", Messages.TEXT_PRIMARY)),
                Messages.WARNING));
        actions.add(Messages.suggestPill("路由诊断", "/st check ",
                Messages.tooltip(Component.text("测试在线玩家的规则匹配结果", Messages.TEXT_PRIMARY)),
                Messages.ACCENT));

        String consoleHint = (totalPages > 1 ? "第 " + page + "/" + totalPages + " 页 (/st rules " + filter + " <页码>) · " : "")
                + "热重载规则: /st reload rules · 诊断: /st check <玩家>";
        Messages.sendActionBar(source, actions, consoleHint);
    }

    private static String translateConditionKey(String key) {
        if (key == null) {
            return "未知";
        }
        return switch (key) {
            case "country" -> "国家/地区";
            case "province" -> "省份/地区";
            case "isp" -> "运营商";
            case "hostname" -> "接入域名";
            case "has_history" -> "存在历史记录";
            case "uuid" -> "玩家 UUID";
            default -> key;
        };
    }

    private static Integer tryParsePositiveInt(String text) {
        try {
            int value = Integer.parseInt(text);
            return value > 0 ? value : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String truncate(String text, int maxLen) {
        if (text == null || text.length() <= maxLen) {
            return text == null ? "" : text;
        }
        return text.substring(0, maxLen - 1) + "…";
    }

    private static String stripLegacyColors(String text) {
        return text.replaceAll("§[0-9a-fA-Fk-oK-OrR]", "");
    }

    private record IndexedRule(int priority, TransferRule rule) {
    }
}
