package ict.minesunshineone.simpleTransfer.connection;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.config.TransferRule;
import ict.minesunshineone.simpleTransfer.database.DatabaseManager;
import ict.minesunshineone.simpleTransfer.geoip.GeoIPManager;
import ict.minesunshineone.simpleTransfer.model.ServerInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.slf4j.Logger;

import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * 玩家连接管理器（协调器/Facade模式）
 * 作为统一入口，协调各个子模块工作：
 * - PlayerLatencyMonitor: 延迟监控
 * - PlayerIPDetector: IP地理位置检测
 * - PlayerRouteManager: 历史线路管理
 * - ServerFailureTracker: 服务器失败追踪
 * - PlayerSessionManager: 会话生命周期管理
 */
public class PlayerConnectionManager {

    private final Logger logger;
    private final ProxyServer server;
    private final ConfigManager configManager;
    private final DatabaseManager databaseManager;
    private final GeoIPManager geoIPManager;

    // ========== 子模块 ==========
    private final PlayerLatencyMonitor latencyMonitor;
    private final PlayerIPDetector ipDetector;
    private final PlayerRouteManager routeManager;
    private final ServerFailureTracker failureTracker;
    private final PlayerSessionManager sessionManager;

    public PlayerConnectionManager(Logger logger, ProxyServer server, ConfigManager configManager,
            Path dataPath) {
        this.logger = logger;
        this.server = server;
        this.configManager = configManager;

        // 初始化数据库管理器
        this.databaseManager = new DatabaseManager(logger, dataPath, configManager);

        // 初始化 GeoIP 管理器
        this.geoIPManager = new GeoIPManager(logger, dataPath, configManager);

        // 初始化子模块（注意依赖关系）
        this.ipDetector = new PlayerIPDetector(logger, configManager, geoIPManager);
        this.routeManager = new PlayerRouteManager(logger, configManager, databaseManager);
        this.failureTracker = new ServerFailureTracker(logger, configManager);
        this.latencyMonitor = new PlayerLatencyMonitor(logger, server, configManager, ipDetector);
        this.sessionManager = new PlayerSessionManager(logger, server, configManager, ipDetector, routeManager,
                failureTracker);
    }

    // ========== 玩家生命周期管理（委托给 SessionManager） ==========

    /**
     * 玩家登录时初始化数据
     */
    public void initializePlayer(Player player) {
        UUID uuid = player.getUniqueId();
        sessionManager.initializePlayer(player);
        latencyMonitor.initializePlayer(uuid);
    }

    /**
     * 玩家断开连接时调用
     */
    public void onPlayerDisconnect(UUID uuid) {
        sessionManager.onPlayerDisconnect(uuid);
        latencyMonitor.onPlayerDisconnect(uuid);
        ipDetector.onPlayerDisconnect(uuid);
    }

    /**
     * 检查玩家客户端版本是否支持转移
     */
    public boolean isPlayerVersionSupported(Player player) {
        return sessionManager.isPlayerVersionSupported(player);
    }

    // ========== Floodgate 检测（委托给 IPDetector） ==========

    /**
     * 判断指定 UUID 是否为 Floodgate（Geyser/Bedrock）玩家
     */
    public boolean isFloodgatePlayer(UUID uuid) {
        return ipDetector.isFloodgatePlayer(uuid);
    }

    // ========== 延迟监控（委托给 LatencyMonitor） ==========

    /**
     * 记录玩家延迟
     */
    public void recordLatency(Player player, long latency) {
        String currentRoute = routeManager.getCurrentRoute(player.getUniqueId());
        latencyMonitor.recordLatency(player, latency, currentRoute);
    }

    /**
     * 检查玩家是否启用延迟监控
     */
    public boolean isPingMonitorEnabled(UUID uuid) {
        return latencyMonitor.isPingMonitorEnabled(uuid);
    }

