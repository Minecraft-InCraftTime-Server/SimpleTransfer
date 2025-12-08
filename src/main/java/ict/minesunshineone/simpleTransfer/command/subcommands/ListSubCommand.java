package ict.minesunshineone.simpleTransfer.command.subcommands;

import java.util.Map;
import java.util.stream.Collectors;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;

import ict.minesunshineone.simpleTransfer.command.AbstractSubCommand;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * 列表子命令
 * 显示所有可用的服务器线路
 */
public class ListSubCommand extends AbstractSubCommand {

    public ListSubCommand(ConfigManager configManager, PlayerConnectionManager connectionManager) {
        super(configManager, connectionManager);
    }

    @Override
    public String getName() {
        return "list";
    }

    @Override
    public String getDescription() {
        return "查看所有可用线路";
    }

    @Override
    public void execute(CommandSource source, String[] args) {
        sendEmpty(source);
        sendTitle(source, "可用优化线路");
        sendEmpty(source);

        // 获取玩家当前线路
        String currentRoute = null;
        if (source instanceof Player player) {
            currentRoute = connectionManager.getCurrentRoute(player.getUniqueId());
        }

        Map<String, ServerInfo> servers = configManager.getTransferServers();

        // 如果是玩家，过滤出有权限的线路
        Map<String, ServerInfo> visibleServers = servers;
        if (source instanceof Player player) {
            visibleServers = servers.entrySet().stream()
                    .filter(entry -> {
                        ServerInfo serverInfo = entry.getValue();
                        if (serverInfo.requiresPermission()) {
                            return player.hasPermission(serverInfo.getPermission());
                        }
                        return true;
                    })
                    .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        }

        if (visibleServers.isEmpty()) {
            sendError(source, "当前没有配置任何线路");
        } else {
            String finalCurrentRoute = currentRoute;
            visibleServers.forEach((command, serverInfo) -> {
                boolean isCurrent = command.equals(finalCurrentRoute);
                showServerEntry(source, command, serverInfo, isCurrent);
            });
        }

        sendEmpty(source);
    }

    private void showServerEntry(CommandSource source, String command, ServerInfo serverInfo, boolean isCurrent) {
        // 显示线路
        Component message = Component.text()
                .append(Component.text(isCurrent ? " 📍 " : " ◆ ",
                        isCurrent ? COLOR_SUCCESS : NamedTextColor.GOLD))
                .append(Component.text("[" + command.toUpperCase() + "] ", COLOR_PRIMARY))
                .append(Component.text(serverInfo.getDescription(), NamedTextColor.WHITE))
                .append(isCurrent ? Component.text(" (您在这里)", COLOR_SUCCESS) : Component.empty())
                .build();

        source.sendMessage(message);
        source.sendMessage(Component.text()
                .append(Component.text("   └─ ", COLOR_MUTED))
                .append(Component.text("命令: ", COLOR_MUTED))
                .append(Component.text("/" + command, COLOR_SUCCESS))
                .build());
    }
}
