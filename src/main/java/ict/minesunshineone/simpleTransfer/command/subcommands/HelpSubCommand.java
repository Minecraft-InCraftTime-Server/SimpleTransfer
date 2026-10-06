package ict.minesunshineone.simpleTransfer.command.subcommands;

import com.velocitypowered.api.command.CommandSource;

import ict.minesunshineone.simpleTransfer.command.AbstractSubCommand;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * 帮助子命令
 * 显示所有可用命令的帮助信息
 */
public class HelpSubCommand extends AbstractSubCommand {

    public HelpSubCommand(ConfigManager configManager, PlayerConnectionManager connectionManager) {
        super(configManager, connectionManager);
    }

    @Override
    public String getName() {
        return "help";
    }

    @Override
    public String getDescription() {
        return "显示帮助信息";
    }

    @Override
    public void execute(CommandSource source, String[] args) {
        boolean isAdmin = isAdmin(source);

        // 标题
        sendEmpty(source);
        source.sendMessage(Component.text()
                .append(Component.text("Simple", COLOR_PRIMARY))
                .append(Component.text("Transfer", COLOR_INFO))
                .append(Component.text(" 帮助菜单", COLOR_TITLE))
                .build());
        sendEmpty(source);

        // 基础命令
        showCommand(source, "/st help", "显示帮助信息");
        showCommand(source, "/st list", "查看所有可用线路");
        showCommand(source, "/st ping", "查看当前延迟状态");
        showCommand(source, "/st enable", "启用延迟监控");
        showCommand(source, "/st disable", "禁用延迟监控");

        // 管理员命令
        if (isAdmin) {
            showCommand(source, "/st reload [rules|config|all]", "重载插件配置/规则");
            showCommand(source, "/st rules", "查看路由规则列表");

            sendEmpty(source);
            source.sendMessage(Component.text()
                    .append(Component.text("✦ ", NamedTextColor.GOLD))
                    .append(Component.text("管理员命令", COLOR_WARNING))
                    .build());
            sendEmpty(source);

            showAdminCommand(source, "/st check [玩家]", "预览规则和自动转移校验，不执行转移");
            showAdminCommand(source, "/st status <玩家>", "查看玩家状态");
            showAdminCommand(source, "/st transfer <玩家> <线路>", "手动转移玩家线路");
        }

        sendEmpty(source);
    }

    private void showCommand(CommandSource source, String command, String description) {
        source.sendMessage(Component.text()
                .append(Component.text(" ➤ ", COLOR_PRIMARY))
                .append(Component.text(command, NamedTextColor.WHITE))
                .append(Component.text(" - ", COLOR_MUTED))
                .append(Component.text(description, COLOR_INFO))
                .build());
    }

    private void showAdminCommand(CommandSource source, String command, String description) {
        source.sendMessage(Component.text()
                .append(Component.text(" ➤ ", COLOR_WARNING))
                .append(Component.text(command, NamedTextColor.WHITE))
                .append(Component.text(" - ", COLOR_MUTED))
                .append(Component.text(description, COLOR_WARNING))
                .build());
    }
}