    /**
     * 设置玩家延迟监控开关
     */
    public void setPingMonitorEnabled(UUID uuid, boolean enabled) {
        latencyMonitor.setPingMonitorEnabled(uuid, enabled);
    }

    /**
     * 检查是否应该监控该玩家的延迟
     */
    public boolean shouldMonitorPing(UUID uuid) {
        String currentRoute = routeManager.getCurrentRoute(uuid);
        return latencyMonitor.shouldMonitorPing(uuid, currentRoute);
    }

    /**
     * 获取玩家的延迟统计信息
     */
    public PlayerLatencyMonitor.LatencyStatistics getLatencyStatistics(UUID playerUUID) {
        return latencyMonitor.getLatencyStatistics(playerUUID);
    }

    // ========== 线路管理（委托给 RouteManager） ==========

    /**
     * 记录玩家使用的线路
     */
    public void recordRoute(Player player, String routeName) {
        routeManager.recordRoute(player, routeName);
    }

    /**
     * 更新离线玩家的线路记录
     */
    public CompletableFuture<Boolean> updateOfflineRoute(UUID targetUuid, String routeName,
            String targetDisplayName, String operatorDisplayName) {
        return routeManager.updateOfflineRoute(targetUuid, routeName, targetDisplayName, operatorDisplayName);
    }

    /**
     * 获取玩家当前所在的线路
     */
    public String getCurrentRoute(UUID uuid) {
        return routeManager.getCurrentRoute(uuid);
    }

    /**
     * 获取历史线路
     */
    public String getHistoryRoute(UUID uuid) {
        return routeManager.getHistoryRoute(uuid);
    }

    /**
     * 根据玩家名称查找 UUID（优先使用数据库记录）
     */
    public Optional<UUID> findPlayerUuidByName(String username) {
        return routeManager.findPlayerUuidByName(username);
    }

    /**
     * 获取玩家最近一次记录的用户名
     */
    public Optional<String> getLastKnownUsername(UUID uuid) {
        return routeManager.getLastKnownUsername(uuid);
    }

    // ========== IP 信息（委托给 IPDetector） ==========

    /**
     * 获取玩家的地理位置信息
     */
    public String getPlayerLocation(UUID uuid) {
        return ipDetector.getPlayerLocation(uuid);
    }

    /**
     * 检查IP信息是否就绪
     */
    public boolean isIPInfoReady(UUID uuid) {
        return ipDetector.isIPInfoReady(uuid);
    }

    /**
     * 创建玩家上下文
     */
    public TransferRule.PlayerContext createPlayerContext(Player player) {
        UUID uuid = player.getUniqueId();
        TransferRule.PlayerContext context = ipDetector.createPlayerContext(player);

        if (context == null) {
            return null;
        }

        // 设置 hasHistory 标志
        boolean hasHistory = routeManager.hasHistoryRoute(uuid);

        // 重新创建上下文，包含历史线路信息
        return new TransferRule.PlayerContext(
                context.getCountry(),
                context.getProvince(),
                context.getIsp(),
                hasHistory,
                context.getUuid(),
                context.getVirtualHost(),
                context.getPort());
    }

    // ========== 会话管理（委托给 SessionManager） ==========

    /**
     * 标记玩家本次登录已手动转发
     */
    public void markManualTransferThisSession(UUID uuid) {
        sessionManager.markManualTransferThisSession(uuid);
    }

    /**
     * 标记玩家正在转移中（防止重复触发）
     * @return true 如果成功标记（之前没有在转移中），false 如果已经在转移中
     */
    public boolean markTransferInProgress(UUID uuid) {
        return sessionManager.markTransferInProgress(uuid);
    }

    /**
     * 清除玩家转移中标记
     */
    public void clearTransferInProgress(UUID uuid) {
        sessionManager.clearTransferInProgress(uuid);
    }

    /**
     * 检查玩家是否正在转移中
     */
    public boolean isTransferInProgress(UUID uuid) {
        return sessionManager.isTransferInProgress(uuid);
    }

