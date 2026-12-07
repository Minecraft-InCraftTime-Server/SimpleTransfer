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
import net.kyori.adventure.text.format.TextDecoration;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 路由规则列表子命令（管理员专用）：简约单行，无杂点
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
        return (args.length <= 1 && isAdmin(source))
                ? suggestOptions(List.of("all", "enabled", "disabled"), args.length == 1 ? args[0] : "")
                : List.of();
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

        List<TransferRule> allRules = getRules();
        long enabledTotal = allRules.stream().filter(TransferRule::isEnabled).count();

        List<IndexedRule> matched = new ArrayList<>();
        for (int i = 0; i < allRules.size(); i++) {
            TransferRule rule = allRules.get(i);
            if (("enabled".equals(filter) && !rule.isEnabled())
                    || ("disabled".equals(filter) && rule.isEnabled())) {
                continue;
            }
            matched.add(new IndexedRule(i + 1, rule));
        }

        String sub = "启用 " + enabledTotal + "/" + allRules.size()
                + (configManager.isRulesEnabled() ? "" : " / 已暂停")
                + ("all".equals(filter) ? "" : " / " + ("enabled".equals(filter) ? "仅启用" : "仅禁用"));
        sendHeader(source, "路由规则", sub);

        if (allRules.isEmpty()) {
            sendInfo(source, "未配置任何路由规则");
            return;
        }
        if (matched.isEmpty()) {
            sendInfo(source, "当前筛选条件下没有匹配的规则");
            sendFooter(source, filter, 1, 1);
            return;
        }

        boolean paginate = requestedPage > 0 || matched.size() > AUTO_SHOW_ALL_LIMIT;
        int totalPages = paginate ? Math.max(1, (matched.size() + PAGE_SIZE - 1) / PAGE_SIZE) : 1;
        int page = paginate ? Math.min(Math.max(1, requestedPage > 0 ? requestedPage : 1), totalPages) : 1;
        int start = paginate ? (page - 1) * PAGE_SIZE : 0;
        int end = paginate ? Math.min(start + PAGE_SIZE, matched.size()) : matched.size();

        Map<String, ServerInfo> servers = getServers();
        boolean interactive = isInteractive(source);
        for (int i = start; i < end; i++) {
            IndexedRule item = matched.get(i);
            renderRuleRow(source, item.priority(), item.rule(), servers, interactive);
        }

        sendFooter(source, filter, page, totalPages);
    }

    private void renderRuleRow(CommandSource source, int priority, TransferRule rule,
                               Map<String, ServerInfo> servers, boolean interactive) {
        boolean enabled = rule.isEnabled();
        String name = rule.getName() != null ? rule.getName() : ("规则 #" + priority);
        Map<String, Object> actionMap = rule.getAction();
        Map<String, Object> conditions = rule.getConditions();

        TextComponent.Builder row = Component.text()
                .append(Component.text("#" + priority + " ", Messages.MUTED));
        if (!enabled) {
            row.append(Component.text("[禁用] ", Messages.MUTED))
                    .append(Component.text(name, Messages.MUTED, TextDecoration.STRIKETHROUGH));
        } else {
            row.append(Component.text(name, Messages.TEXT_PRIMARY));
        }

        if (conditions != null && !conditions.isEmpty()) {
            row.append(Component.text(" | " + summarizeConditions(conditions), Messages.MUTED));
        }

        row.append(Component.text(" -> ", Messages.CHROME))
                .append(buildActionSummary(rule, actionMap, servers));

        Component built = row.build();
        if (interactive) {
            built = built
                    .hoverEvent(HoverEvent.showText(buildRuleTooltip(priority, rule, servers)))
                    .clickEvent(ClickEvent.suggestCommand("/st check "));
        }
        source.sendMessage(built);
    }

    private Component buildActionSummary(TransferRule rule, Map<String, Object> actionMap, Map<String, ServerInfo> servers) {
        if (actionMap == null || actionMap.isEmpty()) {
            return Component.text("无动作", Messages.MUTED);
        }
        if (actionMap.containsKey("transfer")) {
            Object rawTarget = actionMap.get("transfer");
            String targetRoute = rawTarget != null ? String.valueOf(rawTarget) : null;
            ServerInfo info = targetRoute != null ? servers.get(targetRoute) : null;
            return info != null
                    ? Component.text(info.getDisplayName() + " (/" + targetRoute + ")", Messages.ACCENT)
                    : Component.text("/" + (targetRoute != null ? targetRoute : "?") + " (缺失)", Messages.DANGER);
        }
        if (actionMap.containsKey("reject")) {
            String reason = rule.getRejectReason();
            String preview = reason == null ? "" : " " + truncate(reason.replaceAll("§[0-9a-fA-Fk-oK-OrR]", ""), 14);
            return Component.text("拦截", Messages.DANGER).append(Component.text(preview, Messages.MUTED));
        }
        if (actionMap.containsKey("skip")) {
            return Component.text("跳过", Messages.WARNING);
        }
        return Component.text(actionMap.toString(), Messages.MUTED);
    }

    private Component buildRuleTooltip(int priority, TransferRule rule, Map<String, ServerInfo> servers) {
        List<Component> lines = new ArrayList<>();
        lines.add(Component.text("#" + priority + " " + rule.getName() + (rule.isEnabled() ? " (已启用)" : " (已禁用)"),
                Messages.TEXT_PRIMARY, TextDecoration.BOLD));

        Map<String, Object> conditions = rule.getConditions();
        if (conditions != null && !conditions.isEmpty()) {
            conditions.forEach((k, v) -> lines.add(
                    Component.text(translateConditionKey(k) + ": ", Messages.MUTED)
                            .append(Component.text(formatValue(k, v, true), Messages.TEXT_SECONDARY))));
        } else {
            lines.add(Component.text("条件: 无限制 (匹配所有玩家)", Messages.MUTED));
        }

        Map<String, Object> actionMap = rule.getAction();
        if (actionMap != null && actionMap.containsKey("transfer")) {
            String target = actionMap.get("transfer") != null ? String.valueOf(actionMap.get("transfer")) : null;
            ServerInfo info = target != null ? servers.get(target) : null;
            lines.add(info != null
                    ? Component.text("动作: 转移至 " + info.getDisplayName() + " (" + info.getHost() + ":" + info.getPort() + ")", Messages.ACCENT)
                    : Component.text("动作: 转移至不存在的线路 /" + target, Messages.DANGER));
        } else if (actionMap != null && actionMap.containsKey("reject")) {
            lines.add(Component.text("动作: 拒绝连接 (" + rule.getRejectReason() + ")", Messages.DANGER));
        } else if (actionMap != null && actionMap.containsKey("skip")) {
            lines.add(Component.text("动作: 跳过自动转移", Messages.WARNING));
        }

        lines.add(Component.text("点击填充 /st check 测试", Messages.MUTED));
        return Messages.tooltip(lines);
    }

    private String summarizeConditions(Map<String, Object> conditions) {
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, Object> entry : conditions.entrySet()) {
            parts.add(entry.getKey() + "=" + formatValue(entry.getKey(), entry.getValue(), false));
        }
        return truncate(String.join(", ", parts), 34);
    }

    private String formatValue(String key, Object value, boolean detailed) {
        if (value == null) {
            return "null";
        }
        if (value instanceof List<?> list) {
            if (!detailed || list.size() > 3) {
                return list.size() + "项";
            }
            return String.join(", ", list.stream().map(String::valueOf).toList());
        }
        String text = String.valueOf(value);
        if ("uuid".equals(key) && !detailed && text.length() > 12) {
            int count = text.split("\\|").length;
            return count > 1 ? count + "个UUID" : text.substring(0, 8) + "...";
        }
        return detailed ? text : truncate(text, 20);
    }

    private void sendFooter(CommandSource source, String filter, int page, int totalPages) {
        List<Component> actions = new ArrayList<>();
        if (totalPages > 1) {
            if (page > 1) {
                actions.add(Messages.pill("上一页", "/st rules " + filter + " " + (page - 1),
                        "切换到第 " + (page - 1) + " 页", Messages.TEXT_SECONDARY));
            }
            actions.add(Component.text(page + "/" + totalPages, Messages.MUTED));
            if (page < totalPages) {
                actions.add(Messages.pill("下一页", "/st rules " + filter + " " + (page + 1),
                        "切换到第 " + (page + 1) + " 页", Messages.TEXT_SECONDARY));
            }
        }

        actions.add("enabled".equals(filter)
                ? Messages.pill("全部", "/st rules all", "显示全部规则", Messages.TEXT_SECONDARY)
                : Messages.pill("仅启用", "/st rules enabled", "仅看已启用规则", Messages.TEXT_SECONDARY));
        actions.add(Messages.pill("重载规则", "/st reload rules", "热重载 rules.conf", Messages.TEXT_SECONDARY));
        actions.add(Messages.suggestPill("诊断", "/st check ", "测试在线玩家匹配", Messages.ACCENT));

        String consoleHint = (totalPages > 1 ? "第 " + page + "/" + totalPages + " 页 | " : "")
                + "重载: /st reload rules | 诊断: /st check <玩家>";
        Messages.sendActionBar(source, actions, consoleHint);
    }

    private static String translateConditionKey(String key) {
        return switch (key) {
            case "country" -> "国家/地区";
            case "province" -> "省份/地区";
            case "isp" -> "运营商";
            case "hostname" -> "接入域名";
            case "has_history" -> "历史记录";
            case "uuid" -> "UUID";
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
        return text.length() <= maxLen ? text : text.substring(0, maxLen - 1) + "…";
    }

    private record IndexedRule(int priority, TransferRule rule) {
    }
}
