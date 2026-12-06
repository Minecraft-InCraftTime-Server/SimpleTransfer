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
 * 帮助子命令
 * 展示分组化、可点击、带悬浮详情的命令面板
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

        sendEmpty(source);
        sendHeader(source, "命令菜单", "别名 /st · /transfer");

        sendSection(source, "线路与延迟");
        showCommand(source, "/st list", "/st list", false,
                "查看可用线路并一键切换", "所有人可用", interactive, false);
        showCommand(source, "/st ping", "/st ping", false,
                "查看实时延迟与分位统计", "所有人可用", interactive, false);
        showCommand(source, "/st enable", "/st enable", false,
                "开启个人延迟警告与欢迎提示", "所有人可用", interactive, false);
        showCommand(source, "/st disable", "/st disable", false,
                "关闭个人延迟警告与欢迎提示", "所有人可用", interactive, false);
        showCommand(source, "/st help", "/st help", false,
                "显示此命令帮助菜单", "所有人可用", interactive, false);

        if (admin) {
            sendSection(source, "管理与诊断", "simpletransfer.admin");
            showCommand(source, "/st status [玩家]", "/st status", false,
                    "插件总览面板或查看指定玩家状态", "simpletransfer.admin", interactive, true);
            showCommand(source, "/st rules [过滤|页码]", "/st rules", false,
                    "查看路由规则优先级、条件与动作", "simpletransfer.admin", interactive, true);
            showCommand(source, "/st check [玩家]", "/st check ", true,
                    "预览玩家登录路由决策（只读诊断）", "simpletransfer.admin", interactive, true);
            showCommand(source, "/st transfer <玩家> <线路>", "/st transfer ", true,
                    "手动切换在线玩家或更新离线历史线路", "simpletransfer.admin", interactive, true);
            showCommand(source, "/st reload [all|config|rules]", "/st reload", false,
                    "热重载插件配置、路由规则与命令", "simpletransfer.admin", interactive, true);
        }

        sendDivider(source);

        List<Component> actions = new ArrayList<>();
        actions.add(Messages.pill("可用线路", "/st list",
                Messages.tooltip(
                        Component.text("查看所有可用优化线路", Messages.TEXT_PRIMARY),
                        Component.text("点击执行 /st list", Messages.ACCENT)),
                Messages.ACCENT));
        actions.add(Messages.pill("延迟状态", "/st ping",
                Messages.tooltip(
                        Component.text("查看实时延迟与采样统计", Messages.TEXT_PRIMARY),
                        Component.text("点击执行 /st ping", Messages.ACCENT)),
                Messages.SUCCESS));
        if (admin) {
            actions.add(Messages.pill("插件总览", "/st status",
                    Messages.tooltip(
                            Component.text("查看插件运行仪表盘", Messages.TEXT_PRIMARY),
                            Component.text("点击执行 /st status", Messages.ACCENT)),
                    Messages.INFO));
            actions.add(Messages.pill("路由规则", "/st rules",
                    Messages.tooltip(
                            Component.text("查看已配置的路由规则", Messages.TEXT_PRIMARY),
                            Component.text("点击执行 /st rules", Messages.ACCENT)),
                    Messages.WARNING));
        }

        Messages.sendActionBar(source, actions,
                "直接输入 /<线路名> 可快速切换 · 别名 /simpletransfer /st /transfer");
        sendEmpty(source);
    }

    private void showCommand(CommandSource source, String usage, String clickCommand, boolean suggestOnly,
                             String description, String permission, boolean interactive, boolean adminCmd) {
        Component cmdText = Component.text(usage, adminCmd ? Messages.WARNING : Messages.ACCENT);
        if (interactive) {
            ClickEvent click = suggestOnly
                    ? ClickEvent.suggestCommand(clickCommand)
                    : ClickEvent.runCommand(clickCommand);
            Component hover = Messages.tooltip(
                    Component.text(usage, adminCmd ? Messages.WARNING : Messages.ACCENT),
                    Component.text(description, Messages.TEXT_PRIMARY),
                    Component.text("权限: ", Messages.MUTED).append(Component.text(permission, Messages.INFO)),
                    Component.text(suggestOnly ? "点击填入聊天框" : "点击立即执行", Messages.SUCCESS));
            cmdText = cmdText.clickEvent(click).hoverEvent(HoverEvent.showText(hover));
        }

        source.sendMessage(Component.text()
                .append(Component.text("   "))
                .append(cmdText)
                .append(Component.text(" · ", Messages.CHROME))
                .append(Component.text(description, Messages.TEXT_SECONDARY))
                .build());
    }
}
