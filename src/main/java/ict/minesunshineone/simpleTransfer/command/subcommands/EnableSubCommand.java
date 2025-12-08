package ict.minesunshineone.simpleTransfer.command.subcommands;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;

import ict.minesunshineone.simpleTransfer.command.AbstractSubCommand;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;

/**
 * 启用延迟监控子命令
 */
public class EnableSubCommand extends AbstractSubCommand {

    public EnableSubCommand(ConfigManager configManager, PlayerConnectionManager connectionManager) {
        super(configManager, connectionManager);
    }

    @Override
    public String getName() {
        return "enable";
    }

    @Override
    public String getDescription() {
        return "启用延迟监控";
    }

    @Override
    public void execute(CommandSource source, String[] args) {
        if (!(source instanceof Player player)) {
            sendError(source, "此命令只能由玩家执行！");
            return;
        }

        connectionManager.setPingMonitorEnabled(player.getUniqueId(), true);

        sendEmpty(source);
        sendPrefixed(source, "延迟监控已启用", COLOR_SUCCESS);
        sendPrefixed(source, "系统将监控您的网络延迟并在延迟过高时提醒您", COLOR_MUTED);
        sendEmpty(source);
    }
}
