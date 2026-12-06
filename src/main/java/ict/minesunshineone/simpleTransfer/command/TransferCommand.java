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

import java.util.Map;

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
        Messages.sendPlayerSwitchFeedback(player, routeName, result);
    }

    @Override
    public boolean hasPermission(Invocation invocation) {
        Map<String, ServerInfo> servers = config.getTransferServers();
        ServerInfo route = (routeName != null && servers != null) ? servers.get(routeName) : null;
        return route != null && (!route.requiresPermission() || invocation.source().hasPermission(route.getPermission()));
    }
}