    /**
     * 添加待发送消息（转移后发送）
     */
    public void addPendingMessage(UUID uuid, Component message) {
        sessionManager.addPendingMessage(uuid, message);
    }

    /**
     * 发送待发送的消息
     */
    public void sendPendingMessages(Player player) {
        sessionManager.sendPendingMessages(player);
    }

    /**
     * 检查是否应该自动转移到历史线路
     */
    public boolean shouldAutoTransferToHistory(Player player) {
        return sessionManager.shouldAutoTransferToHistory(player);
    }

    // ========== 服务器失败追踪（委托给 FailureTracker） ==========

    /**
     * 记录服务器连接失败
     */
    public void recordServerFailure(UUID playerUuid, String serverName) {
        failureTracker.recordServerFailure(playerUuid, serverName);
    }

    /**
     * 玩家成功连接到服务器时调用
     */
    public void onServerConnected(UUID playerUuid, String serverName) {
        failureTracker.onServerConnected(playerUuid, serverName);
    }

    /**
     * 检查服务器是否最近连接失败过
     */
    public boolean isServerRecentlyFailed(UUID playerUuid, String serverName) {
        return failureTracker.isServerRecentlyFailed(playerUuid, serverName);
    }

    /**
     * 清理玩家的失败记录
     */
    public void cleanupFailureRecords(UUID playerUuid) {
        failureTracker.cleanupFailureRecords(playerUuid);
    }

    /**
     * 获取安全服务器（排除最近失败的服务器）
     */
    public String getSafeServer(UUID playerUuid) {
        return failureTracker.getSafeServer(playerUuid);
    }

    // ========== 管理员命令支持 ==========

    /**
     * 管理员命令: 获取玩家状态信息
     */
    public String getPlayerStatusInfo(Player player) {
        UUID uuid = player.getUniqueId();

        // 获取延迟
        long ping = player.getPing();

        // 获取当前线路
        String currentRoute = routeManager.getCurrentRoute(uuid);
        String routeDisplay = "默认";
        if (currentRoute != null) {
            ServerInfo routeInfo = configManager.getTransferServers().get(currentRoute);
            routeDisplay = routeInfo != null ? routeInfo.getDisplayName() : currentRoute.toUpperCase();
        }

        // 获取IP信息
        String location = ipDetector.getPlayerLocation(uuid);
        StringBuilder status = new StringBuilder();

        status.append(" ➤ 当前延迟: ").append(ping).append("ms\n");
        status.append(" ➤ 当前线路: ").append(routeDisplay).append("\n");

        if (location != null) {
            status.append(" ➤ 位置信息: ").append(location).append("\n");
            status.append(" ➤ 玩家类型: ").append(ipDetector.isForeignPlayer(uuid) ? "海外玩家" : "国内玩家").append("\n");
        } else {
            status.append(" ➤ IP信息: 未检测\n");
        }

        // 延迟监控状态
        boolean monitorEnabled = latencyMonitor.isPingMonitorEnabled(uuid);
        status.append(" ➤ 延迟监控: ").append(monitorEnabled ? "已启用" : "已禁用").append("\n");

        // 延迟历史
        PlayerLatencyMonitor.LatencyStatistics stats = latencyMonitor.getLatencyStatistics(uuid);
        if (stats != null) {
            status.append(" ➤ 平均延迟: ").append(Math.round(stats.avgPing)).append("ms (最近")
                    .append(stats.sampleCount).append("次记录)\n");
        }

        return status.toString();
    }

