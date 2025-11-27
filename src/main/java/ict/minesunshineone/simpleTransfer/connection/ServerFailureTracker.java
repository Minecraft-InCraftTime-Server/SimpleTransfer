package ict.minesunshineone.simpleTransfer.connection;

import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import org.slf4j.Logger;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 服务器失败追踪器
 * 负责：
 * 1. 记录服务器连接失败
 * 2. 判断服务器是否最近失败过
 * 3. 清理过期的失败记录
 * 4. 提供安全服务器选择
 */
public class ServerFailureTracker {

    private final Logger logger;
    private final ConfigManager configManager;

    // 服务器连接失败记录 玩家UUID -> (服务器名 -> 失败时间戳)
    private final Map<UUID, Map<String, Long>> serverFailureRecord = new ConcurrentHashMap<>();

    public ServerFailureTracker(Logger logger, ConfigManager configManager) {
        this.logger = logger;
        this.configManager = configManager;
    }

    /**
     * 记录服务器连接失败
     * 
     * @param playerUuid 玩家UUID
     * @param serverName 服务器名称
     */
    public void recordServerFailure(UUID playerUuid, String serverName) {
        if (!configManager.isTransferTimeoutProtectionEnabled()) {
            return;
        }

        Map<String, Long> failures = serverFailureRecord.computeIfAbsent(playerUuid, k -> new ConcurrentHashMap<>());
        failures.put(serverName, System.currentTimeMillis());

        logDebug("记录玩家 {} 连接服务器 {} 失败", playerUuid, serverName);
    }

    /**
     * 玩家成功连接到服务器时调用
     * 清除该服务器的失败记录
     * 
     * @param playerUuid 玩家UUID
     * @param serverName 服务器名称
     */
    public void onServerConnected(UUID playerUuid, String serverName) {
        if (!configManager.isTransferTimeoutProtectionEnabled()) {
            return;
        }

        Map<String, Long> failures = serverFailureRecord.get(playerUuid);
        if (failures != null) {
            Long removed = failures.remove(serverName);
            if (removed != null) {
                logDebug("清除玩家 {} 对服务器 {} 的失败记录", playerUuid, serverName);
            }
        }
    }

    /**
     * 检查服务器是否最近连接失败过
     * 
     * @param playerUuid 玩家UUID
     * @param serverName 服务器名称
     * @return 是否在失败记忆时间内
     */
    public boolean isServerRecentlyFailed(UUID playerUuid, String serverName) {
        if (!configManager.isTransferTimeoutProtectionEnabled()) {
            return false;
        }

        Map<String, Long> failures = serverFailureRecord.get(playerUuid);
        if (failures == null) {
            return false;
        }

        Long failureTime = failures.get(serverName);
        if (failureTime == null) {
            return false;
        }

        long memoryDuration = configManager.getFailureMemoryDuration() * 1000L;
        long elapsed = System.currentTimeMillis() - failureTime;

        if (elapsed > memoryDuration) {
            // 超过记忆时间，清除记录
            failures.remove(serverName);
            return false;
        }

        return true;
    }

    /**
     * 清理玩家的失败记录（玩家离开时调用）
     * 
     * @param playerUuid 玩家UUID
     */
    public void cleanupFailureRecords(UUID playerUuid) {
        serverFailureRecord.remove(playerUuid);
    }

    /**
     * 获取安全服务器（排除最近失败的服务器）
     * 
     * @param playerUuid 玩家UUID
     * @return 安全服务器名称，如果都失败则返回配置的fallback服务器
     */
    public String getSafeServer(UUID playerUuid) {
        String fallback = configManager.getFallbackServer();

        // 如果fallback服务器没有失败过，直接返回
        if (!isServerRecentlyFailed(playerUuid, fallback)) {
            return fallback;
        }

        // 尝试找一个没有失败过的服务器
        for (String serverName : configManager.getServers().keySet()) {
            if (!isServerRecentlyFailed(playerUuid, serverName)) {
                logDebug("玩家 {} 的fallback服务器 {} 最近失败过，使用备选服务器 {}",
                        playerUuid, fallback, serverName);
                return serverName;
            }
        }

        // 如果所有服务器都失败过，清空失败记录并返回fallback
        logDebug("玩家 {} 所有服务器都失败过，清空失败记录", playerUuid);
        cleanupFailureRecords(playerUuid);
        return fallback;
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
