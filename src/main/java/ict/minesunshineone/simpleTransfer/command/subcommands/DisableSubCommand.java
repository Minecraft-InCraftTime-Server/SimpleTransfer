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

        sendEmpty(source);
        if (alreadyDisabled) {
            sendInfo(source, "您的延迟监控提醒已处于关闭状态");
        } else {
            source.sendMessage(Messages.line(
                    Component.text("○ ", Messages.WARNING)
                            .append(Component.text("已关闭个人延迟监控与登录欢迎提示", Messages.TEXT_PRIMARY))));
            sendKeyValue(source, "说明", "您不会再收到高延迟警告，但仍可随时手动切换线路", Messages.MUTED);
        }

        Messages.sendActionBar(source, List.of(
                Messages.pill("可用线路", "/st list",
                        Messages.tooltip(
                                Component.text("浏览并手动切换优化线路", Messages.TEXT_PRIMARY),
                                Component.text("点击执行 /st list", Messages.ACCENT)),
                        Messages.ACCENT),
                Messages.pill("查看延迟", "/st ping",
                        Messages.tooltip(
                                Component.text("手动查看当前实时延迟", Messages.TEXT_PRIMARY),
                                Component.text("点击执行 /st ping", Messages.ACCENT)),
                        Messages.INFO),
                Messages.pill("重新开启", "/st enable",
                        Messages.tooltip(
                                Component.text("重新开启个人延迟监控与欢迎提示", Messages.TEXT_PRIMARY),
                                Component.text("点击执行 /st enable", Messages.SUCCESS)),
                        Messages.SUCCESS)),
                null);
        sendEmpty(source);
    }
}
