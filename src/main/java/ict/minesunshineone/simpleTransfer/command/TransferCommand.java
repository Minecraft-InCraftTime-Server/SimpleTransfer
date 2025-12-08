package ict.minesunshineone.simpleTransfer.command;

import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.connection.PlayerConnectionManager;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.slf4j.Logger;

import java.net.InetSocketAddress;

public class TransferCommand implements SimpleCommand {

    private final String routeName;
    private final ServerInfo serverInfo;
    private final ConfigManager configManager;
    private final Logger logger;
    private final PlayerConnectionManager connectionManager;

    public TransferCommand(String routeName, ServerInfo serverInfo, ConfigManager configManager,
            Logger logger, PlayerConnectionManager connectionManager) {
        this.routeName = routeName;
        this.serverInfo = serverInfo;
        this.configManager = configManager;
        this.logger = logger;
        this.connectionManager = connectionManager;
    }

    @Override
    public void execute(Invocation invocation) {
        if (!(invocation.source() instanceof Player player)) {
            invocation.source().sendMessage(Component.text()
                    .append(Component.text(" ✘ ", NamedTextColor.RED))
                    .append(Component.text("此命令只能由玩家执行！", net.kyori.adventure.text.format.TextColor.color(0xFFAAAA)))
                    .build());
            return;
        }

        // 检查是否正在转移中（防止重复触发）
        if (connectionManager.isTransferInProgress(player.getUniqueId())) {
            player.sendMessage(Component.text()
                    .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                    .append(Component.text("正在切换线路中，请稍候...", net.kyori.adventure.text.format.TextColor.color(0xFFFFAA)))
                    .build());
            return;
        }

        // 检查客户端版本是否支持转移
        if (!connectionManager.isPlayerVersionSupported(player)) {
            player.sendMessage(Component.text(" "));
            player.sendMessage(Component.text()
                    .append(Component.text(" ✘ ", NamedTextColor.RED))
                    .append(Component.text("您的客户端版本过低，不支持线路切换功能",
                            net.kyori.adventure.text.format.TextColor.color(0xFFAAAA)))
                    .build());
            player.sendMessage(Component.text()
                    .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                    .append(Component.text("请升级到 Minecraft 1.20.5 或更高版本",
                            net.kyori.adventure.text.format.TextColor.color(0xFFFFAA)))
                    .build());
            player.sendMessage(Component.text(" "));
            return;
        }

        // 标记为转移中
        if (!connectionManager.markTransferInProgress(player.getUniqueId())) {
            player.sendMessage(Component.text()
                    .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                    .append(Component.text("正在切换线路中，请稍候...", net.kyori.adventure.text.format.TextColor.color(0xFFFFAA)))
                    .build());
            return;
        }

        try {
            // 获取玩家地理位置信息
            String location = connectionManager.getPlayerLocation(player.getUniqueId());

            // 显示传送信息（不显示IP和端口，保护服务器信息）
            player.sendMessage(Component.text(" "));
            player.sendMessage(Component.text()
                    .append(Component.text("⚡ ", net.kyori.adventure.text.format.TextColor.color(0xFFDD00)))
                    .append(Component.text("线路切换", net.kyori.adventure.text.format.TextColor.color(0x00FFFF)))
                    .build());
            player.sendMessage(Component.text(" "));

            // 显示玩家位置
            if (location != null) {
                player.sendMessage(Component.text()
                        .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                        .append(Component.text("您的位置: ", NamedTextColor.WHITE))
                        .append(Component.text(location, net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
                        .build());
            }

            player.sendMessage(Component.text()
                    .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                    .append(Component.text("目标线路: ", NamedTextColor.WHITE))
                    .append(Component.text(serverInfo.getDescription(),
                            net.kyori.adventure.text.format.TextColor.color(0x00FF88)))
                    .build());
            player.sendMessage(Component.text()
                    .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                    .append(Component.text("当前延迟: ", NamedTextColor.WHITE))
                    .append(Component.text(player.getPing() + "ms", getPingColor(player.getPing())))
                    .build());
            player.sendMessage(Component.text(" "));
            player.sendMessage(Component.text()
                    .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                    .append(Component.text("正在为您切换网络线路...", net.kyori.adventure.text.format.TextColor.color(0xCCCCCC)))
                    .build());
            player.sendMessage(Component.text()
                    .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                    .append(Component.text("您将在数秒后自动重新连接", net.kyori.adventure.text.format.TextColor.color(0xFFFFAA)))
                    .build());
            player.sendMessage(Component.text(" "));

            // 获取当前线路
            String currentRoute = connectionManager.getCurrentRoute(player.getUniqueId());
            String currentRouteDesc = currentRoute != null
                    ? configManager.getTransferServers().get(currentRoute).getDescription()
                    : "默认服务器";

            // 简洁日志（带地理位置）
            if (location != null) {
                logger.info("{} [{}] 从 {} 转到 {}",
                        player.getUsername(),
                        location,
                        currentRouteDesc,
                        serverInfo.getDescription());
            } else {
                logger.info("{} 从 {} 转到 {}",
                        player.getUsername(),
                        currentRouteDesc,
                        serverInfo.getDescription());
            }

            // 使用 Transfer 协议传送玩家
            InetSocketAddress targetAddress = new InetSocketAddress(serverInfo.getHost(), serverInfo.getPort());

            // 检查地址是否解析成功
            if (targetAddress.isUnresolved()) {
                throw new Exception("DNS 解析失败");
            }

            logDebug("Transfer → {}:{} ({}) (解析为: {})",
                    serverInfo.getHost(),
                    serverInfo.getPort(),
                    serverInfo.getDescription(),
                    targetAddress.getAddress().getHostAddress());

            player.transferToHost(targetAddress);

            // 记录玩家使用的线路
            connectionManager.recordRoute(player, routeName);

            // 添加待发送消息（转移成功后显示）
            connectionManager.addPendingMessage(player.getUniqueId(), Component.text(" "));
            connectionManager.addPendingMessage(player.getUniqueId(), Component.text()
                    .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                    .append(Component.text("已切换到线路: ", NamedTextColor.WHITE))
                    .append(Component.text(serverInfo.getDescription(),
                            net.kyori.adventure.text.format.TextColor.color(0x00FF88)))
                    .build());
            connectionManager.addPendingMessage(player.getUniqueId(), Component.text()
                    .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                    .append(Component.text("您当前在: ", net.kyori.adventure.text.format.TextColor.color(0xAAAAAA)))
                    .append(Component.text("[" + routeName.toUpperCase() + "] ",
                            net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                    .append(Component.text(serverInfo.getDescription(),
                            net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
                    .build());
            connectionManager.addPendingMessage(player.getUniqueId(), Component.text(" "));

            // 标记本次登录已手动转发，避免自动转移重复提示
            connectionManager.markManualTransferThisSession(player.getUniqueId());

        } catch (IllegalArgumentException e) {
            // 版本不支持 Transfer 协议（理论上不会到这里，因为前面已检查）
            player.sendMessage(Component.text()
                    .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                    .append(Component.text("线路切换失败，客户端版本不支持", NamedTextColor.RED))
                    .build());
            logger.error("玩家 {} Transfer 失败 (IllegalArgumentException): {}", player.getUsername(), e.getMessage(), e);
            connectionManager.clearTransferInProgress(player.getUniqueId());
        } catch (Exception e) {
            // 其他错误（网络问题、DNS解析失败等）
            player.sendMessage(Component.text()
                    .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                    .append(Component.text("线路切换失败", NamedTextColor.RED))
                    .build());
            // 不显示详细错误信息，避免泄漏服务器配置
            player.sendMessage(Component.text()
                    .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                    .append(Component.text("请稍后重试或联系管理员", net.kyori.adventure.text.format.TextColor.color(0xFFAAAA)))
                    .build());
            logger.error("玩家 {} 切换到 {} 失败: {}", player.getUsername(), routeName, e.getMessage(), e);
            connectionManager.clearTransferInProgress(player.getUniqueId());
        }
    }

    @Override
    public boolean hasPermission(Invocation invocation) {
        // 可以根据需要添加权限检查
        return true;
    }

    private NamedTextColor getPingColor(long ping) {
        if (ping < 50) {
            return NamedTextColor.GREEN;
        } else if (ping < configManager.getPingThreshold()) {
            return NamedTextColor.YELLOW;
        } else {
            return NamedTextColor.RED;
        }
    }

    private void logDebug(String format, Object... args) {
        if (configManager.isDebugMode()) {
            logger.debug(format, args);
        }
    }
}
