package ict.minesunshineone.simpleTransfer.command.subcommands;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import ict.minesunshineone.simpleTransfer.command.AbstractSubCommand;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.message.Messages;

import java.util.List;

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
        return "启用延迟监控提醒";
    }

    @Override
    public void execute(CommandSource source, String[] args) {
        if (!(source instanceof Player player)) {
            sendError(source, "此命令只能由玩家执行！");
            return;
        }

        boolean alreadyEnabled = connectionManager.isPingMonitorEnabled(player.getUniqueId());
        connectionManager.setPingMonitorEnabled(player.getUniqueId(), true);

        if (alreadyEnabled) {
            sendInfo(source, "延迟提醒已处于开启状态（阈值 " + configManager.getPingThreshold() + "ms）");
        } else {
            sendSuccess(source, "已开启延迟提醒与欢迎提示（阈值 " + configManager.getPingThreshold() + "ms）");
        }

        if (!configManager.isPingMonitorEnabled()) {
            sendWarn(source, "全局延迟采样当前已暂停，恢复后自动生效");
        }

        Messages.sendActionBar(source, List.of(
                Messages.pill("延迟", "/st ping", "查看实时延迟", Messages.TEXT_SECONDARY),
                Messages.pill("线路", "/st list", "查看可用线路", Messages.TEXT_SECONDARY),
                Messages.pill("关提醒", "/st disable", "关闭个人延迟提醒", Messages.MUTED)), null);
    }
}
