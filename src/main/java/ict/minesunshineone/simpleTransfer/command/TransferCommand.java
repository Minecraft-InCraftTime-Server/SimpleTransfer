package ict.minesunshineone.simpleTransfer.command;

import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.connection.TransferService;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import ict.minesunshineone.simpleTransfer.message.Messages;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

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
        if (!(invocation.source() instanceof Player player)) {
            invocation.source().sendMessage(Component.text("此命令只能由玩家执行", NamedTextColor.RED));
            return;
        }
        TransferService.Result result = connections.transfer(player, routeName, false);
        if (result == TransferService.Result.SUBMITTED) {
            return;
        }
        Messages.send(player, Messages.transferResult(result), NamedTextColor.YELLOW);
        if (result == TransferService.Result.DENIED || result == TransferService.Result.UNAVAILABLE) {
            player.sendMessage(Messages.line(Messages.action("查看可用线路", "/st list", "重新选择有权限的线路")));
        }
    }

    @Override
    public boolean hasPermission(Invocation invocation) {
        ServerInfo route = config.getTransferServers().get(routeName);
        return route != null && (!route.requiresPermission() || invocation.source().hasPermission(route.getPermission()));
    }
}
