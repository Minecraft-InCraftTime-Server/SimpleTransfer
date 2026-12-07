package ict.minesunshineone.simpleTransfer.command.subcommands;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import ict.minesunshineone.simpleTransfer.command.AbstractSubCommand;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.message.Messages;

import java.util.List;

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
        return "禁用延迟监控提醒";
    }

    @Override
    public void execute(CommandSource source, String[] args) {
        if (!(source instanceof Player player)) {
            sendError(source, "此命令只能由玩家执行！");
            return;
        }

        boolean alreadyDisabled = !connectionManager.isPingMonitorEnabled(player.getUniqueId());
        connectionManager.setPingMonitorEnabled(player.getUniqueId(), false);

        if (alreadyDisabled) {
            sendInfo(source, "延迟提醒已处于关闭状态");
        } else {
            sendInfo(source, "已关闭延迟提醒与欢迎提示，仍可随时 /st switch 切线");
        }

        Messages.sendActionBar(source, List.of(
                Messages.pill("线路", "/st list", "查看可用线路", Messages.TEXT_SECONDARY),
                Messages.pill("延迟", "/st ping", "查看实时延迟", Messages.TEXT_SECONDARY),
                Messages.pill("开提醒", "/st enable", "重新开启延迟提醒", Messages.ACCENT)), null);
    }
}
