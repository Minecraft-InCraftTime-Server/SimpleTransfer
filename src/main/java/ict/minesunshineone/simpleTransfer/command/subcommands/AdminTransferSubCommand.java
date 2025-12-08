package ict.minesunshineone.simpleTransfer.command.subcommands;

import java.util.List;
import java.util.UUID;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;

import ict.minesunshineone.simpleTransfer.SimpleTransfer;
import ict.minesunshineone.simpleTransfer.command.AbstractSubCommand;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * 管理员转移玩家子命令
 */
public class AdminTransferSubCommand extends AbstractSubCommand {

    private final ProxyServer server;
    private final SimpleTransfer plugin;

    public AdminTransferSubCommand(ConfigManager configManager, PlayerConnectionManager connectionManager,
            ProxyServer server, SimpleTransfer plugin) {
        super(configManager, connectionManager);
        this.server = server;
        this.plugin = plugin;
    }

    @Override
    public String getName() {
        return "transfer";
    }

    @Override
    public String getDescription() {
        return "手动转移玩家线路";
    }

    @Override
    public String getUsage() {
        return "/st transfer <玩家> <线路>";
    }

    @Override
    public boolean isAdminOnly() {
        return true;
    }

    @Override
    public List<String> suggest(CommandSource source, String[] args) {
        if (!isAdmin(source)) {
            return List.of();
        }

        if (args.length == 1) {
            // 玩家名补全
            String input = args[0].toLowerCase();
            return server.getAllPlayers().stream()
                    .map(Player::getUsername)
                    .filter(name -> name.toLowerCase().startsWith(input))
                    .sorted()
                    .toList();
        } else if (args.length == 2) {
            // 线路名补全
            String input = args[1].toLowerCase();
            return configManager.getTransferServers().keySet().stream()
                    .filter(route -> route.toLowerCase().startsWith(input))
                    .sorted()
                    .toList();
        }

        return List.of();
    }

    @Override
    public void execute(CommandSource source, String[] args) {
        if (!isAdmin(source)) {
            sendError(source, "您没有权限使用此命令！");
            return;
        }

        if (args.length < 2) {
            sendError(source, "用法: /st transfer <玩家名或UUID> <线路>");
            source.sendMessage(Component.text()
                    .append(Component.text(" ➤ ", COLOR_PRIMARY))
                    .append(Component.text("可用线路: ", NamedTextColor.WHITE))
                    .append(Component.text(
                            String.join(", ", configManager.getTransferServers().keySet()), COLOR_INFO))
                    .build());
            return;
        }

        String targetInput = args[0];
        String routeName = args[1].toLowerCase();

        ServerInfo serverInfo = configManager.getTransferServers().get(routeName);

        if (serverInfo == null) {
            sendError(source, "线路 " + routeName + " 不存在！");
            source.sendMessage(Component.text()
                    .append(Component.text(" ➤ ", COLOR_PRIMARY))
                    .append(Component.text("可用线路: ", NamedTextColor.WHITE))
                    .append(Component.text(
                            String.join(", ", configManager.getTransferServers().keySet()), COLOR_INFO))
                    .build());
            return;
        }

        Player onlinePlayer = server.getPlayer(targetInput).orElse(null);

        if (onlinePlayer != null) {
            handleOnlinePlayerTransfer(source, onlinePlayer, routeName, serverInfo);
        } else {
            handleOfflinePlayerTransfer(source, targetInput, routeName, serverInfo);
        }
    }

