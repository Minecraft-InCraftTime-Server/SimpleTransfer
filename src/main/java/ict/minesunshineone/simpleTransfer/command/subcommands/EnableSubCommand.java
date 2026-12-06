package ict.minesunshineone.simpleTransfer.command.subcommands;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import ict.minesunshineone.simpleTransfer.command.AbstractSubCommand;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.message.Messages;
import net.kyori.adventure.text.Component;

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

        sendEmpty(source);
        if (alreadyEnabled) {
            sendInfo(source, "您的延迟监控提醒已处于开启状态（告警阈值 " + configManager.getPingThreshold() + "ms）");
        } else {
            sendSuccess(source, "已开启个人延迟监控与登录欢迎提示");
            sendKeyValue(source, "提醒规则",
                    "延迟持续高于 " + configManager.getPingThreshold() + "ms 时将在聊天框推荐更优线路",
                    Messages.TEXT_SECONDARY);
        }

        if (!configManager.isPingMonitorEnabled()) {
            sendWarn(source, "提示：服务器当前已全局暂停延迟采样，恢复后您的设置将自动生效");
        }

        Messages.sendActionBar(source, List.of(
                Messages.pill("查看延迟", "/st ping",
                        Messages.tooltip(
                                Component.text("查看当前实时延迟与统计", Messages.TEXT_PRIMARY),
                                Component.text("点击执行 /st ping", Messages.ACCENT)),
                        Messages.ACCENT),
                Messages.pill("可用线路", "/st list",
                        Messages.tooltip(
                                Component.text("浏览并切换优化线路", Messages.TEXT_PRIMARY),
                                Component.text("点击执行 /st list", Messages.ACCENT)),
                        Messages.SUCCESS),
                Messages.pill("关闭提醒", "/st disable",
                        Messages.tooltip(
                                Component.text("关闭个人延迟警告与欢迎提示", Messages.TEXT_PRIMARY),
                                Component.text("点击执行 /st disable", Messages.MUTED)),
                        Messages.MUTED)),
                null);
        sendEmpty(source);
    }
}
