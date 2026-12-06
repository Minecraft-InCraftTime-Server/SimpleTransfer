package ict.minesunshineone.simpleTransfer.command.subcommands;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import ict.minesunshineone.simpleTransfer.SimpleTransfer;
import ict.minesunshineone.simpleTransfer.command.AbstractSubCommand;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.connection.TransferService;
import ict.minesunshineone.simpleTransfer.message.Messages;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.HoverEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 管理员转移玩家子命令
 * 支持在线玩家按名称或 UUID 即时切换，以及离线玩家异步历史线路更新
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
        return "/st transfer <玩家名或UUID> <线路>";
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
        if (args.length <= 1) {
            return suggestPlayers(server, args.length == 1 ? args[0] : "");
        }
        return args.length == 2 ? suggestRoutes(args[1]) : List.of();
    }

    @Override
    public void execute(CommandSource source, String[] args) {
        if (!hasPermission(source)) {
            sendNoPermission(source);
            return;
        }
        if (args.length < 2) {
            Messages.sendUsageError(source, "参数不足，请指定目标玩家和线路名称", getUsage(), "/st transfer ");
            sendAvailableRoutesHint(source, args.length == 1 ? args[0] : null);
            return;
        }
        if (args.length > 2) {
            Messages.sendUsageError(source, "参数过多", getUsage(), "/st transfer ");
            return;
        }

        String targetInput = args[0];
        String routeName = args[1].toLowerCase(Locale.ROOT);
        ServerInfo serverInfo = getServers().get(routeName);
        if (serverInfo == null) {
            sendError(source, "线路 \"" + routeName + "\" 不存在");
            sendAvailableRoutesHint(source, targetInput);
            return;
        }

        Player onlinePlayer = findOnlinePlayer(server, targetInput);
        if (onlinePlayer != null) {
            handleOnlinePlayerTransfer(source, onlinePlayer, routeName, serverInfo);
        } else {
            handleOfflinePlayerTransfer(source, targetInput, tryParseUuid(targetInput), routeName, serverInfo);
        }
    }

    private void handleOnlinePlayerTransfer(CommandSource source, Player onlinePlayer,
                                            String routeName, ServerInfo serverInfo) {
        String playerName = onlinePlayer.getUsername();
        TransferService.Result result = connectionManager.adminTransferPlayer(onlinePlayer, routeName, serverInfo);

        if (result == TransferService.Result.SUBMITTED) {
            Component routeBadge = Messages.badge(serverInfo.getDisplayName() + " /" + routeName, Messages.SUCCESS);
            if (isInteractive(source)) {
                routeBadge = routeBadge.hoverEvent(HoverEvent.showText(Messages.tooltip(
                        Component.text(serverInfo.getDisplayName() + " [" + routeName.toUpperCase(Locale.ROOT) + "]",
                                Messages.ACCENT),
                        Component.text("地址: " + serverInfo.getHost() + ":" + serverInfo.getPort(), Messages.MUTED))));
            }
            source.sendMessage(Messages.line(Component.text()
                    .append(Component.text("✓ ", Messages.SUCCESS))
                    .append(Component.text("已向 ", Messages.TEXT_SECONDARY))
                    .append(Component.text(playerName, Messages.TEXT_PRIMARY))
                    .append(Component.text(" 提交切线请求 → ", Messages.TEXT_SECONDARY))
                    .append(routeBadge)
                    .build()));
            Messages.sendActionBar(source, List.of(
                    Messages.pill("玩家状态", "/st status " + playerName, "查看 " + playerName + " 当前状态", Messages.INFO),
                    Messages.pill("路由诊断", "/st check " + playerName, "查看 " + playerName + " 路由诊断", Messages.ACCENT)),
                    null);
            return;
        }

        sendError(source, Messages.adminTransferResult(playerName, result));
        Messages.sendActionBar(source, List.of(
                Messages.pill("路由诊断", "/st check " + playerName, "检查 " + playerName + " 无法转移的详细原因", Messages.WARNING),
                Messages.pill("玩家状态", "/st status " + playerName, "查看 " + playerName + " 完整连接信息", Messages.INFO)),
                "排查原因: /st check " + playerName);
    }

    private void handleOfflinePlayerTransfer(CommandSource source, String targetInput, UUID directUuid,
                                             String routeName, ServerInfo serverInfo) {
        sendInfo(source, "玩家 " + targetInput + " 当前不在线，正在后台更新其历史线路记录...");
        String operatorName = source instanceof Player player ? player.getUsername() : "控制台";

        runAsync(server, plugin, () -> {
            UUID targetUuid = directUuid;
            String usernameToStore;

            if (targetUuid != null) {
                // 仅在数据库存在已知用户名时传递，避免把 36 位 UUID 截断写入用户名列
                usernameToStore = connectionManager.getLastKnownUsername(targetUuid).orElse(null);
            } else {
                Optional<UUID> found = connectionManager.findPlayerUuidByName(targetInput);
                if (found.isEmpty()) {
                    sendAsync(server, plugin, source, Messages.errorLine(
                            "未找到玩家 " + targetInput + " 的历史线路记录，请确认名称或直接使用 UUID"));
                    return;
                }
                targetUuid = found.get();
                usernameToStore = targetInput;
            }

            final UUID finalUuid = targetUuid;
            final String displayLabel = (usernameToStore != null && !usernameToStore.isBlank())
                    ? usernameToStore : finalUuid.toString();

            var future = connectionManager.updateOfflineRoute(finalUuid, routeName, usernameToStore, operatorName);
            if (future == null) {
                sendAsync(server, plugin, source, Messages.errorLine("更新离线线路记录失败，请检查控制台日志"));
                return;
            }
            future.whenComplete((success, error) -> {
                if (error != null || !Boolean.TRUE.equals(success)) {
                    sendAsync(server, plugin, source, Messages.errorLine("更新离线线路记录失败，请检查控制台日志"));
                    return;
                }

                Component playerLabel = Component.text(displayLabel, Messages.TEXT_PRIMARY);
                if (isInteractive(source)) {
                    playerLabel = playerLabel.hoverEvent(HoverEvent.showText(Messages.tooltip(
                            Component.text("离线玩家记录已更新", Messages.SUCCESS),
                            Component.text("UUID: " + finalUuid, Messages.MUTED))));
                }

                sendAsync(server, plugin, source, Messages.line(Component.text()
                        .append(Component.text("✓ ", Messages.SUCCESS))
                        .append(Component.text("已将离线玩家 ", Messages.TEXT_SECONDARY))
                        .append(playerLabel)
                        .append(Component.text(" 的历史线路更新为 ", Messages.TEXT_SECONDARY))
                        .append(Messages.badge(serverInfo.getDisplayName() + " /" + routeName, Messages.ACCENT))
                        .append(Component.text("，下次登录生效", Messages.MUTED))
                        .build()));
            });
        });
    }

    private void sendAvailableRoutesHint(CommandSource source, String targetPlayer) {
        Map<String, ServerInfo> routes = getServers();
        if (routes.isEmpty()) {
            return;
        }
        if (isInteractive(source)) {
            List<Component> pills = new ArrayList<>();
            for (Map.Entry<String, ServerInfo> entry : routes.entrySet()) {
                if (pills.size() >= 6) {
                    break;
                }
                String key = entry.getKey();
                ServerInfo info = entry.getValue();
                pills.add(targetPlayer != null && !targetPlayer.isBlank()
                        ? Messages.pill(info.getDisplayName() + " /" + key,
                                "/st transfer " + targetPlayer + " " + key,
                                "转移 " + targetPlayer + " 至 " + info.getDisplayName(), Messages.INFO)
                        : Messages.suggestPill(info.getDisplayName() + " /" + key,
                                "/st transfer ",
                                info.getDescription() + " (" + info.getHost() + ":" + info.getPort() + ")", Messages.INFO));
            }
            Messages.sendActionBar(source, pills, null);
        } else {
            source.sendMessage(Component.text("   可用线路: ", Messages.MUTED)
                    .append(Component.text(String.join(", ", routes.keySet()), Messages.INFO)));
        }
    }
}
