package ict.minesunshineone.simpleTransfer.command.subcommands;

import com.velocitypowered.api.command.CommandSource;
import ict.minesunshineone.simpleTransfer.command.AbstractSubCommand;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.message.Messages;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * 帮助子命令：简约配色，一行一条命令，无杂点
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
        return "显示命令帮助菜单";
    }

    @Override
    public void execute(CommandSource source, String[] args) {
        boolean admin = isAdmin(source);
        boolean interactive = isInteractive(source);

        sendHeader(source, "命令帮助", "/st 或 /transfer");

        sendCmdLine(source, "/st list", "查看可用线路", "/st list", false, "所有人可用", interactive);
        sendCmdLine(source, "/st switch <线路>", "切换线路 (别名 go/to 或 /<线路>)", "/st switch ", true, "所有人可用", interactive);
        sendCmdLine(source, "/st ping", "查看延迟状态与统计", "/st ping", false, "所有人可用", interactive);
        sendCmdLine(source, "/st enable | /st disable", "开启或关闭延迟提醒", "/st disable", false, "所有人可用", interactive);

        if (admin) {
            sendDivider(source);
            sendCmdLine(source, "/st status [玩家]", "查看运行总览或玩家状态", "/st status", false, "simpletransfer.admin", interactive);
            sendCmdLine(source, "/st rules [过滤|页码]", "查看路由规则", "/st rules", false, "simpletransfer.admin", interactive);
            sendCmdLine(source, "/st check [玩家]", "预览路由决策 (只读)", "/st check ", true, "simpletransfer.admin", interactive);
            sendCmdLine(source, "/st transfer <玩家> <线路>", "手动切线或更新离线线路", "/st transfer ", true, "simpletransfer.admin", interactive);
            sendCmdLine(source, "/st reload [all|config|rules]", "热重载配置与规则", "/st reload", false, "simpletransfer.admin", interactive);
        }

        List<Component> actions = new ArrayList<>();
        actions.add(Messages.pill("可用线路", "/st list", "查看并切换可用线路", Messages.ACCENT));
        actions.add(Messages.pill("查看延迟", "/st ping", "查看实时延迟", Messages.TEXT_SECONDARY));
        if (admin) {
            actions.add(Messages.pill("运行总览", "/st status", "查看插件运行总览", Messages.TEXT_SECONDARY));
        }

        Messages.sendActionBar(source, actions, "快速切线: /st switch <线路> 或 /<线路>");
    }

    private void sendCmdLine(CommandSource source, String label, String desc, String clickCommand,
                             boolean suggestOnly, String note, boolean interactive) {
        Component cmd = Component.text(label, Messages.ACCENT);
        if (interactive) {
            ClickEvent click = suggestOnly
                    ? ClickEvent.suggestCommand(clickCommand)
                    : ClickEvent.runCommand(clickCommand);
            Component hover = Messages.tooltip(
                    Component.text(label, Messages.TEXT_PRIMARY),
                    Component.text(desc + " (" + note + ")", Messages.TEXT_SECONDARY),
                    Component.text(suggestOnly ? "点击填入聊天框" : "点击立即执行", Messages.ACCENT));
            cmd = cmd.clickEvent(click).hoverEvent(HoverEvent.showText(hover));
        }
        source.sendMessage(cmd
                .append(Component.text(" - ", Messages.CHROME))
                .append(Component.text(desc, Messages.TEXT_SECONDARY)));
    }
}
