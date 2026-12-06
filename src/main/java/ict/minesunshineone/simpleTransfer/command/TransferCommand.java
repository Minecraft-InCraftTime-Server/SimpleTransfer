package ict.minesunshineone.simpleTransfer.command;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.connection.TransferService;
import ict.minesunshineone.simpleTransfer.message.Messages;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import net.kyori.adventure.text.Component;

import java.util.List;

/**
 * 线路快捷传送命令（/<route>）
 */
public final class TransferCommand implements SimpleCommand {
    private final String routeName;
    private final ConfigManager config;
    private final PlayerConnectionManager connections;

    public TransferCommand(String routeName, ConfigManager config, PlayerConnectionManager connections) {
        this.routeName = routeName;
        this.config = config;
        this.connections = connections;
    }

    @Override
    public void execute(Invocation invocation) {
        CommandSource source = invocation.source();
        if (!(source instanceof Player player)) {
            source.sendMessage(Messages.errorLine("此命令只能由玩家执行"));
            source.sendMessage(Component.text("   管理员请使用: ", Messages.MUTED)
                    .append(Component.text("/st transfer <玩家> " + routeName, Messages.INFO)));
            return;
        }

        TransferService.Result result = connections.transfer(player, routeName, false);
        if (result == TransferService.Result.SUBMITTED) {
            return;
        }

        if (result == TransferService.Result.ALREADY_CONNECTED) {
            player.sendMessage(Messages.infoLine(Messages.transferResult(result)));
            Messages.sendActionBar(player, List.of(
                    Messages.pill("切换其他线路", "/st list",
                            Messages.tooltip(
                                    Component.text("浏览其他可用线路", Messages.TEXT_PRIMARY),
                                    Component.text("点击执行 /st list", Messages.ACCENT)),
                            Messages.ACCENT),
                    Messages.pill("查看延迟", "/st ping",
                            Messages.tooltip(
                                    Component.text("查看当前线路实时延迟与统计", Messages.TEXT_PRIMARY),
                                    Component.text("点击执行 /st ping", Messages.ACCENT)),
                            Messages.SUCCESS)), null);
            return;
        }

        if (result == TransferService.Result.BUSY || result == TransferService.Result.FAILED) {
            player.sendMessage(Messages.warnLine(Messages.transferResult(result)));
            Messages.sendActionBar(player, List.of(
                    Messages.pill("重试切换", "/" + routeName,
                            Messages.tooltip(
                                    Component.text("重新尝试切换到 /" + routeName, Messages.TEXT_PRIMARY),
                                    Component.text("点击执行 /" + routeName, Messages.WARNING)),
                            Messages.WARNING),
                    Messages.pill("可用线路", "/st list",
                            Messages.tooltip(
                                    Component.text("查看其他可用线路", Messages.TEXT_PRIMARY),
                                    Component.text("点击执行 /st list", Messages.ACCENT)),
                            Messages.ACCENT)), null);
            return;
        }

        player.sendMessage(Messages.errorLine(Messages.transferResult(result)));
        if (result == TransferService.Result.DENIED || result == TransferService.Result.UNAVAILABLE) {
            Messages.sendActionBar(player, List.of(
                    Messages.pill("查看可用线路", "/st list",
                            Messages.tooltip(
                                    Component.text("重新选择有权限的可用线路", Messages.TEXT_PRIMARY),
                                    Component.text("点击执行 /st list", Messages.ACCENT)),
                            Messages.ACCENT)), null);
        }
    }

    @Override
    public List<String> suggest(Invocation invocation) {
        return List.of();
    }

    @Override
    public boolean hasPermission(Invocation invocation) {
        if (routeName == null) {
            return false;
        }
        var servers = config.getTransferServers();
        ServerInfo route = servers != null ? servers.get(routeName) : null;
        return route != null && (!route.requiresPermission() || invocation.source().hasPermission(route.getPermission()));
    }
}