    /**
     * 管理员命令: 手动转移玩家线路
     */
    public void adminTransferPlayer(Player player, String routeName, ServerInfo serverInfo) {
        UUID uuid = player.getUniqueId();

        // 检查是否已在转移中（防止重复触发）
        if (!markTransferInProgress(uuid)) {
            logDebug("玩家 {} 正在转移中，跳过重复转移请求", player.getUsername());
            return;
        }

        // 记录线路（立即更新内存）
        recordRoute(player, routeName);

        // 标记为手动转移（避免自动转移重复提示）
        markManualTransferThisSession(uuid);

        try {
            // 使用目标主机:端口进行转移（与自动转移逻辑一致）
            java.net.InetSocketAddress targetAddress = new java.net.InetSocketAddress(
                    serverInfo.getHost(), serverInfo.getPort());

            if (targetAddress.isUnresolved()) {
                logger.error("管理员手动转移到线路 {} 失败: DNS 解析失败 (主机: {})", routeName, serverInfo.getHost());
                player.sendMessage(Component.text()
                        .append(Component.text(" ✘ ", NamedTextColor.RED))
                        .append(Component.text("目标线路解析失败，请检查配置或主机名是否可达",
                                net.kyori.adventure.text.format.TextColor.color(0xFFAAAA)))
                        .build());
                clearTransferInProgress(uuid);
                return;
            }

            // 在玩家重连后显示的提示（与 TransferCommand 保持一致）
            addPendingMessage(uuid, Component.text(" "));
            addPendingMessage(uuid, Component.text()
                    .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                    .append(Component.text("已切换到线路: ", NamedTextColor.WHITE))
                    .append(Component.text(serverInfo.getDescription(),
                            net.kyori.adventure.text.format.TextColor.color(0x00FF88)))
                    .build());
            addPendingMessage(uuid, Component.text()
                    .append(Component.text(" ➤ ", net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                    .append(Component.text("您当前在: ", net.kyori.adventure.text.format.TextColor.color(0xAAAAAA)))
                    .append(Component.text("[" + routeName.toUpperCase() + "] ",
                            net.kyori.adventure.text.format.TextColor.color(0x00DDFF)))
                    .append(Component.text(serverInfo.getDescription(),
                            net.kyori.adventure.text.format.TextColor.color(0xAAFFFF)))
                    .build());
            addPendingMessage(uuid, Component.text(" "));

            // 执行实际转移
            player.transferToHost(targetAddress);

            logDebug("管理员手动转移玩家 {} 到线路 {}", player.getUsername(), routeName);

            // 注意：转移成功后不清除标记，玩家断开时会自动清除

        } catch (IllegalArgumentException e) {
            // Transfer 协议不被客户端支持或参数错误
            logger.error("玩家 {} 手动转移失败 (版本/参数): {}", player.getUsername(), e.getMessage());
            player.sendMessage(Component.text()
                    .append(Component.text(" ✘ ", NamedTextColor.RED))
                    .append(Component.text("线路切换失败，客户端可能不支持 Transfer 协议",
                            net.kyori.adventure.text.format.TextColor.color(0xFFAAAA)))
                    .build());
            clearTransferInProgress(uuid);
        } catch (Exception e) {
            logger.error("管理员手动转移玩家 {} 到 {} 时发生错误", player.getUsername(), routeName, e);
            player.sendMessage(Component.text()
                    .append(Component.text(" ✘ ", NamedTextColor.RED))
                    .append(Component.text("转移失败: " + e.getMessage(),
                            net.kyori.adventure.text.format.TextColor.color(0xFFAAAA)))
                    .build());
            clearTransferInProgress(uuid);
        }
    }

    // ========== 资源管理 ==========

    /**
     * 关闭资源
     */
    public void shutdown() {
        logger.info("正在关闭连接管理器...");

        // 关闭各个子模块
        if (routeManager != null) {
            routeManager.shutdown();
        }

        // 关闭数据库连接
        if (databaseManager != null) {
            databaseManager.close();
        }

        // 关闭 GeoIP 数据库
        if (geoIPManager != null) {
            geoIPManager.close();
        }

        logger.info("连接管理器已关闭");
    }

    /**
     * 输出 DEBUG 级别日志（受配置文件控制）
     */
    private void logDebug(String format, Object... args) {
        if (configManager.isDebugMode()) {
            logger.debug(format, args);
        }
    }
}
