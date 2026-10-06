package ict.minesunshineone.simpleTransfer.command.subcommands;

import java.util.List;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;

import ict.minesunshineone.simpleTransfer.command.AbstractSubCommand;
import ict.minesunshineone.simpleTransfer.command.CommandRegistry;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * 重载配置子命令（管理员专用）
 */
public class ReloadSubCommand extends AbstractSubCommand {

    private final CommandRegistry commandRegistry;

    public ReloadSubCommand(ConfigManager configManager, PlayerConnectionManager connectionManager,
            CommandRegistry commandRegistry) {
        super(configManager, connectionManager);
        this.commandRegistry = commandRegistry;
    }

    @Override
    public String getName() {
        return "reload";
    }

    @Override
    public String getDescription() {
        return "重载插件配置/规则";
    }

    @Override
    public String getUsage() {
        return "/st reload [rules|config|all]";
    }

    @Override
    public boolean isAdminOnly() {
        return true;
    }

    @Override
    public List<String> suggest(CommandSource source, String[] args) {
        if (args.length == 1 && isAdmin(source)) {
            String input = args[0].toLowerCase();
            return List.of("config", "rules", "all").stream()
                    .filter(s -> s.startsWith(input))
                    .toList();
        }
        return List.of();
    }

    @Override
    public void execute(CommandSource source, String[] args) {
        // 权限检查
        if (source instanceof Player && !isAdmin(source)) {
            sendError(source, "您没有权限执行此命令!");
            return;
        }

        String reloadType = args.length > 0 ? args[0].toLowerCase() : "all";

        if (!List.of("config", "rules", "all").contains(reloadType)) {
            sendError(source, "用法: " + getUsage());
            return;
        }

        sendEmpty(source);
        source.sendMessage(Component.text()
                .append(Component.text("⚙ ", COLOR_WARNING))
                .append(Component.text("正在重载", COLOR_WARNING))
                .append(Component.text(switch (reloadType) {
                    case "config" -> "配置文件";
                    case "rules" -> "路由规则";
                    default -> "配置和规则";
                }, COLOR_WARNING))
                .append(Component.text("...", COLOR_WARNING))
                .build());
        sendEmpty(source);

        boolean reloadConfigFile = reloadType.equals("config") || reloadType.equals("all");
        boolean reloadRulesFile = reloadType.equals("rules");

        // 重新加载配置
        if (reloadConfigFile) {
            if (!configManager.loadConfig()) {
                sendError(source, "配置加载失败，已保留旧配置，请检查控制台");
                return;
            }
            sendPrefixed(source, "配置文件已重载", COLOR_SUCCESS);
        }

        // 重新加载规则
        if (reloadRulesFile) {
            if (!configManager.reloadRules()) {
                sendError(source, "规则加载失败，已保留旧规则，请检查控制台");
                return;
            }
            source.sendMessage(Component.text()
                    .append(Component.text(" ➤ ", COLOR_PRIMARY))
                    .append(Component.text("路由规则已重载 (", COLOR_SUCCESS))
                    .append(Component.text(String.valueOf(configManager.getTransferRules().size()), COLOR_WARNING))
                    .append(Component.text(" 条规则)", COLOR_SUCCESS))
                    .build());
        } else if (reloadConfigFile) {
            source.sendMessage(Component.text()
                    .append(Component.text(" ➤ ", COLOR_PRIMARY))
                    .append(Component.text("路由规则已重载 (", COLOR_SUCCESS))
                    .append(Component.text(String.valueOf(configManager.getTransferRules().size()), COLOR_WARNING))
                    .append(Component.text(" 条规则)", COLOR_SUCCESS))
                    .append(Component.text(" [随配置重载]", NamedTextColor.GRAY))
                    .build());
        }

        // 重新加载命令
        if (reloadConfigFile) {
            commandRegistry.reloadCommands();
            sendPrefixed(source, "命令已重新注册", COLOR_SUCCESS);
        }

        sendEmpty(source);
        showNewConfigDetails(source);
    }

    private void showNewConfigDetails(CommandSource source) {
        source.sendMessage(Component.text("新配置详情", COLOR_TITLE));
        sendEmpty(source);

        sendKeyValue(source, "延迟阈值: ", configManager.getPingThreshold() + "ms", COLOR_WARNING);
        sendKeyValue(source, "延迟监控: ",
                configManager.isPingMonitorEnabled() ? "已启用" : "已禁用",
                configManager.isPingMonitorEnabled() ? NamedTextColor.GREEN : NamedTextColor.RED);
        sendKeyValue(source, "线路数量: ",
                String.valueOf(configManager.getTransferServers().size()), COLOR_WARNING);
        sendKeyValue(source, "可用命令: ",
                String.join(", ", configManager.getTransferServers().keySet()), COLOR_INFO);

        source.sendMessage(Component.text()
                .append(Component.text(" ➤ ", COLOR_PRIMARY))
                .append(Component.text("路由规则: ", NamedTextColor.WHITE))
                .append(Component.text(configManager.getTransferRules().size() + " 条", COLOR_WARNING))
                .append(Component.text(" (", NamedTextColor.GRAY))
                .append(Component.text(
                        String.valueOf(configManager.getTransferRules().stream()
                                .filter(rule -> rule.isEnabled()).count()),
                        NamedTextColor.GREEN))
                .append(Component.text(" 已启用)", NamedTextColor.GRAY))
                .build());

        sendEmpty(source);
        sendSuccess(source, "重载完成！");
        sendEmpty(source);
    }
}
