package ict.minesunshineone.simpleTransfer.command.subcommands;

import com.velocitypowered.api.command.CommandSource;

import ict.minesunshineone.simpleTransfer.command.AbstractSubCommand;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * 规则列表子命令（管理员专用）
 */
public class RulesSubCommand extends AbstractSubCommand {

    public RulesSubCommand(ConfigManager configManager, PlayerConnectionManager connectionManager) {
        super(configManager, connectionManager);
    }

    @Override
    public String getName() {
        return "rules";
    }

    @Override
    public String getDescription() {
        return "查看路由规则列表";
    }

    @Override
    public boolean isAdminOnly() {
        return true;
    }

    @Override
    public void execute(CommandSource source, String[] args) {
        var rules = configManager.getTransferRules();
        long enabledCount = rules.stream().filter(rule -> rule.isEnabled()).count();

        sendEmpty(source);
        source.sendMessage(Component.text()
                .append(Component.text("路由规则列表", COLOR_TITLE))
                .append(Component.text(" (共 ", NamedTextColor.GRAY))
                .append(Component.text(String.valueOf(rules.size()), COLOR_WARNING))
                .append(Component.text(" 条，", NamedTextColor.GRAY))
                .append(Component.text(String.valueOf(enabledCount), NamedTextColor.GREEN))
                .append(Component.text(" 已启用)", NamedTextColor.GRAY))
                .build());
        sendEmpty(source);

        if (rules.isEmpty()) {
            source.sendMessage(Component.text()
                    .append(Component.text(" ➤ ", COLOR_ERROR))
                    .append(Component.text("未配置任何规则", NamedTextColor.GRAY))
                    .build());
            sendEmpty(source);
            return;
        }

        int index = 1;
        for (var rule : rules) {
            showRuleEntry(source, rule, index++);
        }

        source.sendMessage(Component.text()
                .append(Component.text("提示: ", COLOR_WARNING))
                .append(Component.text("可使用 ", NamedTextColor.GRAY))
                .append(Component.text("/st reload rules", NamedTextColor.WHITE))
                .append(Component.text(" 热重载规则文件", NamedTextColor.GRAY))
                .build());
        sendEmpty(source);
    }

    private void showRuleEntry(CommandSource source, ict.minesunshineone.simpleTransfer.config.TransferRule rule,
            int index) {
        // 规则序号和状态
        source.sendMessage(Component.text()
                .append(Component.text(String.format("%2d. ", index), NamedTextColor.GRAY))
                .append(Component.text(rule.isEnabled() ? "✓ " : "✗ ",
                        rule.isEnabled() ? NamedTextColor.GREEN : NamedTextColor.RED))
                .append(Component.text(rule.getName(),
                        rule.isEnabled() ? NamedTextColor.WHITE : NamedTextColor.GRAY))
                .build());

        // 规则条件
        if (!rule.getConditions().isEmpty()) {
            var conditionText = Component.text()
                    .append(Component.text("     条件: ", NamedTextColor.DARK_GRAY));

            boolean first = true;
            for (var entry : rule.getConditions().entrySet()) {
                if (!first) {
                    conditionText.append(Component.text(", ", NamedTextColor.GRAY));
                }
                conditionText.append(Component.text(entry.getKey(), COLOR_INFO))
                        .append(Component.text("=", NamedTextColor.GRAY))
                        .append(Component.text(String.valueOf(entry.getValue()), COLOR_WARNING));
                first = false;
            }
            source.sendMessage(conditionText.build());
        }

        // 规则动作
        if (!rule.getAction().isEmpty()) {
            var actionText = Component.text()
                    .append(Component.text("     动作: ", NamedTextColor.DARK_GRAY));

            if (rule.getAction().containsKey("transfer")) {
                actionText.append(Component.text("转移到 ", NamedTextColor.GRAY))
                        .append(Component.text(String.valueOf(rule.getAction().get("transfer")),
                                NamedTextColor.GREEN));
            } else if (rule.getAction().containsKey("skip")) {
                actionText.append(Component.text("跳过", NamedTextColor.YELLOW));
            } else {
                actionText.append(Component.text(rule.getAction().toString(), NamedTextColor.GRAY));
            }
            source.sendMessage(actionText.build());
        }

        sendEmpty(source);
    }
}