    private void handleOnlinePlayerTransfer(CommandSource source, Player onlinePlayer,
            String routeName, ServerInfo serverInfo) {
        // 若在线玩家为 Geyser/Floodgate（Bedrock）连接，则跳过处理
        if (connectionManager.isFloodgatePlayer(onlinePlayer.getUniqueId())) {
            source.sendMessage(Component.text()
                    .append(Component.text(" ✦ ", NamedTextColor.GOLD))
                    .append(Component.text("目标玩家通过 Geyser/Floodgate 连接，已跳过 SimpleTransfer 处理",
                            COLOR_WARNING))
                    .build());
            return;
        }

        sendEmpty(source);
        source.sendMessage(Component.text()
                .append(Component.text("正在将玩家 ", NamedTextColor.WHITE))
                .append(Component.text(onlinePlayer.getUsername(), COLOR_SUCCESS))
                .append(Component.text(" 转移到线路 ", NamedTextColor.WHITE))
                .append(Component.text("[" + routeName.toUpperCase() + "]", COLOR_PRIMARY))
                .append(Component.text("...", NamedTextColor.WHITE))
                .build());
        sendEmpty(source);

        onlinePlayer.sendMessage(Component.text(" "));
        onlinePlayer.sendMessage(Component.text()
                .append(Component.text("管理员正在将您转移到线路 ", NamedTextColor.WHITE))
                .append(Component.text("[" + serverInfo.getDisplayName() + "]", COLOR_PRIMARY))
                .build());
        onlinePlayer.sendMessage(Component.text(" "));

        connectionManager.adminTransferPlayer(onlinePlayer, routeName, serverInfo);
    }

    private void handleOfflinePlayerTransfer(CommandSource source, String targetInput,
            String routeName, ServerInfo serverInfo) {
        sendPrefixed(source, "玩家当前不在线，正在更新其历史线路记录...", NamedTextColor.WHITE);

        UUID directUuid = tryParseUuid(targetInput);
        if (directUuid != null) {
            updateOfflineRouteRecord(source, directUuid, targetInput, routeName, serverInfo);
            return;
        }

        connectionManager.findPlayerUuidByName(targetInput)
                .ifPresentOrElse(
                        uuid -> updateOfflineRouteRecord(source, uuid, targetInput, routeName, serverInfo),
                        () -> sendAsyncMessage(source, Component.text()
                                .append(Component.text(" ✘ ", NamedTextColor.RED))
                                .append(Component.text("未找到玩家 " + targetInput
                                        + " 的历史线路记录，请确认名称是否正确或直接使用 UUID", COLOR_ERROR))
                                .build()));
    }

    private void updateOfflineRouteRecord(CommandSource source, UUID targetUuid, String targetName,
            String routeName, ServerInfo serverInfo) {
        String operatorName = getSourceName(source);
        String resolvedName = targetName;
        if (resolvedName == null || tryParseUuid(resolvedName) != null) {
            resolvedName = connectionManager.getLastKnownUsername(targetUuid)
                    .orElse(resolvedName != null ? resolvedName : targetUuid.toString());
        }

        final String displayName = resolvedName;

        connectionManager.updateOfflineRoute(targetUuid, routeName, displayName, operatorName)
                .whenComplete((success, error) -> {
                    if (error != null || !Boolean.TRUE.equals(success)) {
                        sendAsyncMessage(source, Component.text()
                                .append(Component.text(" ✘ ", NamedTextColor.RED))
                                .append(Component.text("更新线路记录失败，请检查控制台日志。", COLOR_ERROR))
                                .build());
                        return;
                    }

                    sendAsyncMessage(source, Component.text()
                            .append(Component.text(" ✓ ", NamedTextColor.GREEN))
                            .append(Component.text("已将玩家 ", NamedTextColor.WHITE))
                            .append(Component.text(displayName, COLOR_SUCCESS))
                            .append(Component.text(" 的历史线路更新为 ", NamedTextColor.WHITE))
                            .append(Component.text("[" + routeName.toUpperCase() + "] ", COLOR_PRIMARY))
                            .append(Component.text(serverInfo.getDescription(), COLOR_INFO))
                            .append(Component.text("，玩家下次登录时将自动应用。", NamedTextColor.WHITE))
                            .build());
                });
    }

    private void sendAsyncMessage(CommandSource source, Component message) {
        server.getScheduler().buildTask(plugin, () -> source.sendMessage(message)).schedule();
    }

    private String getSourceName(CommandSource source) {
        if (source instanceof Player player) {
            return player.getUsername();
        }
        return "控制台";
    }

    private UUID tryParseUuid(String input) {
        try {
            return UUID.fromString(input);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
