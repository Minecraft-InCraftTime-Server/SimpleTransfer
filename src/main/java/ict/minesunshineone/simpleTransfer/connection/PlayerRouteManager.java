package ict.minesunshineone.simpleTransfer.connection;

import com.velocitypowered.api.proxy.Player;
import ict.minesunshineone.simpleTransfer.config.ConfigManager;
import ict.minesunshineone.simpleTransfer.database.DatabaseManager;
import org.slf4j.Logger;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 玩家线路管理器
 * 负责：
 * 1. 记录玩家使用的线路
 * 2. 管理历史线路数据
 * 3. 数据库读写操作
 * 4. 玩家UUID和用户名查询
 */
public class PlayerRouteManager {

    private final Logger logger;
    private final ConfigManager configManager;
    private final DatabaseManager databaseManager;

    // 玩家上次使用的线路 UUID -> 线路名
    private final Map<UUID, String> lastRoutes = new ConcurrentHashMap<>();

    // 异步数据库操作线程池
    private final ExecutorService databaseExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "SimpleTransfer-DB");
        thread.setDaemon(true); // 守护线程，不阻止 JVM 关闭
        return thread;
    });

    public PlayerRouteManager(Logger logger, ConfigManager configManager, DatabaseManager databaseManager) {
        this.logger = logger;
        this.configManager = configManager;
        this.databaseManager = databaseManager;

        logger.info("线路记录采用懒加载模式，将在玩家登录时按需从数据库读取");
    }

    /**
     * 初始化玩家线路记录（懒加载）
     */
    public void initializePlayer(UUID uuid, String username) {
        // 如果玩家没有历史线路记录，尝试从数据库加载
        boolean hasExistingRoute = lastRoutes.containsKey(uuid);
        if (!hasExistingRoute) {
            String savedRoute = loadPlayerRoute(uuid);
            if (savedRoute != null) {
                lastRoutes.put(uuid, savedRoute);
                logDebug("玩家 {} 从数据库加载线路记录: {}", username, savedRoute);

                // 异步更新用户名
                CompletableFuture
                        .supplyAsync(() -> databaseManager.saveRoute(uuid, savedRoute, username), databaseExecutor)
                        .exceptionally(e -> {
                            logger.error("更新玩家 {} 的用户名记录时出错", username, e);
                            return false;
                        });
            }
        }
    }

    /**
     * 记录玩家使用的线路
     */
    public void recordRoute(Player player, String routeName) {
        UUID uuid = player.getUniqueId();
        lastRoutes.put(uuid, routeName);

        logger.info("记录玩家 {} 使用线路: {}", player.getUsername(), routeName);

        // 异步保存到数据库
        CompletableFuture
                .supplyAsync(() -> databaseManager.saveRoute(uuid, routeName, player.getUsername()), databaseExecutor)
                .thenAccept(saved -> {
                    if (saved) {
                        logDebug("异步保存线路记录成功: {} -> {}", player.getUsername(), routeName);
                    } else {
                        logger.warn("异步保存线路记录失败: {} -> {}", player.getUsername(), routeName);
                    }
                })
                .exceptionally(e -> {
                    logger.error("异步保存线路记录时发生异常: {} -> {}", player.getUsername(), routeName, e);
                    return null;
                });
    }

    /**
     * 更新离线玩家的线路记录
     * 注意：只写入数据库，不更新内存缓存
     * 这样可以避免内存状态与数据库不一致的问题
     * 玩家下次登录时会从数据库加载最新记录
     */
    public CompletableFuture<Boolean> updateOfflineRoute(UUID targetUuid, String routeName,
            String targetDisplayName, String operatorDisplayName) {
        // 注意：不再写入 lastRoutes 内存缓存
        // 离线玩家的线路更新只写入数据库，避免内存与数据库状态不一致

        String displayName = targetDisplayName != null ? targetDisplayName : targetUuid.toString();
        String operatorName = operatorDisplayName != null ? operatorDisplayName : "未知操作源";

        logDebug("管理员 {} 将离线玩家 {} ({}) 的线路记录更新为 {}", operatorName, displayName, targetUuid, routeName);

        return CompletableFuture
                .supplyAsync(() -> databaseManager.saveRoute(targetUuid, routeName, targetDisplayName),
                        databaseExecutor)
                .thenApply(saved -> {
                    if (saved) {
                        logDebug("离线线路记录保存成功: {} -> {}", displayName, routeName);
                        return true;
                    }

                    logger.warn("离线线路记录保存失败: {} -> {}", displayName, routeName);
                    return false;
                })
                .exceptionally(e -> {
                    logger.error("更新离线玩家 {} ({}) 的线路记录时发生异常", displayName, targetUuid, e);
                    return false;
                });
    }

    /**
     * 获取玩家当前所在的线路
     */
    public String getCurrentRoute(UUID uuid) {
        return lastRoutes.get(uuid);
    }

    /**
     * 获取历史线路
     */
    public String getHistoryRoute(UUID uuid) {
        String route = lastRoutes.get(uuid);
        if (route == null) {
            // 尝试从数据库加载
            route = loadPlayerRoute(uuid);
            if (route != null) {
                lastRoutes.put(uuid, route);
            }
        }
        return route;
    }

    /**
     * 检查玩家是否有历史线路
     */
    public boolean hasHistoryRoute(UUID uuid) {
        return lastRoutes.containsKey(uuid) || loadPlayerRoute(uuid) != null;
    }

    /**
     * 从数据库加载单个玩家的线路记录（懒加载）
     */
    private String loadPlayerRoute(UUID uuid) {
        try {
            return databaseManager.getRoute(uuid);
        } catch (Exception e) {
            logger.error("从数据库加载玩家 {} 的线路记录失败", uuid, e);
            return null;
        }
    }

    /**
     * 根据玩家名称查找 UUID（优先使用数据库记录）
     */
    public Optional<UUID> findPlayerUuidByName(String username) {
        return databaseManager.getUuidByUsername(username);
    }

    /**
     * 获取玩家最近一次记录的用户名
     */
    public Optional<String> getLastKnownUsername(UUID uuid) {
        return databaseManager.getLastUsername(uuid);
    }

    /**
     * 关闭资源
     */
    public void shutdown() {
        logger.info("正在关闭线路管理器...");

        // 关闭数据库线程池（优雅关闭，等待未完成任务）
        if (databaseExecutor != null && !databaseExecutor.isShutdown()) {
            logger.info("正在关闭数据库线程池...");
            databaseExecutor.shutdown();
            try {
                // 等待最多 5 秒让任务完成
                if (!databaseExecutor.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS)) {
                    logger.warn("数据库线程池未能在 5 秒内完成，强制关闭");
                    databaseExecutor.shutdownNow();
                } else {
                    logger.info("数据库线程池已正常关闭");
                }
            } catch (InterruptedException e) {
                logger.error("关闭数据库线程池时被中断", e);
                databaseExecutor.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }

        logger.info("线路管理器已关闭");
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
