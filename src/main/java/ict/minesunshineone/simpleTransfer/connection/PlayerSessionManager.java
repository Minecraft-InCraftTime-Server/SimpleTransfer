package ict.minesunshineone.simpleTransfer.connection;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import net.kyori.adventure.text.Component;
import org.slf4j.Logger;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 玩家会话管理器
 * 负责：
 * 1. 玩家初始化和生命周期管理
 * 2. 待发送消息管理
 * 3. 手动转移标记
 * 4. 自动转移冷却时间控制
 */
public class PlayerSessionManager {

    private final Logger logger;
    private final ProxyServer server;
    private final ConfigManager configManager;
    private final PlayerIPDetector ipDetector; // 依赖IP检测器
    private final PlayerRouteManager routeManager; // 依赖线路管理器
    private final ServerFailureTracker failureTracker; // 依赖失败追踪器

    // 等待转移的玩家消息 UUID -> 待发送消息
    private final Map<UUID, List<Component>> pendingMessages = new ConcurrentHashMap<>();

    // 玩家最后一次自动转移的时间 UUID -> 时间戳(毫秒)
    private final Map<UUID, Long> lastAutoTransferTime = new ConcurrentHashMap<>();

    // 本次登录已手动转发的玩家（用于避免自动转移重复提示）
    private final Set<UUID> manualTransferThisSession = ConcurrentHashMap.newKeySet();

    // 正在转移中的玩家（防止重复触发转移）
    private final Set<UUID> transferInProgress = ConcurrentHashMap.newKeySet();

    // 自动转移冷却时间
    private static final long AUTO_TRANSFER_COOLDOWN = 10000; // 10秒

    public PlayerSessionManager(Logger logger, ProxyServer server, ConfigManager configManager,
            PlayerIPDetector ipDetector, PlayerRouteManager routeManager,
            ServerFailureTracker failureTracker) {
        this.logger = logger;
        this.server = server;
        this.configManager = configManager;
        this.ipDetector = ipDetector;
        this.routeManager = routeManager;
        this.failureTracker = failureTracker;
    }

    /**
     * 玩家登录时初始化数据
     * 注意：不再触发规则评估或自动转移，由PlayerLoginMiddleware统一协调
     */
    public void initializePlayer(Player player) {
        UUID uuid = player.getUniqueId();

        // 若为 Geyser/Floodgate 玩家，跳过本插件的处理
        if (ipDetector.isFloodgatePlayer(uuid)) {
            logDebug("玩家 {} 被识别为 Geyser/Floodgate 玩家，跳过 SimpleTransfer 初始化", player.getUsername());
            return;
        }

        // 初始化线路记录
        routeManager.initializePlayer(uuid, player.getUsername());

        // 启动异步IP检测（不触发规则）
        if (!ipDetector.isIPInfoReady(uuid)) {
            ipDetector.detectIPInfo(player);
        }
    }

    /**
     * 玩家断开连接时调用
     */
    public void onPlayerDisconnect(UUID uuid) {
        // 清理缓存
        pendingMessages.remove(uuid);
        manualTransferThisSession.remove(uuid);
        transferInProgress.remove(uuid);

        // 清理服务器失败记录
        failureTracker.cleanupFailureRecords(uuid);

        // 注意：不清理 lastAutoTransferTime，让冷却在重连后依然生效
    }

    /**
     * 标记玩家本次登录已手动转发（避免自动转移重复提示）
     * 同时记录冷却时间，防止后续重连时自动转移
     */
    public void markManualTransferThisSession(UUID uuid) {
        manualTransferThisSession.add(uuid);
        // 手动转发时也记录冷却时间，防止多次重连时重复自动转移
        lastAutoTransferTime.put(uuid, System.currentTimeMillis());
    }

    /**
     * 标记玩家正在转移中（防止重复触发）
     * @return true 如果成功标记（之前没有在转移中），false 如果已经在转移中
     */
    public boolean markTransferInProgress(UUID uuid) {
        return transferInProgress.add(uuid);
    }

    /**
     * 清除玩家转移中标记
     */
    public void clearTransferInProgress(UUID uuid) {
        transferInProgress.remove(uuid);
    }

    /**
     * 检查玩家是否正在转移中
     */
    public boolean isTransferInProgress(UUID uuid) {
        return transferInProgress.contains(uuid);
    }

    /**
     * 添加待发送消息（转移后发送）
     */
    public void addPendingMessage(UUID uuid, Component message) {
        pendingMessages.computeIfAbsent(uuid, k -> new ArrayList<>()).add(message);
    }

    /**
     * 发送待发送的消息
     */
    public void sendPendingMessages(Player player) {
        UUID uuid = player.getUniqueId();

        // Floodgate 玩家跳过消息发送（无需本插件发送）
        if (ipDetector.isFloodgatePlayer(uuid)) {
            logDebug("跳过向 Geyser/Floodgate 玩家 {} 发送待处理消息", player.getUsername());
            pendingMessages.remove(uuid);
            return;
        }

        List<Component> messages = pendingMessages.remove(uuid);

        if (messages != null && !messages.isEmpty()) {
            server.getScheduler()
                    .buildTask(this, () -> {
                        for (Component msg : messages) {
                            player.sendMessage(msg);
                        }
                    })
                    .delay(2, TimeUnit.SECONDS)
                    .schedule();
        }
    }

    /**
     * 检查是否应该自动转移到历史线路
     * 供PlayerLoginMiddleware使用
     */
    public boolean shouldAutoTransferToHistory(Player player) {
        UUID uuid = player.getUniqueId();

        // Floodgate 玩家不自动转移
        if (ipDetector.isFloodgatePlayer(uuid)) {
            return false;
        }

        // 检查是否正在转移中（防止重复触发）
        if (isTransferInProgress(uuid)) {
            logDebug("玩家 {} 正在转移中，跳过自动转移检查", player.getUsername());
            return false;
        }

        // 检查客户端版本
        if (!isPlayerVersionSupported(player)) {
            return false;
        }

        // 检查冷却时间
        Long lastTransferTime = lastAutoTransferTime.get(uuid);
        long currentTime = System.currentTimeMillis();
        if (lastTransferTime != null && (currentTime - lastTransferTime) < AUTO_TRANSFER_COOLDOWN) {
            return false;
        }

        // 检查是否有历史线路
        String lastRoute = routeManager.getHistoryRoute(uuid);

        // 检查线路是否有效
        if (lastRoute == null || !configManager.getTransferServers().containsKey(lastRoute)) {
            return false;
        }

        // 检查服务器是否最近失败
        if (failureTracker.isServerRecentlyFailed(uuid, lastRoute)) {
            return false;
        }

        return true;
    }

    /**
     * 检查玩家客户端版本是否支持转移
     * 
     * @param player 玩家
     * @return true 如果版本支持，false 如果版本过低
     */
    public boolean isPlayerVersionSupported(Player player) {
        int minVersion = configManager.getMinProtocolVersion();

        // 如果设置为 0，表示不限制版本
        if (minVersion <= 0) {
            return true;
        }

        int playerProtocol = player.getProtocolVersion().getProtocol();
        boolean supported = playerProtocol >= minVersion;

        if (!supported) {
            logDebug("玩家 {} 的客户端版本过低 (协议版本: {}，最低要求: {})，跳过转移",
                    player.getUsername(), playerProtocol, minVersion);
        }

        return supported;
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
