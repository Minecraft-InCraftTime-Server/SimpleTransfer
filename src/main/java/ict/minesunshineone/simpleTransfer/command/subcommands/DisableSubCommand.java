package ict.minesunshineone.simpleTransfer.command.subcommands;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;

import ict.minesunshineone.simpleTransfer.command.AbstractSubCommand;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;

/**
 * 禁用延迟监控子命令
 */
public class DisableSubCommand extends AbstractSubCommand {

    public DisableSubCommand(ConfigManager configManager, PlayerConnectionManager connectionManager) {
        super(configManager, connectionManager);
    }

    @Override
    public String getName() {
        return "disable";
    }

    @Override
    public String getDescription() {
        return "禁用延迟监控";
    }

    @Override
    public void execute(CommandSource source, String[] args) {
        if (!(source instanceof Player player)) {
            sendError(source, "此命令只能由玩家执行！");
            return;
        }

        connectionManager.setPingMonitorEnabled(player.getUniqueId(), false);

        sendEmpty(source);
        sendPrefixed(source, "延迟监控已关闭", COLOR_ERROR);
        sendPrefixed(source, "您将不会再收到延迟警告提醒", COLOR_MUTED);
        sendEmpty(source);
    }
}
