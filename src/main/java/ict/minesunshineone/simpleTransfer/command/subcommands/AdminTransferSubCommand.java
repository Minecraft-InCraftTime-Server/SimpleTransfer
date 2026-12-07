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
            Component routeText = Component.text(serverInfo.getDisplayName() + " /" + routeName, Messages.ACCENT);
            if (isInteractive(source)) {
                routeText = routeText.hoverEvent(HoverEvent.showText(Messages.tooltip(
                        Component.text(serverInfo.getDisplayName() + " (/" + routeName + ")", Messages.TEXT_PRIMARY),
                        Component.text("地址 " + serverInfo.getHost() + ":" + serverInfo.getPort(), Messages.MUTED))));
            }
            source.sendMessage(Messages.line(Component.text()
                    .append(Component.text("已提交切线: ", Messages.SUCCESS))
                    .append(Component.text(playerName, Messages.TEXT_PRIMARY))
                    .append(Component.text(" -> ", Messages.CHROME))
                    .append(routeText)
                    .build()));
            Messages.sendActionBar(source, List.of(
                    Messages.pill("状态", "/st status " + playerName, "查看玩家状态", Messages.TEXT_SECONDARY),
                    Messages.pill("诊断", "/st check " + playerName, "查看路由诊断", Messages.TEXT_SECONDARY)),
                    null);
            return;
        }

        sendError(source, Messages.adminTransferResult(playerName, result));
        Messages.sendActionBar(source, List.of(
                Messages.pill("诊断", "/st check " + playerName, "检查无法转移原因", Messages.ACCENT),
                Messages.pill("状态", "/st status " + playerName, "查看玩家状态", Messages.TEXT_SECONDARY)),
                "诊断 /st check " + playerName);
    }

    private void handleOfflinePlayerTransfer(CommandSource source, String targetInput, UUID directUuid,
                                             String routeName, ServerInfo serverInfo) {
        sendInfo(source, "玩家 " + targetInput + " 不在线，正在后台更新历史线路...");
        String operatorName = source instanceof Player player ? player.getUsername() : "控制台";

        runAsync(server, plugin, () -> {
            UUID targetUuid = directUuid;
            String usernameToStore;

            if (targetUuid != null) {
                usernameToStore = connectionManager.getLastKnownUsername(targetUuid).orElse(null);
            } else {
                Optional<UUID> found = connectionManager.findPlayerUuidByName(targetInput);
                if (found.isEmpty()) {
                    sendAsync(server, plugin, source, Messages.errorLine(
                            "未找到玩家 " + targetInput + " 的历史线路记录，请确认名称或使用 UUID"));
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
                            Component.text("离线记录已更新", Messages.TEXT_PRIMARY),
                            Component.text("UUID " + finalUuid, Messages.MUTED))));
                }

                sendAsync(server, plugin, source, Messages.line(Component.text()
                        .append(Component.text("已更新离线线路: ", Messages.SUCCESS))
                        .append(playerLabel)
                        .append(Component.text(" -> ", Messages.CHROME))
                        .append(Component.text(serverInfo.getDisplayName() + " (/" + routeName + ")", Messages.ACCENT))
                        .append(Component.text(" (下次登录生效)", Messages.MUTED))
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
                                "转移 " + targetPlayer + " 至 " + info.getDisplayName(), Messages.ACCENT)
                        : Messages.suggestPill(info.getDisplayName() + " /" + key,
                                "/st transfer ",
                                info.getDescription() + " (" + info.getHost() + ":" + info.getPort() + ")", Messages.TEXT_SECONDARY));
            }
            Messages.sendActionBar(source, pills, null);
        } else {
            source.sendMessage(Component.text("可用线路 ", Messages.MUTED)
                    .append(Component.text(String.join(", ", routes.keySet()), Messages.TEXT_SECONDARY)));
        }
    }
}
