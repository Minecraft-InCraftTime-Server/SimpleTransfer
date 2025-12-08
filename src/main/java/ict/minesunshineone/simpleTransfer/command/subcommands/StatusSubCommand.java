package ict.minesunshineone.simpleTransfer.command.subcommands;

import java.util.List;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;

import ict.minesunshineone.simpleTransfer.command.AbstractSubCommand;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import net.kyori.adventure.text.Component;

/**
 * 玩家状态查看子命令（管理员专用）
 */
public class StatusSubCommand extends AbstractSubCommand {

    private final ProxyServer server;

    public StatusSubCommand(ConfigManager configManager, PlayerConnectionManager connectionManager,
            ProxyServer server) {
        super(configManager, connectionManager);
        this.server = server;
    }

    @Override
    public String getName() {
        return "status";
    }

    @Override
    public String getDescription() {
        return "查看玩家状态";
    }

    @Override
    public String getUsage() {
        return "/st status <玩家>";
    }

    @Override
    public boolean isAdminOnly() {
        return true;
    }

    @Override
    public List<String> suggest(CommandSource source, String[] args) {
        if (args.length == 1 && isAdmin(source)) {
            String input = args[0].toLowerCase();
            return server.getAllPlayers().stream()
                    .map(Player::getUsername)
                    .filter(name -> name.toLowerCase().startsWith(input))
                    .sorted()
                    .toList();
        }
        return List.of();
    }

    @Override
    public void execute(CommandSource source, String[] args) {
        // 权限检查
        if (!isAdmin(source)) {
            sendError(source, "您没有权限使用此命令！");
            return;
        }

        if (args.length < 1) {
            sendError(source, "用法: /st status <玩家名>");
            return;
        }

        String playerName = args[0];
        Player targetPlayer = server.getPlayer(playerName).orElse(null);

        if (targetPlayer == null) {
            sendError(source, "玩家 " + playerName + " 不在线或不存在！");
            return;
        }

        // 获取玩家信息
        String playerStatus = connectionManager.getPlayerStatusInfo(targetPlayer);

        sendEmpty(source);
        source.sendMessage(Component.text()
                .append(Component.text("玩家状态信息", COLOR_TITLE))
                .append(Component.text(" - ", COLOR_MUTED))
                .append(Component.text(targetPlayer.getUsername(), COLOR_SUCCESS))
                .build());
        sendEmpty(source);

        // 解析并显示玩家状态
        source.sendMessage(Component.text(playerStatus));

        sendEmpty(source);
    }
}
